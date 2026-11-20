package com.fmp.accounting.ingestion.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fmp.accounting.iam.service.HmacSignatureService;
import com.fmp.accounting.ingestion.api.DataRuleCreateRequest;
import com.fmp.accounting.ingestion.api.DataRuleFieldCreateRequest;
import com.fmp.accounting.ingestion.api.InterfaceDefCreateRequest;
import com.fmp.accounting.ingestion.api.InterfaceFieldDefCreateRequest;
import com.fmp.accounting.ingestion.service.InterfaceDefService;
import com.fmp.accounting.ingestion.service.InterfaceReleaseService;
import com.fmp.accounting.masterdata.domain.ValueSet;
import com.fmp.accounting.masterdata.domain.ValueSetItem;
import com.fmp.accounting.masterdata.infra.ValueSetItemMapper;
import com.fmp.accounting.masterdata.infra.ValueSetMapper;
import com.fmp.accounting.rule.domain.FilterCondition;
import com.fmp.accounting.rule.domain.FilterGroup;
import com.fmp.accounting.rule.domain.MappingDef;
import com.fmp.accounting.rule.domain.MappingItem;
import com.fmp.accounting.rule.infra.FilterConditionMapper;
import com.fmp.accounting.rule.infra.FilterGroupMapper;
import com.fmp.accounting.rule.infra.MappingDefMapper;
import com.fmp.accounting.rule.infra.MappingItemMapper;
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

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 数据规则执行 → 目标层同步集成测试（P3-07 / issue #11，直连本地真实 PG + Redis）。
 *
 * <p>运行模式：本机无 docker，直连本地 PG（环境变量 DB_URL 指向独立库），
 * 通过环境变量 {@code TARGET_SYNC_IT_LOCAL=true} 启用。
 *
 * <p>全链路：HMAC 签名接收（真实过滤器链 + Idempotency-Key 幂等）→ 行级隔离验证 →
 * 接收事务提交后同请求线程按已发布数据规则快照执行同步批 → 响应 syncStatus 摘要 →
 * 目标层落库断言（target_record + tgt_pay_order 同事务、可追溯、NUMERIC(28,2)）。
 *
 * <p>覆盖：直传/常量/映射（含值集）、符号 -1 取反、筛选门控（命中/跳过）、多规则
 * （互斥筛选各写各的/同键第二规则 DUPLICATE）、插入防重（重复推送不重复入库）、
 * update_existing=true 的 NEW 更新与非 NEW 拒绝、单行失败隔离（其他行不受影响）、
 * 映射未命中 SYNC_FAILED、版本固定（解冻改草稿不影响已发布快照执行）、
 * 幂等重放跳过重复同步。
 *
 * <p>数据隔离：接口编码用类加载期生成的随机池（HMAC 允许列表静态注册）、规则/值集/条件组
 * 编码与幂等键均随机，多次执行互不影响。
 */
@SpringBootTest
@AutoConfigureMockMvc
@Tag(TestTags.LOCAL)
@EnabledIf(value = "com.fmp.accounting.ingestion.service.TargetSyncServiceIT#isLocalPgEnabled",
        disabledReason = "未设置 TARGET_SYNC_IT_LOCAL=true，跳过目标同步集成测试")
class TargetSyncServiceIT {

    private static final String CLIENT_ID = "it-target-sync-client";
    private static final String SECRET = "it-secret-do-not-log";

    /** 接口编码池（类加载期随机；HMAC 允许列表静态注册，用例按下标独占） */
    private static final List<String> IFACES = IntStream.range(0, 12)
            .mapToObj(i -> "ITS" + UUID.randomUUID().toString().replace("-", "").substring(0, 12).toUpperCase())
            .toList();
    private static final String VALUE_SET_CODE =
            "ITV" + UUID.randomUUID().toString().replace("-", "").substring(0, 13).toUpperCase();

    static boolean isLocalPgEnabled() {
        return "true".equalsIgnoreCase(System.getenv("TARGET_SYNC_IT_LOCAL"));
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
    private InterfaceDefService interfaceDefService;

    @Autowired
    private InterfaceReleaseService interfaceReleaseService;

    @Autowired
    private DataRuleService dataRuleService;

    @Autowired
    private DataRuleReleaseService dataRuleReleaseService;

    @Autowired
    private TargetSyncService targetSyncService;

    @Autowired
    private ValueSetMapper valueSetMapper;

    @Autowired
    private ValueSetItemMapper valueSetItemMapper;

    @Autowired
    private MappingDefMapper mappingDefMapper;

    @Autowired
    private MappingItemMapper mappingItemMapper;

    @Autowired
    private FilterGroupMapper filterGroupMapper;

    @Autowired
    private FilterConditionMapper filterConditionMapper;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @BeforeEach
    void ensureCurrencyValueSet() {
        if (valueSetMapper.selectByCode(VALUE_SET_CODE).isPresent()) {
            return;
        }
        valueSetMapper.insert(new ValueSet(null, VALUE_SET_CODE, "同步测试币种值集", null, "FREE",
                LocalDate.of(2026, 1, 1), null, null, null, null, null));
        Long valueSetId = valueSetMapper.selectByCode(VALUE_SET_CODE).orElseThrow().id();
        valueSetItemMapper.insert(new ValueSetItem(null, valueSetId, "CNY", "人民币", 1, true,
                LocalDate.of(2026, 1, 1), null, null, null, null));
        valueSetItemMapper.insert(new ValueSetItem(null, valueSetId, "USD", "美元", 2, true,
                LocalDate.of(2026, 1, 1), null, null, null, null));
    }

    // ===== 直传/常量/映射 + 可追溯 + 幂等重放 =====

    @Test
    void 全字段直传常量映射同步_目标可追溯_重放跳过重复同步() throws Exception {
        String iface = IFACES.get(0);
        ensureInterface(iface);
        Long ruleId = createRule(iface, false, null);
        addStandardFields(ruleId);
        addField(ruleId, "direction", "CONSTANT", null, "PAY", null, "+1", false);
        addField(ruleId, "currency", "MAPPING", null, null, createCurrencyMapping(), "+1", false);
        publish(ruleId);

        String idemKey = "it-" + UUID.randomUUID();
        String bizNo = "PAY" + uuid();
        String body = body(bizNo, "2026-11-01", "1000.00", "CNY", "123.45");

        mvc.perform(signedPost(iface, body, idemKey))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.status").value("VALIDATED"))
                .andExpect(jsonPath("$.syncStatus").value("SYNCED"))
                .andExpect(jsonPath("$.syncMessage", org.hamcrest.Matchers.containsString("同步完成 1 行")));

        // 目标控制记录：来源完整（source_line_id → interface_line、source_record_key 验证组合值、
        // source_payload_hash 请求哈希）、状态 NEW、source_version 1、batch_id 保持 NULL
        Map<String, Object> target = jdbcTemplate.queryForMap(
                "SELECT * FROM target_record WHERE source_record_key = ?", bizNo + "|2026-11-01");
        assertThat(target.get("target_type")).isEqualTo("PAY_ORDER");
        assertThat(target.get("biz_no")).isEqualTo(bizNo);
        assertThat(target.get("accounting_date")).isEqualTo(java.sql.Date.valueOf("2026-01-31"));
        assertThat(target.get("accounting_status")).isEqualTo("NEW");
        assertThat(((Number) target.get("source_version")).intValue()).isEqualTo(1);
        assertThat(target.get("batch_id")).isNull();
        Long lineId = jdbcTemplate.queryForObject(
                "SELECT l.id FROM interface_line l JOIN interface_header h ON h.id = l.header_id "
                        + "WHERE h.request_id = (SELECT id FROM ingest_request WHERE idempotency_key = ?)",
                Long.class, idemKey);
        assertThat(target.get("source_line_id")).isEqualTo(lineId);
        assertThat(target.get("source_record_key")).isEqualTo(bizNo + "|2026-11-01");
        assertThat(target.get("source_payload_hash")).isEqualTo(HmacSignatureService.sha256Hex(body.getBytes()));

        // 业务扩展：金额 NUMERIC(28,2) BigDecimal 落库、日期、直传方向、映射产出币种（值集标签）
        Map<String, Object> payOrder = jdbcTemplate.queryForMap(
                "SELECT * FROM tgt_pay_order WHERE target_id = ?", target.get("id"));
        assertThat(payOrder.get("amount")).isEqualTo(new BigDecimal("1000.00"));
        assertThat(payOrder.get("trans_date")).isEqualTo(java.sql.Date.valueOf("2026-11-01"));
        assertThat(payOrder.get("direction")).isEqualTo("PAY");
        assertThat(payOrder.get("currency")).isEqualTo("人民币");

        // 行状态 SYNCED + 请求状态 SYNCED（批次查询终态）
        assertThat(lineStatus(batchId(idemKey), 1)).isEqualTo("SYNCED");
        assertThat(requestStatus(batchId(idemKey))).isEqualTo("SYNCED");

        // 幂等重放（同键同报文）：请求已 SYNCED，同步批跳过、不产生重复目标事实
        mvc.perform(signedPost(iface, body, idemKey))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.batchId").value(batchId(idemKey)))
                .andExpect(jsonPath("$.syncStatus").value("SYNCED"))
                .andExpect(jsonPath("$.syncMessage", org.hamcrest.Matchers.containsString("无待同步行")));
        Integer targetCount = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM target_record WHERE source_record_key = ?", Integer.class,
                bizNo + "|2026-11-01");
        assertThat(targetCount).isEqualTo(1);
    }

    // ===== 符号 -1（金额取相反数） =====

    @Test
    void 符号负一金额取相反数_红冲场景() throws Exception {
        String iface = IFACES.get(1);
        ensureInterface(iface);
        Long ruleId = createRule(iface, false, null);
        addStandardFields(ruleId, "-1");
        publish(ruleId);

        String idemKey = "it-" + UUID.randomUUID();
        receive202(iface, body("PAY" + uuid(), "2026-11-02", "100.00", "CNY", "0.00"), idemKey);

        Map<String, Object> payOrder = payOrderByRequest(idemKey);
        assertThat(payOrder.get("amount")).isEqualTo(new BigDecimal("-100.00"));
    }

    // ===== 筛选门控（命中写入/未命中跳过） =====

    @Test
    void 筛选门控命中写入_未命中跳过保持VALIDATED() throws Exception {
        String iface = IFACES.get(2);
        ensureInterface(iface);
        Long ruleId = createRule(iface, false, createFilterGroup("100"));
        addStandardFields(ruleId);
        publish(ruleId);

        String idemKey = "it-" + UUID.randomUUID();
        // 行1 amount=100 命中（GE 包含边界）；行2 amount=50 未命中跳过
        String body = """
                {"sourceSystem":"PAYMENT","header":{"headerOrg":"ORG01"},"records":[
                {"bizNo":"%s","transDate":"2026-11-01","amount":"100.00","currency":"CNY","badAmount":"0.00"},
                {"bizNo":"%s","transDate":"2026-11-01","amount":"50.00","currency":"CNY","badAmount":"0.00"}]}"""
                .formatted("PAY" + uuid(), "PAY" + uuid());
        mvc.perform(signedPost(iface, body, idemKey))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.records[0].status").value("VALIDATED"))
                .andExpect(jsonPath("$.records[1].status").value("VALIDATED"))
                .andExpect(jsonPath("$.syncStatus").value("SYNCED"))
                .andExpect(jsonPath("$.syncMessage", org.hamcrest.Matchers.containsString("1 行无规则写入保持 VALIDATED")));

        Long batchId = batchId(idemKey);
        assertThat(lineStatus(batchId, 1)).isEqualTo("SYNCED");
        assertThat(lineStatus(batchId, 2)).isEqualTo("VALIDATED");
        assertThat(requestStatus(batchId)).isEqualTo("SYNCED");
        // 仅命中行写入目标（按批次统计，避免跨用例键干扰）
        Integer targetCount = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM target_record tr JOIN interface_line l ON l.id = tr.source_line_id "
                        + "JOIN interface_header h ON h.id = l.header_id WHERE h.request_id = ?",
                Integer.class, batchId);
        assertThat(targetCount).isEqualTo(1);
    }

    // ===== 多规则：互斥筛选各写各的 =====

    @Test
    void 多规则互斥筛选各写各的() throws Exception {
        String iface = IFACES.get(3);
        ensureInterface(iface);
        Long ruleBig = createRule(iface, false, createFilterGroup("100"));
        addStandardFields(ruleBig);
        addField(ruleBig, "direction", "CONSTANT", null, "BIG", null, "+1", false);
        publish(ruleBig);
        Long ruleSmall = createRule(iface, false, createFilterGroup("50", true));
        addStandardFields(ruleSmall);
        addField(ruleSmall, "direction", "CONSTANT", null, "SMALL", null, "+1", false);
        publish(ruleSmall);

        String idemKey = "it-" + UUID.randomUUID();
        String body = """
                {"sourceSystem":"PAYMENT","header":{"headerOrg":"ORG01"},"records":[
                {"bizNo":"%s","transDate":"2026-11-01","amount":"200.00","currency":"CNY","badAmount":"0.00"},
                {"bizNo":"%s","transDate":"2026-11-01","amount":"30.00","currency":"CNY","badAmount":"0.00"}]}"""
                .formatted("PAY" + uuid(), "PAY" + uuid());
        mvc.perform(signedPost(iface, body, idemKey))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.syncStatus").value("SYNCED"))
                .andExpect(jsonPath("$.syncMessage", org.hamcrest.Matchers.containsString("同步完成 2 行")));

        Long batchId = batchId(idemKey);
        assertThat(lineStatus(batchId, 1)).isEqualTo("SYNCED");
        assertThat(lineStatus(batchId, 2)).isEqualTo("SYNCED");
        // 各写各的：行1（200 ≥ 100）命中大额规则、行2（30 < 50）命中小额规则
        assertThat(directionByRequestAndLineNo(idemKey, 1)).isEqualTo("BIG");
        assertThat(directionByRequestAndLineNo(idemKey, 2)).isEqualTo("SMALL");
    }

    // ===== 多规则同键：第二规则 DUPLICATE 不覆盖 =====

    @Test
    void 多规则同键第二规则DUPLICATE_行SYNCED含明细() throws Exception {
        String iface = IFACES.get(4);
        ensureInterface(iface);
        // 规则A 无筛选先写入；规则B 无筛选同键后到（id 升序执行）→ DUPLICATE
        Long ruleA = createRule(iface, false, null);
        addStandardFields(ruleA);
        addField(ruleA, "direction", "CONSTANT", null, "FROM_A", null, "+1", false);
        publish(ruleA);
        Long ruleB = createRule(iface, false, null);
        addStandardFields(ruleB);
        addField(ruleB, "direction", "CONSTANT", null, "FROM_B", null, "+1", false);
        publish(ruleB);

        String idemKey = "it-" + UUID.randomUUID();
        mvc.perform(signedPost(iface, body("PAY" + uuid(), "2026-11-01", "10.00", "CNY", "0.00"), idemKey))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.syncStatus").value("SYNCED"))
                .andExpect(jsonPath("$.syncMessage", org.hamcrest.Matchers.containsString("目标已存在 1 规则次")));

        // 规则A 写入生效、规则B 不覆盖（不重复入库）；行 SYNCED（至少一次成功写入）
        assertThat(directionByRequestAndLineNo(idemKey, 1)).isEqualTo("FROM_A");
        Integer targetCount = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM target_record tr JOIN interface_line l ON l.id = tr.source_line_id "
                        + "WHERE l.header_id = (SELECT id FROM interface_header WHERE request_id = ?)",
                Integer.class, batchId(idemKey));
        assertThat(targetCount).isEqualTo(1);
        Long batchId = batchId(idemKey);
        assertThat(lineStatus(batchId, 1)).isEqualTo("SYNCED");
        Map<String, Object> line = jdbcTemplate.queryForMap(
                "SELECT error_details::text AS details FROM interface_line WHERE header_id = "
                        + "(SELECT id FROM interface_header WHERE request_id = ?)", batchId);
        assertThat((String) line.get("details")).contains("SYNC_TARGET_DUPLICATE").contains("目标已存在");
    }

    // ===== 插入防重：重复推送不重复入库 =====

    @Test
    void 重复推送DUPLICATE不重复入库_无参与行保持VALIDATED() throws Exception {
        String iface = IFACES.get(5);
        ensureInterface(iface);
        Long ruleId = createRule(iface, false, null);
        addStandardFields(ruleId);
        publish(ruleId);

        String bizNo = "PAY" + uuid();
        String body = body(bizNo, "2026-11-01", "10.00", "CNY", "0.00");
        receive202(iface, body, "it-" + UUID.randomUUID());

        // 第二次推送（同业务键、新幂等键）：验证阶段 DUPLICATE 不入库 → 同步无参与行
        mvc.perform(signedPost(iface, body, "it-" + UUID.randomUUID()))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.records[0].status").value("DUPLICATE"))
                .andExpect(jsonPath("$.syncStatus").value("VALIDATED"))
                .andExpect(jsonPath("$.syncMessage", org.hamcrest.Matchers.containsString("无验证通过")));

        Integer targetCount = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM target_record WHERE source_record_key = ?", Integer.class,
                bizNo + "|2026-11-01");
        assertThat(targetCount).isEqualTo(1);
        assertThat(payOrderByKey(bizNo + "|2026-11-01").get("amount")).isEqualTo(new BigDecimal("10.00"));
    }

    // ===== 防覆盖收窄（P3-W4-08）：update_existing=true 同步批不再自动更新已有目标 =====

    /**
     * P3-W4-08 改写（原「更新方式NEW按规则更新_不新增行且版本不变」）：同步批内不再自动更新
     * 任何已有目标——默认普通重推不得隐式覆盖；{@code update_existing} 语义变为
     * 「该规则的记录允许显式更正」（更正端点前置校验），字段范围仍由 update_flag 承载。
     */
    @Test
    void 同步批不再自动更新已有目标_按旗标更新收窄为显式更正() throws Exception {
        String iface = IFACES.get(6);
        ensureInterface(iface);
        Long ruleA = createRule(iface, false, null);
        addStandardFields(ruleA);
        publish(ruleA);
        Long ruleB = createRule(iface, true, null);
        // 规则B：必输直传 + amount/direction 以 CONSTANT 参与（update_flag=true——旧语义下会覆盖规则A 直传值）
        addField(ruleB, "biz_no", "SOURCE_FIELD", "bizNo", null, null, "+1", false);
        addField(ruleB, "trans_date", "SOURCE_FIELD", "transDate", null, null, "+1", false);
        addField(ruleB, "accounting_date", "CONSTANT", null, "2026-01-31", null, "+1", false);
        addField(ruleB, "amount", "CONSTANT", null, "999.99", null, "+1", true);
        addField(ruleB, "direction", "CONSTANT", null, "UP", null, "+1", true);
        publish(ruleB);

        String idemKey = "it-" + UUID.randomUUID();
        mvc.perform(signedPost(iface, body("PAY" + uuid(), "2026-11-01", "10.00", "CNY", "0.00"), idemKey))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.syncStatus").value("SYNCED"))
                .andExpect(jsonPath("$.syncMessage", org.hamcrest.Matchers.containsString("目标已存在 1 规则次")));

        // 规则A 首次写入生效；规则B 同键 DUPLICATE 不覆盖：amount/direction 保持规则A 值、
        // source_version 不递增、行 SYNCED（首次成功写入，规则级 DUPLICATE 不阻断）
        Map<String, Object> payOrder = payOrderByRequest(idemKey);
        assertThat(payOrder.get("amount")).isEqualTo(new BigDecimal("10.00"));
        assertThat(payOrder.get("direction")).isNull();
        Map<String, Object> target = targetByRequest(idemKey);
        assertThat(((Number) target.get("source_version")).intValue()).isEqualTo(1);
        assertThat(target.get("accounting_status")).isEqualTo("NEW");
        Long batchId = batchId(idemKey);
        assertThat(lineStatus(batchId, 1)).isEqualTo("SYNCED");
        Map<String, Object> line = jdbcTemplate.queryForMap(
                "SELECT error_details::text AS details FROM interface_line WHERE header_id = "
                        + "(SELECT id FROM interface_header WHERE request_id = ?)", batchId);
        assertThat((String) line.get("details")).contains("SYNC_TARGET_DUPLICATE").contains("显式更正");
    }

    // ===== 防覆盖收窄（P3-W4-08）：目标非 NEW 同步一律 DUPLICATE（不再状态冲突失败） =====

    /**
     * P3-W4-08 改写（原「目标非NEW拒绝更新_行SYNC_FAILED错误说明状态冲突」）：同步批不再
     * 自动更新已有目标，目标非 NEW（或 NEW）一律 DUPLICATE 不覆盖——不产生目标状态冲突失败，
     * 普通重推不得隐式覆盖（issue #12）。
     */
    @Test
    void 目标非NEW同步不覆盖_普通重推不隐式更新保持VALIDATED() {
        String iface = IFACES.get(7);
        ensureInterface(iface);
        Long ruleId = createRule(iface, false, null);
        addStandardFields(ruleId);
        publish(ruleId);

        // 准备：接收写入目标（NEW）→ 目标进入 GENERATED（会计引擎语义，测试内造数）→
        // 行/请求重置 VALIDATED 模拟待重同步
        String idemKey = "it-" + UUID.randomUUID();
        try {
            receive202(iface, body("PAY" + uuid(), "2026-11-01", "10.00", "CNY", "0.00"), idemKey);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
        String sourceRecordKey = (String) targetByRequest(idemKey).get("source_record_key");
        jdbcTemplate.update("UPDATE target_record SET accounting_status = 'GENERATED' "
                + "WHERE source_record_key = ?", sourceRecordKey);
        Long batchId = batchId(idemKey);
        jdbcTemplate.update("UPDATE interface_line SET status = 'VALIDATED', error_message = NULL, "
                + "error_details = NULL WHERE header_id = (SELECT id FROM interface_header WHERE request_id = ?)", batchId);
        jdbcTemplate.update("UPDATE ingest_request SET status = 'VALIDATED' WHERE id = ?", batchId);

        // 直接执行同步批：目标已存在（GENERATED）→ DUPLICATE 不覆盖，行无规则写入保持 VALIDATED
        TargetSyncService.SyncOutcome outcome = targetSyncService.syncBatch(batchId);
        assertThat(outcome.syncStatus()).isEqualTo("VALIDATED");
        assertThat(outcome.syncMessage()).contains("无规则写入");
        assertThat(lineStatus(batchId, 1)).isEqualTo("VALIDATED");
        // 目标事实不被覆盖：状态与业务值保持
        assertThat(jdbcTemplate.queryForObject(
                "SELECT accounting_status FROM target_record WHERE source_record_key = ?",
                String.class, sourceRecordKey)).isEqualTo("GENERATED");
        assertThat(jdbcTemplate.queryForObject(
                "SELECT amount FROM tgt_pay_order po JOIN target_record tr ON tr.id = po.target_id "
                        + "WHERE tr.source_record_key = ?", java.math.BigDecimal.class, sourceRecordKey))
                .isEqualTo(new BigDecimal("10.00"));
    }

    // ===== 单行失败隔离 =====

    @Test
    void 单行失败隔离_失败行SYNC_FAILED其余行SYNCED() throws Exception {
        String iface = IFACES.get(8);
        ensureInterface(iface);
        Long ruleId = createRule(iface, false, null);
        // amount 由 badAmount（CHAR）取值：CHAR→DECIMAL 运行期解析（行2 值 "abc" 解析失败）
        addField(ruleId, "biz_no", "SOURCE_FIELD", "bizNo", null, null, "+1", false);
        addField(ruleId, "trans_date", "SOURCE_FIELD", "transDate", null, null, "+1", false);
        addField(ruleId, "accounting_date", "CONSTANT", null, "2026-01-31", null, "+1", false);
        addField(ruleId, "amount", "SOURCE_FIELD", "badAmount", null, null, "+1", false);
        publish(ruleId);

        String idemKey = "it-" + UUID.randomUUID();
        String body = """
                {"sourceSystem":"PAYMENT","header":{"headerOrg":"ORG01"},"records":[
                {"bizNo":"%s","transDate":"2026-11-01","amount":"10.00","currency":"CNY","badAmount":"123.45"},
                {"bizNo":"%s","transDate":"2026-11-01","amount":"10.00","currency":"CNY","badAmount":"abc"},
                {"bizNo":"%s","transDate":"2026-11-01","amount":"10.00","currency":"CNY","badAmount":"67.89"}]}"""
                .formatted("PAY" + uuid(), "PAY" + uuid(), "PAY" + uuid());
        mvc.perform(signedPost(iface, body, idemKey))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.records[1].status").value("VALIDATED"))
                .andExpect(jsonPath("$.syncStatus").value("SYNC_FAILED"))
                .andExpect(jsonPath("$.syncMessage", org.hamcrest.Matchers.containsString("失败 1 行")));

        Long batchId = batchId(idemKey);
        assertThat(lineStatus(batchId, 1)).isEqualTo("SYNCED");
        assertThat(lineStatus(batchId, 2)).isEqualTo("SYNC_FAILED");
        assertThat(lineStatus(batchId, 3)).isEqualTo("SYNCED");
        assertThat(requestStatus(batchId)).isEqualTo("SYNC_FAILED");
        // 失败行错误定位目标字段与来源值；成功两行目标落库不受影响
        Map<String, Object> failedLine = jdbcTemplate.queryForMap(
                "SELECT error_details::text AS details, error_message FROM interface_line "
                        + "WHERE header_id = (SELECT id FROM interface_header WHERE request_id = ?) "
                        + "AND line_no = 2", batchId);
        assertThat((String) failedLine.get("details")).contains("SYNC_FIELD_TYPE_PARSE_FAILED")
                .contains("records[1].amount");
        assertThat((String) failedLine.get("error_message")).contains("十进制");
        Integer targetCount = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM target_record tr JOIN interface_line l ON l.id = tr.source_line_id "
                        + "JOIN interface_header h ON h.id = l.header_id WHERE h.request_id = ?",
                Integer.class, batchId);
        assertThat(targetCount).isEqualTo(2);
    }

    // ===== 映射未命中 → SYNC_FAILED（错误定位字段） =====

    @Test
    void 映射未命中视为执行失败_错误定位字段() throws Exception {
        String iface = IFACES.get(9);
        // currency 不绑值集（值集校验在接收验证先行，会拦下未命中行值；映射未命中须由执行层暴露）
        ensureInterface(iface, false);
        Long ruleId = createRule(iface, false, null);
        addStandardFields(ruleId);
        addField(ruleId, "currency", "MAPPING", null, null, createCurrencyMapping(), "+1", false);
        publish(ruleId);

        // currency=EUR 不在值集 → VALUESET 未命中 → 规则失败（lead 裁决：不静默跳过）
        String idemKey = "it-" + UUID.randomUUID();
        mvc.perform(signedPost(iface, body("PAY" + uuid(), "2026-11-01", "10.00", "EUR", "0.00"), idemKey))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.syncStatus").value("SYNC_FAILED"));

        Long batchId = batchId(idemKey);
        assertThat(lineStatus(batchId, 1)).isEqualTo("SYNC_FAILED");
        assertThat(requestStatus(batchId)).isEqualTo("SYNC_FAILED");
        Map<String, Object> line = jdbcTemplate.queryForMap(
                "SELECT error_details::text AS details FROM interface_line WHERE header_id = "
                        + "(SELECT id FROM interface_header WHERE request_id = ?)", batchId);
        assertThat((String) line.get("details")).contains("VALUE_SET_ITEM_NOT_MATCHED")
                .contains("records[0].currency");
        // 失败行不写目标
        Integer targetCount = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM target_record tr JOIN interface_line l ON l.id = tr.source_line_id "
                        + "JOIN interface_header h ON h.id = l.header_id WHERE h.request_id = ?",
                Integer.class, batchId);
        assertThat(targetCount).isZero();
    }

    // ===== 版本固定（红线 4）：每条规则取最新发布快照，快照内容固定不可变 =====

    @Test
    void 版本固定_v1快照执行_重新发布后v2快照生效() throws Exception {
        String iface = IFACES.get(10);
        ensureInterface(iface);
        Long ruleId = createRule(iface, false, null);
        // v1：amount symbol='+1'（FROZEN 后草稿不可编辑——快照内容由状态机结构性固定）
        addStandardFields(ruleId, "+1");
        publish(ruleId);

        String idemKeyV1 = "it-" + UUID.randomUUID();
        mvc.perform(signedPost(iface, body("PAY" + uuid(), "2026-11-01", "500.00", "CNY", "0.00"), idemKeyV1))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.syncStatus").value("SYNCED"));
        assertThat(payOrderByRequest(idemKeyV1).get("amount")).isEqualTo(new BigDecimal("500.00"));

        // 解冻改草稿 symbol='-1' → 重新发布 v2：同步批按每条规则最新发布快照执行（v1 保留不变）
        dataRuleReleaseService.unfreeze(ruleId);
        var amountField = dataRuleService.listFields(ruleId).stream()
                .filter(f -> "amount".equals(f.targetField())).findFirst().orElseThrow();
        dataRuleService.updateField(ruleId, amountField.id(), new com.fmp.accounting.ingestion.api.DataRuleFieldUpdateRequest(
                "amount", "SOURCE_FIELD", "amount", null, null, "-1", false, 30, amountField.rowVersion()));
        publish(ruleId);

        String idemKeyV2 = "it-" + UUID.randomUUID();
        mvc.perform(signedPost(iface, body("PAY" + uuid(), "2026-11-01", "500.00", "CNY", "0.00"), idemKeyV2))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.syncStatus").value("SYNCED"));
        assertThat(payOrderByRequest(idemKeyV2).get("amount")).isEqualTo(new BigDecimal("-500.00"));
    }

    // ===== 无已发布规则：参与行保持 VALIDATED =====

    @Test
    void 无已发布数据规则_参与行保持VALIDATED() throws Exception {
        String iface = IFACES.get(11);
        ensureInterface(iface);
        // 不创建规则
        String idemKey = "it-" + UUID.randomUUID();
        mvc.perform(signedPost(iface, body("PAY" + uuid(), "2026-11-01", "10.00", "CNY", "0.00"), idemKey))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.syncStatus").value("VALIDATED"))
                .andExpect(jsonPath("$.syncMessage", org.hamcrest.Matchers.containsString("无已发布")));
        assertThat(lineStatus(batchId(idemKey), 1)).isEqualTo("VALIDATED");
        assertThat(requestStatus(batchId(idemKey))).isEqualTo("VALIDATED");
    }

    // ===== 测试辅助 =====

    /** 幂等创建接口并保证已发布：headerOrg(HEADER) + bizNo/transDate 唯一键 + amount/currency/badAmount */
    private void ensureInterface(String code) {
        ensureInterface(code, true);
    }

    /** currencyValueSet=false 时 currency 字段不绑值集（映射未命中场景：未命中行值须穿透接收验证） */
    private void ensureInterface(String code, boolean currencyValueSet) {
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
                code, "同步测试接口", null, "it-" + UUID.randomUUID())).id();
        interfaceDefService.addField(id, new InterfaceFieldDefCreateRequest(
                "headerOrg", "头组织", "HEADER", "CHAR", true, 16, null, null, false, null, 5, requestId()));
        interfaceDefService.addField(id, new InterfaceFieldDefCreateRequest(
                "bizNo", "业务单号", "LINE", "CHAR", true, 64, null, null, true, 1, 10, requestId()));
        interfaceDefService.addField(id, new InterfaceFieldDefCreateRequest(
                "transDate", "交易日期", "LINE", "DATE", true, null, null, null, true, 2, 20, requestId()));
        interfaceDefService.addField(id, new InterfaceFieldDefCreateRequest(
                "amount", "金额", "LINE", "DECIMAL", true, null, 2, null, false, null, 30, requestId()));
        interfaceDefService.addField(id, new InterfaceFieldDefCreateRequest(
                "currency", "币种", "LINE", "CHAR", true, 8, null,
                currencyValueSet ? VALUE_SET_CODE : null, false, null, 40, requestId()));
        interfaceDefService.addField(id, new InterfaceFieldDefCreateRequest(
                "badAmount", "文本金额", "LINE", "CHAR", true, 16, null, null, false, null, 50, requestId()));
        // 发布接口（FROZEN 才可接收，UpstreamRecordService 接收前置状态检查）
        interfaceReleaseService.publish(id, "tester");
    }

    /** 创建数据规则头（随机编码，绑定接口与插入/更新方式） */
    private Long createRule(String iface, boolean updateExisting, Long filterGroupId) {
        Long interfaceId = jdbcTemplate.queryForObject(
                "SELECT id FROM interface_def WHERE code = ?", Long.class, iface);
        return dataRuleService.create(new DataRuleCreateRequest(
                randomCode(), "同步测试规则", null, interfaceId, "PAY_ORDER",
                filterGroupId, updateExisting, requestId())).id();
    }

    /** 标准四必输字段行（biz_no/trans_date/amount 直传 + accounting_date 常量） */
    private void addStandardFields(Long ruleId) {
        addStandardFields(ruleId, "+1");
    }

    private void addStandardFields(Long ruleId, String amountSymbol) {
        addField(ruleId, "biz_no", "SOURCE_FIELD", "bizNo", null, null, "+1", false);
        addField(ruleId, "trans_date", "SOURCE_FIELD", "transDate", null, null, "+1", false);
        addField(ruleId, "amount", "SOURCE_FIELD", "amount", null, null, amountSymbol, false);
        addField(ruleId, "accounting_date", "CONSTANT", null, "2026-01-31", null, "+1", false);
    }

    private void addField(Long ruleId, String targetField, String sourceType, String sourceFieldCode,
                          String constantValue, Long mappingDefId, String symbol, boolean updateFlag) {
        dataRuleService.addField(ruleId, new DataRuleFieldCreateRequest(
                targetField, sourceType, sourceFieldCode, constantValue, mappingDefId,
                symbol, updateFlag, 60, requestId()));
    }

    /** 发布数据规则（DRAFT→FROZEN，写 rule_release 快照） */
    private void publish(Long ruleId) {
        dataRuleReleaseService.publish(ruleId, "tester");
    }

    /** 币种映射定义（VALUESET：currency 行值 CNY/USD → 值集标签），返回映射定义 ID */
    private Long createCurrencyMapping() {
        String code = randomCode();
        mappingDefMapper.insert(new MappingDef(null, code, "同步测试币种映射", "DRAFT",
                LocalDate.of(2026, 1, 1), null, requestId(), null, null, null));
        Long mappingDefId = mappingDefMapper.selectByCode(code).orElseThrow().id();
        Long valueSetId = valueSetMapper.selectByCode(VALUE_SET_CODE).orElseThrow().id();
        mappingItemMapper.insert(new MappingItem(null, mappingDefId, "currency", "VALUESET", "currency",
                null, valueSetId, null, null, 1, null, null, null));
        return mappingDefId;
    }

    /** 筛选组（amount GE 阈值；less=true 时 LT），返回条件组 ID */
    private Long createFilterGroup(String threshold, boolean less) {
        String code = randomCode();
        filterGroupMapper.insert(new FilterGroup(null, code, "同步测试筛选组",
                "AND", null, "DRAFT", LocalDate.of(2026, 1, 1), null, requestId(), null, null, null));
        Long groupId = filterGroupMapper.selectByCode(code).orElseThrow().id();
        filterConditionMapper.insert(new FilterCondition(null, groupId, "amount",
                less ? "LT" : "GE", threshold, 1, null, null, null));
        return groupId;
    }

    private Long createFilterGroup(String threshold) {
        return createFilterGroup(threshold, false);
    }

    /** 主接口合规报文（headerOrg 头字段 + 行字段 bizNo/transDate/amount/currency/badAmount） */
    private static String body(String bizNo, String transDate, String amount, String currency, String badAmount) {
        return """
                {"sourceSystem":"PAYMENT","header":{"headerOrg":"ORG01"},"records":[
                {"bizNo":"%s","transDate":"%s","amount":"%s","currency":"%s","badAmount":"%s"}]}"""
                .formatted(bizNo, transDate, amount, currency, badAmount);
    }

    private void receive202(String iface, String body, String idempotencyKey) throws Exception {
        mvc.perform(signedPost(iface, body, idempotencyKey)).andExpect(status().isAccepted());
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

    private Map<String, Object> targetByRequest(String idempotencyKey) {
        return jdbcTemplate.queryForMap(
                "SELECT * FROM target_record WHERE source_line_id = (SELECT l.id FROM interface_line l "
                        + "JOIN interface_header h ON h.id = l.header_id "
                        + "WHERE h.request_id = (SELECT id FROM ingest_request WHERE idempotency_key = ?))",
                idempotencyKey);
    }

    private Map<String, Object> payOrderByRequest(String idempotencyKey) {
        Map<String, Object> target = targetByRequest(idempotencyKey);
        return jdbcTemplate.queryForMap("SELECT * FROM tgt_pay_order WHERE target_id = ?", target.get("id"));
    }

    private Map<String, Object> payOrderByKey(String sourceRecordKey) {
        Map<String, Object> target = jdbcTemplate.queryForMap(
                "SELECT * FROM target_record WHERE source_record_key = ?", sourceRecordKey);
        return jdbcTemplate.queryForMap("SELECT * FROM tgt_pay_order WHERE target_id = ?", target.get("id"));
    }

    /** 按请求定位目标的方向值（多规则各写各的断言） */
    private String directionByRequestAndLineNo(String idempotencyKey, int lineNo) {
        return jdbcTemplate.queryForObject(
                "SELECT po.direction FROM tgt_pay_order po "
                        + "JOIN target_record tr ON tr.id = po.target_id "
                        + "JOIN interface_line l ON l.id = tr.source_line_id "
                        + "WHERE l.header_id = (SELECT id FROM interface_header WHERE request_id = ?) "
                        + "AND l.line_no = ?", String.class, batchId(idempotencyKey), lineNo);
    }

    private static String requestId() {
        return "it-" + UUID.randomUUID();
    }

    private static String randomCode() {
        return "TS" + UUID.randomUUID().toString().replace("-", "").substring(0, 14).toUpperCase();
    }

    private static String uuid() {
        return UUID.randomUUID().toString().replace("-", "").substring(0, 12);
    }
}
