package com.fmp.accounting.rule.service;

import com.fmp.accounting.masterdata.domain.ValueSet;
import com.fmp.accounting.masterdata.domain.ValueSetItem;
import com.fmp.accounting.masterdata.infra.ValueSetItemMapper;
import com.fmp.accounting.masterdata.infra.ValueSetMapper;
import com.fmp.accounting.rule.api.FilterConditionCreateRequest;
import com.fmp.accounting.rule.api.FilterGroupCreateRequest;
import com.fmp.accounting.rule.api.MappingDefCreateRequest;
import com.fmp.accounting.rule.api.MappingItemCreateRequest;
import com.fmp.accounting.rule.api.PreviewResponse;
import com.fmp.accounting.rule.domain.MappingItem;
import com.fmp.accounting.rule.infra.FilterConditionMapper;
import com.fmp.accounting.rule.infra.FilterGroupMapper;
import com.fmp.accounting.rule.infra.MappingItemMapper;
import com.fmp.accounting.rule.infra.ReleaseMapper;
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
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 样本预览集成测试（P2-17，直连本地真实 PG）。
 *
 * <p>运行模式：本机无 docker，直连本地 PG（{@code jdbc:postgresql://localhost:5432/fmp_dev}，
 * 用户为当前 mac 用户、trust 无密码）。通过环境变量 {@code CONFIG_PREVIEW_IT_LOCAL=true} 启用。
 *
 * <p>数据隔离：每个用例用随机编码前缀创建配置对象，多次执行互不影响。
 */
@SpringBootTest
@Tag(TestTags.LOCAL)
@EnabledIf(value = "com.fmp.accounting.rule.service.ConfigPreviewServiceLocalIT#isLocalPgEnabled",
        disabledReason = "未设置 CONFIG_PREVIEW_IT_LOCAL=true，跳过本地直连 PG 集成测试")
class ConfigPreviewServiceLocalIT {

    static boolean isLocalPgEnabled() {
        return "true".equalsIgnoreCase(System.getenv("CONFIG_PREVIEW_IT_LOCAL"));
    }

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry r) {
        r.add("spring.datasource.url", () -> "jdbc:postgresql://localhost:5432/fmp_dev");
        r.add("spring.datasource.username", () -> System.getenv().getOrDefault("USER", "postgres"));
        r.add("spring.datasource.password", () -> System.getenv().getOrDefault("DB_PASSWORD", ""));
    }

    @Autowired
    private ConfigPreviewService configPreviewService;

    @Autowired
    private FilterGroupService filterGroupService;

    @Autowired
    private MappingDefService mappingDefService;

    @Autowired
    private ValueSetMapper valueSetMapper;

    @Autowired
    private ValueSetItemMapper valueSetItemMapper;

    @Autowired
    private FilterGroupMapper filterGroupMapper;

    @Autowired
    private FilterConditionMapper filterConditionMapper;

    @Autowired
    private MappingItemMapper mappingItemMapper;

    @Autowired
    private ReleaseMapper releaseMapper;

    @Test
    void 条件组预览命中与未命中均返回逐条件明细() {
        Long groupId = createGroupWithConditions();

        PreviewResponse hit = configPreviewService.preview("filter_group", groupId,
                Map.of("amount", "150.00", "currency", "CNY"));
        assertThat(hit.matched()).isTrue();
        assertThat(hit.path())
                .contains("condition[field=amount][GE] 命中")
                .contains("condition[field=currency][EQ] 命中");
        assertThat(hit.details()).hasSize(2);
        assertThat(hit.details().get(0).fieldName()).isEqualTo("amount");
        assertThat(hit.details().get(0).hit()).isTrue();

        PreviewResponse miss = configPreviewService.preview("filter_group", groupId,
                Map.of("amount", "99.00", "currency", "CNY"));
        assertThat(miss.matched()).isFalse();
        assertThat(miss.path()).contains("condition[field=amount][GE] 未命中");
        assertThat(miss.details()).anySatisfy(d ->
                assertThat(d.hit()).isFalse());
    }

    @Test
    void 映射预览计算SOURCE常量值集与拼接目标字段() {
        Long valueSetId = createDirectionValueSet();
        Long mappingId = mappingDefService.create(new MappingDefCreateRequest(
                randomCode(), "付款单映射", LocalDate.of(2026, 1, 1), null)).id();
        mappingDefService.addItem(mappingId, new MappingItemCreateRequest(
                "subject_code", "SOURCE", "biz_no", null, null, null, null, null));
        mappingDefService.addItem(mappingId, new MappingItemCreateRequest(
                "currency", "CONSTANT", null, "CNY", null, null, null, null));
        mappingDefService.addItem(mappingId, new MappingItemCreateRequest(
                "direction", "VALUESET", null, null, valueSetId, null, null, null));
        // CONCAT 片段：来源字段 + 常数（服务层 CONCAT 归一化只留 sourceField，此处直接插行验证常数片段拼接）
        mappingItemMapper.insert(new MappingItem(null, mappingId, "concat_key", "CONCAT",
                "biz_no", "-X", null, null, 1, 30, null, null, null));

        PreviewResponse preview = configPreviewService.preview("mapping_def", mappingId,
                Map.of("biz_no", "PO-2026-001", "direction", "DR"));

        assertThat(preview.targetFields())
                .containsEntry("subject_code", "PO-2026-001")
                .containsEntry("currency", "CNY")
                .containsEntry("direction", "借方")
                .containsEntry("concat_key", "PO-2026-001-X");
        assertThat(preview.errors()).isEmpty();
        assertThat(preview.matched()).isNull();
    }

    @Test
    void 映射预览值集未匹配与来源缺失返回错误明细且目标值为null() {
        Long valueSetId = createDirectionValueSet();
        Long mappingId = mappingDefService.create(new MappingDefCreateRequest(
                randomCode(), "付款单映射", LocalDate.of(2026, 1, 1), null)).id();
        mappingDefService.addItem(mappingId, new MappingItemCreateRequest(
                "direction", "VALUESET", null, null, valueSetId, null, null, null));
        mappingDefService.addItem(mappingId, new MappingItemCreateRequest(
                "subject_code", "SOURCE", "biz_no", null, null, null, null, null));

        PreviewResponse preview = configPreviewService.preview("mapping_def", mappingId,
                Map.of("direction", "XX"));

        assertThat(preview.targetFields()).containsEntry("direction", null);
        assertThat(preview.targetFields()).containsEntry("subject_code", null);
        assertThat(preview.errors()).anySatisfy(e ->
                assertThat(e.rule()).isEqualTo("VALUE_SET_ITEM_NOT_MATCHED"));
        assertThat(preview.errors()).anySatisfy(e ->
                assertThat(e.rule()).isEqualTo("SOURCE_FIELD_MISSING"));
    }

    @Test
    void 预览只读不写任何表() {
        Long groupId = createGroupWithConditions();
        Long valueSetId = createDirectionValueSet();
        Long mappingId = mappingDefService.create(new MappingDefCreateRequest(
                randomCode(), "付款单映射", LocalDate.of(2026, 1, 1), null)).id();
        mappingDefService.addItem(mappingId, new MappingItemCreateRequest(
                "direction", "VALUESET", null, null, valueSetId, null, null, null));

        long groupVersionBefore = filterGroupMapper.selectById(groupId).orElseThrow().rowVersion();
        int groupConditionsBefore = filterConditionMapper.selectByGroupId(groupId).size();
        int mappingItemsBefore = mappingItemMapper.selectByMappingId(mappingId).size();
        int releasesBefore = releaseMapper.selectByConfig("filter_group", groupId).size();

        configPreviewService.preview("filter_group", groupId, Map.of("amount", "150.00", "currency", "CNY"));
        configPreviewService.preview("mapping_def", mappingId, Map.of("direction", "DR"));

        assertThat(filterGroupMapper.selectById(groupId).orElseThrow().rowVersion())
                .isEqualTo(groupVersionBefore);
        assertThat(filterConditionMapper.selectByGroupId(groupId)).hasSize(groupConditionsBefore);
        assertThat(mappingItemMapper.selectByMappingId(mappingId)).hasSize(mappingItemsBefore);
        assertThat(releaseMapper.selectByConfig("filter_group", groupId)).hasSize(releasesBefore);
    }

    @Test
    void 非法configType与不存在对象被拒() {
        assertThatThrownBy(() -> configPreviewService.preview("subject", 1L, Map.of()))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getCode())
                .isEqualTo("RULE_RELEASE_INVALID_CONFIG_TYPE");

        assertThatThrownBy(() -> configPreviewService.preview("filter_group", 999999999L, Map.of()))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getCode())
                .isEqualTo("RULE_RELEASE_CONFIG_NOT_FOUND");
    }

    @Test
    void 样本值无法解析为字段类型返回422求值错误() {
        Long groupId = createGroupWithConditions();

        assertThatThrownBy(() -> configPreviewService.preview("filter_group", groupId,
                Map.of("amount", "abc", "currency", "CNY")))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getCode())
                .isEqualTo("RULE_FILTER_EVAL_TYPE_MISMATCH");
    }

    private Long createGroupWithConditions() {
        Long groupId = filterGroupService.create(new FilterGroupCreateRequest(
                randomCode(), "测试条件组", null, null,
                LocalDate.of(2026, 1, 1), null)).id();
        filterGroupService.addCondition(groupId, new FilterConditionCreateRequest(
                "amount", "GE", "100.00", 10));
        filterGroupService.addCondition(groupId, new FilterConditionCreateRequest(
                "currency", "EQ", "CNY", 20));
        return groupId;
    }

    private Long createDirectionValueSet() {
        String code = randomCode();
        valueSetMapper.insert(new ValueSet(null, code, "借贷方向", null, "FREE",
                LocalDate.of(2026, 1, 1), null, null, null, null, null));
        Long valueSetId = valueSetMapper.selectByCode(code).orElseThrow().id();
        valueSetItemMapper.insert(new ValueSetItem(null, valueSetId, "DR", "借方", 1, true,
                LocalDate.of(2026, 1, 1), null, null, null, null));
        valueSetItemMapper.insert(new ValueSetItem(null, valueSetId, "CR", "贷方", 2, true,
                LocalDate.of(2026, 1, 1), null, null, null, null));
        return valueSetId;
    }

    private static String randomCode() {
        return "IT_" + UUID.randomUUID().toString().replace("-", "").substring(0, 16).toUpperCase();
    }
}
