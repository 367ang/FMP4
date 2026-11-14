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
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * P1-07-c：超时标记 INTERRUPTED 可重跑，且重跑幂等不重复执行。
 */
@SpringBootTest
class BatchJobInterruptRerunTest {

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
    private BatchItemService itemService;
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
    void 超时批次被标记INTERRUPTED且许可被回收() {
        BatchJob job = batchJobService.createBatch("TIMEOUT_TYPE", "{}", null);
        var claim = batchJobService.claim("TIMEOUT_TYPE", "w1");
        assertThat(claim.claimed()).isTrue();

        // 模拟超时：把 lock_until 拨到过去
        jdbc.update("UPDATE batch_job SET lock_until = now() - interval '1 second' WHERE id = ?", job.getId());

        int interrupted = batchJobService.interruptExpired();
        assertThat(interrupted).isEqualTo(1);

        BatchJob after = batchJobService.getById(job.getId());
        assertThat(after.getStatus()).isEqualTo(BatchStatus.INTERRUPTED);
        // 许可已回收
        assertThat(jdbc.queryForObject("SELECT count(*) FROM job_permit", Integer.class)).isZero();
    }

    @Test
    void INTERRUPTED可重跑且重跑不重复执行已处理明细() {
        BatchJob job = batchJobService.createBatch("RERUN_TYPE", "{}", null);
        long batchId = job.getId();

        // 第一次运行：认领并处理 3 个明细
        var claim = batchJobService.claim("RERUN_TYPE", "w1");
        assertThat(claim.claimed()).isTrue();
        AtomicInteger executed = new AtomicInteger();
        for (int i = 0; i < 3; i++) {
            processItem(batchId, "item-" + i, executed);
        }
        assertThat(executed.get()).isEqualTo(3);
        assertThat(itemService.listByBatch(batchId)).hasSize(3);

        // 模拟中断：置为 INTERRUPTED
        BatchJob current = batchJobService.getById(batchId);
        jdbc.update("UPDATE batch_job SET status='INTERRUPTED' WHERE id=?", batchId);

        // 重跑
        boolean rerunOk = batchJobService.rerun(batchId);
        assertThat(rerunOk).isTrue();
        assertThat(batchJobService.getById(batchId).getStatus()).isEqualTo(BatchStatus.PENDING);

        // 第二次运行：重新认领，重跑同样 3 个 item_key
        var reclaim = batchJobService.claim("RERUN_TYPE", "w2");
        assertThat(reclaim.claimed()).isTrue();
        for (int i = 0; i < 3; i++) {
            processItem(batchId, "item-" + i, executed);
        }
        // 幂等：item_key 已存在，declareIfAbsent 返回 null，业务逻辑不重复执行
        assertThat(executed.get()).isEqualTo(3);
        // 明细仍只有 3 条，无重复
        assertThat(itemService.listByBatch(batchId)).hasSize(3);
    }

    @Test
    void 重跑只补做PENDING项_已成功项被SKIPPED不重复() {
        BatchJob job = batchJobService.createBatch("PARTIAL_TYPE", "{}", null);
        long batchId = job.getId();
        var claim = batchJobService.claim("PARTIAL_TYPE", "w1");
        assertThat(claim.claimed()).isTrue();

        // 声明 4 个明细，只成功处理前 2 个，后 2 个留 PENDING（模拟中断现场）
        AtomicInteger executed = new AtomicInteger();
        for (int i = 0; i < 4; i++) {
            BatchItem it = itemService.declareIfAbsent(batchId, "k" + i);
            if (it != null && i < 2) {
                itemService.finish(it.getId(), it.getRowVersion(), BatchItemStatus.SUCCEEDED, "ok");
                executed.incrementAndGet();
            }
        }
        assertThat(executed.get()).isEqualTo(2);
        assertThat(itemService.listPendingByBatch(batchId)).hasSize(2);

        // 中断 + 重跑
        jdbc.update("UPDATE batch_job SET status='INTERRUPTED' WHERE id=?", batchId);
        batchJobService.rerun(batchId);
        var reclaim = batchJobService.claim("PARTIAL_TYPE", "w2");
        assertThat(reclaim.claimed()).isTrue();

        // 重跑：已 SUCCEEDED 的项由唯一约束幂等跳过；PENDING 的项继续
        for (int i = 0; i < 4; i++) {
            BatchItem it = itemService.declareIfAbsent(batchId, "k" + i);
            if (it != null) {
                itemService.finish(it.getId(), it.getRowVersion(), BatchItemStatus.SUCCEEDED, "ok");
                executed.incrementAndGet();
            }
        }
        // 只补做了 2 个 PENDING，总共执行 4 次而非 8 次
        assertThat(executed.get()).isEqualTo(4);
        List<BatchItem> all = itemService.listByBatch(batchId);
        assertThat(all).hasSize(4);
        assertThat(all).allMatch(i -> i.getStatus() == BatchItemStatus.SUCCEEDED);
    }

    private void processItem(long batchId, String key, AtomicInteger executed) {
        BatchItem it = itemService.declareIfAbsent(batchId, key);
        if (it != null) {
            // 模拟真实业务执行
            executed.incrementAndGet();
            itemService.finish(it.getId(), it.getRowVersion(), BatchItemStatus.SUCCEEDED, "done");
        }
        // it == null 表示重跑命中幂等，跳过不执行
    }
}
