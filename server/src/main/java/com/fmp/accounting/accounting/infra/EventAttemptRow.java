package com.fmp.accounting.accounting.infra;

import java.time.OffsetDateTime;

/**
 * 处理历史行（{@code accounting_attempt} 逐条追加历史；Mapper 构造映射的行载体，
 * 由 {@code EventAccountingQueryService} 转换为 api 层响应 DTO）。
 */
public record EventAttemptRow(
        Long id,
        Long batchId,
        Long releaseId,
        String status,
        String remark,
        Long voucherId,
        OffsetDateTime createdAt) {
}
