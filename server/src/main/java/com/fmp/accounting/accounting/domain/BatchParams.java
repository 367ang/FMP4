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
 *
 * <p>相对日期窗口（工单 11 / ADR-0009）：{@code dateWindow}（TODAY/YESTERDAY）与绝对日期
 * {@code dateFrom}/{@code dateTo} 二选一，窗口批不传 {@code releaseId}——计划任务本身不持有
 * 版本与日期，prepare 以批次创建时刻为基准解析为绝对日期与当时最新冻结版本，在 worker 首次
 * 认领时固化进 {@code accounting_batch}；本对象仅承载配置形态，运行时一律读扩展行上的固化值。
 */
public record BatchParams(
        Long releaseId,
        Long sourceReleaseId,
        Long eventId,
        LocalDate dateFrom,
        LocalDate dateTo,
        boolean reversal,
        String dateWindow) {

    /** 相对窗口：当天（以批次创建时的服务器日期为准） */
    public static final String WINDOW_TODAY = "TODAY";
    /** 相对窗口：前一天 */
    public static final String WINDOW_YESTERDAY = "YESTERDAY";

    private static final ObjectMapper JSON_MAPPER = JsonMapper.builder().build();
    private static final TypeReference<Map<String, Object>> MAP_TYPE = new TypeReference<>() { };

    /**
     * 规范序列化（CanonicalJson 键序固定，同一参数同字节串）。
     * 缺省键（窗口批无 releaseId/日期，手动批无 dateWindow）不写出，保持各形态最小载荷。
     */
    public String toJson() {
        Map<String, Object> payload = new java.util.LinkedHashMap<>();
        payload.put("releaseId", releaseId);
        payload.put("sourceReleaseId", sourceReleaseId);
        payload.put("eventId", eventId);
        if (dateFrom != null) {
            payload.put("dateFrom", dateFrom.toString());
        }
        if (dateTo != null) {
            payload.put("dateTo", dateTo.toString());
        }
        payload.put("reversal", reversal);
        if (dateWindow != null) {
            payload.put("dateWindow", dateWindow);
        }
        return CanonicalJson.serialize(payload);
    }

    /**
     * 从批次参数 JSON 反序列化（容忍缺省键：窗口批无 releaseId/日期，手动批无 dateWindow）。
     */
    public static BatchParams fromJson(String params) {
        try {
            Map<String, Object> map = JSON_MAPPER.readValue(params, MAP_TYPE);
            return new BatchParams(
                    map.get("releaseId") == null ? null : ((Number) map.get("releaseId")).longValue(),
                    map.get("sourceReleaseId") == null ? null : ((Number) map.get("sourceReleaseId")).longValue(),
                    map.get("eventId") == null ? null : ((Number) map.get("eventId")).longValue(),
                    map.get("dateFrom") == null ? null : LocalDate.parse((String) map.get("dateFrom")),
                    map.get("dateTo") == null ? null : LocalDate.parse((String) map.get("dateTo")),
                    Boolean.TRUE.equals(map.get("reversal")),
                    (String) map.get("dateWindow"));
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("批次参数解析失败", e);
        }
    }
}
