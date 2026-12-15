package com.fmp.accounting.rule.service;

import com.fmp.accounting.masterdata.api.ValueSetCreateRequest;
import com.fmp.accounting.masterdata.api.ValueSetItemCreateRequest;
import com.fmp.accounting.masterdata.api.VoucherTemplateCreateRequest;
import com.fmp.accounting.masterdata.api.VoucherTemplateFieldCreateRequest;
import com.fmp.accounting.masterdata.service.ValueSetService;
import com.fmp.accounting.masterdata.service.VoucherTemplateService;
import com.fmp.accounting.rule.api.AccountingClassCreateRequest;
import com.fmp.accounting.rule.api.AccountingClassResponse;
import com.fmp.accounting.rule.api.AccountingClassUpdateRequest;
import com.fmp.accounting.rule.api.AccountingEventCreateRequest;
import com.fmp.accounting.rule.api.AccountingEventResponse;
import com.fmp.accounting.rule.api.AccountingRuleFieldRequest;
import com.fmp.accounting.rule.api.AccountingRuleFieldResponse;
import com.fmp.accounting.rule.api.AccountingRuleRequest;
import com.fmp.accounting.rule.api.AccountingRuleResponse;
import com.fmp.accounting.rule.api.EventSourceCreateRequest;
import com.fmp.accounting.rule.api.EventSourceResponse;
import com.fmp.accounting.rule.api.MappingDefCreateRequest;
import com.fmp.accounting.rule.api.MappingItemCreateRequest;
import com.fmp.accounting.rule.api.ReleaseResponse;
import com.fmp.accounting.rule.api.SubEventCreateRequest;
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
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 会计分类与分录规则集成测试（P4-03BE，真实 PostgreSQL：Docker Testcontainers 优先、专属库回退）。
 *
 * <p>覆盖包 03 DoD：分类唯一性（事件级预览零命中/多命中/唯一命中，概要设计 §5.3 执行时记失败
 * 不取第一条）、必输覆盖（凭证表必输字段取值行并集）、有效期与引用约束、事件级快照不可变
 * （分类/分录/映射/值集/凭证表结构内联）、解冻复制不改历史、预览不写正式账、复制/停用/删除。
 */
@SpringBootTest
@EnabledIf(value = "com.fmp.accounting.rule.service.AccountingClassServiceIT#isAvailable",
        disabledReason = "本机无 Docker 且未启用 EVENT_SOURCE_IT_LOCAL_PG，跳过集成测试")
class AccountingClassServiceIT {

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
    private AccountingClassService accountingClassService;

    @Autowired
    private AccountingEventService accountingEventService;

    @Autowired
    private EventSourceService eventSourceService;

    @Autowired
    private FilterGroupService filterGroupService;

    @Autowired
    private VoucherTemplateService voucherTemplateService;

    @Autowired
    private com.fmp.accounting.rule.service.MappingDefService mappingDefService;

    @Autowired
    private ValueSetService valueSetService;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    // ===== 创建约束 + 必输覆盖 + 绑定身份不可变 =====

    @Test
    void 分类创建约束与必输覆盖校验() {
        Long sourceId = createSource("v_tgt_pay_order");
        Long eventId = createPositiveEvent(sourceId, "分类约束事件");
        Long subEventId = firstSubEvent(eventId);
        Long templateId = createTemplate();
        Long filterId = createAmountFilter("GT", "100.00");

        // 冲销事件不允许配置分类（后端约束，ADR-0006）
        Long cancelSourceId = createSource("v_tgt_pay_order_cancel");
        AccountingEventResponse reverseEvent = accountingEventService.create(new AccountingEventCreateRequest(
                evCode(), "取消冲销", null, cancelSourceId,
                "cancel_date", "accounting_status", "remark", "cancel_biz_no",
                true, eventId, "order_no", "biz_no",
                LocalDate.of(2026, 1, 1), null, requestId()));
        assertThatThrownBy(() -> accountingClassService.create(new AccountingClassCreateRequest(
                clsCode(), "冲销分类", null, reverseEvent.id(), subEventId, templateId, filterId,
                LocalDate.of(2026, 1, 1), null, requestId())))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getCode())
                .isEqualTo("RULE_ACCOUNTING_CLASS_REVERSE_EVENT_NOT_ALLOWED");

        // 子事件不属于该事件
        Long otherEventId = createPositiveEvent(createSource("v_tgt_pay_order"), "其他事件");
        Long otherSubEventId = firstSubEvent(otherEventId);
        assertThatThrownBy(() -> accountingClassService.create(new AccountingClassCreateRequest(
                clsCode(), "错子事件", null, eventId, otherSubEventId, templateId, filterId,
                LocalDate.of(2026, 1, 1), null, requestId())))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getCode())
                .isEqualTo("RULE_ACCOUNTING_CLASS_SUB_EVENT_MISMATCH");

        // 筛选组不存在
        assertThatThrownBy(() -> accountingClassService.create(new AccountingClassCreateRequest(
                clsCode(), "错筛选组", null, eventId, subEventId, templateId, 999999999L,
                LocalDate.of(2026, 1, 1), null, requestId())))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getCode())
                .isEqualTo("RULE_ACCOUNTING_CLASS_FILTER_GROUP_NOT_FOUND");

        // 分类 + 规则 + 取值行：必输字段 VALUE1 无取值 → 校验拒绝；补齐后通过
        AccountingClassResponse cls = accountingClassService.create(new AccountingClassCreateRequest(
                clsCode(), "标准分类", null, eventId, subEventId, templateId, filterId,
                LocalDate.of(2026, 1, 1), null, requestId()));
        AccountingRuleResponse rule = accountingClassService.addRule(cls.id(), new AccountingRuleRequest(
                ruleCode(), "标准分录", null, null, 10,
                LocalDate.of(2026, 1, 1), null, requestId()));
        accountingClassService.addFieldLine(cls.id(), rule.id(), new AccountingRuleFieldRequest(
                "VALUE2", "SOURCE_FIELD", "biz_no", null, null, "+1", 0));
        assertThat(accountingClassService.validate(cls.id()))
                .anyMatch(e -> e.contains("VALUE1"));
        accountingClassService.addFieldLine(cls.id(), rule.id(), new AccountingRuleFieldRequest(
                "VALUE1", "SOURCE_FIELD", "amount", null, null, "+1", 0));
        assertThat(accountingClassService.validate(cls.id())).isEmpty();

        // 取值行字段不在凭证表：拒绝（不手输）
        assertThatThrownBy(() -> accountingClassService.addFieldLine(cls.id(), rule.id(),
                new AccountingRuleFieldRequest("NO_SUCH_FIELD", "SOURCE_FIELD", "biz_no", null, null, "+1", 1)))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getCode())
                .isEqualTo("RULE_ACCOUNTING_RULE_FIELD_NOT_IN_TEMPLATE");

        // 绑定身份不可变（BR-C3）：更新仅覆盖可编辑字段，子事件/凭证表绑定不变
        AccountingClassResponse updated = accountingClassService.update(cls.id(), new AccountingClassUpdateRequest(
                "标准分类-改", null, filterId, LocalDate.of(2026, 2, 1), null, updatedRowVersion(cls.id())));
        assertThat(updated.subEventId()).isEqualTo(cls.subEventId());
        assertThat(updated.voucherTemplateId()).isEqualTo(cls.voucherTemplateId());
    }

    // ===== 场景命中预览（唯一/多命中）+ 事件级全链快照不可变 =====

    @Test
    void 场景命中预览与事件级快照不可变() throws Exception {
        Long sourceId = createSource("v_tgt_pay_order");
        Long eventId = createPositiveEvent(sourceId, "预览事件");
        Long subEventId = firstSubEvent(eventId);
        Long templateId = createTemplate();
        EventSourceItData.createTargetRow(jdbcTemplate, bizNo(), "2026-11-20", "50.00", "PAY");
        EventSourceItData.createTargetRow(jdbcTemplate, bizNo(), "2026-11-21", "150.00", "PAY");
        EventSourceItData.createTargetRow(jdbcTemplate, bizNo(), "2026-11-21", "250.00", "REC");

        Long filterA = createAmountFilter("GT", "100.00");
        Long filterB = createAmountFilter("LE", "100.00");
        Long filterC = createAmountFilter("GT", "50.00");

        // 映射 + 值集造数（VALUESET 映射：凭证字段 VALUE2 经映射取值）
        Long valueSetId = valueSetService.create(new ValueSetCreateRequest(
                "VS-" + uuid8(), "方向值集", null, "FREE",
                LocalDate.of(2026, 1, 1), null, requestId())).id();
        valueSetService.addItem(valueSetId, new ValueSetItemCreateRequest(
                "PAY", "付款", 10, true, LocalDate.of(2026, 1, 1), null));
        valueSetService.addItem(valueSetId, new ValueSetItemCreateRequest(
                "REC", "收款", 20, true, LocalDate.of(2026, 1, 1), null));
        Long mappingId = mappingDefService.create(new MappingDefCreateRequest(
                "MAP-" + uuid8(), "方向映射", LocalDate.of(2026, 1, 1), null, requestId())).id();
        mappingDefService.addItem(mappingId, new MappingItemCreateRequest(
                "VALUE2", "VALUESET", "direction", null, valueSetId, "+", 0, 10));

        // 排序断言依赖确定编码序：三个分类共用同一前缀、后缀 A/B/C 固定相对次序
        String sortCodePrefix = "CLS-" + uuid8() + "-";
        AccountingClassResponse classA = accountingClassService.create(new AccountingClassCreateRequest(
                sortCodePrefix + "A", "大额场景", null, eventId, subEventId, templateId, filterA,
                LocalDate.of(2026, 1, 1), null, requestId()));
        AccountingRuleResponse ruleA = accountingClassService.addRule(classA.id(), new AccountingRuleRequest(
                ruleCode(), "大额分录", null, null, 10, LocalDate.of(2026, 1, 1), null, requestId()));
        accountingClassService.addFieldLine(classA.id(), ruleA.id(), new AccountingRuleFieldRequest(
                "VALUE1", "SOURCE_FIELD", "amount", null, null, "+1", 0));
        accountingClassService.addFieldLine(classA.id(), ruleA.id(), new AccountingRuleFieldRequest(
                "VALUE2", "MAPPING", null, mappingId, null, "+1", 0));
        AccountingClassResponse classB = accountingClassService.create(new AccountingClassCreateRequest(
                sortCodePrefix + "B", "小额场景", null, eventId, subEventId, templateId, filterB,
                LocalDate.of(2026, 1, 1), null, requestId()));
        AccountingRuleResponse ruleB = accountingClassService.addRule(classB.id(), new AccountingRuleRequest(
                ruleCode(), "小额分录", null, null, 10, LocalDate.of(2026, 1, 1), null, requestId()));
        accountingClassService.addFieldLine(classB.id(), ruleB.id(), new AccountingRuleFieldRequest(
                "VALUE1", "SOURCE_FIELD", "amount", null, null, "+1", 0));
        // 重叠分类 C（与 A 条件重叠：150/250 行多命中）
        AccountingClassResponse classC = accountingClassService.create(new AccountingClassCreateRequest(
                sortCodePrefix + "C", "重叠场景", null, eventId, subEventId, templateId, filterC,
                LocalDate.of(2026, 1, 1), null, requestId()));
        AccountingRuleResponse ruleC = accountingClassService.addRule(classC.id(), new AccountingRuleRequest(
                ruleCode(), "重叠分录", null, null, 10, LocalDate.of(2026, 1, 1), null, requestId()));
        accountingClassService.addFieldLine(classC.id(), ruleC.id(), new AccountingRuleFieldRequest(
                "VALUE1", "SOURCE_FIELD", "amount", null, null, "+1", 0));

        // 事件级预览：唯一命中（50→B）、多命中（150/250→A+C 记失败不取第一条）
        var preview = accountingClassService.preview(eventId,
                new com.fmp.accounting.rule.api.EventClassPreviewRequest(null));
        assertThat(preview.totalRows()).isGreaterThanOrEqualTo(3);
        long multi = preview.rows().stream().filter(r -> r.errors().stream()
                .anyMatch(e -> e.contains("多命中"))).count();
        assertThat(multi).isGreaterThanOrEqualTo(2);
        var single = preview.rows().stream()
                .filter(r -> r.voucher().containsKey("VALUE1"))
                .filter(r -> Double.parseDouble(r.voucher().get("VALUE1")) == 50.00)
                .findFirst();
        assertThat(single).isPresent();
        assertThat(single.get().errors()).isEmpty();
        assertThat(single.get().voucher().get("VALUE1")).isEqualTo("50.00");

        // 列表排序契约（ADR-0010）：编码升/降序下三个分类相对次序错开（编码序 ≠ 创建序），
        // 名称序（大额/小额/重叠）与编码序无耦合；updatedAt 升序整体有序
        var sortPageRequest = new com.fmp.accounting.shared.api.PageRequest();
        sortPageRequest.setPage(1);
        sortPageRequest.setPageSize(200);
        List<String> codeAsc = accountingClassService.page(null, null, "code", "asc", sortPageRequest)
                .list().stream().map(AccountingClassResponse::code).toList();
        assertThat(codeAsc.indexOf(classA.code())).isLessThan(codeAsc.indexOf(classB.code()));
        assertThat(codeAsc.indexOf(classB.code())).isLessThan(codeAsc.indexOf(classC.code()));
        List<String> codeDesc = accountingClassService.page(null, null, "code", "desc", sortPageRequest)
                .list().stream().map(AccountingClassResponse::code).toList();
        assertThat(codeDesc.indexOf(classC.code())).isLessThan(codeDesc.indexOf(classB.code()));
        assertThat(codeDesc.indexOf(classB.code())).isLessThan(codeDesc.indexOf(classA.code()));
        assertThat(accountingClassService.page(null, null, "updatedAt", "asc", sortPageRequest)
                .list().stream().map(AccountingClassResponse::updatedAt).toList()).isSorted();

        // 事件级冻结：全链快照（分类/规则/取值行 + 映射/值集/凭证表结构内联）
        ReleaseResponse frozen = accountingEventService.freeze(eventId, "tester");
        JsonNode content = JSON.readTree(frozen.contentJson());
        assertThat(content.get("classes")).hasSize(3);
        JsonNode dependency = JSON.readTree(frozen.dependencyJson());
        assertThat(dependency.get("voucherTemplates")).hasSize(1);
        assertThat(dependency.get("voucherTemplates").get(0).get("fields").get(0).get("field_code"))
                .isNotNull();
        assertThat(dependency.get("mappingDefs")).hasSize(1);
        assertThat(dependency.get("mappingDefs").get(0).get("items")).hasSize(1);
        assertThat(dependency.get("valueSets")).hasSize(1);
        assertThat(dependency.get("valueSets").get(0).get("items")).hasSize(2);

        // 解冻 → 停用分类 C → 再冻结 v2：v1 快照不变（快照不可变 + 历史版本可查）
        accountingEventService.unfreeze(eventId, null);
        accountingClassService.setStatus(classC.id(), true);
        ReleaseResponse v2 = accountingEventService.freeze(eventId, "tester");
        assertThat(v2.versionNo()).isEqualTo(2);
        List<ReleaseResponse> releases = accountingEventService.listReleases(eventId);
        assertThat(releases).extracting(ReleaseResponse::versionNo).containsExactly(2, 1);
        JsonNode v1Content = JSON.readTree(releases.get(1).contentJson());
        assertThat(v1Content.get("classes")).hasSize(3);
        JsonNode v2Content = JSON.readTree(releases.get(0).contentJson());
        assertThat(v2Content.get("classes")).hasSize(2);
    }

    // ===== 复制/停用/删除 + 预览不写正式账 =====

    @Test
    void 复制停用删除与预览不写账() {
        Long sourceId = createSource("v_tgt_pay_order");
        Long eventId = createPositiveEvent(sourceId, "复制停用事件");
        Long subEventId = firstSubEvent(eventId);
        Long templateId = createTemplate();
        AccountingClassResponse cls = accountingClassService.create(new AccountingClassCreateRequest(
                clsCode(), "复制源分类", null, eventId, subEventId, templateId, null,
                LocalDate.of(2026, 1, 1), null, requestId()));
        AccountingRuleResponse rule = accountingClassService.addRule(cls.id(), new AccountingRuleRequest(
                ruleCode(), "源分录", null, null, 10, LocalDate.of(2026, 1, 1), null, requestId()));
        accountingClassService.addFieldLine(cls.id(), rule.id(), new AccountingRuleFieldRequest(
                "VALUE1", "SOURCE_FIELD", "amount", null, null, "+1", 0));

        // 复制分类：名称+_复制，规则与取值行全复制
        AccountingClassResponse copied = accountingClassService.copy(cls.id());
        assertThat(copied.name()).isEqualTo("复制源分类_复制");
        assertThat(copied.subEventId()).isEqualTo(cls.subEventId());
        var copiedRules = accountingClassService.getClassRules(copied.id());
        assertThat(copiedRules).hasSize(1);
        assertThat(copiedRules.get(0).name()).isEqualTo("源分录_复制");

        // 停用：CAS（重复停用 409）；停用后编辑拒绝
        accountingClassService.setStatus(copied.id(), true);
        assertThatThrownBy(() -> accountingClassService.setStatus(copied.id(), true))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getCode())
                .isEqualTo("RULE_ACCOUNTING_CLASS_STATUS_CONFLICT");
        assertThatThrownBy(() -> accountingClassService.update(copied.id(), new AccountingClassUpdateRequest(
                "改名", null, null, LocalDate.of(2026, 1, 1), null, copied.rowVersion())))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getCode())
                .isEqualTo("RULE_ACCOUNTING_CLASS_DISABLED");

        // 预览不写正式账：preview 前后 rule_release 行数与分类 row_version 不变（只读）
        long releasesBefore = jdbcTemplate.queryForObject("SELECT count(*) FROM rule_release", Long.class);
        var before = accountingClassService.get(cls.id());
        accountingClassService.previewClass(cls.id(), new com.fmp.accounting.rule.api.ClassPreviewRequest(null));
        long releasesAfter = jdbcTemplate.queryForObject("SELECT count(*) FROM rule_release", Long.class);
        var after = accountingClassService.get(cls.id());
        assertThat(releasesAfter).isEqualTo(releasesBefore);
        assertThat(after.rowVersion()).isEqualTo(before.rowVersion());

        // 删除：级联删规则与取值行
        accountingClassService.delete(cls.id());
        assertThatThrownBy(() -> accountingClassService.get(cls.id()))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getCode())
                .isEqualTo("RULE_ACCOUNTING_CLASS_NOT_FOUND");
        Long rulesLeft = jdbcTemplate.queryForObject(
                "SELECT count(*) FROM accounting_rule WHERE accounting_class_id = ?",
                Long.class, cls.id());
        assertThat(rulesLeft).isZero();
        Long fieldsLeft = jdbcTemplate.queryForObject(
                "SELECT count(*) FROM accounting_rule_field WHERE accounting_rule_id = ?",
                Long.class, rule.id());
        assertThat(fieldsLeft).isZero();
    }

    // ===== 冻结守卫：数值凭证字段只能配一行取值（P5-08，ADR-0008 配套守卫）=====

    @Test
    void 数值字段多行冻结拒绝_删多余行后可冻结() {
        Long sourceId = createSource("v_tgt_pay_order");
        Long eventId = createPositiveEvent(sourceId, "守卫事件");
        Long templateId = createTemplate();
        AccountingClassResponse cls = accountingClassService.create(new AccountingClassCreateRequest(
                clsCode(), "守卫分类", null, eventId, firstSubEvent(eventId), templateId, null,
                LocalDate.of(2026, 1, 1), null, requestId()));
        AccountingRuleResponse rule = accountingClassService.addRule(cls.id(), new AccountingRuleRequest(
                ruleCode(), "守卫分录", null, null, 10, LocalDate.of(2026, 1, 1), null, requestId()));
        accountingClassService.addFieldLine(cls.id(), rule.id(), new AccountingRuleFieldRequest(
                "VALUE1", "SOURCE_FIELD", "amount", null, null, "+1", 0));
        AccountingRuleFieldResponse extra = accountingClassService.addFieldLine(cls.id(), rule.id(),
                new AccountingRuleFieldRequest("VALUE1", "CONSTANT", null, null, "200", "+1", 1));

        // 多行数值字段：校验端点与冻结均拒绝（错误码 + 分类/规则/字段编码/行数）
        assertThat(accountingEventService.validate(eventId))
                .anyMatch(e -> e.contains("RULE_ACCOUNTING_RULE_FIELD_NUMERIC_MULTI_LINE")
                        && e.contains("class=" + cls.code()) && e.contains("rule=" + rule.code())
                        && e.contains("field=VALUE1") && e.contains("rows=2"));
        assertThatThrownBy(() -> accountingEventService.freeze(eventId, "tester"))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getCode())
                .isEqualTo("RULE_ACCOUNTING_EVENT_VALIDATE_FAILED");
        assertThatThrownBy(() -> accountingEventService.freeze(eventId, "tester"))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getDetails().get("errors"))
                .asInstanceOf(org.assertj.core.api.InstanceOfAssertFactories.list(String.class))
                .anyMatch(e -> e.contains("RULE_ACCOUNTING_RULE_FIELD_NUMERIC_MULTI_LINE") && e.contains("rows=2"));

        // 删掉多余取值行 → 冻结正常（单行数值字段不受影响）
        accountingClassService.deleteFieldLine(cls.id(), rule.id(), extra.id());
        ReleaseResponse frozen = accountingEventService.freeze(eventId, "tester");
        assertThat(frozen.versionNo()).isEqualTo(1);
        assertThat(accountingEventService.validate(eventId)).isEmpty();
    }

    // ===== 预览取反语义对齐运行期（逐段、仅数值；P5-08）=====

    @Test
    void 预览取反逐段对齐运行期与文本多段拼接() {
        // 场景一：数值多段逐段取反 + 文本多段拼接不变（多行数值配置冻结时被守卫拒绝，
        // 这里仅验证预览与运行期 computeFields 同语义；显式样本行避免库内残留行干扰）
        Long sourceId = createSource("v_tgt_pay_order");
        Long eventId = createPositiveEvent(sourceId, "预览取反事件");
        Long templateId = createTemplate();
        AccountingClassResponse clsA = accountingClassService.create(new AccountingClassCreateRequest(
                clsCode(), "取反分类", null, eventId, firstSubEvent(eventId), templateId, null,
                LocalDate.of(2026, 1, 1), null, requestId()));
        AccountingRuleResponse ruleA = accountingClassService.addRule(clsA.id(), new AccountingRuleRequest(
                ruleCode(), "取反分录", null, null, 10, LocalDate.of(2026, 1, 1), null, requestId()));
        accountingClassService.addFieldLine(clsA.id(), ruleA.id(), new AccountingRuleFieldRequest(
                "VALUE1", "CONSTANT", null, null, "100", "+1", 0));
        accountingClassService.addFieldLine(clsA.id(), ruleA.id(), new AccountingRuleFieldRequest(
                "VALUE1", "CONSTANT", null, null, "50", "-1", 1));
        String biz = bizNo();
        accountingClassService.addFieldLine(clsA.id(), ruleA.id(), new AccountingRuleFieldRequest(
                "VALUE2", "SOURCE_FIELD", "biz_no", null, null, "+1", 0));
        accountingClassService.addFieldLine(clsA.id(), ruleA.id(), new AccountingRuleFieldRequest(
                "VALUE2", "CONSTANT", null, null, "-尾段", "+1", 1));

        var previewA = accountingClassService.preview(eventId, new com.fmp.accounting.rule.api.EventClassPreviewRequest(
                List.of(Map.of("biz_no", biz, "amount", "77.00"))));
        assertThat(previewA.rows()).hasSize(1);
        assertThat(previewA.rows().get(0).errors()).isEmpty();
        assertThat(previewA.rows().get(0).voucher().get("VALUE1")).isEqualTo("100-50");
        assertThat(previewA.rows().get(0).voucher().get("VALUE2")).isEqualTo(biz + "-尾段");

        // 场景二：文本段配 -1 → 失败说明与运行期同文；失败半径与运行期一致——
        // 任一段失败整份草稿为空（单行数值 -1 的取反值一致性由 RulePreviewParityIT 覆盖）
        Long sourceB = createSource("v_tgt_pay_order");
        Long eventB = createPositiveEvent(sourceB, "预览文本取反事件");
        Long templateB = createTemplate();
        AccountingClassResponse clsB = accountingClassService.create(new AccountingClassCreateRequest(
                clsCode(), "文本取反分类", null, eventB, firstSubEvent(eventB), templateB, null,
                LocalDate.of(2026, 1, 1), null, requestId()));
        AccountingRuleResponse ruleB = accountingClassService.addRule(clsB.id(), new AccountingRuleRequest(
                ruleCode(), "文本取反分录", null, null, 10, LocalDate.of(2026, 1, 1), null, requestId()));
        accountingClassService.addFieldLine(clsB.id(), ruleB.id(), new AccountingRuleFieldRequest(
                "VALUE1", "SOURCE_FIELD", "amount", null, null, "-1", 0));
        String bizB = bizNo();
        accountingClassService.addFieldLine(clsB.id(), ruleB.id(), new AccountingRuleFieldRequest(
                "VALUE2", "SOURCE_FIELD", "biz_no", null, null, "-1", 0));

        var previewB = accountingClassService.preview(eventB, new com.fmp.accounting.rule.api.EventClassPreviewRequest(
                List.of(Map.of("biz_no", bizB, "amount", "77.00"))));
        assertThat(previewB.rows()).hasSize(1);
        // 运行期（ForwardProcessor.computeFields）对文本段 -1 确定性失败，失败说明同文
        assertThat(previewB.rows().get(0).errors())
                .containsExactly("数值字段取值非数字（字段 VALUE2，值 " + bizB + "）");
        // 失败半径同运行期 ValueOutcome(null)：该规则不产出任何草稿值
        assertThat(previewB.rows().get(0).voucher()).isEmpty();
    }

    // ===== 分类规则与取值行只读查询（P4-03FE 联调契约补充） =====

    @Test
    void 分类规则与取值行只读查询() {
        Long sourceId = createSource("v_tgt_pay_order");
        Long eventId = createPositiveEvent(sourceId, "规则行查询事件");
        Long subEventId = firstSubEvent(eventId);
        Long templateId = createTemplate();
        AccountingClassResponse cls = accountingClassService.create(new AccountingClassCreateRequest(
                clsCode(), "查询分类", null, eventId, subEventId, templateId, null,
                LocalDate.of(2026, 1, 1), null, requestId()));

        // 无数据：空列表（分类存在、无规则/取值行）
        assertThat(accountingClassService.getClassRules(cls.id())).isEmpty();

        AccountingRuleResponse rule = accountingClassService.addRule(cls.id(), new AccountingRuleRequest(
                ruleCode(), "查询分录", null, null, 10, LocalDate.of(2026, 1, 1), null, requestId()));
        AccountingRuleFieldResponse fieldA = accountingClassService.addFieldLine(cls.id(), rule.id(),
                new AccountingRuleFieldRequest("VALUE1", "SOURCE_FIELD", "amount", null, null, "+1", 0));
        AccountingRuleFieldResponse fieldB = accountingClassService.addFieldLine(cls.id(), rule.id(),
                new AccountingRuleFieldRequest("VALUE2", "CONSTANT", null, null, "PAY", "+1", 1));

        // 有数据：规则列表 1 条；取值行按 concat_order 升序
        var rules = accountingClassService.getClassRules(cls.id());
        assertThat(rules).hasSize(1);
        assertThat(rules.get(0).id()).isEqualTo(rule.id());
        var fields = accountingClassService.getRuleFields(cls.id(), rule.id());
        assertThat(fields).extracting(AccountingRuleFieldResponse::id)
                .containsExactly(fieldA.id(), fieldB.id());

        // 跨分类 ruleId → 404（与编辑路径 requireRule 语义一致）；分类不存在 → 404
        Long otherEventId = createPositiveEvent(createSource("v_tgt_pay_order"), "其他查询事件");
        AccountingClassResponse otherCls = accountingClassService.create(new AccountingClassCreateRequest(
                clsCode(), "其他分类", null, otherEventId, firstSubEvent(otherEventId), templateId, null,
                LocalDate.of(2026, 1, 1), null, requestId()));
        assertThatThrownBy(() -> accountingClassService.getRuleFields(otherCls.id(), rule.id()))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getCode())
                .isEqualTo("RULE_ACCOUNTING_RULE_NOT_FOUND");
        assertThatThrownBy(() -> accountingClassService.getRuleFields(999999999L, rule.id()))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getCode())
                .isEqualTo("RULE_ACCOUNTING_CLASS_NOT_FOUND");
    }

    // ===== 私有辅助 =====

    private Long createSource(String baseView) {
        String targetType = baseView.replaceFirst("(?i)v_tgt_", "").toUpperCase();
        EventSourceResponse source = eventSourceService.create(new EventSourceCreateRequest(
                esCode(), "来源-" + baseView, null, EventSource.MODE_TARGET_TABLE, targetType,
                baseView, null, null, requestId()));
        return source.id();
    }

    private Long createPositiveEvent(Long sourceId, String name) {
        AccountingEventResponse event = accountingEventService.create(new AccountingEventCreateRequest(
                evCode(), name, null, sourceId,
                "trans_date", "accounting_status", "remark", "biz_no",
                false, null, null, null,
                LocalDate.of(2026, 1, 1), null, requestId()));
        accountingEventService.addSubEvent(event.id(), new SubEventCreateRequest(
                "标准子事件-" + uuid8(), null, "target_id", null, "biz_no", "trans_date", 10));
        return event.id();
    }

    private Long firstSubEvent(Long eventId) {
        return accountingEventService.get(eventId).subEvents().get(0).id();
    }

    /** 凭证表造数：VALUE1（金额 DECIMAL 必输）+ VALUE2（摘要 CHAR 可选） */
    private Long createTemplate() {
        String code = "VT-" + uuid8();
        Long templateId = voucherTemplateService.create(new VoucherTemplateCreateRequest(
                code, "凭证表-" + code, null, LocalDate.of(2026, 1, 1), null, requestId())).id();
        voucherTemplateService.addField(templateId, new VoucherTemplateFieldCreateRequest(
                "VALUE1", "金额", "DECIMAL", true, null, 2, "SUM", false, 10));
        voucherTemplateService.addField(templateId, new VoucherTemplateFieldCreateRequest(
                "VALUE2", "摘要", "CHAR", false, 150, null, "NONE", false, 20));
        return templateId;
    }

    private Long createAmountFilter(String operator, String value) {
        var group = filterGroupService.create(new com.fmp.accounting.rule.api.FilterGroupCreateRequest(
                fgCode(), "金额条件-" + operator, "AND", null, LocalDate.of(2026, 1, 1), null, requestId()));
        filterGroupService.addCondition(group.id(), new com.fmp.accounting.rule.api.FilterConditionCreateRequest(
                "amount", operator, value, 10));
        return group.id();
    }

    private Long updatedRowVersion(Long classId) {
        return accountingClassService.get(classId).rowVersion();
    }

    private static String esCode() {
        return "ES-" + UUID.randomUUID().toString().replace("-", "").substring(0, 16).toUpperCase();
    }

    private static String evCode() {
        return "EV-" + UUID.randomUUID().toString().replace("-", "").substring(0, 16).toUpperCase();
    }

    private static String clsCode() {
        return "CLS-" + UUID.randomUUID().toString().replace("-", "").substring(0, 14).toUpperCase();
    }

    private static String ruleCode() {
        return "R-" + UUID.randomUUID().toString().replace("-", "").substring(0, 14).toUpperCase();
    }

    private static String fgCode() {
        return "FG-" + UUID.randomUUID().toString().replace("-", "").substring(0, 14).toUpperCase();
    }

    private static String requestId() {
        return "req-" + UUID.randomUUID();
    }

    private static String uuid8() {
        return UUID.randomUUID().toString().replace("-", "").substring(0, 8).toUpperCase();
    }

    private static String bizNo() {
        return "CLSIT-" + UUID.randomUUID().toString().replace("-", "").substring(0, 12).toUpperCase();
    }
}
