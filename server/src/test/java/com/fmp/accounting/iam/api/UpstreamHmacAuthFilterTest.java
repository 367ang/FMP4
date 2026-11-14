package com.fmp.accounting.iam.api;

import com.fmp.accounting.iam.service.HmacSignatureService;
import com.fmp.accounting.iam.service.NonceReplayGuard;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import java.time.Instant;
import java.util.UUID;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * P1-03-d：上游 HMAC-SHA256 认证过滤器测试。
 *
 * <p>覆盖：签名错误拒绝、重放（同 nonce）拒绝、时间戳超窗拒绝、正确签名通过。
 */
@SpringBootTest
@AutoConfigureMockMvc
class UpstreamHmacAuthFilterTest {

    private static final String CLIENT_ID = "demo-client";
    private static final String SECRET = "demo-secret-key-do-not-log";
    private static final String PATH = "/api/v1/ingestion/PAY_ORDER/records";
    private static final String BODY = "{\"sourceSystem\":\"PAYMENT\",\"records\":[]}";

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry r) {
        r.add("spring.datasource.url", () -> "jdbc:postgresql://localhost:5432/fmp_dev");
        r.add("spring.datasource.username", () -> System.getenv().getOrDefault("DB_USERNAME", "postgres"));
        r.add("spring.datasource.password", () -> System.getenv().getOrDefault("DB_PASSWORD", ""));
        r.add("spring.data.redis.host", () -> "127.0.0.1");
        r.add("spring.data.redis.port", () -> "6379");
        r.add("iam.upstream.clients.demo-client", () -> SECRET);
    }

    @Autowired
    private MockMvc mvc;

    @Autowired
    private NonceReplayGuard nonceReplayGuard;

    @Test
    void 正确签名应通过并返回202() throws Exception {
        String ts = String.valueOf(Instant.now().getEpochSecond());
        String nonce = UUID.randomUUID().toString();
        String bodyHash = HmacSignatureService.sha256Hex(BODY.getBytes());
        String sig = HmacSignatureService.sign(SECRET, CLIENT_ID, ts, nonce, "POST", PATH, bodyHash);

        mvc.perform(post(PATH)
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("X-Client-Id", CLIENT_ID)
                        .header("X-Timestamp", ts)
                        .header("X-Nonce", nonce)
                        .header("X-Signature", sig)
                        .content(BODY))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.accepted").value(true))
                .andExpect(jsonPath("$.clientId").value(CLIENT_ID));
    }

    @Test
    void 签名错误应返回401() throws Exception {
        String ts = String.valueOf(Instant.now().getEpochSecond());
        String nonce = UUID.randomUUID().toString();
        String bodyHash = HmacSignatureService.sha256Hex(BODY.getBytes());
        String sig = HmacSignatureService.sign("wrong-secret", CLIENT_ID, ts, nonce, "POST", PATH, bodyHash);

        mvc.perform(post(PATH)
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("X-Client-Id", CLIENT_ID)
                        .header("X-Timestamp", ts)
                        .header("X-Nonce", nonce)
                        .header("X-Signature", sig)
                        .content(BODY))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UPSTREAM_AUTH_FAILED"));
    }

    @Test
    void 同一nonce重放应返回401() throws Exception {
        String ts = String.valueOf(Instant.now().getEpochSecond());
        String nonce = UUID.randomUUID().toString();
        String bodyHash = HmacSignatureService.sha256Hex(BODY.getBytes());
        String sig = HmacSignatureService.sign(SECRET, CLIENT_ID, ts, nonce, "POST", PATH, bodyHash);

        // 第一次：通过（占位 nonce）
        mvc.perform(post(PATH)
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("X-Client-Id", CLIENT_ID)
                        .header("X-Timestamp", ts)
                        .header("X-Nonce", nonce)
                        .header("X-Signature", sig)
                        .content(BODY))
                .andExpect(status().isAccepted());

        // 第二次：同 nonce 重放，应被拒绝
        mvc.perform(post(PATH)
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("X-Client-Id", CLIENT_ID)
                        .header("X-Timestamp", ts)
                        .header("X-Nonce", nonce)
                        .header("X-Signature", sig)
                        .content(BODY))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UPSTREAM_REPLAY_REJECTED"));
    }

    @Test
    void 时间戳超出窗口应返回401() throws Exception {
        String ts = String.valueOf(Instant.now().getEpochSecond() - 3600); // 1 小时前
        String nonce = UUID.randomUUID().toString();
        String bodyHash = HmacSignatureService.sha256Hex(BODY.getBytes());
        String sig = HmacSignatureService.sign(SECRET, CLIENT_ID, ts, nonce, "POST", PATH, bodyHash);

        mvc.perform(post(PATH)
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("X-Client-Id", CLIENT_ID)
                        .header("X-Timestamp", ts)
                        .header("X-Nonce", nonce)
                        .header("X-Signature", sig)
                        .content(BODY))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UPSTREAM_AUTH_FAILED"));
    }

    @Test
    void 缺少认证头应返回401() throws Exception {
        mvc.perform(post(PATH)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(BODY))
                .andExpect(status().isUnauthorized());
    }
}
