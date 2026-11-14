package com.fmp.accounting.iam.api;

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
 */
@SpringBootTest
@AutoConfigureMockMvc
class AuthAndAuthorizationTest {

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry r) {
        r.add("spring.datasource.url", () -> "jdbc:postgresql://localhost:5432/fmp_dev");
        r.add("spring.datasource.username", () -> System.getenv().getOrDefault("DB_USERNAME", "postgres"));
        r.add("spring.datasource.password", () -> System.getenv().getOrDefault("DB_PASSWORD", ""));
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

        mvc.perform(get("/api/v1/demo/admin-only").cookie(session))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));
    }

    @Test
    void admin可访问admin端点() throws Exception {
        Cookie session = loginAndGetSessionCookie("admin", "admin123");

        mvc.perform(get("/api/v1/demo/admin-only").cookie(session))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.operator").value("admin"));
    }

    @Test
    void 未认证访问受保护API返回401() throws Exception {
        mvc.perform(get("/api/v1/demo/admin-only"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void 登出后原会话失效() throws Exception {
        Cookie session = loginAndGetSessionCookie("admin", "admin123");

        mvc.perform(post("/api/v1/auth/logout").cookie(session))
                .andExpect(status().isNoContent());

        // 原会话已失效，访问受保护资源应返回 401
        mvc.perform(get("/api/v1/auth/me").cookie(session))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void 错误密码返回401() throws Exception {
        mvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"admin\",\"password\":\"wrong\"}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("BAD_CREDENTIALS"));
    }

    private org.springframework.test.web.servlet.ResultActions login(String username, String password)
            throws Exception {
        return mvc.perform(post("/api/v1/auth/login")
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
