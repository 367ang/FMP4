package com.fmp.accounting.ingestion.api;

import java.time.OffsetDateTime;
import java.util.List;

/**
 * 接收批次查询响应（P3-08，概要设计 §10.2）：{@code GET /api/v1/ingestion/batches/{batchId}}。
 *
 * <p>返回请求状态（RECEIVED/VALIDATED/REJECTED）、记录数、行级状态与错误明细；
 * 验证失败的批次不落头/行（不创建半批次），仅请求级 error_message 承载错误明细。
 */
public record IngestBatchResponse(
        Long batchId,
        String interfaceCode,
        String sourceSystem,
        String status,
        String errorMessage,
        OffsetDateTime receivedAt,
        List<LineStatus> lines) {

    /**
     * 行级状态（VALIDATED/DUPLICATE 由首次接收响应承载；库中落库行均为 VALIDATED，
     * 业务级重复行不入库、由请求级 error_message 摘要体现）。
     */
    public record LineStatus(
            Long lineId,
            Integer lineNo,
            String bizNo,
            String sourceRecordKey,
            String status,
            String errorMessage) {
    }
}
