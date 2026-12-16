package com.fmp.accounting.job.service;

import com.fmp.accounting.job.domain.BatchStatus;
import com.fmp.accounting.job.api.ScheduledJobCreateRequest;
import com.fmp.accounting.job.api.ScheduledJobResponse;
import com.fmp.accounting.job.api.ScheduledJobUpdateRequest;
import com.fmp.accounting.shared.api.BizException;
import com.fmp.accounting.shared.api.PageResponse;
import com.fmp.accounting.shared.batch.BatchHandler;
import com.fmp.accounting.shared.batch.BatchItemResult;
import com.fmp.accounting.shared.support.TestDb;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 任务中心集成测试（工单 09，S2 服务/BatchWorker 级，真实 PostgreSQL）。
 *
 * <p>覆盖验收链路：创建计划 → 立即执行（run-now） → worker tick 处理 → 运行日志出现 →
 * 批次列表统计正确；FAILED 批次重跑只补做仍需处理项；非法 Cron / 未注册 jobType 400；
 * 启停与更新的 CAS 冲突 409；查询跨度超限拒绝。
 *
 * <p>handler 选择测试专用 handler（而非真实 accounting/ingestion handler）：
 * job 模块测试不依赖业务模块夹具（模块边界），且失败注入可编程——真实 handler 的失败项
 * 依赖业务选数现场，难以稳定构造「部分成功部分失败」的批次。
 *
 * <p>运行模式：worker 显式开启、scheduler 关闭（与 IT 基线一致），批次由测试直接调用
 * {@code batchWorker.tick()} 同步认领处理；@BeforeAll 把其他类型遗留非终态批次压为
 * INTERRUPTED（与 JobFrameworkIT 同款），保证 tick 认领到本类批次。
 */
@SpringBootTest
@AutoConfigureMockMvc(addFilters = false)
class JobCenterIT {

    /** 测试专用 handler：固定 jobType 便于建计划与清库；失败键可编程。 */
    static class TestJobHandler implements BatchHandler {

        static final String TYPE = "JCENTER_TEST";
        static final List<String> ITEMS = List.of("a", "b");

        final List<String> failingKeys = new CopyOnWriteArrayList<>();
        final List<String> processedKeys = new CopyOnWriteArrayList<>();

        @Override
        public String jobType() {
            return TYPE;
        }

        @Override
        public void prepare(com.fmp.accounting.shared.batch.BatchContext context, String params) {
            // 测试 handler 无业务扩展表，空操作
        }

        @Override
        public List<String> selectItemKeys(long batchId, String params) {
            return ITEMS;
        }

        @Override
        public BatchItemResult processItem(long batchId, String itemKey, String params) {
            processedKeys.add(itemKey);
            if (failingKeys.contains(itemKey)) {
                return BatchItemResult.fail("IT 模拟失败：" + itemKey);
            }
            return BatchItemResult.ok("IT 处理完成：" + itemKey);
        }
    }

    @TestConfiguration
    static class HandlerConfig {

        @Bean
        TestJobHandler testJobHandler() {
            return new TestJobHandler();
        }
    }

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry r) {
        TestDb.apply(r);
        // worker 显式开启（测试直调 tick 同步处理）；scheduler 关闭（计划批次由 run-now 创建）
        r.add("fmp.job.worker.enabled", () -> "true");
        r.add("fmp.job.scheduler.enabled", () -> "false");
    }

    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private ScheduledJobService scheduledJobService;
    @Autowired
    private BatchJobService batchJobService;
    @Autowired
    private BatchJobQueryService batchJobQueryService;
    @Autowired
    private JobRunQueryService jobRunQueryService;
    @Autowired
    private BatchRuntime batchRuntime;
    @Autowired
    private BatchWorker batchWorker;
    @Autowired
    private TestJobHandler handler;
    @Autowired
    private org.springframework.test.web.servlet.MockMvc mockMvc;

    @BeforeAll
    static void drainStaleBatches(@Autowired JdbcTemplate jdbc) {
        // 全量门禁场景：前序 IT 遗留的 PENDING/RUNNING 批次按类型序先被认领，令本类批次排队
        jdbc.update("UPDATE batch_job SET status = 'INTERRUPTED', locked_by = NULL, lock_until = NULL "
                + "WHERE status IN ('PENDING', 'RUNNING') AND job_type <> ?", TestJobHandler.TYPE);
    }

    @BeforeEach
    void resetHandler() {
        handler.failingKeys.clear();
        handler.processedKeys.clear();
    }

    @AfterEach
    void cleanOwnData() {
        // 本类 jobType 的批次与计划（FK 依赖序：job_run/batch_item → batch_job → scheduled_job）
        jdbc.update("DELETE FROM job_run WHERE batch_id IN "
                + "(SELECT id FROM batch_job WHERE job_type = ?)", TestJobHandler.TYPE);
        jdbc.update("DELETE FROM batch_item WHERE batch_id IN "
                + "(SELECT id FROM batch_job WHERE job_type = ?)", TestJobHandler.TYPE);
        jdbc.update("DELETE FROM batch_job WHERE job_type = ?", TestJobHandler.TYPE);
        jdbc.update("DELETE FROM scheduled_job WHERE job_type = ?", TestJobHandler.TYPE);
    }

    // ===== 链路：创建计划 → 立即执行 → 运行日志 → 批次列表统计 =====

    @Test
    void 创建计划_立即执行_运行日志出现_列表统计正确() {
        String jobCode = "jc-" + UUID.randomUUID().toString().replace("-", "").substring(0, 16);
        // enabled=false：其他测试上下文遗留的 scheduler 按 catch-up 语义（next_run_at IS NULL）会为
        // enabled 计划额外建批，污染本用例断言与清理（CI 实测）；本用例经 runNow 建批，不依赖 enabled。
        ScheduledJobResponse created = scheduledJobService.create(new ScheduledJobCreateRequest(
                jobCode, TestJobHandler.TYPE, "0 0 1 * * *", "{\"k\":1}", false));
        assertThat(created.rowVersion()).isZero();

        // 立即执行：202 + batchId（PENDING，由 worker 认领）
        long batchId = scheduledJobService.runNow(created.id());
        assertThat(batchJobService.getById(batchId).getStatus()).isEqualTo(BatchStatus.PENDING);
        batchWorker.tick();
        assertThat(batchJobService.getById(batchId).getStatus()).isEqualTo(BatchStatus.SUCCEEDED);

        // 批次详情：params 与时间、item 统计、最近一次运行、无错误信息
        var detail = batchJobQueryService.getDetail(batchId);
        // JSONB 归一化：空格格式由 PG 规范化
        assertThat(detail.params()).isEqualTo("{\"k\": 1}");
        assertThat(detail.itemStatistics().succeeded()).isEqualTo(2);
        assertThat(detail.itemStatistics().total()).isEqualTo(2);
        assertThat(detail.errorMessage()).isNull();
        assertThat(detail.startedAt()).isNotNull();
        assertThat(detail.finishedAt()).isNotNull();
        assertThat(detail.latestRun()).isNotNull();
        assertThat(detail.latestRun().status()).isEqualTo("SUCCEEDED");

        // 期间必填后查询需显式提供期间（缺失 400 见下方用例）：当月区间覆盖本次运行
        LocalDate monthStart = LocalDate.now().withDayOfMonth(1);
        LocalDate monthEnd = LocalDate.now().withDayOfMonth(1).plusMonths(1).minusDays(1);

        // 运行日志列表：当月期间可查到本次运行
        PageResponse<com.fmp.accounting.job.domain.JobRun> runs =
                jobRunQueryService.page(batchId, null, monthStart, monthEnd, null, null, 1, 20);
        assertThat(runs.total()).isEqualTo(1);
        assertThat(runs.list().get(0).getStatus()).isEqualTo("SUCCEEDED");
        assertThat(runs.list().get(0).getBatchId()).isEqualTo(batchId);

        // 批次列表（当月期间 + 类型筛选）：统计来自 SQL 聚合
        PageResponse<com.fmp.accounting.job.api.BatchJobListResponse> batches =
                batchJobQueryService.page(TestJobHandler.TYPE, BatchStatus.SUCCEEDED, monthStart, monthEnd,
                        null, null, 1, 20);
        assertThat(batches.total()).isEqualTo(1);
        var row = batches.list().get(0);
        assertThat(row.id()).isEqualTo(batchId);
        assertThat(row.itemStatistics().succeeded()).isEqualTo(2);
        assertThat(row.scheduledJobId()).isEqualTo(created.id());

        // BatchRuntime.status 复用同一聚合查询（对外签名不变）
        var view = batchRuntime.status(batchId);
        assertThat(view.itemStatistics().succeeded()).isEqualTo(2);

        // 计划任务列表（当月期间）可查到本计划
        PageResponse<ScheduledJobResponse> jobs = scheduledJobService.page(monthStart, monthEnd, null, null, 1, 20);
        assertThat(jobs.list()).anyMatch(j -> jobCode.equals(j.jobCode()));
    }

    // ===== 列表排序契约（ADR-0010，真实 PG 排序结果断言）=====

    /** 创建计划任务并立即执行完成（返回批次 id），jobCode 后缀保证编码唯一 */
    private long createScheduledAndRun(String suffix) {
        String jobCode = "jc-sort-" + suffix + "-" + UUID.randomUUID().toString().replace("-", "").substring(0, 8);
        // enabled=false：调度器 catch-up 语义（next_run_at IS NULL 视为到期）会在首个扫描周期为
        // enabled 计划建批——CI 中 JobFrameworkIT（scheduler 开启）的缓存 Spring 上下文在本类
        // 运行期间持续扫描共享测试库，其额外建批会混入按 status 排序的断言数据集（CI run
        // 49305293830 实证）。本用例仅经 runNow 建批（不校验 enabled），禁用不影响断言语义。
        ScheduledJobResponse created = scheduledJobService.create(new ScheduledJobCreateRequest(
                jobCode, TestJobHandler.TYPE, "0 0 1 * * *", "{\"k\":1}", false));
        long batchId = scheduledJobService.runNow(created.id());
        batchWorker.tick();
        return batchId;
    }

    @Test
    void 批次与计划任务列表排序白名单升降序与默认序() {
        // batch-jobs：status 升序 PENDING < SUCCEEDED（首建批次在前）；降序相反
        long first = createScheduledAndRun("first");
        long second = createScheduledAndRun("second");

        LocalDate monthStart = LocalDate.now().withDayOfMonth(1);
        LocalDate monthEnd = LocalDate.now().withDayOfMonth(1).plusMonths(1).minusDays(1);

        var statusAsc = batchJobQueryService.page(TestJobHandler.TYPE, null, monthStart, monthEnd,
                "status", "asc", 1, 200).list().stream().map(com.fmp.accounting.job.api.BatchJobListResponse::id).toList();
        var statusDesc = batchJobQueryService.page(TestJobHandler.TYPE, null, monthStart, monthEnd,
                "status", "desc", 1, 200).list().stream().map(com.fmp.accounting.job.api.BatchJobListResponse::id).toList();
        assertThat(statusAsc).containsSubsequence(first, second);
        assertThat(statusDesc).containsSubsequence(second, first);

        // scheduled-jobs：jobCode 升/降序
        assertThat(scheduledJobService.page(monthStart, monthEnd, "jobCode", "asc", 1, 200)
                .list().stream().map(ScheduledJobResponse::jobCode).toList())
                .isSorted();
        assertThat(scheduledJobService.page(monthStart, monthEnd, "jobCode", "desc", 1, 200)
                .list().stream().map(ScheduledJobResponse::jobCode).toList())
                .isSortedAccordingTo(java.util.Comparator.reverseOrder());

        // job-runs：默认序 = 记录号倒序（后运行的在前）
        assertThat(jobRunQueryService.page(null, null, monthStart, monthEnd, null, null, 1, 200)
                .list().stream().map(com.fmp.accounting.job.domain.JobRun::getId).toList())
                .isSortedAccordingTo(java.util.Comparator.reverseOrder());
    }

    // ===== FAILED 批次重跑只补做仍需处理项 =====

    @Test
    void FAILED批次重跑只补做仍需处理项() {
        handler.failingKeys.add("b");
        long batchId = batchRuntime.launch(TestJobHandler.TYPE, "{\"k\":2}", null);
        batchWorker.tick();
        assertThat(batchJobService.getById(batchId).getStatus()).isEqualTo(BatchStatus.FAILED);
        assertThat(batchJobService.getById(batchId).getErrorMessage()).isNotNull();
        var failedDetail = batchJobQueryService.getDetail(batchId);
        assertThat(failedDetail.itemStatistics().succeeded()).isEqualTo(1);
        assertThat(failedDetail.itemStatistics().failed()).isEqualTo(1);

        // 重跑：FAILED → PENDING，失败明细同事务回置（成功项保持 SUCCEEDED）
        handler.failingKeys.clear();
        assertThat(batchJobService.rerun(batchId)).isTrue();
        assertThat(batchJobService.getById(batchId).getStatus()).isEqualTo(BatchStatus.PENDING);
        batchWorker.tick();

        // 只补做失败项 b：a 幂等跳过不重复执行（processedKeys 合计 a×1 + b×2）
        assertThat(handler.processedKeys).containsExactly("a", "b", "b");
        var detail = batchJobQueryService.getDetail(batchId);
        assertThat(detail.status()).isEqualTo(BatchStatus.SUCCEEDED);
        assertThat(detail.itemStatistics().succeeded()).isEqualTo(2);
        assertThat(detail.itemStatistics().failed()).isZero();
        assertThat(detail.itemStatistics().pending()).isZero();
        assertThat(detail.retryCount()).isEqualTo(1);
    }

    // ===== 入参校验与并发 CAS =====

    @Test
    void 非法Cron_未注册jobType_返回400() {
        assertThatThrownBy(() -> scheduledJobService.create(new ScheduledJobCreateRequest(
                "jc-bad-cron", TestJobHandler.TYPE, "not-a-cron", null, true)))
                .isInstanceOfSatisfying(BizException.class, e -> {
                    assertThat(e.getStatus().value()).isEqualTo(400);
                    assertThat(e.getCode()).isEqualTo("JOB_CRON_INVALID");
                });
        assertThatThrownBy(() -> scheduledJobService.create(new ScheduledJobCreateRequest(
                "jc-bad-type", "NO_SUCH_HANDLER_TYPE", "0 0 1 * * *", null, true)))
                .isInstanceOfSatisfying(BizException.class, e -> {
                    assertThat(e.getStatus().value()).isEqualTo(400);
                    assertThat(e.getCode()).isEqualTo("JOB_TYPE_NOT_REGISTERED");
                });
    }

    @Test
    void 更新与启停CAS冲突返回409_重复编码409() {
        String jobCode = "jc-" + UUID.randomUUID().toString().replace("-", "").substring(0, 16);
        // enabled=false：同上，避免遗留 scheduler 抢建批；本用例的启停 CAS 语义不受初始值影响
        ScheduledJobResponse created = scheduledJobService.create(new ScheduledJobCreateRequest(
                jobCode, TestJobHandler.TYPE, "0 0 1 * * *", null, false));

        // 更新携带 version：成功后 rowVersion 递增；旧 version 再更新 → 409
        var updated = scheduledJobService.update(created.id(), new ScheduledJobUpdateRequest(
                jobCode, TestJobHandler.TYPE, "0 30 1 * * *", null, true, created.rowVersion()));
        assertThat(updated.rowVersion()).isEqualTo(created.rowVersion() + 1);
        assertThat(updated.cron()).isEqualTo("0 30 1 * * *");
        assertThatThrownBy(() -> scheduledJobService.update(created.id(), new ScheduledJobUpdateRequest(
                jobCode, TestJobHandler.TYPE, "0 0 2 * * *", null, true, created.rowVersion())))
                .isInstanceOfSatisfying(BizException.class, e -> {
                    assertThat(e.getStatus().value()).isEqualTo(409);
                    assertThat(e.getCode()).isEqualTo("JOB_VERSION_CONFLICT");
                });

        // 启停 CAS：旧 version 冲突 409
        var disabled = scheduledJobService.setEnabled(created.id(), false, updated.rowVersion());
        assertThat(disabled.enabled()).isFalse();
        assertThatThrownBy(() -> scheduledJobService.setEnabled(created.id(), true, updated.rowVersion()))
                .isInstanceOfSatisfying(BizException.class, e -> {
                    assertThat(e.getStatus().value()).isEqualTo(409);
                    assertThat(e.getCode()).isEqualTo("JOB_VERSION_CONFLICT");
                });

        // job_code 重复 409
        assertThatThrownBy(() -> scheduledJobService.create(new ScheduledJobCreateRequest(
                jobCode, TestJobHandler.TYPE, "0 0 1 * * *", null, true)))
                .isInstanceOfSatisfying(BizException.class, e -> {
                    assertThat(e.getStatus().value()).isEqualTo(409);
                    assertThat(e.getCode()).isEqualTo("JOB_JOB_CODE_DUPLICATED");
                });
    }

    // ===== 终态批次不可重跑（真实库 + HTTP 统一错误体）与 status 非法值 400 =====

    @Test
    void SUCCEEDED批次重跑返回409统一错误体() throws Exception {
        long batchId = batchRuntime.launch(TestJobHandler.TYPE, null, null);
        batchWorker.tick();
        assertThat(batchJobService.getById(batchId).getStatus()).isEqualTo(BatchStatus.SUCCEEDED);

        // 真实库终态批次走 rerun 端点：409 统一错误体（code/message），批次保持 SUCCEEDED
        mockMvc.perform(post("/api/v1/batch-jobs/" + batchId + "/rerun"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("JOB_BATCH_NOT_RERUNNABLE"))
                .andExpect(jsonPath("$.message").isNotEmpty());
        assertThat(batchJobService.getById(batchId).getStatus()).isEqualTo(BatchStatus.SUCCEEDED);
        Integer retryCount = jdbc.queryForObject(
                "SELECT retry_count FROM batch_job WHERE id = ?", Integer.class, batchId);
        assertThat(retryCount).isZero();
    }

    @Test
    void 批次列表status非法值返回400统一错误体() throws Exception {
        mockMvc.perform(get("/api/v1/batch-jobs").param("status", "BOGUS"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("COMMON_INVALID_ARGUMENT"))
                .andExpect(jsonPath("$.message").isNotEmpty());
    }

    // ===== 批次逐条明细分页端点（工单 09b）=====

    @Test
    void 批次逐条明细分页与总数_排序updated_at倒序_状态过滤() throws Exception {
        handler.failingKeys.add("a");
        long batchId = batchRuntime.launch(TestJobHandler.TYPE, null, null);
        batchWorker.tick();
        assertThat(batchJobService.getById(batchId).getStatus()).isEqualTo(BatchStatus.FAILED);

        // 分页与总数：total=2、pageSize=1 分两页；排序 updated_at 倒序（b 后处理故在前）
        mockMvc.perform(get("/api/v1/batch-jobs/" + batchId + "/items")
                        .param("page", "1").param("pageSize", "1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(2))
                .andExpect(jsonPath("$.page").value(1))
                .andExpect(jsonPath("$.pageSize").value(1))
                .andExpect(jsonPath("$.list.length()").value(1))
                .andExpect(jsonPath("$.list[0].itemKey").value("b"))
                .andExpect(jsonPath("$.list[0].status").value("SUCCEEDED"))
                .andExpect(jsonPath("$.list[0].resultMessage").value("IT 处理完成：b"));
        mockMvc.perform(get("/api/v1/batch-jobs/" + batchId + "/items")
                        .param("page", "2").param("pageSize", "1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.list[0].itemKey").value("a"))
                .andExpect(jsonPath("$.list[0].status").value("FAILED"))
                .andExpect(jsonPath("$.list[0].resultMessage").value("IT 模拟失败：a"));

        // status 过滤：只看失败明细
        mockMvc.perform(get("/api/v1/batch-jobs/" + batchId + "/items").param("status", "FAILED"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(1))
                .andExpect(jsonPath("$.list[0].itemKey").value("a"))
                .andExpect(jsonPath("$.list[0].resultMessage").value("IT 模拟失败：a"));
    }

    @Test
    void 逐条明细status非法值返回400_不存在批次返回404统一错误体() throws Exception {
        // 非法 status：对真实存在的批次（404 校验在先，需先建批次）
        long batchId = batchRuntime.launch(TestJobHandler.TYPE, null, null);
        mockMvc.perform(get("/api/v1/batch-jobs/" + batchId + "/items").param("status", "BOGUS"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("COMMON_INVALID_ARGUMENT"))
                .andExpect(jsonPath("$.message").isNotEmpty());

        // 批次不存在：404 统一错误体
        mockMvc.perform(get("/api/v1/batch-jobs/999999999/items"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("JOB_BATCH_NOT_FOUND"))
                .andExpect(jsonPath("$.message").isNotEmpty());
    }

    @Test
    void 批次列表响应含错误信息摘要_与批次错误一致() {
        handler.failingKeys.add("b");
        long batchId = batchRuntime.launch(TestJobHandler.TYPE, null, null);
        batchWorker.tick();
        String batchError = batchJobService.getById(batchId).getErrorMessage();
        assertThat(batchError).isNotNull();

        // 列表行携带 errorMessage，与批次详情错误信息一致（工单 09b）
        PageResponse<com.fmp.accounting.job.api.BatchJobListResponse> batches =
                batchJobQueryService.page(TestJobHandler.TYPE, BatchStatus.FAILED,
                        LocalDate.now().withDayOfMonth(1),
                        LocalDate.now().withDayOfMonth(1).plusMonths(1).minusDays(1), null, null, 1, 20);
        var row = batches.list().stream().filter(r -> batchId == r.id()).findFirst().orElseThrow();
        assertThat(row.errorMessage()).isEqualTo(batchError);
    }

    // ===== 查询跨度超限拒绝 =====

    @Test
    void 查询跨度超限拒绝() {
        LocalDate from = LocalDate.of(2026, 1, 1);
        LocalDate to = LocalDate.of(2026, 3, 1);
        assertThatThrownBy(() -> batchJobQueryService.page(null, null, from, to, null, null, 1, 20))
                .isInstanceOfSatisfying(BizException.class, e -> {
                    assertThat(e.getStatus().value()).isEqualTo(400);
                    assertThat(e.getCode()).isEqualTo("JOB_QUERY_SPAN_TOO_LARGE");
                });
        assertThatThrownBy(() -> jobRunQueryService.page(null, null, from, to, null, null, 1, 20))
                .isInstanceOf(BizException.class);
        assertThatThrownBy(() -> scheduledJobService.page(from, to, null, null, 1, 20))
                .isInstanceOf(BizException.class);
    }

    // ===== 期间必填（B 端第五轮 Q14 收紧：删除「两端均空默认当月」分支）=====

    @Test
    void 期间缺失返回400统一错误体() throws Exception {
        LocalDate from = LocalDate.of(2026, 1, 1);

        // service 层：两端均空 / 仅一端 → 400 JOB_QUERY_PERIOD_REQUIRED
        assertThatThrownBy(() -> batchJobQueryService.page(null, null, null, null, null, null, 1, 20))
                .isInstanceOfSatisfying(BizException.class, e -> {
                    assertThat(e.getStatus().value()).isEqualTo(400);
                    assertThat(e.getCode()).isEqualTo("JOB_QUERY_PERIOD_REQUIRED");
                });
        assertThatThrownBy(() -> jobRunQueryService.page(null, null, from, null, null, null, 1, 20))
                .isInstanceOfSatisfying(BizException.class, e ->
                        assertThat(e.getCode()).isEqualTo("JOB_QUERY_PERIOD_REQUIRED"));
        assertThatThrownBy(() -> scheduledJobService.page(null, from, null, null, 1, 20))
                .isInstanceOfSatisfying(BizException.class, e ->
                        assertThat(e.getCode()).isEqualTo("JOB_QUERY_PERIOD_REQUIRED"));

        // HTTP 层：三个查询入口缺失期间均返回 400 统一错误体
        mockMvc.perform(get("/api/v1/batch-jobs"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("JOB_QUERY_PERIOD_REQUIRED"))
                .andExpect(jsonPath("$.message").isNotEmpty());
        mockMvc.perform(get("/api/v1/job-runs"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("JOB_QUERY_PERIOD_REQUIRED"))
                .andExpect(jsonPath("$.message").isNotEmpty());
        mockMvc.perform(get("/api/v1/scheduled-jobs"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("JOB_QUERY_PERIOD_REQUIRED"))
                .andExpect(jsonPath("$.message").isNotEmpty());
    }
}
