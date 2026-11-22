package com.fmp.accounting.accounting.domain;

import com.fmp.accounting.shared.support.CanonicalJson;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.json.JsonMapper;

import java.time.LocalDate;
import java.util.Map;

/**
 * 执行批批次参数（BatchHandler SPI 的 params JSON 载荷）。
 *
 * <p>{@code releaseId} 为会计事件级快照（accounting_batch.release_id 同源，红线 4 固定版本）；
 * {@code sourceReleaseId} 为事件来源快照（01BE 冻结，承载选数筛选条件）——
 * 03BE 事件级快照内联筛选/分类/分录后，来源引用将并入事件级快照 dependency（收尾项）。
 * {@code reversal} 为过渡判定（收尾后从事件快照三属性判定，handler 已按快照判定）。
 */
public record BatchParams(
        Long releaseId,
        Long sourceReleaseId,
        Long eventId,
        LocalDate dateFrom,
        LocalDate dateTo,
        boolean reversal) {

    private static final ObjectMapper JSON_MAPPER = JsonMapper.builder().build();
    private static final TypeReference<Map<String, Object>> MAP_TYPE = new TypeReference<>() { };

    /**
     * 规范序列化（CanonicalJson 键序固定，同一参数同字节串）。
     */
    public String toJson() {
        Map<String, Object> payload = new java.util.LinkedHashMap<>();
        payload.put("releaseId", releaseId);
        payload.put("sourceReleaseId", sourceReleaseId);
        payload.put("eventId", eventId);
        payload.put("dateFrom", dateFrom.toString());
        payload.put("dateTo", dateTo.toString());
        payload.put("reversal", reversal);
        return CanonicalJson.serialize(payload);
    }

    /**
     * 从批次参数 JSON 反序列化。
     */
    public static BatchParams fromJson(String params) {
        try {
            Map<String, Object> map = JSON_MAPPER.readValue(params, MAP_TYPE);
            return new BatchParams(
                    ((Number) map.get("releaseId")).longValue(),
                    map.get("sourceReleaseId") == null ? null : ((Number) map.get("sourceReleaseId")).longValue(),
                    ((Number) map.get("eventId")).longValue(),
                    LocalDate.parse((String) map.get("dateFrom")),
                    LocalDate.parse((String) map.get("dateTo")),
                    Boolean.TRUE.equals(map.get("reversal")));
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("批次参数解析失败", e);
        }
    }
}
