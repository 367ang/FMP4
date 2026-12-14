package com.fmp.accounting.rule.service;

import com.fmp.accounting.rule.api.EventSourceCreateRequest;
import com.fmp.accounting.rule.api.EventSourcePreviewRequest;
import com.fmp.accounting.rule.api.EventSourceResponse;
import com.fmp.accounting.rule.api.EventSourceUpdateRequest;
import com.fmp.accounting.rule.api.FilterConditionCreateRequest;
import com.fmp.accounting.rule.api.FilterGroupCreateRequest;
import com.fmp.accounting.rule.api.ReleaseResponse;
import com.fmp.accounting.rule.domain.EventSource;
import com.fmp.accounting.shared.api.BizException;
import com.fmp.accounting.shared.support.CanonicalJson;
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
 * 事件来源用例集成测试（P4-01BE，真实 PostgreSQL：Docker Testcontainers 优先、本地 PG 回退）。
 *
 * <p>覆盖包 01 DoD：两模式 CRUD（绑定身份不可变/幂等）、冻结快照（模式二 SQL 文本与 SHA-256
 * 哈希内联 content_json、模式一筛选组树内联 dependency_json）、快照不可变（解冻修改不影响
 * 历史版本）、解冻原地 CAS（lead 2026-11-22 裁决）、历史版本可查、模式二缺主键/扇出冻结拦截、
 * 两模式样本预览（FilterEvaluator 过滤/绑定变量/行数上限）、FROZEN 状态约束。
 */
@SpringBootTest
@EnabledIf(value = "com.fmp.accounting.rule.service.EventSourceServiceIT#isAvailable",
        disabledReason = "本机无 Docker 且未启用 EVENT_SOURCE_IT_LOCAL_PG，跳过集成测试")
class EventSourceServiceIT {

    private static final ObjectMapper JSON = new ObjectMapper();

    /** 会话级业务单号前缀：本地库可能残留历史演示/测试数据，预览过滤据此与本会话数据隔离 */
    private static final String SESSION_PREFIX = "ITX"
            + UUID.randomUUID().toString().replace("-", "").substring(0, 6).toUpperCase() + "-";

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
        // 只读账号回退主数据源（账号层越权断言见 EventSourceSqlIT）
        r.add("fmp.event-source.sql.timeout-seconds", () -> "5");
    }

    @Autowired
    private EventSourceService eventSourceService;

    @Autowired
    private FilterGroupService filterGroupService;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    // ===== 模式一：CRUD + 幂等 + 绑定身份 =====

    @Test
    void 模式一创建幂等重放与绑定身份不可变() throws Exception {
        String code = esCode();
        String reqId = requestId();
        EventSourceResponse created = eventSourceService.create(new EventSourceCreateRequest(
                code, "付款单成交来源", null, EventSource.MODE_TARGET_TABLE, "PAY_ORDER",
                "v_tgt_pay_order", null, null, reqId));
        assertThat(created.status()).isEqualTo("DRAFT");
        assertThat(created.sourceMode()).isEqualTo("TARGET_TABLE");

        // 幂等重放：同一 requestId 返回首次创建结果（不同 code/name 均忽略）
        EventSourceResponse replayed = eventSourceService.create(new EventSourceCreateRequest(
                code + "-X", "重放", null, EventSource.MODE_TARGET_TABLE, "PAY_ORDER",
                "v_tgt_pay_order", null, null, reqId));
        assertThat(replayed.id()).isEqualTo(created.id());
        assertThat(replayed.code()).isEqualTo(code);

        // 绑定身份不可变：更新仅覆盖 name/description/筛选，模式/目标/视图不变
        EventSourceResponse updated = eventSourceService.update(created.id(), new EventSourceUpdateRequest(
                "付款单成交来源-改", "新描述", null, null, created.rowVersion()));
        assertThat(updated.sourceMode()).isEqualTo("TARGET_TABLE");
        assertThat(updated.targetType()).isEqualTo("PAY_ORDER");
        assertThat(updated.baseView()).isEqualTo("v_tgt_pay_order");
        assertThat(updated.name()).isEqualTo("付款单成交来源-改");

        // 绑定身份异常值：非法模式 / 非法目标类型 / 视图与目标类型不匹配
        assertThatThrownBy(() -> eventSourceService.create(new EventSourceCreateRequest(
                esCode(), "x", null, "WRONG_MODE", "PAY_ORDER", "v_tgt_pay_order", null, null, requestId())))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getCode())
                .isEqualTo("RULE_EVENT_SOURCE_INVALID_MODE");
        // target_type 值域按注册视图放宽（包 04 起）：非法类型表现为 baseView 与 targetType 不匹配
        assertThatThrownBy(() -> eventSourceService.create(new EventSourceCreateRequest(
                esCode(), "x", null, EventSource.MODE_TARGET_TABLE, "NOT_EXIST_TYPE",
                "v_tgt_pay_order", null, null, requestId())))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getCode())
                .isEqualTo("RULE_EVENT_SOURCE_INVALID_BASE_VIEW");
        assertThatThrownBy(() -> eventSourceService.create(new EventSourceCreateRequest(
                esCode(), "x", null, EventSource.MODE_TARGET_TABLE, "PAY_ORDER",
                "v_tgt_other", null, null, requestId())))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getCode())
                .isEqualTo("RULE_EVENT_SOURCE_INVALID_BASE_VIEW");
        // code 冲突 409
        assertThatThrownBy(() -> eventSourceService.create(new EventSourceCreateRequest(
                code, "重复编码", null, EventSource.MODE_TARGET_TABLE, "PAY_ORDER",
                "v_tgt_pay_order", null, null, requestId())))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getCode())
                .isEqualTo("RULE_EVENT_SOURCE_CODE_DUPLICATED");
    }

    // ===== 模式二：非法 SQL 保存被拒（注入/注释/多语句/白名单/危险函数） =====

    @Test
    void 模式二非法SQL保存被拒() {
        String[][] attackCases = {
                {"注入", "SELECT * FROM v_tgt_pay_order; DROP TABLE target_record"},
                {"越权", "SELECT * FROM target_record"},
                {"注释", "SELECT * FROM v_tgt_pay_order -- 注释"},
                {"危险函数", "SELECT pg_sleep(5) FROM v_tgt_pay_order"},
        };
        for (String[] attack : attackCases) {
            assertThatThrownBy(() -> eventSourceService.create(new EventSourceCreateRequest(
                    esCode(), attack[0], null, EventSource.MODE_SQL_VIEW, "PAY_ORDER",
                    "v_tgt_pay_order", null, attack[1], requestId())))
                    .as("攻击向量：%s", attack[0])
                    .isInstanceOf(BizException.class)
                    .extracting(e -> ((BizException) e).getCode())
                    .isEqualTo("RULE_EVENT_SOURCE_SQL_INVALID");
        }
        // 目标类型不匹配的基准视图锚定：SQL 未包含基准视图
        assertThatThrownBy(() -> eventSourceService.create(new EventSourceCreateRequest(
                esCode(), "未锚定", null, EventSource.MODE_SQL_VIEW, "PAY_ORDER", "v_tgt_pay_order",
                null, "SELECT 1 AS biz_no WHERE 1 = 0", requestId())))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getCode())
                .isEqualTo("RULE_EVENT_SOURCE_SQL_INVALID");
    }

    // ===== 模式二：冻结前拦截（缺主键 / 扇出） =====

    @Test
    void 模式二冻结缺主键与扇出被拦() {
        // 自持数据：扇出探测为 a JOIN b ON a.target_id <> b.target_id（每主键计数 = 全表行数 - 1），
        // 须 ≥3 行才命中 COUNT(*) > 1——CI 共享容器库中前序测试类的 target_record 清理
        // 会删掉 PAY_ORDER 残留（本地直连库靠演示/历史数据掩盖），不得依赖库内既有行
        for (int i = 1; i <= 3; i++) {
            EventSourceItData.createTargetRow(jdbcTemplate, bizNo(), "2026-11-20",
                    String.valueOf(100 * i) + ".00", "PAY");
        }
        Integer seeded = jdbcTemplate.queryForObject(
                "SELECT count(*) FROM v_tgt_pay_order WHERE biz_no LIKE ?",
                Integer.class, SESSION_PREFIX + "%");
        assertThat(seeded).as("扇出探测前置：本会话自建行须已在库（实际 %s 行）", seeded)
                .isGreaterThanOrEqualTo(3);

        // 缺基准表主键（结果集无 target_id）
        EventSourceResponse noPk = eventSourceService.create(new EventSourceCreateRequest(
                esCode(), "缺主键", null, EventSource.MODE_SQL_VIEW, "PAY_ORDER", "v_tgt_pay_order",
                null, "SELECT biz_no, amount FROM v_tgt_pay_order", requestId()));
        List<String> noPkErrors = eventSourceService.validate(noPk.id());
        assertThat(noPkErrors).anyMatch(e -> e.contains("target_id"));
        assertThatThrownBy(() -> eventSourceService.freeze(noPk.id(), null))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getCode())
                .isEqualTo("RULE_EVENT_SOURCE_VALIDATE_FAILED");

        // 关联扇出（同一基准表主键对应多行，1:1 约束拦截）
        EventSourceResponse fanout = eventSourceService.create(new EventSourceCreateRequest(
                esCode(), "扇出", null, EventSource.MODE_SQL_VIEW, "PAY_ORDER", "v_tgt_pay_order",
                null, "SELECT a.target_id, a.biz_no, a.amount FROM v_tgt_pay_order a "
                        + "JOIN v_tgt_pay_order b ON a.target_id <> b.target_id", requestId()));
        List<String> fanoutErrors = eventSourceService.validate(fanout.id());
        assertThat(fanoutErrors)
                .as("扇出校验应命中（实际校验错误：%s）", fanoutErrors)
                .anyMatch(e -> e.contains("扇出"));
    }

    // ===== 模式二：冻结通过 + 快照内联 SQL 与哈希 =====

    @Test
    void 模式二冻结通过且快照内联SQL与哈希() throws Exception {
        String sql = "SELECT t.target_id, t.biz_no, t.amount FROM v_tgt_pay_order t WHERE t.amount > ?";
        EventSourceResponse created = eventSourceService.create(new EventSourceCreateRequest(
                esCode(), "合法SQL来源", null, EventSource.MODE_SQL_VIEW, "PAY_ORDER", "v_tgt_pay_order",
                null, sql, requestId()));
        ReleaseResponse frozen = eventSourceService.freeze(created.id(), "tester");
        assertThat(frozen.configType()).isEqualTo("event_source");
        assertThat(frozen.versionNo()).isEqualTo(1);

        JsonNode content = JSON.readTree(frozen.contentJson());
        assertThat(content.get("customSql").asText()).isEqualTo(sql);
        assertThat(content.get("sqlHash").asText()).isEqualTo(CanonicalJson.sha256Hex(sql));
        assertThat(frozen.contentHash()).isNotBlank();

        // 解冻后 DRAFT，冻结内容已由快照保留
        eventSourceService.unfreeze(created.id(), null);
        assertThat(eventSourceService.get(created.id()).status()).isEqualTo("DRAFT");
    }

    // ===== 模式一：冻结依赖内联 + 快照不可变 + 历史版本可查 =====

    @Test
    void 模式一冻结筛选组树内联与快照不可变() throws Exception {
        var group = filterGroupService.create(new FilterGroupCreateRequest(
                fgCode(), "金额大于100", "AND", null, LocalDate.of(2026, 1, 1), null, requestId()));
        filterGroupService.addCondition(group.id(), new FilterConditionCreateRequest(
                "amount", "GT", "100.00", 10));

        EventSourceResponse created = eventSourceService.create(new EventSourceCreateRequest(
                esCode(), "付款单成交来源", null, EventSource.MODE_TARGET_TABLE, "PAY_ORDER",
                "v_tgt_pay_order", group.id(), null, requestId()));
        ReleaseResponse v1 = eventSourceService.freeze(created.id(), "tester");
        JsonNode dependency = JSON.readTree(v1.dependencyJson());
        assertThat(dependency.get("filterGroup").get("conditions").get(0).get("fieldName").asText())
                .isEqualTo("amount");
        String v1Hash = v1.contentHash();

        // 解冻 → 修改筛选 → 再冻结 v2：v1 快照内容不变（快照不可变，红线第 4 条）
        eventSourceService.unfreeze(created.id(), null);
        filterGroupService.addCondition(group.id(), new FilterConditionCreateRequest(
                "currency", "EQ", "CNY", 20));
        eventSourceService.update(created.id(), new EventSourceUpdateRequest(
                "付款单成交来源", null, group.id(), null,
                eventSourceService.get(created.id()).rowVersion()));
        ReleaseResponse v2 = eventSourceService.freeze(created.id(), "tester");
        assertThat(v2.versionNo()).isEqualTo(2);

        List<ReleaseResponse> releases = eventSourceService.listReleases(created.id());
        assertThat(releases).extracting(ReleaseResponse::versionNo).containsExactly(2, 1);
        assertThat(releases.get(1).contentHash()).isEqualTo(v1Hash);
        assertThat(releases.get(1).contentJson()).isEqualTo(v1.contentJson());
    }

    // ===== FROZEN 状态约束 =====

    @Test
    void FROZEN修改与重复冻结解冻被拒() {
        EventSourceResponse created = eventSourceService.create(new EventSourceCreateRequest(
                esCode(), "状态约束", null, EventSource.MODE_TARGET_TABLE, "PAY_ORDER",
                "v_tgt_pay_order", null, null, requestId()));
        eventSourceService.freeze(created.id(), null);
        assertThat(eventSourceService.get(created.id()).status()).isEqualTo("FROZEN");

        assertThatThrownBy(() -> eventSourceService.update(created.id(), new EventSourceUpdateRequest(
                "改名", null, null, null, eventSourceService.get(created.id()).rowVersion())))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getCode())
                .isEqualTo("RULE_EVENT_SOURCE_FROZEN");
        assertThatThrownBy(() -> eventSourceService.freeze(created.id(), null))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getCode())
                .isEqualTo("RULE_EVENT_SOURCE_ALREADY_FROZEN");

        eventSourceService.unfreeze(created.id(), null);
        assertThatThrownBy(() -> eventSourceService.unfreeze(created.id(), null))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getCode())
                .isEqualTo("RULE_EVENT_SOURCE_NOT_FROZEN");
    }

    // ===== 样本预览 =====

    @Test
    void 模式一预览条件过滤与模式二预览绑定变量() {
        // 用例级单号前缀：同会话其他用例也造数据，预览过滤须只命中本用例造的行
        String casePrefix = "ITP" + UUID.randomUUID().toString().replace("-", "").substring(0, 8).toUpperCase() + "-";
        EventSourceItData.createTargetRow(jdbcTemplate, casePrefix + "A", "2026-11-20", "50.00", "PAY");
        EventSourceItData.createTargetRow(jdbcTemplate, casePrefix + "B", "2026-11-21", "150.00", "PAY");
        EventSourceItData.createTargetRow(jdbcTemplate, casePrefix + "C", "2026-11-21", "250.00", "REC");

        // 模式一：条件（amount GT 100 AND biz_no LIKE 用例前缀%）→ 确定命中 2 行（150/250）
        var group = filterGroupService.create(new FilterGroupCreateRequest(
                fgCode(), "预览过滤", "AND", null, LocalDate.of(2026, 1, 1), null, requestId()));
        filterGroupService.addCondition(group.id(), new FilterConditionCreateRequest(
                "amount", "GT", "100.00", 10));
        filterGroupService.addCondition(group.id(), new FilterConditionCreateRequest(
                "biz_no", "LIKE", casePrefix + "%", 20));
        EventSourceResponse mode1 = eventSourceService.create(new EventSourceCreateRequest(
                esCode(), "模式一预览", null, EventSource.MODE_TARGET_TABLE, "PAY_ORDER",
                "v_tgt_pay_order", group.id(), null, requestId()));
        var preview1 = eventSourceService.preview(mode1.id(), new EventSourcePreviewRequest(null, 20));
        assertThat(preview1.columns()).contains("target_id", "amount");
        assertThat(preview1.rows()).hasSize(2);

        // 模式一：无过滤条件 → 全部行（本会话造的行 + 库内既有，>= 3）
        EventSourceResponse mode1All = eventSourceService.create(new EventSourceCreateRequest(
                esCode(), "模式一预览全量", null, EventSource.MODE_TARGET_TABLE, "PAY_ORDER",
                "v_tgt_pay_order", null, null, requestId()));
        var previewAll = eventSourceService.preview(mode1All.id(), new EventSourcePreviewRequest(null, 200));
        assertThat(previewAll.rows().size()).isGreaterThanOrEqualTo(3);

        // 模式二：绑定变量（amount > ? AND biz_no LIKE ?）→ 确定命中 2 行
        EventSourceResponse mode2 = eventSourceService.create(new EventSourceCreateRequest(
                esCode(), "模式二预览", null, EventSource.MODE_SQL_VIEW, "PAY_ORDER", "v_tgt_pay_order",
                null, "SELECT t.target_id, t.biz_no, t.amount FROM v_tgt_pay_order t "
                        + "WHERE t.amount > ? AND t.biz_no LIKE ?",
                requestId()));
        var preview2 = eventSourceService.preview(mode2.id(),
                new EventSourcePreviewRequest(List.of("100.00", casePrefix + "%"), 20));
        assertThat(preview2.rows()).hasSize(2);

        // 模式二：行数上限截断（全表 >= 3 行，maxRows=2 → 截断）
        EventSourceResponse mode2Limit = eventSourceService.create(new EventSourceCreateRequest(
                esCode(), "模式二截断", null, EventSource.MODE_SQL_VIEW, "PAY_ORDER", "v_tgt_pay_order",
                null, "SELECT t.target_id FROM v_tgt_pay_order t", requestId()));
        var previewLimit = eventSourceService.preview(mode2Limit.id(), new EventSourcePreviewRequest(null, 2));
        assertThat(previewLimit.rows()).hasSize(2);
        assertThat(previewLimit.truncated()).isTrue();
    }

    // ===== 列表排序契约（ADR-0010，真实 PG 排序结果断言）=====

    @Test
    void 列表排序白名单升降序与默认序() {
        String prefix = "ESS_" + UUID.randomUUID().toString().replace("-", "").substring(0, 8).toUpperCase();
        String codeA = prefix + "_A";
        String codeB = prefix + "_B";
        String codeC = prefix + "_C";
        // 编码序与名称序刻意错开：编码升序 A,B,C；名称（CC,BB,AA）对应 A,B,C
        eventSourceService.create(new EventSourceCreateRequest(
                codeA, "CC", null, EventSource.MODE_TARGET_TABLE, "PAY_ORDER", "v_tgt_pay_order", null, null, requestId()));
        eventSourceService.create(new EventSourceCreateRequest(
                codeB, "BB", null, EventSource.MODE_TARGET_TABLE, "PAY_ORDER", "v_tgt_pay_order", null, null, requestId()));
        eventSourceService.create(new EventSourceCreateRequest(
                codeC, "AA", null, EventSource.MODE_TARGET_TABLE, "PAY_ORDER", "v_tgt_pay_order", null, null, requestId()));

        var pageRequest = new com.fmp.accounting.shared.api.PageRequest();
        pageRequest.setPage(1);
        pageRequest.setPageSize(50);

        // 全空 = 默认编码序（与未引入排序参数前一致）
        assertThat(eventSourceService.page(prefix, null, null, null, pageRequest).list())
                .extracting(EventSourceResponse::code).containsExactly(codeA, codeB, codeC);

        // 编码/名称升降序（名称序与编码序错开，证明排序确实生效）
        assertThat(eventSourceService.page(prefix, null, "code", "desc", pageRequest).list())
                .extracting(EventSourceResponse::code).containsExactly(codeC, codeB, codeA);
        assertThat(eventSourceService.page(prefix, null, "name", "asc", pageRequest).list())
                .extracting(EventSourceResponse::code).containsExactly(codeC, codeB, codeA);
        assertThat(eventSourceService.page(prefix, null, "name", "desc", pageRequest).list())
                .extracting(EventSourceResponse::code).containsExactly(codeA, codeB, codeC);

        // 更新时间升/降序（并列时间次序不保证，断言整体有序）
        assertThat(eventSourceService.page(prefix, null, "updatedAt", "asc", pageRequest).list())
                .extracting(EventSourceResponse::updatedAt).isSorted();
        assertThat(eventSourceService.page(prefix, null, "updatedAt", "desc", pageRequest).list())
                .extracting(EventSourceResponse::updatedAt)
                .isSortedAccordingTo(java.util.Comparator.reverseOrder());

        // 白名单外值失败安全：落入默认编码序
        assertThat(eventSourceService.page(prefix, null, "bogus", "desc", pageRequest).list())
                .extracting(EventSourceResponse::code).containsExactly(codeA, codeB, codeC);
    }

    // ===== 私有辅助 =====

    private static String esCode() {
        return "ES-" + UUID.randomUUID().toString().replace("-", "").substring(0, 16).toUpperCase();
    }

    private static String fgCode() {
        return "FG-" + UUID.randomUUID().toString().replace("-", "").substring(0, 16).toUpperCase();
    }

    private static String requestId() {
        return "req-" + UUID.randomUUID();
    }

    private static String bizNo() {
        return SESSION_PREFIX + UUID.randomUUID().toString().replace("-", "").substring(0, 12).toUpperCase();
    }
}
