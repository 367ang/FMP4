package com.fmp.accounting.iam.api;

import com.fmp.accounting.shared.support.TestDb;
import com.fmp.accounting.shared.support.TestTags;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIf;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.cookie;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * CSRF 防护链路集成测试（P3 遗留观察项「前端 CSRF 写请求封装」验收，直连本地真实 PG + Redis）。
 *
 * <p>运行模式：本机无 docker，直连本地 PG（环境变量 DB_URL 指向独立库），
 * 通过环境变量 {@code CSRF_IT_LOCAL=true} 启用。
 *
 * <p>验证对象为 SecurityConfig 链 2 的完整 CSRF 链路（Spring Security 6.5 官方 SPA 指引）：
 * GET 触发 {@code XSRF-TOKEN} cookie（HttpOnly=false）落地、缺 {@code X-XSRF-TOKEN} 头写请求 403、
 * cookie 中的真实 token 经头提交可校验（模拟前端行为，<b>不使用 {@code .with(csrf())}</b>）、
 * 登录/登出豁免已退役（登录先 GET 取 token 再携带真实 token 成功）、链 1 上游 HMAC 端点
 * CSRF disabled 行为不变（缺签名 401 而非 CSRF 403）。
 *
 * <p>数据隔离：登录用户用户名类加载期随机，多次执行互不影响。
 */
@SpringBootTest
@AutoConfigureMockMvc
@Tag(TestTags.LOCAL)
@EnabledIf(value = "com.fmp.accounting.iam.api.CsrfProtectionIT#isLocalItEnabled",
        disabledReason = "未设置 CSRF_IT_LOCAL=true，跳过 CSRF 防护集成测试")
class CsrfProtectionIT {

    private static final String CSRF_COOKIE = "XSRF-TOKEN";
    private static final String CSRF_HEADER = "X-XSRF-TOKEN";

    /** 登录用户（类加载期随机用户名；不预置角色，受保护端点仅要求已认证） */
    private static final String USERNAME =
            "csrf_it_" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);
    private static final String PASSWORD = "Csrf-it-" + UUID.randomUUID().toString().substring(0, 8);

    static boolean isLocalItEnabled() {
        return "true".equalsIgnoreCase(System.getenv("CSRF_IT_LOCAL"));
    }

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry r) {
        TestDb.apply(r);
        r.add("spring.data.redis.host", () -> "127.0.0.1");
        r.add("spring.data.redis.port", () -> "6379");
    }

    @Autowired
    private MockMvc mvc;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @BeforeEach
    void ensureLoginUser() {
        jdbcTemplate.update(
                "INSERT INTO app_user (username, password_hash, display_name, enabled) "
                        + "VALUES (?, ?, 'CSRF IT', TRUE) ON CONFLICT (username) DO NOTHING",
                USERNAME, passwordEncoder.encode(PASSWORD));
    }

    // ===== 验收 1：GET 触发 XSRF-TOKEN cookie 落地（HttpOnly=false 前端可读） =====

    @Test
    void GET受保护端点响应携带非HttpOnly的XSRF_TOKENcookie() throws Exception {
        mvc.perform(get("/api/v1/subjects/tree").with(user(USERNAME)))
                .andExpect(status().isOk())
                .andExpect(cookie().exists(CSRF_COOKIE))
                .andExpect(cookie().httpOnly(CSRF_COOKIE, false));
    }

    // ===== 验收 2：写请求缺 X-XSRF-TOKEN 头 → 403（已认证下 CSRF 失败走 accessDeniedHandler） =====

    @Test
    void POST缺XSRF头_已认证也403拒绝() throws Exception {
        mvc.perform(post("/api/v1/auth/logout").with(user(USERNAME)))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));
    }

    // ===== 验收 3：从 Set-Cookie 提取真实 token 经头提交 → 校验通过 =====

    @Test
    void POST携带cookie中真实token_写请求通过CSRF校验() throws Exception {
        String token = csrfTokenFromGet("/api/v1/subjects/tree");
        // logout 为受保护写端点（豁免退役后同样要求 token）：真实浏览器同时自动携带 XSRF-TOKEN cookie
        // （后端由此加载存储 token）与 X-XSRF-TOKEN 头（供比对），此处以 cookie + header 双携带模拟
        mvc.perform(post("/api/v1/auth/logout")
                        .with(user(USERNAME))
                        .cookie(new Cookie(CSRF_COOKIE, token))
                        .header(CSRF_HEADER, token))
                .andExpect(status().isNoContent());
    }

    // ===== 验收 4：登录豁免已退役——先 GET 触发 cookie，再携带真实 token 登录成功 =====

    @Test
    void 登录豁免已退役_先GET取token再携带真实token登录成功() throws Exception {
        // 模拟 SPA 打开登录页首屏：未登录 GET 公开端点（permitAll）即触发 XSRF-TOKEN cookie 落地
        MvcResult result = mvc.perform(get("/v3/api-docs"))
                .andExpect(status().isOk())
                .andExpect(cookie().exists(CSRF_COOKIE))
                .andReturn();
        String token = csrfTokenFromResponse(result);
        // 登录请求携带 cookie 中的真实 token（cookie + header 双携带，同真实浏览器行为）：
        // 豁免移除后登录链路成立（原豁免行为下无需 token）
        mvc.perform(post("/api/v1/auth/login")
                        .cookie(new Cookie(CSRF_COOKIE, token))
                        .header(CSRF_HEADER, token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"" + USERNAME + "\",\"password\":\"" + PASSWORD + "\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.username").value(USERNAME));
    }

    // ===== 验收 5：链 1 回归——上游 HMAC 端点 CSRF disabled 行为不变 =====

    @Test
    void 链1上游端点缺HMAC签名返回401而非CSRF403() throws Exception {
        // 无签名 POST：链 1 CSRF disabled（不拦 CSRF），HMAC 认证失败 401；
        // 若链 1 被误启用 CSRF 则先于认证返回 403——以 401+UPSTREAM_AUTH_FAILED 固化回归口径
        mvc.perform(post("/api/v1/ingestion/CSRF_IT_ANY/records")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UPSTREAM_AUTH_FAILED"));
    }

    // ===== 测试辅助 =====

    /** 模拟前端真实行为：GET 触发 cookie 落地后从 Set-Cookie 解析 raw token（不用 .with(csrf()) 造 token） */
    private String csrfTokenFromGet(String path) throws Exception {
        MvcResult result = mvc.perform(get(path).with(user(USERNAME))).andExpect(status().isOk()).andReturn();
        return csrfTokenFromResponse(result);
    }

    /** 从响应的 Set-Cookie 中提取 XSRF-TOKEN 值（首个 ';' 前）。 */
    private static String csrfTokenFromResponse(MvcResult result) {
        for (String header : result.getResponse().getHeaders("Set-Cookie")) {
            if (header.startsWith(CSRF_COOKIE + "=")) {
                String value = header.substring((CSRF_COOKIE + "=").length());
                int end = value.indexOf(';');
                assertThat(end).as("XSRF-TOKEN cookie 应带属性（如 Path/HttpOnly）").isPositive();
                return value.substring(0, end);
            }
        }
        throw new AssertionError("响应未携带 " + CSRF_COOKIE + " cookie");
    }
}
