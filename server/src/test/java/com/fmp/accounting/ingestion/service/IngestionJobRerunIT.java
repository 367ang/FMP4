package com.fmp.accounting.ingestion.service;

import com.fmp.accounting.iam.service.HmacSignatureService;
import com.fmp.accounting.ingestion.api.DataRuleCreateRequest;
import com.fmp.accounting.ingestion.api.DataRuleFieldCreateRequest;
import com.fmp.accounting.ingestion.api.DataRuleFieldUpdateRequest;
import com.fmp.accounting.ingestion.api.InterfaceDefCreateRequest;
import com.fmp.accounting.ingestion.api.InterfaceFieldDefCreateRequest;
import com.fmp.accounting.ingestion.service.DataRuleReleaseService;
import com.fmp.accounting.ingestion.service.DataRuleService;
import com.fmp.accounting.ingestion.service.IngestionSyncBatchHandler;
import com.fmp.accounting.ingestion.service.InterfaceDefService;
import com.fmp.accounting.ingestion.service.InterfaceReleaseService;
import com.fmp.accounting.shared.support.TestDb;
import com.fmp.accounting.shared.support.TestTags;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIf;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 接口任务失败重跑集成测试（P3-11 / issue #15 验收 2/6，直连本地真实 PG + Redis）。
 *
 * <p>运行模式：环境变量 {@code INGESTION_JOB_IT_LOCAL=true} 启用；worker 开启且压缩间隔，
 * 批次经 {@code BatchRuntime.launch}（与调度器同一创建入口）创建，真运行循环认领处理，
 * 断言轮询等待终态（跨上下文 worker 认领亦安全——同类型互斥保证单实例处理）。
 *
 * <p>覆盖：失败重跑不重复（SYNC_FAILED 行重试、SYNCED 行跳过、无重复目标事实）、
 * 重跑沿用原固定版本（改规则发布 v2 后重跑仍按 v1 快照计算——红线 4）、
 * 运行日志（batch_item.result_message 承载每批次处理摘要 + BatchRuntime.status 聚合）。
 */
@SpringBootTest(properties = {
        "fmp.job.worker.enabled=true",
        "fmp.job.worker.interval-ms=200",
        "fmp.job.scheduler.enabled=false"})
@AutoConfigureMockMvc
@Tag(TestTags.LOCAL)
@EnabledIf(value = "com.fmp.accounting.ingestion.service.IngestionJobRerunIT#isLocalItEnabled",
        disabledReason = "未设置 INGESTION_JOB_IT_LOCAL=true，跳过接口任务失败重跑集成测试")
class IngestionJobRerunIT {

    private static final String CLIENT_ID = "it-job-rerun-client";
    private static final String SECRET = "{{SECRET_hdwvgryh}}";

    /** 接口编码池（类加载期随机；HMAC 允许列表静态注册，用例按下标独占） */
    private static final List<String> IFACES = IntStream.range(0, 4)
            .mapToObj(i -> "JBR" + UUID.randomUUID().toString().replace("-", "").substring(0, 12).toUpperCase())
            .toList();

    static boolean isLocalItEnabled() {
        return "true".equalsIgnoreCase(System.getenv("INGESTION_JOB_IT_LOCAL"));
    }

    /**
     * 全量门禁场景：前序 IT 遗留的待同步接入批次（VALIDATED/SYNC_FAILED）会全部进入
     * INGESTION_SYNC 批次 item（selectItemKeys 全量选数），使本类断言的批次处理排队超时。
     * 测试基线清理为终态（IT 库数据无长期价值，各类 IT 均在用例内自造数据）。
     */
    @org.junit.jupiter.api.BeforeAll
    static void drainStaleSyncRequests(@org.springframework.beans.factory.annotation.Autowired JdbcTemplate jdbc) {
        jdbc.update("UPDATE interface_line SET status = 'SYNCED' WHERE status IN ('VALIDATED', 'SYNC_FAILED')");
        jdbc.update("UPDATE ingest_request SET status = 'SYNCED' WHERE status IN ('VALIDATED', 'SYNC_FAILED')");
        jdbc.update("UPDATE batch_job SET status = 'INTERRUPTED', locked_by = NULL, lock_until = NULL "
                + "WHERE status IN ('PENDING', 'RUNNING')");
    }

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry r) {
        TestDb.apply(r);
        r.add("spring.data.redis.host", () -> "127.0.0.1");
        r.add("spring.data.redis.port", () -> "6379");
        // 客户端密钥与接口允许列表（接口编码池全量注册，用例按序号取用）
        r.add("iam.upstream.clients." + CLIENT_ID, () -> SECRET);
        r.add("iam.upstream.client-interfaces." + CLIENT_ID, () -> String.join(",", IFACES));
    }

    @Autowired
    private MockMvc mvc;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private InterfaceDefService interfaceDefService;

    @Autowired
    private InterfaceReleaseService interfaceReleaseService;

    @Autowired
    private DataRuleService dataRuleService;

    @Autowired
    private DataRuleReleaseService dataRuleReleaseService;

    @Autowired
    private com.fmp.accounting.job.service.BatchRuntime batchRuntime;

    @Autowired
    private IngestionSyncBatchHandler handler;

    // ===== 失败重跑不重复：SYNCED 行跳过、失败行重试、无重复目标事实 =====

    @Test
    void 失败重跑不重复_SYNCED行跳过_重试成功仅一次写入() throws Exception {
        String iface = IFACES.get(0);
        ensureInterface(iface);
        // 规则 v1：amount 由 badAmount（CHAR）取值——行2 "abc" 解析失败 SYNC_FAILED
        Long ruleId = createRule(iface);
        addField(ruleId, "biz_no", "SOURCE_FIELD", "bizNo", null, null, "+1", false);
        addField(ruleId, "trans_date", "SOURCE_FIELD", "transDate", null, null, "+1", false);
        addField(ruleId, "accounting_date", "CONSTANT", null, "2026-01-31", null, "+1", false);
        addField(ruleId, "amount", "SOURCE_FIELD", "badAmount", null, null, "+1", false);
        addField(ruleId, "direction", "CONSTANT", null, "PAY", null, "+1", false);
        addField(ruleId, "currency", "SOURCE_FIELD", "currency", null, null, "+1", false);
        publish(ruleId);

        String idemKey = "it-" + UUID.randomUUID();
        String body = """
                {"sourceSystem":"PAYMENT","header":{"headerOrg":"ORG01"},"records":[
                {"bizNo":"%s","transDate":"2026-11-01","amount":"10.00","currency":"CNY","badAmount":"100.00"},
                {"bizNo":"%s","transDate":"2026-11-01","amount":"10.00","currency":"CNY","badAmount":"abc"},
                {"bizNo":"%s","transDate":"2026-11-01","amount":"10.00","currency":"CNY","badAmount":"300.00"}]}"""
                .formatted("PAY" + uuid(), "PAY" + uuid(), "PAY" + uuid());
        mvc.perform(signedPost(iface, body, idemKey))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.syncStatus").value("SYNC_FAILED"))
                .andExpect(jsonPath("$.syncMessage", org.hamcrest.Matchers.containsString("失败 1 行")));
        Long batchId = batchId(idemKey);
        assertThat(lineStatus(batchId, 2)).isEqualTo("SYNC_FAILED");
        assertThat(requestStatus(batchId)).isEqualTo("SYNC_FAILED");
        assertThat(targetCountByRequest(batchId)).isEqualTo(2);
        // 首次同步固定版本集合已首写（红线 4 的重跑快照来源）
        assertThat(syncReleaseIds(batchId)).isNotBlank();

        // 失败重跑（定时任务批次：launch → worker 认领 → handler → syncRetry）：
        // 失败行重试仍失败（报文未变）——不产生重复目标事实
        runSyncJobAndWait(batchId, "SYNC_FAILED");
        assertThat(targetCountByRequest(batchId)).as("重试失败不重复写目标").isEqualTo(2);
        assertThat(lineStatus(batchId, 1)).as("SYNCED 行跳过保持").isEqualTo("SYNCED");
        assertThat(lineStatus(batchId, 3)).as("SYNCED 行跳过保持").isEqualTo("SYNCED");

        // 模拟上游修正失败原因（行报文值可解析）后重跑：失败行重试成功，仅一次写入
        jdbcTemplate.update("""
                UPDATE interface_line
                SET line_values = jsonb_set(line_values, '{badAmount}', '"500.00"'::jsonb)
                WHERE header_id = (SELECT id FROM interface_header WHERE request_id = ?) AND line_no = 2
                """, batchId);
        runSyncJobAndWait(batchId, "SYNCED");
        assertThat(lineStatus(batchId, 2)).isEqualTo("SYNCED");
        assertThat(targetCountByRequest(batchId)).as("重试成功仅一次写入").isEqualTo(3);
        assertThat(amountByLineNo(batchId, 2)).isEqualTo(new BigDecimal("500.00"));

        // 全部 SYNCED 后再重跑：全部跳过（不重复写、请求终态保持）
        runSyncJobAndWait(batchId, "SYNCED");
        assertThat(targetCountByRequest(batchId)).as("全 SYNCED 重跑无新增目标").isEqualTo(3);
    }

    // ===== 重跑沿用原固定版本（红线 4）：改规则发布 v2 后重跑仍按 v1 快照计算 =====

    @Test
    void 重跑沿用原固定版本_v2发布不影响重跑v1语义() throws Exception {
        String iface = IFACES.get(1);
        ensureInterface(iface);
        Long ruleId = createRule(iface);
        // v1：amount symbol='+1'
        addField(ruleId, "biz_no", "SOURCE_FIELD", "bizNo", null, null, "+1", false);
        addField(ruleId, "trans_date", "SOURCE_FIELD", "transDate", null, null, "+1", false);
        addField(ruleId, "accounting_date", "CONSTANT", null, "2026-01-31", null, "+1", false);
        addField(ruleId, "amount", "SOURCE_FIELD", "badAmount", null, null, "+1", false);
        addField(ruleId, "direction", "CONSTANT", null, "PAY", null, "+1", false);
        addField(ruleId, "currency", "SOURCE_FIELD", "currency", null, null, "+1", false);
        publish(ruleId);
        Long v1ReleaseId = jdbcTemplate.queryForObject(
                "SELECT release_id FROM rule_release WHERE config_type = 'data_rule' AND config_id = ? "
                        + "ORDER BY version_no DESC LIMIT 1", Long.class, ruleId);

        String idemKey = "it-" + UUID.randomUUID();
        String bizNo = "PAY" + uuid();
        mvc.perform(signedPost(iface, """
                        {"sourceSystem":"PAYMENT","header":{"headerOrg":"ORG01"},"records":[
                        {"bizNo":"%s","transDate":"2026-11-01","amount":"10.00","currency":"CNY","badAmount":"abc"}]}"""
                .formatted(bizNo), idemKey))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.syncStatus").value("SYNC_FAILED"));
        Long batchId = batchId(idemKey);

        // 解冻改 v2：amount symbol='-1' → 重新发布（同步批按最新快照 v2；重跑按固定集合 v1）
        dataRuleReleaseService.unfreeze(ruleId);
        var amountField = dataRuleService.listFields(ruleId).stream()
                .filter(f -> "amount".equals(f.targetField())).findFirst().orElseThrow();
        dataRuleService.updateField(ruleId, amountField.id(), new DataRuleFieldUpdateRequest(
                "amount", "SOURCE_FIELD", "badAmount", null, null, "-1", false, 40, amountField.rowVersion()));
        publish(ruleId);
        Long v2ReleaseId = jdbcTemplate.queryForObject(
                "SELECT release_id FROM rule_release WHERE config_type = 'data_rule' AND config_id = ? "
                        + "ORDER BY version_no DESC LIMIT 1", Long.class, ruleId);
        assertThat(v2ReleaseId).as("v2 快照已生成").isNotEqualTo(v1ReleaseId);

        // 模拟上游修正后经定时任务重跑：amount 仍按 v1 快照 symbol='+1'（红线 4 沿用原版本）
        jdbcTemplate.update("""
                UPDATE interface_line
                SET line_values = jsonb_set(line_values, '{badAmount}', '"123.45"'::jsonb)
                WHERE header_id = (SELECT id FROM interface_header WHERE request_id = ?) AND line_no = 1
                """, batchId);
        runSyncJobAndWait(batchId, "SYNCED");
        assertThat(amountByLineNo(batchId, 1)).as("重跑按 v1 快照计算（非 v2 的取反值）")
                .isEqualByComparingTo("123.45");
        // 处理历史固化实际执行版本 = v1 快照（可追溯）
        Long historyReleaseId = jdbcTemplate.queryForObject(
                "SELECT rule_release_id FROM target_record_history "
                        + "WHERE target_record_id = (SELECT tr.id FROM target_record tr "
                        + "JOIN interface_line l ON l.id = tr.source_line_id "
                        + "JOIN interface_header h ON h.id = l.header_id WHERE h.request_id = ?)",
                Long.class, batchId);
        assertThat(historyReleaseId).as("重跑写入历史 rule_release_id = 原固定版本 v1").isEqualTo(v1ReleaseId);
    }

    // ===== 运行日志：batch_item.result_message 承载每批次处理摘要 + BatchRuntime.status 聚合 =====

    @Test
    void 运行日志_batchItemResultMessage_BatchRuntime状态聚合() throws Exception {
        String iface = IFACES.get(2);
        ensureInterface(iface);
        Long ruleId = createRule(iface);
        addField(ruleId, "biz_no", "SOURCE_FIELD", "bizNo", null, null, "+1", false);
        addField(ruleId, "trans_date", "SOURCE_FIELD", "transDate", null, null, "+1", false);
        addField(ruleId, "accounting_date", "CONSTANT", null, "2026-01-31", null, "+1", false);
        addField(ruleId, "amount", "SOURCE_FIELD", "amount", null, null, "+1", false);
        addField(ruleId, "direction", "CONSTANT", null, "PAY", null, "+1", false);
        addField(ruleId, "currency", "SOURCE_FIELD", "currency", null, null, "+1", false);
        publish(ruleId);

        String idemKey = "it-" + UUID.randomUUID();
        mvc.perform(signedPost(iface, body("PAY" + uuid(), "2026-11-01", "77.00", "CNY", "0.00"), idemKey))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.syncStatus").value("SYNCED"));
        Long ingestBatchId = batchId(idemKey);

        // 造数：请求/行重置 VALIDATED（模拟规则后补的待同步批次，selectItemKeys 的选数口径）
        jdbcTemplate.update("UPDATE ingest_request SET status = 'VALIDATED' WHERE id = ?", ingestBatchId);
        jdbcTemplate.update("""
                UPDATE interface_line SET status = 'VALIDATED', error_message = NULL, error_details = NULL
                WHERE header_id = (SELECT id FROM interface_header WHERE request_id = ?)
                """, ingestBatchId);

        // 手工触发 INGESTION_SYNC 批次（与调度器同一创建入口 BatchRuntime.launch），运行循环自动认领处理
        long jobId = batchRuntime.launch(IngestionSyncBatchHandler.JOB_TYPE, null, null).getId();
        awaitOrThrow(java.time.Duration.ofSeconds(30), () ->
                        Optional.ofNullable(queryString("SELECT status FROM batch_job WHERE id = " + jobId))
                                .filter(s -> List.of("SUCCEEDED", "FAILED").contains(s)),
                "worker 处理 INGESTION_SYNC 批次至终态");

        // 运行日志：本接入批次的 item 处理摘要（同步状态 + 行数统计）落在 result_message
        Map<String, Object> item = jdbcTemplate.queryForMap(
                "SELECT status, result_message FROM batch_item WHERE batch_id = ? AND item_key = ?",
                jobId, String.valueOf(ingestBatchId));
        assertThat(item.get("status")).isEqualTo("SUCCEEDED");
        assertThat((String) item.get("result_message"))
                .as("item 摘要承载同步状态与统计（验收 2 运行日志）")
                .contains("VALIDATED").contains("1 行");

        // BatchRuntime.status 聚合：批次终态 + item 统计 + 最近 job_run
        var view = batchRuntime.status(jobId);
        assertThat(view.job().getJobType()).isEqualTo(IngestionSyncBatchHandler.JOB_TYPE);
        assertThat(view.job().getStatus()).isEqualTo(com.fmp.accounting.job.domain.BatchStatus.SUCCEEDED);
        assertThat(view.itemStatistics().succeeded()).isGreaterThanOrEqualTo(1);
        assertThat(view.latestRun()).isNotNull();
        assertThat(view.latestRun().getStatus()).isEqualTo("SUCCEEDED");
        // handler 选数含本接入批次（VALIDATED/SYNC_FAILED 未终态选数口径）
        assertThat(handler.selectItemKeys(jobId, null))
                .as("selectItemKeys 选待同步/失败重试接入批次")
                .contains(String.valueOf(ingestBatchId));
    }

    // ===== 辅助：经真实运行循环处理一个 INGESTION_SYNC 批次并等待其终态 =====

    /** 发起 INGESTION_SYNC 批次并轮询直至本接入批次达到期望请求状态。 */
    private void runSyncJobAndWait(long ingestBatchId, String expectedRequestStatus) {
        long jobId = batchRuntime.launch(IngestionSyncBatchHandler.JOB_TYPE, null, null).getId();
        awaitOrThrow(java.time.Duration.ofSeconds(30), () ->
                        Optional.ofNullable(queryString("SELECT status FROM ingest_request WHERE id = " + ingestBatchId))
                                .filter(expectedRequestStatus::equals),
                "重跑批次至请求状态 " + expectedRequestStatus);
        // 批次壳自身应到终态（item 已处理完）
        awaitOrThrow(java.time.Duration.ofSeconds(30), () ->
                        Optional.ofNullable(queryString("SELECT status FROM batch_job WHERE id = " + jobId))
                                .filter(s -> List.of("SUCCEEDED", "FAILED").contains(s)),
                "INGESTION_SYNC 批次至终态");
    }

    // ===== 测试辅助（与 TargetSyncServiceIT 同款造数/推送模式） =====

    private void ensureInterface(String code) {
        List<Long> existing = jdbcTemplate.query(
                "SELECT id FROM interface_def WHERE code = ?", (rs, i) -> rs.getLong(1), code);
        if (!existing.isEmpty()) {
            if ("DRAFT".equals(jdbcTemplate.queryForObject(
                    "SELECT status FROM interface_def WHERE id = ?", String.class, existing.get(0)))) {
                interfaceReleaseService.publish(existing.get(0), "tester");
            }
            return;
        }
        Long id = interfaceDefService.create(new InterfaceDefCreateRequest(
                code, "重跑测试接口", null, "it-" + UUID.randomUUID())).id();
        interfaceDefService.addField(id, new InterfaceFieldDefCreateRequest(
                "headerOrg", "头组织", "HEADER", "CHAR", true, 16, null, null, false, null, 5, requestId()));
        interfaceDefService.addField(id, new InterfaceFieldDefCreateRequest(
                "bizNo", "业务单号", "LINE", "CHAR", true, 64, null, null, true, 1, 10, requestId()));
        interfaceDefService.addField(id, new InterfaceFieldDefCreateRequest(
                "transDate", "交易日期", "LINE", "DATE", true, null, null, null, true, 2, 20, requestId()));
        interfaceDefService.addField(id, new InterfaceFieldDefCreateRequest(
                "amount", "金额", "LINE", "DECIMAL", true, null, 2, null, false, null, 30, requestId()));
        interfaceDefService.addField(id, new InterfaceFieldDefCreateRequest(
                "currency", "币种", "LINE", "CHAR", true, 8, null, null, false, null, 40, requestId()));
        interfaceDefService.addField(id, new InterfaceFieldDefCreateRequest(
                "badAmount", "文本金额", "LINE", "CHAR", true, 16, null, null, false, null, 50, requestId()));
        interfaceReleaseService.publish(id, "tester");
    }

    private Long createRule(String iface) {
        Long interfaceId = jdbcTemplate.queryForObject(
                "SELECT id FROM interface_def WHERE code = ?", Long.class, iface);
        return dataRuleService.create(new DataRuleCreateRequest(
                "JBR" + UUID.randomUUID().toString().replace("-", "").substring(0, 14).toUpperCase(),
                "重跑测试规则", null, interfaceId, "PAY_ORDER", null, false, requestId())).id();
    }

    private void addField(Long ruleId, String targetField, String sourceType, String sourceFieldCode,
                          String constantValue, Long mappingDefId, String symbol, boolean updateFlag) {
        dataRuleService.addField(ruleId, new DataRuleFieldCreateRequest(
                targetField, sourceType, sourceFieldCode, constantValue, mappingDefId,
                symbol, updateFlag, 60, requestId()));
    }

    private void publish(Long ruleId) {
        dataRuleReleaseService.publish(ruleId, "tester");
    }

    private static String body(String bizNo, String transDate, String amount, String currency, String badAmount) {
        return """
                {"sourceSystem":"PAYMENT","header":{"headerOrg":"ORG01"},"records":[
                {"bizNo":"%s","transDate":"%s","amount":"%s","currency":"%s","badAmount":"%s"}]}"""
                .formatted(bizNo, transDate, amount, currency, badAmount);
    }

    private MockHttpServletRequestBuilder signedPost(String interfaceCode, String body, String idempotencyKey) {
        String ts = String.valueOf(Instant.now().getEpochSecond());
        String nonce = UUID.randomUUID().toString();
        String sig = HmacSignatureService.sign(SECRET, CLIENT_ID, ts, nonce, "POST",
                "/api/v1/ingestion/" + interfaceCode + "/records", HmacSignatureService.sha256Hex(body.getBytes()));
        return post("/api/v1/ingestion/" + interfaceCode + "/records")
                .contentType(MediaType.APPLICATION_JSON)
                .header("X-Client-Id", CLIENT_ID)
                .header("X-Timestamp", ts)
                .header("X-Nonce", nonce)
                .header("X-Signature", sig)
                .header("Idempotency-Key", idempotencyKey)
                .content(body);
    }

    private Long batchId(String idempotencyKey) {
        return jdbcTemplate.queryForObject(
                "SELECT id FROM ingest_request WHERE idempotency_key = ?", Long.class, idempotencyKey);
    }

    private String lineStatus(Long batchId, int lineNo) {
        return jdbcTemplate.queryForObject(
                "SELECT status FROM interface_line WHERE header_id = "
                        + "(SELECT id FROM interface_header WHERE request_id = ?) AND line_no = ?",
                String.class, batchId, lineNo);
    }

    private String requestStatus(Long batchId) {
        return jdbcTemplate.queryForObject(
                "SELECT status FROM ingest_request WHERE id = ?", String.class, batchId);
    }

    private String syncReleaseIds(Long batchId) {
        return jdbcTemplate.queryForObject(
                "SELECT sync_release_ids::text FROM ingest_request WHERE id = ?", String.class, batchId);
    }

    private Integer targetCountByRequest(Long batchId) {
        return jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM target_record tr "
                        + "JOIN interface_line l ON l.id = tr.source_line_id "
                        + "JOIN interface_header h ON h.id = l.header_id WHERE h.request_id = ?",
                Integer.class, batchId);
    }

    private java.math.BigDecimal amountByLineNo(Long batchId, int lineNo) {
        return jdbcTemplate.queryForObject(
                "SELECT po.amount FROM tgt_pay_order po "
                        + "JOIN target_record tr ON tr.id = po.target_id "
                        + "JOIN interface_line l ON l.id = tr.source_line_id "
                        + "JOIN interface_header h ON h.id = l.header_id "
                        + "WHERE h.request_id = ? AND l.line_no = ?",
                java.math.BigDecimal.class, batchId, lineNo);
    }

    private String queryString(String sql) {
        List<String> list = jdbcTemplate.queryForList(sql, String.class);
        return list.isEmpty() ? null : list.get(0);
    }

    /** 轻量自旋轮询：超时抛 AssertionError。 */
    private static void awaitOrThrow(java.time.Duration timeout, Supplier<Optional<String>> probe, String desc) {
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

    private static String requestId() {
        return "it-" + UUID.randomUUID();
    }

    private static String uuid() {
        return UUID.randomUUID().toString().replace("-", "").substring(0, 12);
    }
}
