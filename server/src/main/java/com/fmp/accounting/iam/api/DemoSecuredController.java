package com.fmp.accounting.iam.api;

import com.fmp.accounting.iam.domain.LoginUser;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * P1-03-c 受保护示例端点（双重校验的后端一侧）。
 *
 * <p>{@code GET /api/v1/demo/admin-only} 仅 {@code ROLE_ADMIN} 可访问；
 * 无权限角色（如 ROLE_VIEWER）调用返回 403。前端对应按钮按角色隐藏（见
 * web/src/modules/... 页面示例），但以后端鉴权为准。
 */
@RestController
@RequestMapping("/api/v1/demo")
public class DemoSecuredController {

    @GetMapping("/admin-only")
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<Map<String, Object>> adminOnly(HttpServletRequest request) {
        Object user = request.getSession(false) != null
                ? request.getSession(false).getAttribute(AuthController.SESSION_USER_KEY)
                : null;
        String username = user instanceof LoginUser u ? u.username() : "unknown";
        return ResponseEntity.ok(Map.of(
                "message", "仅 ROLE_ADMIN 可见的受保护资源",
                "operator", username));
    }

    @GetMapping("/authenticated")
    public ResponseEntity<Map<String, Object>> anyAuthenticated() {
        return ResponseEntity.ok(Map.of("message", "任何已登录用户可见"));
    }
}
