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
import com.fmp.accounting.shared.support.XlsxExportSupport;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.io.OutputStream;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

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
    private static final String IDENTIFIER = "^[a-zA-Z_][a-zA-Z0-9_]*$";

    /** 账务状态展示文案（与前端 StatusTag 字典逐字一致；未收录编码沿用原码回显） */
    private static final Map<String, String> ACCOUNTING_STATUS_LABELS = Map.of(
            "NEW", "待生成",
            "NO_POSTING", "无需记账",
            "GENERATED", "已记账",
            "GENERATED_ERROR", "生成失败",
            "REV_GENERATED", "已红冲");

    /** 目标记录冲销状态展示文案（reversal_status 域；同上与字典一致） */
    private static final Map<String, String> RECORD_REVERSAL_LABELS = Map.of(
            "NONE", "—",
            "REVERSED", "已红冲");

    /** 事件账务列表导出列 = 页面列（remark 为文本列，公式前缀转义由公共件完成） */
    private static final List<XlsxColumn> EXPORT_COLUMNS = List.of(
            XlsxColumn.text("biz_no", "业务单号"),
            XlsxColumn.date("accounting_date", "会计日期"),
            XlsxColumn.text("accounting_status", "账务状态"),
            XlsxColumn.text("reversal_status", "冲销状态"),
            XlsxColumn.text("remark", "remark（完整）"));

    private final EventRecordQueryMapper recordQueryMapper;
    private final ReleaseSnapshotMapper releaseSnapshotMapper;
    private final XlsxExportSupport exportSupport;

    public EventAccountingQueryService(EventRecordQueryMapper recordQueryMapper,
                                       ReleaseSnapshotMapper releaseSnapshotMapper,
                                       XlsxExportSupport exportSupport) {
        this.recordQueryMapper = recordQueryMapper;
        this.releaseSnapshotMapper = releaseSnapshotMapper;
        this.exportSupport = exportSupport;
    }

    /**
     * 事件账务列表（服务端分页；remark 完整随行）。
     */
    @Transactional(readOnly = true)
    public PageResponse<EventRecordListResponse> page(Long eventId, LocalDate dateFrom, LocalDate dateTo,
                                                      String status, String bizNo,
                                                      String sortField, String sortOrder,
                                                      int page, int pageSize) {
        requireSpan(dateFrom, dateTo);
        int safePage = Math.max(page, 1);
        int safeSize = Math.min(Math.max(pageSize, 1), MAX_PAGE_SIZE);
        String targetType = resolveTargetType(eventId);
        long total = recordQueryMapper.countRecords(targetType, dateFrom, dateTo, status, bizNo);
        List<EventRecordListResponse> list = recordQueryMapper.selectRecordPage(targetType,
                        dateFrom, dateTo, status, bizNo, sortField, sortOrder,
                        (safePage - 1) * safeSize, safeSize)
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
     * 经 shared 导出执行模板按 keyset 分批（fmp.export.batch-size，默认 2,000）流式写出；
     * 状态列输出与页面 StatusTag 字典一致的中文文案（模块内状态标签映射）。
     */
    @Transactional(readOnly = true)
    public void exportRecords(Long eventId, LocalDate dateFrom, LocalDate dateTo, String status,
                              String bizNo, OutputStream out) {
        String targetType = resolveTargetType(eventId);
        exportSupport.write(out, EXPORT_COLUMNS, () -> exportSupport.keysetIterator(
                new RecordFetcher(targetType, dateFrom, dateTo, status, bizNo)));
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
     * 记录导出行来源：与分页同排序键（会计日期、主键降序）的 keyset 分批拉取——
     * 首批不裁剪，其后以本批末行 {@code (accounting_date, id)} 作为下一批开窗条件。
     */
    private final class RecordFetcher implements XlsxExportSupport.BatchFetcher {

        private final String targetType;
        private final LocalDate dateFrom;
        private final LocalDate dateTo;
        private final String status;
        private final String bizNo;
        private LocalDate keyDate;
        private Long keyId;

        private RecordFetcher(String targetType, LocalDate dateFrom, LocalDate dateTo,
                              String status, String bizNo) {
            this.targetType = targetType;
            this.dateFrom = dateFrom;
            this.dateTo = dateTo;
            this.status = status;
            this.bizNo = bizNo;
        }

        @Override
        public List<List<?>> nextBatch(int limit) {
            List<EventRecordRow> batch = recordQueryMapper.selectExportBatch(
                    targetType, dateFrom, dateTo, status, bizNo, keyDate, keyId, limit);
            if (!batch.isEmpty()) {
                var last = batch.get(batch.size() - 1);
                keyDate = last.accountingDate();
                keyId = last.id();
            }
            // 状态列输出字典中文文案；行值允许 null（可空列写空单元格）
            return batch.stream()
                    .<List<?>>map(row -> Arrays.asList(row.bizNo(), row.accountingDate(),
                            statusLabel(ACCOUNTING_STATUS_LABELS, row.accountingStatus()),
                            statusLabel(RECORD_REVERSAL_LABELS, row.reversalStatus()),
                            row.remark()))
                    .toList();
        }
    }

    /** 状态展示文案（与 StatusTag 一致：字典未收录的编码沿用原码回显；null 写空单元格） */
    private static String statusLabel(Map<String, String> labels, String code) {
        return code == null ? null : labels.getOrDefault(code, code);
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
