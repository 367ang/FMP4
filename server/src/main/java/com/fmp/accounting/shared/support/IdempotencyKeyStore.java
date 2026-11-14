package com.fmp.accounting.shared.support;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.Optional;
import java.util.function.Supplier;

/**
 * 幂等键存取组件（P1-08-d / R2）：同 requestId 重复请求返回原结果。
 *
 * <p>语义（概要设计 §8.2「上游请求/命令携带 requestId，服务端唯一防重」）：
 * <ul>
 *   <li>首次执行：以 {@code SET NX EX} 占位执行结果，返回新结果；</li>
 *   <li>重复请求：同 requestId 直接返回已缓存的首次结果，不重复执行命令。</li>
 * </ul>
 *
 * <p>Redis 仅用于会话（R1，由 P1-03 负责）与幂等键/请求防重（本组件），
 * 不用于账表缓存与账务锁（AGENTS.md 技术栈红线）。
 */
@Component
public class IdempotencyKeyStore {

    /** Redis 键前缀：幂等键命名空间，与会话键区分 */
    public static final String KEY_PREFIX = "fmp:idempotency:";

    private final StringRedisTemplate redisTemplate;
    private final ObjectMapper objectMapper;

    public IdempotencyKeyStore(StringRedisTemplate redisTemplate, ObjectMapper objectMapper) {
        this.redisTemplate = redisTemplate;
        this.objectMapper = objectMapper;
    }

    /** 并发窗口内的执行中占位标记 */
    private static final String IN_PROGRESS = "{\"__in_progress\":true}";
    /** 并发窗口：同一 requestId 的并发请求在此窗口内收敛为一次执行 */
    private static final Duration CONCURRENT_WINDOW = Duration.ofSeconds(30);
    /** 等待并发首次执行结果的单次间隔与总时长 */
    private static final long WAIT_INTERVAL_MS = 50;
    private static final long WAIT_TIMEOUT_MS = 10_000;

    /**
     * 幂等执行：同 requestId 首次执行并缓存结果（带 TTL），重复请求直接返回首次结果。
     *
     * <p>并发语义：{@code SET NX} 抢占执行权，未抢到者等待抢到者写回结果后返回同一原结果
     * （SET NX 本身不具备「执行中」状态，需自旋等待收敛，避免并发下重复执行）。
     *
     * @param requestId 命令幂等键，不可为空
     * @param ttl       结果保留时长（防重窗口）
     * @param resultType 结果类型
     * @param action    实际命令（仅在首次请求时执行）
     * @param <T>       结果类型
     * @return 首次执行结果（重复请求返回缓存的原结果）
     */
    public <T> T executeOnce(String requestId, Duration ttl, Class<T> resultType, Supplier<T> action) {
        if (requestId == null || requestId.isBlank()) {
            throw new IllegalArgumentException("requestId 不能为空");
        }
        String key = KEY_PREFIX + requestId;
        String cached = redisTemplate.opsForValue().get(key);
        if (cached != null && !IN_PROGRESS.equals(cached)) {
            return read(cached, resultType);
        }
        // SET NX 抢占执行权（带并发窗口 TTL，防止抢到者崩溃后键永不释放）
        Boolean won = redisTemplate.opsForValue().setIfAbsent(key, IN_PROGRESS, CONCURRENT_WINDOW);
        if (Boolean.TRUE.equals(won)) {
            try {
                T result = action.get();
                redisTemplate.opsForValue().set(key, write(result), ttl);
                return result;
            } catch (RuntimeException e) {
                // 执行失败删除占位，允许后续重试（不缓存失败结果）
                redisTemplate.delete(key);
                throw e;
            }
        }
        // 未抢到：等待抢到者写回结果，返回同一原结果
        long deadline = System.currentTimeMillis() + WAIT_TIMEOUT_MS;
        while (System.currentTimeMillis() < deadline) {
            String value = redisTemplate.opsForValue().get(key);
            if (value != null && !IN_PROGRESS.equals(value)) {
                return read(value, resultType);
            }
            try {
                Thread.sleep(WAIT_INTERVAL_MS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException("等待幂等结果时被中断", e);
            }
        }
        throw new IllegalStateException("等待同 requestId 首次执行结果超时: " + requestId);
    }

    /**
     * 查询某 requestId 是否已有结果（不触发执行；并发占位的执行中状态不算结果）。
     */
    public <T> Optional<T> find(String requestId, Class<T> resultType) {
        String json = redisTemplate.opsForValue().get(KEY_PREFIX + requestId);
        if (json == null || IN_PROGRESS.equals(json)) {
            return Optional.empty();
        }
        return Optional.of(read(json, resultType));
    }

    private String write(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("幂等结果序列化失败", e);
        }
    }

    private <T> T read(String json, Class<T> type) {
        try {
            return objectMapper.readValue(json, type);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("幂等结果反序列化失败", e);
        }
    }
}
