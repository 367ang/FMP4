package com.fmp.accounting.ingestion.api;

import io.swagger.v3.oas.annotations.media.Schema;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;

/**
 * 接收批次查询响应（P3-08 建链 + P3-05 增强）：{@code GET /api/v1/ingestion/batches/{batchId}}。
 *
 * <p>返回请求状态（VALIDATED/REJECTED）、错误摘要、traceId（空为空串）、头验证明细与行级状态；
 * 行级 errorDetails 为结构化错误明细（REJECTED 行），为票 09 前端错误展示提供数据。
 * DUPLICATE 行不入库（由首次响应行级摘要与请求 error_message 摘要承载）。
 */
public record IngestBatchResponse(
        Long batchId,
        String interfaceCode,
        String sourceSystem,
        String status,
        String errorMessage,
        @Schema(description = "接收请求链路标识（空为空串）", example = "5f3a…c21") String traceId,
        @Schema(description = "头验证结构化错误明细（头 REJECTED 时非空，recordIndex=0）")
        List<Map<String, Object>> headerErrorDetails,
        OffsetDateTime receivedAt,
        List<LineStatus> lines) {

    /**
     * 行级状态（库中落库行仅 VALIDATED/REJECTED 两态；REJECTED 行 errorDetails 承载结构化明细）。
     */
    public record LineStatus(
            Long lineId,
            Integer lineNo,
            String bizNo,
            String sourceRecordKey,
            String status,
            String errorMessage,
            List<Map<String, Object>> errorDetails) {
    }
}
