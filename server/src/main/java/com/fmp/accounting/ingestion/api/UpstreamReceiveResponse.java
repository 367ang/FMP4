package com.fmp.accounting.ingestion.api;

import java.util.List;
import java.util.Map;

/**
 * 上游记录接收响应（P3-08 建链 + P3-05 增强 + P3-07 目标同步摘要）：
 * {@code 202 + batchId + 状态摘要 + 同步结果}。
 *
 * <p>batchId 即 ingest_request.id（批次 = 一次上游投递 = 一行 ingest_request）；
 * records 为行级接收摘要（首次接收返回；幂等重放时不再重建行级摘要，置 null）；
 * REJECTED/DUPLICATE 行的 errorDetails 为结构化错误明细（fieldCode/rule/message/recordIndex/fieldPath）；
 * syncStatus/syncMessage 为接收事务提交后同请求线程执行的目标同步批结果摘要
 * （P3-07：请求终态 SYNCED/SYNC_FAILED/保持 VALIDATED + 统计说明），行级同步终态经批次查询获取；
 * 精确接收时间经批次查询（GET /api/v1/ingestion/batches/{batchId}）获取。
 */
public record UpstreamReceiveResponse(
        Long batchId,
        String interfaceCode,
        String sourceSystem,
        String status,
        Integer recordCount,
        List<LineResult> records,
        String errorMessage,
        String syncStatus,
        String syncMessage) {

    /**
     * 行级接收结果：VALIDATED 已接收通过校验（待同步，终态经批次查询）/
     * REJECTED 验证失败已留痕 / DUPLICATE 业务级重复未入库
     * （errorDetails 指明请求内重复或跨请求已存在）。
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
