package com.fmp.accounting.shared.support;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIf;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 幂等键存取组件集成测试（P1-08-d / R2 DoD：同 requestId 重复请求返回原结果）。
 *
 * <p>直连本地 Redis（127.0.0.1:6379），通过环境变量 {@code IDEMPOTENCY_IT_LOCAL=true} 启用。
 */
@SpringBootTest
@org.junit.jupiter.api.Tag(TestTags.LOCAL)
@EnabledIf(value = "com.fmp.accounting.shared.support.IdempotencyKeyStoreIT#isLocalEnabled",
        disabledReason = "未设置 IDEMPOTENCY_IT_LOCAL=true，跳过本地 Redis 集成测试")
class IdempotencyKeyStoreIT {

    static boolean isLocalEnabled() {
        return "true".equalsIgnoreCase(System.getenv("IDEMPOTENCY_IT_LOCAL"));
    }

    @Autowired
    private IdempotencyKeyStore store;

    public record DemoResult(String requestId, int executionSeq) {
    }

    @Test
    void 同requestId重复请求返回原结果() {
        String requestId = "it-" + UUID.randomUUID();
        AtomicInteger execCount = new AtomicInteger(0);

        DemoResult first = store.executeOnce(requestId, Duration.ofMinutes(5), DemoResult.class,
                () -> new DemoResult(requestId, execCount.incrementAndGet()));
        // 重复请求 5 次
        for (int i = 0; i < 5; i++) {
            DemoResult replayed = store.executeOnce(requestId, Duration.ofMinutes(5), DemoResult.class,
                    () -> new DemoResult(requestId, execCount.incrementAndGet()));
            assertThat(replayed).isEqualTo(first);
        }

        // 命令只真实执行 1 次，重复请求全部返回原结果
        assertThat(execCount.get()).isEqualTo(1);
        assertThat(first.executionSeq()).isEqualTo(1);
    }

    @Test
    void 并发重复请求仅一次执行() throws InterruptedException {
        String requestId = "it-concurrent-" + UUID.randomUUID();
        AtomicInteger execCount = new AtomicInteger(0);
        int threads = 20;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch start = new CountDownLatch(1);
        CountDownLatch done = new CountDownLatch(threads);
        DemoResult[] results = new DemoResult[threads];

        for (int i = 0; i < threads; i++) {
            final int idx = i;
            pool.submit(() -> {
                ready.countDown();
                try {
                    start.await();
                    results[idx] = store.executeOnce(requestId, Duration.ofMinutes(5), DemoResult.class,
                            () -> new DemoResult(requestId, execCount.incrementAndGet()));
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                } finally {
                    done.countDown();
                }
            });
        }
        assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
        start.countDown();
        assertThat(done.await(10, TimeUnit.SECONDS)).isTrue();
        pool.shutdownNow();

        // 20 并发同 requestId：只执行 1 次，所有请求拿到同一原结果
        assertThat(execCount.get()).isEqualTo(1);
        for (DemoResult r : results) {
            assertThat(r).isEqualTo(results[0]);
        }
    }
}
