package com.fmp.accounting.posting.domain;

/**
 * 红冲结果：冲销凭证主键与凭证号（调用方用于响应与状态联动）。
 */
public record ReversalResult(Long reversalVoucherId, String reversalVoucherNo, Long originalVoucherId) {
}
