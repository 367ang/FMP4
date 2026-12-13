package com.fmp.accounting.job.api;

import com.fmp.accounting.job.service.ScheduledJobService;
import com.fmp.accounting.shared.api.ListSortSupport;
import com.fmp.accounting.shared.api.PageResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;
import java.util.List;

/**
 * 计划任务端点（工单 09 任务中心）：CRUD + 启停（CAS） + 立即执行。
 * 立即执行与重跑的二次确认由前端承载（概要设计 §4.2 危险动作约定）。
 */
@Tag(name = "scheduled-jobs", description = "任务中心 · 计划任务（Cron、任务类型、参数、启停、立即执行）")
@RestController
@RequestMapping("/api/v1/scheduled-jobs")
public class ScheduledJobController {

    /** 计划任务列表可排序字段白名单（{@code GET /api/v1/scheduled-jobs}） */
    static final List<String> SCHEDULED_JOB_SORT_FIELDS =
            List.of("jobCode", "jobType", "enabled", "updatedAt");

    private final ScheduledJobService scheduledJobService;

    public ScheduledJobController(ScheduledJobService scheduledJobService) {
        this.scheduledJobService = scheduledJobService;
    }

    @Operation(summary = "计划任务列表",
            description = "服务端分页（page 从 1 起，pageSize 上限 200）；期间必填（按 updated_at 过滤，"
                    + "缺失 400 JOB_QUERY_PERIOD_REQUIRED）；日期跨度最多 31 天，超限返回 400。"
                    + "排序（ADR-0010）：sortField（enum 白名单，非法 400）+ sortOrder（asc|desc）；"
                    + "只传 sortField 默认升序，全空 = 默认任务号（id）倒序。")
    @GetMapping
    public PageResponse<ScheduledJobResponse> page(
            @Parameter(description = "期间起点 yyyy-MM-dd（必填）", required = true)
            @RequestParam(value = "dateFrom", required = false) LocalDate dateFrom,
            @Parameter(description = "期间终点 yyyy-MM-dd（必填）", required = true)
            @RequestParam(value = "dateTo", required = false) LocalDate dateTo,
            @Parameter(description = "排序字段（enum 白名单，非法 400）：jobCode/jobType/enabled/updatedAt；"
                    + "只传 sortField 默认升序，全空 = 默认任务号（id）倒序",
                    schema = @Schema(allowableValues = {"jobCode", "jobType", "enabled", "updatedAt"}))
            @RequestParam(value = "sortField", required = false) String sortField,
            @Parameter(description = "排序方向（须与 sortField 同时提供）",
                    schema = @Schema(allowableValues = {"asc", "desc"}))
            @RequestParam(value = "sortOrder", required = false) String sortOrder,
            @RequestParam(value = "page", defaultValue = "1") int page,
            @RequestParam(value = "pageSize", defaultValue = "20") int pageSize) {
        var sort = ListSortSupport.requireSort(sortField, sortOrder, SCHEDULED_JOB_SORT_FIELDS,
                "JOB_SORT_FIELD_INVALID", "JOB_SORT_ORDER_INVALID");
        return scheduledJobService.page(dateFrom, dateTo, sort.sortField(), sort.sortOrder(),
                page, pageSize);
    }

    @Operation(summary = "计划任务详情")
    @GetMapping("/{id}")
    public ScheduledJobResponse get(@PathVariable("id") long id) {
        return scheduledJobService.getById(id);
    }

    @Operation(summary = "创建计划任务",
            description = "Cron 非法 / jobType 未注册 BatchHandler / params 非法 JSON 返回 400；"
                    + "job_code 重复返回 409。创建后调度器按 cron 到期自动建批。")
    @PostMapping
    public ResponseEntity<ScheduledJobResponse> create(@Valid @RequestBody ScheduledJobCreateRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED).body(scheduledJobService.create(request));
    }

    @Operation(summary = "更新计划任务",
            description = "携带 rowVersion 做乐观锁，冲突返回 409；Cron 非法 / jobType 未注册 / "
                    + "params 非法 JSON 返回 400；job_code 与其他任务重复返回 409。")
    @PutMapping("/{id}")
    public ScheduledJobResponse update(@PathVariable("id") long id,
                                       @Valid @RequestBody ScheduledJobUpdateRequest request) {
        return scheduledJobService.update(id, request);
    }

    @Operation(summary = "启用/停用计划任务",
            description = "CAS 更新：携带 rowVersion，冲突返回 409；停用后调度器不再创建批次。")
    @PutMapping("/{id}/enabled")
    public ScheduledJobResponse setEnabled(@PathVariable("id") long id,
                                           @Valid @RequestBody ScheduledJobEnableRequest request) {
        return scheduledJobService.setEnabled(id, request.enabled(), request.rowVersion());
    }

    @Operation(summary = "立即执行",
            description = "立即创建一个 PENDING 批次并返回 202 + batchId（前端轮询批次状态）；"
                    + "不影响 cron 调度排期。任务停用仍可立即执行。",
            responses = @ApiResponse(responseCode = "202", description = "批次创建已受理（202 + batchId）",
                    content = @Content(schema = @Schema(implementation = RunNowResponse.class))))
    @PostMapping("/{id}/run-now")
    public ResponseEntity<RunNowResponse> runNow(@PathVariable("id") long id) {
        long batchId = scheduledJobService.runNow(id);
        return ResponseEntity.accepted().body(new RunNowResponse(batchId));
    }
}
