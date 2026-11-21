package com.fmp.accounting.iam.api;

import com.fmp.accounting.iam.service.HmacSignatureService;
import com.fmp.accounting.iam.service.NonceReplayGuard;
import com.fmp.accounting.iam.service.UpstreamClientProperties;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.annotation.web.configurers.HeadersConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.security.web.csrf.CookieCsrfTokenRepository;
import org.springframework.security.web.csrf.CsrfFilter;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.security.web.csrf.CsrfTokenRequestAttributeHandler;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Map;

/**
 * IAM 安全配置（P1-03-a/c/d，概要设计 §11.1）。
 *
 * <p>两条过滤链：
 * <ol>
 *   <li>{@code /api/v1/ingestion/**}：上游 HMAC 过滤器（无会话、CSRF 豁免——上游为服务端到服务端签名调用）；</li>
 *   <li>其余：登录由 {@code /api/v1/auth/login} 承担，会话经 Spring Session 存 Redis；写操作启用 CSRF
 *       （P3 遗留项完善，按 Spring Security 6.5 官方 SPA 指引）：
 *       {@code CookieCsrfTokenRepository.withHttpOnlyFalse()} 将 token 写入 {@code XSRF-TOKEN} cookie
 *       （HttpOnly=false 前端可读），显式非 XOR 的 {@link CsrfTokenRequestAttributeHandler} 保证前端提交
 *       raw token 经 {@code X-XSRF-TOKEN} 头可校验（默认 Xor handler 的 XOR 编码语义会拒绝 raw token），
 *       {@link CsrfCookieFilter} 在任意请求上强制 deferred token 生成并渲染 cookie（含登录页首屏 GET）；
 *       登录/登出不再豁免 CSRF——登录页加载时 cookie 已落地、登录请求携带 token 即可，且登录 CSRF
 *       （跨站强制登录）属真实威胁，豁免已退役。</li>
 * </ol>
 */
@Configuration
@EnableWebSecurity
@EnableMethodSecurity
@EnableConfigurationProperties(UpstreamClientProperties.class)
public class SecurityConfig {

    private final HmacSignatureService signatureService;
    private final NonceReplayGuard nonceReplayGuard;
    private final UpstreamClientProperties upstreamClientProperties;
    private final ObjectMapper objectMapper;

    public SecurityConfig(HmacSignatureService signatureService,
                          NonceReplayGuard nonceReplayGuard,
                          UpstreamClientProperties upstreamClientProperties,
                          ObjectMapper objectMapper) {
        this.signatureService = signatureService;
        this.nonceReplayGuard = nonceReplayGuard;
        this.upstreamClientProperties = upstreamClientProperties;
        this.objectMapper = objectMapper;
    }

    @Bean
    public PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
    }

    /** 链 1：上游接入端点（HMAC 认证，无会话）。 */
    @Bean
    @Order(1)
    public SecurityFilterChain upstreamChain(HttpSecurity http) throws Exception {
        http
                .securityMatcher("/api/v1/ingestion/*/records")
                .csrf(csrf -> csrf.disable())
                .sessionManagement(sm -> sm.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers(HttpMethod.POST, "/api/v1/ingestion/*/records")
                        .hasRole("UPSTREAM_CLIENT")
                        .anyRequest().denyAll())
                .addFilterBefore(new UpstreamHmacAuthFilter(signatureService, nonceReplayGuard,
                                upstreamClientProperties, objectMapper),
                        UsernamePasswordAuthenticationFilter.class)
                .exceptionHandling(eh -> eh
                        .authenticationEntryPoint((req, res, ex) -> writeJson(res, 401, "UNAUTHORIZED", "未认证")))
                .headers(SecurityConfig::secureHeaders);
        return http.build();
    }

    /** 链 2：内部会话端点（登录 + 受保护 API）。 */
    @Bean
    @Order(2)
    public SecurityFilterChain appChain(HttpSecurity http) throws Exception {
        http
                .csrf(csrf -> csrf
                        .csrfTokenRepository(CookieCsrfTokenRepository.withHttpOnlyFalse())
                        // 显式非 XOR handler（Spring Security 6.5 官方 SPA 指引）：前端从 XSRF-TOKEN cookie
                        // 读取 raw token 经 X-XSRF-TOKEN 头提交可校验；6.5 默认 XorCsrfTokenRequestAttributeHandler
                        // 的 XOR 编码语义会拒绝 raw token，破坏 SPA 链路
                        .csrfTokenRequestHandler(new CsrfTokenRequestAttributeHandler()))
                // 官方 SPA 指引：任意请求上强制 deferred token 生成并渲染 XSRF-TOKEN cookie，
                // 保证登录页首屏（静态资源 GET）后 token 已落地；须位于 CsrfFilter 之后（token 属性已就位）
                .addFilterAfter(new CsrfCookieFilter(), CsrfFilter.class)
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers(
                                "/api/v1/auth/login",
                                "/actuator/health", "/actuator/info",
                                "/v3/api-docs/**", "/swagger-ui/**", "/swagger-ui.html").permitAll()
                        .requestMatchers("/api/**").authenticated()
                        .anyRequest().permitAll())
                .exceptionHandling(eh -> eh
                        .authenticationEntryPoint((req, res, ex) -> writeJson(res, 401, "UNAUTHORIZED", "未认证"))
                        .accessDeniedHandler((req, res, ex) -> writeJson(res, 403, "FORBIDDEN", "无权限访问该资源")))
                .headers(SecurityConfig::secureHeaders);
        return http.build();
    }

    /**
     * CSRF cookie 渲染过滤器（Spring Security 6.5 官方 SPA 指引）：强制 deferred 加载的
     * {@link CsrfToken} 立即生成并经 {@link CookieCsrfTokenRepository} 写出 {@code XSRF-TOKEN}
     * cookie（HttpOnly=false，前端可读），使 SPA 任意首屏请求（含未登录的静态资源 GET）后即可
     * 从 cookie 读取 token；写请求经 {@code X-XSRF-TOKEN} 头提交，由 {@link CsrfFilter} 校验。
     */
    static final class CsrfCookieFilter extends OncePerRequestFilter {

        @Override
        protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                FilterChain filterChain) throws ServletException, IOException {
            CsrfToken csrfToken = (CsrfToken) request.getAttribute(CsrfToken.class.getName());
            // 调用 getToken() 触发 token 生成与 cookie 渲染（deferred token 在此之前未实例化）
            csrfToken.getToken();
            filterChain.doFilter(request, response);
        }
    }

    private static void secureHeaders(HeadersConfigurer<?> headers) {
        headers.contentTypeOptions(o -> {
        })
                .frameOptions(f -> f.deny())
                .contentSecurityPolicy(csp -> csp.policyDirectives("default-src 'self'"));
    }

    private void writeJson(HttpServletResponse response, int status, String code, String message)
            throws IOException {
        response.setStatus(status);
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        objectMapper.writeValue(response.getWriter(), Map.of(
                "code", code, "message", message, "details", Map.of(), "traceId", ""));
    }
}
