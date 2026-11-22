package com.fmp.accounting.accounting.domain;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.json.JsonMapper;
import java.time.LocalDate;
import java.util.Map;

/**
 * 回滚批次参数（RollbackBatchHandler SPI 的 params JSON 载荷，P4-09）。
 *
 * <p>{@code releaseId} 为会计事件最新冻结快照（命令创建时解析固定，红线 4：
 * 选数视图与事件形态由快照承载，重跑沿用）；{@code rollbackType}：ERROR / FINANCIAL；
 * {@code bizNo} 可选精确过滤。
 */
public record RollbackParams(
        String rollbackType,
        Long eventId,
        Long releaseId,
        LocalDate dateFrom,
        LocalDate dateTo,
        String bizNo,
        String operator) {

    private static final JsonMapper JSON_MAPPER = JsonMapper.builder().build();
    private static final TypeReference<Map<String, Object>> MAP_TYPE = new TypeReference<>() { };

    public String toJson() {
        Map<String, Object> payload = new java.util.LinkedHashMap<>();
        payload.put("rollbackType", rollbackType);
        payload.put("eventId", eventId);
        payload.put("releaseId", releaseId);
        payload.put("dateFrom", dateFrom.toString());
        payload.put("dateTo", dateTo.toString());
        payload.put("bizNo", bizNo);
        payload.put("operator", operator);
        return com.fmp.accounting.shared.support.CanonicalJson.serialize(payload);
    }

    public static RollbackParams fromJson(String params) {
        try {
            Map<String, Object> map = JSON_MAPPER.readValue(params, MAP_TYPE);
            return new RollbackParams(
                    (String) map.get("rollbackType"),
                    ((Number) map.get("eventId")).longValue(),
                    ((Number) map.get("releaseId")).longValue(),
                    LocalDate.parse((String) map.get("dateFrom")),
                    LocalDate.parse((String) map.get("dateTo")),
                    (String) map.get("bizNo"),
                    (String) map.get("operator"));
        } catch (Exception e) {
            throw new IllegalStateException("回滚批次参数解析失败", e);
        }
    }
}
