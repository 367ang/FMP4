package com.fmp.accounting.shared.support;

import org.slf4j.MDC;

/**
 * Trace 上下文工具（P1-08-a）：统一读写 MDC 中的链路标识。
 *
 * <p>约定键名（概要设计 §12.3：日志统一携带 traceId/requestId/batchId 等）：
 * <ul>
 *   <li>{@code traceId}：请求/批处理全链路关联 ID，由 {@code TraceIdFilter} 生成或透传，
 *       响应头 {@code X-Trace-Id} 原样返回；P1-04 统一错误体 DTO 也从本工具读取。</li>
 *   <li>{@code requestId}：命令幂等键（同 requestId 重复请求返回原结果）。</li>
 *   <li>{@code batchId}：异步批次号，Kafka 消费/任务执行时可写入以便按批次检索日志。</li>
 * </ul>
 *
 * <p>只封装 MDC 读写，不含任何业务逻辑（shared 不承担业务）。
 */
public final class TraceContext {

    public static final String TRACE_ID = "traceId";
    public static final String REQUEST_ID = "requestId";
    public static final String BATCH_ID = "batchId";

    /** HTTP 响应头名：与前端错误展示（含 traceId）约定一致 */
    public static final String TRACE_ID_HEADER = "X-Trace-Id";

    private TraceContext() {
    }

    public static String currentTraceId() {
        return MDC.get(TRACE_ID);
    }

    public static void putTraceId(String traceId) {
        MDC.put(TRACE_ID, traceId);
    }

    public static void putRequestId(String requestId) {
        if (requestId != null && !requestId.isBlank()) {
            MDC.put(REQUEST_ID, requestId);
        }
    }

    public static void putBatchId(String batchId) {
        if (batchId != null && !batchId.isBlank()) {
            MDC.put(BATCH_ID, batchId);
        }
    }

    /** 请求结束务必调用，避免线程复用导致 traceId 串号 */
    public static void clear() {
        MDC.clear();
    }
}
