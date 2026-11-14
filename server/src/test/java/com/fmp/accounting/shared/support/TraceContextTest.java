package com.fmp.accounting.shared.support;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * TraceContext 单测（P1-08-a）：MDC 读写与清理（防线程复用串号）。
 */
class TraceContextTest {

    @AfterEach
    void tearDown() {
        MDC.clear();
    }

    @Test
    void 写入并读取traceId() {
        TraceContext.putTraceId("abc123");
        assertThat(TraceContext.currentTraceId()).isEqualTo("abc123");
        assertThat(MDC.get("traceId")).isEqualTo("abc123");
    }

    @Test
    void requestId与batchId写入MDC() {
        TraceContext.putRequestId("req-1");
        TraceContext.putBatchId("batch-9");
        assertThat(MDC.get("requestId")).isEqualTo("req-1");
        assertThat(MDC.get("batchId")).isEqualTo("batch-9");
    }

    @Test
    void 空requestId不写入() {
        TraceContext.putRequestId(null);
        TraceContext.putRequestId("  ");
        assertThat(MDC.get("requestId")).isNull();
    }

    @Test
    void clear清空全部键() {
        TraceContext.putTraceId("t1");
        TraceContext.putRequestId("r1");
        TraceContext.putBatchId("b1");
        TraceContext.clear();
        assertThat(MDC.get("traceId")).isNull();
        assertThat(MDC.get("requestId")).isNull();
        assertThat(MDC.get("batchId")).isNull();
    }
}
