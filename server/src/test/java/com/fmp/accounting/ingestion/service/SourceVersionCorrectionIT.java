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
import com.fmp.accounting.rule.domain.FilterCondition;
import com.fmp.accounting.rule.domain.FilterGroup;
import com.fmp.accounting.rule.infra.FilterConditionMapper;
import com.fmp.accounting.rule.infra.FilterGroupMapper;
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
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 来源版本与防覆盖集成测试（P3-W4-08 / issue #12，直连本地真实 PG + Redis）。
 *
 * <p>运行模式：本机无 docker，直连本地 PG（环境变量 DB_URL 指向独立库），
 * 通过环境变量 {@code SOURCE_VERSION_IT_LOCAL=true} 启用。
 *
 * <p>覆盖（验收 6）：同哈希幂等（同业务键同报文重推返回原处理结果，不新增或重复更新
 * 目标事实——即使规则声明允许更正）、不同报文普通重推不覆盖（提示显式更正）、
 * NEW 显式更正（source_version 递增 + update_flag 字段更新 + 处理历史）、各禁止状态
 * （GENERATED/REV_GENERATED/GENERATED_ERROR）、更正值验证/求值失败目标不变、
 * 筛选未命中拒绝、规则仅插入 409、无首次写入历史 422、失败回滚（历史插入失败整体回滚）、
 * 并发更正 CAS（恰好一个成功）、历史版本/哈希追踪、同哈希更正幂等（重复提交返回原结果
 * 不递增版本，换体正常递增）。
 *
 * <p>数据隔离：接口编码用类加载期生成的随机池（HMAC 允许列表静态注册）、规则/幂等键随机，
 * 多次执行互不影响。
 */
@SpringBootTest
@AutoConfigureMockMvc
@Tag(TestTags.LOCAL)
@EnabledIf(value = "com.fmp.accounting.ingestion.service.SourceVersionCorrectionIT#isLocalPgEnabled",
        disabledReason = "未设置 SOURCE_VERSION_IT_LOCAL=true，跳过来源版本与防覆盖集成测试")
class SourceVersionCorrectionIT {

    private static final String CLIENT_ID = "it-source-version-client";
    private static final String SECRET = "{{SECRET_lw3r6xc9}}";

    /** 接口编码池（类加载期随机；HMAC 允许列表静态注册，用例按下标独占） */
    private static final List<String> IFACES = IntStream.range(0, 12)
            .mapToObj(i -> "SVS" + UUID.randomUUID().toString().replace("-", "").substring(0, 12).toUpperCase())
            .toList();

    /** 币种值集编码（类加载期单例，@BeforeEach 多次调用同码） */
    private static final String CURRENCY_VALUE_SET_CODE =
            "SVV" + UUID.randomUUID().toString().replace("-", "").substring(0, 13).toUpperCase();

    static boolean isLocalPgEnabled() {
        return "true".equalsIgnoreCase(System.getenv("SOURCE_VERSION_IT_LOCAL"));
    }

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry r) {
        TestDb.apply(r);
        r.add("spring.data.redis.host", () -> "127.0.0.1");
        r.add("spring.data.redis.port", () -> "6379");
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
    private ValueSetMapper valueSetMapper;

    @Autowired
    private ValueSetItemMapper valueSetItemMapper;

    @Autowired
    private FilterGroupMapper filterGroupMapper;

    @Autowired
    private FilterConditionMapper filterConditionMapper;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @BeforeEach
    void ensureCurrencyValueSet() {
        if (valueSetMapper.selectByCode(CURRENCY_VALUE_SET_CODE).isPresent()) {
            return;
        }
        valueSetMapper.insert(new ValueSet(null, CURRENCY_VALUE_SET_CODE, "来源版本测试币种值集", null, "FREE",
                LocalDate.of(2026, 1, 1), null, null, null, null, null));
        Long valueSetId = valueSetMapper.selectByCode(CURRENCY_VALUE_SET_CODE).orElseThrow().id();
        valueSetItemMapper.insert(new ValueSetItem(null, valueSetId, "CNY", "人民币", 1, true,
                LocalDate.of(2026, 1, 1), null, null, null, null));
    }

    // ===== 验收 1：同哈希幂等重推 =====

    @Test
    void 同哈希重推返回原处理结果_不新增或重复更新目标事实() throws Exception {
        String iface = IFACES.get(0);
        ensureInterface(iface);
        // 规则声明允许更正（update_existing=true）：同哈希重推仍不得重复更新（验收 1）
        Long ruleId = createRule(iface, true, null);
        addStandardFields(ruleId);
        publish(ruleId);

        String bizNo = "PAY" + uuid();
        String body = body(bizNo, "2026-11-01", "100.00", "CNY", "0.00");
        mvc.perform(signedPost(iface, body, "it-" + UUID.randomUUID()))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.syncStatus").value("SYNCED"));

        // 同业务键、同报文哈希、新幂等键重推：行 DUPLICATE + 同哈希 message，无目标事实变更
        mvc.perform(signedPost(iface, body, "it-" + UUID.randomUUID()))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.records[0].status").value("DUPLICATE"))
                .andExpect(jsonPath("$.records[0].message").value("同哈希重推，返回原处理结果"))
                .andExpect(jsonPath("$.records[0].errorDetails[0].rule").value("DUPLICATE_KEY_EXISTS"))
                .andExpect(jsonPath("$.syncStatus").value("VALIDATED"));

        String sourceRecordKey = bizNo + "|2026-11-01";
        assertThat(jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM target_record WHERE source_record_key = ?", Integer.class, sourceRecordKey))
                .isEqualTo(1);
        assertThat(jdbcTemplate.queryForObject(
                "SELECT po.amount FROM tgt_pay_order po JOIN target_record tr ON tr.id = po.target_id "
                        + "WHERE tr.source_record_key = ?", java.math.BigDecimal.class, sourceRecordKey))
                .isEqualTo(new BigDecimal("100.00"));
        assertThat(sourceVersionOf(sourceRecordKey)).isEqualTo(1);
        // 目标事实未重复产生：处理历史仅首次 INSERT 一行
        assertThat(historyRows(sourceRecordKey, "INSERT")).isEqualTo(1);
        assertThat(historyRows(sourceRecordKey, "CORRECTION")).isZero();
    }

    // ===== 验收 2：不同报文普通重推不覆盖 =====

    @Test
    void 不同报文普通重推不覆盖_提示走显式更正() throws Exception {
        String iface = IFACES.get(1);
        ensureInterface(iface);
        Long ruleId = createRule(iface, true, null);
        addStandardFields(ruleId);
        publish(ruleId);

        String bizNo = "PAY" + uuid();
        mvc.perform(signedPost(iface, body(bizNo, "2026-11-01", "100.00", "CNY", "0.00"), "it-" + UUID.randomUUID()))
                .andExpect(status().isAccepted());

        // 同业务键、不同报文（金额不同）：DUPLICATE + 普通重推不覆盖提示，目标不被更新
        mvc.perform(signedPost(iface, body(bizNo, "2026-11-01", "200.00", "CNY", "0.00"), "it-" + UUID.randomUUID()))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.records[0].status").value("DUPLICATE"))
                .andExpect(jsonPath("$.records[0].message").value("报文不同，普通重推不覆盖，请走显式更正"));

        String sourceRecordKey = bizNo + "|2026-11-01";
        assertThat(jdbcTemplate.queryForObject(
                "SELECT po.amount FROM tgt_pay_order po JOIN target_record tr ON tr.id = po.target_id "
                        + "WHERE tr.source_record_key = ?", java.math.BigDecimal.class, sourceRecordKey))
                .isEqualTo(new BigDecimal("100.00"));
        assertThat(sourceVersionOf(sourceRecordKey)).isEqualTo(1);
    }

    // ===== 验收 2/5/6：NEW 显式更正 + 历史版本/哈希追踪 =====

    @Test
    void NEW显式更正递增版本按旗标更新_历史记录实际输入版本与哈希() throws Exception {
        String iface = IFACES.get(2);
        ensureInterface(iface);
        Long ruleId = createRule(iface, true, null);
        addStandardFields(ruleId);
        publish(ruleId);

        String bizNo = "PAY" + uuid();
        mvc.perform(signedPost(iface, body(bizNo, "2026-11-01", "100.00", "CNY", "0.00"), "it-" + UUID.randomUUID()))
                .andExpect(status().isAccepted());
        String sourceRecordKey = bizNo + "|2026-11-01";
        Long targetId = targetIdOf(sourceRecordKey);

        // 更正：amount/trans_date（update_flag=true 由标准字段行承载——标准四字段行 update_flag=false，
        // 更正字段范围即规则 update_flag=true 的字段；此处标准行为 false，预期仅版本递增无字段更新）。
        // 为验证字段更新，改用带 update_flag=true 的专用规则场景见下一条用例；本用例验证最小更正闭环。
        String correctionBody = correctionBody(bizNo, "55.55");
        mvc.perform(correctionPost(lineIdOf(sourceRecordKey), correctionBody))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.targetId").value(targetId))
                .andExpect(jsonPath("$.sourceRecordKey").value(sourceRecordKey))
                .andExpect(jsonPath("$.sourceVersion").value(2));

        assertThat(sourceVersionOf(sourceRecordKey)).isEqualTo(2);
        // 行状态不受更正影响（更正是目标层操作）
        assertThat(jdbcTemplate.queryForObject(
                "SELECT accounting_status FROM target_record WHERE source_record_key = ?",
                String.class, sourceRecordKey)).isEqualTo("NEW");

        // 处理历史：INSERT v1（哈希=行级 payload_hash）+ CORRECTION v2（哈希=更正体库端哈希）
        List<Map<String, Object>> history = jdbcTemplate.queryForList(
                "SELECT operation, source_version, input_line_hash, rule_release_id, data_rule_id, operator "
                        + "FROM target_record_history WHERE target_record_id = ? ORDER BY id", targetId);
        assertThat(history).hasSize(2);
        assertThat(history.get(0).get("operation")).isEqualTo("INSERT");
        assertThat(((Number) history.get(0).get("source_version")).intValue()).isEqualTo(1);
        assertThat(history.get(0).get("input_line_hash")).isEqualTo(linePayloadHash(sourceRecordKey));
        assertThat(history.get(0).get("operator")).isEqualTo("system");
        assertThat(history.get(1).get("operation")).isEqualTo("CORRECTION");
        assertThat(((Number) history.get(1).get("source_version")).intValue()).isEqualTo(2);
        assertThat(history.get(1).get("input_line_hash")).isEqualTo(dbHash(correctionBody));
        assertThat(((Number) history.get(1).get("rule_release_id")).intValue()).isPositive();
        assertThat(history.get(1).get("operator")).isEqualTo("tester");
        // 首写历史与更正历史指向同一条规则（data_rule_id 一致）
        assertThat(history.get(0).get("data_rule_id")).isEqualTo(history.get(1).get("data_rule_id"));
    }

    @Test
    void 同哈希更正幂等_重复提交返回原结果不递增版本() throws Exception {
        String iface = IFACES.get(10);
        ensureInterface(iface);
        Long ruleId = createRule(iface, true, null);
        addStandardFields(ruleId);
        publish(ruleId);

        String bizNo = "PAY" + uuid();
        mvc.perform(signedPost(iface, body(bizNo, "2026-11-01", "100.00", "CNY", "0.00"), "it-" + UUID.randomUUID()))
                .andExpect(status().isAccepted());
        String sourceRecordKey = bizNo + "|2026-11-01";
        Long targetId = targetIdOf(sourceRecordKey);
        Long lineId = lineIdOf(sourceRecordKey);

        // 首次更正：v1 → v2
        String correctionBody = correctionBody(bizNo, "55.55");
        mvc.perform(correctionPost(lineId, correctionBody))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.sourceVersion").value(2));

        // 同一更正体重复提交：幂等返回原结果（sourceVersion 仍为 2，历史无新增行）——
        // 版本是内容版本，重复提交不得虚增版本（与筛选未命中拒绝同一语义依据）；
        // 响应附幂等提示（与首次成功 message=null 区分）
        mvc.perform(correctionPost(lineId, correctionBody))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.targetId").value(targetId))
                .andExpect(jsonPath("$.sourceRecordKey").value(sourceRecordKey))
                .andExpect(jsonPath("$.sourceVersion").value(2))
                .andExpect(jsonPath("$.message").value("同哈希更正，返回原处理结果"));

        assertThat(sourceVersionOf(sourceRecordKey)).isEqualTo(2);
        assertThat(jdbcTemplate.queryForObject(
                "SELECT count(*) FROM target_record_history WHERE target_record_id = ?",
                Long.class, targetId)).isEqualTo(2);
    }

    @Test
    void 同哈希幂等仅拦同体_换体更正正常递增() throws Exception {
        String iface = IFACES.get(11);
        ensureInterface(iface);
        Long ruleId = createRule(iface, true, null);
        addStandardFields(ruleId);
        publish(ruleId);

        String bizNo = "PAY" + uuid();
        mvc.perform(signedPost(iface, body(bizNo, "2026-11-01", "100.00", "CNY", "0.00"), "it-" + UUID.randomUUID()))
                .andExpect(status().isAccepted());
        String sourceRecordKey = bizNo + "|2026-11-01";
        Long lineId = lineIdOf(sourceRecordKey);

        // 更正体 A（v1→v2）→ 更正体 B（v2→v3）：幂等仅拦同哈希，不同内容正常递增
        mvc.perform(correctionPost(lineId, correctionBody(bizNo, "55.55")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.sourceVersion").value(2));
        mvc.perform(correctionPost(lineId, correctionBody(bizNo, "66.66")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.sourceVersion").value(3))
                .andExpect(jsonPath("$.message", org.hamcrest.Matchers.nullValue()));

        assertThat(sourceVersionOf(sourceRecordKey)).isEqualTo(3);
        assertThat(jdbcTemplate.queryForObject(
                "SELECT count(*) FROM target_record_history WHERE target_record_id = ?",
                Long.class, targetIdOf(sourceRecordKey))).isEqualTo(3);
    }

    @Test
    void 显式更正按update_flag字段更新_金额精度防护沿用() throws Exception {
        String iface = IFACES.get(3);
        ensureInterface(iface);
        Long ruleId = createRule(iface, true, null);
        addField(ruleId, "biz_no", "SOURCE_FIELD", "bizNo", null, null, "+1", false);
        addField(ruleId, "trans_date", "SOURCE_FIELD", "transDate", null, null, "+1", false);
        addField(ruleId, "amount", "SOURCE_FIELD", "amount", null, null, "+1", true);
        addField(ruleId, "accounting_date", "CONSTANT", null, "2026-01-31", null, "+1", false);
        publish(ruleId);

        String bizNo = "PAY" + uuid();
        mvc.perform(signedPost(iface, body(bizNo, "2026-11-01", "100.00", "CNY", "0.00"), "it-" + UUID.randomUUID()))
                .andExpect(status().isAccepted());
        String sourceRecordKey = bizNo + "|2026-11-01";

        // amount 为 update_flag=true 字段：更正更新金额与版本；trans_date 不参与（update_flag=false）
        mvc.perform(correctionPost(lineIdOf(sourceRecordKey), correctionBody(bizNo, "88.88")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.sourceVersion").value(2))
                .andExpect(jsonPath("$.updatedFields[0]").value("amount"));
        Map<String, Object> payOrder = jdbcTemplate.queryForMap(
                "SELECT po.* FROM tgt_pay_order po JOIN target_record tr ON tr.id = po.target_id "
                        + "WHERE tr.source_record_key = ?", sourceRecordKey);
        assertThat(payOrder.get("amount")).isEqualTo(new BigDecimal("88.88"));
        assertThat(payOrder.get("trans_date")).isEqualTo(java.sql.Date.valueOf("2026-11-01"));

        // scale>2 前置拒绝（PG 会静默舍入，防错账沿用 07 防护口径）：更正值先过发布版本
        // 字段验证（precision=2 → PRECISION_EXCEEDED），规则求值层 NUMERIC(28,2) 为第二道防线
        mvc.perform(correctionPost(lineIdOf(sourceRecordKey), correctionBody(bizNo, "9.999")))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("ING_CORRECTION_VALUES_INVALID"))
                .andExpect(jsonPath("$.details.errors[0].rule").value("PRECISION_EXCEEDED"));
        assertThat(jdbcTemplate.queryForObject(
                "SELECT po.amount FROM tgt_pay_order po JOIN target_record tr ON tr.id = po.target_id "
                        + "WHERE tr.source_record_key = ?", java.math.BigDecimal.class, sourceRecordKey))
                .isEqualTo(new BigDecimal("88.88"));
        assertThat(sourceVersionOf(sourceRecordKey)).isEqualTo(2);
    }

    // ===== 验收 3：各禁止状态护栏 =====

    @Test
    void 禁止状态更正护栏_GENERATED与REV_GENERATED拒绝_GENERATED_ERROR提示回滚() throws Exception {
        String iface = IFACES.get(4);
        ensureInterface(iface);
        Long ruleId = createRule(iface, true, null);
        addStandardFields(ruleId);
        publish(ruleId);

        String bizNo = "PAY" + uuid();
        mvc.perform(signedPost(iface, body(bizNo, "2026-11-01", "100.00", "CNY", "0.00"), "it-" + UUID.randomUUID()))
                .andExpect(status().isAccepted());
        Long lineId = lineIdOf(bizNo + "|2026-11-01");
        Long targetId = targetIdOf(bizNo + "|2026-11-01");

        // GENERATED：已入账禁止覆盖
        jdbcTemplate.update("UPDATE target_record SET accounting_status = 'GENERATED' WHERE id = ?", targetId);
        mvc.perform(correctionPost(lineId, correctionBody(bizNo, "55.55")))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("ING_TARGET_GENERATED_IMMUTABLE"))
                .andExpect(jsonPath("$.message", org.hamcrest.Matchers.containsString("已入账记录禁止覆盖")));

        // REV_GENERATED：已冲销禁止覆盖
        jdbcTemplate.update("UPDATE target_record SET accounting_status = 'REV_GENERATED' WHERE id = ?", targetId);
        mvc.perform(correctionPost(lineId, correctionBody(bizNo, "55.55")))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("ING_TARGET_REV_GENERATED_IMMUTABLE"))
                .andExpect(jsonPath("$.message", org.hamcrest.Matchers.containsString("已冲销记录禁止覆盖")));

        // GENERATED_ERROR：提示先执行错误回滚到 NEW（P4 回滚功能本票不实现）
        jdbcTemplate.update("UPDATE target_record SET accounting_status = 'GENERATED_ERROR' WHERE id = ?", targetId);
        mvc.perform(correctionPost(lineId, correctionBody(bizNo, "55.55")))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("ING_TARGET_GENERATED_ERROR"))
                .andExpect(jsonPath("$.message", org.hamcrest.Matchers.containsString("错误回滚到 NEW")));

        // 三个禁止状态均未产生目标变更与历史
        assertThat(sourceVersionOf(bizNo + "|2026-11-01")).isEqualTo(1);
        assertThat(historyRows(bizNo + "|2026-11-01", "CORRECTION")).isZero();
    }

    // ===== 验收 4/6：更正值验证失败 / 筛选未命中 / 仅插入规则 / 无首写历史 =====

    @Test
    void 更正值验证失败一次性完整明细_目标不变() throws Exception {
        String iface = IFACES.get(5);
        ensureInterface(iface);
        Long ruleId = createRule(iface, true, null);
        addStandardFields(ruleId);
        publish(ruleId);

        String bizNo = "PAY" + uuid();
        mvc.perform(signedPost(iface, body(bizNo, "2026-11-01", "100.00", "CNY", "0.00"), "it-" + UUID.randomUUID()))
                .andExpect(status().isAccepted());
        Long lineId = lineIdOf(bizNo + "|2026-11-01");

        // 发布版本验证口径一次性完整明细（DECIMAL 须十进制字符串 + DATE 格式非法）
        mvc.perform(correctionPost(lineId, "{\"bizNo\":\"" + bizNo + "\",\"transDate\":\"2026/11/01\",\"amount\":\"abc\",\"currency\":\"CNY\"}"))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("ING_CORRECTION_VALUES_INVALID"))
                .andExpect(jsonPath("$.details.errors.length()").value(2))
                .andExpect(jsonPath("$.details.errors[0].fieldCode").value("transDate"))
                .andExpect(jsonPath("$.details.errors[1].fieldCode").value("amount"));
        assertThat(sourceVersionOf(bizNo + "|2026-11-01")).isEqualTo(1);
        assertThat(historyRows(bizNo + "|2026-11-01", "CORRECTION")).isZero();
    }

    @Test
    void 筛选未命中更正拒绝_目标不变() throws Exception {
        String iface = IFACES.get(6);
        ensureInterface(iface);
        // 筛选门控 amount GE 100：首推命中写入；更正 amount=50 未命中 → 422 拒绝目标不动
        Long ruleId = createRule(iface, true, createFilterGroup("100"));
        addStandardFields(ruleId);
        publish(ruleId);

        String bizNo = "PAY" + uuid();
        mvc.perform(signedPost(iface, body(bizNo, "2026-11-01", "100.00", "CNY", "0.00"), "it-" + UUID.randomUUID()))
                .andExpect(status().isAccepted());
        Long lineId = lineIdOf(bizNo + "|2026-11-01");

        mvc.perform(correctionPost(lineId, correctionBody(bizNo, "50.00")))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("ING_CORRECTION_FILTER_NOT_MATCHED"));
        assertThat(jdbcTemplate.queryForObject(
                "SELECT po.amount FROM tgt_pay_order po JOIN target_record tr ON tr.id = po.target_id "
                        + "WHERE tr.source_record_key = ?", java.math.BigDecimal.class, bizNo + "|2026-11-01"))
                .isEqualTo(new BigDecimal("100.00"));
        assertThat(sourceVersionOf(bizNo + "|2026-11-01")).isEqualTo(1);
        assertThat(historyRows(bizNo + "|2026-11-01", "CORRECTION")).isZero();
    }

    @Test
    void 规则声明仅插入更正409_无首写历史更正422() throws Exception {
        String iface = IFACES.get(7);
        ensureInterface(iface);
        Long ruleId = createRule(iface, false, null);
        addStandardFields(ruleId);
        publish(ruleId);

        String bizNo = "PAY" + uuid();
        mvc.perform(signedPost(iface, body(bizNo, "2026-11-01", "100.00", "CNY", "0.00"), "it-" + UUID.randomUUID()))
                .andExpect(status().isAccepted());
        Long lineId = lineIdOf(bizNo + "|2026-11-01");

        // update_existing=false → 409 规则声明为仅插入
        mvc.perform(correctionPost(lineId, correctionBody(bizNo, "55.55")))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ING_CORRECTION_INSERT_ONLY"));

        // 无 INSERT 历史（来源版本控制启用前的旧目标记录，测试内造数）→ 422 不编造兜底口径
        jdbcTemplate.update("DELETE FROM target_record_history WHERE target_record_id = ?",
                targetIdOf(bizNo + "|2026-11-01"));
        mvc.perform(correctionPost(lineId, correctionBody(bizNo, "55.55")))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("ING_CORRECTION_NO_INSERT_HISTORY"));
        assertThat(sourceVersionOf(bizNo + "|2026-11-01")).isEqualTo(1);
    }

    // ===== 验收 4/6：失败回滚 + 并发更正 CAS =====

    @Test
    void 更正事务失败整体回滚_恢复请求前状态() throws Exception {
        String iface = IFACES.get(8);
        ensureInterface(iface);
        Long ruleId = createRule(iface, true, null);
        addStandardFields(ruleId);
        publish(ruleId);

        String bizNo = "PAY" + uuid();
        mvc.perform(signedPost(iface, body(bizNo, "2026-11-01", "100.00", "CNY", "0.00"), "it-" + UUID.randomUUID()))
                .andExpect(status().isAccepted());
        Long lineId = lineIdOf(bizNo + "|2026-11-01");
        Long targetId = targetIdOf(bizNo + "|2026-11-01");

        // 操作人超长（VARCHAR(64)）令历史插入失败：同事务的目标 CAS 与字段更新一并回滚
        mvc.perform(post("/api/v1/ingestion/interface-lines/" + lineId + "/correction")
                        .with(user("u".repeat(65))).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(correctionBody(bizNo, "55.55")))
                .andExpect(status().isInternalServerError());

        // 恢复请求前状态：版本/金额/历史全部不变
        assertThat(sourceVersionOf(bizNo + "|2026-11-01")).isEqualTo(1);
        assertThat(jdbcTemplate.queryForObject(
                "SELECT po.amount FROM tgt_pay_order po JOIN target_record tr ON tr.id = po.target_id "
                        + "WHERE tr.source_record_key = ?", java.math.BigDecimal.class, bizNo + "|2026-11-01"))
                .isEqualTo(new BigDecimal("100.00"));
        assertThat(jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM target_record_history WHERE target_record_id = ? AND operation = 'CORRECTION'",
                Integer.class, targetId)).isZero();
    }

    @Test
    void 并发更正CAS冲突_过期版本写者409且目标不受损() throws Exception {
        String iface = IFACES.get(9);
        ensureInterface(iface);
        Long ruleId = createRule(iface, true, null);
        addField(ruleId, "biz_no", "SOURCE_FIELD", "bizNo", null, null, "+1", false);
        addField(ruleId, "trans_date", "SOURCE_FIELD", "transDate", null, null, "+1", false);
        addField(ruleId, "amount", "SOURCE_FIELD", "amount", null, null, "+1", true);
        addField(ruleId, "accounting_date", "CONSTANT", null, "2026-01-31", null, "+1", false);
        publish(ruleId);

        String bizNo = "PAY" + uuid();
        mvc.perform(signedPost(iface, body(bizNo, "2026-11-01", "100.00", "CNY", "0.00"), "it-" + UUID.randomUUID()))
                .andExpect(status().isAccepted());
        Long lineId = lineIdOf(bizNo + "|2026-11-01");
        Long targetId = targetIdOf(bizNo + "|2026-11-01");

        // 确定性并发构造：并发写者先在独立事务推进 row_version 并持行锁不提交（模拟已抢先
        // 提交的并发更正）；更正请求阻塞在 CAS 行锁上，写者提交后其前置 row_version 已过期
        // → CAS 0 行 → 409（账务红线第 5 条），目标不受损
        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch lockHeld = new CountDownLatch(1);
        CountDownLatch releaseLock = new CountDownLatch(1);
        pool.submit(() -> {
            new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
                jdbcTemplate.update("UPDATE target_record SET row_version = row_version + 1 WHERE id = ?", targetId);
                lockHeld.countDown();
                try {
                    releaseLock.await();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            });
            return null;
        });
        lockHeld.await();

        Future<Integer> correction = pool.submit(() -> mvc.perform(
                        post("/api/v1/ingestion/interface-lines/" + lineId + "/correction")
                                .with(user("tester")).with(csrf())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(correctionBody(bizNo, "66.66")))
                .andReturn().getResponse().getStatus());
        // 更正请求到达 CAS 并阻塞在行锁上
        Thread.sleep(1000);
        releaseLock.countDown();

        assertThat(correction.get()).isEqualTo(409);
        pool.shutdown();
        // 目标不受损：版本/金额/历史保持请求前状态（并发写者的 row_version 推进在另一事务，
        // 本断言以更正链未产生任何写入为准）
        assertThat(jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM target_record_history WHERE target_record_id = ? AND operation = 'CORRECTION'",
                Integer.class, targetId)).isZero();
        assertThat(jdbcTemplate.queryForObject(
                "SELECT po.amount FROM tgt_pay_order po JOIN target_record tr ON tr.id = po.target_id "
                        + "WHERE tr.source_record_key = ?", java.math.BigDecimal.class, bizNo + "|2026-11-01"))
                .isEqualTo(new BigDecimal("100.00"));
        // 先成功完成一次更正（版本 1→2）：验证 CAS 语句本身的更新路径未被并发破坏
        mvc.perform(post("/api/v1/ingestion/interface-lines/" + lineId + "/correction")
                        .with(user("tester")).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(correctionBody(bizNo, "66.66")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.sourceVersion").value(2));
        assertThat(sourceVersionOf(bizNo + "|2026-11-01")).isEqualTo(2);
        assertThat(jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM target_record_history WHERE target_record_id = ? AND operation = 'CORRECTION'",
                Integer.class, targetId)).isEqualTo(1);
    }

    // ===== 更正端点认证（内部会话链 2，非 HMAC） =====

    @Test
    void 更正端点未认证拒绝() throws Exception {
        String iface = IFACES.get(2);
        ensureInterface(iface);
        // 未登录请求（无会话、带合法 CSRF）：链 2 authenticationEntryPoint 401
        mvc.perform(post("/api/v1/ingestion/interface-lines/1/correction")
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"amount\":\"1.00\"}"))
                .andExpect(status().isUnauthorized());
    }

    // ===== 测试辅助 =====

    /** 幂等创建接口并保证已发布：headerOrg(HEADER) + bizNo/transDate 唯一键 + amount/currency */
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
                code, "来源版本测试接口", null, "it-" + UUID.randomUUID())).id();
        interfaceDefService.addField(id, new InterfaceFieldDefCreateRequest(
                "headerOrg", "头组织", "HEADER", "CHAR", true, 16, null, null, false, null, 5, requestId()));
        interfaceDefService.addField(id, new InterfaceFieldDefCreateRequest(
                "bizNo", "业务单号", "LINE", "CHAR", true, 64, null, null, true, 1, 10, requestId()));
        interfaceDefService.addField(id, new InterfaceFieldDefCreateRequest(
                "transDate", "交易日期", "LINE", "DATE", true, null, null, null, true, 2, 20, requestId()));
        interfaceDefService.addField(id, new InterfaceFieldDefCreateRequest(
                "amount", "金额", "LINE", "DECIMAL", true, null, 2, null, false, null, 30, requestId()));
        interfaceDefService.addField(id, new InterfaceFieldDefCreateRequest(
                "currency", "币种", "LINE", "CHAR", true, 8, null, CURRENCY_VALUE_SET_CODE, false, null, 40, requestId()));
        interfaceReleaseService.publish(id, "tester");
    }

    private Long createRule(String iface, boolean updateExisting, Long filterGroupId) {
        Long interfaceId = jdbcTemplate.queryForObject(
                "SELECT id FROM interface_def WHERE code = ?", Long.class, iface);
        return dataRuleService.create(new DataRuleCreateRequest(
                randomCode(), "来源版本测试规则", null, interfaceId, "PAY_ORDER",
                filterGroupId, updateExisting, requestId())).id();
    }

    /** 标准四必输字段行（update_flag=false：更正仅递增版本，字段更新用例单独配旗标） */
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

    private void publish(Long ruleId) {
        dataRuleReleaseService.publish(ruleId, "tester");
    }

    /** 筛选组（amount GE 阈值），返回条件组 ID */
    private Long createFilterGroup(String threshold) {
        String code = randomCode();
        filterGroupMapper.insert(new FilterGroup(null, code, "来源版本测试筛选组",
                "AND", null, "DRAFT", LocalDate.of(2026, 1, 1), null, requestId(), null, null, null));
        Long groupId = filterGroupMapper.selectByCode(code).orElseThrow().id();
        filterConditionMapper.insert(new FilterCondition(null, groupId, "amount", "GE", threshold, 1, null, null, null));
        return groupId;
    }

    /** 主接口合规报文（headerOrg 头字段 + 行字段 bizNo/transDate/amount/currency） */
    private static String body(String bizNo, String transDate, String amount, String currency, String badAmount) {
        return """
                {"sourceSystem":"PAYMENT","header":{"headerOrg":"ORG01"},"records":[
                {"bizNo":"%s","transDate":"%s","amount":"%s","currency":"%s"}]}"""
                .formatted(bizNo, transDate, amount, currency);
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

    /** 全量更正体（record 结构与接收一致：发布版本行字段 fieldCode → 新值；bizNo 须与原键一致） */
    private static String correctionBody(String bizNo, String amount) {
        return "{\"bizNo\":\"%s\",\"transDate\":\"2026-11-01\",\"amount\":\"%s\",\"currency\":\"CNY\"}"
                .formatted(bizNo, amount);
    }

    /** 显式更正请求（内部会话认证链 2：user() + csrf()） */
    private MockHttpServletRequestBuilder correctionPost(Long lineId, String body) {
        return post("/api/v1/ingestion/interface-lines/" + lineId + "/correction")
                .with(user("tester")).with(csrf())
                .contentType(MediaType.APPLICATION_JSON)
                .content(body);
    }

    private Long lineIdOf(String sourceRecordKey) {
        return jdbcTemplate.queryForObject(
                "SELECT id FROM interface_line WHERE source_record_key = ?", Long.class, sourceRecordKey);
    }

    private Long targetIdOf(String sourceRecordKey) {
        return jdbcTemplate.queryForObject(
                "SELECT id FROM target_record WHERE source_record_key = ?", Long.class, sourceRecordKey);
    }

    private Integer sourceVersionOf(String sourceRecordKey) {
        return jdbcTemplate.queryForObject(
                "SELECT source_version FROM target_record WHERE source_record_key = ?", Integer.class, sourceRecordKey);
    }

    private int historyRows(String sourceRecordKey, String operation) {
        return jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM target_record_history WHERE target_record_id = ? AND operation = ?",
                Integer.class, targetIdOf(sourceRecordKey), operation);
    }

    /** 行级报文哈希（interface_line.payload_hash 列值，库端表达式计算） */
    private String linePayloadHash(String sourceRecordKey) {
        return jdbcTemplate.queryForObject(
                "SELECT payload_hash FROM interface_line WHERE source_record_key = ?", String.class, sourceRecordKey);
    }

    /** 库端哈希表达式（与 V14/V19 同源，测试期望值单源） */
    private String dbHash(String payload) {
        return jdbcTemplate.queryForObject(
                "SELECT encode(sha256(convert_to(?::jsonb::text, 'UTF8')), 'hex')", String.class, payload);
    }

    private static String requestId() {
        return "it-" + UUID.randomUUID();
    }

    private static String randomCode() {
        return "SV" + UUID.randomUUID().toString().replace("-", "").substring(0, 14).toUpperCase();
    }

    private static String uuid() {
        return UUID.randomUUID().toString().replace("-", "").substring(0, 12);
    }
}
