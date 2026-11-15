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
 * 测试夹具：上游通用接口最小端点，供 HMAC 认证过滤器集成测试使用
 * （替代原生产源集中的 {@code UpstreamIngestionStubController}）。
 *
 * <p>位于 test 源集，不进入生产 jar 与 OpenAPI 契约；P3-04 实现真实接入后由真实端点接管。
 */
@RestController
@RequestMapping("/api/v1/ingestion")
public class UpstreamIngestionProbeController {

    @PostMapping("/{interfaceCode}/records")
    public ResponseEntity<Map<String, Object>> receiveStub(
            @PathVariable String interfaceCode,
            @RequestBody(required = false) String rawBody) {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        String clientId = auth != null ? String.valueOf(auth.getPrincipal()) : "unknown";
        return ResponseEntity.accepted().body(Map.of(
                "interfaceCode", interfaceCode,
                "clientId", clientId,
                "accepted", true));
    }
}
