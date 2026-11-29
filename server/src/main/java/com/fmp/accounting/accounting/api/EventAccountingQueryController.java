package com.fmp.accounting.accounting.api;

import com.fmp.accounting.accounting.service.EventAccountingQueryService;
import com.fmp.accounting.shared.api.BizException;
import com.fmp.accounting.shared.api.PageResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

/**
 * 事件账务查询端点（P4-12；P5-06 契约收紧为显式 DTO 并新增导出）：按事件 + 日期范围 + 状态过滤
 * 目标记录；remark 完整展示；处理历史（accounting_attempt）与批次穿透（批次统计前端组合
 * GET /api/v1/batch-jobs/{id}）；原单穿透至接口行（E取消 记录穿透 B → 取消接口行）；
 * 导出与分页同一查询服务同条件（口径一致，§10.3 导出端点归属）。
 */
@Tag(name = "accounting-events", description = "会计引擎 · 事件账务查询")
@RestController
@RequestMapping("/api/v1/accounting-events/{eventId}/records")
public class EventAccountingQueryController {

    /** xlsx 媒体类型（统一导出，§10.1 导出复用同一查询条件） */
    private static final MediaType XLSX = MediaType.parseMediaType(
            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet");

    private final EventAccountingQueryService queryService;

    /** 单次导出行数上限（超出 422，测试可调低覆盖） */
    private final int exportMaxRows;

    public EventAccountingQueryController(EventAccountingQueryService queryService,
                                          @Value("${fmp.export.max-rows:100000}") int exportMaxRows) {
        this.queryService = queryService;
        this.exportMaxRows = exportMaxRows;
    }

    @Operation(summary = "事件账务列表",
            description = "按事件 + 日期范围（跨度最多 31 天）+ 可选状态/bizNo 过滤；remark 完整展示；"
                    + "服务端分页。批次统计经 batch_id 组合 GET /api/v1/batch-jobs/{id}。")
    @GetMapping
    public PageResponse<EventRecordListResponse> page(@PathVariable("eventId") Long eventId,
                                                      @RequestParam(value = "dateFrom", required = false) LocalDate dateFrom,
                                                      @RequestParam(value = "dateTo", required = false) LocalDate dateTo,
                                                      @RequestParam(value = "status", required = false) String status,
                                                      @RequestParam(value = "bizNo", required = false) String bizNo,
                                                      @RequestParam(value = "page", defaultValue = "1") int page,
                                                      @RequestParam(value = "pageSize", defaultValue = "20") int pageSize) {
        return queryService.page(eventId, dateFrom, dateTo, status, bizNo, page, pageSize);
    }

    @Operation(summary = "记录详情",
            description = "目标记录 + 处理历史（accounting_attempt）+ 原单穿透至接口行（E取消：B → 取消接口行）。")
    @GetMapping("/{recordId}")
    public EventRecordDetailResponse detail(@PathVariable("eventId") Long eventId,
                                            @PathVariable("recordId") Long recordId) {
        return queryService.detail(eventId, recordId);
    }

    @Operation(summary = "处理历史",
            description = "accounting_attempt 逐条处理历史（append-only，完整 remark 定位失败原因）。")
    @GetMapping("/{recordId}/attempts")
    public List<EventAttemptResponse> attempts(@PathVariable("eventId") Long eventId,
                                               @PathVariable("recordId") Long recordId) {
        return queryService.attempts(eventId, recordId);
    }

    @Operation(summary = "原单穿透至接口行",
            description = "目标记录来源接口行（接口编码/行号/业务单号/行状态）。")
    @GetMapping("/{recordId}/source-line")
    public EventSourceLineResponse sourceLine(@PathVariable("eventId") Long eventId,
                                              @PathVariable("recordId") Long recordId) {
        return queryService.sourceLine(eventId, recordId);
    }

    @Operation(summary = "事件账务列表导出",
            description = "与列表同一查询服务、同一筛选条件（跨度最多 31 天）的流式 xlsx 导出；"
                    + "先 COUNT 校验上限，超过 fmp.export.max-rows 返回 422 统一错误体。")
    @GetMapping("/export")
    public ResponseEntity<StreamingResponseBody> export(@PathVariable("eventId") Long eventId,
                                                        @RequestParam(value = "dateFrom", required = false) LocalDate dateFrom,
                                                        @RequestParam(value = "dateTo", required = false) LocalDate dateTo,
                                                        @RequestParam(value = "status", required = false) String status,
                                                        @RequestParam(value = "bizNo", required = false) String bizNo) {
        long total = queryService.countExport(eventId, dateFrom, dateTo, status, bizNo);
        if (total > exportMaxRows) {
            throw BizException.unprocessable("ACC_EXPORT_TOO_LARGE",
                    "导出行数超过上限 " + exportMaxRows + "，请缩小查询范围",
                    Map.of("total", total, "maxRows", exportMaxRows));
        }
        return xlsx("事件账务导出.xlsx", out -> queryService.exportRecords(eventId, dateFrom, dateTo, status, bizNo, out));
    }

    /** xlsx 下载响应：attachment 文件名经 RFC 5987 {@code filename*} 传输 */
    private static ResponseEntity<StreamingResponseBody> xlsx(String fileName, StreamingResponseBody body) {
        String encoded = URLEncoder.encode(fileName, StandardCharsets.UTF_8).replace("+", "%20");
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename*=UTF-8''" + encoded)
                .contentType(XLSX)
                .body(body);
    }
}
