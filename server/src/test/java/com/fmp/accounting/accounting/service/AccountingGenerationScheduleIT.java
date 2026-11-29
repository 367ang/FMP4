package com.fmp.accounting.accounting.service;

import com.fmp.accounting.accounting.api.AccountingBatchCreateRequest;
import com.fmp.accounting.accounting.api.RollbackRequest;
import com.fmp.accounting.job.api.ScheduledJobCreateRequest;
import com.fmp.accounting.job.api.ScheduledJobResponse;
import com.fmp.accounting.job.domain.BatchStatus;
import com.fmp.accounting.job.service.BatchJobService;
import com.fmp.accounting.job.service.BatchWorker;
import com.fmp.accounting.job.service.ScheduledJobService;
import com.fmp.accounting.posting.service.AbstractPostingIT;
import com.fmp.accounting.shared.api.BizException;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import java.time.LocalDate;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 账务日生成集成测试（工单 11 / ADR-0009；真实 PostgreSQL，S2 BatchHandler SPI 级）。
 *
 * <p>覆盖验收：相对窗口计划任务触发后解析为绝对日期并固定当时最新冻结版本（扩展行固化）；
 * 规则重新冻结后下一次计划运行使用新版本、首次批次行不变；重跑沿用原版本；
 * 非法窗口在计划任务创建与 POST batch-jobs 入口均 400（配置时拒绝）；
 * GET /api/v1/accounting-batches/{id} 返回固化字段与日期窗口。
 *
 * <p>夹具键名与 AccountingBatchIT 同款（03BE 定稿格式，测试自洽）；调度器显式关闭
 * （建批经 JobScheduler.createBatchFor 共用路径 run-now 触发，避免后台 cron 扫描干扰），
 * worker 显式开启由测试直调 tick 同步认领处理。
 */
@AutoConfigureMockMvc(addFilters = false)
class AccountingGenerationScheduleIT extends AbstractPostingIT {

    /** 正向会计事件（rule_release config_id；eventId 即该配置 id，便于「当时最新冻结版本」解析） */
    private static final long FORWARD_EVENT_ID = 993004L;
    /** 事件来源（rule_release config_id；与事件快照 dependency.eventSource.id 一致） */
    private static final long SOURCE_ID = 992002L;

    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private AccountingBatchService batchService;
    @Autowired
    private RollbackService rollbackService;
    @Autowired
    private ScheduledJobService scheduledJobService;
    @Autowired
    private BatchJobService batchJobService;
    @Autowired
    private BatchWorker batchWorker;
    @Autowired
    private MockMvc mockMvc;

    @DynamicPropertySource
    static void disableScheduler(DynamicPropertyRegistry r) {
        // 覆盖基类：测试内不启用后台 cron 扫描（计划批次由 run-now 共用建批方法创建）
        r.add("fmp.job.scheduler.enabled", () -> "false");
    }

    @BeforeAll
    static void drainStaleBatches(@Autowired JdbcTemplate jdbc) {
        // 全量门禁场景：前序 IT 遗留的 PENDING/RUNNING 批次先压为终态，保证 tick 认领到本类批次
        jdbc.update("UPDATE batch_job SET status = 'INTERRUPTED', locked_by = NULL, lock_until = NULL "
                + "WHERE status IN ('PENDING', 'RUNNING')");
    }

    @AfterEach
    void cleanOwnJobs() {
        // 先清本类计划任务产生的批次（投影 → 凭证/分录 → attempt/扩展行/item/run → batch_job），
        // 再删计划行（解除 scheduled_job_id 引用）；posting 其余属主表由基类兜底清理
        jdbc.update("""
                DELETE FROM projection_ledger WHERE voucher_id IN (
                    SELECT id FROM voucher WHERE batch_id IN (
                        SELECT id FROM batch_job WHERE scheduled_job_id IN (
                            SELECT id FROM scheduled_job WHERE job_code LIKE 'daily-it-%')))
                """);
        jdbc.update("""
                DELETE FROM entry_line WHERE voucher_id IN (
                    SELECT id FROM voucher WHERE batch_id IN (
                        SELECT id FROM batch_job WHERE scheduled_job_id IN (
                            SELECT id FROM scheduled_job WHERE job_code LIKE 'daily-it-%')))
                """);
        jdbc.update("""
                DELETE FROM voucher WHERE batch_id IN (
                    SELECT id FROM batch_job WHERE scheduled_job_id IN (
                        SELECT id FROM scheduled_job WHERE job_code LIKE 'daily-it-%'))
                """);
        jdbc.update("""
                DELETE FROM accounting_attempt WHERE batch_id IN (
                    SELECT id FROM batch_job WHERE scheduled_job_id IN (
                        SELECT id FROM scheduled_job WHERE job_code LIKE 'daily-it-%'))
                """);
        jdbc.update("""
                DELETE FROM accounting_batch WHERE batch_id IN (
                    SELECT id FROM batch_job WHERE scheduled_job_id IN (
                        SELECT id FROM scheduled_job WHERE job_code LIKE 'daily-it-%'))
                """);
        jdbc.update("""
                DELETE FROM batch_item WHERE batch_id IN (
                    SELECT id FROM batch_job WHERE scheduled_job_id IN (
                        SELECT id FROM scheduled_job WHERE job_code LIKE 'daily-it-%'))
                """);
        jdbc.update("""
                DELETE FROM job_run WHERE batch_id IN (
                    SELECT id FROM batch_job WHERE scheduled_job_id IN (
                        SELECT id FROM scheduled_job WHERE job_code LIKE 'daily-it-%'))
                """);
        jdbc.update("DELETE FROM batch_job WHERE scheduled_job_id IN "
                + "(SELECT id FROM scheduled_job WHERE job_code LIKE 'daily-it-%')");
        jdbc.update("DELETE FROM scheduled_job WHERE job_code LIKE 'daily-it-%'");
    }

    // ------------------------------------------------------------- 夹具（与 AccountingBatchIT 同款，测试自洽）

    /** 事件来源快照（01BE 格式；空条件组 = 命中全部 NEW；config_id 与事件 dependency 一致） */
    private long sourceRelease() {
        jdbc.update("""
                INSERT INTO rule_release (config_type, config_id, version_no, content_json, dependency_json,
                                          content_hash, effective_from, operator)
                SELECT 'event_source', ?, COALESCE(MAX(version_no), 0) + 1,
                       CAST(? AS jsonb), CAST(? AS jsonb), 'sel-hash-it', DATE '2026-01-01', 'it-core'
                FROM rule_release WHERE config_type = 'event_source' AND config_id = ?
                """, SOURCE_ID, """
                {"code":"ES-PAY-IT","name":"支付单来源","sourceMode":"TARGET_TABLE","targetType":"PAY_ORDER",
                 "baseView":"v_tgt_pay_order","filterGroupId":null}
                """, """
                {"filterGroup":{"code":"G-ALL","name":"全部","logic":"AND","conditions":[],"subGroups":[]}}
                """, SOURCE_ID);
        return jdbc.queryForObject(
                "SELECT max(release_id) FROM rule_release WHERE config_type='event_source' AND config_id=?",
                Long.class, SOURCE_ID);
    }

    /** 会计事件级快照（03BE 格式：正向分录取值行；dependency.eventSource.id 指向本夹具来源）。
     *  每次调用即「重新冻结」一个新版本（version_no = max + 1），返回新 release_id。 */
    private long forwardEventRelease() {
        jdbc.update("""
                INSERT INTO rule_release (config_type, config_id, version_no, content_json, dependency_json,
                                          content_hash, effective_from, operator)
                SELECT 'accounting_event', ?, COALESCE(MAX(version_no), 0) + 1,
                       CAST(? AS jsonb), CAST(? AS jsonb), 'fwd-ev-hash-it', DATE '2026-01-01', 'it-core'
                FROM rule_release WHERE config_type = 'accounting_event' AND config_id = ?
                """, FORWARD_EVENT_ID, """
                {"code":"EV-PAY-IT","name":"支付单入账","reverseBaseOriginal":false,
                 "accountingDateField":"trans_date","bizNoField":"biz_no",
                 "classes":[{"id":1,"code":"CLS-PAY","voucherTemplateId":1,"filterGroup":null,
                  "rules":[
                   {"id":1,"code":"R-DR","displayOrder":10,"filterGroup":null,"fields":[
                    {"voucherFieldCode":"AMOUNT","valueMethod":"SOURCE_FIELD","sourceField":"amount","symbol":"+1","concatOrder":0},
                    {"voucherFieldCode":"DIRECTION","valueMethod":"CONSTANT","constantValue":"DR","concatOrder":0},
                    {"voucherFieldCode":"SUBJECT","valueMethod":"CONSTANT","constantValue":"1002","concatOrder":0},
                    {"voucherFieldCode":"SUMMARY","valueMethod":"SOURCE_FIELD","sourceField":"biz_no","concatOrder":0},
                    {"voucherFieldCode":"BIZ_NO","valueMethod":"SOURCE_FIELD","sourceField":"biz_no","concatOrder":0}]},
                   {"id":2,"code":"R-CR","displayOrder":20,"filterGroup":null,"fields":[
                    {"voucherFieldCode":"AMOUNT","valueMethod":"SOURCE_FIELD","sourceField":"amount","symbol":"-1","concatOrder":0},
                    {"voucherFieldCode":"DIRECTION","valueMethod":"CONSTANT","constantValue":"CR","concatOrder":0},
                    {"voucherFieldCode":"SUBJECT","valueMethod":"CONSTANT","constantValue":"2202","concatOrder":0},
                    {"voucherFieldCode":"SUMMARY","valueMethod":"SOURCE_FIELD","sourceField":"biz_no","concatOrder":0},
                    {"voucherFieldCode":"BIZ_NO","valueMethod":"SOURCE_FIELD","sourceField":"biz_no","concatOrder":0}]}]}]}
                """, """
                {"eventSource":{"id":%d,"code":"ES-PAY-IT","sourceMode":"TARGET_TABLE",
                                "targetType":"PAY_ORDER","baseView":"v_tgt_pay_order"},
                 "voucherTemplates":[{"id":1,"code":"T-FWD","name":"正向凭证表","fields":[
                  {"field_code":"AMOUNT","field_name":"金额","field_type":"DECIMAL","required":true,"precision":2,"summary_method":"SUM","reversal_flag":true,"display_order":10},
                  {"field_code":"DIRECTION","field_name":"借贷方向","field_type":"CHAR","required":true,"length":4,"reversal_flag":false,"display_order":20},
                  {"field_code":"SUBJECT","field_name":"科目","field_type":"CHAR","required":true,"length":32,"reversal_flag":false,"display_order":30},
                  {"field_code":"SUMMARY","field_name":"摘要","field_type":"CHAR","required":false,"length":150,"reversal_flag":false,"display_order":40},
                  {"field_code":"BIZ_NO","field_name":"单据号","field_type":"CHAR","required":false,"length":128,"reversal_flag":false,"display_order":50}]}]}
                """.formatted(SOURCE_ID), FORWARD_EVENT_ID);
        return jdbc.queryForObject(
                "SELECT release_id FROM rule_release WHERE config_type='accounting_event' AND config_id=? "
                        + "ORDER BY version_no DESC LIMIT 1", Long.class, FORWARD_EVENT_ID);
    }

    /** A 记录（PAY_ORDER，NEW，指定会计日期；业务行金额 100，与 AccountingBatchIT 同款） */
    private long createOrderRecord(String bizNo, LocalDate accountingDate) {
        jdbc.update("""
                INSERT INTO target_record (target_type, biz_no, accounting_date, accounting_status,
                                           source_line_id, source_record_key, source_version, source_payload_hash)
                VALUES ('PAY_ORDER', ?, ?, 'NEW', (SELECT min(id) FROM interface_line), ?, 1, ?)
                """, bizNo, accountingDate, "PAYMENT|PAY_ORDER|" + bizNo, "hash-" + uuid());
        long id = jdbc.queryForObject("SELECT id FROM target_record WHERE biz_no = ?", Long.class, bizNo);
        jdbc.update("INSERT INTO tgt_pay_order (target_id, trans_date, amount, direction) VALUES (?, ?, 100.00, 'PAY')",
                id, accountingDate);
        return id;
    }

    private void ensureSubject(String code) {
        jdbc.update("""
                INSERT INTO subject (code, name, level, attribute, balance_direction, currency,
                                     effective_from, status)
                SELECT ?, '测试科目', 3, 'ASSET', 'DEBIT', 'CNY', DATE '2026-01-01', 'FROZEN'
                WHERE NOT EXISTS (SELECT 1 FROM subject WHERE code = ?)
                """, code, code);
    }

    /** 创建相对窗口计划任务并立即触发（run-now 与调度到期共用 JobScheduler.createBatchFor）→ tick 同步处理。
     *  createdAtOverride 非空时把批次行的 created_at 调整为该时刻（模拟深夜建批、次日凌晨认领），
     *  验证窗口以批次创建时刻为基准解析（ADR-0009）。 */
    private long runScheduledWindowBatch(String window, java.time.OffsetDateTime createdAtOverride) {
        ScheduledJobResponse job = scheduledJobService.create(new ScheduledJobCreateRequest(
                "daily-it-" + uuid(), AccountingBatchService.JOB_TYPE, "0 0 1 * * *",
                "{\"dateWindow\":\"" + window + "\",\"eventId\":" + FORWARD_EVENT_ID + "}", true));
        long batchId = scheduledJobService.runNow(job.id());
        if (createdAtOverride != null) {
            jdbc.update("UPDATE batch_job SET created_at = ? WHERE id = ?",
                    java.sql.Timestamp.from(createdAtOverride.toInstant()), batchId);
        }
        batchWorker.tick();
        return batchId;
    }

    /** 冻结夹具（事件来源 + 事件级快照各一版）并种一条命中目标窗口的 NEW 记录 */
    private void seedFixture(LocalDate accountingDate) {
        sourceRelease();
        forwardEventRelease();
        ensureSubject("1002");
        ensureSubject("2202");
        createOrderRecord("ORD-" + accountingDate + "-" + uuid(), accountingDate);
    }

    private Map<String, Object> batchRow(long batchId) {
        return jdbc.queryForMap("""
                SELECT release_id, accounting_event_id, accounting_date_from, accounting_date_to,
                       request_id, created_by, date_window
                FROM accounting_batch WHERE batch_id = ?
                """, batchId);
    }

    // ===== (a) 相对窗口：触发后解析为绝对日期并固定当时最新冻结版本 =====

    @Test
    void 当日窗口_触发后解析绝对日期并固定最新冻结版本() {
        seedFixture(LocalDate.now());
        long batchId = runScheduledWindowBatch("TODAY", null);

        // 批次执行成功（选数按解析出的当日窗口命中目标记录并落账）
        assertThat(batchJobService.getById(batchId).getStatus()).isEqualTo(BatchStatus.SUCCEEDED);
        // 扩展行：日期 = 解析后的今天、release_id = 当时最新冻结版本、窗口留痕
        Map<String, Object> row = batchRow(batchId);
        assertThat(row.get("accounting_date_from")).isEqualTo(java.sql.Date.valueOf(LocalDate.now()));
        assertThat(row.get("accounting_date_to")).isEqualTo(java.sql.Date.valueOf(LocalDate.now()));
        assertThat(row.get("release_id")).isEqualTo(latestEventReleaseId());
        assertThat(row.get("date_window")).isEqualTo("TODAY");
        assertThat(row.get("request_id")).isEqualTo("sched-" + batchId);
        assertThat(row.get("created_by")).isEqualTo("system");
        assertThat(row.get("accounting_event_id")).isEqualTo((long) FORWARD_EVENT_ID);
        // 目标记录按该日期范围选数并已入账
        Integer attempts = jdbc.queryForObject(
                "SELECT count(*) FROM accounting_attempt WHERE batch_id = ? AND status = 'SUCCEEDED'",
                Integer.class, batchId);
        assertThat(attempts).isEqualTo(1);
    }

    @Test
    void 昨日窗口_解析为昨天() {
        seedFixture(LocalDate.now().minusDays(1));
        long batchId = runScheduledWindowBatch("YESTERDAY", null);

        assertThat(batchJobService.getById(batchId).getStatus()).isEqualTo(BatchStatus.SUCCEEDED);
        Map<String, Object> row = batchRow(batchId);
        assertThat(row.get("accounting_date_from")).isEqualTo(java.sql.Date.valueOf(LocalDate.now().minusDays(1)));
        assertThat(row.get("accounting_date_to")).isEqualTo(java.sql.Date.valueOf(LocalDate.now().minusDays(1)));
        assertThat(row.get("date_window")).isEqualTo("YESTERDAY");
    }

    @Test
    void 窗口以批次创建时刻为基准解析_深夜建批次日认领导期正确() {
        // 模拟「23:59 建批、00:00 认领」：批次 created_at 调为昨天 23:59，TODAY 须解析为那天而非认领日
        seedFixture(LocalDate.now().minusDays(1));
        java.time.OffsetDateTime createdAt = LocalDate.now().minusDays(1).atTime(23, 59)
                .atZone(java.time.ZoneId.systemDefault()).toOffsetDateTime();
        long batchId = runScheduledWindowBatch("TODAY", createdAt);

        assertThat(batchJobService.getById(batchId).getStatus()).isEqualTo(BatchStatus.SUCCEEDED);
        Map<String, Object> row = batchRow(batchId);
        assertThat(row.get("accounting_date_from")).isEqualTo(java.sql.Date.valueOf(LocalDate.now().minusDays(1)));
        assertThat(row.get("accounting_date_to")).isEqualTo(java.sql.Date.valueOf(LocalDate.now().minusDays(1)));
        assertThat(row.get("date_window")).isEqualTo("TODAY");
    }

    // ===== (b) 重新冻结新版本：下一次计划运行用新版本，首次批次行不变 =====

    @Test
    void 重新冻结新版本_下一次运行用新版本_首次批次行不变() {
        seedFixture(LocalDate.now());
        long firstBatch = runScheduledWindowBatch("TODAY", null);
        long v1 = (long) batchRow(firstBatch).get("release_id");

        // 重新冻结新版本（夹具每次调用即 version_no + 1）→ 下一次计划运行使用新版本
        long v2 = forwardEventRelease();
        assertThat(v2).isNotEqualTo(v1);
        long secondBatch = runScheduledWindowBatch("TODAY", null);

        assertThat(batchJobService.getById(secondBatch).getStatus()).isEqualTo(BatchStatus.SUCCEEDED);
        assertThat((long) batchRow(secondBatch).get("release_id")).isEqualTo(v2);
        // 首次批次行不变（红线 4：历史批次沿用其创建时刻固化的版本）
        assertThat((long) batchRow(firstBatch).get("release_id")).isEqualTo(v1);
    }

    // ===== (c) 重跑沿用原版本 =====

    @Test
    void 重跑沿用原版本() {
        seedFixture(LocalDate.now());
        long batchId = runScheduledWindowBatch("TODAY", null);
        long v1 = (long) batchRow(batchId).get("release_id");

        // 模拟中断后重跑：期间规则重新冻结了新版本
        forwardEventRelease();
        jdbc.update("UPDATE batch_job SET status = 'INTERRUPTED', locked_by = NULL, lock_until = NULL WHERE id = ?",
                batchId);
        assertThat(batchJobService.rerun(batchId)).isTrue();
        batchWorker.tick();

        assertThat(batchJobService.getById(batchId).getStatus()).isEqualTo(BatchStatus.SUCCEEDED);
        assertThat((long) batchRow(batchId).get("release_id")).isEqualTo(v1);
    }

    // ===== (d) 非法窗口：配置入口与批次入口均 400 =====

    @Test
    void 非法窗口_创建计划任务与POST批次均400() throws Exception {
        // 窗口值非法（仅 TODAY/YESTERDAY）
        assertThatThrownBy(() -> scheduledJobService.create(new ScheduledJobCreateRequest(
                "daily-it-" + uuid(), AccountingBatchService.JOB_TYPE, "0 0 1 * * *",
                "{\"eventId\":" + FORWARD_EVENT_ID + ",\"dateWindow\":\"TOMORROW\"}", true)))
                .isInstanceOfSatisfying(BizException.class, e -> {
                    assertThat(e.getStatus().value()).isEqualTo(400);
                    assertThat(e.getCode()).isEqualTo("ACC_BATCH_PARAMS_INVALID");
                });
        // 窗口与绝对日期同时给出
        assertThatThrownBy(() -> scheduledJobService.create(new ScheduledJobCreateRequest(
                "daily-it-" + uuid(), AccountingBatchService.JOB_TYPE, "0 0 1 * * *",
                "{\"eventId\":" + FORWARD_EVENT_ID + ",\"dateWindow\":\"TODAY\","
                        + "\"dateFrom\":\"2026-01-01\",\"dateTo\":\"2026-01-01\"}", true)))
                .isInstanceOfSatisfying(BizException.class, e -> {
                    assertThat(e.getStatus().value()).isEqualTo(400);
                    assertThat(e.getCode()).isEqualTo("ACC_BATCH_PARAMS_INVALID");
                });
        // eventId 缺失
        assertThatThrownBy(() -> scheduledJobService.create(new ScheduledJobCreateRequest(
                "daily-it-" + uuid(), AccountingBatchService.JOB_TYPE, "0 0 1 * * *",
                "{\"dateWindow\":\"TODAY\"}", true)))
                .isInstanceOfSatisfying(BizException.class, e -> {
                    assertThat(e.getStatus().value()).isEqualTo(400);
                    assertThat(e.getCode()).isEqualTo("ACC_BATCH_PARAMS_INVALID");
                });

        // POST /api/v1/batch-jobs 入口同样 400（统一错误体）
        mockMvc.perform(post("/api/v1/batch-jobs")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"jobType\":\"ACCOUNTING_GENERATION\","
                                + "\"params\":\"{\\\"eventId\\\":" + FORWARD_EVENT_ID + ",\\\"dateWindow\\\":\\\"BOGUS\\\"}\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("ACC_BATCH_PARAMS_INVALID"))
                .andExpect(jsonPath("$.message").isNotEmpty());

        // 合法窗口参数可通过批次入口创建（202）
        mockMvc.perform(post("/api/v1/batch-jobs")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"jobType\":\"ACCOUNTING_GENERATION\","
                                + "\"params\":\"{\\\"eventId\\\":" + FORWARD_EVENT_ID + ",\\\"dateWindow\\\":\\\"TODAY\\\"}\"}"))
                .andExpect(status().isAccepted());
    }

    // ===== (e) 批次详情端点：返回固化字段与日期窗口 =====

    @Test
    void 批次详情端点_返回固化字段与日期窗口() throws Exception {
        seedFixture(LocalDate.now());
        long batchId = runScheduledWindowBatch("TODAY", null);

        mockMvc.perform(get("/api/v1/accounting-batches/" + batchId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.batchId").value((int) batchId))
                .andExpect(jsonPath("$.jobType").value("ACCOUNTING_GENERATION"))
                .andExpect(jsonPath("$.accountingEventId").value((int) FORWARD_EVENT_ID))
                .andExpect(jsonPath("$.accountingDateFrom").value(LocalDate.now().toString()))
                .andExpect(jsonPath("$.accountingDateTo").value(LocalDate.now().toString()))
                .andExpect(jsonPath("$.releaseId").value((int) latestEventReleaseId()))
                .andExpect(jsonPath("$.requestId").value("sched-" + batchId))
                .andExpect(jsonPath("$.createdBy").value("system"))
                .andExpect(jsonPath("$.createdAt").exists())
                .andExpect(jsonPath("$.dateWindow").value("TODAY"));

        // 手动批（绝对日期 + 显式版本）：无日期窗口
        long sourceRel = sourceRelease();
        long rel = latestEventReleaseId();
        long manualBatch = batchService.create(new AccountingBatchCreateRequest(
                rel, sourceRel, FORWARD_EVENT_ID, LocalDate.of(2099, 12, 1), LocalDate.of(2099, 12, 31),
                false, "manual-" + uuid(), "it-core")).batchId();
        mockMvc.perform(get("/api/v1/accounting-batches/" + manualBatch))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.releaseId").value((int) rel))
                .andExpect(jsonPath("$.dateWindow").doesNotExist())
                .andExpect(jsonPath("$.accountingDateFrom").value("2099-12-01"));

        // 不存在 404（统一错误体）
        mockMvc.perform(get("/api/v1/accounting-batches/999999999"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("ACC_ACCOUNTING_BATCH_NOT_FOUND"));
    }

    /** 回滚批同样写 accounting_batch：详情端点据实返回真实任务类型（batch_kind），无日期窗口 */
    @Test
    void 批次详情端点_回滚批返回真实任务类型() throws Exception {
        sourceRelease();
        forwardEventRelease();
        long batchId = rollbackService.create(new RollbackRequest(
                "ERROR", FORWARD_EVENT_ID, LocalDate.of(2099, 12, 1), LocalDate.of(2099, 12, 31),
                null, "rollback-" + uuid(), OPERATOR)).batchId();

        mockMvc.perform(get("/api/v1/accounting-batches/" + batchId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.jobType").value("ACCOUNTING_ROLLBACK"))
                .andExpect(jsonPath("$.dateWindow").doesNotExist())
                .andExpect(jsonPath("$.accountingEventId").value((int) FORWARD_EVENT_ID));
    }

    /** 当前库中该事件的最新冻结版本 release_id（version_no 倒序） */
    private long latestEventReleaseId() {
        return jdbc.queryForObject(
                "SELECT release_id FROM rule_release WHERE config_type='accounting_event' AND config_id=? "
                        + "ORDER BY version_no DESC LIMIT 1", Long.class, FORWARD_EVENT_ID);
    }
}
