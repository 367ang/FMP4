package com.fmp.accounting.ingestion.api;

import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * 上游通用接口最小桩（P1-03-d 认证层验证用）。
 *
 * <p>本期仅验证 IAM 的 HMAC 认证与最小接口权限（{@code ROLE_UPSTREAM_CLIENT}），
 * 真实落库、防重与批次语义归 P1-08-c（ingestion 模块负责方）。本桩在认证通过后
 * 返回 202 占位响应，不写任何表。
 */
@RestController
@RequestMapping("/api/v1/ingestion")
public class UpstreamIngestionStubController {

    /**
     * 接收上游报文的最小桩。到达此处即已通过 UpstreamHmacAuthFilter 认证。
     * 幂等键（{@code Idempotency-Key}）由 P1-08-c 落库时消费；本桩仅回显以验证链路。
     */
    @PostMapping("/{interfaceCode}/records")
    public ResponseEntity<Map<String, Object>> receiveStub(
            @PathVariable String interfaceCode,
            @RequestBody(required = false) String rawBody) {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        String clientId = auth != null ? String.valueOf(auth.getPrincipal()) : "unknown";
        return ResponseEntity.accepted().body(Map.of(
                "interfaceCode", interfaceCode,
                "clientId", clientId,
                "accepted", true,
                "note", "P1-03-d 认证层桩：落库与防重由 P1-08-c 实现"));
    }
}
