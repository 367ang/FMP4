package com.fmp.accounting.posting.domain;

/**
 * 目标记录账务状态快照（红冲联动 CAS 的前置状态读取，见 ReversalMapper）。
 */
public record TargetRecordStatus(Long id, String accountingStatus, Integer rowVersion) {
}
