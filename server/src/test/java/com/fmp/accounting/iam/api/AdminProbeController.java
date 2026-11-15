package com.fmp.accounting.iam.api;

import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * 测试夹具：提供仅 {@code ROLE_ADMIN} 可访问的端点，验证后端方法级鉴权
 * （替代原生产源集中的 {@code DemoSecuredController}）。
 *
 * <p>位于 test 源集，不进入生产 jar 与 OpenAPI 契约。
 */
@RestController
@RequestMapping("/api/v1/iam")
public class AdminProbeController {

    @GetMapping("/admin-probe")
    @PreAuthorize("hasRole('ADMIN')")
    public Map<String, Object> adminProbe() {
        return Map.of("allowed", true);
    }
}
