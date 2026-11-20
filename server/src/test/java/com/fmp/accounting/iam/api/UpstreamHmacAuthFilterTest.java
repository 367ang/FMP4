package com.fmp.accounting.iam.api;

import com.fmp.accounting.shared.support.TestDb;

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
 * P1-03-d：上游 HMAC-SHA256 认证过滤器测试（P3-08 追加最小接口权限用例）。
 *
 * <p>覆盖：签名错误拒绝、重放（同 nonce）拒绝、时间戳超窗拒绝、越权接口 403、
 * 正确签名通过（到达业务层：真实接收端点对不存在接口返回 404，证明过滤器放行）。
 */
@SpringBootTest
@AutoConfigureMockMvc
class UpstreamHmacAuthFilterTest {

    private static final String CLIENT_ID = "demo-client";
    private static final String SECRET = "demo-secret-key-do-not-log";
    // 接口码随机（类加载期）：本测试断言「接口不存在 → 404（HMAC 已放行）」，
    // 固定码会在共享库中与真实配置（如演示配置包 PAY_ORDER）碰撞导致断言翻车（P3-W5-11）
    private static final String IFACE = "UT" + java.util.UUID.randomUUID()
            .toString().replace("-", "").substring(0, 12).toUpperCase();
    private static final String PATH = "/api/v1/ingestion/" + IFACE + "/records";
    private static final String BODY = "{\"sourceSystem\":\"PAYMENT\",\"records\":[]}";

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry r) {
        TestDb.apply(r);
        r.add("spring.data.redis.host", () -> "127.0.0.1");
        r.add("spring.data.redis.port", () -> "6379");
        r.add("iam.upstream.clients.demo-client", () -> SECRET);
        // P3-08 最小接口权限：demo-client 仅允许本测试随机接口码（其余接口 403）
        r.add("iam.upstream.client-interfaces.demo-client", () -> IFACE);
    }

    @Autowired
    private MockMvc mvc;

    @Autowired
    private NonceReplayGuard nonceReplayGuard;

    @Test
    void 正确签名应通过认证并到达业务层() throws Exception {
        String ts = String.valueOf(Instant.now().getEpochSecond());
        String nonce = UUID.randomUUID().toString();
        String bodyHash = HmacSignatureService.sha256Hex(BODY.getBytes());
        String sig = HmacSignatureService.sign(SECRET, CLIENT_ID, ts, nonce, "POST", PATH, bodyHash);

        // P3-08 真实接收端点接管：接口不存在 → 404（业务层错误而非 401，证明 HMAC 过滤器已放行）
        mvc.perform(post(PATH)
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("X-Client-Id", CLIENT_ID)
                        .header("X-Timestamp", ts)
                        .header("X-Nonce", nonce)
                        .header("X-Signature", sig)
                        .header("Idempotency-Key", "filter-test-" + UUID.randomUUID())
                        .content(BODY))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("ING_INTERFACE_NOT_FOUND"));
    }

    @Test
    void 未授权接口应返回403() throws Exception {
        // demo-client 允许列表仅本测试随机接口码：其他接口认证通过仍 403（最小接口权限）
        String path = "/api/v1/ingestion/OTHER_INTERFACE/records";
        String ts = String.valueOf(Instant.now().getEpochSecond());
        String nonce = UUID.randomUUID().toString();
        String bodyHash = HmacSignatureService.sha256Hex(BODY.getBytes());
        String sig = HmacSignatureService.sign(SECRET, CLIENT_ID, ts, nonce, "POST", path, bodyHash);

        mvc.perform(post(path)
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("X-Client-Id", CLIENT_ID)
                        .header("X-Timestamp", ts)
                        .header("X-Nonce", nonce)
                        .header("X-Signature", sig)
                        .content(BODY))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("UPSTREAM_INTERFACE_FORBIDDEN"));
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

        // 第一次：通过过滤器（nonce 占位；业务层对不存在接口返回 404）
        mvc.perform(post(PATH)
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("X-Client-Id", CLIENT_ID)
                        .header("X-Timestamp", ts)
                        .header("X-Nonce", nonce)
                        .header("X-Signature", sig)
                        .header("Idempotency-Key", "replay-test-" + UUID.randomUUID())
                        .content(BODY))
                .andExpect(status().isNotFound());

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
