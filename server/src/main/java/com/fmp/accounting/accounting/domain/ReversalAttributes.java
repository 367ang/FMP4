package com.fmp.accounting.accounting.domain;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.json.JsonMapper;

/**
 * 冲销事件三属性（02BE 冻结格式，概要设计 §6.5：基于原单冲销 + 正向事件引用 + 关联键映射）。
 *
 * <p>来源：会计事件级冻结快照（config_type='accounting_event'，02BE 格式）——
 * content_json 承载 reverseBaseOriginal / forwardEventId / reverseKeyBField / reverseKeyAField；
 * dependency_json 承载 forwardEvent（正向事件引用：{ id, code, eventSourceId, baseView,
 * bizNoField, accountingDateField }）。冲销路径定位 A 表据 dependency.forwardEvent，
 * 不回查当前配置（红线 4）。
 *
 * @param reverseBaseOriginal 基于原单冲销（true 即冲销事件）
 * @param forwardEventId 正向事件引用（E成交 事件 id，定位原凭证 V1）
 * @param forwardBaseView 正向事件的逻辑视图（A 侧关联键反查视图，dependency.forwardEvent.baseView）
 * @param keyBField 关联键 B 侧字段（如 cancel 视图的 order_no，content.reverseKeyBField）
 * @param keyAField 关联键 A 侧字段（如 target_record 的 biz_no，content.reverseKeyAField）
 */
public record ReversalAttributes(
        boolean reverseBaseOriginal,
        Long forwardEventId,
        String forwardBaseView,
        String keyBField,
        String keyAField) {

    private static final ObjectMapper JSON_MAPPER = JsonMapper.builder().build();

    /**
     * 从会计事件级快照解析三属性；非冲销事件（reverseBaseOriginal != true）返回 null。
     */
    public static ReversalAttributes parse(String contentJson, String dependencyJson) {
        try {
            JsonNode content = JSON_MAPPER.readTree(contentJson);
            if (!content.path("reverseBaseOriginal").asBoolean(false)) {
                return null;
            }
            String forwardBaseView = null;
            if (dependencyJson != null && !dependencyJson.isBlank()) {
                JsonNode dep = JSON_MAPPER.readTree(dependencyJson);
                JsonNode forwardEvent = dep.get("forwardEvent");
                if (forwardEvent != null && !forwardEvent.isNull()) {
                    forwardBaseView = forwardEvent.path("baseView").asText(null);
                }
            }
            return new ReversalAttributes(
                    true,
                    content.path("forwardEventId").asLong(),
                    forwardBaseView,
                    content.path("reverseKeyBField").asText(null),
                    content.path("reverseKeyAField").asText(null));
        } catch (Exception e) {
            throw new IllegalStateException("会计事件快照冲销三属性解析失败", e);
        }
    }
}
