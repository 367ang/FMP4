package com.fmp.accounting.iam.service;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.HashMap;
import java.util.Map;

/**
 * 上游客户端认证配置（P1-03-d）。
 *
 * <p>密钥属敏感凭据：仅参与 HMAC 计算，禁止写入日志（红线 10）。
 */
@ConfigurationProperties(prefix = "iam.upstream")
public class UpstreamClientProperties {

    /** 允许的时间戳偏移窗口（秒），默认 300s。 */
    private long timestampWindowSeconds = 300;

    /** nonce 占位 TTL（秒），默认 600s。 */
    private long nonceTtlSeconds = 600;

    /** clientId -> secretKey。 */
    private Map<String, String> clients = new HashMap<>();

    public long getTimestampWindowSeconds() {
        return timestampWindowSeconds;
    }

    public void setTimestampWindowSeconds(long timestampWindowSeconds) {
        this.timestampWindowSeconds = timestampWindowSeconds;
    }

    public long getNonceTtlSeconds() {
        return nonceTtlSeconds;
    }

    public void setNonceTtlSeconds(long nonceTtlSeconds) {
        this.nonceTtlSeconds = nonceTtlSeconds;
    }

    public Map<String, String> getClients() {
        return clients;
    }

    public void setClients(Map<String, String> clients) {
        this.clients = clients;
    }
}
