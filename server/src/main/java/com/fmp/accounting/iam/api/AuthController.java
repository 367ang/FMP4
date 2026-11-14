package com.fmp.accounting.iam.api;

import com.fmp.accounting.iam.domain.LoginUser;
import com.fmp.accounting.iam.service.AuthService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * 会话认证端点（P1-03-a）。
 *
 * <p>{@code POST /api/v1/auth/login}：用户名/密码登录（BCrypt 校验），成功后建立
 * Spring Session（Redis 存储）并写入 {@link LoginUser} 快照；响应 Set-Cookie 为
 * HttpOnly（见 application.yml {@code server.servlet.session.cookie}）。
 *
 * <p>{@code POST /api/v1/auth/logout}：注销并使会话失效（Redis 键随之删除）。
 * {@code GET /api/v1/auth/me}：返回当前会话用户；未认证由 SecurityConfig 返回 401。
 */
@RestController
@RequestMapping("/api/v1/auth")
public class AuthController {

    /** 会话中保存当前用户的属性键。 */
    public static final String SESSION_USER_KEY = "LOGIN_USER";

    private static final Logger log = LoggerFactory.getLogger(AuthController.class);

    private final AuthService authService;

    public AuthController(AuthService authService) {
        this.authService = authService;
    }

    public record LoginRequest(@NotBlank String username, @NotBlank String password) {
    }

    @PostMapping("/login")
    public ResponseEntity<?> login(@Valid @RequestBody LoginRequest req,
                                   HttpServletRequest request,
                                   HttpServletResponse response) {
        final LoginUser loginUser;
        try {
            loginUser = authService.authenticate(req.username(), req.password());
        } catch (BadCredentialsException e) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body(Map.of(
                    "code", "BAD_CREDENTIALS",
                    "message", "用户名或密码错误",
                    "details", Map.of(),
                    "traceId", ""));
        }

        // 建立安全上下文并持久化到 Spring Session（Redis）
        var authorities = loginUser.roles().stream()
                .map(SimpleGrantedAuthority::new)
                .toList();
        var authentication = new UsernamePasswordAuthenticationToken(
                loginUser.username(), null, authorities);
        SecurityContext context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(authentication);
        SecurityContextHolder.setContext(context);

        // 使旧会话失效并创建新会话，防会话固定
        var oldSession = request.getSession(false);
        if (oldSession != null) {
            oldSession.invalidate();
        }
        var session = request.getSession(true);
        session.setAttribute(HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY, context);
        session.setAttribute(SESSION_USER_KEY, loginUser);
        return ResponseEntity.ok(loginUser);
    }

    @PostMapping("/logout")
    public ResponseEntity<Void> logout(HttpServletRequest request) {
        var session = request.getSession(false);
        if (session != null) {
            // 失效后 Spring Session Redis 删除对应键
            session.invalidate();
        }
        SecurityContextHolder.clearContext();
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/me")
    public ResponseEntity<LoginUser> me(HttpServletRequest request) {
        var session = request.getSession(false);
        if (session == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        Object user = session.getAttribute(SESSION_USER_KEY);
        if (user instanceof LoginUser loginUser) {
            return ResponseEntity.ok(loginUser);
        }
        return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
    }
}
