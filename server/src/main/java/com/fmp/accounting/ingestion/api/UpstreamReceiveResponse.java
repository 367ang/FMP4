package com.fmp.accounting.ingestion.api;

import java.util.List;

/**
 * 上游记录接收响应（P3-08，概要设计 §10.2）：{@code 202 + batchId + 状态摘要}。
 *
 * <p>batchId 即 ingest_request.id（批次 = 一次上游投递 = 一行 ingest_request）；
 * records 为行级接收摘要（首次接收返回；幂等重放时不再重建行级摘要，置 null）；
 * 精确接收时间经批次查询（GET /api/v1/ingestion/batches/{batchId}）获取。
 */
public record UpstreamReceiveResponse(
        Long batchId,
        String interfaceCode,
        String sourceSystem,
        String status,
        Integer recordCount,
        List<LineResult> records,
        String errorMessage) {

    /**
     * 行级接收结果：VALIDATED 已接收通过校验 / DUPLICATE 业务级重复（不覆盖已有数据，其余行不受影响）。
     */
    public record LineResult(
            Integer lineNo,
            String bizNo,
            String sourceRecordKey,
            String status,
            String message) {
    }
}
