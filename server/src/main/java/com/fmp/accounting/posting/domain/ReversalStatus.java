package com.fmp.accounting.posting.domain;

/**
 * 红冲占用状态（红线 2 三态分离之一）：标记凭证是否已被有效红冲凭证占用。
 *
 * <p>同一原凭证仅一张有效红冲（先到先得，uk_voucher_reversal_active 兜底）；
 * 红冲凭证自身固定 NONE（不得再次普通红冲）。
 */
public enum ReversalStatus {

    /** 未被红冲 */
    NONE,

    /** 已被有效红冲凭证占用 */
    REVERSED
}
