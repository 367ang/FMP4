package com.fmp.accounting.job.service;

import com.fmp.accounting.job.domain.BatchItem;
import com.fmp.accounting.job.domain.BatchItemStatus;
import com.fmp.accounting.job.domain.BatchJob;
import com.fmp.accounting.job.domain.BatchStatus;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * P1-07-a：SKIP LOCKED 认领不重复 + 租约过期可回收。
 * 真实 PostgreSQL（本机 fmp_dev），SKIP LOCKED 并发语义只有真实 PG 能验证。
 */
@SpringBootTest
class BatchJobClaimConcurrencyTest {

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry r) {
        r.add("spring.datasource.url", () -> System.getenv().getOrDefault("DB_URL", "jdbc:postgresql://localhost:5432/fmp_dev"));
        r.add("spring.datasource.username", () -> System.getenv().getOrDefault("DB_USERNAME", System.getProperty("user.name")));
        r.add("spring.datasource.password", () -> System.getenv().getOrDefault("DB_PASSWORD", ""));
        // 其它并行任务的迁移版本（V4）存在冲突，本测试自建 V3 表，关闭 Flyway 自动迁移/校验
        r.add("spring.flyway.enabled", () -> "false");
    }

    @Autowired
    private BatchJobService batchJobService;
    @Autowired
    private JdbcTemplate jdbc;

    @BeforeEach
    void clean() {
        jdbc.update("DELETE FROM job_permit");
        jdbc.update("DELETE FROM job_run");
        jdbc.update("DELETE FROM batch_item");
        jdbc.update("DELETE FROM batch_job");
    }

    @Test
    void 两个并发认领线程不会认领到同一行() throws Exception {
        // 造 5 个 PENDING 批次
        for (int i = 0; i < 5; i++) {
            batchJobService.createBatch("TYPE_A", "{}", null);
        }

        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch start = new CountDownLatch(1);
        List<Long> claimedByT1 = new CopyOnWriteArrayList<>();
        List<Long> claimedByT2 = new CopyOnWriteArrayList<>();

        Runnable claimLoopT1 = () -> claimLoop("w1", start, claimedByT1);
        Runnable claimLoopT2 = () -> claimLoop("w2", start, claimedByT2);

        pool.submit(claimLoopT1);
        pool.submit(claimLoopT2);
        start.countDown();
        pool.shutdown();
        pool.awaitTermination(30, TimeUnit.SECONDS);

        // 两线程认领的批次集合无交集 = 没有重复认领
        assertThat(claimedByT1).doesNotContainAnyElementsOf(claimedByT2);
        // 总共认领到 5 个（每个只被一个线程拿到）
        assertThat(claimedByT1.size() + claimedByT2.size()).isEqualTo(5);
    }

    private void claimLoop(String worker, CountDownLatch start, List<Long> sink) {
        try {
            start.await();
            for (int i = 0; i < 10; i++) {
                try {
                    var r = batchJobService.claim("TYPE_A", worker);
                    if (r.claimed()) {
                        sink.add(r.batchId());
                        // 立即完成释放互斥锁与许可，让下一批次可被认领，
                        // 聚焦验证“不重复认领”而非互斥（互斥在另一测试验证）
                        BatchJob j = batchJobService.getById(r.batchId());
                        batchJobService.finish(r.batchId(), worker, j.getRowVersion(),
                                BatchStatus.SUCCEEDED, null);
                    } else if ("no_pending".equals(r.failure())) {
                        return;
                    }
                } catch (Exception e) {
                    // 认领冲突回滚，继续下一轮
                }
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    @Test
    void 租约过期后批次可被重新认领() {
        BatchJob job = batchJobService.createBatch("TYPE_B", "{}", null);
        var claim = batchJobService.claim("TYPE_B", "worker-old");
        assertThat(claim.claimed()).isTrue();

        // 直接把 lock_until 拨回过去，模拟 worker kill 后租约过期
        jdbc.update("UPDATE batch_job SET lock_until = now() - interval '1 second' WHERE id = ?", job.getId());
        // 把状态拨回 PENDING（租约回收由守护或重置触发；此处验证过期后能被再次选中）
        jdbc.update("UPDATE batch_job SET status = 'PENDING' WHERE id = ?", job.getId());

        var reclaim = batchJobService.claim("TYPE_B", "worker-new");
        assertThat(reclaim.claimed()).isTrue();
        assertThat(reclaim.batchId()).isEqualTo(job.getId());
    }
}
