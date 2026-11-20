package com.fmp.accounting.ingestion.service;

import com.fmp.accounting.iam.service.HmacSignatureService;
import com.fmp.accounting.ingestion.api.DataRuleCreateRequest;
import com.fmp.accounting.ingestion.api.DataRuleFieldCreateRequest;
import com.fmp.accounting.ingestion.api.InterfaceDefCreateRequest;
import com.fmp.accounting.ingestion.api.InterfaceFieldDefCreateRequest;
import com.fmp.accounting.masterdata.domain.ValueSet;
import com.fmp.accounting.masterdata.domain.ValueSetItem;
import com.fmp.accounting.masterdata.infra.ValueSetItemMapper;
import com.fmp.accounting.masterdata.infra.ValueSetMapper;
import com.fmp.accounting.shared.support.TestDb;
import com.fmp.accounting.shared.support.TestTags;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIf;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.support.Acknowledgment;
import org.springframework.kafka.support.SendResult;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.atLeast;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Kafka 接收通道统一管线集成测试（P3-W4-10 / issue #14，直连本地真实 PG + Redis + Kafka broker）。
 *
 * <p>运行模式：本机无 docker，直连本地 PG（环境变量 DB_URL 指向独立库）与本地 Kafka broker（9092），
 * 通过环境变量 {@code KAFKA_PIPELINE_IT_LOCAL=true} 启用。
 *
 * <p>全链路（真 broker）：发布接口与数据规则 → KafkaTemplate 发信封消息到随机测试 topic →
 * 监听容器消费 → {@code UpstreamRecordService.receive}（与 HTTPS 同一接入应用服务）→
 * {@code TargetSyncService.syncBatch} 目标同步 → ingest_request/interface_header/interface_line/
 * target_record/tgt_pay_order/v_tgt_pay_order 断言。
 *
 * <p>覆盖：正常接收（三表 + 目标 + Kafka 定位留痕 + 金额精确 + 逻辑视图）、同 offset 重复投递
 * （幂等重放不重复写）、无效消息（非 JSON/缺信封 → 业务拒绝 ack 不留痕）、信封齐全行验证失败
 * （REJECTED 留痕 + 错误定位到记录和字段）、消费失败重试（sync 系统异常不 ack → 重投后成功）、
 * 与 HTTPS 同业务键竞争（两通道结果一致 + 幂等键空间隔离）、未发布接口拒收。
 *
 * <p>数据隔离：测试 topic/消费组/接口与规则编码均随机（不污染 fmp.ingestion.pay-order 演示 topic）；
 * 直连监听器调用的合成 offset 用高位基数与真实 broker offset 空间隔离；业务键随机。
 */
@SpringBootTest
@AutoConfigureMockMvc
@Tag(TestTags.LOCAL)
@EnabledIf(value = "com.fmp.accounting.ingestion.service.KafkaPipelineIT#isLocalItEnabled",
        disabledReason = "未设置 KAFKA_PIPELINE_IT_LOCAL=true，跳过 Kafka 统一管线集成测试")
class KafkaPipelineIT {

    private static final String CLIENT_ID = "it-kafka-pipeline-client";
    private static final String SECRET = "it-kafka-secret";

    /** 随机测试 topic（不污染 fmp.ingestion.pay-order 演示 topic）与随机消费组（隔离本地运行实例） */
    private static final String TOPIC = "it.kafka." + UUID.randomUUID().toString().replace("-", "");
    private static final String GROUP = "it-kafka-pipeline-" + UUID.randomUUID().toString().replace("-", "");

    /** 接口编码池（类加载期随机；HMAC 允许列表静态注册，用例按下标独占） */
    private static final List<String> IFACES = IntStream.range(0, 6)
            .mapToObj(i -> "ITK" + UUID.randomUUID().toString().replace("-", "").substring(0, 12).toUpperCase())
            .toList();
    private static final String VALUE_SET_CODE =
            "ITV" + UUID.randomUUID().toString().replace("-", "").substring(0, 13).toUpperCase();

    /** 直连监听器调用的合成 offset 基数（与真实 broker offset 空间隔离，同幂等键空间不冲突） */
    private static final long SYNTHETIC_OFFSET_BASE = 1_000_000_000L;

    static boolean isLocalItEnabled() {
        return "true".equalsIgnoreCase(System.getenv("KAFKA_PIPELINE_IT_LOCAL"));
    }

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry r) {
        TestDb.apply(r);
        r.add("spring.data.redis.host", () -> "127.0.0.1");
        r.add("spring.data.redis.port", () -> "6379");
        // 随机测试 topic 与消费组：监听器容器只消费本 run 的隔离 topic
        r.add("fmp.ingestion.kafka.topic", () -> TOPIC);
        r.add("fmp.ingestion.kafka.group", () -> GROUP);
        // HTTPS 竞争用例的 HMAC 客户端（接口编码池全量注册）
        r.add("iam.upstream.clients." + CLIENT_ID, () -> SECRET);
        r.add("iam.upstream.client-interfaces." + CLIENT_ID, () -> String.join(",", IFACES));
    }

    @Autowired
    private MockMvc mvc;

    @Autowired
    private UpstreamRecordListener listener;

    @Autowired
    private KafkaTemplate<String, String> kafkaTemplate;

    /** 同步服务 spy：消费失败重试用例以「首次抛系统异常 → 重投成功」验证不 ack 重投语义 */
    @MockitoSpyBean
    private TargetSyncService spyTargetSyncService;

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
    void ensureCurrencyValueSet() {
        if (valueSetMapper.selectByCode(VALUE_SET_CODE).isPresent()) {
            return;
        }
        valueSetMapper.insert(new ValueSet(null, VALUE_SET_CODE, "Kafka 管线测试币种值集", null, "FREE",
                LocalDate.of(2026, 1, 1), null, null, null, null, null));
        Long valueSetId = valueSetMapper.selectByCode(VALUE_SET_CODE).orElseThrow().id();
        valueSetItemMapper.insert(new ValueSetItem(null, valueSetId, "CNY", "人民币", 1, true,
                LocalDate.of(2026, 1, 1), null, null, null, null));
        valueSetItemMapper.insert(new ValueSetItem(null, valueSetId, "USD", "美元", 2, true,
                LocalDate.of(2026, 1, 1), null, null, null, null));
    }

    // ===== 正常接收：真 broker 全链路 =====

    @Test
    void kafka正常接收_三表与目标层全链路_定位留痕与金额精确() throws Exception {
        String iface = IFACES.get(0);
        ensurePublishedInterface(iface);
        Long ruleId = createRule(iface);
        addStandardFields(ruleId);
        publishRule(ruleId);

        String bizNo1 = "PAY" + uuid();
        String bizNo2 = "PAY" + uuid();
        // 信封结构 = HTTPS 请求体同构（多 interfaceCode 信封字段）；两行覆盖多记录与金额精度红线
        String message = """
                {"sourceSystem":"PAYMENT","interfaceCode":"%s","header":{"headerOrg":"ORG01"},"records":[
                {"bizNo":"%s","transDate":"2026-11-01","amount":"1000.00","currency":"CNY"},
                {"bizNo":"%s","transDate":"2026-11-02","amount":"0.10","currency":"USD"}]}"""
                .formatted(iface, bizNo1, bizNo2);
        SendResult<String, String> send = kafkaTemplate.send(TOPIC, message).get();
        int partition = send.getRecordMetadata().partition();
        long offset = send.getRecordMetadata().offset();

        Long batchId = awaitKafkaBatchId(bizNo1);
        awaitRequestStatus(batchId, "SYNCED");

        // 请求事实：SYNCED + Kafka 定位留痕 + 合成幂等键 + traceId（Listener 生成）+ payload_hash 原始字节哈希
        Map<String, Object> request = jdbcTemplate.queryForMap(
                "SELECT status, idempotency_key, kafka_topic, kafka_partition, kafka_offset, trace_id, payload_hash "
                        + "FROM ingest_request WHERE id = ?", batchId);
        assertThat(request.get("status")).isEqualTo("SYNCED");
        assertThat((String) request.get("idempotency_key"))
                .isEqualTo("KAFKA|" + TOPIC + "|" + partition + "|" + offset);
        assertThat(request.get("kafka_topic")).isEqualTo(TOPIC);
        assertThat(((Number) request.get("kafka_partition")).intValue()).isEqualTo(partition);
        assertThat(((Number) request.get("kafka_offset")).longValue()).isEqualTo(offset);
        assertThat((String) request.get("trace_id")).isNotBlank();
        assertThat((String) request.get("payload_hash"))
                .isEqualTo(HmacSignatureService.sha256Hex(message.getBytes(StandardCharsets.UTF_8)));

        // 行事实：两行 SYNCED、业务唯一键组合值（与 HTTPS 同一 SourceRecordKeyBuilder 口径）
        List<Map<String, Object>> lines = jdbcTemplate.queryForList(
                "SELECT l.line_no, l.status, l.source_record_key FROM interface_line l "
                        + "JOIN interface_header h ON h.id = l.header_id WHERE h.request_id = ? ORDER BY l.line_no",
                batchId);
        assertThat(lines).hasSize(2);
        assertThat(lines.get(0).get("status")).isEqualTo("SYNCED");
        assertThat(lines.get(0).get("source_record_key")).isEqualTo(bizNo1 + "|2026-11-01");
        assertThat(lines.get(1).get("status")).isEqualTo("SYNCED");
        assertThat(lines.get(1).get("source_record_key")).isEqualTo(bizNo2 + "|2026-11-02");

        // 目标层：控制记录（NEW、source_version 1、来源可追溯）+ tgt_pay_order 强类型
        Map<String, Object> target1 = targetByBatchAndLineNo(batchId, 1);
        assertThat(target1.get("target_type")).isEqualTo("PAY_ORDER");
        assertThat(target1.get("accounting_status")).isEqualTo("NEW");
        assertThat(((Number) target1.get("source_version")).intValue()).isEqualTo(1);
        assertThat(target1.get("source_record_key")).isEqualTo(bizNo1 + "|2026-11-01");
        Map<String, Object> payOrder1 = jdbcTemplate.queryForMap(
                "SELECT amount, trans_date FROM tgt_pay_order WHERE target_id = ?", target1.get("id"));
        assertThat((BigDecimal) payOrder1.get("amount")).isEqualByComparingTo("1000.00");
        // 金额红线：0.10 精确表示（NUMERIC(28,2)），非浮点 0.1000000000000000055…
        Map<String, Object> payOrder2 = jdbcTemplate.queryForMap(
                "SELECT po.amount FROM tgt_pay_order po JOIN target_record tr ON tr.id = po.target_id "
                        + "WHERE tr.source_record_key = ?", bizNo2 + "|2026-11-02");
        assertThat((BigDecimal) payOrder2.get("amount")).isEqualByComparingTo("0.10");
        assertThat(((BigDecimal) payOrder2.get("amount")).toPlainString()).isEqualTo("0.10");

        // 逻辑视图可达：PAY_ORDER Kafka 样本从消息到 v_tgt_pay_order 的集成验证（会计引擎选数口径）
        Integer viewRows = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM v_tgt_pay_order WHERE source_record_key IN (?, ?)",
                Integer.class, bizNo1 + "|2026-11-01", bizNo2 + "|2026-11-02");
        assertThat(viewRows).isEqualTo(2);
    }

    // ===== 幂等重放：同 offset 重复投递 =====

    @Test
    void 同offset重复投递_幂等重放_不重复写接口行与目标事实() {
        String iface = IFACES.get(1);
        ensurePublishedInterface(iface);
        Long ruleId = createRule(iface);
        addStandardFields(ruleId);
        publishRule(ruleId);

        String bizNo = "PAY" + uuid();
        String message = envelope(iface, bizNo, "2026-11-01", "88.00", "CNY");
        long offset = syntheticOffset();
        ConsumerRecord<String, String> record = new ConsumerRecord<>(TOPIC, 0, offset, "k", message);
        Acknowledgment ack = mock(Acknowledgment.class);

        listener.onMessage(record, ack); // 首次：接收 + 同步
        listener.onMessage(record, ack); // 同 offset 重投：幂等重放（首次结果重放，不重复写）

        verify(ack, times(2)).acknowledge();

        String idemKey = "KAFKA|" + TOPIC + "|0|" + offset;
        assertThat(jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM ingest_request WHERE idempotency_key = ?", Integer.class, idemKey))
                .isEqualTo(1);
        assertThat(jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM interface_line WHERE interface_code = ? AND source_record_key = ?",
                Integer.class, iface, bizNo + "|2026-11-01"))
                .isEqualTo(1);
        assertThat(jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM target_record WHERE source_record_key = ?", Integer.class,
                bizNo + "|2026-11-01"))
                .isEqualTo(1);
        // 请求终态保持首次结果（重放不改变状态、不重复同步）
        assertThat(jdbcTemplate.queryForObject(
                "SELECT status FROM ingest_request WHERE idempotency_key = ?", String.class, idemKey))
                .isEqualTo("SYNCED");
    }

    // ===== 无效消息：业务拒绝 ack 不留痕 =====

    @Test
    void 无效消息_非JSON与缺信封_业务拒绝ack不留痕() {
        long requestBefore = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM ingest_request", Long.class);
        Acknowledgment ack = mock(Acknowledgment.class);

        // 非合法 JSON：无法归属接口，payload 为 JSONB 无法落痕
        listener.onMessage(new ConsumerRecord<>(TOPIC, 0, syntheticOffset(), "k", "not-a-json{"), ack);
        // 缺 interfaceCode 信封：无法归属接口
        listener.onMessage(new ConsumerRecord<>(TOPIC, 0, syntheticOffset(), "k",
                "{\"sourceSystem\":\"PAYMENT\",\"records\":[]}"), ack);
        // 缺 sourceSystem 信封：receive 前置拒收（缺失时无法落痕）
        listener.onMessage(new ConsumerRecord<>(TOPIC, 0, syntheticOffset(), "k",
                "{\"interfaceCode\":\"" + IFACES.get(5) + "\",\"records\":[]}"), ack);

        verify(ack, times(3)).acknowledge();
        // 不写接入事实（请求/头/行均无）、不进入目标层；毒丸防护 ack 不重投
        assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM ingest_request", Long.class))
                .isEqualTo(requestBefore);
    }

    // ===== 行验证失败：REJECTED 留痕 + 错误定位 =====

    @Test
    void 行验证失败_REJECTED留痕_错误定位到记录和字段() throws Exception {
        String iface = IFACES.get(2);
        ensurePublishedInterface(iface);
        // 不建数据规则：验证失败整批不进入目标层

        // 缺 headerOrg（头必输）+ 金额精度超限（3 位小数 > 2）+ 币种不在值集，一次性完整明细
        String message = """
                {"sourceSystem":"PAYMENT","interfaceCode":"%s","records":[
                {"bizNo":"%s","transDate":"2026-11-01","amount":"1.999","currency":"EUR"}]}"""
                .formatted(iface, "PAY" + uuid());
        kafkaTemplate.send(TOPIC, message).get();

        Long batchId = awaitKafkaBatchId(extractFirstBizNo(message));
        Map<String, Object> request = jdbcTemplate.queryForMap(
                "SELECT status, error_message FROM ingest_request WHERE id = ?", batchId);
        assertThat(request.get("status")).isEqualTo("REJECTED");
        assertThat((String) request.get("error_message")).contains("验证拒绝 1 行");

        // 头 REJECTED + error_details（recordIndex=0、fieldPath=header.headerOrg）
        Map<String, Object> header = jdbcTemplate.queryForMap(
                "SELECT status, error_details::text AS details FROM interface_header WHERE request_id = ?", batchId);
        assertThat(header.get("status")).isEqualTo("REJECTED");
        assertThat((String) header.get("details"))
                .contains("REQUIRED").contains("header.headerOrg").contains("\"recordIndex\": 0");

        // 行 REJECTED 留痕（占位键）+ 错误定位到记录和字段（records[0].amount / records[0].currency）
        Map<String, Object> line = jdbcTemplate.queryForMap(
                "SELECT l.status, l.error_details::text AS details, l.source_record_key FROM interface_line l "
                        + "JOIN interface_header h ON h.id = l.header_id WHERE h.request_id = ?", batchId);
        assertThat(line.get("status")).isEqualTo("REJECTED");
        assertThat((String) line.get("details"))
                .contains("PRECISION_EXCEEDED").contains("records[0].amount")
                .contains("VALUE_NOT_IN_SET").contains("records[0].currency");
        assertThat((String) line.get("source_record_key")).isEqualTo("INVALID|" + batchId + "|1");

        // 整批无有效行：不进入目标层
        Integer targetCount = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM target_record tr JOIN interface_line l ON l.id = tr.source_line_id "
                        + "JOIN interface_header h ON h.id = l.header_id WHERE h.request_id = ?",
                Integer.class, batchId);
        assertThat(targetCount).isZero();
    }

    // ===== 消费失败重试：sync 系统异常不 ack → 重投后成功 =====

    @Test
    void 消费失败重试_sync异常不ack_重投后成功且不重复写() throws Exception {
        String iface = IFACES.get(3);
        ensurePublishedInterface(iface);
        Long ruleId = createRule(iface);
        addStandardFields(ruleId);
        publishRule(ruleId);

        String bizNo = "PAY" + uuid();
        String message = envelope(iface, bizNo, "2026-11-01", "66.00", "CNY");
        // 首次同步抛系统异常（非业务异常）→ Listener 不 ack 抛出 → 容器重投同 offset →
        // receive 幂等重放（首次 VALIDATED 未同步完）→ syncBatch 续跑成功
        clearInvocations(spyTargetSyncService);
        doThrow(new IllegalStateException("模拟同步系统异常")).doCallRealMethod()
                .when(spyTargetSyncService).syncBatch(any());
        Long batchId;
        try {
            kafkaTemplate.send(TOPIC, message).get();
            batchId = awaitKafkaBatchId(bizNo);
            awaitRequestStatus(batchId, "SYNCED");
            verify(spyTargetSyncService, atLeast(2)).syncBatch(any());
        } finally {
            reset(spyTargetSyncService); // 清桩恢复真实行为，避免影响后续用例
        }

        // 重投后成功且不重复写：恰一笔请求/一行/一目标
        assertThat(jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM interface_line l JOIN interface_header h ON h.id = l.header_id "
                        + "WHERE h.request_id = ?",
                Integer.class, batchId))
                .isEqualTo(1);
        assertThat(jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM target_record WHERE source_record_key = ?", Integer.class,
                bizNo + "|2026-11-01"))
                .isEqualTo(1);
        Map<String, Object> payOrder = jdbcTemplate.queryForMap(
                "SELECT po.amount FROM tgt_pay_order po JOIN target_record tr ON tr.id = po.target_id "
                        + "WHERE tr.source_record_key = ?", bizNo + "|2026-11-01");
        assertThat((BigDecimal) payOrder.get("amount")).isEqualByComparingTo("66.00");
    }

    // ===== 与 HTTPS 同业务键竞争：两通道结果一致 + 幂等键空间隔离 =====

    @Test
    void 与HTTPS同业务键竞争_两通道结果一致_幂等键空间隔离() throws Exception {
        String iface = IFACES.get(4);
        ensurePublishedInterface(iface);
        Long ruleId = createRule(iface);
        addStandardFields(ruleId);
        publishRule(ruleId);

        String bizNo = "PAY" + uuid();
        // HTTPS 先入（HMAC 全链路 → 接收 → 同步 → 目标 NEW）
        String httpsBody = httpsBody(bizNo, "2026-11-01", "100.00", "CNY");
        String httpsIdemKey = "it-" + UUID.randomUUID();
        mvc.perform(signedPost(iface, httpsBody, httpsIdemKey))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.syncStatus").value("SYNCED"));

        // Kafka 同业务键（同唯一键组合 bizNo|transDate）再投：行 DUPLICATE 不入库、不重复写目标
        String message = envelope(iface, bizNo, "2026-11-01", "100.00", "CNY");
        kafkaTemplate.send(TOPIC, message).get();
        Long kafkaBatchId = awaitKafkaBatchId(bizNo);

        // 两通道接入事实各自独立（HTTPS Idempotency-Key 原文 vs KAFKA| 合成键）
        Map<String, Object> kafkaRequest = jdbcTemplate.queryForMap(
                "SELECT status, error_message, idempotency_key, kafka_topic FROM ingest_request WHERE id = ?",
                kafkaBatchId);
        assertThat(kafkaRequest.get("status")).isEqualTo("VALIDATED");
        assertThat((String) kafkaRequest.get("error_message")).contains("重复未入库").contains("业务键已存在 1");
        assertThat((String) kafkaRequest.get("idempotency_key")).startsWith("KAFKA|");
        assertThat(kafkaRequest.get("kafka_topic")).isEqualTo(TOPIC);

        // 两通道结果一致：同业务唯一键组合值；业务行与目标各仅一笔（HTTPS 首投所有，Kafka 未覆盖）
        assertThat(jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM interface_line WHERE interface_code = ? AND source_record_key = ?",
                Integer.class, iface, bizNo + "|2026-11-01"))
                .isEqualTo(1);
        Map<String, Object> target = jdbcTemplate.queryForMap(
                "SELECT source_payload_hash, source_version, accounting_status FROM target_record "
                        + "WHERE source_record_key = ?", bizNo + "|2026-11-01");
        // 目标事实归属 HTTPS 首投（source_payload_hash = HTTPS 请求体原始字节哈希，Kafka 重投未覆盖）
        assertThat((String) target.get("source_payload_hash"))
                .isEqualTo(HmacSignatureService.sha256Hex(httpsBody.getBytes(StandardCharsets.UTF_8)));
        assertThat(((Number) target.get("source_version")).intValue()).isEqualTo(1);
        assertThat(target.get("accounting_status")).isEqualTo("NEW");
        assertThat(jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM ingest_request WHERE idempotency_key = ?", Integer.class, httpsIdemKey))
                .isEqualTo(1);
    }

    // ===== 仅已发布接口可接收 =====

    @Test
    void 未发布接口消息拒收_不进接入事实与目标层() {
        String draftIface = "ITK" + UUID.randomUUID().toString().replace("-", "").substring(0, 12).toUpperCase();
        createDraftInterface(draftIface); // DRAFT 不发布
        Acknowledgment ack = mock(Acknowledgment.class);

        listener.onMessage(new ConsumerRecord<>(TOPIC, 0, syntheticOffset(), "k",
                envelope(draftIface, "PAY" + uuid(), "2026-11-01", "10.00", "CNY")), ack);

        verify(ack).acknowledge(); // 业务拒绝（仅已发布接口可接收），毒丸防护 ack
        assertThat(jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM ingest_request WHERE interface_code = ?", Integer.class, draftIface))
                .isZero();
    }

    // ===== 测试辅助 =====

    /**
     * 轮询探针（真 broker 异步消费 + 两段事务：接收与同步分属不同事务），探针非 null 即成功，
     * 20s 超时终止（超时即管线断裂，测试失败）。
     */
    private static <T> T await(String 描述, Supplier<T> probe) {
        long deadline = System.currentTimeMillis() + 20_000;
        RuntimeException last = null;
        while (System.currentTimeMillis() < deadline) {
            try {
                T value = probe.get();
                if (value != null) {
                    return value;
                }
            } catch (RuntimeException e) {
                last = e;
            }
            try {
                Thread.sleep(200);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException("轮询等待被中断", e);
            }
        }
        throw new IllegalStateException("等待超时：" + 描述, last);
    }

    /** 轮询等待 Kafka 批次落库（按随机 bizNo 定位，kafka_topic 过滤掉 HTTPS 请求事实），返回批次 ID */
    private Long awaitKafkaBatchId(String bizNo) {
        return await("Kafka 消息落库 ingest_request（bizNo=" + bizNo + "）", () -> jdbcTemplate.query(
                        "SELECT id FROM ingest_request WHERE kafka_topic = ? AND payload::text LIKE ?",
                        (rs, i) -> rs.getLong(1), TOPIC, "%" + bizNo + "%")
                .stream().findFirst().orElse(null));
    }

    /** 轮询等待请求终态（接收 VALIDATED → 同步 SYNCED 为两段事务） */
    private void awaitRequestStatus(Long batchId, String expectedStatus) {
        await("请求状态 " + expectedStatus + "（batchId=" + batchId + "）", () -> {
            String status = jdbcTemplate.queryForObject(
                    "SELECT status FROM ingest_request WHERE id = ?", String.class, batchId);
            return expectedStatus.equals(status) ? status : null;
        });
    }

    /** 信封消息（与 HTTPS 请求体同构，多 interfaceCode 信封字段；单记录） */
    private static String envelope(String iface, String bizNo, String transDate, String amount, String currency) {
        return """
                {"sourceSystem":"PAYMENT","interfaceCode":"%s","header":{"headerOrg":"ORG01"},"records":[
                {"bizNo":"%s","transDate":"%s","amount":"%s","currency":"%s"}]}"""
                .formatted(iface, bizNo, transDate, amount, currency);
    }

    /** HTTPS 请求体（无 interfaceCode 信封字段——接口码在 URL 路径） */
    private static String httpsBody(String bizNo, String transDate, String amount, String currency) {
        return """
                {"sourceSystem":"PAYMENT","header":{"headerOrg":"ORG01"},"records":[
                {"bizNo":"%s","transDate":"%s","amount":"%s","currency":"%s"}]}"""
                .formatted(bizNo, transDate, amount, currency);
    }

    /** 行验证失败用例的报文 bizNo（占位断言定位用） */
    private static String extractFirstBizNo(String message) {
        // 报文形如 {"bizNo":"PAYxxx",...}：取 bizNo 值
        int start = message.indexOf("\"bizNo\":\"") + "\"bizNo\":\"".length();
        return message.substring(start, message.indexOf('"', start));
    }

    /** 幂等创建接口并发布：headerOrg(HEADER) + bizNo(唯一1)/transDate(唯一2)/amount(DECIMAL 2)/currency(值集) */
    private void ensurePublishedInterface(String code) {
        List<Long> existing = jdbcTemplate.query(
                "SELECT id FROM interface_def WHERE code = ?", (rs, i) -> rs.getLong(1), code);
        if (!existing.isEmpty()) {
            // 自愈：此前运行遗留的 DRAFT 接口补发布
            if ("DRAFT".equals(jdbcTemplate.queryForObject(
                    "SELECT status FROM interface_def WHERE id = ?", String.class, existing.get(0)))) {
                interfaceReleaseService.publish(existing.get(0), "tester");
            }
            return;
        }
        Long id = interfaceDefService.create(new InterfaceDefCreateRequest(
                code, "Kafka 统一管线测试接口", null, "it-" + UUID.randomUUID())).id();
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
        // 发布接口（FROZEN 才可接收，UpstreamRecordService 接收前置状态检查）
        interfaceReleaseService.publish(id, "tester");
    }

    /** 创建 DRAFT 接口（不发布）：仅已发布接口可接收的拒收用例 */
    private void createDraftInterface(String code) {
        Long id = interfaceDefService.create(new InterfaceDefCreateRequest(
                code, "Kafka 拒收测试接口", null, "it-" + UUID.randomUUID())).id();
        interfaceDefService.addField(id, new InterfaceFieldDefCreateRequest(
                "bizNo", "业务单号", "LINE", "CHAR", true, 64, null, null, true, 1, 10, requestId()));
    }

    /** 创建数据规则（随机编码，绑定接口与 PAY_ORDER 目标表） */
    private Long createRule(String iface) {
        Long interfaceId = jdbcTemplate.queryForObject(
                "SELECT id FROM interface_def WHERE code = ?", Long.class, iface);
        return dataRuleService.create(new DataRuleCreateRequest(
                "ITKD" + UUID.randomUUID().toString().replace("-", "").substring(0, 13).toUpperCase(),
                "Kafka 统一管线测试规则", null, interfaceId, "PAY_ORDER", null, false, requestId())).id();
    }

    /** 标准四必输字段行（biz_no/trans_date/amount 直传 + accounting_date 常量） */
    private void addStandardFields(Long ruleId) {
        addField(ruleId, "biz_no", "SOURCE_FIELD", "bizNo", null, null, "+1", false);
        addField(ruleId, "trans_date", "SOURCE_FIELD", "transDate", null, null, "+1", false);
        addField(ruleId, "amount", "SOURCE_FIELD", "amount", null, null, "+1", false);
        addField(ruleId, "accounting_date", "CONSTANT", null, "2026-01-31", null, "+1", false);
    }

    private void addField(Long ruleId, String targetField, String sourceType, String sourceFieldCode,
                          String constantValue, Long mappingDefId, String symbol, boolean updateFlag) {
        dataRuleService.addField(ruleId, new DataRuleFieldCreateRequest(
                targetField, sourceType, sourceFieldCode, constantValue, mappingDefId,
                symbol, updateFlag, 60, requestId()));
    }

    /** 发布数据规则（DRAFT→FROZEN，写 rule_release 快照） */
    private void publishRule(Long ruleId) {
        dataRuleReleaseService.publish(ruleId, "tester");
    }

    private Map<String, Object> targetByBatchAndLineNo(Long batchId, int lineNo) {
        return jdbcTemplate.queryForMap(
                "SELECT * FROM target_record WHERE source_line_id = (SELECT l.id FROM interface_line l "
                        + "JOIN interface_header h ON h.id = l.header_id "
                        + "WHERE h.request_id = ? AND l.line_no = ?)", batchId, lineNo);
    }

    /** 组装 HMAC 签名请求（HTTPS 竞争用例，随机 nonce 与幂等键） */
    private MockHttpServletRequestBuilder signedPost(String interfaceCode, String body, String idempotencyKey) {
        String ts = String.valueOf(Instant.now().getEpochSecond());
        String nonce = UUID.randomUUID().toString();
        String sig = HmacSignatureService.sign(SECRET, CLIENT_ID, ts, nonce, "POST",
                "/api/v1/ingestion/" + interfaceCode + "/records",
                HmacSignatureService.sha256Hex(body.getBytes(StandardCharsets.UTF_8)));
        return post("/api/v1/ingestion/" + interfaceCode + "/records")
                .contentType(MediaType.APPLICATION_JSON)
                .header("X-Client-Id", CLIENT_ID)
                .header("X-Timestamp", ts)
                .header("X-Nonce", nonce)
                .header("X-Signature", sig)
                .header("Idempotency-Key", idempotencyKey)
                .content(body);
    }

    private static long syntheticOffset() {
        return SYNTHETIC_OFFSET_BASE + Math.abs(UUID.randomUUID().getLeastSignificantBits());
    }

    private static String requestId() {
        return "it-" + UUID.randomUUID();
    }

    private static String uuid() {
        return UUID.randomUUID().toString().replace("-", "").substring(0, 12);
    }
}
