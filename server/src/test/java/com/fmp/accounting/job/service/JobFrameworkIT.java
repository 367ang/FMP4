package com.fmp.accounting.job.service;

import com.fmp.accounting.shared.batch.BatchHandler;
import com.fmp.accounting.shared.batch.BatchItemResult;
import com.fmp.accounting.shared.support.TestDb;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIf;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * job 框架补齐集成测试（P3-11 / issue #15 验收 6，直连本地真实 PG + Redis）。
 *
 * <p>运行模式：本机无 docker，直连本地 PG（环境变量 DB_URL 指向独立库），
 * 通过环境变量 {@code INGESTION_JOB_IT_LOCAL=true} 启用；worker/scheduler 用
 * {@code @DynamicPropertySource} 显式开启并压缩间隔（测试基线 application.yml 默认关闭，
 * 避免与既有 IT 上下文互相认领批次）。轮询用轻量自旋（不引入 Awaitility 依赖）。
 *
 * <p>覆盖：定时调度 cron 到期创建批次 + next_run_at CAS 推进（重复触发不叠加）、
 * worker 认领处理（item 幂等落库与状态、result_message 运行日志）、未预期异常置
 * INTERRUPTED 且 rerun 安全（重跑后批次成功、批次重复触发不叠加）。
 */
@SpringBootTest(properties = {
        "fmp.job.worker.enabled=true",
        "fmp.job.worker.interval-ms=200",
        "fmp.job.scheduler.enabled=true",
        "fmp.job.scheduler.interval-ms=200"})
@Tag(com.fmp.accounting.shared.support.TestTags.LOCAL)
@EnabledIf(value = "com.fmp.accounting.job.service.JobFrameworkIT#isLocalItEnabled",
        disabledReason = "未设置 INGESTION_JOB_IT_LOCAL=true，跳过 job 框架集成测试")
class JobFrameworkIT {

    /** 可编程测试 handler（@TestConfiguration 注册；jobType 随机隔离） */
    static class ProgrammableHandler implements BatchHandler {

        final String type = "JIT" + UUID.randomUUID().toString().replace("-", "").substring(0, 12).toUpperCase();
        /** processItem 收到的 itemKey（按调用顺序） */
        final List<String> processedKeys = new CopyOnWriteArrayList<>();
        final AtomicInteger prepareCount = new AtomicInteger();
        final AtomicInteger selectCount = new AtomicInteger();
        /** selectItemKeys 抛异常（构造 worker 未预期异常 → INTERRUPTED） */
        final AtomicReference<Boolean> failSelect = new AtomicReference<>(false);
        volatile List<String> items = List.of("a", "b");

        @Override
        public String jobType() {
            return type;
        }

        @Override
        public void prepare(com.fmp.accounting.shared.batch.BatchContext context, String params) {
            prepareCount.incrementAndGet();
        }

        @Override
        public List<String> selectItemKeys(long batchId, String params) {
            selectCount.incrementAndGet();
            if (Boolean.TRUE.equals(failSelect.get())) {
                throw new IllegalStateException("IT 模拟选数异常（未预期异常 → INTERRUPTED）");
            }
            return items;
        }

        @Override
        public BatchItemResult processItem(long batchId, String itemKey, String params) {
            processedKeys.add(itemKey);
            return BatchItemResult.ok("IT 处理完成：" + itemKey);
        }
    }

    @TestConfiguration
    static class HandlerConfig {

        @Bean
        ProgrammableHandler programmableHandler() {
            return new ProgrammableHandler();
        }
    }

    static boolean isLocalItEnabled() {
        return "true".equalsIgnoreCase(System.getenv("INGESTION_JOB_IT_LOCAL"));
    }

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry r) {
        TestDb.apply(r);
        r.add("spring.data.redis.host", () -> "127.0.0.1");
        r.add("spring.data.redis.port", () -> "6379");
    }

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @org.junit.jupiter.api.BeforeAll
    static void drainStaleBatches(@org.springframework.beans.factory.annotation.Autowired JdbcTemplate jdbc) {
        // 全量门禁场景：前序 IT 遗留的 PENDING/RUNNING 批次会按 id 最旧优先被认领，令本类批次排队。
        // 清理为 INTERRUPTED（与超时守护 interruptExpired 同语义），保证认领顺序在本类批次内。
        jdbc.update("UPDATE batch_job SET status = 'INTERRUPTED', locked_by = NULL, lock_until = NULL "
                + "WHERE status IN ('PENDING', 'RUNNING')");
    }

    @org.junit.jupiter.api.BeforeEach
    void resetHandler() {
        handler.processedKeys.clear();
        handler.failSelect.set(false);
        handler.prepareCount.set(0);
        handler.selectCount.set(0);
        handler.items = List.of("a", "b");
    }

    @Autowired
    private BatchRuntime batchRuntime;

    @Autowired
    private ProgrammableHandler handler;

    // ===== 定时调度：cron 到期创建批次 + 重复触发不叠加 =====

    @Test
    void 定时调度cron到期创建批次_nextRunAt推进_重复触发不叠加() {
        String jobCode = "jit-" + UUID.randomUUID().toString().replace("-", "").substring(0, 16);
        OffsetDateTime past = OffsetDateTime.now().minusSeconds(5);
        // cron 设为遥远的未来时点：next_run_at 被推进到该值后不再到期，批次只创建一次
        jdbcTemplate.update("""
                INSERT INTO scheduled_job (job_code, job_type, cron, params, enabled, next_run_at)
                VALUES (?, ?, '0 0 1 1 1 *', NULL, TRUE, ?)
                """, jobCode, "NO_HANDLER_" + UUID.randomUUID().toString().replace("-", "").substring(0, 8),
                past);

        // cron 到期 → 调度器创建批次并 CAS 推进 next_run_at（轮询至批次出现）
        awaitOrThrow(Duration.ofSeconds(30), () ->
                        Optional.ofNullable(queryLong(
                                "SELECT COUNT(*) FROM batch_job WHERE scheduled_job_id = "
                                        + "(SELECT id FROM scheduled_job WHERE job_code = '" + jobCode + "')"))
                                .filter(c -> c > 0),
                "调度器创建批次");
        OffsetDateTime advanced = jdbcTemplate.queryForObject(
                "SELECT next_run_at FROM scheduled_job WHERE job_code = ?", OffsetDateTime.class, jobCode);
        assertThat(advanced).as("next_run_at 被 CAS 推进到 cron 下一时点").isAfter(past);

        // 重复触发不叠加：多轮调度周期后批次数仍为 1（CAS + 同类型互斥兜底）
        try {
            Thread.sleep(700);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        Integer batchCount = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM batch_job WHERE scheduled_job_id = "
                        + "(SELECT id FROM scheduled_job WHERE job_code = ?)", Integer.class, jobCode);
        assertThat(batchCount).as("重复调度周期不叠加批次").isEqualTo(1);
        OffsetDateTime lastRunAt = jdbcTemplate.queryForObject(
                "SELECT last_run_at FROM scheduled_job WHERE job_code = ?", OffsetDateTime.class, jobCode);
        assertThat(lastRunAt).as("last_run_at 记录本次触发").isNotNull();
    }

    // ===== worker 认领处理：item 幂等落库、状态与运行日志 =====

    @Test
    void worker认领处理_item落库与状态_运行日志承载结果消息() {
        String jobType = handler.jobType();
        long batchId = batchRuntime.launch(jobType, null, null);

        awaitOrThrow(Duration.ofSeconds(30), () ->
                        Optional.ofNullable(queryString(
                                "SELECT status FROM batch_job WHERE id = " + batchId))
                                .filter("SUCCEEDED"::equals),
                "worker 处理批次至 SUCCEEDED");

        // item 逐条落库（幂等声明）且终态 SUCCEEDED，result_message 承载 handler 结果消息
        java.util.Map<String, Object> a = row("SELECT status, result_message FROM batch_item WHERE batch_id = ? AND item_key = 'a'", batchId);
        assertThat(a.get("status")).isEqualTo("SUCCEEDED");
        assertThat((String) a.get("result_message")).contains("IT 处理完成：a");
        java.util.Map<String, Object> b = row("SELECT status, result_message FROM batch_item WHERE batch_id = ? AND item_key = 'b'", batchId);
        assertThat(b.get("status")).isEqualTo("SUCCEEDED");
        // BatchRuntime.status 聚合：批次终态 + item 统计 + 最近 job_run
        BatchRuntime.BatchStatusView view = batchRuntime.status(batchId);
        assertThat(view.job().getStatus()).isEqualTo(com.fmp.accounting.job.domain.BatchStatus.SUCCEEDED);
        assertThat(view.itemStatistics().succeeded()).isEqualTo(2);
        assertThat(view.itemStatistics().total()).isEqualTo(2);
        assertThat(view.latestRun()).as("最近 job_run 已终态").isNotNull();
        // handler 编排：prepare/select 各一次、逐 item 处理（认领→prepare→selectItemKeys→processItem→finish）
        assertThat(handler.processedKeys).containsExactly("a", "b");
    }

    // ===== 未预期异常 → INTERRUPTED，rerun 安全（重跑成功、已处理项不重复执行） =====

    @Test
    void 未预期异常置INTERRUPTED_rerun安全重跑成功() {
        String jobType = handler.jobType();
        handler.failSelect.set(true);
        long batchId = batchRuntime.launch(jobType, null, null);

        awaitOrThrow(Duration.ofSeconds(30), () ->
                        Optional.ofNullable(queryString(
                                "SELECT status FROM batch_job WHERE id = " + batchId))
                                .filter(s -> s.equals("INTERRUPTED") || s.equals("FAILED")),
                "worker 处理未预期异常批次至 INTERRUPTED");
        assertThat(queryString("SELECT status FROM batch_job WHERE id = " + batchId))
                .as("selectItemKeys 未预期异常置 INTERRUPTED（可安全重跑）").isEqualTo("INTERRUPTED");
        handler.failSelect.set(false);

        // rerun：INTERRUPTED → PENDING → worker 再认领 → 逐 item 幂等续做
        assertThat(batchRuntime.rerun(batchId)).isTrue();
        awaitOrThrow(Duration.ofSeconds(30), () ->
                        Optional.ofNullable(queryString(
                                "SELECT status FROM batch_job WHERE id = " + batchId))
                                .filter("SUCCEEDED"::equals),
                "rerun 后批次处理至 SUCCEEDED");
        // 重跑依赖 item 幂等：两次运行合计每 item 恰好执行一次（第一次 select 失败未产出 item）
        assertThat(handler.processedKeys).as("rerun 后逐项处理，无重复执行").containsExactly("a", "b");
        Integer itemCount = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM batch_item WHERE batch_id = ?", Integer.class, batchId);
        assertThat(itemCount).isEqualTo(2);
    }

    // ===== 轮询辅助 =====

    private Long queryLong(String sql) {
        List<Long> list = jdbcTemplate.queryForList(sql, Long.class);
        return list.isEmpty() ? null : list.get(0);
    }

    private String queryString(String sql) {
        List<String> list = jdbcTemplate.queryForList(sql, String.class);
        return list.isEmpty() ? null : list.get(0);
    }

    private java.util.Map<String, Object> row(String sql, Object... args) {
        return jdbcTemplate.queryForMap(sql, args);
    }

    /** 轻量自旋轮询（不引入 Awaitility 依赖）：超时抛 AssertionError。 */
    private static void awaitOrThrow(Duration timeout, Supplier<Optional<?>> probe, String desc) {
        long deadline = System.nanoTime() + timeout.toNanos();
        while (System.nanoTime() < deadline) {
            if (probe.get().isPresent()) {
                return;
            }
            try {
                Thread.sleep(50);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException(e);
            }
        }
        throw new AssertionError("等待超时：" + desc);
    }
}
