package com.fmp.accounting.rule.service;

import com.fmp.accounting.masterdata.domain.ValueSetItem;
import com.fmp.accounting.masterdata.infra.ValueSetItemMapper;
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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 样本预览用例（P2-17，概设 §4.3 / §5.4）：用一行样本记录解释配置，展示命中分类/候选结果与错误；
 * 预览只在只读事务中执行，不写任何表、不执行任意脚本。
 *
 * <ul>
 *   <li>filter_group：复用 {@link FilterEvaluator} 求值整体命中 + 逐条件命中明细（前端不另写规则解释器）；</li>
 *   <li>mapping_def：按映射行计算目标字段——SOURCE 取样本源字段值、CONSTANT 用常数、
 *       VALUESET 按样本字段值匹配 {@code item_code} 返回 {@code item_label}（未匹配返回 null 并注明）、
 *       CONCAT 按片段顺序拼接 {@code source_field} 样本值与 {@code constant_value} 常数。</li>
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
    private final ValueSetItemMapper valueSetItemMapper;

    public ConfigPreviewService(FilterGroupMapper filterGroupMapper,
                                FilterConditionMapper filterConditionMapper,
                                FilterFieldMetaMapper filterFieldMetaMapper,
                                MappingDefMapper mappingDefMapper,
                                MappingItemMapper mappingItemMapper,
                                ValueSetItemMapper valueSetItemMapper) {
        this.filterGroupMapper = filterGroupMapper;
        this.filterConditionMapper = filterConditionMapper;
        this.filterFieldMetaMapper = filterFieldMetaMapper;
        this.mappingDefMapper = mappingDefMapper;
        this.mappingItemMapper = mappingItemMapper;
        this.valueSetItemMapper = valueSetItemMapper;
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

    private PreviewResponse previewMapping(Long configId, Map<String, String> sample) {
        requireMapping(configId);
        List<MappingItem> items = mappingItemMapper.selectByMappingId(configId);

        Map<String, String> targetFields = new LinkedHashMap<>();
        List<MappingPreviewError> errors = new ArrayList<>();
        for (MappingItem item : items) {
            String target = item.targetField();
            switch (item.valueMethod()) {
                case "SOURCE" -> previewSource(item, target, sample, targetFields, errors);
                case "CONSTANT" -> targetFields.put(target, item.constantValue());
                case "VALUESET" -> previewValueSet(item, target, sample, targetFields, errors);
                case "CONCAT" -> previewConcat(item, target, sample, targetFields, errors);
                default -> {
                    // 取值方式非法时保存路径/校验已拦截；预览防御性给出错误明细，不中断
                    errors.add(new MappingPreviewError(target, "VALUE_METHOD_INVALID",
                            "取值方式不受支持：" + item.valueMethod()));
                    targetFields.put(target, null);
                }
            }
        }
        return PreviewResponse.forMappingDef(targetFields, errors);
    }

    /**
     * SOURCE：取样本源字段值；缺失时目标值为 null 并记缺失来源明细。
     */
    private void previewSource(MappingItem item, String target, Map<String, String> sample,
                               Map<String, String> targetFields, List<MappingPreviewError> errors) {
        String value = sample.get(item.sourceField());
        if (value == null) {
            errors.add(new MappingPreviewError(target, "SOURCE_FIELD_MISSING",
                    "样本缺少来源字段：" + item.sourceField()));
            targetFields.put(target, null);
        } else {
            targetFields.put(target, value);
        }
    }

    /**
     * VALUESET：取 value_set_id 对应值项，按样本字段值匹配 item_code 返回 item_label；
     * 未匹配返回 null 并注明。样本字段取 {@code sourceField}（兼容既有数据），缺省用目标字段名。
     */
    private void previewValueSet(MappingItem item, String target, Map<String, String> sample,
                                 Map<String, String> targetFields, List<MappingPreviewError> errors) {
        String lookupField = item.sourceField() != null ? item.sourceField() : target;
        String lookup = sample.get(lookupField);
        if (lookup == null) {
            errors.add(new MappingPreviewError(target, "SOURCE_FIELD_MISSING",
                    "样本缺少来源字段：" + lookupField));
            targetFields.put(target, null);
            return;
        }
        Optional<ValueSetItem> matched = valueSetItemMapper.selectByValueSetIdAndItemCode(item.valueSetId(), lookup);
        if (matched.isPresent()) {
            targetFields.put(target, matched.get().itemLabel());
        } else {
            errors.add(new MappingPreviewError(target, "VALUE_SET_ITEM_NOT_MATCHED",
                    "值集未匹配 item_code：" + lookup + "（valueSetId=" + item.valueSetId() + "）"));
            targetFields.put(target, null);
        }
    }

    /**
     * CONCAT：按片段顺序拼接 source_field 样本值与 constant_value 常数（字符串拼接，不参与数值运算）；
     * 来源字段缺失记缺失来源明细，常数仍照常拼接（确定性：不因缺失来源中断整行计算）。
     */
    private void previewConcat(MappingItem item, String target, Map<String, String> sample,
                               Map<String, String> targetFields, List<MappingPreviewError> errors) {
        StringBuilder builder = new StringBuilder();
        boolean missing = false;
        if (item.sourceField() != null) {
            String value = sample.get(item.sourceField());
            if (value == null) {
                missing = true;
                errors.add(new MappingPreviewError(target, "SOURCE_FIELD_MISSING",
                        "样本缺少来源字段：" + item.sourceField()));
            } else {
                builder.append(value);
            }
        }
        if (item.constantValue() != null) {
            builder.append(item.constantValue());
        }
        targetFields.put(target, missing && builder.isEmpty() ? null : builder.toString());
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
