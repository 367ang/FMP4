package com.fmp.accounting.accounting.domain;

import java.time.LocalDate;
import java.time.OffsetDateTime;

/**
 * 执行批业务扩展模型（对应表 {@code accounting_batch}，属主：accounting；概要设计 §7.3）。
 *
 * <p>与 {@code batch_job} 1:1（batchId 即其主键），只存账务口径事实（release_id/事件/日期范围/
 * requestId），不复制批次状态与计数——批次状态、计数与重试的唯一来源是 batch_job（job 模块）。
 */
public record AccountingBatch(
        Long batchId,
        Long releaseId,
        Long accountingEventId,
        LocalDate accountingDateFrom,
        LocalDate accountingDateTo,
        String requestId,
        String createdBy,
        OffsetDateTime createdAt) {
}
