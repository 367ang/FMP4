package com.fmp.accounting.job.api;

import com.fmp.accounting.job.domain.BatchJob;
import com.fmp.accounting.job.domain.BatchStatus;
import com.fmp.accounting.job.service.BatchRuntime;
import io.swagger.v3.oas.annotations.media.Schema;

import java.time.OffsetDateTime;

/**
 * 批次列表行（工单 09）：批次头 + 本批次 item 四态统计（SQL 聚合，非逐批读明细）。
 * 工单 09b 增补错误信息摘要（error_message），供列表直接展示失败/中断原因。
 */
@Schema(description = "批次列表行")
public record BatchJobListResponse(
        @Schema(description = "批次 ID", example = "101") Long id,
        @Schema(description = "任务类型", example = "ACCOUNTING_GENERATION") String jobType,
        @Schema(description = "批次状态：PENDING/RUNNING/SUCCEEDED/FAILED/INTERRUPTED", example = "SUCCEEDED")
        BatchStatus status,
        @Schema(description = "重跑次数", example = "0") Integer retryCount,
        @Schema(description = "来源计划任务 ID（手工发起为空）", example = "1", nullable = true) Long scheduledJobId,
        @Schema(description = "错误信息摘要（失败/中断原因，正常批次为空）", nullable = true) String errorMessage,
        @Schema(description = "开始时间", nullable = true) OffsetDateTime startedAt,
        @Schema(description = "完成时间", nullable = true) OffsetDateTime finishedAt,
        @Schema(description = "创建时间") OffsetDateTime createdAt,
        @Schema(description = "更新时间") OffsetDateTime updatedAt,
        @Schema(description = "item 四态统计") BatchRuntime.ItemStatistics itemStatistics) {

    public static BatchJobListResponse from(BatchJob job,
                                            BatchRuntime.ItemStatistics itemStatistics) {
        return new BatchJobListResponse(job.getId(), job.getJobType(), job.getStatus(),
                job.getRetryCount(), job.getScheduledJobId(), job.getErrorMessage(),
                job.getStartedAt(), job.getFinishedAt(),
                job.getCreatedAt(), job.getUpdatedAt(), itemStatistics);
    }
}
