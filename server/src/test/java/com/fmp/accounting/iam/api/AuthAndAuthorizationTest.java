package com.fmp.accounting.iam.api;

import com.fmp.accounting.shared.support.TestDb;

import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * P1-03-a/c：登录、会话与 403 权限双重校验测试。
 *
 * <p>覆盖：
 * <ul>
 *   <li>admin/admin123 登录成功并返回会话 Cookie；</li>
 *   <li>viewer 访问 admin-only 端点返回 403（后端双重校验，不只前端隐藏）；</li>
 *   <li>未认证访问受保护 API 返回 401；</li>
 *   <li>登出后原会话失效。</li>
 * </ul>
 *
 * <p>登录/登出请求经 {@code csrf()} 后处理器携带合法 token：P3 CSRF 收口后登录/登出豁免
 * 已退役（见 {@link SecurityConfig}），本测试聚焦登录/会话/权限业务回归，CSRF 链路本身
 * 由 {@link CsrfProtectionIT} 以真实 cookie token 验证。
 */
@SpringBootTest
@AutoConfigureMockMvc
class AuthAndAuthorizationTest {

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry r) {
        TestDb.apply(r);
        r.add("spring.data.redis.host", () -> "127.0.0.1");
        r.add("spring.data.redis.port", () -> "6379");
    }

    @Autowired
    private MockMvc mvc;

    @Test
    void admin登录成功并携带会话Cookie() throws Exception {
        MvcResult result = login("admin", "admin123")
                .andExpect(jsonPath("$.username").value("admin"))
                .andExpect(jsonPath("$.roles[0]").value("ROLE_ADMIN"))
                .andReturn();

        Cookie session = result.getResponse().getCookie("SESSION");
        assertThat(session).isNotNull();
        assertThat(session.isHttpOnly()).isTrue();
    }

    @Test
    void viewer登录成功但访问admin端点返回403() throws Exception {
        Cookie session = loginAndGetSessionCookie("viewer", "viewer123");

        mvc.perform(get("/api/v1/iam/admin-probe").cookie(session))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));
    }

    @Test
    void admin可访问admin端点() throws Exception {
        Cookie session = loginAndGetSessionCookie("admin", "admin123");

        mvc.perform(get("/api/v1/iam/admin-probe").cookie(session))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.allowed").value(true));
    }

    @Test
    void 未认证访问受保护API返回401() throws Exception {
        mvc.perform(get("/api/v1/iam/admin-probe"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void 登出后原会话失效() throws Exception {
        Cookie session = loginAndGetSessionCookie("admin", "admin123");

        mvc.perform(post("/api/v1/auth/logout").with(csrf()).cookie(session))
                .andExpect(status().isNoContent());

        // 原会话已失效，访问受保护资源应返回 401
        mvc.perform(get("/api/v1/auth/me").cookie(session))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void 错误密码返回401() throws Exception {
        mvc.perform(post("/api/v1/auth/login")
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"admin\",\"password\":\"wrong\"}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("BAD_CREDENTIALS"));
    }

    private org.springframework.test.web.servlet.ResultActions login(String username, String password)
            throws Exception {
        return mvc.perform(post("/api/v1/auth/login")
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"" + username + "\",\"password\":\"" + password + "\"}"))
                .andExpect(status().isOk());
    }

    private Cookie loginAndGetSessionCookie(String username, String password) throws Exception {
        MvcResult result = login(username, password).andReturn();
        Cookie session = result.getResponse().getCookie("SESSION");
        assertThat(session).as("登录后应种下 SESSION Cookie").isNotNull();
        return session;
    }
}
