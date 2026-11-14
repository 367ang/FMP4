package com.fmp.accounting.shared.support;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.MDC;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.UUID;

/**
 * traceId 过滤器（P1-08-a）：每个请求生成或透传 traceId，写入 MDC 并回写响应头。
 *
 * <p>透传优先级：请求头 {@code X-Trace-Id} → 新生成 UUID（32 位无横线）。
 * 同时在 MDC 写入 {@code requestId}（若命令端点携带），供 JSON 日志统一输出。
 *
 * <p>红线：本过滤器只写 MDC/响应头，不打印请求体——完整报文与敏感凭据不落日志
 * （概要设计 §12.3）。
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class TraceIdFilter extends OncePerRequestFilter {

    @Override
    protected void doFilterInternal(HttpServletRequest request,
                                    HttpServletResponse response,
                                    FilterChain filterChain) throws ServletException, IOException {
        String traceId = request.getHeader(TraceContext.TRACE_ID_HEADER);
        if (traceId == null || traceId.isBlank()) {
            traceId = UUID.randomUUID().toString().replace("-", "");
        }
        TraceContext.putTraceId(traceId);
        // 命令幂等键进 MDC（命令端点用 requestId 防重；查询无该头时跳过）
        TraceContext.putRequestId(request.getHeader("X-Request-Id"));
        response.setHeader(TraceContext.TRACE_ID_HEADER, traceId);
        try {
            filterChain.doFilter(request, response);
        } finally {
            MDC.clear();
        }
    }
}
