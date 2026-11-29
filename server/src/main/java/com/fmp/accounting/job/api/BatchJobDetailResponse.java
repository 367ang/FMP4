package com.fmp.accounting.job.api;

import com.fmp.accounting.job.domain.BatchJob;
import com.fmp.accounting.job.domain.BatchStatus;
import com.fmp.accounting.job.domain.JobRun;
import com.fmp.accounting.job.service.BatchRuntime;
import io.swagger.v3.oas.annotations.media.Schema;

import java.time.OffsetDateTime;

/**
 * 批次详情（工单 09）：批次头全量（params、错误信息、时间）+ item 四态统计 + 最近一次运行记录。
 */
@Schema(description = "批次详情")
public record BatchJobDetailResponse(
        @Schema(description = "批次 ID", example = "101") Long id,
        @Schema(description = "任务类型", example = "ACCOUNTING_GENERATION") String jobType,
        @Schema(description = "批次状态：PENDING/RUNNING/SUCCEEDED/FAILED/INTERRUPTED", example = "FAILED")
        BatchStatus status,
        @Schema(description = "批次参数（JSON 文本）", nullable = true, example = "{\"dateFrom\":\"2026-11-01\"}")
        String params,
        @Schema(description = "重跑次数", example = "1") Integer retryCount,
        @Schema(description = "错误信息（失败/中断原因）", nullable = true) String errorMessage,
        @Schema(description = "来源计划任务 ID（手工发起为空）", example = "1", nullable = true) Long scheduledJobId,
        @Schema(description = "开始时间", nullable = true) OffsetDateTime startedAt,
        @Schema(description = "完成时间", nullable = true) OffsetDateTime finishedAt,
        @Schema(description = "创建时间") OffsetDateTime createdAt,
        @Schema(description = "更新时间") OffsetDateTime updatedAt,
        @Schema(description = "item 四态统计") BatchRuntime.ItemStatistics itemStatistics,
        @Schema(description = "最近一次运行记录（无运行记录为空）", nullable = true) JobRunResponse latestRun) {

    public static BatchJobDetailResponse from(BatchJob job,
                                              BatchRuntime.ItemStatistics itemStatistics,
                                              JobRun latestRun) {
        return new BatchJobDetailResponse(job.getId(), job.getJobType(), job.getStatus(),
                job.getParams(), job.getRetryCount(), job.getErrorMessage(), job.getScheduledJobId(),
                job.getStartedAt(), job.getFinishedAt(), job.getCreatedAt(), job.getUpdatedAt(),
                itemStatistics, latestRun == null ? null : JobRunResponse.from(latestRun));
    }
}
