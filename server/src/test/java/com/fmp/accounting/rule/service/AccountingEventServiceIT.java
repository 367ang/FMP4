package com.fmp.accounting.rule.service;

import com.fmp.accounting.rule.api.AccountingEventActionRequest;
import com.fmp.accounting.rule.api.AccountingEventCreateRequest;
import com.fmp.accounting.rule.api.AccountingEventResponse;
import com.fmp.accounting.rule.api.AccountingEventUpdateRequest;
import com.fmp.accounting.rule.api.EventSourceCreateRequest;
import com.fmp.accounting.rule.api.EventSourceResponse;
import com.fmp.accounting.rule.api.ReleaseResponse;
import com.fmp.accounting.rule.api.SubEventCreateRequest;
import com.fmp.accounting.rule.api.SubEventResponse;
import com.fmp.accounting.rule.api.SubEventUpdateRequest;
import com.fmp.accounting.rule.domain.EventSource;
import com.fmp.accounting.shared.api.BizException;
import com.fmp.accounting.shared.support.TestDb;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIf;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.DockerClientFactory;
import org.testcontainers.containers.PostgreSQLContainer;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 会计事件与子事件集成测试（P4-02BE，真实 PostgreSQL：Docker Testcontainers 优先、本地专属库回退）。
 *
 * <p>覆盖包 02 DoD：事件与来源一对一、子事件四字段完整（概要设计 §5.3）、冲销事件三属性配置
 * 与冻结校验（缺引用/引用未冻结/引用冲销事件/关联键两侧字段存在于各自逻辑视图/类型相容/
 * 无借贷结构校验即复制语义直通）、冲销事件冻结后不可改、冻结三属性连同子事件内联 rule_release、
 * 历史快照按原版本可解释、删除保护（被冲销引用的正向事件不可删）。
 */
@SpringBootTest
@EnabledIf(value = "com.fmp.accounting.rule.service.AccountingEventServiceIT#isAvailable",
        disabledReason = "本机无 Docker 且未启用 EVENT_SOURCE_IT_LOCAL_PG，跳过集成测试")
class AccountingEventServiceIT {

    private static final ObjectMapper JSON = new ObjectMapper();

    private static PostgreSQLContainer<?> postgres;

    @BeforeAll
    static void startContainer() {
        if (!useLocalPg() && dockerAvailable()) {
            postgres = new PostgreSQLContainer<>("postgres:16-alpine");
            postgres.start();
        }
    }

    @AfterAll
    static void stopContainer() {
        if (postgres != null) {
            postgres.stop();
        }
    }

    static boolean isAvailable() {
        return useLocalPg() || dockerAvailable();
    }

    private static boolean useLocalPg() {
        return "true".equalsIgnoreCase(System.getenv("EVENT_SOURCE_IT_LOCAL_PG"));
    }

    private static boolean dockerAvailable() {
        try {
            return DockerClientFactory.instance().isDockerAvailable();
        } catch (Throwable t) {
            return false;
        }
    }

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry r) {
        if (useLocalPg()) {
            TestDb.apply(r);
        } else {
            r.add("spring.datasource.url", postgres::getJdbcUrl);
            r.add("spring.datasource.username", postgres::getUsername);
            r.add("spring.datasource.password", postgres::getPassword);
        }
        r.add("fmp.event-source.sql.timeout-seconds", () -> "5");
    }

    @Autowired
    private AccountingEventService accountingEventService;

    @Autowired
    private EventSourceService eventSourceService;

    @Autowired
    private com.fmp.accounting.masterdata.service.VoucherTemplateService voucherTemplateService;

    @Autowired
    private com.fmp.accounting.rule.service.AccountingClassService accountingClassService;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    // ===== 事件创建：一对一/幂等/字段映射校验 =====

    @Test
    void 事件创建一对一约束与幂等与字段校验() {
        Long sourceId = createSource(esCode(), "v_tgt_pay_order");
        String reqId = requestId();
        AccountingEventResponse created = accountingEventService.create(new AccountingEventCreateRequest(
                evCode(), "付款单成交入账", null, sourceId,
                "trans_date", "accounting_status", "remark", "biz_no",
                false, null, null, null,
                LocalDate.of(2026, 1, 1), null, reqId));
        assertThat(created.status()).isEqualTo("DRAFT");
        assertThat(created.subEvents()).isEmpty();

        // 幂等重放：同一 requestId 返回首次结果
        AccountingEventResponse replayed = accountingEventService.create(new AccountingEventCreateRequest(
                evCode(), "重放", null, sourceId,
                "trans_date", "accounting_status", "remark", "biz_no",
                false, null, null, null,
                LocalDate.of(2026, 1, 1), null, reqId));
        assertThat(replayed.id()).isEqualTo(created.id());

        // 一对一：同一来源第二个事件拒绝
        assertThatThrownBy(() -> accountingEventService.create(new AccountingEventCreateRequest(
                evCode(), "第二事件", null, sourceId,
                "trans_date", "accounting_status", "remark", "biz_no",
                false, null, null, null,
                LocalDate.of(2026, 1, 1), null, requestId())))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getCode())
                .isEqualTo("RULE_ACCOUNTING_EVENT_SOURCE_BOUND");

        // 字段映射不在来源视图列：拒绝（不手输列名）——用独立来源（一对一绑定后同源不可再建）
        Long freshSourceId = createSource(esCode(), "v_tgt_pay_order");
        assertThatThrownBy(() -> accountingEventService.create(new AccountingEventCreateRequest(
                evCode(), "错字段", null, freshSourceId,
                "not_exist_column", "accounting_status", "remark", "biz_no",
                false, null, null, null,
                LocalDate.of(2026, 1, 1), null, requestId())))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getCode())
                .isEqualTo("RULE_ACCOUNTING_EVENT_FIELD_NOT_IN_VIEW");

        // 正向事件不允许配置冲销三属性——用独立来源（一对一绑定后同源不可再建）
        Long attrSourceId = createSource(esCode(), "v_tgt_pay_order");
        assertThatThrownBy(() -> accountingEventService.create(new AccountingEventCreateRequest(
                evCode(), "正向带冲销属性", null, attrSourceId,
                "trans_date", "accounting_status", "remark", "biz_no",
                false, created.id(), "order_no", "biz_no",
                LocalDate.of(2026, 1, 1), null, requestId())))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getCode())
                .isEqualTo("RULE_ACCOUNTING_EVENT_REVERSE_ATTRS_NOT_ALLOWED");

        // 视图列元数据端点（字段选择走元数据）
        assertThat(accountingEventService.listViewColumns("v_tgt_pay_order"))
                .extracting("columnName")
                .contains("target_id", "biz_no", "amount", "trans_date");
        assertThatThrownBy(() -> accountingEventService.listViewColumns("target_record"))
                .isInstanceOf(BizException.class);
    }

    // ===== 冲销事件三属性：保存拦截 + 冻结校验 =====

    @Test
    void 冲销事件三属性保存拦截与冻结校验() throws Exception {
        Long forwardId = createFrozenForwardEvent();
        Long cancelSourceId = createSource(esCode(), "v_tgt_pay_order_cancel");

        // 保存拦截：冲销事件缺正向引用 / 缺关联键
        assertThatThrownBy(() -> accountingEventService.create(new AccountingEventCreateRequest(
                evCode(), "缺引用", null, cancelSourceId,
                "cancel_date", "accounting_status", "remark", "cancel_biz_no",
                true, null, "order_no", "biz_no",
                LocalDate.of(2026, 1, 1), null, requestId())))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getCode())
                .isEqualTo("RULE_ACCOUNTING_EVENT_FORWARD_REQUIRED");
        assertThatThrownBy(() -> accountingEventService.create(new AccountingEventCreateRequest(
                evCode(), "缺关联键", null, cancelSourceId,
                "cancel_date", "accounting_status", "remark", "cancel_biz_no",
                true, forwardId, null, null,
                LocalDate.of(2026, 1, 1), null, requestId())))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getCode())
                .isEqualTo("RULE_ACCOUNTING_EVENT_KEY_MAP_REQUIRED");

        // 冻结校验 ①：正向事件引用不存在（ID 造一个不存在的值）
        AccountingEventResponse badForward = accountingEventService.create(new AccountingEventCreateRequest(
                evCode(), "引用不存在", null, cancelSourceId,
                "cancel_date", "accounting_status", "remark", "cancel_biz_no",
                true, 999999999L, "order_no", "biz_no",
                LocalDate.of(2026, 1, 1), null, requestId()));
        assertThat(accountingEventService.validate(badForward.id()))
                .anyMatch(e -> e.contains("正向事件引用不存在"));

        // 冻结校验 ①：引用未冻结的正向事件
        Long draftForwardId = createSource(esCode(), "v_tgt_pay_order");
        Long draftForwardEventId = accountingEventService.create(new AccountingEventCreateRequest(
                evCode(), "未冻结正向", null, draftForwardId,
                "trans_date", "accounting_status", "remark", "biz_no",
                false, null, null, null,
                LocalDate.of(2026, 1, 1), null, requestId())).id();
        AccountingEventResponse unFrozenForward = accountingEventService.create(new AccountingEventCreateRequest(
                evCode(), "引用未冻结", null, createSource(esCode(), "v_tgt_pay_order_cancel"),
                "cancel_date", "accounting_status", "remark", "cancel_biz_no",
                true, draftForwardEventId, "order_no", "biz_no",
                LocalDate.of(2026, 1, 1), null, requestId()));
        assertThat(accountingEventService.validate(unFrozenForward.id()))
                .anyMatch(e -> e.contains("已冻结"));

        // 冻结校验 ②：关联键两侧类型不相容（B.cancel_date DATE vs A.biz_no character varying）
        AccountingEventResponse incompatible = accountingEventService.create(new AccountingEventCreateRequest(
                evCode(), "类型不相容", null, createSource(esCode(), "v_tgt_pay_order_cancel"),
                "cancel_date", "accounting_status", "remark", "cancel_biz_no",
                true, forwardId, "cancel_date", "biz_no",
                LocalDate.of(2026, 1, 1), null, requestId()));
        assertThat(accountingEventService.validate(incompatible.id()))
                .anyMatch(e -> e.contains("类型不相容"));

        // 合法冲销事件（B.order_no CHAR vs A.biz_no CHAR 同族）冻结通过且三属性内联快照
        AccountingEventResponse valid = accountingEventService.create(new AccountingEventCreateRequest(
                evCode(), "取消冲销事件", null, createSource(esCode(), "v_tgt_pay_order_cancel"),
                "cancel_date", "accounting_status", "remark", "cancel_biz_no",
                true, forwardId, "order_no", "biz_no",
                LocalDate.of(2026, 1, 1), null, requestId()));
        accountingEventService.addSubEvent(valid.id(), new SubEventCreateRequest(
                "取消子事件", null, "target_id", null, "cancel_biz_no", "cancel_date", 10));
        ReleaseResponse frozen = accountingEventService.freeze(valid.id(), "tester");
        assertThat(frozen.configType()).isEqualTo("accounting_event");

        JsonNode content = JSON.readTree(frozen.contentJson());
        assertThat(content.get("reverseBaseOriginal").asBoolean()).isTrue();
        assertThat(content.get("reverseKeyBField").asText()).isEqualTo("order_no");
        assertThat(content.get("reverseKeyAField").asText()).isEqualTo("biz_no");
        assertThat(content.get("subEvents")).hasSize(1);
        JsonNode dependency = JSON.readTree(frozen.dependencyJson());
        assertThat(dependency.get("forwardEvent").get("baseView").asText()).isEqualTo("v_tgt_pay_order");
        assertThat(dependency.get("viewColumns").get("v_tgt_pay_order_cancel")).isNotNull();

        // 冻结后不可改（冲销事件三属性 + 子事件）
        assertThatThrownBy(() -> accountingEventService.update(valid.id(), new AccountingEventUpdateRequest(
                "改名", null, "cancel_date", "accounting_status", "remark", "cancel_biz_no",
                true, forwardId, "order_no", "biz_no",
                LocalDate.of(2026, 1, 1), null, accountingEventService.get(valid.id()).rowVersion())))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getCode())
                .isEqualTo("RULE_ACCOUNTING_EVENT_FROZEN");
        assertThatThrownBy(() -> accountingEventService.addSubEvent(valid.id(), new SubEventCreateRequest(
                "冻结后新增", null, "target_id", null, "cancel_biz_no", "cancel_date", 20)))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getCode())
                .isEqualTo("RULE_ACCOUNTING_EVENT_FROZEN");
    }

    // ===== 正向事件冻结（快照/子事件/历史版本可解释） =====

    @Test
    void 正向事件冻结子事件内联与历史快照可解释() throws Exception {
        Long sourceId = createSource(esCode(), "v_tgt_pay_order");
        AccountingEventResponse created = accountingEventService.create(new AccountingEventCreateRequest(
                evCode(), "付款单成交入账", null, sourceId,
                "trans_date", "accounting_status", "remark", "biz_no",
                false, null, null, null,
                LocalDate.of(2026, 1, 1), null, requestId()));
        // 冻结校验：无子事件拒绝
        assertThat(accountingEventService.validate(created.id()))
                .anyMatch(e -> e.contains("子事件"));
        // 子事件字段不在视图列：保存即拒绝（不手输列名）
        assertThatThrownBy(() -> accountingEventService.addSubEvent(created.id(), new SubEventCreateRequest(
                "坏字段子事件", null, "not_exist_column", null, "biz_no", "trans_date", 10)))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getCode())
                .isEqualTo("RULE_ACCOUNTING_EVENT_FIELD_NOT_IN_VIEW");
        SubEventResponse good = accountingEventService.addSubEvent(created.id(), new SubEventCreateRequest(
                "标准子事件", null, "target_id", null, "biz_no", "trans_date", 20));
        // 子事件名称事件内唯一
        assertThatThrownBy(() -> accountingEventService.addSubEvent(created.id(), new SubEventCreateRequest(
                "标准子事件", null, "target_id", null, "biz_no", "trans_date", 30)))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getCode())
                .isEqualTo("RULE_SUB_EVENT_NAME_DUPLICATED");
        // 03BE 起正向冻结需分类+必输覆盖：补分类/规则/取值行
        Long templateId = voucherTemplateService.create(new com.fmp.accounting.masterdata.api.VoucherTemplateCreateRequest(
                "VT-" + UUID.randomUUID().toString().replace("-", "").substring(0, 8).toUpperCase(),
                "正向冻结凭证表", null, LocalDate.of(2026, 1, 1), null, requestId())).id();
        voucherTemplateService.addField(templateId, new com.fmp.accounting.masterdata.api.VoucherTemplateFieldCreateRequest(
                "VALUE1", "金额", "DECIMAL", true, null, 2, "SUM", false, 10));
        Long classId = accountingClassService.create(new com.fmp.accounting.rule.api.AccountingClassCreateRequest(
                clsCode(), "正向分类", null, created.id(), good.id(), templateId, null,
                LocalDate.of(2026, 1, 1), null, requestId())).id();
        Long ruleId = accountingClassService.addRule(classId, new com.fmp.accounting.rule.api.AccountingRuleRequest(
                ruleCode(), "正向分录", null, null, 10, LocalDate.of(2026, 1, 1), null, requestId())).id();
        accountingClassService.addFieldLine(classId, ruleId, new com.fmp.accounting.rule.api.AccountingRuleFieldRequest(
                "VALUE1", "SOURCE_FIELD", "amount", null, null, "+1", 0));
        ReleaseResponse v1 = accountingEventService.freeze(created.id(), "tester");
        JsonNode content = JSON.readTree(v1.contentJson());
        assertThat(content.get("baseView").asText()).isEqualTo("v_tgt_pay_order");
        assertThat(content.get("subEvents")).hasSize(1);
        assertThat(content.get("subEvents").get(0).get("primaryKeyField").asText()).isEqualTo("target_id");
        assertThat(content.get("classes")).hasSize(1);

        // 解冻 → 改字段 → 再冻结 v2：v1 快照不变（历史快照按原版本可解释，红线第 4 条）
        accountingEventService.unfreeze(created.id(), null);
        accountingEventService.update(created.id(), new AccountingEventUpdateRequest(
                "付款单成交入账", null, "trans_date", "accounting_status", "remark", "biz_no",
                false, null, null, null,
                LocalDate.of(2026, 2, 1), null, accountingEventService.get(created.id()).rowVersion()));
        ReleaseResponse v2 = accountingEventService.freeze(created.id(), "tester");
        assertThat(v2.versionNo()).isEqualTo(2);
        List<ReleaseResponse> releases = accountingEventService.listReleases(created.id());
        assertThat(releases).extracting(ReleaseResponse::versionNo).containsExactly(2, 1);
        assertThat(JSON.readTree(releases.get(1).contentJson()).get("effectiveFrom").asText())
                .isEqualTo("2026-01-01");
        assertThat(releases.get(1).contentJson()).isEqualTo(v1.contentJson());
    }

    // ===== 删除保护：被冲销引用的正向事件不可删 =====

    @Test
    void 被冲销引用的正向事件不可删() {
        // 未冻结的正向事件被冲销事件引用：删除时先撞引用保护（已冻结事件先被 FROZEN 拦）
        Long forwardSourceId = createSource(esCode(), "v_tgt_pay_order");
        Long forwardId = accountingEventService.create(new AccountingEventCreateRequest(
                evCode(), "引用保护正向", null, forwardSourceId,
                "trans_date", "accounting_status", "remark", "biz_no",
                false, null, null, null,
                LocalDate.of(2026, 1, 1), null, requestId())).id();
        Long cancelSourceId = createSource(esCode(), "v_tgt_pay_order_cancel");
        AccountingEventResponse reverseEvent = accountingEventService.create(new AccountingEventCreateRequest(
                evCode(), "引用保护", null, cancelSourceId,
                "cancel_date", "accounting_status", "remark", "cancel_biz_no",
                true, forwardId, "order_no", "biz_no",
                LocalDate.of(2026, 1, 1), null, requestId()));
        assertThatThrownBy(() -> accountingEventService.delete(forwardId))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getCode())
                .isEqualTo("RULE_ACCOUNTING_EVENT_REFERENCED");

        // 未被引用的 DRAFT 事件可删（连带子事件）
        Long sourceId = createSource(esCode(), "v_tgt_pay_order");
        AccountingEventResponse deletable = accountingEventService.create(new AccountingEventCreateRequest(
                evCode(), "可删事件", null, sourceId,
                "trans_date", "accounting_status", "remark", "biz_no",
                false, null, null, null,
                LocalDate.of(2026, 1, 1), null, requestId()));
        accountingEventService.addSubEvent(deletable.id(), new SubEventCreateRequest(
                "待删子事件", null, "target_id", null, "biz_no", "trans_date", 10));
        accountingEventService.delete(deletable.id());
        assertThatThrownBy(() -> accountingEventService.get(deletable.id()))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getCode())
                .isEqualTo("RULE_ACCOUNTING_EVENT_NOT_FOUND");
        assertThat(reverseEvent.id()).isNotNull();
    }

    // ===== 列表排序契约（ADR-0010，真实 PG 排序结果断言）=====

    @Test
    void 列表排序白名单升降序与默认序() {
        String prefix = "EVS_" + UUID.randomUUID().toString().replace("-", "").substring(0, 8).toUpperCase();
        String codeA = prefix + "_A";
        String codeB = prefix + "_B";
        String codeC = prefix + "_C";
        // 编码序与名称序刻意错开：编码升序 A,B,C；名称（CC,BB,AA）对应 A,B,C
        // 事件与来源一对一约束：三个事件各绑定独立来源
        accountingEventService.create(new AccountingEventCreateRequest(
                codeA, "CC", null, createSource(esCode(), "v_tgt_pay_order"), "trans_date", "accounting_status", "remark", "biz_no",
                false, null, null, null, LocalDate.of(2026, 1, 1), null, requestId()));
        accountingEventService.create(new AccountingEventCreateRequest(
                codeB, "BB", null, createSource(esCode(), "v_tgt_pay_order"), "trans_date", "accounting_status", "remark", "biz_no",
                false, null, null, null, LocalDate.of(2026, 1, 1), null, requestId()));
        accountingEventService.create(new AccountingEventCreateRequest(
                codeC, "AA", null, createSource(esCode(), "v_tgt_pay_order"), "trans_date", "accounting_status", "remark", "biz_no",
                false, null, null, null, LocalDate.of(2026, 1, 1), null, requestId()));

        var pageRequest = new com.fmp.accounting.shared.api.PageRequest();
        pageRequest.setPage(1);
        pageRequest.setPageSize(50);

        // 全空 = 默认编码序（与未引入排序参数前一致）
        assertThat(accountingEventService.page(prefix, null, null, null, pageRequest).list())
                .extracting(AccountingEventResponse::code).containsExactly(codeA, codeB, codeC);

        // 编码/名称升降序（名称序与编码序错开，证明排序确实生效）
        assertThat(accountingEventService.page(prefix, null, "code", "desc", pageRequest).list())
                .extracting(AccountingEventResponse::code).containsExactly(codeC, codeB, codeA);
        assertThat(accountingEventService.page(prefix, null, "name", "asc", pageRequest).list())
                .extracting(AccountingEventResponse::code).containsExactly(codeC, codeB, codeA);
        assertThat(accountingEventService.page(prefix, null, "name", "desc", pageRequest).list())
                .extracting(AccountingEventResponse::code).containsExactly(codeA, codeB, codeC);

        // 更新时间升/降序（并列时间次序不保证，断言整体有序）
        assertThat(accountingEventService.page(prefix, null, "updatedAt", "asc", pageRequest).list())
                .extracting(AccountingEventResponse::updatedAt).isSorted();
        assertThat(accountingEventService.page(prefix, null, "updatedAt", "desc", pageRequest).list())
                .extracting(AccountingEventResponse::updatedAt)
                .isSortedAccordingTo(java.util.Comparator.reverseOrder());

        // 白名单外值失败安全：落入默认编码序
        assertThat(accountingEventService.page(prefix, null, "bogus", "desc", pageRequest).list())
                .extracting(AccountingEventResponse::code).containsExactly(codeA, codeB, codeC);
    }

    // ===== 私有辅助 =====

    /** 造一个已冻结的正向事件（绑定 v_tgt_pay_order 来源；03BE 起正向冻结需分类+必输覆盖） */
    private Long createFrozenForwardEvent() {
        Long sourceId = createSource(esCode(), "v_tgt_pay_order");
        AccountingEventResponse forward = accountingEventService.create(new AccountingEventCreateRequest(
                evCode(), "正向成交事件", null, sourceId,
                "trans_date", "accounting_status", "remark", "biz_no",
                false, null, null, null,
                LocalDate.of(2026, 1, 1), null, requestId()));
        Long subEventId = accountingEventService.addSubEvent(forward.id(), new SubEventCreateRequest(
                "正向子事件", null, "target_id", null, "biz_no", "trans_date", 10)).id();
        Long templateId = voucherTemplateService.create(new com.fmp.accounting.masterdata.api.VoucherTemplateCreateRequest(
                "VT-" + UUID.randomUUID().toString().replace("-", "").substring(0, 8).toUpperCase(),
                "正向冻结凭证表", null, LocalDate.of(2026, 1, 1), null, requestId())).id();
        voucherTemplateService.addField(templateId, new com.fmp.accounting.masterdata.api.VoucherTemplateFieldCreateRequest(
                "VALUE1", "金额", "DECIMAL", true, null, 2, "SUM", false, 10));
        Long classId = accountingClassService.create(new com.fmp.accounting.rule.api.AccountingClassCreateRequest(
                clsCode(), "正向分类", null, forward.id(), subEventId, templateId, null,
                LocalDate.of(2026, 1, 1), null, requestId())).id();
        Long ruleId = accountingClassService.addRule(classId, new com.fmp.accounting.rule.api.AccountingRuleRequest(
                ruleCode(), "正向分录", null, null, 10, LocalDate.of(2026, 1, 1), null, requestId())).id();
        accountingClassService.addFieldLine(classId, ruleId, new com.fmp.accounting.rule.api.AccountingRuleFieldRequest(
                "VALUE1", "SOURCE_FIELD", "amount", null, null, "+1", 0));
        accountingEventService.freeze(forward.id(), "tester");
        return forward.id();
    }

    private Long createSource(String code, String baseView) {
        // target_type 取视图名去 v_tgt_ 前缀大写（PAY_ORDER/PAY_ORDER_CANCEL 均按注册视图放宽）
        String targetType = baseView.replaceFirst("(?i)v_tgt_", "").toUpperCase();
        EventSourceResponse source = eventSourceService.create(new EventSourceCreateRequest(
                code, "来源-" + baseView, null, EventSource.MODE_TARGET_TABLE, targetType,
                baseView, null, null, requestId()));
        return source.id();
    }

    private static String esCode() {
        return "ES-" + UUID.randomUUID().toString().replace("-", "").substring(0, 16).toUpperCase();
    }

    private static String clsCode() {
        return "CLS-" + UUID.randomUUID().toString().replace("-", "").substring(0, 14).toUpperCase();
    }

    private static String ruleCode() {
        return "R-" + UUID.randomUUID().toString().replace("-", "").substring(0, 14).toUpperCase();
    }

    private static String evCode() {
        return "EV-" + UUID.randomUUID().toString().replace("-", "").substring(0, 16).toUpperCase();
    }

    private static String requestId() {
        return "req-" + UUID.randomUUID();
    }
}
