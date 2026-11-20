package com.fmp.accounting.ingestion.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fmp.accounting.ingestion.domain.InterfaceVersion;
import com.fmp.accounting.rule.domain.FilterCondition;
import com.fmp.accounting.rule.domain.FilterFieldMeta;
import com.fmp.accounting.rule.domain.FilterGroup;
import com.fmp.accounting.rule.domain.Release;
import com.fmp.accounting.rule.service.MappingExecutor;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 数据规则执行快照解析器（P3-W4-08 从 {@link TargetSyncService} 提取为包级组件，
 * 同步批与显式更正共用同一还原实现，不复制逻辑——issue #12）：
 * <ul>
 *   <li>{@link #toSnapshot}：rule_release（config_type='data_rule'）content_json +
 *       dependency_json 还原为 {@link DataRuleSnapshot}（字段传递行、筛选门控树、
 *       映射定义行、值集标签快照）；</li>
 *   <li>{@link #filterFieldMetasOf}：接口发布版本 content_json → 筛选求值字段白名单。</li>
 * </ul>
 * 运行时材料一律以发布快照为准（账务红线第 4 条：不回查草稿表）。
 */
@Service
public class DataRuleSnapshotParser {

    private final ObjectMapper objectMapper;

    public DataRuleSnapshotParser(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    /**
     * 发布快照还原为执行材料：content_json（规则头 + 字段传递行）+
     * dependency_json（筛选组树 + 映射定义 + 值集快照）。FilterGroup/FilterCondition 为
     * rule 模块领域 record，执行仅依赖 id/logic/parentGroupId（跨模块类型引用合规）。
     */
    public DataRuleSnapshot toSnapshot(Release release) {
        try {
            JsonNode content = objectMapper.readTree(release.contentJson());
            JsonNode dependency = release.dependencyJson() == null || release.dependencyJson().isBlank()
                    ? null : objectMapper.readTree(release.dependencyJson());

            Map<Long, List<MappingExecutor.MappingItemSnapshot>> mappingItemsById = new HashMap<>();
            Map<Long, String> mappingCodeById = new HashMap<>();
            Map<Long, Map<String, String>> valueSetLabels = new HashMap<>();
            if (dependency != null) {
                parseMappingDefs(dependency.get("mappingDefs"), mappingItemsById, mappingCodeById);
                parseValueSets(dependency.get("valueSets"), valueSetLabels);
            }

            List<DataRuleSnapshot.FieldRule> fields = new ArrayList<>();
            for (JsonNode fieldNode : content.get("fields")) {
                Long mappingDefId = fieldNode.hasNonNull("mappingDefId")
                        ? fieldNode.get("mappingDefId").asLong() : null;
                fields.add(new DataRuleSnapshot.FieldRule(
                        text(fieldNode, "targetField"),
                        text(fieldNode, "sourceType"),
                        text(fieldNode, "sourceFieldCode"),
                        text(fieldNode, "constantValue"),
                        text(fieldNode, "symbol"),
                        fieldNode.path("updateFlag").asBoolean(false),
                        mappingDefId == null ? List.of()
                                : mappingItemsById.getOrDefault(mappingDefId, List.of()),
                        mappingDefId == null ? null : mappingCodeById.get(mappingDefId)));
            }

            JsonNode filterGroupNode = dependency == null ? null : dependency.get("filterGroup");
            FilterTree filterTree = filterGroupNode == null || filterGroupNode.isNull()
                    ? null : restoreFilterTree(filterGroupNode);
            return new DataRuleSnapshot(
                    release.configId(),
                    release.releaseId(),
                    text(content, "code"),
                    text(content, "targetType"),
                    content.path("updateExisting").asBoolean(false),
                    filterTree == null ? null : filterTree.root(),
                    filterTree == null ? List.of() : filterTree.groups(),
                    filterTree == null ? List.of() : filterTree.conditions(),
                    fields,
                    valueSetLabels);
        } catch (Exception e) {
            throw new IllegalStateException("数据规则快照解析失败：releaseId=" + release.releaseId(), e);
        }
    }

    /**
     * 接口发布版本（version_no 倒序首行取最新）content_json 字段 → 筛选求值白名单
     * （FilterFieldMeta：fieldCode→fieldType）。执行材料的类型元数据以发布版本为准
     * （不回查 interface_field_def 草稿表，账务红线第 4 条）。
     */
    public List<FilterFieldMeta> filterFieldMetasOf(List<InterfaceVersion> versions) {
        if (versions.isEmpty()) {
            throw new IllegalStateException("接口无发布版本（接收链保证已发布）");
        }
        try {
            JsonNode content = objectMapper.readTree(versions.get(0).contentJson());
            List<FilterFieldMeta> metas = new ArrayList<>();
            for (JsonNode fieldNode : content.get("fields")) {
                metas.add(new FilterFieldMeta(null, text(fieldNode, "fieldCode"),
                        text(fieldNode, "fieldType"), text(fieldNode, "fieldName"),
                        fieldNode.hasNonNull("length") ? fieldNode.get("length").asInt() : null,
                        fieldNode.hasNonNull("precision") ? fieldNode.get("precision").asInt() : null));
            }
            return metas;
        } catch (Exception e) {
            throw new IllegalStateException("接口发布版本 content_json 解析失败：" + e.getMessage(), e);
        }
    }

    /** 头规范化值 JSON / 行规范化值 JSON → Map（空/NULL 返回空表） */
    public Map<String, Object> parseValues(String valuesJson) {
        if (valuesJson == null || valuesJson.isBlank()) {
            return Map.of();
        }
        try {
            return objectMapper.readValue(valuesJson, new TypeReference<>() {
            });
        } catch (Exception e) {
            throw new IllegalStateException("规范化值 JSON 解析失败：" + e.getMessage(), e);
        }
    }

    /** 行/头字段合并（fieldCode 同接口内唯一，无同名覆盖；行值优先级由合并序保证） */
    public Map<String, Object> mergeRow(Map<String, Object> headerValues, String lineValuesJson) {
        Map<String, Object> row = new HashMap<>(headerValues);
        row.putAll(parseValues(lineValuesJson));
        return row;
    }

    // ===== dependency_json 还原（私有） =====

    /** dependency_json.mappingDefs[] → 映射行快照表（mappingDefId → items）与编码表（错误定位用） */
    private void parseMappingDefs(JsonNode mappingDefs,
                                  Map<Long, List<MappingExecutor.MappingItemSnapshot>> itemsById,
                                  Map<Long, String> codeById) {
        if (mappingDefs == null || !mappingDefs.isArray()) {
            return;
        }
        for (JsonNode defNode : mappingDefs) {
            long defId = defNode.get("id").asLong();
            codeById.put(defId, text(defNode, "code"));
            List<MappingExecutor.MappingItemSnapshot> items = new ArrayList<>();
            for (JsonNode itemNode : defNode.get("items")) {
                items.add(new MappingExecutor.MappingItemSnapshot(
                        text(itemNode, "targetField"),
                        text(itemNode, "valueMethod"),
                        text(itemNode, "sourceField"),
                        text(itemNode, "constantValue"),
                        itemNode.hasNonNull("valueSetId") ? itemNode.get("valueSetId").asLong() : null,
                        itemNode.hasNonNull("concatOrder") ? itemNode.get("concatOrder").asInt() : null));
            }
            itemsById.put(defId, items);
        }
    }

    /** dependency_json.valueSets[] → 值集标签解析表（valueSetId → itemCode → itemLabel） */
    private void parseValueSets(JsonNode valueSets, Map<Long, Map<String, String>> labels) {
        if (valueSets == null || !valueSets.isArray()) {
            return;
        }
        for (JsonNode valueSetNode : valueSets) {
            long valueSetId = valueSetNode.get("id").asLong();
            Map<String, String> itemLabels = new HashMap<>();
            for (JsonNode itemNode : valueSetNode.get("items")) {
                itemLabels.put(text(itemNode, "itemCode"), text(itemNode, "itemLabel"));
            }
            labels.put(valueSetId, itemLabels);
        }
    }

    /** 条件组树还原载体：根组 + 全部节点（含根）+ 全部叶子条件 */
    private record FilterTree(FilterGroup root, List<FilterGroup> groups, List<FilterCondition> conditions) {
    }

    /**
     * dependency_json.filterGroup 嵌套树 → FilterGroup/FilterCondition record 列表：
     * 子组 parentGroupId 按树关系回填（FilterEvaluator 按 parentGroupId 挂接），
     * 其余组件（status/effective 等）执行不依赖，留空。
     */
    private FilterTree restoreFilterTree(JsonNode rootNode) {
        List<FilterGroup> groups = new ArrayList<>();
        List<FilterCondition> conditions = new ArrayList<>();
        FilterGroup root = restoreGroup(rootNode, null, groups, conditions);
        return new FilterTree(root, groups, conditions);
    }

    private FilterGroup restoreGroup(JsonNode node, Long parentGroupId,
                                     List<FilterGroup> groups, List<FilterCondition> conditions) {
        long id = node.get("id").asLong();
        FilterGroup group = new FilterGroup(id, text(node, "code"), text(node, "name"), text(node, "logic"),
                parentGroupId, null, null, null, null, null, null, null);
        groups.add(group);
        for (JsonNode conditionNode : node.get("conditions")) {
            conditions.add(new FilterCondition(null, id, text(conditionNode, "fieldName"),
                    text(conditionNode, "operator"), text(conditionNode, "value"),
                    conditionNode.path("displayOrder").asInt(0), null, null, null));
        }
        for (JsonNode subGroupNode : node.get("subGroups")) {
            restoreGroup(subGroupNode, id, groups, conditions);
        }
        return group;
    }

    private static String text(JsonNode node, String field) {
        JsonNode value = node.get(field);
        return value == null || value.isNull() ? null : value.asText();
    }
}
