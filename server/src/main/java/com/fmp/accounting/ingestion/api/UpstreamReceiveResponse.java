package com.fmp.accounting.ingestion.api;

import java.util.List;
import java.util.Map;

/**
 * 上游记录接收响应（P3-08 建链 + P3-05 增强，概要设计 §10.2）：{@code 202 + batchId + 状态摘要}。
 *
 * <p>batchId 即 ingest_request.id（批次 = 一次上游投递 = 一行 ingest_request）；
 * records 为行级接收摘要（首次接收返回；幂等重放时不再重建行级摘要，置 null）；
 * REJECTED/DUPLICATE 行的 errorDetails 为结构化错误明细（fieldCode/rule/message/recordIndex/fieldPath）；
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
     * 行级接收结果：VALIDATED 已接收通过校验 / REJECTED 验证失败已留痕 /
     * DUPLICATE 业务级重复未入库（errorDetails 指明请求内重复或跨请求已存在）。
     */
    public record LineResult(
            Integer lineNo,
            String bizNo,
            String sourceRecordKey,
            String status,
            String message,
            List<Map<String, Object>> errorDetails) {
    }
}
