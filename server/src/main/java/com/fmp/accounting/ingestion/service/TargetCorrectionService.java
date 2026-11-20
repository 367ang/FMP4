package com.fmp.accounting.ingestion.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fmp.accounting.ingestion.api.TargetCorrectionResponse;
import com.fmp.accounting.ingestion.domain.InterfaceDef;
import com.fmp.accounting.ingestion.domain.InterfaceFieldDef;
import com.fmp.accounting.ingestion.domain.InterfaceHeader;
import com.fmp.accounting.ingestion.domain.InterfaceLine;
import com.fmp.accounting.ingestion.domain.InterfaceVersion;
import com.fmp.accounting.ingestion.domain.TargetRecord;
import com.fmp.accounting.ingestion.domain.TargetRecordHistory;
import com.fmp.accounting.ingestion.infra.InterfaceDefMapper;
import com.fmp.accounting.ingestion.infra.InterfaceHeaderMapper;
import com.fmp.accounting.ingestion.infra.InterfaceLineMapper;
import com.fmp.accounting.ingestion.infra.InterfaceVersionMapper;
import com.fmp.accounting.ingestion.infra.TargetRecordHistoryMapper;
import com.fmp.accounting.ingestion.infra.TargetRecordMapper;
import com.fmp.accounting.masterdata.service.ValueSetReadService;
import com.fmp.accounting.rule.domain.FilterEvaluationException;
import com.fmp.accounting.rule.domain.FilterEvaluator;
import com.fmp.accounting.rule.domain.FilterFieldMeta;
import com.fmp.accounting.rule.domain.Release;
import com.fmp.accounting.rule.service.ReleaseSnapshotService;
import com.fmp.accounting.shared.api.BizException;
import com.fmp.accounting.shared.support.TraceContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Map;

/**
 * 显式更正服务（P3-W4-08 / issue #12：不同报文仅在目标 NEW 时按显式更正递增 source_version
 * 并更新目标，概要设计 §7.4）。
 *
 * <p><b>端点</b>：{@code POST /api/v1/ingestion/interface-lines/{lineId}/correction}
 * （内部会话认证链 2，非 HMAC；管理操作）。body 为新的行字段值（record 结构与接收一致：
 * 发布版本 fields[] 的 fieldCode → 值）。
 *
 * <p><b>事务边界（验收 4）</b>：整个更正用例单个 {@code @Transactional} 事务——
 * 「目标 CAS 更新 + tgt_pay_order 按 update_flag 字段更新 + 处理历史追加」同事务提交，
 * 任一步失败（验证 422 / 状态 422 / 并发 CAS 409 / 规则求值异常）整体回滚，
 * 恢复请求前状态，原目标数据不被破坏。
 *
 * <p><b>流程</b>：
 * <ol>
 *   <li>定位行 → 接口 → 当前最新发布版本（interface_version 倒序首行，验证依据）→
 *       新值验证（复用 {@link UpstreamRecordService#validateAndNormalize} 同款口径，
 *       422 一次性完整明细）；</li>
 *   <li>按 source_record_key 定位 target_record → 状态门控：NEW 继续；
 *       GENERATED / REV_GENERATED → 422「已入账/已冲销记录禁止覆盖」（各给明确 message）；
 *       GENERATED_ERROR → 422 提示先执行错误回滚到 NEW（P4 回滚功能本票不实现）；
 *       其余未来状态一律默认禁止；</li>
 *   <li>规则快照（lead 裁决）：按 target_record_history 的 operation=INSERT 记录反查
 *       首次写入该目标的 data_rule（目标字段语义由首次写入规则决定），执行材料取
 *       该规则当前最新发布快照（{@code rule_release} version_no 倒序首行，不回查草稿，
 *       红线 4）；无 INSERT 历史 → 422；快照 {@code updateExisting=false} → 409
 *       「规则声明为仅插入」；</li>
 *   <li>同哈希幂等（CAS 前）：本次更正体行哈希（与 interface_line.payload_hash 同源表达式）
 *       与最新一条历史记录 input_line_hash（无论 INSERT/CORRECTION，代表当前已应用到
 *       目标的输入）相同 → 幂等返回原结果（source_version/updatedFields 取当前值，
 *       附 message「同哈希更正，返回原处理结果」），不执行 CAS、不递增版本、不写历史——
 *       版本是内容版本，重复提交不得虚增版本；无历史 → 正常流程兜底；</li>
 *   <li>重执行规则链（复用 {@link TargetFieldEvaluator}，与同步批共用）：筛选门控
 *       （row=新值+头值，未命中 → 422 拒绝，目标不动——source_version 是内容版本，
 *       字段未变不递增）→ 字段传递三型 → 符号 → 金额解析；</li>
 *   <li>写目标（同事务）：{@code target_record} 条件更新（前置 accounting_status='NEW'
 *       AND row_version CAS，0 行 → 409 并发冲突）source_version+1；
 *       {@code tgt_pay_order} 按 update_flag=true 字段更新（金额 NUMERIC(28,2)，
 *       scale&gt;2 前置拒绝沿用 07 防护口径）；</li>
 *   <li>历史：追加 {@code target_record_history}（operation=CORRECTION、
 *       input_line_hash=新值行哈希【与 interface_line.payload_hash 同源表达式】、
 *       rule_release_id=本次执行快照版本、operator）；</li>
 *   <li>响应：目标记录摘要（source_version、更新字段、traceId）。</li>
 * </ol>
 *
 * <p>remark 语义不变：target_record.remark 只存当前错误摘要（历史职责由
 * target_record_history 承接）；更正不修改 interface_line 行状态（更正是目标层操作）。
 */
@Service
public class TargetCorrectionService {

    private static final Logger log = LoggerFactory.getLogger(TargetCorrectionService.class);

    /** 目标记录入账状态（V14）：仅 NEW 允许显式更正 */
    private static final String ACCOUNTING_STATUS_NEW = "NEW";

    /** 处理历史操作类型（V19）：显式更正 */
    private static final String OPERATION_CORRECTION = "CORRECTION";

    /** 处理历史操作人缺省（无登录上下文时，与 ReleaseSnapshotService 口径一致） */
    private static final String OPERATOR_SYSTEM = "system";

    private final InterfaceLineMapper lineMapper;
    private final InterfaceDefMapper interfaceDefMapper;
    private final InterfaceVersionMapper interfaceVersionMapper;
    private final InterfaceHeaderMapper headerMapper;
    private final TargetRecordMapper targetRecordMapper;
    private final TargetRecordHistoryMapper historyMapper;
    private final ReleaseSnapshotService releaseSnapshotService;
    private final DataRuleSnapshotParser snapshotParser;
    private final TargetFieldEvaluator fieldEvaluator;
    private final ValueSetReadService valueSetReadService;
    private final ObjectMapper objectMapper;

    public TargetCorrectionService(InterfaceLineMapper lineMapper,
                                   InterfaceDefMapper interfaceDefMapper,
                                   InterfaceVersionMapper interfaceVersionMapper,
                                   InterfaceHeaderMapper headerMapper,
                                   TargetRecordMapper targetRecordMapper,
                                   TargetRecordHistoryMapper historyMapper,
                                   ReleaseSnapshotService releaseSnapshotService,
                                   DataRuleSnapshotParser snapshotParser,
                                   TargetFieldEvaluator fieldEvaluator,
                                   ValueSetReadService valueSetReadService,
                                   ObjectMapper objectMapper) {
        this.lineMapper = lineMapper;
        this.interfaceDefMapper = interfaceDefMapper;
        this.interfaceVersionMapper = interfaceVersionMapper;
        this.headerMapper = headerMapper;
        this.targetRecordMapper = targetRecordMapper;
        this.historyMapper = historyMapper;
        this.releaseSnapshotService = releaseSnapshotService;
        this.snapshotParser = snapshotParser;
        this.fieldEvaluator = fieldEvaluator;
        this.valueSetReadService = valueSetReadService;
        this.objectMapper = objectMapper;
    }

    /**
     * 显式更正一次（验收 2/3/4）：新值验证 → 状态门控 → 首写规则最新快照重执行 →
     * CAS 写目标 → 追加历史，全用例单事务。
     *
     * @param lineId   接口行 ID（更正定位锚点）
     * @param body     新的行字段值（record 结构与接收一致）
     * @param operator 当前会话用户（空白取缺省 system）
     * @return 目标记录摘要（source_version、更新字段、traceId）
     */
    @Transactional
    public TargetCorrectionResponse correct(Long lineId, JsonNode body, String operator) {
        // 1) 定位行（404）→ 接口 → 当前最新发布版本（验证依据，不回查草稿表）
        InterfaceLine line = lineMapper.findById(lineId);
        if (line == null) {
            throw BizException.notFound("ING_INTERFACE_LINE_NOT_FOUND", "接口记录行不存在：lineId=" + lineId);
        }
        InterfaceDef def = interfaceDefMapper.selectByCode(line.getInterfaceCode())
                .orElseThrow(() -> new IllegalStateException("接口不存在（接收链保证存在）："
                        + line.getInterfaceCode()));
        List<InterfaceVersion> versions = interfaceVersionMapper.selectByInterfaceId(def.id());
        if (versions.isEmpty()) {
            throw BizException.unprocessable("ING_CORRECTION_INTERFACE_NOT_PUBLISHED",
                    "接口无已发布版本，无法更正：" + line.getInterfaceCode(), Map.of());
        }
        List<InterfaceFieldDef> fields = UpstreamRecordService.parsePublishedFields(
                objectMapper, versions.get(0).contentJson());
        var validation = UpstreamRecordService.validateAndNormalize("LINE", body, fields,
                UpstreamRecordService.loadValueSetItems(valueSetReadService, fields));
        if (!validation.errors().isEmpty()) {
            throw BizException.unprocessable("ING_CORRECTION_VALUES_INVALID",
                    "更正值验证失败（一次性完整明细见 details.errors）",
                    Map.of("errors", List.copyOf(validation.errors())));
        }

        // 2) 定位目标 → 状态门控（验收 3：已生成/已冲销禁止覆盖；GENERATED_ERROR 提示先错误回滚）
        TargetRecord target = targetRecordMapper.findBySourceRecordKey(line.getSourceRecordKey());
        if (target == null) {
            throw BizException.unprocessable("ING_CORRECTION_TARGET_NOT_FOUND",
                    "目标记录不存在，无可更正对象：source_record_key=" + line.getSourceRecordKey(), Map.of());
        }
        requireCorrectableStatus(target);

        // 3) 规则快照（lead 裁决）：历史 INSERT 记录反查首次写入规则 → 该规则当前最新发布快照
        TargetRecordHistory insertHistory = historyMapper.selectInsertByTargetId(target.getId());
        if (insertHistory == null) {
            throw BizException.unprocessable("ING_CORRECTION_NO_INSERT_HISTORY",
                    "目标无首次写入规则记录，无法确定更正规则：targetId=" + target.getId()
                            + "（来源版本控制启用前的历史目标记录不支持更正）", Map.of());
        }
        List<Release> releases = releaseSnapshotService.listSnapshots(
                DataRuleReleaseService.SNAPSHOT_CONFIG_TYPE, insertHistory.getDataRuleId());
        if (releases.isEmpty()) {
            throw new IllegalStateException("数据规则已发布但无快照（发布事务保证快照同写）："
                    + insertHistory.getDataRuleId());
        }
        DataRuleSnapshot snapshot = snapshotParser.toSnapshot(releases.get(0));
        if (!snapshot.updateExisting()) {
            throw BizException.conflict("ING_CORRECTION_INSERT_ONLY",
                    "首次写入规则声明为仅插入（update_existing=false），不允许更正：rule=" + snapshot.code());
        }

        // 3.1) 同哈希幂等：本次更正体哈希与最新一条历史 input_line_hash 相同 = 内容未变，
        //      返回原结果（不执行 CAS、不递增 source_version、不写历史）——版本是内容版本，
        //      重复提交不得虚增版本（与筛选未命中拒绝同一语义依据）
        String inputHash = lineMapper.computePayloadHash(body.toString());
        TargetRecordHistory latestHistory = historyMapper.selectLatestByTargetId(target.getId());
        if (latestHistory != null && latestHistory.getInputLineHash().equals(inputHash)) {
            log.info("显式更正同哈希幂等返回, lineId={}, targetId={}, sourceVersion={}, operator={}",
                    lineId, target.getId(), target.getSourceVersion(),
                    operator == null || operator.isBlank() ? OPERATOR_SYSTEM : operator.trim());
            return new TargetCorrectionResponse(target.getId(), target.getSourceRecordKey(),
                    target.getSourceVersion(), fieldEvaluator.updateFieldCodes(snapshot),
                    TraceContext.currentTraceId() == null ? "" : TraceContext.currentTraceId(),
                    "同哈希更正，返回原处理结果");
        }

        // 4) 重执行规则链（与同步批共用 TargetFieldEvaluator）：row = 原头规范化值 + 新值
        InterfaceHeader header = headerMapper.findById(line.getHeaderId());
        Map<String, Object> row = snapshotParser.mergeRow(
                header == null ? Map.of() : snapshotParser.parseValues(header.getHeaderValues()),
                validation.normalized().toString());
        if (snapshot.filterRoot() != null) {
            boolean matched;
            try {
                List<FilterFieldMeta> filterFieldMetas = snapshotParser.filterFieldMetasOf(versions);
                matched = FilterEvaluator.evaluate(snapshot.filterRoot(), snapshot.filterGroups(),
                        snapshot.filterConditions(), filterFieldMetas, row);
            } catch (FilterEvaluationException e) {
                throw BizException.unprocessable("ING_CORRECTION_RULE_EVALUATION_FAILED",
                        "筛选门控求值失败：" + e.getMessage(), Map.of());
            }
            if (!matched) {
                // lead 裁决：筛选未命中 422 拒绝、目标不动——source_version 是内容版本，字段未变不递增
                throw BizException.unprocessable("ING_CORRECTION_FILTER_NOT_MATCHED",
                        "新值不满足数据规则筛选条件，目标未变更：rule=" + snapshot.code(), Map.of());
            }
        }
        TargetFieldEvaluator.TargetValues values;
        try {
            values = fieldEvaluator.evaluateFields(snapshot, row);
        } catch (TargetFieldEvaluator.SyncFieldException e) {
            throw BizException.unprocessable("ING_CORRECTION_FIELD_INVALID",
                    "更正值按数据规则求值失败（一次性完整明细见 details.errors）",
                    Map.of("errors", List.of(UpstreamRecordService.errorDetail(
                            line.getLineNo(), "records[" + Math.max(line.getLineNo() - 1, 0) + "]",
                            e.targetField(), e.rule(), e.getMessage()))));
        }

        // 5) 写目标（同事务）：前置状态 + row_version CAS（红线 5），递增 source_version
        int cas = targetRecordMapper.correctIfNewBySourceRecordKey(line.getSourceRecordKey(),
                target.getRowVersion());
        if (cas == 0) {
            throw BizException.conflict("ING_TARGET_VERSION_CONFLICT",
                    "目标记录已被并发操作变更（row_version/状态不一致），请刷新后重试："
                            + line.getSourceRecordKey());
        }
        // 同事务重查（本事务行锁保护）：取递增后的 source_version 与新 row_version
        TargetRecord updated = targetRecordMapper.findBySourceRecordKey(line.getSourceRecordKey());
        fieldEvaluator.applyUpdateFields(snapshot, target.getId(), values);

        // 6) 历史：追加 CORRECTION 记录（本次实际输入版本与哈希；rule_release_id=本次执行快照）
        TargetRecordHistory history = new TargetRecordHistory();
        history.setTargetRecordId(target.getId());
        history.setSourceVersion(updated.getSourceVersion());
        history.setOperation(OPERATION_CORRECTION);
        history.setInputLineHash(inputHash);
        history.setRuleReleaseId(snapshot.releaseId());
        history.setDataRuleId(snapshot.ruleId());
        history.setOperator(operator == null || operator.isBlank() ? OPERATOR_SYSTEM : operator.trim());
        historyMapper.insert(history);

        log.info("显式更正完成, lineId={}, targetId={}, sourceVersion={}→{}, rule={}, operator={}",
                lineId, target.getId(), target.getSourceVersion(), updated.getSourceVersion(),
                snapshot.code(), history.getOperator());
        // 7) 响应摘要（traceId 沿用 TraceContext）
        return new TargetCorrectionResponse(updated.getId(), updated.getSourceRecordKey(),
                updated.getSourceVersion(), fieldEvaluator.updateFieldCodes(snapshot),
                TraceContext.currentTraceId() == null ? "" : TraceContext.currentTraceId(), null);
    }

    /** 状态门控（验收 3）：仅 NEW 可更正；各禁止状态给明确 message（未来状态默认禁止） */
    private void requireCorrectableStatus(TargetRecord target) {
        String status = target.getAccountingStatus();
        if (ACCOUNTING_STATUS_NEW.equals(status)) {
            return;
        }
        switch (status) {
            case "GENERATED" -> throw BizException.unprocessable("ING_TARGET_GENERATED_IMMUTABLE",
                    "已入账记录禁止覆盖（accounting_status=GENERATED），不可更正：targetId=" + target.getId(), Map.of());
            case "REV_GENERATED" -> throw BizException.unprocessable("ING_TARGET_REV_GENERATED_IMMUTABLE",
                    "已冲销记录禁止覆盖（accounting_status=REV_GENERATED），不可更正：targetId=" + target.getId(), Map.of());
            case "GENERATED_ERROR" -> throw BizException.unprocessable("ING_TARGET_GENERATED_ERROR",
                    "生成失败记录须先执行错误回滚到 NEW 后再更正（accounting_status=GENERATED_ERROR；"
                            + "错误回滚功能归 P4 账务处理域）：targetId=" + target.getId(), Map.of());
            default -> throw BizException.unprocessable("ING_TARGET_STATE_IMMUTABLE",
                    "目标当前状态不可更正（仅 NEW 允许）：accounting_status=" + status
                            + ", targetId=" + target.getId(), Map.of());
        }
    }
}
