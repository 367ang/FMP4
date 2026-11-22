package com.fmp.accounting.posting.domain;

import com.fmp.accounting.shared.api.BizException;

/**
 * 红冲前置校验（P4-10；概要设计 §6.5 条 1，红线 6）。
 *
 * <p>仅有效、未被冲销且 {@code entry_kind=NORMAL} 的原始凭证可红冲；
 * 红冲凭证不得再次普通红冲；同一原凭证仅一张有效红冲（先到先得，
 * 数据库 uk_voucher_reversal_active 兜底 + 原凭证 reversal_status CAS 双防线）。
 */
public final class VoucherReversalValidator {

    private VoucherReversalValidator() {
    }

    /**
     * 校验原凭证可被红冲，违规抛 {@link BizException}（404/409）。
     */
    public static void check(Voucher original, ReversalCommand command) {
        if (command.reversalDate() == null) {
            throw BizException.badRequest("POST_REVERSAL_DATE_REQUIRED", "红冲日期必填");
        }
        if (command.operator() == null || command.operator().isBlank()) {
            throw BizException.badRequest("POST_REVERSAL_OPERATOR_REQUIRED", "操作员标识必填");
        }
        if (original == null) {
            throw BizException.notFound("POST_VOUCHER_NOT_FOUND", "原凭证不存在");
        }
        if (original.entryKind() == EntryKind.REVERSAL) {
            throw BizException.conflict("POST_REVERSAL_OF_REVERSAL_FORBIDDEN",
                    "红冲凭证不得再次普通红冲：" + original.voucherNo());
        }
        if (original.effectiveStatus() != EffectiveStatus.EFFECTIVE) {
            throw BizException.conflict("POST_REVERSAL_NOT_EFFECTIVE",
                    "仅有效凭证可红冲，当前生效状态：" + original.effectiveStatus());
        }
        if (original.reversalStatus() == ReversalStatus.REVERSED) {
            throw BizException.conflict("POST_VOUCHER_ALREADY_REVERSED",
                    "凭证已被红冲（同一原凭证仅一张有效红冲，先到先得）：" + original.voucherNo());
        }
    }
}
