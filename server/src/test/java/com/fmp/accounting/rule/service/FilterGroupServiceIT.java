package com.fmp.accounting.rule.service;

import com.fmp.accounting.shared.support.TestDb;

import com.fmp.accounting.rule.api.FilterConditionCreateRequest;
import com.fmp.accounting.rule.api.FilterConditionUpdateRequest;
import com.fmp.accounting.rule.api.FilterGroupCreateRequest;
import com.fmp.accounting.rule.api.FilterGroupResponse;
import com.fmp.accounting.rule.api.FilterGroupUpdateRequest;
import com.fmp.accounting.shared.api.BizException;
import com.fmp.accounting.shared.support.TestTags;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIf;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.time.LocalDate;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 条件组结构化 AST + CRUD 集成测试（P2-05，直连本地真实 PG）。
 *
 * <p>运行模式：本机无 docker，直连本地 PG（{@code jdbc:postgresql://localhost:5432/fmp_dev}，
 * 用户为当前 mac 用户、trust 无密码）。通过环境变量 {@code FILTER_GROUP_IT_LOCAL=true} 启用。
 *
 * <p>Flyway 保持 enabled：启动时对本地库补跑 V11__filter_group.sql，
 * 迁移可执行性与字段白名单种子数据由真实库兜底。
 *
 * <p>数据隔离：每个用例用随机编码前缀插入少量条件组，多次执行互不影响。
 */
@SpringBootTest
@Tag(TestTags.LOCAL)
@EnabledIf(value = "com.fmp.accounting.rule.service.FilterGroupServiceIT#isLocalPgEnabled",
        disabledReason = "未设置 FILTER_GROUP_IT_LOCAL=true，跳过本地直连 PG 集成测试")
class FilterGroupServiceIT {

    static boolean isLocalPgEnabled() {
        return "true".equalsIgnoreCase(System.getenv("FILTER_GROUP_IT_LOCAL"));
    }

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry r) {
        TestDb.apply(r);
        // 保持 Flyway enabled：真实库补跑 V11，迁移可执行性由本测试兜底
    }

    @Autowired
    private FilterGroupService filterGroupService;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Test
    void 同一requestId重放返回首次创建结果() {
        String requestId = "it-" + UUID.randomUUID();
        String code = randomCode();
        var request = new FilterGroupCreateRequest(
                code, "幂等条件组", null, null, LocalDate.of(2026, 1, 1), null, requestId);

        var first = filterGroupService.create(request);
        var replayed = filterGroupService.create(request);

        assertThat(replayed.id()).isEqualTo(first.id());
        assertThat(replayed.code()).isEqualTo(code);
        assertThat(replayed.rowVersion()).isEqualTo(0L);
    }

    @Test
    void 条件组嵌套保存与读取() {
        var parent = filterGroupService.create(new FilterGroupCreateRequest(
                randomCode(), "父条件组", null, null,
                LocalDate.of(2026, 1, 1), null, requestId()));
        assertThat(parent.id()).isNotNull();
        assertThat(parent.logic()).isEqualTo("AND");
        assertThat(parent.parentGroupId()).isNull();
        assertThat(parent.status()).isEqualTo("DRAFT");
        assertThat(parent.rowVersion()).isEqualTo(0L);

        // 子组：父组为 parent，logic=OR
        var child = filterGroupService.create(new FilterGroupCreateRequest(
                randomCode(), "子条件组", "OR", parent.id(),
                LocalDate.of(2026, 1, 1), null, requestId()));
        assertThat(child.parentGroupId()).isEqualTo(parent.id());
        assertThat(child.logic()).isEqualTo("OR");

        // 读取：嵌套关系可还原
        var fetched = filterGroupService.get(child.id());
        assertThat(fetched.parentGroupId()).isEqualTo(parent.id());
        assertThat(fetched.code()).isEqualTo(child.code());

        // 删除保护：父组存在子组时拒绝
        assertThatThrownBy(() -> filterGroupService.delete(parent.id()))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getCode())
                .isEqualTo("RULE_FILTER_GROUP_HAS_CHILDREN");

        // 先删子组再删父组
        filterGroupService.delete(child.id());
        filterGroupService.delete(parent.id());
        assertThatThrownBy(() -> filterGroupService.get(parent.id()))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getCode())
                .isEqualTo("RULE_FILTER_GROUP_NOT_FOUND");
    }

    @Test
    void 条件增删改查全链路() {
        Long groupId = createGroup();

        // 初始为空
        assertThat(filterGroupService.listConditions(groupId)).isEmpty();

        // 新增
        var created = filterGroupService.addCondition(groupId, new FilterConditionCreateRequest(
                "amount", "GE", "100.00", 10));
        assertThat(created.id()).isNotNull();
        assertThat(created.groupId()).isEqualTo(groupId);
        assertThat(created.fieldName()).isEqualTo("amount");
        assertThat(created.operator()).isEqualTo("GE");
        assertThat(created.value()).isEqualTo("100.00");
        assertThat(created.displayOrder()).isEqualTo(10);
        assertThat(created.rowVersion()).isEqualTo(0L);

        // 查询
        assertThat(filterGroupService.listConditions(groupId)).hasSize(1);

        // 更新（乐观锁 rowVersion=0）
        var updated = filterGroupService.updateCondition(groupId, created.id(),
                new FilterConditionUpdateRequest("amount", "LT", "999.99", 20, 0L));
        assertThat(updated.value()).isEqualTo("999.99");
        assertThat(updated.operator()).isEqualTo("LT");
        assertThat(updated.displayOrder()).isEqualTo(20);
        assertThat(updated.rowVersion()).isEqualTo(1L);

        // 删除
        filterGroupService.deleteCondition(groupId, created.id());
        assertThat(filterGroupService.listConditions(groupId)).isEmpty();
    }

    @Test
    void 字段名不在白名单被拒() {
        Long groupId = createGroup();

        assertThatThrownBy(() -> filterGroupService.addCondition(groupId,
                new FilterConditionCreateRequest("evil_col", "EQ", "x", null)))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getCode())
                .isEqualTo("RULE_FILTER_FIELD_NOT_ALLOWED");
    }

    @Test
    void 非法操作符被拒() {
        Long groupId = createGroup();

        assertThatThrownBy(() -> filterGroupService.addCondition(groupId,
                new FilterConditionCreateRequest("amount", "MATCHES", "x", null)))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getCode())
                .isEqualTo("RULE_FILTER_CONDITION_INVALID_OPERATOR");
    }

    @Test
    void 操作符值格式校验与空值操作符忽略value() {
        Long groupId = createGroup();

        // BETWEEN 须两值以半角逗号分隔
        assertThatThrownBy(() -> filterGroupService.addCondition(groupId,
                new FilterConditionCreateRequest("amount", "BETWEEN", "100", null)))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getCode())
                .isEqualTo("RULE_FILTER_CONDITION_VALUE_FORMAT");
        filterGroupService.addCondition(groupId,
                new FilterConditionCreateRequest("amount", "BETWEEN", "100,200", null));

        // IN 不得有空项
        assertThatThrownBy(() -> filterGroupService.addCondition(groupId,
                new FilterConditionCreateRequest("currency", "IN", "CNY,", null)))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getCode())
                .isEqualTo("RULE_FILTER_CONDITION_VALUE_FORMAT");
        filterGroupService.addCondition(groupId,
                new FilterConditionCreateRequest("currency", "IN", "CNY,USD", null));

        // 单值操作符必须有值
        assertThatThrownBy(() -> filterGroupService.addCondition(groupId,
                new FilterConditionCreateRequest("biz_no", "EQ", null, null)))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getCode())
                .isEqualTo("RULE_FILTER_CONDITION_VALUE_REQUIRED");

        // IS_NULL 忽略 value，存空
        var isNull = filterGroupService.addCondition(groupId,
                new FilterConditionCreateRequest("direction", "IS_NULL", "should-be-ignored", null));
        assertThat(isNull.value()).isNull();
    }

    @Test
    void 字段白名单返回预置演示字段() {
        var fields = filterGroupService.listFields();
        assertThat(fields).extracting(f -> f.fieldName())
                .contains("amount", "trans_date", "direction", "currency", "biz_no");
    }

    @Test
    void 条件组乐观锁过期rowVersion返回409() {
        Long groupId = createGroup();
        filterGroupService.update(groupId, new FilterGroupUpdateRequest(
                randomCode(), "第一次更新", "AND", null,
                LocalDate.of(2026, 1, 1), null, 0L));

        assertThatThrownBy(() -> filterGroupService.update(groupId, new FilterGroupUpdateRequest(
                randomCode(), "过期更新", "AND", null,
                LocalDate.of(2026, 1, 1), null, 0L)))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getCode())
                .isEqualTo("RULE_FILTER_GROUP_VERSION_CONFLICT");
    }

    @Test
    void 冻结后update被拒409() {
        Long groupId = createGroup();
        // 条件组冻结走 rule_release 专用端点，此处直置 FROZEN 模拟冻结态（内容不可变）
        jdbcTemplate.update("UPDATE filter_group SET status = 'FROZEN' WHERE id = ?", groupId);

        assertThatThrownBy(() -> filterGroupService.update(groupId, new FilterGroupUpdateRequest(
                randomCode(), "冻结后改名", "AND", null,
                LocalDate.of(2026, 1, 1), null, 0L)))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getCode())
                .isEqualTo("RULE_FILTER_GROUP_FROZEN");
    }

    @Test
    void 冻结后子资源条件增删改被拒409() {
        Long groupId = createGroup();
        var condition = filterGroupService.addCondition(groupId, new FilterConditionCreateRequest(
                "amount", "GE", "100.00", 10));
        // 条件组冻结走 rule_release 专用端点，此处直置 FROZEN 模拟冻结态（内容不可变）
        jdbcTemplate.update("UPDATE filter_group SET status = 'FROZEN' WHERE id = ?", groupId);

        // 子资源操作前校验父对象 DRAFT：FROZEN 后新增/更新/删除条件一律 409
        assertThatThrownBy(() -> filterGroupService.addCondition(groupId, new FilterConditionCreateRequest(
                "amount", "LT", "1.00", 20)))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getCode())
                .isEqualTo("RULE_FILTER_GROUP_FROZEN");
        assertThatThrownBy(() -> filterGroupService.updateCondition(groupId, condition.id(),
                new FilterConditionUpdateRequest("amount", "LT", "1.00", 20, 0L)))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getCode())
                .isEqualTo("RULE_FILTER_GROUP_FROZEN");
        assertThatThrownBy(() -> filterGroupService.deleteCondition(groupId, condition.id()))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getCode())
                .isEqualTo("RULE_FILTER_GROUP_FROZEN");
    }

    private Long createGroup() {
        return filterGroupService.create(new FilterGroupCreateRequest(
                randomCode(), "测试条件组", null, null,
                LocalDate.of(2026, 1, 1), null, requestId())).id();
    }

    // ===== 列表排序契约（ADR-0010，真实 PG 排序结果断言）=====

    @Test
    void 列表排序白名单升降序与默认序() {
        String prefix = "FGS_" + UUID.randomUUID().toString().replace("-", "").substring(0, 8).toUpperCase();
        String codeA = prefix + "_A";
        String codeB = prefix + "_B";
        String codeC = prefix + "_C";
        // 编码序与名称序刻意错开：编码升序 A,B,C；名称（CC,BB,AA）对应 A,B,C
        filterGroupService.create(new FilterGroupCreateRequest(
                codeA, "CC", null, null, LocalDate.of(2026, 1, 1), null, requestId()));
        filterGroupService.create(new FilterGroupCreateRequest(
                codeB, "BB", null, null, LocalDate.of(2026, 1, 1), null, requestId()));
        filterGroupService.create(new FilterGroupCreateRequest(
                codeC, "AA", null, null, LocalDate.of(2026, 1, 1), null, requestId()));

        var pageRequest = new com.fmp.accounting.shared.api.PageRequest();
        pageRequest.setPage(1);
        pageRequest.setPageSize(50);

        // 全空 = 默认编码序（与未引入排序参数前一致）
        assertThat(filterGroupService.page(prefix, null, null, null, pageRequest).list())
                .extracting(FilterGroupResponse::code).containsExactly(codeA, codeB, codeC);

        // 编码/名称升降序（名称序与编码序错开，证明排序确实生效）
        assertThat(filterGroupService.page(prefix, null, "code", "desc", pageRequest).list())
                .extracting(FilterGroupResponse::code).containsExactly(codeC, codeB, codeA);
        assertThat(filterGroupService.page(prefix, null, "name", "asc", pageRequest).list())
                .extracting(FilterGroupResponse::code).containsExactly(codeC, codeB, codeA);
        assertThat(filterGroupService.page(prefix, null, "name", "desc", pageRequest).list())
                .extracting(FilterGroupResponse::code).containsExactly(codeA, codeB, codeC);

        // 更新时间升/降序（并列时间次序不保证，断言整体有序）
        assertThat(filterGroupService.page(prefix, null, "updatedAt", "asc", pageRequest).list())
                .extracting(FilterGroupResponse::updatedAt).isSorted();
        assertThat(filterGroupService.page(prefix, null, "updatedAt", "desc", pageRequest).list())
                .extracting(FilterGroupResponse::updatedAt)
                .isSortedAccordingTo(java.util.Comparator.reverseOrder());

        // 白名单外值失败安全：落入默认编码序
        assertThat(filterGroupService.page(prefix, null, "bogus", "desc", pageRequest).list())
                .extracting(FilterGroupResponse::code).containsExactly(codeA, codeB, codeC);
    }

    private static String randomCode() {
        return "IT_" + UUID.randomUUID().toString().replace("-", "").substring(0, 16).toUpperCase();
    }

    private static String requestId() {
        return "it-" + UUID.randomUUID();
    }
}
