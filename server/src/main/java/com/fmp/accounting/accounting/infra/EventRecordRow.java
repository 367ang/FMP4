package com.fmp.accounting.accounting.infra;

import java.time.LocalDate;

/**
 * 事件目标记录行（查询投影，{@code target_record} 表列平铺；Mapper 构造映射的行载体，
 * 由 {@code EventAccountingQueryService} 转换为 api 层响应 DTO）。
 *
 * <p>target_record 属主为 ingestion，SQL 层面只读引用（账务处理域驱动账务状态列的既定模式）。
 */
public record EventRecordRow(
        Long id,
        String targetType,
        String bizNo,
        LocalDate accountingDate,
        String accountingStatus,
        String reversalStatus,
        LocalDate reversalDate,
        String remark,
        Long batchId,
        Long sourceLineId) {
}
