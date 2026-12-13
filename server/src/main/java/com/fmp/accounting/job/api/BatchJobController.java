package com.fmp.accounting.job.api;

import com.fmp.accounting.job.domain.BatchJob;
import com.fmp.accounting.job.domain.BatchStatus;
import com.fmp.accounting.job.domain.BatchStatus;
import com.fmp.accounting.job.service.BatchHandlerRegistry;
import com.fmp.accounting.job.service.BatchJobQueryService;
import com.fmp.accounting.job.service.BatchJobService;
import com.fmp.accounting.job.service.JobQuerySupport;
import com.fmp.accounting.shared.api.ListSortSupport;
import com.fmp.accounting.shared.api.BizException;
import com.fmp.accounting.shared.api.PageResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;
import java.util.List;

/**
 * 批次端点（工单 09 任务中心）：创建（jobType 校验）/ 列表（筛选 + SQL 聚合统计）/
 * 详情（统计、最近运行、错误信息、params 与时间）/ 重跑（INTERRUPTED 与 FAILED）。
 * 认领/心跳/守护由 worker 内部调用，不暴露 HTTP。
 */
@Tag(name = "batch-jobs", description = "任务中心 · 批次（创建、列表统计、详情、重跑）")
@RestController
@RequestMapping("/api/v1/batch-jobs")
public class BatchJobController {

    /** 批次列表可排序字段白名单（{@code GET /api/v1/batch-jobs}） */
    static final List<String> BATCH_JOB_SORT_FIELDS =
            List.of("jobType", "status", "createdAt");

    private final BatchJobService batchJobService;
    private final BatchJobQueryService batchJobQueryService;
    private final BatchHandlerRegistry handlerRegistry;

    public BatchJobController(BatchJobService batchJobService,
                              BatchJobQueryService batchJobQueryService,
                              BatchHandlerRegistry handlerRegistry) {
        this.batchJobService = batchJobService;
        this.batchJobQueryService = batchJobQueryService;
        this.handlerRegistry = handlerRegistry;
    }

    @Schema(description = "批次创建命令")
    public record CreateBatchRequest(
            @Schema(description = "任务类型（须有已注册 BatchHandler）", example = "ACCOUNTING_GENERATION",
                    requiredMode = Schema.RequiredMode.REQUIRED)
            @NotBlank(message = "jobType 不能为空")
            @Size(max = 64, message = "jobType 最长 64")
            String jobType,

            @Schema(description = "批次参数（JSON 文本）", nullable = true)
            @Size(max = 4096, message = "params 最长 4096")
            String params,

            @Schema(description = "来源计划任务 ID（手工发起为空）", nullable = true)
            Long scheduledJobId) {
    }

    @Schema(description = "批次创建/重跑响应（202 + 批次号，前端轮询状态）")
    public record BatchResponse(
            @Schema(description = "批次 ID", example = "101") Long id,
            @Schema(description = "任务类型", example = "ACCOUNTING_GENERATION") String jobType,
            @Schema(description = "批次状态", example = "PENDING") BatchStatus status,
            @Schema(description = "重跑次数", example = "0") Integer retryCount) {

        static BatchResponse from(BatchJob j) {
            return new BatchResponse(j.getId(), j.getJobType(), j.getStatus(), j.getRetryCount());
        }
    }

    @Operation(summary = "创建批次",
            description = "只创建 PENDING 批次并返回 202（执行由 worker 认领）；"
                    + "jobType 未注册 BatchHandler 返回 400（避免无人认领的积压批次）；"
                    + "params 经对应 handler 业务校验，非法返回 400（工单 11）。",
            responses = @ApiResponse(responseCode = "202", description = "批次已受理（PENDING，前端轮询批次状态）",
                    content = @Content(schema = @Schema(implementation = BatchResponse.class))))
    @PostMapping
    public ResponseEntity<BatchResponse> create(@Valid @RequestBody CreateBatchRequest req) {
        if (!handlerRegistry.isRegistered(req.jobType())) {
            throw BizException.badRequest("JOB_TYPE_NOT_REGISTERED",
                    "jobType 未注册 BatchHandler：" + req.jobType());
        }
        handlerRegistry.validateParams(req.jobType(), req.params());
        BatchJob job = batchJobService.createBatch(req.jobType(), req.params(), req.scheduledJobId());
        return ResponseEntity.accepted().body(BatchResponse.from(job));
    }

    @Operation(summary = "批次列表",
            description = "服务端分页（page 从 1 起，pageSize 上限 200）；筛选：jobType/status/"
                    + "创建日期范围（期间必填：dateFrom/dateTo 缺失 400 JOB_QUERY_PERIOD_REQUIRED，"
                    + "跨度最多 31 天，超限 400）；"
                    + "排序（ADR-0010）：sortField（enum 白名单，非法 400）+ sortOrder（asc|desc）；"
                    + "只传 sortField 默认升序，全空 = 默认批次号（id）倒序；"
                    + "每行携带本批次 item 四态统计（SQL 聚合，不读全量明细）。")
    @GetMapping
    public PageResponse<BatchJobListResponse> page(
            @RequestParam(value = "jobType", required = false) String jobType,
            @RequestParam(value = "status", required = false) String status,
            @Parameter(description = "创建日期起点 yyyy-MM-dd（必填）", required = true)
            @RequestParam(value = "dateFrom", required = false)
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate dateFrom,
            @Parameter(description = "创建日期终点 yyyy-MM-dd（必填）", required = true)
            @RequestParam(value = "dateTo", required = false)
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate dateTo,
            @Parameter(description = "排序字段（enum 白名单，非法 400）：jobType/status/createdAt；"
                    + "只传 sortField 默认升序，全空 = 默认批次号（id）倒序",
                    schema = @Schema(allowableValues = {"jobType", "status", "createdAt"}))
            @RequestParam(value = "sortField", required = false) String sortField,
            @Parameter(description = "排序方向（须与 sortField 同时提供）",
                    schema = @Schema(allowableValues = {"asc", "desc"}))
            @RequestParam(value = "sortOrder", required = false) String sortOrder,
            @RequestParam(value = "page", defaultValue = "1") int page,
            @RequestParam(value = "pageSize", defaultValue = "20") int pageSize) {
        var sort = ListSortSupport.requireSort(sortField, sortOrder, BATCH_JOB_SORT_FIELDS,
                "JOB_SORT_FIELD_INVALID", "JOB_SORT_ORDER_INVALID");
        return batchJobQueryService.page(jobType, JobQuerySupport.parseStatus(status),
                dateFrom, dateTo, sort.sortField(), sort.sortOrder(), page, pageSize);
    }

    @Operation(summary = "批次详情",
            description = "批次头全量（params、错误信息、开始/完成时间）+ item 四态统计 + 最近一次运行记录。")
    @GetMapping("/{id}")
    public BatchJobDetailResponse get(@PathVariable("id") long id) {
        return batchJobQueryService.getDetail(id);
    }

    @Operation(summary = "批次逐条明细分页",
            description = "P4 规格「逐条失败原因在批次查询中可见」：按批次分页返回逐条明细"
                    + "（itemKey/status/resultMessage/createdAt/updatedAt，排序 updated_at 倒序、再按 id，"
                    + "不读全量明细）；可选 status 过滤（PENDING/SUCCEEDED/FAILED/SKIPPED，非法值 400）；"
                    + "批次不存在返回 404。分页 page 从 1 起、pageSize 上限 200。")
    @GetMapping("/{id}/items")
    public PageResponse<BatchItemResponse> items(@PathVariable("id") long id,
            @RequestParam(value = "status", required = false) String status,
            @RequestParam(value = "page", defaultValue = "1") int page,
            @RequestParam(value = "pageSize", defaultValue = "20") int pageSize) {
        return batchJobQueryService.pageItems(id, status, page, pageSize);
    }

    @Operation(summary = "触发重跑",
            description = "INTERRUPTED 与 FAILED 批次可重置回 PENDING（202 返回重置后的批次）——"
                    + "FAILED 批次的失败明细与批次重置同事务回置为 PENDING，重跑只补做仍需处理项，"
                    + "已完成明细靠 item_key 幂等跳过；其他状态返回 409（统一错误体）。",
            responses = @ApiResponse(responseCode = "202", description = "重跑已受理（批次已重置回 PENDING）",
                    content = @Content(schema = @Schema(implementation = BatchResponse.class))))
    @PostMapping("/{id}/rerun")
    public ResponseEntity<BatchResponse> rerun(@PathVariable("id") long id) {
        if (!batchJobService.rerun(id)) {
            // CAS 失败后重查区分：不存在 → 404；存在但状态不允许 → 409（消除先查后改的漂移窗口）
            BatchJob current = batchJobService.getById(id);
            if (current == null) {
                throw BizException.notFound("JOB_BATCH_NOT_FOUND", "批次不存在：" + id);
            }
            throw BizException.conflict("JOB_BATCH_NOT_RERUNNABLE",
                    "批次当前状态不允许重跑：" + current.getStatus());
        }
        return ResponseEntity.accepted().body(BatchResponse.from(batchJobService.getById(id)));
    }
}
