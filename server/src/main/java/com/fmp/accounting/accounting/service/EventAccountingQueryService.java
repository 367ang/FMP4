package com.fmp.accounting.accounting.service;

import com.fmp.accounting.accounting.infra.EventRecordQueryMapper;
import com.fmp.accounting.accounting.infra.ReleaseSnapshotMapper;
import com.fmp.accounting.shared.api.BizException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 事件账务查询服务（P4-12；概要设计 §4.2/§6.2）：按事件 + 日期范围 + 状态过滤目标记录；
 * remark 完整展示；处理历史（accounting_attempt）穿透；原单穿透至接口行
 * （E取消 记录穿透 B → 取消接口行）。批次统计由前端组合既有 GET /api/v1/batch-jobs/{id}
 * （batch_job 唯一来源，accounting 不依赖 job——模块边界表）。
 */
@Service
public class EventAccountingQueryService {

    private static final int MAX_SPAN_DAYS = 31;
    private static final int MAX_PAGE_SIZE = 200;
    private static final String IDENTIFIER = "^[a-zA-Z_][a-zA-Z0-9_]*$";

    private final EventRecordQueryMapper recordQueryMapper;
    private final ReleaseSnapshotMapper releaseSnapshotMapper;

    public EventAccountingQueryService(EventRecordQueryMapper recordQueryMapper,
                                       ReleaseSnapshotMapper releaseSnapshotMapper) {
        this.recordQueryMapper = recordQueryMapper;
        this.releaseSnapshotMapper = releaseSnapshotMapper;
    }

    /**
     * 事件账务列表（服务端分页；remark 完整随行）。
     */
    @Transactional(readOnly = true)
    public Map<String, Object> page(Long eventId, LocalDate dateFrom, LocalDate dateTo,
                                    String status, String bizNo, int page, int pageSize) {
        requireSpan(dateFrom, dateTo);
        int safePage = Math.max(page, 1);
        int safeSize = Math.min(Math.max(pageSize, 1), MAX_PAGE_SIZE);
        String targetType = resolveTargetType(eventId);
        long total = recordQueryMapper.countRecords(targetType, dateFrom, dateTo, status, bizNo);
        List<Map<String, Object>> list = recordQueryMapper.selectRecordPage(targetType,
                dateFrom, dateTo, status, bizNo, (safePage - 1) * safeSize, safeSize);
        Map<String, Object> result = new HashMap<>();
        result.put("total", total);
        result.put("page", safePage);
        result.put("pageSize", safeSize);
        result.put("list", list);
        return result;
    }

    /**
     * 记录详情：目标记录全量（状态/remark/批次/冲销标识）+ 处理历史 + 原单穿透至接口行。
     */
    @Transactional(readOnly = true)
    public Map<String, Object> detail(Long eventId, Long recordId) {
        String targetType = resolveTargetType(eventId);
        Map<String, Object> record = recordQueryMapper.selectRecordById(recordId);
        if (record == null || !targetType.equals(record.get("target_type"))) {
            throw BizException.notFound("ACC_RECORD_NOT_FOUND",
                    "目标记录不存在或不属于该事件：" + recordId);
        }
        Map<String, Object> detail = new HashMap<>();
        detail.put("eventId", eventId);
        detail.put("record", record);
        detail.put("attempts", recordQueryMapper.selectAttempts(recordId));
        detail.put("sourceLine", sourceLineOf(record));
        return detail;
    }

    /**
     * 处理历史（accounting_attempt 逐条，完整 remark）。
     */
    @Transactional(readOnly = true)
    public List<Map<String, Object>> attempts(Long eventId, Long recordId) {
        resolveTargetType(eventId);
        return recordQueryMapper.selectAttempts(recordId);
    }

    /**
     * 原单穿透至接口行（E取消：B → 取消接口行）。
     */
    @Transactional(readOnly = true)
    public Map<String, Object> sourceLine(Long eventId, Long recordId) {
        resolveTargetType(eventId);
        Map<String, Object> record = recordQueryMapper.selectRecordById(recordId);
        if (record == null) {
            throw BizException.notFound("ACC_RECORD_NOT_FOUND", "目标记录不存在：" + recordId);
        }
        return sourceLineOf(record);
    }

    // ------------------------------------------------------------- 辅助

    /** 事件来源目标类型（事件最新冻结快照 dependency.eventSource.targetType，红线 4 选数口径） */
    private String resolveTargetType(Long eventId) {
        Long releaseId = releaseSnapshotMapper.selectLatestReleaseId("accounting_event", eventId);
        if (releaseId == null) {
            throw BizException.notFound("ACC_EVENT_NOT_FROZEN",
                    "会计事件无冻结快照（eventId=" + eventId + "）");
        }
        String dependency = releaseSnapshotMapper.selectDependencyJson(releaseId);
        try {
            JsonNode root = new ObjectMapper().readTree(dependency == null ? "{}" : dependency);
            String targetType = root.path("eventSource").path("targetType").asText(null);
            if (targetType == null || !targetType.matches(IDENTIFIER)) {
                throw BizException.badRequest("ACC_EVENT_TARGET_TYPE_INVALID",
                        "事件快照目标类型非法（targetType=" + targetType + "）");
            }
            return targetType;
        } catch (BizException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalStateException("事件快照 dependency 解析失败", e);
        }
    }

    /** 记录的接口行穿透（source_line_id 可空——手工/无来源记录为空） */
    private Map<String, Object> sourceLineOf(Map<String, Object> record) {
        Object sourceLineId = record.get("source_line_id");
        return sourceLineId == null ? Map.of()
                : recordQueryMapper.selectSourceLine(((Number) sourceLineId).longValue());
    }

    private void requireSpan(LocalDate dateFrom, LocalDate dateTo) {
        if (dateFrom != null && dateTo != null
                && dateTo.toEpochDay() - dateFrom.toEpochDay() >= MAX_SPAN_DAYS) {
            throw BizException.badRequest("ACC_QUERY_SPAN_TOO_LARGE",
                    "查询日期跨度最多 31 天（§4.2）：" + dateFrom + " ~ " + dateTo);
        }
    }
}
