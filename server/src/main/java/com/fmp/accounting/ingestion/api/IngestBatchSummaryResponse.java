package com.fmp.accounting.ingestion.api;

import io.swagger.v3.oas.annotations.media.Schema;

import java.time.OffsetDateTime;

/**
 * 接收批次分页列表项（P3-W4-09 / issue #13）：
 * {@code GET /api/v1/ingestion/batches?interfaceCode=&status=&receivedFrom=&receivedTo=&page=&pageSize=}。
 *
 * <p>批次概要（不含行级明细，行级状态/结构化 errorDetails/traceId 经既有
 * {@code GET /api/v1/ingestion/batches/{batchId}} 单批次详情查询）；receivedAt 供列表按
 * 接收时间倒序展示。traceId 承接批次详情同款口径（空为空串）。
 */
@Schema(description = "接收批次概要（列表项；行级明细经单批次详情查询）")
public record IngestBatchSummaryResponse(
        @Schema(description = "批次 ID（ingest_request.id）", example = "1") Long batchId,
        @Schema(description = "接口编码", example = "PAY_ORDER") String interfaceCode,
        @Schema(description = "来源系统标识", example = "PAYMENT") String sourceSystem,
        @Schema(description = "请求状态：VALIDATED/REJECTED/SYNCED/SYNC_FAILED", example = "SYNCED") String status,
        @Schema(description = "错误摘要（拒绝/重复行数统计；无则为空）", example = "验证拒绝 1 行：……") String errorMessage,
        @Schema(description = "接收请求链路标识（空为空串）", example = "5f3a…c21") String traceId,
        @Schema(description = "接收时间") OffsetDateTime receivedAt,
        @Schema(description = "批次落库行数（interface_line 计数）", example = "3") long lineCount) {
}
