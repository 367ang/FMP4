package com.fmp.accounting.posting.domain;

import com.fmp.accounting.shared.api.BizException;

import java.math.BigDecimal;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 凭证落库应用层校验（P4-07；数据库触发器为其外层兜底，见 V29）。
 *
 * <p>校验范围（概要设计 §7.5 / §7.6-3 / §7.6-5）：
 * <ul>
 *   <li>头与分录必输；冲销互链语义（REVERSAL 必填互链且来源为 SYSTEM，NORMAL 不得携带互链）；</li>
 *   <li>金额符号（红线 1）：普通凭证分录恒正，红冲行允许为负，均不得为 0；</li>
 *   <li>借贷平衡：同凭证同币种借方合计 = 贷方合计，不平拒绝整个落库；</li>
 *   <li>attrs 快照一致性（传入凭证表结构快照时）：键必须存在于快照、必输字段非空；
 *       格式与精度校验由生成方（执行批分录取值）承担，落库层不重复解释。</li>
 * </ul>
 */
public final class VoucherBalanceValidator {

    private VoucherBalanceValidator() {
    }

    /**
     * 校验落库草稿，违规抛 {@link BizException}（400）。
     */
    public static void check(VoucherDraft draft) {
        checkHead(draft);
        checkLines(draft);
        checkBalance(draft);
        checkAttrs(draft);
    }

    private static void checkHead(VoucherDraft draft) {
        if (draft.sourceType() == null || draft.voucherFamily() == null || draft.entryKind() == null
                || draft.accountingDate() == null || isBlank(draft.summary()) || isBlank(draft.createdBy())) {
            throw BizException.badRequest("POST_VOUCHER_HEAD_REQUIRED",
                    "凭证落库必输字段缺失（来源类型/编号族/凭证种类/会计日期/摘要/创建人）");
        }
        if (draft.entryKind() == EntryKind.REVERSAL) {
            if (draft.reversalOfVoucherId() == null) {
                throw BizException.badRequest("POST_VOUCHER_REVERSAL_LINK_REQUIRED",
                        "冲销凭证必须携带原冲互链 reversalOfVoucherId");
            }
            if (draft.sourceType() != SourceType.SYSTEM) {
                throw BizException.badRequest("POST_VOUCHER_REVERSAL_SOURCE",
                        "冲销凭证由系统命令/执行批生成，来源类型必须为 SYSTEM");
            }
        } else if (draft.reversalOfVoucherId() != null) {
            throw BizException.badRequest("POST_VOUCHER_REVERSAL_LINK_FORBIDDEN",
                    "正向凭证不得携带原冲互链");
        }
    }

    private static void checkLines(VoucherDraft draft) {
        if (draft.lines() == null || draft.lines().isEmpty()) {
            throw BizException.badRequest("POST_ENTRY_LINES_EMPTY", "凭证至少包含一行分录");
        }
        for (EntryLineDraft line : draft.lines()) {
            if (line.subjectId() == null || isBlank(line.subjectCode()) || isBlank(line.subjectName())
                    || line.direction() == null || line.amount() == null || isBlank(line.currency())) {
                throw BizException.badRequest("POST_ENTRY_LINE_REQUIRED",
                        "分录必输字段缺失（科目/方向/金额/币种）：" + line.subjectCode());
            }
            if (line.amount().compareTo(BigDecimal.ZERO) == 0) {
                throw BizException.badRequest("POST_ENTRY_AMOUNT_NONZERO",
                        "分录金额不得为 0：" + line.subjectCode());
            }
            if (draft.entryKind() == EntryKind.NORMAL && line.amount().compareTo(BigDecimal.ZERO) <= 0) {
                throw BizException.badRequest("POST_ENTRY_AMOUNT_POSITIVE",
                        "普通凭证分录金额必须为正：" + line.subjectCode());
            }
            // 来源完整（§7.6-5）：仅 NORMAL 系统分录强制；REVERSAL 分录为复制取反，
            // 追溯走原冲互链（手工凭证红冲复制手工分录，无目标记录/规则快照，ADR-0005）
            if (draft.entryKind() == EntryKind.NORMAL && draft.sourceType() == SourceType.SYSTEM
                    && (line.targetRecordId() == null || line.ruleReleaseId() == null)) {
                throw BizException.badRequest("POST_ENTRY_SOURCE_REQUIRED",
                        "系统分录必须关联目标记录与规则快照：" + line.subjectCode());
            }
        }
    }

    private static void checkBalance(VoucherDraft draft) {
        Map<String, BigDecimal> debitSums = new HashMap<>();
        Map<String, BigDecimal> creditSums = new HashMap<>();
        for (EntryLineDraft line : draft.lines()) {
            if (line.direction() == Direction.DEBIT) {
                debitSums.merge(line.currency(), line.amount(), BigDecimal::add);
            } else {
                creditSums.merge(line.currency(), line.amount(), BigDecimal::add);
            }
        }
        Set<String> currencies = new HashSet<>(debitSums.keySet());
        currencies.addAll(creditSums.keySet());
        for (String currency : currencies.stream().sorted().toList()) {
            BigDecimal debit = debitSums.getOrDefault(currency, BigDecimal.ZERO);
            BigDecimal credit = creditSums.getOrDefault(currency, BigDecimal.ZERO);
            if (debit.compareTo(credit) != 0) {
                throw BizException.badRequest("POST_VOUCHER_UNBALANCED",
                        "凭证借贷不平衡，币种 " + currency + "：借方合计 " + debit.toPlainString()
                                + " ≠ 贷方合计 " + credit.toPlainString());
            }
        }
    }

    private static void checkAttrs(VoucherDraft draft) {
        List<VoucherTemplateSnapshot> snapshot = draft.templateSnapshot();
        if (snapshot == null || snapshot.isEmpty()) {
            return;
        }
        Map<String, VoucherTemplateSnapshot> fields = new HashMap<>();
        for (var field : snapshot) {
            fields.put(field.fieldCode(), field);
        }
        for (EntryLineDraft line : draft.lines()) {
            Map<String, String> attrs = line.attrs() == null ? Map.of() : line.attrs();
            for (Map.Entry<String, String> attr : attrs.entrySet()) {
                if (!fields.containsKey(attr.getKey())) {
                    throw BizException.badRequest("POST_ATTRS_UNKNOWN_FIELD",
                            "分录动态字段不在凭证表结构快照中：" + attr.getKey());
                }
            }
            for (var field : snapshot) {
                if (Boolean.TRUE.equals(field.required()) && isBlank(attrs.get(field.fieldCode()))) {
                    throw BizException.badRequest("POST_ATTRS_REQUIRED_MISSING",
                            "分录必输动态字段为空：" + field.fieldCode());
                }
            }
        }
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }
}
