package com.fmp.accounting.rule.service;

import com.fmp.accounting.masterdata.domain.ValueSet;
import com.fmp.accounting.masterdata.infra.ValueSetMapper;
import com.fmp.accounting.rule.api.ConfigValidationError;
import com.fmp.accounting.rule.api.FilterConditionCreateRequest;
import com.fmp.accounting.rule.api.FilterGroupCreateRequest;
import com.fmp.accounting.rule.api.MappingDefCreateRequest;
import com.fmp.accounting.rule.api.ReleaseResponse;
import com.fmp.accounting.rule.domain.FilterCondition;
import com.fmp.accounting.rule.domain.MappingItem;
import com.fmp.accounting.rule.infra.FilterConditionMapper;
import com.fmp.accounting.rule.infra.MappingItemMapper;
import com.fmp.accounting.shared.api.BizException;
import com.fmp.accounting.shared.support.TestTags;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIf;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 冻结前完整性校验集成测试（P2-16，直连本地真实 PG）。
 *
 * <p>运行模式：本机无 docker，直连本地 PG（{@code jdbc:postgresql://localhost:5432/fmp_dev}，
 * 用户为当前 mac 用户、trust 无密码）。通过环境变量 {@code CONFIG_VALIDATE_IT_LOCAL=true} 启用。
 *
 * <p>覆盖：filter_group 空组拒绝、字段不在白名单拒绝、mapping 缺来源/重复目标列拒绝、
 * 引用值集已过期拒绝、校验通过可冻结、冻结前 status 非 DRAFT 拒绝。
 * 「引用值集不存在」受 mapping_item.value_set_id 外键兜底无法在真实库造数，
 * 由 {@link ConfigValidateServiceTest}（Mockito 单元）与契约测试覆盖。
 */
@SpringBootTest
@Tag(TestTags.LOCAL)
@EnabledIf(value = "com.fmp.accounting.rule.service.ConfigValidateServiceLocalIT#isLocalPgEnabled",
        disabledReason = "未设置 CONFIG_VALIDATE_IT_LOCAL=true，跳过本地直连 PG 集成测试")
class ConfigValidateServiceLocalIT {

    static boolean isLocalPgEnabled() {
        return "true".equalsIgnoreCase(System.getenv("CONFIG_VALIDATE_IT_LOCAL"));
    }

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry r) {
        r.add("spring.datasource.url", () -> "jdbc:postgresql://localhost:5432/fmp_dev");
        r.add("spring.datasource.username", () -> System.getenv().getOrDefault("USER", "postgres"));
        r.add("spring.datasource.password", () -> System.getenv().getOrDefault("DB_PASSWORD", ""));
    }

    @Autowired
    private ConfigValidateService configValidateService;

    @Autowired
    private RuleReleaseService ruleReleaseService;

    @Autowired
    private FilterGroupService filterGroupService;

    @Autowired
    private MappingDefService mappingDefService;

    @Autowired
    private FilterConditionMapper filterConditionMapper;

    @Autowired
    private MappingItemMapper mappingItemMapper;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private ValueSetMapper valueSetMapper;

    @Test
    void filter_group空组校验不通过且冻结被拒422() {
        Long groupId = filterGroupService.create(new FilterGroupCreateRequest(
                randomCode(), "空条件组", null, null,
                LocalDate.of(2026, 1, 1), null)).id();

        var result = configValidateService.validate("filter_group", groupId);
        assertThat(result.valid()).isFalse();
        assertThat(result.errors()).anySatisfy(e -> {
            assertThat(e.path()).isEqualTo("filter_group");
            assertThat(e.rule()).isEqualTo("RULE_VALIDATE_EMPTY");
        });

        assertThatThrownBy(() -> ruleReleaseService.freeze("filter_group", groupId, null))
                .isInstanceOf(BizException.class)
                .satisfies(e -> {
                    BizException be = (BizException) e;
                    assertThat(be.getStatus()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
                    assertThat(be.getCode()).isEqualTo("RULE_VALIDATE_FAILED");
                    assertThat(errorsOf(be)).anySatisfy(err ->
                            assertThat(err.rule()).isEqualTo("RULE_VALIDATE_EMPTY"));
                });
    }

    @Test
    void filter_group条件字段不在白名单校验不通过() {
        Long groupId = createGroup();
        // 绕过保存校验直插非法字段名
        filterConditionMapper.insert(new FilterCondition(null, groupId, "not_allowed_field", "EQ", "x",
                10, null, null, null));

        var result = configValidateService.validate("filter_group", groupId);

        assertThat(result.valid()).isFalse();
        assertThat(result.errors()).anySatisfy(e -> {
            assertThat(e.path()).startsWith("filter_condition[");
            assertThat(e.path()).endsWith(".fieldName");
            assertThat(e.rule()).isEqualTo("RULE_VALIDATE_FIELD_NOT_ALLOWED");
        });
    }

    @Test
    void mapping缺来源校验不通过() {
        Long mappingId = createMapping();
        // 绕过保存校验直插 SOURCE 缺 sourceField 的非法行
        mappingItemMapper.insert(new MappingItem(null, mappingId, "amount", "SOURCE",
                null, null, null, null, null, 10, null, null, null));

        var result = configValidateService.validate("mapping_def", mappingId);

        assertThat(result.valid()).isFalse();
        assertThat(result.errors()).anySatisfy(e -> {
            assertThat(e.path()).isEqualTo("mapping_item[0].sourceField");
            assertThat(e.rule()).isEqualTo("RULE_VALIDATE_SOURCE_FIELD_REQUIRED");
        });
    }

    @Test
    void mapping重复目标列校验不通过() {
        Long mappingId = createMapping();
        // 直插 "amount" 与 " amount"（唯一索引按原值不冲突，service 按 trim 后判重）
        mappingItemMapper.insert(new MappingItem(null, mappingId, "amount", "SOURCE",
                "pay_amount", null, null, null, null, 10, null, null, null));
        mappingItemMapper.insert(new MappingItem(null, mappingId, " amount", "SOURCE",
                "other_amount", null, null, null, null, 20, null, null, null));

        var result = configValidateService.validate("mapping_def", mappingId);

        assertThat(result.valid()).isFalse();
        assertThat(result.errors()).anySatisfy(e -> {
            assertThat(e.path()).isEqualTo("mapping_item[1].targetField");
            assertThat(e.rule()).isEqualTo("RULE_VALIDATE_TARGET_FIELD_DUPLICATED");
        });
    }

    @Test
    void mapping引用值集已过期校验不通过() {
        String code = randomCode();
        valueSetMapper.insert(new ValueSet(null, code, "已过期值集", null, "FREE",
                LocalDate.of(2026, 1, 1), LocalDate.now().minusDays(1), null, null, null, null));
        Long valueSetId = valueSetMapper.selectByCode(code).orElseThrow().id();

        Long mappingId = createMapping();
        mappingItemMapper.insert(new MappingItem(null, mappingId, "direction", "VALUESET",
                null, null, valueSetId, null, null, 10, null, null, null));

        var result = configValidateService.validate("mapping_def", mappingId);

        assertThat(result.valid()).isFalse();
        assertThat(result.errors()).anySatisfy(e -> {
            assertThat(e.path()).isEqualTo("mapping_item[0].valueSetId");
            assertThat(e.rule()).isEqualTo("RULE_VALIDATE_VALUE_SET_EXPIRED");
        });
    }

    @Test
    void mapping引用今日到期值集视为过期() {
        String code = randomCode();
        valueSetMapper.insert(new ValueSet(null, code, "今日到期值集", null, "FREE",
                LocalDate.of(2026, 1, 1), LocalDate.now(), null, null, null, null));
        Long valueSetId = valueSetMapper.selectByCode(code).orElseThrow().id();

        Long mappingId = createMapping();
        mappingItemMapper.insert(new MappingItem(null, mappingId, "direction", "VALUESET",
                null, null, valueSetId, null, null, 10, null, null, null));

        var result = configValidateService.validate("mapping_def", mappingId);

        // [from,to) 语义：effective_to = 今天当日已失效，须报 VALUE_SET_EXPIRED
        assertThat(result.valid()).isFalse();
        assertThat(result.errors()).anySatisfy(e -> {
            assertThat(e.path()).isEqualTo("mapping_item[0].valueSetId");
            assertThat(e.rule()).isEqualTo("RULE_VALIDATE_VALUE_SET_EXPIRED");
        });
    }

    @Test
    void 校验通过可冻结() {
        Long groupId = createGroupWithCondition();

        var result = configValidateService.validate("filter_group", groupId);
        assertThat(result.valid()).isTrue();
        assertThat(result.errors()).isEmpty();

        ReleaseResponse release = ruleReleaseService.freeze("filter_group", groupId, "tester");
        assertThat(release.versionNo()).isEqualTo(1);
        assertThat(filterGroupService.get(groupId).status()).isEqualTo("FROZEN");
    }

    @Test
    void 冻结前status非DRAFT拒绝() {
        Long groupId = filterGroupService.create(new FilterGroupCreateRequest(
                randomCode(), "已停用条件组", null, null,
                LocalDate.of(2026, 1, 1), null)).id();
        filterGroupService.addCondition(groupId, new FilterConditionCreateRequest(
                "amount", "GE", "100.00", 10));
        // 创建一律 DRAFT，停用态只能经 SQL 直置（无业务禁用端点，模拟非 DRAFT 前置状态）
        jdbcTemplate.update("UPDATE filter_group SET status = 'DISABLED' WHERE id = ?", groupId);

        assertThatThrownBy(() -> ruleReleaseService.freeze("filter_group", groupId, null))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getCode())
                .isEqualTo("RULE_RELEASE_NOT_DRAFT");
    }

    private Long createGroup() {
        return filterGroupService.create(new FilterGroupCreateRequest(
                randomCode(), "校验测试条件组", null, null,
                LocalDate.of(2026, 1, 1), null)).id();
    }

    private Long createGroupWithCondition() {
        Long groupId = createGroup();
        filterGroupService.addCondition(groupId, new FilterConditionCreateRequest(
                "amount", "GE", "100.00", 10));
        return groupId;
    }

    private Long createMapping() {
        return mappingDefService.create(new MappingDefCreateRequest(
                randomCode(), "校验测试映射", LocalDate.of(2026, 1, 1), null)).id();
    }

    @SuppressWarnings("unchecked")
    private static List<ConfigValidationError> errorsOf(BizException e) {
        assertThat(e.getDetails()).isNotNull();
        Object errors = e.getDetails().get("errors");
        assertThat(errors).isInstanceOf(List.class);
        return (List<ConfigValidationError>) errors;
    }

    private static String randomCode() {
        return "CV_" + UUID.randomUUID().toString().replace("-", "").substring(0, 16).toUpperCase();
    }
}
