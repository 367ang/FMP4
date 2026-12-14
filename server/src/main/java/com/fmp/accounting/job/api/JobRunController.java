package com.fmp.accounting.job.api;

import com.fmp.accounting.job.service.JobQuerySupport;
import com.fmp.accounting.job.service.JobRunQueryService;
import com.fmp.accounting.shared.api.ListSortSupport;
import com.fmp.accounting.shared.api.PageResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;
import java.util.List;

/**
 * 运行日志端点（工单 09 任务中心）：job_run 单次实际运行历史列表。
 */
@Tag(name = "job-runs", description = "任务中心 · 运行日志（每次实际运行的历史）")
@RestController
@RequestMapping("/api/v1/job-runs")
public class JobRunController {

    /** 运行日志列表可排序字段白名单（{@code GET /api/v1/job-runs}） */
    static final List<String> JOB_RUN_SORT_FIELDS = List.of("batchId", "status", "createdAt");

    private final JobRunQueryService jobRunQueryService;

    public JobRunController(JobRunQueryService jobRunQueryService) {
        this.jobRunQueryService = jobRunQueryService;
    }

    @Operation(summary = "运行日志列表",
            description = "服务端分页（page 从 1 起，pageSize 上限 200）；筛选：batchId/运行状态/"
                    + "创建日期范围（期间必填：dateFrom/dateTo 缺失 400 JOB_QUERY_PERIOD_REQUIRED，"
                    + "跨度最多 31 天，超限返回 400）。"
                    + "排序（ADR-0010）：sortField（enum 白名单，非法 400）+ sortOrder（asc|desc）；"
                    + "只传 sortField 默认升序，全空 = 默认记录号（id）倒序。")
    @GetMapping
    public PageResponse<JobRunResponse> page(
            @RequestParam(value = "batchId", required = false) Long batchId,
            @RequestParam(value = "status", required = false) String status,
            @Parameter(description = "创建日期起点 yyyy-MM-dd（必填）", required = true)
            @RequestParam(value = "dateFrom", required = false) LocalDate dateFrom,
            @Parameter(description = "创建日期终点 yyyy-MM-dd（必填）", required = true)
            @RequestParam(value = "dateTo", required = false) LocalDate dateTo,
            @Parameter(description = "排序字段（enum 白名单，非法 400）：batchId/status/createdAt；"
                    + "只传 sortField 默认升序，全空 = 默认记录号（id）倒序",
                    schema = @Schema(allowableValues = {"batchId", "status", "createdAt"}))
            @RequestParam(value = "sortField", required = false) String sortField,
            @Parameter(description = "排序方向（须与 sortField 同时提供）",
                    schema = @Schema(allowableValues = {"asc", "desc"}))
            @RequestParam(value = "sortOrder", required = false) String sortOrder,
            @RequestParam(value = "page", defaultValue = "1") int page,
            @RequestParam(value = "pageSize", defaultValue = "20") int pageSize) {
        var sort = ListSortSupport.requireSort(sortField, sortOrder, JOB_RUN_SORT_FIELDS,
                "JOB_SORT_FIELD_INVALID", "JOB_SORT_ORDER_INVALID");
        return jobRunQueryService.page(batchId, JobQuerySupport.parseStatus(status),
                dateFrom, dateTo, sort.sortField(), sort.sortOrder(), page, pageSize)
                .map(JobRunResponse::from);
    }
}
