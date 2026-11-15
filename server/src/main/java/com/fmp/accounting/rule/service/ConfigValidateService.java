package com.fmp.accounting.rule.service;

import com.fmp.accounting.masterdata.domain.ValueSet;
import com.fmp.accounting.masterdata.service.ValueSetReadService;
import com.fmp.accounting.rule.api.ConfigValidationError;
import com.fmp.accounting.rule.api.ConfigValidationResponse;
import com.fmp.accounting.rule.api.MappingValidationError;
import com.fmp.accounting.rule.domain.FilterCondition;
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

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 冻结前完整性校验用例（P2-16，概设 §5.3）。
 *
 * <p>P2 阶段可冻结对象仅 {@code filter_group} 与 {@code mapping_def}；本票实现两者完整校验并
 * 输出统一 {@link ConfigValidationResponse}（{@code valid} + {@code errors[path/rule/message]}）。
 * 依赖 P3/P4 的 §5.3 项（事件一对一、分类唯一、凭证完整、数据规则绑定不可改）不在本票范围，
 * 但统一错误结构（path/rule/message）为后续扩展预留。
 *
 * <p>校验口径（与各保存路径一致，命中全部收集、只校验不落库）：
 * <ul>
 *   <li>通用：对象存在（404）、{@code status=DRAFT}、有效期合法；</li>
 *   <li>filter_group：非空（顶层至少一个条件或子组）、条件字段名在 {@code filter_field_meta}
 *       白名单、操作符/value 格式合法且与字段类型相容、条件所属组存在（FK 兜底的防御检查）；</li>
 *   <li>mapping_def：非空（至少一行映射）、映射行取值方式字段齐全/重复目标列/有效期
 *       （复用 {@link MappingDefService#validate}）、引用的 {@code value_set_id} 均存在且未过期
 *       （{@code effective_to} 为空或 &gt; 今天）。</li>
 * </ul>
 *
 * <p>{@code /releases/validate} 端点直接返回本结果（200）；{@link RuleReleaseService#freeze}
 * 冻结前调用本服务，{@code valid=false} 时以 422 统一错误体（{@code details.errors}）拒绝冻结。
 */
@Service
public class ConfigValidateService {

    /** 支持冻结/校验的配置类型（P2 阶段两类，与 RuleReleaseService 一致） */
    private static final Set<String> CONFIG_TYPES = Set.of("filter_group", "mapping_def");

    /** 配置状态：冻结前必须是草稿态（概设 §5.2 生命周期） */
    private static final String DRAFT = "DRAFT";

    /** 类型化操作符（与 FilterGroupService/FilterEvaluator 一致） */
    private static final Set<String> OPERATORS = Set.of(
            "EQ", "NE", "GT", "GE", "LT", "LE", "BETWEEN", "IN", "LIKE", "CONTAINS", "IS_NULL", "NOT_NULL");

    /** 空值操作符：无条件值 */
    private static final Set<String> NULL_ONLY_OPERATORS = Set.of("IS_NULL", "NOT_NULL");

    /** 有序比较操作符：BOOLEAN 不参与大小比较 */
    private static final Set<String> ORDERED_OPERATORS = Set.of("GT", "GE", "LT", "LE", "BETWEEN");

    private final FilterGroupMapper filterGroupMapper;
    private final FilterConditionMapper filterConditionMapper;
    private final FilterFieldMetaMapper filterFieldMetaMapper;
    private final MappingDefMapper mappingDefMapper;
    private final MappingItemMapper mappingItemMapper;
    private final ValueSetReadService valueSetReadService;
    private final MappingDefService mappingDefService;

    public ConfigValidateService(FilterGroupMapper filterGroupMapper,
                                 FilterConditionMapper filterConditionMapper,
                                 FilterFieldMetaMapper filterFieldMetaMapper,
                                 MappingDefMapper mappingDefMapper,
                                 MappingItemMapper mappingItemMapper,
                                 ValueSetReadService valueSetReadService,
                                 MappingDefService mappingDefService) {
        this.filterGroupMapper = filterGroupMapper;
        this.filterConditionMapper = filterConditionMapper;
        this.filterFieldMetaMapper = filterFieldMetaMapper;
        this.mappingDefMapper = mappingDefMapper;
        this.mappingItemMapper = mappingItemMapper;
        this.valueSetReadService = valueSetReadService;
        this.mappingDefService = mappingDefService;
    }

    /**
     * 冻结前完整性校验：只校验不落库，返回全部命中明细（{@code valid=false} 时）。
     * 对象不存在 404；非法 configType 400。
     */
    @Transactional(readOnly = true)
    public ConfigValidationResponse validate(String configType, Long configId) {
        requireConfigType(configType);
        return "filter_group".equals(configType)
                ? validateFilterGroup(configId)
                : validateMapping(configId);
    }

    // ===== filter_group =====

    private ConfigValidationResponse validateFilterGroup(Long configId) {
        FilterGroup root = requireGroup(configId);
        List<ConfigValidationError> errors = new ArrayList<>();
        validateStatus(root.status(), "filter_group.status", errors);
        if (root.effectiveFrom() != null && root.effectiveTo() != null
                && !root.effectiveFrom().isBefore(root.effectiveTo())) {
            errors.add(error("filter_group.effectiveTo", "RULE_VALIDATE_PERIOD_INVALID",
                    "有效期须满足 effectiveFrom < effectiveTo"));
        }

        Map<String, FilterFieldMeta> metaByName = filterFieldMetaMapper.selectAll().stream()
                .collect(Collectors.toMap(FilterFieldMeta::fieldName, Function.identity(), (a, b) -> a));

        List<FilterGroup> tree = new ArrayList<>();
        List<FilterCondition> conditions = new ArrayList<>();
        collectTree(root, tree, conditions, new HashSet<>(), new HashSet<>(), errors);

        boolean rootHasCondition = conditions.stream()
                .anyMatch(c -> Objects.equals(c.groupId(), root.id()));
        boolean rootHasChild = tree.stream()
                .anyMatch(g -> Objects.equals(g.parentGroupId(), root.id()));
        if (!rootHasCondition && !rootHasChild) {
            errors.add(error("filter_group", "RULE_VALIDATE_EMPTY",
                    "条件组无子组/条件，请先完善配置：id=" + configId));
        }

        Set<Long> groupIds = tree.stream()
                .map(FilterGroup::id)
                .collect(Collectors.toSet());
        for (int i = 0; i < conditions.size(); i++) {
            FilterCondition condition = conditions.get(i);
            String base = "filter_condition[" + i + "]";
            // 无孤立条件：条件所属组必须在树内（FK 兜底，防御性校验）
            if (condition.groupId() == null || !groupIds.contains(condition.groupId())) {
                errors.add(error(base, "RULE_VALIDATE_ORPHAN_CONDITION",
                        "条件所属组不存在或不在条件组树内：conditionId=" + condition.id()));
                continue;
            }
            validateCondition(condition, metaByName, base, errors);
        }
        return ConfigValidationResponse.of(errors);
    }

    /**
     * 深度优先收集条件组树（根 + 全部后代）与全部叶子条件，并按显示顺序、主键升序稳定排序；
     * 遇环报错并停止继续递归（parent_group_id 外键允许环形数据，防御性处理）。
     */
    private void collectTree(FilterGroup group,
                             List<FilterGroup> tree,
                             List<FilterCondition> conditions,
                             Set<Long> visited,
                             Set<Long> path,
                             List<ConfigValidationError> errors) {
        if (path.contains(group.id())) {
            errors.add(error("filter_group", "RULE_VALIDATE_STRUCTURE_CYCLE",
                    "条件组树存在环：groupId=" + group.id()));
            return;
        }
        if (!visited.add(group.id())) {
            // 共享子组：已处理过，跳过避免重复收集
            return;
        }
        tree.add(group);
        path.add(group.id());
        try {
            List<FilterCondition> groupConditions = new ArrayList<>(
                    filterConditionMapper.selectByGroupId(group.id()));
            groupConditions.sort(Comparator
                    .comparingInt((FilterCondition c) -> c.displayOrder() == null ? 0 : c.displayOrder())
                    .thenComparingLong(c -> c.id() == null ? 0L : c.id()));
            conditions.addAll(groupConditions);

            List<FilterGroup> children = new ArrayList<>(
                    filterGroupMapper.selectByParentGroupId(group.id()));
            children.sort(Comparator.comparingLong(g -> g.id() == null ? 0L : g.id()));
            for (FilterGroup child : children) {
                collectTree(child, tree, conditions, visited, path, errors);
            }
        } finally {
            path.remove(group.id());
        }
    }

    /**
     * 单条件校验（收集模式）：操作符合法 → 字段名在白名单 → 操作符与字段类型相容 → 条件值格式/可解析性。
     */
    private void validateCondition(FilterCondition condition,
                                   Map<String, FilterFieldMeta> metaByName,
                                   String base,
                                   List<ConfigValidationError> errors) {
        String operator = condition.operator();
        if (!OPERATORS.contains(operator)) {
            errors.add(error(base + ".operator", "RULE_VALIDATE_OPERATOR_INVALID",
                    "非法操作符：" + operator
                            + "（须为 EQ/NE/GT/GE/LT/LE/BETWEEN/IN/LIKE/CONTAINS/IS_NULL/NOT_NULL 之一）"));
            return;
        }

        FilterFieldMeta meta = metaByName.get(condition.fieldName());
        if (meta == null) {
            errors.add(error(base + ".fieldName", "RULE_VALIDATE_FIELD_NOT_ALLOWED",
                    "字段名不在元数据白名单内：" + condition.fieldName()));
            return;
        }
        if (NULL_ONLY_OPERATORS.contains(operator)) {
            // IS_NULL/NOT_NULL：值忽略，字段名已过白名单即可
            return;
        }

        String fieldType = meta.fieldType();
        if (("LIKE".equals(operator) || "CONTAINS".equals(operator)) && !"CHAR".equals(fieldType)) {
            errors.add(error(base + ".operator", "RULE_VALIDATE_TYPE_MISMATCH",
                    "操作符 " + operator + " 仅支持 CHAR 字段：" + condition.fieldName() + "（" + fieldType + "）"));
            return;
        }
        if ("BOOLEAN".equals(fieldType) && ORDERED_OPERATORS.contains(operator)) {
            errors.add(error(base + ".operator", "RULE_VALIDATE_TYPE_MISMATCH",
                    "BOOLEAN 字段不参与大小比较：" + condition.fieldName() + " 不支持 " + operator));
            return;
        }

        String value = condition.value();
        if (value == null || value.trim().isEmpty()) {
            errors.add(error(base + ".value", "RULE_VALIDATE_VALUE_REQUIRED",
                    "操作符 " + operator + " 需要条件值：fieldName=" + condition.fieldName()));
            return;
        }
        if ("BETWEEN".equals(operator)) {
            String[] parts = value.split(",", -1);
            if (parts.length != 2 || parts[0].trim().isEmpty() || parts[1].trim().isEmpty()) {
                errors.add(error(base + ".value", "RULE_VALIDATE_VALUE_FORMAT",
                        "BETWEEN 条件值须为两值以半角逗号分隔：" + value));
                return;
            }
            if (!parseable(parts[0].trim(), fieldType) || !parseable(parts[1].trim(), fieldType)) {
                errors.add(error(base + ".value", "RULE_VALIDATE_TYPE_MISMATCH",
                        "BETWEEN 条件值无法解析为字段类型 " + fieldType + "：" + value));
            }
        } else if ("IN".equals(operator)) {
            String[] parts = value.split(",", -1);
            boolean hasBlank = false;
            boolean unparseable = false;
            for (String part : parts) {
                String item = part.trim();
                if (item.isEmpty()) {
                    hasBlank = true;
                } else if (!parseable(item, fieldType)) {
                    unparseable = true;
                }
            }
            if (hasBlank) {
                errors.add(error(base + ".value", "RULE_VALIDATE_VALUE_FORMAT",
                        "IN 条件值须为逗号分隔的多个值，且不得有空项：" + value));
            } else if (unparseable) {
                errors.add(error(base + ".value", "RULE_VALIDATE_TYPE_MISMATCH",
                        "IN 条件值无法解析为字段类型 " + fieldType + "：" + value));
            }
        } else if (!parseable(value.trim(), fieldType)) {
            errors.add(error(base + ".value", "RULE_VALIDATE_TYPE_MISMATCH",
                    "条件值无法解析为字段类型 " + fieldType + "：" + condition.fieldName()
                            + " " + operator + " '" + value + "'"));
        }
    }

    // ===== mapping_def =====

    private ConfigValidationResponse validateMapping(Long configId) {
        MappingDef def = requireMapping(configId);
        List<MappingItem> items = mappingItemMapper.selectByMappingId(configId);
        List<ConfigValidationError> errors = new ArrayList<>();
        validateStatus(def.status(), "mapping_def.status", errors);

        if (items.isEmpty()) {
            errors.add(error("mapping_def", "RULE_VALIDATE_EMPTY",
                    "映射定义无映射行，请先完善配置：id=" + configId));
        }

        // 复用 MappingDefService.validate：有效期、取值方式字段齐全、重复目标列
        for (MappingValidationError mappingError : mappingDefService.validate(configId).errors()) {
            errors.add(convertMappingError(mappingError, items));
        }

        // 引用的值集均须存在且未过期（effective_to 为空或 > 今天，[from,to) 语义下当日已失效）
        Set<Long> valueSetIds = items.stream()
                .map(MappingItem::valueSetId)
                .filter(Objects::nonNull)
                .collect(Collectors.toSet());
        Map<Long, ValueSet> valueSetById = new HashMap<>();
        for (Long valueSetId : valueSetIds) {
            valueSetReadService.findById(valueSetId).ifPresent(vs -> valueSetById.put(valueSetId, vs));
        }
        for (int i = 0; i < items.size(); i++) {
            MappingItem item = items.get(i);
            if (item.valueSetId() == null) {
                continue;
            }
            ValueSet valueSet = valueSetById.get(item.valueSetId());
            if (valueSet != null && valueSet.effectiveTo() != null
                    && !valueSet.effectiveTo().isAfter(LocalDate.now())) {
                errors.add(error("mapping_item[" + i + "].valueSetId", "RULE_VALIDATE_VALUE_SET_EXPIRED",
                        "值集已过期：id=" + item.valueSetId() + "（effectiveTo=" + valueSet.effectiveTo() + "）"));
            }
        }
        return ConfigValidationResponse.of(errors);
    }

    /**
     * 映射校验错误转换：复用 {@link MappingDefService#validate} 的规则码（前缀 {@code RULE_VALIDATE_}），
     * 并把 itemId 定位为映射行下标路径。
     */
    private static ConfigValidationError convertMappingError(MappingValidationError mappingError,
                                                             List<MappingItem> items) {
        if ("INVALID_PERIOD".equals(mappingError.rule())) {
            return error("mapping_def.effectiveTo", "RULE_VALIDATE_PERIOD_INVALID", mappingError.message());
        }
        if (mappingError.itemId() == null) {
            // 重复目标列：定位到重复出现的那一行（第二次出现）
            int index = duplicateIndexOf(items, mappingError.targetField());
            return error("mapping_item[" + (index < 0 ? "?" : index) + "].targetField",
                    "RULE_VALIDATE_" + mappingError.rule(), mappingError.message());
        }
        int index = indexOf(items, mappingError.itemId());
        String attribute = attributeForRule(mappingError.rule());
        return error("mapping_item[" + (index < 0 ? "?" : index) + "]." + attribute,
                "RULE_VALIDATE_" + mappingError.rule(), mappingError.message());
    }

    /**
     * 映射行规则码 → 对应属性名（路径尾段）。
     */
    private static String attributeForRule(String rule) {
        return switch (rule) {
            case "TARGET_FIELD_REQUIRED" -> "targetField";
            case "VALUE_METHOD_INVALID" -> "valueMethod";
            case "SOURCE_FIELD_REQUIRED" -> "sourceField";
            case "CONSTANT_VALUE_REQUIRED" -> "constantValue";
            case "VALUE_SET_REQUIRED", "VALUE_SET_NOT_FOUND" -> "valueSetId";
            case "CONCAT_ORDER_REQUIRED" -> "concatOrder";
            default -> "targetField";
        };
    }

    private static int indexOf(List<MappingItem> items, Long itemId) {
        for (int i = 0; i < items.size(); i++) {
            if (Objects.equals(items.get(i).id(), itemId)) {
                return i;
            }
        }
        return -1;
    }

    private static int duplicateIndexOf(List<MappingItem> items, String targetField) {
        String target = targetField == null ? null : targetField.trim();
        int seen = 0;
        for (int i = 0; i < items.size(); i++) {
            String itemTarget = items.get(i).targetField() == null ? null : items.get(i).targetField().trim();
            if (Objects.equals(target, itemTarget) && ++seen == 2) {
                return i;
            }
        }
        return -1;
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

    private static void validateStatus(String status, String path, List<ConfigValidationError> errors) {
        if (!DRAFT.equals(status)) {
            errors.add(error(path, "RULE_VALIDATE_STATUS_NOT_DRAFT",
                    "冻结前必须是草稿态（DRAFT）：status=" + status));
        }
    }

    private static void requireConfigType(String configType) {
        if (configType == null || !CONFIG_TYPES.contains(configType)) {
            throw BizException.badRequest("RULE_RELEASE_INVALID_CONFIG_TYPE",
                    "configType 须为 filter_group/mapping_def 之一：" + configType);
        }
    }

    private static ConfigValidationError error(String path, String rule, String message) {
        return new ConfigValidationError(path, rule, message);
    }

    /**
     * 条件值能否解析为字段类型（类型检查收集模式；CHAR 恒可解析）。
     */
    private static boolean parseable(String text, String fieldType) {
        try {
            return switch (fieldType) {
                case "CHAR" -> true;
                case "NUMBER", "DECIMAL" -> {
                    new BigDecimal(text);
                    yield true;
                }
                case "DATE" -> {
                    LocalDate.parse(text);
                    yield true;
                }
                case "BOOLEAN" -> "true".equalsIgnoreCase(text) || "false".equalsIgnoreCase(text);
                default -> false;
            };
        } catch (RuntimeException e) {
            return false;
        }
    }
}
