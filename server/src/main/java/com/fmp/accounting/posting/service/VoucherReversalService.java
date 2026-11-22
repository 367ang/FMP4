package com.fmp.accounting.posting.service;

import com.fmp.accounting.audit.domain.AuditAction;
import com.fmp.accounting.audit.service.AuditService;
import com.fmp.accounting.posting.domain.EntryLine;
import com.fmp.accounting.posting.domain.EntryLineDraft;
import com.fmp.accounting.posting.domain.PostingResult;
import com.fmp.accounting.posting.domain.ReversalCommand;
import com.fmp.accounting.posting.domain.ReversalResult;
import com.fmp.accounting.posting.domain.SourceType;
import com.fmp.accounting.posting.domain.TargetRecordStatus;
import com.fmp.accounting.posting.domain.Voucher;
import com.fmp.accounting.posting.domain.VoucherDraft;
import com.fmp.accounting.posting.domain.VoucherReversalValidator;
import com.fmp.accounting.posting.domain.VoucherTemplateSnapshot;
import com.fmp.accounting.posting.infra.EntryLineMapper;
import com.fmp.accounting.posting.infra.ReversalMapper;
import com.fmp.accounting.posting.infra.VoucherMapper;
import com.fmp.accounting.shared.api.BizException;
import com.fmp.accounting.shared.support.CanonicalJson;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.json.JsonMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 统一冲销凭证服务——「复制原凭证取反」唯一代码路径（P4-10；ADR-0005，红线 6）。
 *
 * <p>人工红冲命令（{@code POST /vouchers/{id}/reversals}）与冲销事件数据驱动路径
 * （任务包 06/10 调用）共用本方法：入口差异仅限触发来源与会计日期来源（ADR-0005 条 3），
 * 凭证事实、投影、互链、目标记录联动与审计完全一致。
 *
 * <p>单事务流程（红线 3/5/6/10）：
 * <ol>
 *   <li>前置校验（仅有效未冲销 NORMAL 可红冲，红冲凭证不得再次红冲）；</li>
 *   <li>原凭证红冲占用 CAS（NONE → REVERSED，先到先得 Java 防线；
 *       uk_voucher_reversal_active 为数据库防线，两入口竞争同一原凭证仅一方成功）；</li>
 *   <li>按 V1 固定 release_id 只读引用凭证表快照（红线 4/6：不回查当前最新、不按当前凭证表重算；
 *       手工凭证无发布快照，动态字段全复制、仅分录金额取反）；</li>
 *   <li>复制取反分录：借贷方向保留、金额取相反数；{@code reversal_flag} 的 NUMBER/DECIMAL
 *       动态字段取相反数、其余维度复制；</li>
 *   <li>经唯一写路径落库 V'（编号族沿用原凭证，§6.5 条 6；摘要 = 原凭证号 + 原摘要 + 原会计日期）；</li>
 *   <li>负向投影 APPLY(V')：维度复制 V1 台账维度（同维度对冲，负金额按 R1 表示落负向值）；</li>
 *   <li>目标记录 A 状态联动 CAS：GENERATED → REV_GENERATED + reversal_date
 *       （手工凭证无目标记录跳过；数据驱动路径的 B 状态联动由执行批在同一事务完成）；</li>
 *   <li>审计留痕（同事务，红线 10）。</li>
 * </ol>
 */
@Service
public class VoucherReversalService {

    /**
     * 发布快照依赖中「凭证表结构」清单的顶层键（03BE 定稿打包格式：
     * {@code dependency_json.voucherTemplates[{ id, code, name, fields[] }]}，
     * 仅非冲销事件打包——冲销凭证 V' 的结构取自原凭证 V1（正向事件）的发布快照）。
     */
    private static final String SNAPSHOT_VOUCHER_TEMPLATE_KEY = "voucherTemplates";

    private static final ObjectMapper JSON_MAPPER = JsonMapper.builder().build();
    private static final TypeReference<Map<String, Object>> MAP_TYPE = new TypeReference<>() { };
    private static final TypeReference<LinkedHashMap<String, String>> ATTRS_TYPE = new TypeReference<>() { };

    private final VoucherMapper voucherMapper;
    private final EntryLineMapper entryLineMapper;
    private final VoucherPostingService voucherPostingService;
    private final ProjectionService projectionService;
    private final ReversalMapper reversalMapper;
    private final AuditService auditService;

    public VoucherReversalService(VoucherMapper voucherMapper,
                                  EntryLineMapper entryLineMapper,
                                  VoucherPostingService voucherPostingService,
                                  ProjectionService projectionService,
                                  ReversalMapper reversalMapper,
                                  AuditService auditService) {
        this.voucherMapper = voucherMapper;
        this.entryLineMapper = entryLineMapper;
        this.voucherPostingService = voucherPostingService;
        this.projectionService = projectionService;
        this.reversalMapper = reversalMapper;
        this.auditService = auditService;
    }

    /**
     * 红冲一张原凭证（加入调用方事务）。
     *
     * @return 冲销凭证主键、凭证号与原凭证主键
     */
    @Transactional
    public ReversalResult reverse(ReversalCommand command) {
        Voucher original = voucherMapper.selectById(command.originalVoucherId()).orElse(null);
        VoucherReversalValidator.check(original, command);

        // 先到先得（红线 6）：占用失败即被并发红冲，整个事务回滚
        if (voucherMapper.casReversalStatus(original.id(), original.rowVersion()) == 0) {
            throw BizException.conflict("POST_VOUCHER_ALREADY_REVERSED",
                    "凭证已被并发红冲（先到先得）：" + original.voucherNo());
        }

        List<VoucherTemplateSnapshot> templateFields = loadTemplateFields(original.ruleReleaseId());
        List<EntryLineDraft> reversedLines =
                reverseLines(entryLineMapper.selectByVoucherId(original.id()), templateFields);

        PostingResult posted = voucherPostingService.post(new VoucherDraft(
                SourceType.SYSTEM, original.voucherFamily(), com.fmp.accounting.posting.domain.EntryKind.REVERSAL,
                command.reversalDate(),
                reversalSummary(original),
                original.id(),
                command.reversalTargetRecordId() != null ? command.reversalTargetRecordId() : original.targetRecordId(),
                command.reversalEventId(),
                original.ruleReleaseId(),
                command.batchId(),
                null,
                command.operator(),
                reversedLines));

        // 负向投影：维度复制 V1 台账维度（同维度对冲；红冲负数行按自身维度 APPLY 负向值）
        projectionService.apply(posted.voucherId(), projectionService.dimensionOf(original.id()));

        markTargetRecordReversed(original, command);

        // 审计留痕（红线 10，同事务）；before/after 为 JSONB 列，记录红冲前后凭证标识
        String before = CanonicalJson.serialize(Map.of(
                "voucherNo", original.voucherNo(),
                "reversalStatus", "NONE"));
        String after = CanonicalJson.serialize(Map.of(
                "reversalVoucherNo", posted.voucherNo(),
                "reversalStatus", "REVERSED"));
        auditService.append(command.operator(), AuditAction.REVERSE, "VOUCHER",
                String.valueOf(original.id()), before, after,
                command.requestId(), command.batchId() == null ? null : String.valueOf(command.batchId()));

        return new ReversalResult(posted.voucherId(), posted.voucherNo(), original.id());
    }

    // ------------------------------------------------------------- 取反与快照

    /**
     * 按原凭证固定 release_id 只读引用发布快照依赖，解析凭证表结构字段清单（取反范围）。
     * 03BE 定稿格式：{@code dependency_json.voucherTemplates} 为模板节点数组
     * （{@code fields[]} 按 display_order 升序）；同一快照可打包多个模板（多分类），
     * 字段行取各模板并集——取反只作用于原凭证分录 attrs 中实际出现的 field_code。
     * 手工凭证无发布快照：返回空清单，动态字段全复制、仅分录金额取反。
     */
    private List<VoucherTemplateSnapshot> loadTemplateFields(Long ruleReleaseId) {
        if (ruleReleaseId == null) {
            return List.of();
        }
        String dependencyJson = reversalMapper.selectReleaseDependencyJson(ruleReleaseId);
        if (dependencyJson == null || dependencyJson.isBlank()) {
            throw BizException.conflict("POST_REVERSAL_SNAPSHOT_MISSING",
                    "规则发布快照不存在：" + ruleReleaseId);
        }
        try {
            JsonNode root = JSON_MAPPER.readTree(dependencyJson);
            JsonNode templatesNode = root.get(SNAPSHOT_VOUCHER_TEMPLATE_KEY);
            if (templatesNode == null || !templatesNode.isArray() || templatesNode.isEmpty()) {
                throw BizException.conflict("POST_REVERSAL_SNAPSHOT_FIELDS_MISSING",
                        "发布快照缺少凭证表结构清单（键 " + SNAPSHOT_VOUCHER_TEMPLATE_KEY + "）：" + ruleReleaseId);
            }
            List<Map<String, Object>> items = new ArrayList<>();
            for (JsonNode templateNode : templatesNode) {
                JsonNode fieldsNode = templateNode.get("fields");
                if (fieldsNode == null || !fieldsNode.isArray()) {
                    throw BizException.conflict("POST_REVERSAL_SNAPSHOT_FIELDS_MISSING",
                            "发布快照凭证表节点缺少 fields 清单：" + ruleReleaseId);
                }
                fieldsNode.forEach(node -> items.add(JSON_MAPPER.convertValue(node, MAP_TYPE)));
            }
            return VoucherTemplateSnapshot.parse(items);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("发布快照解析失败：" + ruleReleaseId, e);
        }
    }

    /**
     * 复制取反分录（红线 6）：direction 保留、amount 取相反数；
     * {@code reversal_flag} 的 NUMBER/DECIMAL 动态字段取相反数、其余维度复制。
     */
    private List<EntryLineDraft> reverseLines(List<EntryLine> originalLines,
                                              List<VoucherTemplateSnapshot> templateFields) {
        Set<String> reversalNumericFields = templateFields.stream()
                .filter(f -> Boolean.TRUE.equals(f.reversalFlag()))
                .filter(f -> "NUMBER".equals(f.fieldType()) || "DECIMAL".equals(f.fieldType()))
                .map(VoucherTemplateSnapshot::fieldCode)
                .collect(Collectors.toSet());

        List<EntryLineDraft> lines = new ArrayList<>(originalLines.size());
        for (EntryLine line : originalLines) {
            Map<String, String> attrs = parseAttrs(line.attrs());
            for (String code : reversalNumericFields) {
                String value = attrs.get(code);
                if (value != null && !value.isBlank()) {
                    try {
                        attrs.put(code, new BigDecimal(value).negate().toPlainString());
                    } catch (NumberFormatException e) {
                        throw BizException.conflict("POST_REVERSAL_ATTR_NOT_NUMERIC",
                                "反冲字段值非数字（field_code=" + code + "）：" + value);
                    }
                }
            }
            lines.add(new EntryLineDraft(line.subjectId(), line.subjectCode(), line.subjectName(),
                    line.direction(), line.amount().negate(), line.currency(),
                    line.targetRecordId(), line.ruleReleaseId(), attrs.isEmpty() ? null : attrs));
        }
        return lines;
    }

    private Map<String, String> parseAttrs(String attrsJson) {
        if (attrsJson == null || attrsJson.isBlank()) {
            return new LinkedHashMap<>();
        }
        try {
            return JSON_MAPPER.readValue(attrsJson, ATTRS_TYPE);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("分录 attrs 解析失败", e);
        }
    }

    /** 摘要 = 原凭证号 + 原摘要 + 原会计日期（§6.5 条 2；超长截断至列宽 512） */
    private static String reversalSummary(Voucher original) {
        String text = "红冲 %s %s（原会计日期 %s）".formatted(
                original.voucherNo(), original.summary(), original.accountingDate());
        return text.length() > 512 ? text.substring(0, 512) : text;
    }

    // ------------------------------------------------------------- 目标记录联动

    /**
     * 目标记录 A 状态联动（§6.5 条 5）：GENERATED → REV_GENERATED + reversal_date（CAS，红线 5）。
     * 手工凭证（无目标记录）跳过；数据驱动路径的取消记录 B 状态联动由执行批在同一事务完成。
     */
    private void markTargetRecordReversed(Voucher original, ReversalCommand command) {
        if (original.targetRecordId() == null) {
            return;
        }
        TargetRecordStatus status = reversalMapper.selectTargetRecordStatus(original.targetRecordId());
        if (status == null) {
            throw BizException.conflict("POST_REVERSAL_TARGET_MISSING",
                    "目标记录不存在：" + original.targetRecordId());
        }
        if (!"GENERATED".equals(status.accountingStatus())) {
            throw BizException.conflict("POST_REVERSAL_TARGET_STATUS",
                    "目标记录状态非 GENERATED，无法红冲：" + status.accountingStatus());
        }
        if (reversalMapper.markTargetRecordReversed(original.targetRecordId(),
                command.reversalDate(), status.rowVersion()) == 0) {
            throw BizException.conflict("POST_REVERSAL_TARGET_CONCURRENT",
                    "目标记录状态并发变化，红冲中止（事务回滚）");
        }
    }
}
