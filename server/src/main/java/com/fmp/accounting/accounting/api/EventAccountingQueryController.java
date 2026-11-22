package com.fmp.accounting.accounting.api;

import com.fmp.accounting.accounting.service.EventAccountingQueryService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;
import java.util.Map;

/**
 * 事件账务查询端点（P4-12）：按事件 + 日期范围 + 状态过滤目标记录；remark 完整展示；
 * 处理历史（accounting_attempt）与批次穿透（批次统计前端组合 GET /api/v1/batch-jobs/{id}）；
 * 原单穿透至接口行（E取消 记录穿透 B → 取消接口行）。
 */
@Tag(name = "accounting-events", description = "会计引擎 · 事件账务查询")
@RestController
@RequestMapping("/api/v1/accounting-events/{eventId}/records")
public class EventAccountingQueryController {

    private final EventAccountingQueryService queryService;

    public EventAccountingQueryController(EventAccountingQueryService queryService) {
        this.queryService = queryService;
    }

    @Operation(summary = "事件账务列表",
            description = "按事件 + 日期范围（跨度最多 31 天）+ 可选状态/bizNo 过滤；remark 完整展示；"
                    + "服务端分页。批次统计经 batch_id 组合 GET /api/v1/batch-jobs/{id}。")
    @GetMapping
    public Map<String, Object> page(@PathVariable("eventId") Long eventId,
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
    public Map<String, Object> detail(@PathVariable("eventId") Long eventId,
                                      @PathVariable("recordId") Long recordId) {
        return queryService.detail(eventId, recordId);
    }

    @Operation(summary = "处理历史",
            description = "accounting_attempt 逐条处理历史（append-only，完整 remark 定位失败原因）。")
    @GetMapping("/{recordId}/attempts")
    public Object attempts(@PathVariable("eventId") Long eventId,
                           @PathVariable("recordId") Long recordId) {
        return queryService.attempts(eventId, recordId);
    }

    @Operation(summary = "原单穿透至接口行",
            description = "目标记录来源接口行（接口编码/行号/业务单号/行状态）。")
    @GetMapping("/{recordId}/source-line")
    public Object sourceLine(@PathVariable("eventId") Long eventId,
                             @PathVariable("recordId") Long recordId) {
        return queryService.sourceLine(eventId, recordId);
    }
}
