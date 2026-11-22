package com.fmp.accounting.posting.service;

import com.fmp.accounting.audit.domain.AuditAction;
import com.fmp.accounting.audit.service.AuditService;
import com.fmp.accounting.masterdata.api.VoucherTemplateFieldResponse;
import com.fmp.accounting.masterdata.domain.Subject;
import com.fmp.accounting.masterdata.service.SubjectReadService;
import com.fmp.accounting.masterdata.service.VoucherTemplateService;
import com.fmp.accounting.posting.domain.Direction;
import com.fmp.accounting.posting.domain.EntryLine;
import com.fmp.accounting.posting.domain.EntryLineDraft;
import com.fmp.accounting.posting.domain.EffectiveStatus;
import com.fmp.accounting.posting.domain.PostingResult;
import com.fmp.accounting.posting.domain.ReviewStatus;
import com.fmp.accounting.posting.domain.Voucher;
import com.fmp.accounting.posting.domain.VoucherDraft;
import com.fmp.accounting.posting.domain.VoucherTemplateSnapshot;
import com.fmp.accounting.posting.infra.EntryLineMapper;
import com.fmp.accounting.posting.infra.VoucherMapper;
import com.fmp.accounting.shared.api.BizException;
import com.fmp.accounting.shared.support.CanonicalJson;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 手工凭证服务（P4-11；概要设计 §6.6）：兜底录入（按凭证表定义动态校验）+ 复核原子生效。
 *
 * <p>保存即逐字段校验（必输/类型/长度/精度，凭证表定义）+ 按凭证同币种借贷平衡
 * （{@link VoucherPostingService#post} 应用层校验，不平整单拒绝）→ PENDING + INACTIVE
 * 可查不进汇总（红线 2）；复核通过同一事务 APPROVED + EFFECTIVE（CAS：凭证版本 +
 * PENDING 前置）+ 投影 APPLY（projection_ledger 幂等，ATS-4 通过只应用一次）；驳回仅改复核
 * 状态不产生投影，可编辑重提；已生效凭证不可直接编辑（只能红冲/回滚）。
 *
 * <p>分录要素保留字段口径（P4-06 裁决沿用）：AMOUNT（SUM DECIMAL）→ 分录金额（绝对值，
 * attrs 保留按方向带符号原值）、DIRECTION → 借贷方向、SUBJECT → 科目编码（末级+生效）、
 * SUMMARY → 凭证头摘要（首行值）；其余动态字段按凭证表定义逐字段校验进 attrs。
 */
@Service
public class ManualVoucherService {

    private static final String FIELD_AMOUNT = "AMOUNT";
    private static final String FIELD_DIRECTION = "DIRECTION";
    private static final String FIELD_SUBJECT = "SUBJECT";
    private static final String FIELD_SUMMARY = "SUMMARY";

    private final VoucherPostingService voucherPostingService;
    private final ProjectionService projectionService;
    private final VoucherMapper voucherMapper;
    private final EntryLineMapper entryLineMapper;
    private final VoucherTemplateService voucherTemplateService;
    private final SubjectReadService subjectReadService;
    private final com.fmp.accounting.audit.service.AttachmentService attachmentService;
    private final AuditService auditService;

    public ManualVoucherService(VoucherPostingService voucherPostingService,
                                ProjectionService projectionService,
                                VoucherMapper voucherMapper,
                                EntryLineMapper entryLineMapper,
                                VoucherTemplateService voucherTemplateService,
                                SubjectReadService subjectReadService,
                                com.fmp.accounting.audit.service.AttachmentService attachmentService,
                                AuditService auditService) {
        this.voucherPostingService = voucherPostingService;
        this.projectionService = projectionService;
        this.voucherMapper = voucherMapper;
        this.entryLineMapper = entryLineMapper;
        this.voucherTemplateService = voucherTemplateService;
        this.subjectReadService = subjectReadService;
        this.attachmentService = attachmentService;
        this.auditService = auditService;
    }

    // ------------------------------------------------------------- 命令模型

    /** 手工凭证分录行命令（金额一律 BigDecimal 十进制，红线 1） */
    public record ManualLineCommand(
            String subjectCode,
            String direction,
            BigDecimal amount,
            String summary,
            Map<String, String> extraAttrs) {
    }

    /** 手工凭证保存/编辑命令（编辑复用同一校验链；attachmentIds 为临时附件确认绑定） */
    public record ManualVoucherCommand(
            Long voucherTemplateId,
            LocalDate accountingDate,
            String summary,
            String currency,
            List<ManualLineCommand> lines,
            List<Long> attachmentIds,
            String requestId,
            String createdBy) {
    }

    /** 保存/编辑结果：凭证主键与凭证号（MAN 族独立编号） */
    public record ManualVoucherResult(Long voucherId, String voucherNo) {
    }

    // ------------------------------------------------------------- 保存与编辑

    /**
     * 保存手工凭证：逐字段校验 + 借贷平衡（不平整单拒绝）→ PENDING + INACTIVE + MAN 编号；
     * 临时附件随本事务确认绑定（§11.3：事务提交后确认，失败由定时清理兜底）。
     */
    @Transactional
    public ManualVoucherResult save(ManualVoucherCommand command) {
        List<EntryLineDraft> lines = buildLines(command);
        PostingResult posted = voucherPostingService.post(new VoucherDraft(
                com.fmp.accounting.posting.domain.SourceType.MANUAL,
                com.fmp.accounting.posting.domain.VoucherFamily.MAN,
                com.fmp.accounting.posting.domain.EntryKind.NORMAL,
                command.accountingDate(), command.summary(),
                null, null, null, null, null,
                templateSnapshot(command.voucherTemplateId()),
                command.createdBy(), lines));
        voucherMapper.updateVoucherTemplateId(posted.voucherId(), command.voucherTemplateId());
        confirmAttachments(command.attachmentIds(), posted.voucherId());
        auditService.append(command.createdBy(), AuditAction.CREATE, "VOUCHER",
                String.valueOf(posted.voucherId()), null,
                CanonicalJson.serialize(Map.of("voucherNo", posted.voucherNo(),
                        "reviewStatus", "PENDING", "effectiveStatus", "INACTIVE")),
                command.requestId(), null);
        return new ManualVoucherResult(posted.voucherId(), posted.voucherNo());
    }

    /**
     * 编辑重提：仅 PENDING/REJECTED 未生效手工凭证（已生效只能红冲/回滚）；
     * 同事务更新摘要、替换分录行、复位 PENDING 并清驳回原因；临时附件重新确认绑定。
     */
    @Transactional
    public ManualVoucherResult edit(Long voucherId, ManualVoucherCommand command) {
        Voucher voucher = voucherPostingService.queryVoucher(voucherId)
                .orElseThrow(() -> BizException.notFound("POST_VOUCHER_NOT_FOUND", "凭证不存在：" + voucherId));
        requireEditable(voucher);
        List<EntryLineDraft> lines = buildLines(command);

        if (voucherMapper.casEditResubmit(voucherId, command.summary(), voucher.rowVersion()) == 0) {
            throw BizException.conflict("POST_VOUCHER_CONCURRENT_EDIT",
                    "凭证状态并发变化或已生效，不可编辑：" + voucherId);
        }
        entryLineMapper.deleteByVoucherId(voucherId);
        entryLineMapper.insertBatch(rebuildLines(voucherId, lines));
        voucherMapper.updateVoucherTemplateId(voucherId, command.voucherTemplateId());
        confirmAttachments(command.attachmentIds(), voucherId);
        auditService.append(command.createdBy(), AuditAction.UPDATE, "VOUCHER",
                String.valueOf(voucherId),
                CanonicalJson.serialize(Map.of("reviewStatus", voucher.reviewStatus().name())),
                CanonicalJson.serialize(Map.of("reviewStatus", "PENDING")),
                command.requestId(), null);
        return new ManualVoucherResult(voucherId, voucher.voucherNo());
    }

    // ------------------------------------------------------------- 复核

    /**
     * 复核通过（同一事务）：PENDING → APPROVED + INACTIVE → EFFECTIVE（CAS：版本 + 前置状态）
     * + 投影 APPLY（ledger 幂等，ATS-4 通过只应用一次）+ 审计。
     */
    @Transactional
    public Long approve(Long voucherId, String operator, String requestId) {
        Voucher voucher = loadManualVoucher(voucherId);
        if (voucherMapper.casReviewApprove(voucherId, voucher.rowVersion(), operator) == 0) {
            throw BizException.conflict("POST_VOUCHER_REVIEW_CONCURRENT",
                    "凭证已被并发复核或状态前置不匹配（须 PENDING）：" + voucherId);
        }
        projectionService.apply(voucherId, dimensionValues(voucherId));
        auditService.append(operator, AuditAction.REVIEW, "VOUCHER",
                String.valueOf(voucherId),
                CanonicalJson.serialize(Map.of("reviewStatus", "PENDING", "effectiveStatus", "INACTIVE")),
                CanonicalJson.serialize(Map.of("reviewStatus", "APPROVED", "effectiveStatus", "EFFECTIVE")),
                requestId, null);
        return voucherId;
    }

    /**
     * 驳回：仅改复核状态 PENDING → REJECTED + 驳回原因（不产生投影，可编辑重提）。
     */
    @Transactional
    public Long reject(Long voucherId, String reason, String operator, String requestId) {
        Voucher voucher = loadManualVoucher(voucherId);
        if (voucherMapper.casReviewReject(voucherId, voucher.rowVersion(), reason, operator) == 0) {
            throw BizException.conflict("POST_VOUCHER_REVIEW_CONCURRENT",
                    "凭证已被并发复核或状态前置不匹配（须 PENDING）：" + voucherId);
        }
        auditService.append(operator, AuditAction.REVIEW, "VOUCHER",
                String.valueOf(voucherId),
                CanonicalJson.serialize(Map.of("reviewStatus", "PENDING")),
                CanonicalJson.serialize(Map.of("reviewStatus", "REJECTED", "rejectReason", reason)),
                requestId, null);
        return voucherId;
    }

    // ------------------------------------------------------------- 校验与构建

    /**
     * 分录构建与逐字段校验（凭证表定义 + 保留字段口径）：科目末级生效、方向合法、金额为正、
     * 动态字段必输/类型/长度/精度；金额字段 attrs 按方向带符号（与生成凭证口径一致）。
     */
    private List<EntryLineDraft> buildLines(ManualVoucherCommand command) {
        List<VoucherTemplateSnapshot> template = templateSnapshot(command.voucherTemplateId());
        List<EntryLineDraft> lines = new ArrayList<>();
        int lineNo = 1;
        for (ManualLineCommand line : command.lines()) {
            Direction direction = switch (line.direction() == null ? "" : line.direction().trim().toUpperCase()) {
                case "DR", "DEBIT" -> Direction.DEBIT;
                case "CR", "CREDIT" -> Direction.CREDIT;
                default -> throw BizException.badRequest("POST_MANUAL_DIRECTION_INVALID",
                        "第 " + lineNo + " 行借贷方向非法（须 DR/CR）：" + line.direction());
            };
            if (line.amount() == null || line.amount().signum() <= 0) {
                throw BizException.badRequest("POST_MANUAL_AMOUNT_INVALID",
                        "第 " + lineNo + " 行金额必须为正数（红线 1）：" + line.amount());
            }
            if (line.amount().scale() > 2) {
                throw BizException.badRequest("POST_MANUAL_AMOUNT_PRECISION",
                        "第 " + lineNo + " 行金额小数位超限（最多 2 位）");
            }
            Subject subject = subjectReadService.findByCode(line.subjectCode()).orElse(null);
            if (subject == null) {
                throw BizException.badRequest("POST_MANUAL_SUBJECT_MISSING",
                        "第 " + lineNo + " 行科目不存在（编码 " + line.subjectCode() + "）");
            }
            if (subject.level() == null || subject.level() != 3) {
                throw BizException.badRequest("POST_MANUAL_SUBJECT_NOT_LEAF",
                        "第 " + lineNo + " 行科目非末级（编码 " + line.subjectCode() + "）——分录只落末级科目");
            }
            if (!"FROZEN".equals(subject.status())
                    || command.accountingDate().isBefore(subject.effectiveFrom() == null ? LocalDate.MIN : subject.effectiveFrom())
                    || (subject.effectiveTo() != null && !command.accountingDate().isBefore(subject.effectiveTo()))) {
                throw BizException.badRequest("POST_MANUAL_SUBJECT_INEFFECTIVE",
                        "第 " + lineNo + " 行科目在会计日期未生效（编码 " + line.subjectCode() + "）");
            }

            // 动态字段 attrs：保留字段服务端构建（口径防绕过），其余按命令逐字段校验
            Map<String, String> attrs = new LinkedHashMap<>();
            for (VoucherTemplateSnapshot field : template) {
                String value = switch (field.fieldCode()) {
                    case FIELD_AMOUNT -> direction == Direction.DEBIT
                            ? line.amount().toPlainString() : line.amount().negate().toPlainString();
                    case FIELD_DIRECTION -> line.direction().trim().toUpperCase();
                    case FIELD_SUBJECT -> line.subjectCode();
                    case FIELD_SUMMARY -> line.summary() == null ? "" : line.summary();
                    default -> line.extraAttrs() == null ? null : line.extraAttrs().get(field.fieldCode());
                };
                validateFieldValue(lineNo, field, value);
                if (value != null) {
                    attrs.put(field.fieldCode(), value);
                }
            }
            lines.add(new EntryLineDraft(subject.id(), subject.code(), subject.name(), direction,
                    line.amount(), command.currency() == null || command.currency().isBlank()
                            ? "CNY" : command.currency(),
                    null, null, attrs));
            lineNo++;
        }
        return lines;
    }

    /** 单字段校验：必输/类型/长度/精度（凭证表定义，红线 1 十进制字符串） */
    private void validateFieldValue(int lineNo, VoucherTemplateSnapshot field, String value) {
        if (Boolean.TRUE.equals(field.required()) && (value == null || value.isBlank())) {
            throw BizException.badRequest("POST_MANUAL_FIELD_REQUIRED",
                    "第 " + lineNo + " 行必输字段缺失（字段 " + field.fieldCode() + "）");
        }
        if (value == null || value.isBlank()) {
            return;
        }
        String type = field.fieldType() == null ? "CHAR" : field.fieldType();
        switch (type) {
            case "DECIMAL", "NUMBER" -> {
                try {
                    BigDecimal number = new BigDecimal(value);
                    if (field.precision() != null && number.scale() > field.precision()) {
                        throw BizException.badRequest("POST_MANUAL_FIELD_PRECISION",
                                "第 " + lineNo + " 行字段精度超限（字段 " + field.fieldCode()
                                        + "，允许 " + field.precision() + " 位小数）");
                    }
                } catch (NumberFormatException e) {
                    throw BizException.badRequest("POST_MANUAL_FIELD_NOT_NUMERIC",
                            "第 " + lineNo + " 行数值字段非法（字段 " + field.fieldCode() + "，值 " + value + "）");
                }
            }
            case "DATE" -> {
                try {
                    LocalDate.parse(value);
                } catch (Exception e) {
                    throw BizException.badRequest("POST_MANUAL_FIELD_NOT_DATE",
                            "第 " + lineNo + " 行日期字段非法（字段 " + field.fieldCode() + "，值 " + value + "）");
                }
            }
            default -> {
                if (field.length() != null && value.length() > field.length()) {
                    throw BizException.badRequest("POST_MANUAL_FIELD_TOO_LONG",
                            "第 " + lineNo + " 行字段超长（字段 " + field.fieldCode()
                                    + "，长度 " + value.length() + " > " + field.length() + "）");
                }
            }
        }
    }

    /** 复核投影维度（口径 ⑥）：SUM 字段借方行 attrs 绝对值合计（十进制字符串） */
    private Map<String, String> dimensionValues(Long voucherId) {
        Long templateId = voucherMapper.selectVoucherTemplateId(voucherId);
        List<VoucherTemplateFieldResponse> fields = templateId == null
                ? List.of() : voucherTemplateService.listFields(templateId);
        List<EntryLine> lines = voucherPostingService.queryLines(voucherId);
        Map<String, String> dimension = new LinkedHashMap<>();
        for (VoucherTemplateFieldResponse field : fields) {
            boolean summaryField = "SUM".equals(field.summaryMethod())
                    && ("DECIMAL".equals(field.fieldType()) || "NUMBER".equals(field.fieldType()));
            if (!summaryField) {
                continue;
            }
            BigDecimal total = BigDecimal.ZERO;
            for (EntryLine line : lines) {
                if (line.direction() == Direction.DEBIT && line.attrs() != null) {
                    String value = parseAttrs(line.attrs()).get(field.fieldCode());
                    if (value != null && !value.isBlank()) {
                        total = total.add(new BigDecimal(value).abs());
                    }
                }
            }
            dimension.put(field.fieldCode(), total.toPlainString());
        }
        return dimension;
    }

    private Map<String, String> parseAttrs(String attrsJson) {
        try {
            return new com.fasterxml.jackson.databind.ObjectMapper().readValue(attrsJson,
                    new com.fasterxml.jackson.core.type.TypeReference<Map<String, String>>() { });
        } catch (Exception e) {
            throw new IllegalStateException("分录 attrs 解析失败", e);
        }
    }

    private void confirmAttachments(List<Long> attachmentIds, Long voucherId) {
        if (attachmentIds == null || attachmentIds.isEmpty()) {
            return;
        }
        int confirmed = attachmentService.confirm(attachmentIds, "voucher", String.valueOf(voucherId));
        if (confirmed != attachmentIds.size()) {
            throw BizException.conflict("POST_MANUAL_ATTACHMENT_INVALID",
                    "存在已失效或已绑定的附件，保存失败：" + attachmentIds);
        }
    }

    private void requireEditable(Voucher voucher) {
        if (voucher.sourceType() != com.fmp.accounting.posting.domain.SourceType.MANUAL
                || voucher.entryKind() != com.fmp.accounting.posting.domain.EntryKind.NORMAL) {
            throw BizException.badRequest("POST_VOUCHER_NOT_MANUAL",
                    "仅手工正向凭证可编辑：" + voucher.id());
        }
        if (voucher.effectiveStatus() != EffectiveStatus.INACTIVE
                || (voucher.reviewStatus() != ReviewStatus.PENDING
                && voucher.reviewStatus() != ReviewStatus.REJECTED)) {
            throw BizException.badRequest("POST_VOUCHER_NOT_EDITABLE",
                    "已生效/已回滚凭证不可直接编辑（只能红冲/回滚）：" + voucher.id());
        }
    }

    private Voucher loadManualVoucher(Long voucherId) {
        Voucher voucher = voucherPostingService.queryVoucher(voucherId)
                .orElseThrow(() -> BizException.notFound("POST_VOUCHER_NOT_FOUND", "凭证不存在：" + voucherId));
        if (voucher.sourceType() != com.fmp.accounting.posting.domain.SourceType.MANUAL) {
            throw BizException.badRequest("POST_VOUCHER_NOT_MANUAL",
                    "系统凭证无需复核（NOT_REQUIRED）：" + voucherId);
        }
        return voucher;
    }

    private List<VoucherTemplateSnapshot> templateSnapshot(Long templateId) {
        var template = voucherTemplateService.get(templateId);
        if (!"FROZEN".equals(template.status())) {
            throw BizException.badRequest("POST_MANUAL_TEMPLATE_NOT_FROZEN",
                    "凭证表未生效（须 FROZEN）：" + template.code());
        }
        List<VoucherTemplateFieldResponse> fields = voucherTemplateService.listFields(templateId);
        List<Map<String, Object>> rows = new ArrayList<>();
        for (VoucherTemplateFieldResponse field : fields) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("field_code", field.fieldCode());
            row.put("field_name", field.fieldName());
            row.put("field_type", field.fieldType());
            row.put("required", field.required());
            row.put("length", field.length());
            row.put("precision", field.precision());
            row.put("summary_method", field.summaryMethod());
            row.put("reversal_flag", field.reversalFlag());
            row.put("display_order", field.displayOrder());
            rows.add(row);
        }
        return VoucherTemplateSnapshot.parse(rows);
    }

    /** 编辑行重建：行号按序重排（attrs 复用 CanonicalJson 单源序列化） */
    private List<EntryLine> rebuildLines(Long voucherId, List<EntryLineDraft> lines) {
        List<EntryLine> rows = new ArrayList<>(lines.size());
        int lineNo = 1;
        for (EntryLineDraft line : lines) {
            rows.add(new EntryLine(null, voucherId, lineNo++, line.subjectId(),
                    line.subjectCode(), line.subjectName(), line.direction(), line.amount(),
                    line.currency(), line.targetRecordId(), line.ruleReleaseId(),
                    line.attrs() == null ? null : CanonicalJson.serialize(line.attrs()), null));
        }
        return rows;
    }
}
