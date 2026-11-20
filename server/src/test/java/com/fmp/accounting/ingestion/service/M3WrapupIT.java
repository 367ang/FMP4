package com.fmp.accounting.ingestion.service;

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
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.support.Acknowledgment;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

/**
 * M3 收口补缺集成测试（P3-12 / issue #16，直连本地真实 PG + Redis；Kafka 通道经监听器直连）。
 *
 * <p>运行模式：本机无 docker，直连本地 PG（环境变量 DB_URL 指向独立库），
 * 通过环境变量 {@code M3_WRAPUP_IT_LOCAL=true} 启用。
 *
 * <p>定位（聚合补缺，不重复造用例）：五类异常 × HTTPS/Kafka 两通道与并发四场景的既有
 * IT 覆盖盘点见 {@code docs/plan/p3-data-engine/M3-验收报告.md} 覆盖矩阵——矩阵映射后
 * 仅两格无既有自动化用例，本类只补这两个真缺口，每个用例标注对应矩阵行：
 *
 * <ol>
 * <li>矩阵行「部分失败 × Kafka（多行语义）」：既有 KafkaPipelineIT 行验证失败用例为单行
 *     消息；本用例补多行消息中部分行 REJECTED 留痕、有效行 SYNCED 进入目标层的组合行为。</li>
 * <li>矩阵行「历史日期 × Kafka」：历史补推归期（报文显式 accounting_date 归期，非服务器
 *     当日）既有用例均为 HTTPS 通道（IngestionImportViewIT）；本用例补 Kafka 通道同管线
 *     归期语义 + 同业务键重复消息不重复目标事实。</li>
 * </ol>
 *
 * <p>超时类矩阵行按概要设计 §13.3 原始口径（「超时可中断重跑且不重复入账」）由既有
 * job 框架测试覆盖（BatchJobInterruptRerunTest 超时 INTERRUPTED + 重跑不重复、
 * IngestionJobRerunIT 重跑不重复入账），无需新增用例。
 *
 * <p>数据隔离：测试 topic/消费组/接口与规则编码均随机（不污染 fmp.ingestion.pay-order
 * 演示 topic）；直连监听器调用的合成 offset 用高位基数与真实 broker offset 空间隔离；
 * 业务键随机。
 */
@SpringBootTest
@Tag(TestTags.LOCAL)
@EnabledIf(value = "com.fmp.accounting.ingestion.service.M3WrapupIT#isLocalItEnabled",
        disabledReason = "未设置 M3_WRAPUP_IT_LOCAL=true，跳过 M3 收口补缺集成测试")
class M3WrapupIT {

    /** 随机测试 topic 与随机消费组（监听容器只消费本 run 的隔离 topic） */
    private static final String TOPIC = "it.kafka." + UUID.randomUUID().toString().replace("-", "");
    private static final String GROUP = "it-m3-wrapup-" + UUID.randomUUID().toString().replace("-", "");

    /** 接口编码池（类加载期随机，用例按下标独占） */
    private static final List<String> IFACES = IntStream.range(0, 2)
            .mapToObj(i -> "ITW" + UUID.randomUUID().toString().replace("-", "").substring(0, 12).toUpperCase())
            .toList();
    private static final String VALUE_SET_CODE =
            "ITV" + UUID.randomUUID().toString().replace("-", "").substring(0, 13).toUpperCase();

    /** 历史归期报文会计日期（历史期间，远早于测试执行日） */
    private static final String HISTORY_DATE = "2026-01-15";

    /** 直连监听器调用的合成 offset 基数（与真实 broker offset 空间隔离，同幂等键空间不冲突） */
    private static final long SYNTHETIC_OFFSET_BASE = 2_000_000_000L;

    static boolean isLocalItEnabled() {
        return "true".equalsIgnoreCase(System.getenv("M3_WRAPUP_IT_LOCAL"));
    }

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry r) {
        TestDb.apply(r);
        r.add("spring.data.redis.host", () -> "127.0.0.1");
        r.add("spring.data.redis.port", () -> "6379");
        // 随机测试 topic 与消费组：监听器容器只消费本 run 的隔离 topic
        r.add("fmp.ingestion.kafka.topic", () -> TOPIC);
        r.add("fmp.ingestion.kafka.group", () -> GROUP);
    }

    @Autowired
    private UpstreamRecordListener listener;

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
        valueSetMapper.insert(new ValueSet(null, VALUE_SET_CODE, "M3 收口测试币种值集", null, "FREE",
                LocalDate.of(2026, 1, 1), null, null, null, null, null));
        Long valueSetId = valueSetMapper.selectByCode(VALUE_SET_CODE).orElseThrow().id();
        valueSetItemMapper.insert(new ValueSetItem(null, valueSetId, "CNY", "人民币", 1, true,
                LocalDate.of(2026, 1, 1), null, null, null, null));
    }

    // ===== 矩阵行「部分失败 × Kafka（多行语义）」 =====

    @Test
    void kafka多行消息部分失败_无效行REJECTED留痕_有效行SYNCED进入目标层() {
        String iface = IFACES.get(0);
        ensurePublishedInterface(iface);
        Long ruleId = createRule(iface);
        addAccountingDateFields(ruleId);
        publishRule(ruleId);

        String validBizNo = "PAY" + uuid();
        // 行 1 金额精度超限（3 位小数 > 2）REJECTED；行 2 合规 VALIDATED→SYNCED——多行部分失败
        String message = """
                {"sourceSystem":"PAYMENT","interfaceCode":"%s","header":{"headerOrg":"ORG01"},"records":[
                {"bizNo":"%s","transDate":"2026-11-01","accountingDate":"2026-01-31","amount":"1.999","currency":"CNY"},
                {"bizNo":"%s","transDate":"2026-11-02","accountingDate":"2026-01-31","amount":"100.00","currency":"CNY"}]}"""
                .formatted(iface, "PAY" + uuid(), validBizNo);
        Acknowledgment ack = mock(Acknowledgment.class);
        listener.onMessage(new ConsumerRecord<>(TOPIC, 0, syntheticOffset(), "k", message), ack);
        verify(ack).acknowledge(); // 行级隔离：无效行留痕不阻塞有效行，消息正常 ack 不重投

        Long batchId = jdbcTemplate.queryForObject(
                "SELECT id FROM ingest_request WHERE kafka_topic = ? AND payload::text LIKE ?",
                Long.class, TOPIC, "%" + validBizNo + "%");
        Map<String, Object> request = jdbcTemplate.queryForMap(
                "SELECT status, error_message FROM ingest_request WHERE id = ?", batchId);
        // 部分失败不整批拒绝：存在有效行 → 请求终态 SYNCED（有效行同步完成后）+ 拒绝行数摘要
        assertThat(request.get("status")).isEqualTo("SYNCED");
        assertThat((String) request.get("error_message")).contains("验证拒绝 1 行");

        // 无效行 REJECTED 留痕（占位键不与有效行冲突）+ 错误定位到记录和字段
        Map<String, Object> rejectedLine = jdbcTemplate.queryForMap(
                "SELECT l.status, l.source_record_key, l.error_details::text AS details FROM interface_line l "
                        + "JOIN interface_header h ON h.id = l.header_id WHERE h.request_id = ? AND l.line_no = 1",
                batchId);
        assertThat(rejectedLine.get("status")).isEqualTo("REJECTED");
        assertThat((String) rejectedLine.get("source_record_key")).isEqualTo("INVALID|" + batchId + "|1");
        assertThat((String) rejectedLine.get("details"))
                .contains("PRECISION_EXCEEDED").contains("records[0].amount");

        // 有效行 SYNCED 且目标层恰一条（无效行不进目标层）
        assertThat(lineStatus(batchId, 2)).isEqualTo("SYNCED");
        Integer targetCount = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM target_record WHERE source_record_key = ?",
                Integer.class, validBizNo + "|2026-11-02");
        assertThat(targetCount).isEqualTo(1);
        Map<String, Object> payOrder = jdbcTemplate.queryForMap(
                "SELECT po.amount FROM tgt_pay_order po JOIN target_record tr ON tr.id = po.target_id "
                        + "WHERE tr.source_record_key = ?", validBizNo + "|2026-11-02");
        assertThat((BigDecimal) payOrder.get("amount")).isEqualByComparingTo("100.00");
    }

    // ===== 矩阵行「历史日期 × Kafka」 =====

    @Test
    void kafka历史日期消息按报文归期_目标落历史会计期间_同业务键重复消息不重复() {
        String iface = IFACES.get(1);
        ensurePublishedInterface(iface);
        Long ruleId = createRule(iface);
        addAccountingDateFields(ruleId);
        publishRule(ruleId);

        String bizNo = "PAY" + uuid();
        // 报文显式携带历史会计日期（accountingDate 经数据规则 SOURCE_FIELD 传递），交易日期同为历史
        String message = """
                {"sourceSystem":"PAYMENT","interfaceCode":"%s","header":{"headerOrg":"ORG01"},"records":[
                {"bizNo":"%s","transDate":"%s","accountingDate":"%s","amount":"300.00","currency":"CNY"}]}"""
                .formatted(iface, bizNo, HISTORY_DATE, HISTORY_DATE);
        Acknowledgment ack = mock(Acknowledgment.class);
        listener.onMessage(new ConsumerRecord<>(TOPIC, 0, syntheticOffset(), "k", message), ack);
        verify(ack).acknowledge();

        Long batchId = jdbcTemplate.queryForObject(
                "SELECT id FROM ingest_request WHERE kafka_topic = ? AND payload::text LIKE ?",
                Long.class, TOPIC, "%" + bizNo + "%");
        assertThat(jdbcTemplate.queryForObject(
                "SELECT status FROM ingest_request WHERE id = ?", String.class, batchId)).isEqualTo("SYNCED");

        // 归期 = 报文显式 accounting_date（历史期间），不以服务器当前日期替代；交易日期保留原值
        Map<String, Object> target = jdbcTemplate.queryForMap(
                "SELECT accounting_date, accounting_status, source_version, id FROM target_record "
                        + "WHERE source_record_key = ?", bizNo + "|" + HISTORY_DATE);
        assertThat(target.get("accounting_date")).isEqualTo(java.sql.Date.valueOf(HISTORY_DATE));
        assertThat(target.get("accounting_status")).isEqualTo("NEW");
        assertThat(((Number) target.get("source_version")).intValue()).isEqualTo(1);
        Map<String, Object> payOrder = jdbcTemplate.queryForMap(
                "SELECT trans_date FROM tgt_pay_order WHERE target_id = ?", target.get("id"));
        assertThat(payOrder.get("trans_date")).isEqualTo(java.sql.Date.valueOf(HISTORY_DATE));
        // 处理历史仅首次 INSERT 一行
        assertThat(jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM target_record_history WHERE target_record_id = ?",
                Integer.class, target.get("id"))).isEqualTo(1);

        // 同业务键同报文重复消息（新 offset = 新请求）：DUPLICATE 不入库、不覆盖历史归期事实
        listener.onMessage(new ConsumerRecord<>(TOPIC, 0, syntheticOffset(), "k", message),
                mock(Acknowledgment.class));
        Long replayBatchId = jdbcTemplate.queryForObject(
                "SELECT id FROM ingest_request WHERE kafka_topic = ? AND payload::text LIKE ? "
                        + "ORDER BY id DESC LIMIT 1",
                Long.class, TOPIC, "%" + bizNo + "%");
        assertThat(replayBatchId).isNotEqualTo(batchId);
        // 请求级摘要口径 = buildSummary（行数统计；行级「同哈希重推」message 仅经响应/批次查询透出）
        Map<String, Object> replay = jdbcTemplate.queryForMap(
                "SELECT status, error_message FROM ingest_request WHERE id = ?", replayBatchId);
        assertThat(replay.get("status")).isEqualTo("VALIDATED");
        assertThat((String) replay.get("error_message")).contains("重复未入库").contains("业务键已存在 1");
        assertThat(jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM interface_line l JOIN interface_header h ON h.id = l.header_id "
                        + "WHERE h.request_id = ?", Integer.class, replayBatchId)).isZero();
        // 目标事实不重复不覆盖：唯一记录、版本不变、历史仅 1 行
        assertThat(jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM target_record WHERE source_record_key = ?",
                Integer.class, bizNo + "|" + HISTORY_DATE)).isEqualTo(1);
        assertThat(jdbcTemplate.queryForObject(
                "SELECT source_version FROM target_record WHERE id = ?", Integer.class, target.get("id")))
                .isEqualTo(1);
        assertThat(jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM target_record_history WHERE target_record_id = ?",
                Integer.class, target.get("id"))).isEqualTo(1);
    }

    // ===== 测试辅助 =====

    /** 幂等创建接口并发布：headerOrg(HEADER) + bizNo(唯一1)/transDate(唯一2)/amount/currency(值集)/accountingDate */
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
                code, "M3 收口测试接口", null, "it-" + UUID.randomUUID())).id();
        interfaceDefService.addField(id, new InterfaceFieldDefCreateRequest(
                "headerOrg", "头组织", "HEADER", "CHAR", true, 16, null, null, false, null, 5, requestId()));
        interfaceDefService.addField(id, new InterfaceFieldDefCreateRequest(
                "bizNo", "业务单号", "LINE", "CHAR", true, 64, null, null, true, 1, 10, requestId()));
        interfaceDefService.addField(id, new InterfaceFieldDefCreateRequest(
                "transDate", "交易日期", "LINE", "DATE", true, null, null, null, true, 2, 20, requestId()));
        interfaceDefService.addField(id, new InterfaceFieldDefCreateRequest(
                "accountingDate", "会计日期", "LINE", "DATE", true, null, null, null, false, null, 30, requestId()));
        interfaceDefService.addField(id, new InterfaceFieldDefCreateRequest(
                "amount", "金额", "LINE", "DECIMAL", true, null, 2, null, false, null, 40, requestId()));
        interfaceDefService.addField(id, new InterfaceFieldDefCreateRequest(
                "currency", "币种", "LINE", "CHAR", true, 8, null, VALUE_SET_CODE, false, null, 50, requestId()));
        // 发布接口（FROZEN 才可接收，UpstreamRecordService 接收前置状态检查）
        interfaceReleaseService.publish(id, "tester");
    }

    /** 创建数据规则（随机编码，绑定接口与 PAY_ORDER 目标表） */
    private Long createRule(String iface) {
        Long interfaceId = jdbcTemplate.queryForObject(
                "SELECT id FROM interface_def WHERE code = ?", Long.class, iface);
        return dataRuleService.create(new DataRuleCreateRequest(
                "ITWD" + UUID.randomUUID().toString().replace("-", "").substring(0, 13).toUpperCase(),
                "M3 收口测试规则", null, interfaceId, "PAY_ORDER", null, false, requestId())).id();
    }

    /** 五字段直传（biz_no/trans_date/amount/currency + accounting_date ← 报文显式 accountingDate） */
    private void addAccountingDateFields(Long ruleId) {
        addField(ruleId, "biz_no", "SOURCE_FIELD", "bizNo", null, "+1");
        addField(ruleId, "trans_date", "SOURCE_FIELD", "transDate", null, "+1");
        addField(ruleId, "accounting_date", "SOURCE_FIELD", "accountingDate", null, "+1");
        addField(ruleId, "amount", "SOURCE_FIELD", "amount", null, "+1");
        addField(ruleId, "currency", "SOURCE_FIELD", "currency", null, "+1");
    }

    private void addField(Long ruleId, String targetField, String sourceType, String sourceFieldCode,
                          String constantValue, String symbol) {
        dataRuleService.addField(ruleId, new DataRuleFieldCreateRequest(
                targetField, sourceType, sourceFieldCode, constantValue, null,
                symbol, false, 60, requestId()));
    }

    /** 发布数据规则（DRAFT→FROZEN，写 rule_release 快照） */
    private void publishRule(Long ruleId) {
        dataRuleReleaseService.publish(ruleId, "tester");
    }

    private String lineStatus(Long batchId, int lineNo) {
        return jdbcTemplate.queryForObject(
                "SELECT l.status FROM interface_line l JOIN interface_header h ON h.id = l.header_id "
                        + "WHERE h.request_id = ? AND l.line_no = ?", String.class, batchId, lineNo);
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
