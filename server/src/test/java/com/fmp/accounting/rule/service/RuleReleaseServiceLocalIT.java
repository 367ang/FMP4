package com.fmp.accounting.rule.service;

import com.fmp.accounting.masterdata.domain.ValueSet;
import com.fmp.accounting.masterdata.domain.ValueSetItem;
import com.fmp.accounting.masterdata.infra.ValueSetItemMapper;
import com.fmp.accounting.masterdata.infra.ValueSetMapper;
import com.fmp.accounting.rule.api.ConfigValidationError;
import com.fmp.accounting.rule.api.FilterConditionCreateRequest;
import com.fmp.accounting.rule.api.FilterGroupCreateRequest;
import com.fmp.accounting.rule.api.MappingDefCreateRequest;
import com.fmp.accounting.rule.api.MappingItemCreateRequest;
import com.fmp.accounting.rule.api.ReleaseResponse;
import com.fmp.accounting.shared.api.BizException;
import com.fmp.accounting.shared.support.TestTags;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIf;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 规则发布快照（冻结/解冻/查询）集成测试（P2-14，直连本地真实 PG）。
 *
 * <p>运行模式：本机无 docker，直连本地 PG（{@code jdbc:postgresql://localhost:5432/fmp_dev}，
 * 用户为当前 mac 用户、trust 无密码）。通过环境变量 {@code RELEASE_FREEZE_IT_LOCAL=true} 启用。
 *
 * <p>数据隔离：每个用例用随机编码前缀创建配置对象，多次执行互不影响；
 * 快照不可变且只追加，无需清理。
 */
@SpringBootTest
@Tag(TestTags.LOCAL)
@EnabledIf(value = "com.fmp.accounting.rule.service.RuleReleaseServiceLocalIT#isLocalPgEnabled",
        disabledReason = "未设置 RELEASE_FREEZE_IT_LOCAL=true，跳过本地直连 PG 集成测试")
class RuleReleaseServiceLocalIT {

    static boolean isLocalPgEnabled() {
        return "true".equalsIgnoreCase(System.getenv("RELEASE_FREEZE_IT_LOCAL"));
    }

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry r) {
        r.add("spring.datasource.url", () -> "jdbc:postgresql://localhost:5432/fmp_dev");
        r.add("spring.datasource.username", () -> System.getenv().getOrDefault("USER", "postgres"));
        r.add("spring.datasource.password", () -> System.getenv().getOrDefault("DB_PASSWORD", ""));
        // 保持 Flyway enabled：真实库 V1～V12 已应用，迁移可执行性由真实库兜底
    }

    @Autowired
    private RuleReleaseService ruleReleaseService;

    @Autowired
    private FilterGroupService filterGroupService;

    @Autowired
    private MappingDefService mappingDefService;

    @Autowired
    private ValueSetMapper valueSetMapper;

    @Autowired
    private ValueSetItemMapper valueSetItemMapper;

    @Test
    void 冻结条件组生成快照且同内容哈希可复现() {
        Long groupId = createGroupWithCondition();

        ReleaseResponse first = ruleReleaseService.freeze("filter_group", groupId, "tester");
        assertThat(first.releaseId()).isNotNull();
        assertThat(first.versionNo()).isEqualTo(1);
        assertThat(first.contentHash()).matches("[0-9a-f]{64}");
        assertThat(first.contentJson()).contains("\"amount\"");
        assertThat(first.dependencyJson()).contains("\"fieldType\"");
        assertThat(filterGroupService.get(groupId).status()).isEqualTo("FROZEN");

        // 解冻回草稿再冻结：内容未变 → content_hash 可复现，version_no 递增
        ruleReleaseService.unfreeze("filter_group", groupId, "tester");
        assertThat(filterGroupService.get(groupId).status()).isEqualTo("DRAFT");

        ReleaseResponse second = ruleReleaseService.freeze("filter_group", groupId, "tester");
        assertThat(second.versionNo()).isEqualTo(2);
        assertThat(second.contentHash()).isEqualTo(first.contentHash());

        var latest = ruleReleaseService.latestFrozen("filter_group", groupId);
        assertThat(latest).isPresent();
        assertThat(latest.get().versionNo()).isEqualTo(2);
    }

    @Test
    void 重复冻结被拒() {
        Long groupId = createGroupWithCondition();
        ruleReleaseService.freeze("filter_group", groupId, null);

        assertThatThrownBy(() -> ruleReleaseService.freeze("filter_group", groupId, null))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getCode())
                .isEqualTo("RULE_RELEASE_ALREADY_FROZEN");
    }

    @Test
    void 解冻未冻结配置被拒() {
        Long groupId = createGroupWithCondition();

        assertThatThrownBy(() -> ruleReleaseService.unfreeze("filter_group", groupId, null))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getCode())
                .isEqualTo("RULE_RELEASE_NOT_FROZEN");
    }

    @Test
    void 空内容拒绝冻结() {
        Long groupId = filterGroupService.create(new FilterGroupCreateRequest(
                randomCode(), "空条件组", null, null,
                LocalDate.of(2026, 1, 1), null)).id();
        assertThatThrownBy(() -> ruleReleaseService.freeze("filter_group", groupId, null))
                .isInstanceOf(BizException.class)
                .satisfies(e -> {
                    BizException be = (BizException) e;
                    assertThat(be.getCode()).isEqualTo("RULE_VALIDATE_FAILED");
                    assertThat(errorsOf(be)).anySatisfy(err ->
                            assertThat(err.rule()).isEqualTo("RULE_VALIDATE_EMPTY"));
                });

        Long mappingId = mappingDefService.create(new MappingDefCreateRequest(
                randomCode(), "空映射", LocalDate.of(2026, 1, 1), null)).id();
        assertThatThrownBy(() -> ruleReleaseService.freeze("mapping_def", mappingId, null))
                .isInstanceOf(BizException.class)
                .satisfies(e -> {
                    BizException be = (BizException) e;
                    assertThat(be.getCode()).isEqualTo("RULE_VALIDATE_FAILED");
                    assertThat(errorsOf(be)).anySatisfy(err ->
                            assertThat(err.rule()).isEqualTo("RULE_VALIDATE_EMPTY"));
                });
    }

    @Test
    void 冻结映射定义生成快照并内联值集依赖() {
        Long valueSetId = createValueSetWithItem();
        Long mappingId = mappingDefService.create(new MappingDefCreateRequest(
                randomCode(), "付款单映射", LocalDate.of(2026, 1, 1), null)).id();
        mappingDefService.addItem(mappingId, new MappingItemCreateRequest(
                "direction", "VALUESET", null, null, valueSetId, null, null, null));

        ReleaseResponse release = ruleReleaseService.freeze("mapping_def", mappingId, "tester");
        assertThat(release.versionNo()).isEqualTo(1);
        assertThat(release.contentHash()).matches("[0-9a-f]{64}");
        assertThat(release.contentJson()).contains("\"direction\"");
        assertThat(release.dependencyJson()).contains("\"valueSets\"");
        assertThat(release.dependencyJson()).contains("\"DR\"");
        assertThat(mappingDefService.get(mappingId).status()).isEqualTo("FROZEN");
    }

    @Test
    void 快照列表倒序且内容变更后哈希变化() {
        Long groupId = createGroupWithCondition();
        ReleaseResponse first = ruleReleaseService.freeze("filter_group", groupId, null);
        ruleReleaseService.unfreeze("filter_group", groupId, null);
        filterGroupService.addCondition(groupId, new FilterConditionCreateRequest(
                "currency", "EQ", "CNY", 30));
        ReleaseResponse second = ruleReleaseService.freeze("filter_group", groupId, null);

        assertThat(second.contentHash()).isNotEqualTo(first.contentHash());

        List<ReleaseResponse> releases = ruleReleaseService.listReleases("filter_group", groupId);
        assertThat(releases).hasSize(2);
        assertThat(releases.get(0).versionNo()).isEqualTo(2);
        assertThat(releases.get(1).versionNo()).isEqualTo(1);
    }

    @Test
    void 非法configType与不存在对象被拒() {
        assertThatThrownBy(() -> ruleReleaseService.freeze("subject", 1L, null))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getCode())
                .isEqualTo("RULE_RELEASE_INVALID_CONFIG_TYPE");

        assertThatThrownBy(() -> ruleReleaseService.freeze("filter_group", 999999999L, null))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getCode())
                .isEqualTo("RULE_RELEASE_CONFIG_NOT_FOUND");
    }

    private Long createGroupWithCondition() {
        Long groupId = filterGroupService.create(new FilterGroupCreateRequest(
                randomCode(), "测试条件组", null, null,
                LocalDate.of(2026, 1, 1), null)).id();
        filterGroupService.addCondition(groupId, new FilterConditionCreateRequest(
                "amount", "GE", "100.00", 10));
        return groupId;
    }

    private Long createValueSetWithItem() {
        String code = randomCode();
        valueSetMapper.insert(new ValueSet(null, code, "测试值集", null, "FREE",
                LocalDate.of(2026, 1, 1), null, null, null, null, null));
        Long valueSetId = valueSetMapper.selectByCode(code).orElseThrow().id();
        valueSetItemMapper.insert(new ValueSetItem(null, valueSetId, "DR", "借方", 1, true,
                LocalDate.of(2026, 1, 1), null, null, null, null));
        return valueSetId;
    }

    @SuppressWarnings("unchecked")
    private static List<ConfigValidationError> errorsOf(BizException e) {
        assertThat(e.getDetails()).isNotNull();
        Object errors = e.getDetails().get("errors");
        assertThat(errors).isInstanceOf(List.class);
        return (List<ConfigValidationError>) errors;
    }

    private static String randomCode() {
        return "IT_" + UUID.randomUUID().toString().replace("-", "").substring(0, 16).toUpperCase();
    }
}
