package com.fmp.accounting.rule.service;

import com.fmp.accounting.rule.api.AccountingConfigPackageImportRequest;
import com.fmp.accounting.rule.api.AccountingConfigPackageImportResult;
import com.fmp.accounting.rule.api.AccountingEventResponse;
import com.fmp.accounting.shared.api.BizException;
import com.fmp.accounting.shared.support.CanonicalJson;
import com.fmp.accounting.shared.support.TestDb;
import com.fasterxml.jackson.core.type.TypeReference;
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

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 会计侧配置包导入集成测试（P4-05BE，真实 PostgreSQL：Testcontainers 优先/专属库回退）。
 *
 * <p>覆盖包 05 DoD：E成交（模式一来源/一借一贷分类/分录规则/事件级冻结）与 E取消（冲销事件
 * 三属性/冻结）导入即冻结；导入可重复（正向事件编码为整包幂等锚点，全部 SKIPPED）；
 * contentHash 复算不一致按篡改拒绝（422）。
 */
@SpringBootTest
@EnabledIf(value = "com.fmp.accounting.rule.service.AccountingConfigPackageServiceIT#isAvailable",
        disabledReason = "本机无 Docker 且未启用 EVENT_SOURCE_IT_LOCAL_PG，跳过集成测试")
class AccountingConfigPackageServiceIT {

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
    private AccountingConfigPackageService accountingConfigPackageService;

    @Autowired
    private AccountingEventService accountingEventService;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    /** 造一个配置包请求（与 config/pay-order/accounting-config.json 同构），contentHash 按同源复算 */
    private AccountingConfigPackageImportRequest buildPackage(String eventCodeSuffix) {
        var voucherTemplate = new AccountingConfigPackageImportRequest.VoucherTemplateSection(
                "VT-PKG-" + eventCodeSuffix, "包导入凭证表", null,
                List.of(
                        new AccountingConfigPackageImportRequest.VoucherTemplateSection.FieldSection(
                                "AMOUNT", "金额", "DECIMAL", true, null, 2, "SUM", false, 10),
                        new AccountingConfigPackageImportRequest.VoucherTemplateSection.FieldSection(
                                "DIRECTION", "借贷方向", "CHAR", true, 4, null, "NONE", false, 20),
                        new AccountingConfigPackageImportRequest.VoucherTemplateSection.FieldSection(
                                "SUBJECT", "科目", "CHAR", true, 32, null, "NONE", false, 30)));
        var eventSource = new AccountingConfigPackageImportRequest.EventSourceSection(
                "ES-PKG-P-" + eventCodeSuffix, "包导入正向来源", null,
                "TARGET_TABLE", "PAY_ORDER", "v_tgt_pay_order");
        var reverseEventSource = new AccountingConfigPackageImportRequest.EventSourceSection(
                "ES-PKG-R-" + eventCodeSuffix, "包导入冲销来源", null,
                "TARGET_TABLE", "PAY_ORDER_CANCEL", "v_tgt_pay_order_cancel");
        var positiveEvent = new AccountingConfigPackageImportRequest.EventSection(
                "EV-PKG-P-" + eventCodeSuffix, "包导入正向事件", null,
                "trans_date", "accounting_status", "remark", "biz_no",
                false, null, null, null,
                List.of(new AccountingConfigPackageImportRequest.EventSection.SubEventSection(
                        "包子事件", null, "target_id", null, "biz_no", "trans_date", 10)),
                List.of(new AccountingConfigPackageImportRequest.EventSection.ClassSection(
                        "CLS-PKG-" + eventCodeSuffix, "包标准分类", null, null,
                        List.of(
                                new AccountingConfigPackageImportRequest.EventSection.ClassSection.RuleSection(
                                        "R-PKG-DR", "借方行", null, null, 10,
                                        List.of(new AccountingConfigPackageImportRequest.EventSection.ClassSection.RuleSection.FieldSection(
                                                "AMOUNT", "SOURCE_FIELD", "amount", null, "+1", 0),
                                                new AccountingConfigPackageImportRequest.EventSection.ClassSection.RuleSection.FieldSection(
                                                        "DIRECTION", "CONSTANT", null, "DR", "+1", 0),
                                                new AccountingConfigPackageImportRequest.EventSection.ClassSection.RuleSection.FieldSection(
                                                        "SUBJECT", "CONSTANT", null, "1002", "+1", 0))),
                                new AccountingConfigPackageImportRequest.EventSection.ClassSection.RuleSection(
                                        "R-PKG-CR", "贷方行", null, null, 20,
                                        List.of(new AccountingConfigPackageImportRequest.EventSection.ClassSection.RuleSection.FieldSection(
                                                "AMOUNT", "SOURCE_FIELD", "amount", null, "-1", 0),
                                                new AccountingConfigPackageImportRequest.EventSection.ClassSection.RuleSection.FieldSection(
                                                        "DIRECTION", "CONSTANT", null, "CR", "+1", 0),
                                                new AccountingConfigPackageImportRequest.EventSection.ClassSection.RuleSection.FieldSection(
                                                        "SUBJECT", "CONSTANT", null, "2202", "+1", 0)))))),
                "2026-01-01", null);
        var reverseEvent = new AccountingConfigPackageImportRequest.EventSection(
                "EV-PKG-R-" + eventCodeSuffix, "包导入冲销事件", null,
                "cancel_date", "accounting_status", "remark", "cancel_biz_no",
                true, "EV-PKG-P-" + eventCodeSuffix, "order_no", "biz_no",
                List.of(new AccountingConfigPackageImportRequest.EventSection.SubEventSection(
                        "包取消子事件", null, "target_id", null, "cancel_biz_no", "cancel_date", 10)),
                null,
                "2026-01-01", null);
        var request = new AccountingConfigPackageImportRequest(1, voucherTemplate, eventSource,
                reverseEventSource, positiveEvent, reverseEvent, "PLACEHOLDER");
        // contentHash 同源复算（与服务实现一致：整包转 Map 去 contentHash 后 CanonicalJson SHA-256）
        Map<String, Object> contentMap = JSON.convertValue(request,
                new TypeReference<LinkedHashMap<String, Object>>() {
                });
        contentMap.remove("contentHash");
        String hash = CanonicalJson.sha256Hex(CanonicalJson.serialize(contentMap));
        return new AccountingConfigPackageImportRequest(1, voucherTemplate, eventSource,
                reverseEventSource, positiveEvent, reverseEvent, hash);
    }

    @Test
    void 配置包导入即冻结且导入可重复() throws Exception {
        // 编码按运行唯一（本地持久库复跑安全，uuid8 惯例）；同一包内复用同后缀保证二次导入命中幂等锚点
        String suffix = uuid8();
        var request = buildPackage(suffix);
        AccountingConfigPackageImportResult result =
                accountingConfigPackageService.importPackage(request, "tester");

        // 首次导入：全部 IMPORTED，正向/冲销事件均已冻结（releaseId 存在）
        assertThat(result.positiveEventId()).isNotNull();
        assertThat(result.reverseEventId()).isNotNull();
        assertThat(result.objects()).allSatisfy(o ->
                assertThat(o.status()).isEqualTo("IMPORTED"));
        AccountingEventResponse positive = accountingEventService.get(result.positiveEventId());
        assertThat(positive.status()).isEqualTo("FROZEN");
        assertThat(positive.reverseBaseOriginal()).isFalse();
        AccountingEventResponse reverse = accountingEventService.get(result.reverseEventId());
        assertThat(reverse.status()).isEqualTo("FROZEN");
        assertThat(reverse.reverseBaseOriginal()).isTrue();
        assertThat(reverse.forwardEventId()).isEqualTo(result.positiveEventId());

        // 事件级快照断言：分类/分录取值行内联 content；凭证表结构内联 dependency
        String contentJson = jdbcTemplate.queryForObject(
                "SELECT content_json FROM rule_release WHERE config_type = 'accounting_event' "
                        + "AND config_id = ? ORDER BY version_no DESC LIMIT 1",
                String.class, result.positiveEventId());
        Map<String, Object> content = JSON.convertValue(
                JSON.readTree(contentJson), new TypeReference<Map<String, Object>>() {
                });
        assertThat(content.get("classes")).isNotNull();
        assertThat((List<?>) content.get("classes")).hasSize(1);
        String depJson = jdbcTemplate.queryForObject(
                "SELECT dependency_json FROM rule_release WHERE config_type = 'accounting_event' "
                        + "AND config_id = ? ORDER BY version_no DESC LIMIT 1",
                String.class, result.positiveEventId());
        Map<String, Object> dependency = JSON.convertValue(
                JSON.readTree(depJson), new TypeReference<Map<String, Object>>() {
                });
        assertThat(dependency.get("voucherTemplates")).isNotNull();

        // 二次导入：整包幂等（全部 SKIPPED），事件状态保持 FROZEN（不覆盖含已冻结版本）
        AccountingConfigPackageImportResult replay =
                accountingConfigPackageService.importPackage(buildPackage(suffix), "tester");
        assertThat(replay.objects()).allSatisfy(o ->
                assertThat(o.status()).isEqualTo("SKIPPED"));
        assertThat(accountingEventService.get(result.positiveEventId()).status()).isEqualTo("FROZEN");

        // 规则导入计数：一借一贷两条分录规则（rule_release 只有两类对象线，规则行内联快照）
        Integer ruleCount = jdbcTemplate.queryForObject(
                "SELECT count(*) FROM accounting_rule WHERE accounting_class_id IN "
                        + "(SELECT id FROM accounting_class WHERE accounting_event_id = ?)",
                Integer.class, result.positiveEventId());
        assertThat(ruleCount).isEqualTo(2);
    }

    @Test
    void contentHash篡改拒绝422() {
        var request = buildPackage(uuid8());
        // 确定性篡改：首位置换为不同字符（末位 +0 有 1/16 概率与原值相同，导致漏检）
        String tampered = request.contentHash().charAt(0) == '0'
                ? "1" + request.contentHash().substring(1)
                : "0" + request.contentHash().substring(1);
        var tamperedRequest = new AccountingConfigPackageImportRequest(1, request.voucherTemplate(),
                request.eventSource(), request.reverseEventSource(), request.positiveEvent(),
                request.reverseEvent(), tampered);
        assertThatThrownBy(() -> accountingConfigPackageService.importPackage(tamperedRequest, null))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getCode())
                .isEqualTo("RULE_PACKAGE_HASH_MISMATCH");
        // 篡改的包不产生任何对象（哈希复算先于存在性判断，事务回滚）
        Integer count = jdbcTemplate.queryForObject(
                "SELECT count(*) FROM accounting_event WHERE code IN (?, ?)",
                Integer.class, request.positiveEvent().code(), request.reverseEvent().code());
        assertThat(count).isZero();
    }

    /** 交付文件即测试输入：contentHash/契约/冻结链路端到端验证（编码固定，重复运行走 SKIPPED 幂等分支） */
    @Test
    void 演示包真实文件导入即冻结且冲销三属性落地() throws Exception {
        String fileContent = Files.readString(
                Path.of("..", "config", "pay-order", "accounting-config.json"));
        AccountingConfigPackageImportRequest request = JSON.readValue(fileContent,
                AccountingConfigPackageImportRequest.class);
        AccountingConfigPackageImportResult result =
                accountingConfigPackageService.importPackage(request, "tester");

        // 首次导入全 IMPORTED；本地持久库复跑全 SKIPPED（幂等锚点），事件冻结状态两种路径下均成立
        assertThat(result.objects()).allSatisfy(o ->
                assertThat(o.status()).isIn("IMPORTED", "SKIPPED"));
        assertThat(result.positiveEventId()).isNotNull();
        assertThat(result.reverseEventId()).isNotNull();
        AccountingEventResponse positive = accountingEventService.get(result.positiveEventId());
        assertThat(positive.code()).isEqualTo("EV-PAY-ORDER-P4");
        assertThat(positive.status()).isEqualTo("FROZEN");
        assertThat(positive.reverseBaseOriginal()).isFalse();
        AccountingEventResponse reverse = accountingEventService.get(result.reverseEventId());
        assertThat(reverse.code()).isEqualTo("EV-PAY-ORDER-CANCEL-P4");
        assertThat(reverse.status()).isEqualTo("FROZEN");
        // E取消冲销事件三属性（包 05 DoD：基于原单冲销/正向事件引用=E成交/关联键 B.order_no=A.biz_no）
        assertThat(reverse.reverseBaseOriginal()).isTrue();
        assertThat(reverse.forwardEventId()).isEqualTo(result.positiveEventId());
        assertThat(reverse.reverseKeyBField()).isEqualTo("order_no");
        assertThat(reverse.reverseKeyAField()).isEqualTo("biz_no");

        // E成交事件级快照：分类/分录取值行内联（配置完整落地，供执行批消费）
        String contentJson = jdbcTemplate.queryForObject(
                "SELECT content_json FROM rule_release WHERE config_type = 'accounting_event' "
                        + "AND config_id = ? ORDER BY version_no DESC LIMIT 1",
                String.class, result.positiveEventId());
        Map<String, Object> content = JSON.convertValue(
                JSON.readTree(contentJson), new TypeReference<Map<String, Object>>() {
                });
        assertThat((List<?>) content.get("classes")).hasSize(1);
    }

    private static String uuid8() {
        return UUID.randomUUID().toString().replace("-", "").substring(0, 8).toUpperCase();
    }
}
