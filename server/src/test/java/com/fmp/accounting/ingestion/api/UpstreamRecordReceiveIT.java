package com.fmp.accounting.ingestion.api;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fmp.accounting.iam.service.HmacSignatureService;
import com.fmp.accounting.ingestion.infra.InterfaceDefMapper;
import com.fmp.accounting.ingestion.service.InterfaceDefService;
import com.fmp.accounting.ingestion.service.InterfaceReleaseService;
import com.fmp.accounting.masterdata.domain.ValueSet;
import com.fmp.accounting.masterdata.domain.ValueSetItem;
import com.fmp.accounting.masterdata.infra.ValueSetItemMapper;
import com.fmp.accounting.masterdata.infra.ValueSetMapper;
import com.fmp.accounting.shared.support.TestDb;
import com.fmp.accounting.shared.support.TestTags;
import org.junit.jupiter.api.BeforeEach;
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

import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasItems;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 上游 HTTPS 接入全链路集成测试（P3-08 建链 + P3-05 行级隔离验证，直连本地真实 PG + Redis）。
 *
 * <p>运行模式：本机无 docker，直连本地 PG（环境变量 DB_URL 指向独立库），
 * 通过环境变量 {@code INTERFACE_VALIDATION_IT_LOCAL=true} 启用（P3-05 起由本开关承载）。
 *
 * <p>HMAC 全链路：测试内经 @DynamicPropertySource 注册客户端密钥与接口允许列表
 * （不依赖 application.yml 占位值），用 {@code HmacSignatureService.sign} 计算签名走真实过滤器链，
 * 覆盖签名/时间戳窗口/nonce 防重放/body hash/越权接口与幂等四态（同键同报文、同键异报文、
 * 并发同键唯一索引兜底）。
 *
 * <p>行级隔离验证（P3-05）：头/行验证失败各自落库 REJECTED + error_details（无效行留痕不丢弃），
 * 有效行 VALIDATED 待同步、不回滚整批；请求内重复（DUPLICATE_IN_REQUEST）与跨请求已存在
 * （DUPLICATE_KEY_EXISTS）两类可区分；批次查询与 /interface-lines 分页返回结构化明细与 traceId。
 *
 * <p>数据隔离：接口/值集编码与幂等键均用随机基数（UUID），多次执行互不影响。
 */
@SpringBootTest
@AutoConfigureMockMvc
@Tag(TestTags.LOCAL)
@EnabledIf(value = "com.fmp.accounting.ingestion.api.UpstreamRecordReceiveIT#isLocalPgEnabled",
        disabledReason = "未设置 INTERFACE_VALIDATION_IT_LOCAL=true，跳过上游接入与行级验证集成测试")
class UpstreamRecordReceiveIT {

    private static final String CLIENT_ID = "it-upstream-client";
    private static final String SECRET = "it-secret-do-not-log";
    /** 未配置允许列表的客户端（安全默认 deny 全部） */
    private static final String NO_PERM_CLIENT_ID = "it-no-perm-client";
    private static final String NO_PERM_SECRET = "it-secret-no-perm";

    /** 主测试接口（FROZEN 已发布，it-client 允许列表仅此接口） */
    private static final String IFACE_CODE = randomCode();
    /** 未发布/已停用拒收测试接口（专用客户端 it2 允许；主客户端访问即 403） */
    private static final String DRAFT_CODE = randomCode();
    private static final String DISABLED_CODE = randomCode();
    private static final String VALUE_SET_CODE = "ITV" + UUID.randomUUID().toString().replace("-", "").substring(0, 13).toUpperCase();

    static boolean isLocalPgEnabled() {
        return "true".equalsIgnoreCase(System.getenv("INTERFACE_VALIDATION_IT_LOCAL"));
    }

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry r) {
        TestDb.apply(r);
        r.add("spring.data.redis.host", () -> "127.0.0.1");
        r.add("spring.data.redis.port", () -> "6379");
        // 客户端密钥与接口允许列表（安全默认：未配置允许列表的客户端 deny 全部）
        r.add("iam.upstream.clients." + CLIENT_ID, () -> SECRET);
        r.add("iam.upstream.clients." + NO_PERM_CLIENT_ID, () -> NO_PERM_SECRET);
        r.add("iam.upstream.client-interfaces." + CLIENT_ID, () -> IFACE_CODE);
        r.add("iam.upstream.clients.it2", () -> "it2-secret");
        r.add("iam.upstream.client-interfaces.it2", () -> DRAFT_CODE + "," + DISABLED_CODE);
    }

    @Autowired
    private MockMvc mvc;

    @Autowired
    private InterfaceDefService interfaceDefService;

    @Autowired
    private InterfaceReleaseService interfaceReleaseService;

    @Autowired
    private InterfaceDefMapper interfaceDefMapper;

    @Autowired
    private ValueSetMapper valueSetMapper;

    @Autowired
    private ValueSetItemMapper valueSetItemMapper;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @BeforeEach
    void ensurePublishedInterface() {
        ensureValueSet();
        ensureInterface(IFACE_CODE, true);
    }

    // ===== HMAC 全链路 + 正常接收 =====

    @Test
    void 签名齐全正常接收_202批次与三表落库() throws Exception {
        String idemKey = "it-" + UUID.randomUUID();
        String bizNo = "PAY" + uuid();
        String body = validBody(bizNo, "1000.00", "CNY");

        mvc.perform(signedPost(IFACE_CODE, body, idemKey))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.batchId").isNumber())
                .andExpect(jsonPath("$.interfaceCode").value(IFACE_CODE))
                .andExpect(jsonPath("$.sourceSystem").value("PAYMENT"))
                .andExpect(jsonPath("$.status").value("VALIDATED"))
                .andExpect(jsonPath("$.recordCount").value(1))
                .andExpect(jsonPath("$.records[0].status").value("VALIDATED"))
                .andExpect(jsonPath("$.records[0].sourceRecordKey").value(bizNo + "|2026-11-01"));

        Long batchId = jdbcTemplate.queryForObject(
                "SELECT id FROM ingest_request WHERE idempotency_key = ?", Long.class, idemKey);
        assertThat(batchId).isNotNull();
        // 请求事实：payload_hash = 请求体原始字节 SHA-256、payload JSONB 原文、终态 VALIDATED
        Map<String, Object> request = jdbcTemplate.queryForMap(
                "SELECT payload_hash, payload::text AS payload_text, status FROM ingest_request WHERE id = ?", batchId);
        assertThat(request.get("payload_hash"))
                .isEqualTo(HmacSignatureService.sha256Hex(body.getBytes()));
        assertThat((String) request.get("payload_text")).contains(bizNo).contains("\"1000.00\"");
        assertThat(request.get("status")).isEqualTo("VALIDATED");
        // 头事实：header_values 含 HEADER 字段规范化值
        String headerValues = jdbcTemplate.queryForObject(
                "SELECT h.header_values::text FROM interface_header h WHERE h.request_id = ?", String.class, batchId);
        assertThat(headerValues).contains("ORG01");
        // 行事实：source_record_key 按发布版本唯一键组合、金额保留十进制字符串
        Map<String, Object> line = jdbcTemplate.queryForMap(
                "SELECT source_record_key, line_values::text AS line_values_text, biz_no, line_no, status "
                        + "FROM interface_line WHERE header_id = (SELECT id FROM interface_header WHERE request_id = ?)",
                batchId);
        assertThat(line.get("source_record_key")).isEqualTo(bizNo + "|2026-11-01");
        // JSONB 读回为 PG 规范化文本（键值间含空格），按包含语义断言金额十进制字符串
        assertThat((String) line.get("line_values_text")).contains("\"amount\": \"1000.00\"");
        assertThat(line.get("biz_no")).isEqualTo(bizNo);
        assertThat(line.get("line_no")).isEqualTo(1);
        assertThat(line.get("status")).isEqualTo("VALIDATED");
    }

    // ===== 幂等四态 =====

    @Test
    void 同键同报文重放返回首次结果() throws Exception {
        String idemKey = "it-" + UUID.randomUUID();
        String body = validBody("PAY" + uuid(), "88.50", "CNY");

        String firstBatchId = receiveBatchId(idemKey, body);
        assertThat(firstBatchId).isNotBlank();

        // 重放（新 nonce 新签名）：202 + 原 batchId + 首次状态
        mvc.perform(signedPost(IFACE_CODE, body, idemKey))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.batchId").value(Long.parseLong(firstBatchId)))
                .andExpect(jsonPath("$.status").value("VALIDATED"))
                .andExpect(jsonPath("$.recordCount").value(1));
        // 库中仍只有一行请求事实
        Integer count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM ingest_request WHERE idempotency_key = ?", Integer.class, idemKey);
        assertThat(count).isEqualTo(1);
    }

    @Test
    void 同键不同报文返回409不覆盖() throws Exception {
        String idemKey = "it-" + UUID.randomUUID();
        String body = validBody("PAY" + uuid(), "10.00", "CNY");
        receiveBatchId(idemKey, body);

        // 同键异报文（改金额）：409
        String differentBody = validBody("PAY" + uuid(), "20.00", "CNY");
        mvc.perform(signedPost(IFACE_CODE, differentBody, idemKey))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ING_REQUEST_PAYLOAD_CONFLICT"));

        // 原请求事实未被覆盖（payload_hash 不变）
        String hash = jdbcTemplate.queryForObject(
                "SELECT payload_hash FROM ingest_request WHERE idempotency_key = ?", String.class, idemKey);
        assertThat(hash).isEqualTo(HmacSignatureService.sha256Hex(body.getBytes()));
    }

    @Test
    void 并发同键同报文唯一索引兜底_仅一笔请求事实() throws Exception {
        String idemKey = "it-" + UUID.randomUUID();
        String bizNo = "PAY" + uuid();
        String body = validBody(bizNo, "66.00", "CNY");

        int threads = 2;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<Integer>> futures = new ArrayList<>();
        for (int i = 0; i < threads; i++) {
            futures.add(pool.submit(() -> {
                start.await();
                return mvc.perform(signedPost(IFACE_CODE, body, idemKey))
                        .andReturn().getResponse().getStatus();
            }));
        }
        start.countDown();
        for (Future<Integer> future : futures) {
            assertThat(future.get()).isEqualTo(202);
        }
        pool.shutdown();

        // 数据库唯一约束兜底：请求事实恰好一行、业务行恰好一行
        Integer requestCount = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM ingest_request WHERE idempotency_key = ?", Integer.class, idemKey);
        assertThat(requestCount).isEqualTo(1);
        Integer lineCount = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM interface_line WHERE interface_code = ? AND source_record_key = ?",
                Integer.class, IFACE_CODE, bizNo + "|2026-11-01");
        assertThat(lineCount).isEqualTo(1);
    }

    @Test
    void 验证失败422完整明细_无效行REJECTED落库留痕() throws Exception {
        String idemKey = "it-" + UUID.randomUUID();
        // 头必输缺失（无 header）+ 金额 JSON number（防浮点红线）+ 枚举无效，一次性完整明细
        String body = """
                {"sourceSystem":"PAYMENT","records":[{"bizNo":"%s","transDate":"2026-11-01",
                "amount":100.5,"currency":"EUR"}]}""".formatted("PAY" + uuid());

        String content = mvc.perform(signedPost(IFACE_CODE, body, idemKey))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("ING_RECORDS_INVALID"))
                .andExpect(jsonPath("$.details.batchId").isNumber())
                .andExpect(jsonPath("$.details.errors[*].rule").value(
                        hasItems("REQUIRED", "TYPE_INVALID", "VALUE_NOT_IN_SET")))
                .andExpect(jsonPath("$.details.errors[*].fieldPath").value(
                        hasItems("header.headerOrg", "records[0].amount", "records[0].currency")))
                .andReturn().getResponse().getContentAsString();
        Long batchId = new ObjectMapper().readTree(content).get("details").get("batchId").asLong();

        // 行级隔离：无效行 REJECTED 落库留痕（不丢弃）、整批无有效行 → 请求 REJECTED
        Map<String, Object> request = jdbcTemplate.queryForMap(
                "SELECT status, error_message, trace_id FROM ingest_request WHERE id = ?", batchId);
        assertThat(request.get("status")).isEqualTo("REJECTED");
        assertThat((String) request.get("error_message")).contains("验证拒绝 1 行");
        // traceId 写入（TraceIdFilter 经 MockMvc 过滤器链生效）
        assertThat((String) request.get("trace_id")).isNotBlank();
        // 头 REJECTED + error_details（recordIndex=0）
        Map<String, Object> header = jdbcTemplate.queryForMap(
                "SELECT status, error_details::text AS error_details_text FROM interface_header WHERE request_id = ?",
                batchId);
        assertThat(header.get("status")).isEqualTo("REJECTED");
        assertThat((String) header.get("error_details_text"))
                .contains("REQUIRED").contains("header.headerOrg").contains("\"recordIndex\": 0");
        // 行 REJECTED + error_details：占位键留痕（不与有效行冲突）、原始报文照存
        Map<String, Object> line = jdbcTemplate.queryForMap(
                "SELECT l.status, l.error_message, l.error_details::text AS error_details_text, "
                        + "l.source_record_key, l.line_payload::text AS line_payload_text "
                        + "FROM interface_line l JOIN interface_header h ON h.id = l.header_id WHERE h.request_id = ?",
                batchId);
        assertThat(line.get("status")).isEqualTo("REJECTED");
        assertThat((String) line.get("error_message")).contains("验证拒绝");
        assertThat((String) line.get("error_details_text"))
                .contains("TYPE_INVALID").contains("records[0].amount").contains("\"recordIndex\": 1");
        assertThat((String) line.get("source_record_key")).isEqualTo("INVALID|" + batchId + "|1");
        assertThat((String) line.get("line_payload_text")).contains("amount");
    }

    @Test
    void 校验失败后同键同报文重放返回首次REJECTED结果() throws Exception {
        String idemKey = "it-" + UUID.randomUUID();
        String body = """
                {"sourceSystem":"PAYMENT","records":[{"bizNo":"","transDate":"2026-11-01",
                "amount":"1.00","currency":"CNY"}]}""";

        // 首次：行验证失败 422（bizNo 空白 → REQUIRED + UNIQUE_KEY_FIELD_REQUIRED），无效行 REJECTED 留痕
        String firstContent = mvc.perform(signedPost(IFACE_CODE, body, idemKey))
                .andExpect(status().isUnprocessableEntity())
                .andReturn().getResponse().getContentAsString();
        Long firstBatchId = new ObjectMapper().readTree(firstContent).get("details").get("batchId").asLong();
        assertThat(firstBatchId).isNotNull();

        // 重放（同键同报文）：202 + 原 batchId + 首次 REJECTED 状态（幂等重放不重建行级摘要）
        mvc.perform(signedPost(IFACE_CODE, body, idemKey))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.batchId").value(firstBatchId))
                .andExpect(jsonPath("$.status").value("REJECTED"));
    }

    // ===== 行级业务重复（§10.2 不覆盖已有数据） =====

    @Test
    void 行级业务重复_DUPLICATE行不覆盖其余行正常入库整体202() throws Exception {
        String bizNo = "PAY" + uuid();
        // 第一次投递：该业务键行正常入库
        receiveBatchId("it-" + UUID.randomUUID(), validBody(bizNo, "10.00", "CNY"));

        // 第二次投递：同一业务键行 + 一条新业务键行（不同幂等键）
        String secondBody = """
                {"sourceSystem":"PAYMENT","header":{"headerOrg":"ORG02"},"records":[
                {"bizNo":"%s","transDate":"2026-11-01","amount":"10.00","currency":"CNY","memo":"重复行"},
                {"bizNo":"%s","transDate":"2026-11-02","amount":"20.00","currency":"USD"}]}"""
                .formatted(bizNo, "PAY" + uuid());
        String secondIdemKey = "it-" + UUID.randomUUID();

        mvc.perform(signedPost(IFACE_CODE, secondBody, secondIdemKey))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.status").value("VALIDATED"))
                .andExpect(jsonPath("$.recordCount").value(2))
                .andExpect(jsonPath("$.records[0].status").value("DUPLICATE"))
                .andExpect(jsonPath("$.records[0].message").isNotEmpty())
                .andExpect(jsonPath("$.records[0].errorDetails[0].rule").value("DUPLICATE_KEY_EXISTS"))
                .andExpect(jsonPath("$.records[0].errorDetails[0].fieldPath").value("records[0]"))
                .andExpect(jsonPath("$.records[1].status").value("VALIDATED"));

        Long secondBatchId = jdbcTemplate.queryForObject(
                "SELECT id FROM ingest_request WHERE idempotency_key = ?", Long.class, secondIdemKey);
        // 重复摘要留痕在请求 error_message（行数口径；键与说明经响应 records[0].errorDetails 返回）；
        // 重复行不覆盖（首投内容不变）、仅一行
        String errorMessage = jdbcTemplate.queryForObject(
                "SELECT error_message FROM ingest_request WHERE id = ?", String.class, secondBatchId);
        assertThat(errorMessage).contains("重复未入库 1 行").contains("业务键已存在 1");
        String firstLineValues = jdbcTemplate.queryForObject(
                "SELECT line_values::text FROM interface_line WHERE interface_code = ? AND source_record_key = ?",
                String.class, IFACE_CODE, bizNo + "|2026-11-01");
        assertThat(firstLineValues).contains("\"amount\": \"10.00\"").doesNotContain("重复行");
        Integer lineCount = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM interface_line WHERE interface_code = ? AND source_record_key = ?",
                Integer.class, IFACE_CODE, bizNo + "|2026-11-01");
        assertThat(lineCount).isEqualTo(1);
    }

    // ===== 未发布/已停用接口拒收 =====

    @Test
    void 未发布接口拒收422_停用接口拒收422() throws Exception {
        // DRAFT（未发布）：专用客户端（允许列表含该接口）推送 → 422 明确「未发布」
        ensureInterface(DRAFT_CODE, false);
        mvc.perform(signedPostAs("it2", "it2-secret", DRAFT_CODE, validBody("PAY" + uuid(), "1.00", "CNY"),
                "it-" + UUID.randomUUID()))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("ING_INTERFACE_NOT_PUBLISHED"))
                .andExpect(jsonPath("$.message").value(containsString("未发布")));

        // DISABLED（已停用）：先发布再停用 → 422 明确「已停用」
        ensureInterface(DISABLED_CODE, false);
        Long disabledId = interfaceId(DISABLED_CODE);
        interfaceReleaseService.publish(disabledId, "tester");
        interfaceReleaseService.disable(disabledId);
        mvc.perform(signedPostAs("it2", "it2-secret", DISABLED_CODE, validBody("PAY" + uuid(), "1.00", "CNY"),
                "it-" + UUID.randomUUID()))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("ING_INTERFACE_DISABLED"))
                .andExpect(jsonPath("$.message").value(containsString("停用")));
    }

    // ===== 最小接口权限 =====

    @Test
    void 未配置允许列表的客户端默认拒绝全部接口() throws Exception {
        mvc.perform(signedPostAs(NO_PERM_CLIENT_ID, NO_PERM_SECRET, IFACE_CODE,
                validBody("PAY" + uuid(), "1.00", "CNY"), "it-" + UUID.randomUUID()))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("UPSTREAM_INTERFACE_FORBIDDEN"));
    }

    @Test
    void 允许列表外的接口403_优先于业务校验() throws Exception {
        // DRAFT 接口在 it-client 允许列表之外：授权 403 先于业务层 422
        ensureInterface(DRAFT_CODE, false);
        mvc.perform(signedPostAs(CLIENT_ID, SECRET, DRAFT_CODE, validBody("PAY" + uuid(), "1.00", "CNY"),
                "it-" + UUID.randomUUID()))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("UPSTREAM_INTERFACE_FORBIDDEN"));
    }

    // ===== HMAC 层错误（全链路） =====

    @Test
    void 签名错误_时间戳超窗_nonce重放_body篡改均401() throws Exception {
        String body = validBody("PAY" + uuid(), "1.00", "CNY");
        String ts = String.valueOf(Instant.now().getEpochSecond());

        // 签名错误
        String badSig = HmacSignatureService.sign("wrong-secret", CLIENT_ID, ts, UUID.randomUUID().toString(),
                "POST", path(IFACE_CODE), HmacSignatureService.sha256Hex(body.getBytes()));
        mvc.perform(signedRequest(CLIENT_ID, ts, badSig, body))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UPSTREAM_AUTH_FAILED"));

        // 时间戳超窗（1 小时前）
        String oldTs = String.valueOf(Instant.now().getEpochSecond() - 3600);
        String oldSig = HmacSignatureService.sign(SECRET, CLIENT_ID, oldTs, UUID.randomUUID().toString(),
                "POST", path(IFACE_CODE), HmacSignatureService.sha256Hex(body.getBytes()));
        mvc.perform(signedRequest(CLIENT_ID, oldTs, oldSig, body))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UPSTREAM_AUTH_FAILED"));

        // nonce 重放：第一次合法请求占位 nonce（202），第二次同 nonce 拒绝
        String nonce = UUID.randomUUID().toString();
        String replaySig = HmacSignatureService.sign(SECRET, CLIENT_ID, ts, nonce,
                "POST", path(IFACE_CODE), HmacSignatureService.sha256Hex(body.getBytes()));
        String firstIdemKey = "it-" + UUID.randomUUID();
        mvc.perform(signedRequestWithNonce(CLIENT_ID, ts, nonce, replaySig, body, firstIdemKey))
                .andExpect(status().isAccepted());
        mvc.perform(signedRequestWithNonce(CLIENT_ID, ts, nonce, replaySig, body, "it-" + UUID.randomUUID()))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UPSTREAM_REPLAY_REJECTED"));
        // 首次请求仅落一笔（nonce 重放未产生重复事实）
        Integer requestCount = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM ingest_request WHERE idempotency_key = ?", Integer.class, firstIdemKey);
        assertThat(requestCount).isEqualTo(1);

        // body 篡改：签名对 bodyA 计算、实际发送 bodyB（bodyHash 不匹配）→ 401
        String bodyB = validBody("PAY" + uuid(), "2.00", "CNY");
        String bodyATamperedSig = HmacSignatureService.sign(SECRET, CLIENT_ID, ts, UUID.randomUUID().toString(),
                "POST", path(IFACE_CODE), HmacSignatureService.sha256Hex(body.getBytes()));
        mvc.perform(signedRequest(CLIENT_ID, ts, bodyATamperedSig, bodyB))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UPSTREAM_AUTH_FAILED"));
    }

    @Test
    void 缺少幂等键返回400() throws Exception {
        String body = validBody("PAY" + uuid(), "1.00", "CNY");
        String ts = String.valueOf(Instant.now().getEpochSecond());
        String nonce = UUID.randomUUID().toString();
        String sig = HmacSignatureService.sign(SECRET, CLIENT_ID, ts, nonce,
                "POST", path(IFACE_CODE), HmacSignatureService.sha256Hex(body.getBytes()));
        mvc.perform(post(path(IFACE_CODE)).contentType(MediaType.APPLICATION_JSON)
                        .header("X-Client-Id", CLIENT_ID).header("X-Timestamp", ts)
                        .header("X-Nonce", nonce).header("X-Signature", sig)
                        .content(body))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("ING_IDEMPOTENCY_KEY_REQUIRED"));
    }

    // ===== 批次查询 =====

    @Test
    void 批次查询返回请求状态与行级状态_不存在404() throws Exception {
        String idemKey = "it-" + UUID.randomUUID();
        String batchId = receiveBatchId(idemKey, validBody("PAY" + uuid(), "30.00", "CNY"));

        // 内部会话认证（链 2）查询：traceId 透出（空为空串）、行级状态可查
        mvc.perform(get("/api/v1/ingestion/batches/" + batchId).with(user("admin")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.batchId").value(Long.parseLong(batchId)))
                .andExpect(jsonPath("$.status").value("VALIDATED"))
                .andExpect(jsonPath("$.sourceSystem").value("PAYMENT"))
                .andExpect(jsonPath("$.traceId").isNotEmpty())
                .andExpect(jsonPath("$.headerErrorDetails").doesNotExist())
                .andExpect(jsonPath("$.lines[0].status").value("VALIDATED"))
                .andExpect(jsonPath("$.lines[0].lineNo").value(1))
                .andExpect(jsonPath("$.lines[0].sourceRecordKey").isNotEmpty())
                .andExpect(jsonPath("$.lines[0].errorDetails").doesNotExist());

        // 不存在批次 404
        mvc.perform(get("/api/v1/ingestion/batches/999999999").with(user("admin")))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("ING_BATCH_NOT_FOUND"));

        // 未登录（无会话）401
        mvc.perform(get("/api/v1/ingestion/batches/" + batchId))
                .andExpect(status().isUnauthorized());
    }

    // ===== 行级隔离验证（P3-05）=====

    @Test
    void 多记录多字段错误一次返回_无效行REJECTED落库_有效行VALIDATED整体202() throws Exception {
        String idemKey = "it-" + UUID.randomUUID();
        String goodBizNo = "PAY" + uuid();
        // 行1 合规；行2 金额精度超限（3 位小数 > 2）+ memo 边界超长（33 > 32）；行3 币种不在值集
        String body = """
                {"sourceSystem":"PAYMENT","header":{"headerOrg":"ORG01"},"records":[
                {"bizNo":"%s","transDate":"2026-11-01","amount":"10.00","currency":"CNY"},
                {"bizNo":"%s","transDate":"2026-11-02","amount":"1.999","currency":"CNY","memo":"%s"},
                {"bizNo":"%s","transDate":"2026-11-03","amount":"20.00","currency":"EUR"}]}"""
                .formatted(goodBizNo, "PAY" + uuid(), "M".repeat(33), "PAY" + uuid());

        String content = mvc.perform(signedPost(IFACE_CODE, body, idemKey))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.status").value("VALIDATED"))
                .andExpect(jsonPath("$.recordCount").value(3))
                .andExpect(jsonPath("$.records[0].status").value("VALIDATED"))
                .andExpect(jsonPath("$.records[1].status").value("REJECTED"))
                .andExpect(jsonPath("$.records[1].errorDetails[*].rule").value(
                        hasItems("PRECISION_EXCEEDED", "LENGTH_EXCEEDED")))
                .andExpect(jsonPath("$.records[2].status").value("REJECTED"))
                .andExpect(jsonPath("$.records[2].errorDetails[0].rule").value("VALUE_NOT_IN_SET"))
                .andExpect(jsonPath("$.records[2].errorDetails[0].recordIndex").value(3))
                .andExpect(jsonPath("$.records[2].errorDetails[0].fieldPath").value("records[2].currency"))
                .andReturn().getResponse().getContentAsString();
        Long batchId = new ObjectMapper().readTree(content).get("batchId").asLong();

        // 行级隔离不回滚整批：请求 VALIDATED（存在有效行）、error_message 存拒绝行数摘要
        Map<String, Object> request = jdbcTemplate.queryForMap(
                "SELECT status, error_message FROM ingest_request WHERE id = ?", batchId);
        assertThat(request.get("status")).isEqualTo("VALIDATED");
        assertThat((String) request.get("error_message")).contains("验证拒绝 2 行");
        // 库中行状态：1 行 VALIDATED 待同步 + 2 行 REJECTED 留痕（占位键）
        List<Map<String, Object>> lines = jdbcTemplate.queryForList(
                "SELECT l.status, l.line_no, l.source_record_key, l.error_details::text AS error_details_text "
                        + "FROM interface_line l JOIN interface_header h ON h.id = l.header_id "
                        + "WHERE h.request_id = ? ORDER BY l.line_no", batchId);
        assertThat(lines).hasSize(3);
        assertThat(lines.get(0).get("status")).isEqualTo("VALIDATED");
        assertThat(lines.get(0).get("source_record_key")).isEqualTo(goodBizNo + "|2026-11-01");
        assertThat(lines.get(1).get("status")).isEqualTo("REJECTED");
        assertThat((String) lines.get(1).get("source_record_key")).isEqualTo("INVALID|" + batchId + "|2");
        assertThat((String) lines.get(1).get("error_details_text"))
                .contains("PRECISION_EXCEEDED").contains("records[1].amount");
        assertThat(lines.get(2).get("status")).isEqualTo("REJECTED");
        assertThat((String) lines.get(2).get("error_details_text")).contains("VALUE_NOT_IN_SET");
    }

    @Test
    void 空值与边界长度精度枚举一次完整明细() throws Exception {
        String idemKey = "it-" + UUID.randomUUID();
        // 单行四类错误一次返回：空串 bizNo（REQUIRED + UNIQUE_KEY_FIELD_REQUIRED）、
        // 边界超长 memo（33 > 32）、精度超限 amount（3 位小数 > 2）、枚举无效 currency
        String body = """
                {"sourceSystem":"PAYMENT","header":{"headerOrg":"ORG01"},"records":[
                {"bizNo":"","transDate":"2026-11-01","amount":"1.999","currency":"EUR","memo":"%s"}]}"""
                .formatted("M".repeat(33));

        mvc.perform(signedPost(IFACE_CODE, body, idemKey))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.details.errors[*].rule").value(hasItems(
                        "REQUIRED", "UNIQUE_KEY_FIELD_REQUIRED", "PRECISION_EXCEEDED",
                        "LENGTH_EXCEEDED", "VALUE_NOT_IN_SET")));

        Map<String, Object> request = jdbcTemplate.queryForMap(
                "SELECT status, error_message FROM ingest_request WHERE idempotency_key = ?", idemKey);
        assertThat(request.get("status")).isEqualTo("REJECTED");
        assertThat((String) request.get("error_message")).contains("验证拒绝 1 行");
    }

    @Test
    void 请求内重复与跨请求已存在两类DUPLICATE可区分() throws Exception {
        String bizNo = "PAY" + uuid();
        // 跨请求已存在：第一次投递该业务键行入库
        receiveBatchId("it-" + UUID.randomUUID(), validBody(bizNo, "10.00", "CNY"));

        // 第二次投递三行：record[0] 跨请求已存在；record[1] 新键 VALIDATED；record[2] 与 record[1] 请求内重复
        String newBizNo = "PAY" + uuid();
        String body = """
                {"sourceSystem":"PAYMENT","header":{"headerOrg":"ORG02"},"records":[
                {"bizNo":"%s","transDate":"2026-11-01","amount":"10.00","currency":"CNY"},
                {"bizNo":"%s","transDate":"2026-11-02","amount":"30.00","currency":"USD"},
                {"bizNo":"%s","transDate":"2026-11-02","amount":"40.00","currency":"USD"}]}"""
                .formatted(bizNo, newBizNo, newBizNo);
        String idemKey = "it-" + UUID.randomUUID();

        mvc.perform(signedPost(IFACE_CODE, body, idemKey))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.status").value("VALIDATED"))
                .andExpect(jsonPath("$.records[0].status").value("DUPLICATE"))
                .andExpect(jsonPath("$.records[0].errorDetails[0].rule").value("DUPLICATE_KEY_EXISTS"))
                .andExpect(jsonPath("$.records[0].message")
                        .value(containsString("报文不同，普通重推不覆盖，请走显式更正")))
                .andExpect(jsonPath("$.records[1].status").value("VALIDATED"))
                .andExpect(jsonPath("$.records[2].status").value("DUPLICATE"))
                .andExpect(jsonPath("$.records[2].errorDetails[0].rule").value("DUPLICATE_IN_REQUEST"))
                .andExpect(jsonPath("$.records[2].errorDetails[0].recordIndex").value(3))
                .andExpect(jsonPath("$.records[2].message").value(containsString("请求内业务唯一键重复")))
                .andExpect(jsonPath("$.records[2].errorDetails[0].message").value(containsString("第 2 行")));

        // 摘要区分两类重复行数；落库行仅 VALIDATED（record[1]）——两类 DUPLICATE 均不入库
        Long batchId = jdbcTemplate.queryForObject(
                "SELECT id FROM ingest_request WHERE idempotency_key = ?", Long.class, idemKey);
        String errorMessage = jdbcTemplate.queryForObject(
                "SELECT error_message FROM ingest_request WHERE id = ?", String.class, batchId);
        assertThat(errorMessage).contains("重复未入库 2 行").contains("请求内 1、业务键已存在 1");
        Integer lineCount = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM interface_line l JOIN interface_header h ON h.id = l.header_id "
                        + "WHERE h.request_id = ?", Integer.class, batchId);
        assertThat(lineCount).isEqualTo(1);
    }

    @Test
    void 头验证失败REJECTED落库_行有效整体202不回滚() throws Exception {
        String idemKey = "it-" + UUID.randomUUID();
        // 头 headerOrg 缺失（必输），行合规：头 REJECTED 留痕、行 VALIDATED、请求状态只由行判定
        String body = """
                {"sourceSystem":"PAYMENT","records":[
                {"bizNo":"%s","transDate":"2026-11-01","amount":"5.00","currency":"CNY"}]}"""
                .formatted("PAY" + uuid());

        mvc.perform(signedPost(IFACE_CODE, body, idemKey))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.status").value("VALIDATED"))
                .andExpect(jsonPath("$.records[0].status").value("VALIDATED"));

        Long batchId = jdbcTemplate.queryForObject(
                "SELECT id FROM ingest_request WHERE idempotency_key = ?", Long.class, idemKey);
        Map<String, Object> header = jdbcTemplate.queryForMap(
                "SELECT status, error_details::text AS error_details_text FROM interface_header WHERE request_id = ?",
                batchId);
        assertThat(header.get("status")).isEqualTo("REJECTED");
        assertThat((String) header.get("error_details_text"))
                .contains("REQUIRED").contains("\"fieldPath\": \"header.headerOrg\"");
        Map<String, Object> line = jdbcTemplate.queryForMap(
                "SELECT status FROM interface_line WHERE header_id = (SELECT id FROM interface_header WHERE request_id = ?)",
                batchId);
        assertThat(line.get("status")).isEqualTo("VALIDATED");
    }

    @Test
    void records缺失落请求级REJECTED_头照常落库() throws Exception {
        String idemKey = "it-" + UUID.randomUUID();
        // records 缺失：请求级错误（recordIndex/fieldPath 空），头合规照常 VALIDATED 落库
        mvc.perform(signedPost(IFACE_CODE, """
                {"sourceSystem":"PAYMENT","header":{"headerOrg":"ORG01"}}""", idemKey))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.details.errors[0].rule").value("RECORDS_REQUIRED"));

        Long batchId = jdbcTemplate.queryForObject(
                "SELECT id FROM ingest_request WHERE idempotency_key = ?", Long.class, idemKey);
        Map<String, Object> request = jdbcTemplate.queryForMap(
                "SELECT status, error_message FROM ingest_request WHERE id = ?", batchId);
        assertThat(request.get("status")).isEqualTo("REJECTED");
        assertThat((String) request.get("error_message")).contains("records 须为非空数组");
        Map<String, Object> header = jdbcTemplate.queryForMap(
                "SELECT status FROM interface_header WHERE request_id = ?", batchId);
        assertThat(header.get("status")).isEqualTo("VALIDATED");
    }

    @Test
    void 批次查询返回REJECTED行结构化errorDetails与traceId() throws Exception {
        // 构造 1 行 REJECTED（bizNo 空白）批次
        String idemKey = "it-" + UUID.randomUUID();
        String body = """
                {"sourceSystem":"PAYMENT","header":{"headerOrg":"ORG01"},"records":[
                {"bizNo":"","transDate":"2026-11-01","amount":"1.00","currency":"CNY"}]}""";
        String content = mvc.perform(signedPost(IFACE_CODE, body, idemKey))
                .andExpect(status().isUnprocessableEntity())
                .andReturn().getResponse().getContentAsString();
        Long batchId = new ObjectMapper().readTree(content).get("details").get("batchId").asLong();

        // 批次查询：traceId 透出 + REJECTED 行结构化明细（recordIndex/fieldPath/rule/message）
        mvc.perform(get("/api/v1/ingestion/batches/" + batchId).with(user("admin")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("REJECTED"))
                .andExpect(jsonPath("$.traceId").isNotEmpty())
                .andExpect(jsonPath("$.lines[0].status").value("REJECTED"))
                .andExpect(jsonPath("$.lines[0].errorDetails[0].rule").value("REQUIRED"))
                .andExpect(jsonPath("$.lines[0].errorDetails[0].recordIndex").value(1))
                .andExpect(jsonPath("$.lines[0].errorDetails[0].fieldPath").value("records[0].bizNo"))
                .andExpect(jsonPath("$.lines[0].errorDetails[0].message").isNotEmpty());
    }

    @Test
    void interfaceLines分页与状态过滤() throws Exception {
        // 一次投递 3 行：1 VALIDATED + 2 REJECTED（精度超限 + 枚举无效）
        String idemKey = "it-" + UUID.randomUUID();
        String body = """
                {"sourceSystem":"PAYMENT","header":{"headerOrg":"ORG01"},"records":[
                {"bizNo":"%s","transDate":"2026-11-01","amount":"10.00","currency":"CNY"},
                {"bizNo":"%s","transDate":"2026-11-02","amount":"1.999","currency":"CNY"},
                {"bizNo":"%s","transDate":"2026-11-03","amount":"20.00","currency":"EUR"}]}"""
                .formatted("PAY" + uuid(), "PAY" + uuid(), "PAY" + uuid());
        String content = mvc.perform(signedPost(IFACE_CODE, body, idemKey))
                .andExpect(status().isAccepted())
                .andReturn().getResponse().getContentAsString();
        Long batchId = new ObjectMapper().readTree(content).get("batchId").asLong();

        // REJECTED 过滤 + 服务端分页（pageSize=1）：total=2、当前页 1 行、含结构化明细与批次归属
        mvc.perform(get("/api/v1/ingestion/interface-lines").with(user("admin"))
                        .param("batchId", String.valueOf(batchId))
                        .param("status", "REJECTED")
                        .param("page", "1").param("pageSize", "1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(2))
                .andExpect(jsonPath("$.page").value(1))
                .andExpect(jsonPath("$.pageSize").value(1))
                .andExpect(jsonPath("$.list.length()").value(1))
                .andExpect(jsonPath("$.list[0].status").value("REJECTED"))
                .andExpect(jsonPath("$.list[0].batchId").value(batchId))
                .andExpect(jsonPath("$.list[0].errorDetails").isNotEmpty());

        // VALIDATED 过滤：恰好 1 行且为有效行
        mvc.perform(get("/api/v1/ingestion/interface-lines").with(user("admin"))
                        .param("batchId", String.valueOf(batchId))
                        .param("status", "VALIDATED"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(1))
                .andExpect(jsonPath("$.list[0].status").value("VALIDATED"))
                .andExpect(jsonPath("$.list[0].errorDetails").doesNotExist());

        // 不带过滤：批次内 3 行全量（id 升序 = 行序）
        mvc.perform(get("/api/v1/ingestion/interface-lines").with(user("admin"))
                        .param("batchId", String.valueOf(batchId)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(3));
    }

    // ===== 测试辅助 =====

    /** 组装 HMAC 签名请求（it-client 主客户端，随机 nonce 与幂等键） */
    private MockHttpServletRequestBuilder signedPost(String interfaceCode, String body, String idempotencyKey) {
        return signedPostAs(CLIENT_ID, SECRET, interfaceCode, body, idempotencyKey);
    }

    /** 组装 HMAC 签名请求（指定客户端，随机 nonce） */
    private MockHttpServletRequestBuilder signedPostAs(String clientId, String secret,
                                                       String interfaceCode, String body, String idempotencyKey) {
        return signedRequestAs(clientId, secret, interfaceCode, body, idempotencyKey,
                String.valueOf(Instant.now().getEpochSecond()), UUID.randomUUID().toString());
    }

    private MockHttpServletRequestBuilder signedRequest(String clientId, String timestamp, String signature,
                                                        String body) {
        return signedRequestWithNonce(clientId, timestamp, UUID.randomUUID().toString(), signature,
                body, "it-" + UUID.randomUUID());
    }

    private MockHttpServletRequestBuilder signedRequestWithNonce(String clientId, String timestamp, String nonce,
                                                                 String signature, String body, String idempotencyKey) {
        return post(path(IFACE_CODE))
                .contentType(MediaType.APPLICATION_JSON)
                .header("X-Client-Id", clientId)
                .header("X-Timestamp", timestamp)
                .header("X-Nonce", nonce)
                .header("X-Signature", signature)
                .header("Idempotency-Key", idempotencyKey)
                .content(body);
    }

    private MockHttpServletRequestBuilder signedRequestAs(String clientId, String secret, String interfaceCode,
                                                          String body, String idempotencyKey,
                                                          String timestamp, String nonce) {
        String sig = HmacSignatureService.sign(secret, clientId, timestamp, nonce,
                "POST", path(interfaceCode), HmacSignatureService.sha256Hex(body.getBytes()));
        return post(path(interfaceCode))
                .contentType(MediaType.APPLICATION_JSON)
                .header("X-Client-Id", clientId)
                .header("X-Timestamp", timestamp)
                .header("X-Nonce", nonce)
                .header("X-Signature", sig)
                .header("Idempotency-Key", idempotencyKey)
                .content(body);
    }

    private static String path(String interfaceCode) {
        return "/api/v1/ingestion/" + interfaceCode + "/records";
    }

    /** 主接口合规报文（含 HEADER 字段） */
    private static String validBody(String bizNo, String amount, String currency) {
        return """
                {"sourceSystem":"PAYMENT","header":{"headerOrg":"ORG01"},"records":[
                {"bizNo":"%s","transDate":"2026-11-01","amount":"%s","currency":"%s","memo":"备注"}]}"""
                .formatted(bizNo, amount, currency);
    }

    private String receiveBatchId(String idempotencyKey, String body) throws Exception {
        String content = mvc.perform(signedPost(IFACE_CODE, body, idempotencyKey))
                .andExpect(status().isAccepted())
                .andReturn().getResponse().getContentAsString();
        return new ObjectMapper().readTree(content).get("batchId").asText();
    }

    /** 幂等创建值集（有效值项 CNY/USD） */
    private void ensureValueSet() {
        if (valueSetMapper.selectByCode(VALUE_SET_CODE).isPresent()) {
            return;
        }
        valueSetMapper.insert(new ValueSet(null, VALUE_SET_CODE, "接收测试币种值集", null, "FREE",
                LocalDate.of(2026, 1, 1), null, null, null, null, null));
        Long valueSetId = valueSetMapper.selectByCode(VALUE_SET_CODE).orElseThrow().id();
        valueSetItemMapper.insert(new ValueSetItem(null, valueSetId, "CNY", "人民币", 1, true,
                LocalDate.of(2026, 1, 1), null, null, null, null));
        valueSetItemMapper.insert(new ValueSetItem(null, valueSetId, "USD", "美元", 2, true,
                LocalDate.of(2026, 1, 1), null, null, null, null));
    }

    /** 幂等创建接口并按需发布：headerOrg(HEADER) + bizNo(唯一1)/transDate(唯一2)/amount/currency(值集)/memo */
    private void ensureInterface(String code, boolean publish) {
        if (interfaceDefMapper.selectByCode(code).isPresent()) {
            return;
        }
        Long id = interfaceDefService.create(new InterfaceDefCreateRequest(
                code, "接收测试接口", null, "it-" + UUID.randomUUID())).id();
        interfaceDefService.addField(id, new InterfaceFieldDefCreateRequest(
                "headerOrg", "头组织", "HEADER", "CHAR", true, 16, null, null, false, null, 5, requestId()));
        interfaceDefService.addField(id, new InterfaceFieldDefCreateRequest(
                "bizNo", "业务单号", "LINE", "CHAR", true, 64, null, null, true, 1, 10, requestId()));
        interfaceDefService.addField(id, new InterfaceFieldDefCreateRequest(
                "transDate", "交易日期", "LINE", "DATE", true, null, null, null, true, 2, 20, requestId()));
        interfaceDefService.addField(id, new InterfaceFieldDefCreateRequest(
                "amount", "金额", "LINE", "DECIMAL", true, null, 2, null, false, null, 30, requestId()));
        interfaceDefService.addField(id, new InterfaceFieldDefCreateRequest(
                "currency", "币种", "LINE", "CHAR", true, 8, null, VALUE_SET_CODE, false, null, 40, requestId()));
        interfaceDefService.addField(id, new InterfaceFieldDefCreateRequest(
                "memo", "备注", "LINE", "CHAR", false, 32, null, null, false, null, 50, requestId()));
        if (publish) {
            interfaceReleaseService.publish(id, "tester");
        }
    }

    private Long interfaceId(String code) {
        return interfaceDefMapper.selectByCode(code).orElseThrow().id();
    }

    private static String requestId() {
        return "it-" + UUID.randomUUID();
    }

    private static String randomCode() {
        return "IT" + UUID.randomUUID().toString().replace("-", "").substring(0, 14).toUpperCase();
    }

    private static String uuid() {
        return UUID.randomUUID().toString().replace("-", "").substring(0, 12);
    }
}
