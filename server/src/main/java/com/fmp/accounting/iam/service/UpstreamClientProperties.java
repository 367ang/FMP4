package com.fmp.accounting.iam.service;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;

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

    /**
     * clientId -> 允许推送的 interfaceCode 集合（P3-08 最小接口权限）。
     *
     * <p>安全默认：未出现在本表（或允许列表为空）的客户端 deny 全部接口。
     */
    private Map<String, Set<String>> clientInterfaces = new HashMap<>();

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

    public Map<String, Set<String>> getClientInterfaces() {
        return clientInterfaces;
    }

    public void setClientInterfaces(Map<String, Set<String>> clientInterfaces) {
        this.clientInterfaces = clientInterfaces;
    }

    /**
     * 客户端是否允许推送指定接口（P3-08 最小接口权限）。
     *
     * <p>未配置允许列表的客户端 deny 全部（安全默认），配置后仅允许列表内接口。
     */
    public boolean isInterfaceAllowed(String clientId, String interfaceCode) {
        Set<String> allowed = clientInterfaces.get(clientId);
        return allowed != null && !allowed.isEmpty() && allowed.contains(interfaceCode);
    }
}
