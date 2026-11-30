package com.fmp.accounting.reporting.service;

import com.fmp.accounting.reporting.api.ReconciliationRow;
import com.fmp.accounting.reporting.domain.ReconciliationDiffType;
import com.fmp.accounting.reporting.domain.ReconciliationSnapshotReader;
import com.fmp.accounting.reporting.infra.ReconciliationAnchorRow;
import com.fmp.accounting.reporting.infra.ReconciliationEntryLineRow;
import com.fmp.accounting.reporting.infra.ReconciliationReportMapper;
import com.fmp.accounting.reporting.infra.ReconciliationVoucherRow;
import com.fmp.accounting.shared.api.BizException;
import com.fmp.accounting.shared.api.PageResponse;
import com.fmp.accounting.shared.support.XlsxExportSupport;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 业财对账查询服务（工单 12，概要设计 §9.2 / ADR-0008）。
 *
 * <p>行 = 事件来源范围内目标记录（锚点，状态全部包含——NEW/GENERATED_ERROR/REV_GENERATED
 * 同样出行，状态列呈现、不以差异 0 伪装闭环）+ 范围内手工凭证（MANUAL 正向，归「财务自录」
 * 来源域，单独成行不做两跳比对）。每行做：
 * <ol>
 *   <li>跳 B（SYSTEM 正向凭证）：解析凭证 rule_release_id 快照 → 金额字段（SUM 数值字段中
 *       display_order 最小者）→ 规则行 sourceField → 期望 = |列值 × symbol|（单字段
 *       SOURCE_FIELD / CONSTANT）对 entry_line.amount 逐分录；MAPPING 或多段 →
 *       {@code AMOUNT_RULE_UNSUPPORTED}（提示项）；</li>
 *   <li>结构差异：缺凭证 / 重复有效正向凭证 / 红冲互链缺失 / 币种不一致 / 借贷不平；</li>
 *   <li>展示指标：借方合计 / 贷方合计 / 净额（§9.2 展示口径，红冲后净额 0——展示不作比对依据）；</li>
 *   <li>状态展示：NEW→未生成、GENERATED_ERROR→生成失败、已回滚行标注；手工凭证只做
 *       借贷平衡与复核状态展示。</li>
 * </ol>
 * 快照经 reporting 自带最小读取器（domain 解析器 + infra 只读 SQL），不依赖 rule/accounting
 * （ArchUnit 边界）。
 *
 * <p>分页在服务层：合并「锚点行 + 手工凭证行」后统一排序分页（范围 ≤31 天限制下行有限，
 * 与余额表口径一致）；行数超限 422（REPORT_RESULT_TOO_LARGE，与 05 的分页保护同款）。
 */
@Service
public class ReconciliationReportService {

    /** 日跨度上限（含首尾，§4.2 与报表口径一致） */
    static final int MAX_DAY_RANGE_DAYS = 31;
    private static final int MAX_PAGE_SIZE = 200;

    /** 视图/列标识符白名单口径（红线 9：表名/列名来自冻结快照而非外部输入，仍做防御校验） */
    private static final String IDENTIFIER = "^[a-z_][a-z0-9_]*$";

    /** 账务状态展示文案（与前端 StatusTag 字典一致；未收录编码沿用原码回显） */
    private static final Map<String, String> STATUS_LABELS = Map.of(
            "NEW", "未生成",
            "GENERATED", "已记账",
            "GENERATED_ERROR", "生成失败",
            "REV_GENERATED", "已红冲");

    /** 手工凭证行状态展示（财务自录来源域；未复核凭证不出差异伪装闭环） */
    private static final String MANUAL_ROW_STATUS = "MANUAL_SOURCE";

    /** 目标表缺省金额/币种列（快照金额字段规则行缺 sourceField 时的兜底口径：PAY_ORDER 形态） */
    private static final String DEFAULT_AMOUNT_COLUMN = "amount";
    private static final String DEFAULT_CURRENCY_COLUMN = "currency";

    private final ReconciliationReportMapper mapper;
    private final XlsxExportSupport exportSupport;

    public ReconciliationReportService(ReconciliationReportMapper mapper, XlsxExportSupport exportSupport) {
        this.mapper = mapper;
        this.exportSupport = exportSupport;
    }

    /**
     * 对账分页查询。
     *
     * @param eventId 会计事件（必填——对账按事件维度）
     * @param dateFrom/dateTo 会计日期范围（≤31 天，缺省当月）
     * @param bizNo 业务单号精确过滤（可空，仅作用于锚点行）
     * @param diffType 差异类型过滤（可空：仅保留含该差异类型的行）
     * @param currency 币种过滤（可空）
     */
    @Transactional(readOnly = true)
    public PageResponse<ReconciliationRow> page(Long eventId, String dateFrom, String dateTo,
                                                String bizNo, String diffType, String currency,
                                                Integer page, Integer pageSize) {
        if (eventId == null) {
            throw BizException.badRequest("REPORT_EVENT_REQUIRED", "eventId 必填（对账按会计事件维度）");
        }
        LocalDate[] range = resolveDayRange(dateFrom, dateTo);
        String dt = normalize(diffType);
        if (dt != null) {
            try {
                ReconciliationDiffType.valueOf(dt);
            } catch (IllegalArgumentException e) {
                throw BizException.badRequest("REPORT_DIFF_TYPE_INVALID", "diffType 非法：" + dt);
            }
        }
        int p = page == null ? 1 : page;
        int size = pageSize == null ? 20 : pageSize;
        if (p < 1 || size < 1 || size > MAX_PAGE_SIZE) {
            throw BizException.badRequest("REPORT_PAGE_INVALID",
                    "page 最小为 1，pageSize 取值 1～" + MAX_PAGE_SIZE);
        }

        // 事件最新冻结快照（对账按事件维度；来源视图与金额/币种列名由配置推出，红线 4）
        Long releaseId = mapper.selectLatestReleaseId(eventId);
        if (releaseId == null) {
            throw BizException.notFound("REPORT_EVENT_NOT_FROZEN",
                    "会计事件无冻结快照（eventId=" + eventId + "）——无法推导对账范围与列");
        }
        ReconciliationSnapshotReader.Snapshot snapshot = ReconciliationSnapshotReader.parse(
                mapper.selectContentJson(releaseId), mapper.selectDependencyJson(releaseId));
        String view = requireIdentifier(snapshot.baseView(), "baseView");
        String amountColumn = DEFAULT_AMOUNT_COLUMN;
        for (ReconciliationSnapshotReader.FieldRule rule : snapshot.amountFieldRules()) {
            if ("SOURCE_FIELD".equals(rule.valueMethod()) && rule.sourceField() != null) {
                amountColumn = requireIdentifier(rule.sourceField(), "sourceField");
                break;
            }
        }

        long anchorTotal = mapper.countAnchors(view, amountColumn, DEFAULT_CURRENCY_COLUMN,
                range[0], range[1], normalize(bizNo), normalize(currency));
        long manualTotal = mapper.countManualVouchers(range[0], range[1], normalize(currency));
        ensureResultLimit(anchorTotal + manualTotal);
        List<ReconciliationRow> rows = new ArrayList<>();
        if (anchorTotal > 0) {
            List<ReconciliationAnchorRow> anchors = mapper.selectAnchors(
                    view, amountColumn, DEFAULT_CURRENCY_COLUMN,
                    range[0], range[1], normalize(bizNo), normalize(currency),
                    (p - 1) * size, size);
            rows.addAll(buildAnchorRows(anchors));
        }
        if (manualTotal > 0) {
            List<ReconciliationVoucherRow> manuals = mapper.selectManualVouchers(
                    range[0], range[1], normalize(currency),
                    (p - 1) * size, size);
            rows.addAll(buildManualRows(manuals));
        }
        if (dt != null) {
            rows = rows.stream().filter(r -> r.diffTypes().contains(dt)).toList();
        }
        return new PageResponse<>(anchorTotal + manualTotal, p, size, rows);
    }

    // ------------------------------------------------------------- 锚点行（系统侧）

    private List<ReconciliationRow> buildAnchorRows(List<ReconciliationAnchorRow> anchors) {
        if (anchors.isEmpty()) {
            return List.of();
        }
        List<Long> recordIds = anchors.stream().map(ReconciliationAnchorRow::getTargetRecordId).toList();
        List<ReconciliationVoucherRow> vouchers = mapper.selectVouchers(recordIds);
        Map<Long, ReconciliationVoucherRow> voucherById = new HashMap<>();
        // 正向凭证 → 目标记录；冲销凭证经互链归集到原凭证（正向）的锚点行
        Map<Long, List<ReconciliationVoucherRow>> vouchersByRecord = new HashMap<>();
        for (ReconciliationVoucherRow v : vouchers) {
            voucherById.put(v.getVoucherId(), v);
            if (v.getTargetRecordId() != null) {
                vouchersByRecord.computeIfAbsent(v.getTargetRecordId(), k -> new ArrayList<>()).add(v);
            } else if (v.getReversalOfVoucherId() != null) {
                ReconciliationVoucherRow original = voucherById.get(v.getReversalOfVoucherId());
                if (original != null && original.getTargetRecordId() != null) {
                    vouchersByRecord.computeIfAbsent(original.getTargetRecordId(), k -> new ArrayList<>()).add(v);
                }
            }
        }

        Map<Long, List<ReconciliationEntryLineRow>> linesByVoucher = loadLines(vouchers);

        List<ReconciliationRow> rows = new ArrayList<>();
        for (ReconciliationAnchorRow anchor : anchors) {
            rows.add(buildAnchorRow(anchor,
                    vouchersByRecord.getOrDefault(anchor.getTargetRecordId(), List.of()),
                    voucherById, linesByVoucher));
        }
        return rows;
    }

    /** 单锚点行：跳 B + 结构差异 + 展示指标 + 状态展示 */
    private ReconciliationRow buildAnchorRow(ReconciliationAnchorRow anchor,
                                             List<ReconciliationVoucherRow> vouchers,
                                             Map<Long, ReconciliationVoucherRow> voucherById,
                                             Map<Long, List<ReconciliationEntryLineRow>> linesByVoucher) {
        List<String> diffs = new ArrayList<>();
        List<ReconciliationVoucherRow> effectiveForwards = new ArrayList<>();
        boolean rolledBack = false;
        for (ReconciliationVoucherRow v : vouchers) {
            if ("NORMAL".equals(v.getEntryKind()) && "EFFECTIVE".equals(v.getEffectiveStatus())) {
                effectiveForwards.add(v);
            }
            if ("ROLLED_BACK".equals(v.getEffectiveStatus())) {
                rolledBack = true;
            }
        }

        // ---- 结构差异 ----
        if ("GENERATED".equals(anchor.getAccountingStatus()) && effectiveForwards.isEmpty()) {
            diffs.add(ReconciliationDiffType.MISSING_VOUCHER.name());
        }
        if (effectiveForwards.size() > 1) {
            diffs.add(ReconciliationDiffType.DUPLICATE_VOUCHER.name());
        }
        for (ReconciliationVoucherRow v : vouchers) {
            if ("REVERSAL".equals(v.getEntryKind()) && "EFFECTIVE".equals(v.getEffectiveStatus())) {
                // 红冲互链：reversal_of_voucher_id 为空或指向不存在/非有效凭证 → 差异
                ReconciliationVoucherRow original = v.getReversalOfVoucherId() == null
                        ? null : voucherById.get(v.getReversalOfVoucherId());
                if (original == null || !"EFFECTIVE".equals(original.getEffectiveStatus())) {
                    diffs.add(ReconciliationDiffType.REVERSAL_LINK_MISSING.name());
                }
            }
        }

        // ---- 展示指标（有效正向凭证）与币种/借贷结构检查 ----
        BigDecimal debit = BigDecimal.ZERO;
        BigDecimal credit = BigDecimal.ZERO;
        for (ReconciliationVoucherRow v : effectiveForwards) {
            for (ReconciliationEntryLineRow line : linesByVoucher.getOrDefault(v.getVoucherId(), List.of())) {
                BigDecimal amount = nvl(line.getAmount());
                if ("DEBIT".equals(line.getDirection())) {
                    debit = debit.add(amount);
                } else {
                    credit = credit.add(amount);
                }
                // 币种一致性：分录币种 ≠ 目标行 currency 列
                if (anchor.getCurrency() != null && line.getCurrency() != null
                        && !anchor.getCurrency().equals(line.getCurrency())) {
                    diffs.add(ReconciliationDiffType.CURRENCY_MISMATCH.name());
                }
            }
            if (unbalanced(v, linesByVoucher)) {
                diffs.add(ReconciliationDiffType.UNBALANCED.name());
            }
        }

        // ---- 跳 B（SYSTEM 有效正向凭证逐分录；多张有效正向凭证时逐张比对）----
        ReconciliationVoucherRow forward = effectiveForwards.isEmpty() ? null : effectiveForwards.get(0);
        for (ReconciliationVoucherRow v : effectiveForwards) {
            if (!"SYSTEM".equals(v.getSourceType())) {
                continue;
            }
            String hop = hopB(anchor, v, linesByVoucher);
            if (hop != null) {
                diffs.add(hop);
            }
        }

        // ---- 状态展示（NEW/GENERATED_ERROR/已回滚以状态列呈现，§9.2-4）----
        String status = anchor.getAccountingStatus();
        String statusLabel = STATUS_LABELS.getOrDefault(status, status);

        return new ReconciliationRow(
                anchor.getTargetRecordId(),
                anchor.getBizNo(),
                anchor.getAccountingDate() == null ? null : anchor.getAccountingDate().toString(),
                status, statusLabel,
                anchor.getReversalStatus(), rolledBack, anchor.getRemark(),
                forward == null ? null : forward.getVoucherNo(),
                forward == null || forward.getAccountingDate() == null
                        ? null : forward.getAccountingDate().toString(),
                plain(debit), plain(credit), plain(debit.subtract(credit)),
                distinct(diffs),
                null, // 业务值（跳 A）——工单 13 填充
                anchor.getAmount() == null ? null : plain(anchor.getAmount()),
                effectiveForwards.isEmpty() ? null : plain(debit),
                false, null, null);
    }

    /**
     * 跳 B 比对（单锚点行 × SYSTEM 有效正向凭证）：解析该凭证 rule_release_id 快照，
     * 金额字段判定（模板 SUM 数值字段 display_order 最小）→ 规则行 → 期望 = |列值 × symbol|
     * 对 entry_line.amount 逐分录；MAPPING / 多段（该凭证字段规则行数 >1）→ 提示项。
     *
     * @return 差异类型名；null 表示一致或无可比对（无金额列等）
     */
    private String hopB(ReconciliationAnchorRow anchor, ReconciliationVoucherRow forward,
                        Map<Long, List<ReconciliationEntryLineRow>> linesByVoucher) {
        List<ReconciliationEntryLineRow> lines = linesByVoucher.getOrDefault(forward.getVoucherId(), List.of());
        Long releaseId = forward.getRuleReleaseId();
        if (releaseId == null && !lines.isEmpty()) {
            releaseId = lines.get(0).getRuleReleaseId();
        }
        if (releaseId == null) {
            // 分录缺规则快照（直插数据等）：无法沿配置比对 → 提示项
            return ReconciliationDiffType.AMOUNT_RULE_UNSUPPORTED.name();
        }
        ReconciliationSnapshotReader.Snapshot snapshot = ReconciliationSnapshotReader.parse(
                mapper.selectContentJson(releaseId), mapper.selectDependencyJson(releaseId));
        String amountField = snapshot.amountFieldCode();
        if (amountField == null || anchor.getAmount() == null) {
            return ReconciliationDiffType.AMOUNT_RULE_UNSUPPORTED.name();
        }
        List<ReconciliationSnapshotReader.FieldRule> rules = snapshot.amountFieldRules();
        if (rules.size() != 1) {
            // 多段拼接（规则行数 >1）或无规则行：无法沿配置比对（提示项）
            return ReconciliationDiffType.AMOUNT_RULE_UNSUPPORTED.name();
        }
        ReconciliationSnapshotReader.FieldRule rule = rules.get(0);
        if (!"SOURCE_FIELD".equals(rule.valueMethod()) && !"CONSTANT".equals(rule.valueMethod())) {
            // MAPPING：值集映射无法沿配置比对（提示项）
            return ReconciliationDiffType.AMOUNT_RULE_UNSUPPORTED.name();
        }
        BigDecimal expected = "CONSTANT".equals(rule.valueMethod())
                ? new BigDecimal(rule.constantValue())
                : anchor.getAmount();
        if ("-1".equals(rule.symbol())) {
            expected = expected.negate();
        }
        expected = expected.abs();
        for (ReconciliationEntryLineRow line : lines) {
            if (nvl(line.getAmount()).compareTo(expected) != 0) {
                return ReconciliationDiffType.TARGET_VOUCHER_MISMATCH.name();
            }
        }
        return null;
    }

    // ------------------------------------------------------------- 手工凭证行（财务自录来源域）

    /** 手工凭证行：只做借贷平衡与复核状态展示，不做两跳比对（无业务源单，§9.2-6） */
    private List<ReconciliationRow> buildManualRows(List<ReconciliationVoucherRow> manuals) {
        if (manuals.isEmpty()) {
            return List.of();
        }
        Map<Long, List<ReconciliationEntryLineRow>> linesByVoucher = loadLines(manuals);
        List<ReconciliationRow> rows = new ArrayList<>();
        for (ReconciliationVoucherRow manual : manuals) {
            rows.add(buildManualRow(manual, linesByVoucher));
        }
        return rows;
    }

    private ReconciliationRow buildManualRow(ReconciliationVoucherRow manual,
                                             Map<Long, List<ReconciliationEntryLineRow>> linesByVoucher) {
        List<String> diffs = new ArrayList<>();
        BigDecimal debit = BigDecimal.ZERO;
        BigDecimal credit = BigDecimal.ZERO;
        // 指标与平衡检查只对 EFFECTIVE（已复核）行；未复核（PENDING+INACTIVE）不进有效口径（红线 2）
        boolean effective = "EFFECTIVE".equals(manual.getEffectiveStatus());
        if (effective) {
            for (ReconciliationEntryLineRow line : linesByVoucher.getOrDefault(manual.getVoucherId(), List.of())) {
                BigDecimal amount = nvl(line.getAmount());
                if ("DEBIT".equals(line.getDirection())) {
                    debit = debit.add(amount);
                } else {
                    credit = credit.add(amount);
                }
            }
            if (unbalanced(manual, linesByVoucher)) {
                diffs.add(ReconciliationDiffType.UNBALANCED.name());
            }
        }
        return new ReconciliationRow(
                null, null,
                manual.getAccountingDate() == null ? null : manual.getAccountingDate().toString(),
                MANUAL_ROW_STATUS, "财务自录",
                "NONE", false, null,
                manual.getVoucherNo(),
                manual.getAccountingDate() == null ? null : manual.getAccountingDate().toString(),
                plain(debit), plain(credit), plain(debit.subtract(credit)),
                diffs,
                null, null, null,
                true, manual.getCreatedBy(), manual.getReviewStatus());
    }

    // ------------------------------------------------------------- 辅助

    /** 分录行按凭证装载 */
    private Map<Long, List<ReconciliationEntryLineRow>> loadLines(List<ReconciliationVoucherRow> vouchers) {
        Map<Long, List<ReconciliationEntryLineRow>> linesByVoucher = new HashMap<>();
        if (vouchers.isEmpty()) {
            return linesByVoucher;
        }
        List<Long> voucherIds = vouchers.stream().map(ReconciliationVoucherRow::getVoucherId).toList();
        for (ReconciliationEntryLineRow line : mapper.selectEntryLines(voucherIds)) {
            linesByVoucher.computeIfAbsent(line.getVoucherId(), k -> new ArrayList<>()).add(line);
        }
        return linesByVoucher;
    }

    /** 借贷平衡（同凭证同币种）：借方合计 ≠ 贷方合计 */
    private boolean unbalanced(ReconciliationVoucherRow voucher,
                              Map<Long, List<ReconciliationEntryLineRow>> linesByVoucher) {
        Map<String, BigDecimal[]> sums = new HashMap<>();
        for (ReconciliationEntryLineRow line : linesByVoucher.getOrDefault(voucher.getVoucherId(), List.of())) {
            BigDecimal[] pair = sums.computeIfAbsent(line.getCurrency(), k -> new BigDecimal[2]);
            pair[0] = pair[0] == null ? BigDecimal.ZERO : pair[0];
            pair[1] = pair[1] == null ? BigDecimal.ZERO : pair[1];
            if ("DEBIT".equals(line.getDirection())) {
                pair[0] = pair[0].add(nvl(line.getAmount()));
            } else {
                pair[1] = pair[1].add(nvl(line.getAmount()));
            }
        }
        for (BigDecimal[] pair : sums.values()) {
            if (pair[0].compareTo(pair[1]) != 0) {
                return true;
            }
        }
        return false;
    }

    /** 差异类型去重保序 */
    private static List<String> distinct(List<String> diffs) {
        Set<String> seen = new HashSet<>();
        List<String> out = new ArrayList<>();
        for (String d : diffs) {
            if (seen.add(d)) {
                out.add(d);
            }
        }
        return out;
    }

    /** 日范围：yyyy-MM-dd，缺省当月整月；跨度 ≤31 天（含首尾），颠倒拒绝 */
    private LocalDate[] resolveDayRange(String from, String to) {
        LocalDate today = LocalDate.now();
        LocalDate defaultFrom = today.withDayOfMonth(1);
        LocalDate defaultTo = today.withDayOfMonth(today.lengthOfMonth());
        LocalDate f = parseDate(from, defaultFrom);
        LocalDate t = parseDate(to, defaultTo);
        if (f.isAfter(t)) {
            throw BizException.badRequest("REPORT_RANGE_REVERSED", "开始日期不能晚于结束日期");
        }
        long days = t.toEpochDay() - f.toEpochDay() + 1;
        if (days > MAX_DAY_RANGE_DAYS) {
            throw BizException.badRequest("REPORT_RANGE_TOO_WIDE",
                    "日期范围最多 " + MAX_DAY_RANGE_DAYS + " 天（当前 " + days + " 天），请缩小查询范围");
        }
        return new LocalDate[]{f, t};
    }

    private LocalDate parseDate(String raw, LocalDate fallback) {
        if (raw == null || raw.isBlank()) {
            return fallback;
        }
        try {
            return LocalDate.parse(raw.trim());
        } catch (DateTimeParseException e) {
            throw BizException.badRequest("REPORT_DATE_INVALID", "日期须为 yyyy-MM-dd：" + raw);
        }
    }

    /** 行数上限：合并行数超 fmp.export.max-rows 返回 422（与 05 的分页保护同款） */
    private void ensureResultLimit(long total) {
        if (total > exportSupport.maxRows()) {
            throw BizException.unprocessable("REPORT_RESULT_TOO_LARGE",
                    "查询结果超过上限 " + exportSupport.maxRows() + " 行，请缩小查询范围",
                    Map.of("total", total, "maxRows", exportSupport.maxRows()));
        }
    }

    private static String requireIdentifier(String value, String field) {
        if (value == null || !value.matches(IDENTIFIER)) {
            throw BizException.unprocessable("REPORT_VIEW_IDENTIFIER_INVALID",
                    "事件快照标识非法（" + field + "=" + value + "）", Map.of());
        }
        return value;
    }

    private static BigDecimal nvl(BigDecimal v) {
        return v == null ? BigDecimal.ZERO : v;
    }

    private static String plain(BigDecimal v) {
        return v.setScale(2).toPlainString();
    }

    private static String normalize(String raw) {
        if (raw == null) {
            return null;
        }
        String v = raw.trim();
        return v.isEmpty() ? null : v;
    }
}
