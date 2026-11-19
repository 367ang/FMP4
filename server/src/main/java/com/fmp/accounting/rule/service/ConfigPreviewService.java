package com.fmp.accounting.rule.service;

import com.fmp.accounting.masterdata.service.ValueSetReadService;
import com.fmp.accounting.rule.api.FilterConditionPreview;
import com.fmp.accounting.rule.api.MappingPreviewError;
import com.fmp.accounting.rule.api.PreviewResponse;
import com.fmp.accounting.rule.domain.FilterCondition;
import com.fmp.accounting.rule.domain.FilterEvaluationException;
import com.fmp.accounting.rule.domain.FilterEvaluator;
import com.fmp.accounting.rule.domain.FilterFieldMeta;
import com.fmp.accounting.rule.domain.FilterGroup;
import com.fmp.accounting.rule.domain.MappingDef;
import com.fmp.accounting.rule.domain.MappingItem;
import com.fmp.accounting.rule.infra.FilterConditionMapper;
import com.fmp.accounting.rule.infra.FilterFieldMetaMapper;
import com.fmp.accounting.rule.infra.FilterGroupMapper;
import com.fmp.accounting.rule.infra.MappingDefMapper;
import com.fmp.accounting.rule.infra.MappingItemMapper;
import com.fmp.accounting.shared.api.BizException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 样本预览用例（P2-17，概设 §4.3 / §5.4）：用一行样本记录解释配置，展示命中分类/候选结果与错误；
 * 预览只在只读事务中执行，不写任何表、不执行任意脚本。
 *
 * <ul>
 *   <li>filter_group：复用 {@link FilterEvaluator} 求值整体命中 + 逐条件命中明细（前端不另写规则解释器）；</li>
 *   <li>mapping_def：复用 {@link MappingExecutor}（P3-07 抽取的映射执行单源实现）计算目标字段——
 *       SOURCE 取样本源字段值、CONSTANT 用常数、VALUESET 按样本字段值匹配 {@code item_code}
 *       返回 {@code item_label}（未匹配返回 null 并注明）、CONCAT 按片段顺序拼接
 *       {@code source_field} 样本值与 {@code constant_value} 常数。</li>
 * </ul>
 *
 * <p>金额/数值不做浮点运算：拼接按字符串、比较用 BigDecimal（账务红线第 1/8 条）。
 */
@Service
public class ConfigPreviewService {

    /** 支持预览的配置类型（与 RuleReleaseService/ConfigValidateService 一致） */
    private static final Set<String> CONFIG_TYPES = Set.of("filter_group", "mapping_def");

    private final FilterGroupMapper filterGroupMapper;
    private final FilterConditionMapper filterConditionMapper;
    private final FilterFieldMetaMapper filterFieldMetaMapper;
    private final MappingDefMapper mappingDefMapper;
    private final MappingItemMapper mappingItemMapper;
    private final ValueSetReadService valueSetReadService;

    public ConfigPreviewService(FilterGroupMapper filterGroupMapper,
                                FilterConditionMapper filterConditionMapper,
                                FilterFieldMetaMapper filterFieldMetaMapper,
                                MappingDefMapper mappingDefMapper,
                                MappingItemMapper mappingItemMapper,
                                ValueSetReadService valueSetReadService) {
        this.filterGroupMapper = filterGroupMapper;
        this.filterConditionMapper = filterConditionMapper;
        this.filterFieldMetaMapper = filterFieldMetaMapper;
        this.mappingDefMapper = mappingDefMapper;
        this.mappingItemMapper = mappingItemMapper;
        this.valueSetReadService = valueSetReadService;
    }

    /**
     * 样本预览：只读事务，不写任何表。对象不存在 404；非法 configType 400；
     * 样本值无法解析为字段类型/条件配置非法时以 422 统一错误体返回求值错误。
     */
    @Transactional(readOnly = true)
    public PreviewResponse preview(String configType, Long configId, Map<String, String> sample) {
        requireConfigType(configType);
        Map<String, String> row = sample == null ? Map.of() : sample;
        return "filter_group".equals(configType)
                ? previewFilterGroup(configId, row)
                : previewMapping(configId, row);
    }

    // ===== filter_group =====

    private PreviewResponse previewFilterGroup(Long configId, Map<String, String> sample) {
        FilterGroup root = requireGroup(configId);
        List<FilterGroup> tree = new ArrayList<>();
        List<FilterCondition> conditions = new ArrayList<>();
        collectTree(root, tree, conditions, new HashSet<>(), new HashSet<>());
        List<FilterFieldMeta> metas = filterFieldMetaMapper.selectAll();
        Map<String, Object> row = new HashMap<>(sample);

        try {
            boolean matched = FilterEvaluator.evaluate(root, tree, conditions, metas, row);
            List<FilterConditionPreview> details = FilterEvaluator
                    .evaluateConditionDetails(root, tree, conditions, metas, row)
                    .stream()
                    .map(e -> {
                        String path = "condition[field=" + e.fieldName() + "][" + e.operator() + "] "
                                + (e.hit() ? "命中" : "未命中");
                        return new FilterConditionPreview(path, e.fieldName(), e.operator(), e.value(), e.hit());
                    })
                    .toList();
            String path = details.stream().map(FilterConditionPreview::path).collect(Collectors.joining("；"));
            return PreviewResponse.forFilterGroup(matched, path, details);
        } catch (FilterEvaluationException e) {
            // 配置非法或样本值无法解析为字段类型：预览不吞异常，以 422 统一错误体返回
            throw BizException.unprocessable(e.getCode(), e.getMessage(), Map.of());
        }
    }

    /**
     * 深度优先收集条件组树（根 + 全部后代）与全部叶子条件；遇环停止继续递归
     * （结构合法性由 {@link FilterEvaluator} 求值时再次校验并抛异常）。
     */
    private void collectTree(FilterGroup group,
                             List<FilterGroup> tree,
                             List<FilterCondition> conditions,
                             Set<Long> visited,
                             Set<Long> path) {
        if (path.contains(group.id()) || !visited.add(group.id())) {
            return;
        }
        tree.add(group);
        path.add(group.id());
        try {
            conditions.addAll(filterConditionMapper.selectByGroupId(group.id()));
            for (FilterGroup child : filterGroupMapper.selectByParentGroupId(group.id())) {
                collectTree(child, tree, conditions, visited, path);
            }
        } finally {
            path.remove(group.id());
        }
    }

    // ===== mapping_def =====

    /**
     * 映射预览：解析逻辑复用 {@link MappingExecutor}（P3-07 抽取的单源实现，
     * 与数据规则 MAPPING 取值执行同口径）；预览差异仅在材料来源——
     * 映射行取当前配置（mapping_item）、值集标签经 {@link ValueSetReadService} 实时读取。
     */
    private PreviewResponse previewMapping(Long configId, Map<String, String> sample) {
        requireMapping(configId);
        List<MappingItem> items = mappingItemMapper.selectByMappingId(configId);
        Map<Long, Map<String, String>> valueSetLabels = loadValueSetLabels(items);
        MappingExecutor.MappingResult result = MappingExecutor.execute(
                items.stream().map(ConfigPreviewService::toSnapshot).toList(), sample, valueSetLabels);
        List<MappingPreviewError> errors = result.errors().stream()
                .map(e -> new MappingPreviewError(e.targetField(), e.rule(), e.message()))
                .toList();
        return PreviewResponse.forMappingDef(result.values(), errors);
    }

    /** 映射定义行 → 执行快照行（仅执行所需字段） */
    private static MappingExecutor.MappingItemSnapshot toSnapshot(MappingItem item) {
        return new MappingExecutor.MappingItemSnapshot(item.targetField(), item.valueMethod(),
                item.sourceField(), item.constantValue(), item.valueSetId(), item.concatOrder());
    }

    /** 加载映射行引用的全部值集标签（valueSetId → itemCode → itemLabel，预览低频，一次一查） */
    private Map<Long, Map<String, String>> loadValueSetLabels(List<MappingItem> items) {
        Map<Long, Map<String, String>> labels = new HashMap<>();
        for (MappingItem item : items) {
            if (item.valueSetId() == null || labels.containsKey(item.valueSetId())) {
                continue;
            }
            Map<String, String> itemLabels = new HashMap<>();
            valueSetReadService.listItems(item.valueSetId())
                    .forEach(valueItem -> itemLabels.put(valueItem.itemCode(), valueItem.itemLabel()));
            labels.put(item.valueSetId(), itemLabels);
        }
        return labels;
    }

    // ===== 私有辅助 =====

    private FilterGroup requireGroup(Long configId) {
        return filterGroupMapper.selectById(configId)
                .orElseThrow(() -> BizException.notFound("RULE_RELEASE_CONFIG_NOT_FOUND",
                        "条件组不存在：id=" + configId));
    }

    private MappingDef requireMapping(Long configId) {
        return mappingDefMapper.selectById(configId)
                .orElseThrow(() -> BizException.notFound("RULE_RELEASE_CONFIG_NOT_FOUND",
                        "映射定义不存在：id=" + configId));
    }

    private static void requireConfigType(String configType) {
        if (configType == null || !CONFIG_TYPES.contains(configType)) {
            throw BizException.badRequest("RULE_RELEASE_INVALID_CONFIG_TYPE",
                    "configType 须为 filter_group/mapping_def 之一：" + configType);
        }
    }
}
