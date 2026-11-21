package com.fmp.accounting.posting.domain;

/**
 * 凭证落库结果：凭证主键与已分配凭证号（调用方用于投影、批次统计与状态联动）。
 */
public record PostingResult(Long voucherId, String voucherNo) {
}
