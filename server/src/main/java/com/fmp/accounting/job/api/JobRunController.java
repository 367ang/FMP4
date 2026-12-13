package com.fmp.accounting.job.api;

import com.fmp.accounting.job.service.JobQuerySupport;
import com.fmp.accounting.job.service.JobRunQueryService;
import com.fmp.accounting.shared.api.PageResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;

/**
 * 运行日志端点（工单 09 任务中心）：job_run 单次实际运行历史列表。
 */
@Tag(name = "job-runs", description = "任务中心 · 运行日志（每次实际运行的历史）")
@RestController
@RequestMapping("/api/v1/job-runs")
public class JobRunController {

    private final JobRunQueryService jobRunQueryService;

    public JobRunController(JobRunQueryService jobRunQueryService) {
        this.jobRunQueryService = jobRunQueryService;
    }

    @Operation(summary = "运行日志列表",
            description = "服务端分页（page 从 1 起，pageSize 上限 200）；筛选：batchId/运行状态/"
                    + "创建日期范围（期间必填：dateFrom/dateTo 缺失 400 JOB_QUERY_PERIOD_REQUIRED，"
                    + "跨度最多 31 天，超限返回 400）。")
    @GetMapping
    public PageResponse<JobRunResponse> page(
            @RequestParam(value = "batchId", required = false) Long batchId,
            @RequestParam(value = "status", required = false) String status,
            @Parameter(description = "创建日期起点 yyyy-MM-dd（必填）", required = true)
            @RequestParam(value = "dateFrom", required = false) LocalDate dateFrom,
            @Parameter(description = "创建日期终点 yyyy-MM-dd（必填）", required = true)
            @RequestParam(value = "dateTo", required = false) LocalDate dateTo,
            @RequestParam(value = "page", defaultValue = "1") int page,
            @RequestParam(value = "pageSize", defaultValue = "20") int pageSize) {
        return jobRunQueryService.page(batchId, JobQuerySupport.parseStatus(status),
                dateFrom, dateTo, page, pageSize)
                .map(JobRunResponse::from);
    }
}
