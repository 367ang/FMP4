package com.fmp.accounting.accounting.service;

import com.fmp.accounting.accounting.api.EventAttemptResponse;
import com.fmp.accounting.accounting.api.EventRecordDetailResponse;
import com.fmp.accounting.accounting.api.EventRecordListResponse;
import com.fmp.accounting.accounting.api.EventSourceLineResponse;
import com.fmp.accounting.accounting.infra.EventAttemptRow;
import com.fmp.accounting.accounting.infra.EventRecordQueryMapper;
import com.fmp.accounting.accounting.infra.EventRecordRow;
import com.fmp.accounting.accounting.infra.EventSourceLineRow;
import com.fmp.accounting.accounting.infra.ReleaseSnapshotMapper;
import com.fmp.accounting.shared.api.BizException;
import com.fmp.accounting.shared.api.PageResponse;
import com.fmp.accounting.shared.support.XlsxColumn;
import com.fmp.accounting.shared.support.XlsxStreamer;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.io.OutputStream;
import java.time.LocalDate;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Iterator;
import java.util.List;

/**
 * 事件账务查询服务（P4-12；P5-06 契约收紧 + 导出；概要设计 §4.2/§6.2）：按事件 + 日期范围 + 状态
 * 过滤目标记录；remark 完整展示；处理历史（accounting_attempt）穿透；原单穿透至接口行
 * （E取消 记录穿透 B → 取消接口行）；导出与分页同一筛选条件与排序键的 keyset 流式导出
 * （口径由同一查询服务保证）。批次统计由前端组合既有 GET /api/v1/batch-jobs/{id}
 * （batch_job 唯一来源，accounting 不依赖 job——模块边界表）。
 */
@Service
public class EventAccountingQueryService {

    private static final int MAX_SPAN_DAYS = 31;
    private static final int MAX_PAGE_SIZE = 200;
    /** 导出 keyset 分批大小（§10.3 统一导出：每批 2,000 行流式拉取） */
    private static final int EXPORT_BATCH_SIZE = 2000;
    private static final String IDENTIFIER = "^[a-zA-Z_][a-zA-Z0-9_]*$";

    /** 事件账务列表导出列 = 页面列（remark 为文本列，公式前缀转义由公共件完成） */
    private static final List<XlsxColumn> EXPORT_COLUMNS = List.of(
            XlsxColumn.text("biz_no", "业务单号"),
            XlsxColumn.date("accounting_date", "会计日期"),
            XlsxColumn.text("accounting_status", "账务状态"),
            XlsxColumn.text("reversal_status", "冲销状态"),
            XlsxColumn.text("remark", "remark（完整）"));

    private final EventRecordQueryMapper recordQueryMapper;
    private final ReleaseSnapshotMapper releaseSnapshotMapper;

    /** 导出行数上限（fmp.export.max-rows，默认 100000；测试调低覆盖 422） */
    private final int exportMaxRows;

    public EventAccountingQueryService(EventRecordQueryMapper recordQueryMapper,
                                       ReleaseSnapshotMapper releaseSnapshotMapper,
                                       @Value("${fmp.export.max-rows:100000}") int exportMaxRows) {
        this.recordQueryMapper = recordQueryMapper;
        this.releaseSnapshotMapper = releaseSnapshotMapper;
        this.exportMaxRows = exportMaxRows;
    }

    /**
     * 事件账务列表（服务端分页；remark 完整随行）。
     */
    @Transactional(readOnly = true)
    public PageResponse<EventRecordListResponse> page(Long eventId, LocalDate dateFrom, LocalDate dateTo,
                                                      String status, String bizNo, int page, int pageSize) {
        requireSpan(dateFrom, dateTo);
        int safePage = Math.max(page, 1);
        int safeSize = Math.min(Math.max(pageSize, 1), MAX_PAGE_SIZE);
        String targetType = resolveTargetType(eventId);
        long total = recordQueryMapper.countRecords(targetType, dateFrom, dateTo, status, bizNo);
        List<EventRecordListResponse> list = recordQueryMapper.selectRecordPage(targetType,
                        dateFrom, dateTo, status, bizNo, (safePage - 1) * safeSize, safeSize)
                .stream().map(EventAccountingQueryService::toListResponse).toList();
        return new PageResponse<>(total, safePage, safeSize, list);
    }

    /**
     * 导出计数（与列表分页同条件；先 COUNT 再流式写出的调用约定）。
     */
    @Transactional(readOnly = true)
    public long countExport(Long eventId, LocalDate dateFrom, LocalDate dateTo, String status, String bizNo) {
        requireSpan(dateFrom, dateTo);
        return recordQueryMapper.countRecords(resolveTargetType(eventId), dateFrom, dateTo, status, bizNo);
    }

    /**
     * 事件账务列表导出：与分页查询共用 WHERE 与排序键（会计日期、主键降序），
     * 按 keyset 每批 {@value #EXPORT_BATCH_SIZE} 行流式拉取，经 shared 流式 xlsx 公共件写出。
     */
    public void exportRecords(Long eventId, LocalDate dateFrom, LocalDate dateTo, String status,
                              String bizNo, OutputStream out) {
        String targetType = resolveTargetType(eventId);
        new XlsxStreamer(exportMaxRows).write(out, EXPORT_COLUMNS,
                exportRows(targetType, dateFrom, dateTo, status, bizNo));
    }

    /**
     * 记录详情：目标记录全量（状态/remark/批次/冲销标识）+ 处理历史 + 原单穿透至接口行。
     */
    @Transactional(readOnly = true)
    public EventRecordDetailResponse detail(Long eventId, Long recordId) {
        String targetType = resolveTargetType(eventId);
        EventRecordRow record = recordQueryMapper.selectRecordById(recordId);
        if (record == null || !targetType.equals(record.targetType())) {
            throw BizException.notFound("ACC_RECORD_NOT_FOUND",
                    "目标记录不存在或不属于该事件：" + recordId);
        }
        List<EventAttemptResponse> attempts = recordQueryMapper.selectAttempts(recordId).stream()
                .map(EventAccountingQueryService::toAttemptResponse)
                .toList();
        return new EventRecordDetailResponse(eventId, toListResponse(record), attempts,
                sourceLineOf(record));
    }

    /**
     * 处理历史（accounting_attempt 逐条，完整 remark）。
     */
    @Transactional(readOnly = true)
    public List<EventAttemptResponse> attempts(Long eventId, Long recordId) {
        resolveTargetType(eventId);
        return recordQueryMapper.selectAttempts(recordId).stream()
                .map(EventAccountingQueryService::toAttemptResponse)
                .toList();
    }

    /**
     * 原单穿透至接口行（E取消：B → 取消接口行）。
     */
    @Transactional(readOnly = true)
    public EventSourceLineResponse sourceLine(Long eventId, Long recordId) {
        resolveTargetType(eventId);
        EventRecordRow record = recordQueryMapper.selectRecordById(recordId);
        if (record == null) {
            throw BizException.notFound("ACC_RECORD_NOT_FOUND", "目标记录不存在：" + recordId);
        }
        return sourceLineOf(record);
    }

    // ------------------------------------------------------------- 辅助

    private static EventRecordListResponse toListResponse(EventRecordRow row) {
        return new EventRecordListResponse(row.id(), row.targetType(), row.bizNo(), row.accountingDate(),
                row.accountingStatus(), row.reversalStatus(), row.reversalDate(), row.remark(),
                row.batchId(), row.sourceLineId());
    }

    private static EventAttemptResponse toAttemptResponse(EventAttemptRow row) {
        return new EventAttemptResponse(row.id(), row.batchId(), row.releaseId(), row.status(),
                row.remark(), row.voucherId(), row.createdAt());
    }

    /**
     * 记录导出行迭代器：与分页同排序键（会计日期、主键降序）的 keyset 分批拉取——
     * 首批不裁剪，其后以本批末行 {@code (accounting_date, id)} 作为下一批开窗条件。
     */
    private Iterator<List<?>> exportRows(String targetType, LocalDate dateFrom, LocalDate dateTo,
                                         String status, String bizNo) {
        return new Iterator<>() {
            private final Deque<EventRecordRow> buffer = new ArrayDeque<>();
            private LocalDate keyDate;
            private Long keyId;
            private boolean exhausted;

            @Override
            public boolean hasNext() {
                if (buffer.isEmpty() && !exhausted) {
                    List<EventRecordRow> batch = recordQueryMapper.selectExportBatch(
                            targetType, dateFrom, dateTo, status, bizNo, keyDate, keyId, EXPORT_BATCH_SIZE);
                    exhausted = batch.size() < EXPORT_BATCH_SIZE;
                    if (!batch.isEmpty()) {
                        var last = batch.get(batch.size() - 1);
                        keyDate = last.accountingDate();
                        keyId = last.id();
                        buffer.addAll(batch);
                    }
                }
                return !buffer.isEmpty();
            }

            @Override
            public List<?> next() {
                EventRecordRow row = buffer.poll();
                if (row == null) {
                    throw new IllegalStateException("导出行迭代器越界（未先 hasNext）");
                }
                // 行值允许 null（可空列写空单元格）；List.of 不允许 null 元素
                return java.util.Arrays.asList(row.bizNo(), row.accountingDate(), row.accountingStatus(),
                        row.reversalStatus(), row.remark());
            }
        };
    }

    /** 记录的接口行穿透（source_line_id 可空——手工/无来源记录返回 null） */
    private EventSourceLineResponse sourceLineOf(EventRecordRow record) {
        if (record.sourceLineId() == null) {
            return null;
        }
        EventSourceLineRow line = recordQueryMapper.selectSourceLine(record.sourceLineId());
        return line == null ? null : new EventSourceLineResponse(line.sourceLineId(), line.interfaceCode(),
                line.lineNo(), line.lineBizNo(), line.lineStatus());
    }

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

    private void requireSpan(LocalDate dateFrom, LocalDate dateTo) {
        if (dateFrom != null && dateTo != null
                && dateTo.toEpochDay() - dateFrom.toEpochDay() >= MAX_SPAN_DAYS) {
            throw BizException.badRequest("ACC_QUERY_SPAN_TOO_LARGE",
                    "查询日期跨度最多 31 天（§4.2）：" + dateFrom + " ~ " + dateTo);
        }
    }
}
