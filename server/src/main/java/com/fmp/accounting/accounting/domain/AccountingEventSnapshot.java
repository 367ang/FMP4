package com.fmp.accounting.accounting.domain;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.json.JsonMapper;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 会计事件级冻结快照（config_type='accounting_event'，03BE 定稿格式的执行侧解析，红线 4）。
 *
 * <p>content_json：事件头（accountingDateField/accountingStatusField/remarkField/bizNoField、
 * 冲销三属性 reverseBaseOriginal 等）+ classes[分类节点]（仅非冲销事件打包）；
 * 分类节点：{ id, code, voucherTemplateId, filterGroup(条件组树|null), rules[规则节点] }；
 * 规则节点：{ displayOrder, filterGroup(规则级条件|null), fields[取值行] }；
 * 取值行：{ voucherFieldCode, valueMethod(SOURCE_FIELD|MAPPING|CONSTANT), sourceField,
 * mappingDefId, constantValue, symbol(+1/-1), concatOrder }。
 *
 * <p>dependency_json：{ eventSource{baseView}, viewColumns, forwardEvent, mappingDefs,
 * valueSets, voucherTemplates[{ id, fields 按 display_order 排序 }] }。
 *
 * <p>accounting 经固定 release_id 只读引用，运行时不回查当前最新配置（红线 4）。
 */
public record AccountingEventSnapshot(
        String accountingDateField,
        String bizNoField,
        String baseView,
        List<ClassNode> classes,
        List<Map<String, Object>> mappingDefs,
        Map<Long, Map<String, String>> valueSetItemLabels,
        Map<Long, List<Map<String, Object>>> templatesById) {

    private static final ObjectMapper JSON_MAPPER = JsonMapper.builder().build();
    private static final TypeReference<Map<String, Object>> TREE_TYPE = new TypeReference<>() { };

    /** 分类节点（场景筛选树 + 全部规则取值行，AST 全量内联） */
    public record ClassNode(Long voucherTemplateId, Map<String, Object> filterGroupTree,
                            List<RuleNode> rules) {
    }

    /** 规则节点（一行分录：规则级筛选收窄 + 取值行清单） */
    public record RuleNode(Integer displayOrder, Map<String, Object> filterGroupTree,
                           List<Map<String, Object>> fields) {
    }

    /**
     * 解析发布快照（content_json + dependency_json 文本）；冲销事件（无 classes）返回空分类清单。
     */
    public static AccountingEventSnapshot parse(String contentJson, String dependencyJson) {
        try {
            JsonNode content = JSON_MAPPER.readTree(contentJson);
            JsonNode dependency = dependencyJson == null || dependencyJson.isBlank()
                    ? JSON_MAPPER.nullNode() : JSON_MAPPER.readTree(dependencyJson);

            List<ClassNode> classes = new ArrayList<>();
            JsonNode classesNode = content.get("classes");
            if (classesNode != null && classesNode.isArray()) {
                for (JsonNode classNode : classesNode) {
                    List<RuleNode> rules = new ArrayList<>();
                    JsonNode rulesNode = classNode.get("rules");
                    if (rulesNode != null && rulesNode.isArray()) {
                        for (JsonNode ruleNode : rulesNode) {
                            rules.add(new RuleNode(
                                    intOf(ruleNode.get("displayOrder")),
                                    mapOf(ruleNode.get("filterGroup")),
                                    listOfMaps(ruleNode.get("fields"))));
                        }
                    }
                    classes.add(new ClassNode(
                            longOf(classNode.get("voucherTemplateId")),
                            mapOf(classNode.get("filterGroup")),
                            rules));
                }
            }

            String baseView = dependency.path("eventSource").path("baseView").asText(null);

            JsonNode mappingDefsNode = dependency.get("mappingDefs");
            List<Map<String, Object>> mappingDefs = mappingDefsNode != null && mappingDefsNode.isArray()
                    ? JSON_MAPPER.convertValue(mappingDefsNode, new TypeReference<List<Map<String, Object>>>() { })
                    : List.of();

            // valueSets 快照 → valueSetId → itemCode → itemLabel（VALUESET 映射求值查找表）
            Map<Long, Map<String, String>> valueSetItemLabels = new HashMap<>();
            JsonNode valueSetsNode = dependency.get("valueSets");
            if (valueSetsNode != null && valueSetsNode.isArray()) {
                for (JsonNode valueSetNode : valueSetsNode) {
                    Long valueSetId = longOf(valueSetNode.get("id"));
                    if (valueSetId == null) {
                        continue;
                    }
                    Map<String, String> labels = new LinkedHashMap<>();
                    JsonNode items = valueSetNode.get("items");
                    if (items != null && items.isArray()) {
                        for (JsonNode item : items) {
                            String code = item.path("itemCode").asText(null);
                            String label = item.path("itemLabel").asText(null);
                            if (code != null && label != null) {
                                labels.put(code, label);
                            }
                        }
                    }
                    valueSetItemLabels.put(valueSetId, labels);
                }
            }

            // voucherTemplates 快照 → templateId → 字段行清单（凭证表结构：attrs 校验与取值范围）
            Map<Long, List<Map<String, Object>>> templatesById = new HashMap<>();
            JsonNode templatesNode = dependency.get("voucherTemplates");
            if (templatesNode != null && templatesNode.isArray()) {
                for (JsonNode templateNode : templatesNode) {
                    Long templateId = longOf(templateNode.get("id"));
                    JsonNode fieldsNode = templateNode.get("fields");
                    if (templateId != null && fieldsNode != null && fieldsNode.isArray()) {
                        templatesById.put(templateId,
                                JSON_MAPPER.convertValue(fieldsNode, new TypeReference<List<Map<String, Object>>>() { }));
                    }
                }
            }

            return new AccountingEventSnapshot(
                    text(content, "accountingDateField"),
                    text(content, "bizNoField"),
                    baseView,
                    classes,
                    mappingDefs,
                    valueSetItemLabels,
                    templatesById);
        } catch (Exception e) {
            throw new IllegalStateException("会计事件级快照解析失败", e);
        }
    }

    private static String text(JsonNode root, String field) {
        JsonNode node = root.get(field);
        return node == null || node.isNull() ? null : node.asText();
    }

    private static Long longOf(JsonNode node) {
        return node == null || node.isNull() ? null : node.asLong();
    }

    private static Integer intOf(JsonNode node) {
        return node == null || node.isNull() ? null : node.asInt();
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> mapOf(JsonNode node) {
        if (node == null || node.isNull()) {
            return null;
        }
        return (Map<String, Object>) JSON_MAPPER.convertValue(node, TREE_TYPE);
    }

    private static List<Map<String, Object>> listOfMaps(JsonNode node) {
        if (node == null || node.isNull() || !node.isArray()) {
            return List.of();
        }
        return JSON_MAPPER.convertValue(node, new TypeReference<List<Map<String, Object>>>() { });
    }
}
