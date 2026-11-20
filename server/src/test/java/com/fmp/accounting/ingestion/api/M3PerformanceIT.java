package com.fmp.accounting.ingestion.api;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fmp.accounting.iam.service.HmacSignatureService;
import com.fmp.accounting.ingestion.api.DataRuleCreateRequest;
import com.fmp.accounting.ingestion.api.DataRuleFieldCreateRequest;
import com.fmp.accounting.ingestion.api.InterfaceDefCreateRequest;
import com.fmp.accounting.ingestion.api.InterfaceFieldDefCreateRequest;
import com.fmp.accounting.ingestion.service.DataRuleReleaseService;
import com.fmp.accounting.ingestion.service.DataRuleService;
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
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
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
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * M3 接入性能样本集成测试（P3-12 / issue #16，直连本地真实 PG + Redis，HTTPS 全链路）。
 *
 * <p>运行模式：本机无 docker，直连本地 PG（环境变量 DB_URL 指向独立库），
 * 通过环境变量 {@code M3_WRAPUP_IT_LOCAL=true} 启用（与 M3WrapupIT 同开关）。
 *
 * <p>矩阵行「性能样本」：单条 HTTPS 请求批量推送 {@value #SAMPLE_SIZE} 条 records（一条请求
 * 多条 records，批次大小 = 1 请求 × {@value #SAMPLE_SIZE} 行）→ 计时端到端
 * （接收 HMAC 鉴权 → 行级验证 → 目标同步 → 响应返回）→ 断言全部落库且无重复 →
 * 耗时与吞吐（条/秒）输出到日志并归档进 {@code docs/plan/p3-data-engine/M3-验收报告.md}。
 *
 * <p><b>断言只做正确性</b>（全部落库、状态终态、目标无重复），吞吐数字仅打印与归档，
 * <b>不加任何性能阈值断言</b>；数据为<b>本机实测样本，非基准结论</b>（基准环境与
 * 5,000 条/10 分钟目标属 N7/P4-10 范围）。
 *
 * <p>数据隔离：接口/规则/值集编码与幂等键随机基数，业务键随机带序号。
 */
@SpringBootTest
@AutoConfigureMockMvc
@Tag(TestTags.LOCAL)
@EnabledIf(value = "com.fmp.accounting.ingestion.api.M3PerformanceIT#isLocalItEnabled",
        disabledReason = "未设置 M3_WRAPUP_IT_LOCAL=true，跳过 M3 接入性能样本测试")
class M3PerformanceIT {

    private static final Logger log = LoggerFactory.getLogger(M3PerformanceIT.class);

    /** 性能样本量（单请求 records 行数） */
    private static final int SAMPLE_SIZE = 500;

    private static final String CLIENT_ID = "it-m3-perf-client";
    private static final String SECRET = "it-m3-perf-secret";

    /** 主测试接口（类加载期随机；HMAC 允许列表静态注册） */
    private static final String IFACE_CODE = "ITP" + UUID.randomUUID().toString().replace("-", "").substring(0, 12).toUpperCase();
    private static final String VALUE_SET_CODE =
            "ITV" + UUID.randomUUID().toString().replace("-", "").substring(0, 13).toUpperCase();

    static boolean isLocalItEnabled() {
        return "true".equalsIgnoreCase(System.getenv("M3_WRAPUP_IT_LOCAL"));
    }

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry r) {
        TestDb.apply(r);
        r.add("spring.data.redis.host", () -> "127.0.0.1");
        r.add("spring.data.redis.port", () -> "6379");
        r.add("iam.upstream.clients." + CLIENT_ID, () -> SECRET);
        r.add("iam.upstream.client-interfaces." + CLIENT_ID, () -> IFACE_CODE);
    }

    @Autowired
    private MockMvc mvc;

    @Autowired
    private InterfaceDefService interfaceDefService;

    @Autowired
    private InterfaceReleaseService interfaceReleaseService;

    @Autowired
    private DataRuleService dataRuleService;

    @Autowired
    private DataRuleReleaseService dataRuleReleaseService;

    @Autowired
    private ValueSetMapper valueSetMapper;

    @Autowired
    private ValueSetItemMapper valueSetItemMapper;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @BeforeEach
    void ensureFixture() {
        ensureValueSet();
        ensureInterfaceAndRule();
    }

    // ===== 矩阵行「性能样本」 =====

    @Test
    void 性能样本_单请求500条记录_端到端计时与正确性断言() throws Exception {
        // 500 条 records：业务键唯一（序号 + 随机后缀），金额逐条递增十进制字符串
        StringBuilder records = new StringBuilder();
        for (int i = 0; i < SAMPLE_SIZE; i++) {
            if (i > 0) {
                records.append(',');
            }
            records.append("{\"bizNo\":\"PERF").append(String.format("%04d", i)).append(uuid())
                    .append("\",\"transDate\":\"2026-11-01\",\"amount\":\"")
                    .append(100 + i).append(".50\",\"currency\":\"CNY\"}");
        }
        String body = "{\"sourceSystem\":\"PAYMENT\",\"header\":{\"headerOrg\":\"ORG01\"},\"records\":["
                + records + "]}";

        // 计时口径：单条 HTTPS 请求端到端（MockMvc 发起 → HMAC 鉴权 → 验证 → 目标同步 → 响应返回）
        long startNanos = System.nanoTime();
        String content = mvc.perform(signedPost(body, "it-" + UUID.randomUUID()))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.recordCount").value(SAMPLE_SIZE))
                .andExpect(jsonPath("$.syncStatus").value("SYNCED"))
                .andReturn().getResponse().getContentAsString();
        long elapsedNanos = System.nanoTime() - startNanos;
        long batchId = new ObjectMapper().readTree(content).get("batchId").asLong();

        // 正确性断言（不加任何性能阈值）：接口行全部落库且终态 SYNCED
        Integer lineTotal = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM interface_line l JOIN interface_header h ON h.id = l.header_id "
                        + "WHERE h.request_id = ?", Integer.class, batchId);
        Integer lineSynced = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM interface_line l JOIN interface_header h ON h.id = l.header_id "
                        + "WHERE h.request_id = ? AND l.status = 'SYNCED'", Integer.class, batchId);
        assertThat(lineTotal).isEqualTo(SAMPLE_SIZE);
        assertThat(lineSynced).isEqualTo(SAMPLE_SIZE);
        // 目标层无重复：target 与强类型扩展一一对应，业务键恰好 500 个不同来源键
        Integer targetCount = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM target_record tr JOIN interface_line l ON l.id = tr.source_line_id "
                        + "JOIN interface_header h ON h.id = l.header_id WHERE h.request_id = ?",
                Integer.class, batchId);
        assertThat(targetCount).isEqualTo(SAMPLE_SIZE);
        Integer targetDistinct = jdbcTemplate.queryForObject(
                "SELECT COUNT(DISTINCT tr.source_record_key) FROM target_record tr "
                        + "JOIN interface_line l ON l.id = tr.source_line_id "
                        + "JOIN interface_header h ON h.id = l.header_id WHERE h.request_id = ?",
                Integer.class, batchId);
        assertThat(targetDistinct).isEqualTo(SAMPLE_SIZE);
        Integer payOrderCount = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM tgt_pay_order po JOIN target_record tr ON tr.id = po.target_id "
                        + "JOIN interface_line l ON l.id = tr.source_line_id "
                        + "JOIN interface_header h ON h.id = l.header_id WHERE h.request_id = ?",
                Integer.class, batchId);
        assertThat(payOrderCount).isEqualTo(SAMPLE_SIZE);
        assertThat(jdbcTemplate.queryForObject(
                "SELECT status FROM ingest_request WHERE id = ?", String.class, batchId)).isEqualTo("SYNCED");

        // 吞吐样本输出（仅记录，不判定）：归档进 M3-验收报告.md
        long elapsedMillis = elapsedNanos / 1_000_000;
        double seconds = elapsedNanos / 1_000_000_000.0;
        double throughput = seconds > 0 ? SAMPLE_SIZE / seconds : 0;
        log.info("[M3 性能样本] 样本量={} 条 | 批次大小=1 请求×{} records | 端到端耗时={} ms | 吞吐={} 条/秒 | "
                        + "JDK={} | 环境=本地 PG+Redis 直连（本机实测样本，非基准结论）",
                SAMPLE_SIZE, SAMPLE_SIZE, elapsedMillis, String.format("%.1f", throughput),
                System.getProperty("java.version"));
    }

    // ===== 测试辅助 =====

    /** 组装 HMAC 签名请求（随机 nonce 与幂等键） */
    private MockHttpServletRequestBuilder signedPost(String body, String idempotencyKey) {
        String ts = String.valueOf(Instant.now().getEpochSecond());
        String nonce = UUID.randomUUID().toString();
        String sig = HmacSignatureService.sign(SECRET, CLIENT_ID, ts, nonce, "POST",
                "/api/v1/ingestion/" + IFACE_CODE + "/records", HmacSignatureService.sha256Hex(body.getBytes()));
        return post("/api/v1/ingestion/" + IFACE_CODE + "/records")
                .contentType(MediaType.APPLICATION_JSON)
                .header("X-Client-Id", CLIENT_ID)
                .header("X-Timestamp", ts)
                .header("X-Nonce", nonce)
                .header("X-Signature", sig)
                .header("Idempotency-Key", idempotencyKey)
                .content(body);
    }

    /** 幂等创建币种值集（有效值项 CNY） */
    private void ensureValueSet() {
        if (valueSetMapper.selectByCode(VALUE_SET_CODE).isPresent()) {
            return;
        }
        valueSetMapper.insert(new ValueSet(null, VALUE_SET_CODE, "M3 性能样本测试币种值集", null, "FREE",
                LocalDate.of(2026, 1, 1), null, null, null, null, null));
        Long valueSetId = valueSetMapper.selectByCode(VALUE_SET_CODE).orElseThrow().id();
        valueSetItemMapper.insert(new ValueSetItem(null, valueSetId, "CNY", "人民币", 1, true,
                LocalDate.of(2026, 1, 1), null, null, null, null));
    }

    /** 幂等创建接口 + 数据规则并发布：bizNo(唯一1)/transDate(唯一2)/amount/currency(值集)，归期常量 2026-01-31 */
    private void ensureInterfaceAndRule() {
        List<Long> existing = jdbcTemplate.query(
                "SELECT id FROM interface_def WHERE code = ?", (rs, i) -> rs.getLong(1), IFACE_CODE);
        if (!existing.isEmpty()) {
            return;
        }
        Long id = interfaceDefService.create(new InterfaceDefCreateRequest(
                IFACE_CODE, "M3 性能样本测试接口", null, "it-" + UUID.randomUUID())).id();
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
        interfaceReleaseService.publish(id, "tester");

        Long interfaceId = jdbcTemplate.queryForObject(
                "SELECT id FROM interface_def WHERE code = ?", Long.class, IFACE_CODE);
        Long ruleId = dataRuleService.create(new DataRuleCreateRequest(
                "ITPD" + UUID.randomUUID().toString().replace("-", "").substring(0, 13).toUpperCase(),
                "M3 性能样本测试规则", null, interfaceId, "PAY_ORDER", null, false, requestId())).id();
        dataRuleService.addField(ruleId, new DataRuleFieldCreateRequest(
                "biz_no", "SOURCE_FIELD", "bizNo", null, null, "+1", false, 10, requestId()));
        dataRuleService.addField(ruleId, new DataRuleFieldCreateRequest(
                "trans_date", "SOURCE_FIELD", "transDate", null, null, "+1", false, 20, requestId()));
        dataRuleService.addField(ruleId, new DataRuleFieldCreateRequest(
                "amount", "SOURCE_FIELD", "amount", null, null, "+1", false, 30, requestId()));
        dataRuleService.addField(ruleId, new DataRuleFieldCreateRequest(
                "currency", "SOURCE_FIELD", "currency", null, null, "+1", false, 40, requestId()));
        dataRuleService.addField(ruleId, new DataRuleFieldCreateRequest(
                "accounting_date", "CONSTANT", null, "2026-01-31", null, "+1", false, 50, requestId()));
        dataRuleReleaseService.publish(ruleId, "tester");
    }

    private static String requestId() {
        return "it-" + UUID.randomUUID();
    }

    private static String uuid() {
        return UUID.randomUUID().toString().replace("-", "").substring(0, 8);
    }
}
