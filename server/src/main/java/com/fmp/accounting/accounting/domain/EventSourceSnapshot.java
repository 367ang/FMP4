package com.fmp.accounting.accounting.domain;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.json.JsonMapper;

import java.util.Map;

/**
 * 事件来源快照（config_type='event_source' 的 rule_release 快照解析，01BE 冻结格式）。
 *
 * <p>content_json：{ code, name, description, sourceMode('TARGET_TABLE'|'SQL_VIEW'),
 * targetType, baseView, filterGroupId(null|Long), customSql(仅 SQL_VIEW), sqlHash(仅 SQL_VIEW) }；
 * dependency_json（模式一）：{ filterGroup: 完整条件组树 }，模式二为 null。
 *
 * <p>accounting 经固定 release_id 只读引用（红线 4：不回查当前最新配置）。
 */
public record EventSourceSnapshot(
        String sourceMode,
        String targetType,
        String baseView,
        String customSql,
        String sqlHash,
        Map<String, Object> filterGroupTree) {

    /** 模式一：目标表模式（视图 + 条件组 AST） */
    public static final String MODE_TARGET_TABLE = "TARGET_TABLE";

    /** 模式二：受限 SQL 视图模式 */
    public static final String MODE_SQL_VIEW = "SQL_VIEW";

    private static final ObjectMapper JSON_MAPPER = JsonMapper.builder().build();
    private static final TypeReference<Map<String, Object>> TREE_TYPE = new TypeReference<>() { };

    /**
     * 解析发布快照（content_json + dependency_json 文本）。
     */
    public static EventSourceSnapshot parse(String contentJson, String dependencyJson) {
        try {
            JsonNode root = JSON_MAPPER.readTree(contentJson);
            Map<String, Object> filterTree = null;
            if (dependencyJson != null && !dependencyJson.isBlank()) {
                JsonNode dep = JSON_MAPPER.readTree(dependencyJson);
                JsonNode group = dep.get("filterGroup");
                if (group != null && !group.isNull()) {
                    filterTree = JSON_MAPPER.convertValue(group, TREE_TYPE);
                }
            }
            return new EventSourceSnapshot(
                    text(root, "sourceMode"),
                    text(root, "targetType"),
                    text(root, "baseView"),
                    text(root, "customSql"),
                    text(root, "sqlHash"),
                    filterTree);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("事件来源快照解析失败", e);
        }
    }

    private static String text(JsonNode root, String field) {
        JsonNode node = root.get(field);
        return node == null || node.isNull() ? null : node.asText();
    }
}
