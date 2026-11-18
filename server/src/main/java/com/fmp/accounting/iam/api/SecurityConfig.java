package com.fmp.accounting.iam.api;

import com.fmp.accounting.iam.service.HmacSignatureService;
import com.fmp.accounting.iam.service.NonceReplayGuard;
import com.fmp.accounting.iam.service.UpstreamClientProperties;
import com.fasterxml.jackson.databind.ObjectMapper;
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
import org.springframework.security.web.util.matcher.AntPathRequestMatcher;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Map;

/**
 * IAM 安全配置（P1-03-a/c/d，概要设计 §11.1）。
 *
 * <p>两条过滤链：
 * <ol>
 *   <li>{@code /api/v1/ingestion/**}：上游 HMAC 过滤器（无会话、CSRF 豁免——上游为服务端到服务端签名调用）；</li>
 *   <li>其余：登录由 {@code /api/v1/auth/login} 承担，会话经 Spring Session 存 Redis；写操作启用 CSRF。</li>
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
                        // 登录/登出为前端同源 JSON 调用，开发期豁免 CSRF；写操作默认仍启用
                        .csrfTokenRepository(CookieCsrfTokenRepository.withHttpOnlyFalse())
                        .ignoringRequestMatchers(
                                new AntPathRequestMatcher("/api/v1/auth/login", "POST"),
                                new AntPathRequestMatcher("/api/v1/auth/logout", "POST")))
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
