package com.fmp.accounting.iam.service;

import org.springframework.stereotype.Service;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.HexFormat;
import java.util.Map;

/**
 * HMAC-SHA256 报文签名服务（P1-03-d，概要设计 §11.1 上游客户端认证）。
 *
 * <p>待签名串（换行分隔，字段顺序固定）：
 * <pre>
 * {clientId}\n{timestamp}\n{nonce}\n{httpMethod}\n{requestPath}\n{bodySha256Hex}
 * </pre>
 * 使用客户端独立密钥做 HMAC-SHA256，十六进制小写输出，与请求头 {@code X-Signature} 常数时间比较。
 */
@Service
public class HmacSignatureService {

    private final UpstreamClientProperties properties;

    public HmacSignatureService(UpstreamClientProperties properties) {
        this.properties = properties;
    }

    /** 客户端是否存在。 */
    public boolean clientExists(String clientId) {
        return clientId != null && properties.getClients().containsKey(clientId);
    }

    /** 时间戳（epoch 秒）是否落在允许窗口内。 */
    public boolean isTimestampValid(long epochSeconds) {
        long now = Instant.now().getEpochSecond();
        return Math.abs(now - epochSeconds) <= properties.getTimestampWindowSeconds();
    }

    /** body 的 SHA-256（hex 小写）。 */
    public static String sha256Hex(byte[] body) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(md.digest(body));
        } catch (Exception e) {
            throw new IllegalStateException("SHA-256 不可用", e);
        }
    }

    /** 计算期望签名（hex 小写）；clientId 不存在返回 null。 */
    public String expectedSignature(String clientId, String timestamp, String nonce,
                                    String method, String path, String bodySha256Hex) {
        Map<String, String> clients = properties.getClients();
        String secret = clients.get(clientId);
        if (secret == null) {
            return null;
        }
        return sign(secret, clientId, timestamp, nonce, method, path, bodySha256Hex);
    }

    /** 常数时间比较两个签名（hex 串），防止时序侧信道。 */
    public static boolean signatureEquals(String expected, String actual) {
        if (expected == null || actual == null) {
            return false;
        }
        return MessageDigest.isEqual(expected.getBytes(StandardCharsets.UTF_8),
                actual.getBytes(StandardCharsets.UTF_8));
    }

    /** 供测试/客户端复用的签名实现。 */
    public static String sign(String secret, String clientId, String timestamp, String nonce,
                              String method, String path, String bodySha256Hex) {
        String payload = String.join("\n", clientId, timestamp, nonce,
                method.toUpperCase(), path, bodySha256Hex);
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            return HexFormat.of().formatHex(mac.doFinal(payload.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new IllegalStateException("HmacSHA256 不可用", e);
        }
    }
}
