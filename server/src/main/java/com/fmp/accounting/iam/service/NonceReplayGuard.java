package com.fmp.accounting.iam.service;

import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.time.Duration;

/**
 * 上游请求 nonce 防重放（P1-03-d，Redis R2 幂等/防重缓存用途）。
 *
 * <p>nonce 只在 TTL 内唯一：键存在即视为重放并拒绝；键随 TTL 过期自动释放，
 * 与时间戳窗口（默认 300s）配合，窗口外的请求在过滤器处已被拒绝。
 */
@Service
public class NonceReplayGuard {

    private static final String KEY_PREFIX = "iam:nonce:";

    private final StringRedisTemplate redis;
    private final Duration nonceTtl;

    public NonceReplayGuard(StringRedisTemplate redis,
                            org.springframework.core.env.Environment env) {
        this.redis = redis;
        this.nonceTtl = Duration.ofSeconds(
                env.getProperty("iam.upstream.nonce-ttl-seconds", Long.class, 600L));
    }

    /**
     * 首次见到返回 true 并占位；已存在返回 false（重放）。
     */
    public boolean tryAcquire(String clientId, String nonce) {
        Boolean ok = redis.opsForValue()
                .setIfAbsent(KEY_PREFIX + clientId + ":" + nonce, "1", nonceTtl);
        return Boolean.TRUE.equals(ok);
    }
}
