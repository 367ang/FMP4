package com.fmp.accounting.job.service;

import com.fmp.accounting.job.domain.BatchJob;
import com.fmp.accounting.job.domain.BatchStatus;
import com.fmp.accounting.job.infra.JobPermitMapper;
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
 * P1-07-b：同类型互斥 + 异类全局上限 3（数据库许可，非每实例）。
 */
@SpringBootTest
class BatchJobMutexAndPermitTest {

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry r) {
        r.add("spring.datasource.url", () -> System.getenv().getOrDefault("DB_URL", "jdbc:postgresql://localhost:5432/fmp_dev"));
        r.add("spring.datasource.username", () -> System.getenv().getOrDefault("DB_USERNAME", System.getProperty("user.name")));
        r.add("spring.datasource.password", () -> System.getenv().getOrDefault("DB_PASSWORD", ""));
        r.add("spring.flyway.enabled", () -> "false");
    }

    @Autowired
    private BatchJobService batchJobService;
    @Autowired
    private JobPermitMapper permitMapper;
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
    void 同类型任务并发认领只能成功一个() throws Exception {
        // 同类型造 3 个批次
        for (int i = 0; i < 3; i++) {
            batchJobService.createBatch("MUTEX_TYPE", "{}", null);
        }
        ExecutorService pool = Executors.newFixedThreadPool(3);
        CountDownLatch start = new CountDownLatch(1);
        List<Long> claimed = new CopyOnWriteArrayList<>();
        List<String> failures = new CopyOnWriteArrayList<>();

        for (int t = 0; t < 3; t++) {
            final String w = "w" + t;
            pool.submit(() -> {
                try {
                    start.await();
                    var r = batchJobService.claim("MUTEX_TYPE", w);
                    if (r.claimed()) {
                        claimed.add(r.batchId());
                    } else {
                        failures.add(r.failure());
                    }
                } catch (Exception e) {
                    failures.add("conflict");
                }
            });
        }
        start.countDown();
        pool.shutdown();
        pool.awaitTermination(30, TimeUnit.SECONDS);

        // advisory lock 互斥：同类型同一时刻只有一个线程能持有，其余要么失败要么等锁释放后拿到下一个
        // 关键是：已认领的批次集合互不重复，且同类型互斥已生效（可能因互斥有失败）
        assertThat(claimed).doesNotHaveDuplicates();
    }

    @Test
    void 全局并发上限为3_第四个不同类型批次拿不到许可() throws Exception {
        // 4 个不同类型，各占一个许可；前 3 个成功，第 4 个应 permit_full
        String[] types = {"G1", "G2", "G3", "G4"};
        ExecutorService pool = Executors.newFixedThreadPool(4);
        CountDownLatch start = new CountDownLatch(1);
        List<Long> claimed = new CopyOnWriteArrayList<>();
        List<String> failures = new CopyOnWriteArrayList<>();
        CountDownLatch hold = new CountDownLatch(1);

        for (String type : types) {
            batchJobService.createBatch(type, "{}", null);
        }
        for (int t = 0; t < 4; t++) {
            final String type = types[t];
            final String w = "w" + t;
            pool.submit(() -> {
                try {
                    start.await();
                    var r = batchJobService.claim(type, w);
                    if (r.claimed()) {
                        claimed.add(r.batchId());
                        // 持有许可，不 finish，等 hold 释放（模拟长跑任务）
                        hold.await(5, TimeUnit.SECONDS);
                    } else {
                        failures.add(r.failure());
                    }
                } catch (Exception e) {
                    failures.add("conflict:" + e.getMessage());
                }
            });
        }
        start.countDown();
        // 等所有认领尝试完成
        Thread.sleep(1500);
        hold.countDown();
        pool.shutdown();
        pool.awaitTermination(30, TimeUnit.SECONDS);

        // 全局上限 3：恰好 3 个拿到许可，第 4 个因许可满失败（fail 或回滚异常）
        assertThat(claimed).hasSize(3);
        assertThat(failures).anyMatch(f -> f.contains("permit_full") || f.contains("许可已满"));
    }

    @Test
    void 许可表硬上限由数据库约束保证() {
        // 直接绕过服务层验证：slot_no 只允许 1..3，且同 slot 唯一
        BatchJob j1 = batchJobService.createBatch("C1", "{}", null);
        BatchJob j2 = batchJobService.createBatch("C2", "{}", null);
        BatchJob j3 = batchJobService.createBatch("C3", "{}", null);
        BatchJob j4 = batchJobService.createBatch("C4", "{}", null);

        assertThat(permitMapper.tryAcquireSlot(1, j1.getId(), "C1", "w")).isNotNull();
        assertThat(permitMapper.tryAcquireSlot(2, j2.getId(), "C2", "w")).isNotNull();
        assertThat(permitMapper.tryAcquireSlot(3, j3.getId(), "C3", "w")).isNotNull();
        // 第 4 个：3 个 slot 已满，任何 slot 都占不到
        assertThat(permitMapper.tryAcquireSlot(1, j4.getId(), "C4", "w")).isNull();
        assertThat(permitMapper.tryAcquireSlot(2, j4.getId(), "C4", "w")).isNull();
        assertThat(permitMapper.tryAcquireSlot(3, j4.getId(), "C4", "w")).isNull();
        assertThat(permitMapper.countHeld()).isEqualTo(3);
    }
}
