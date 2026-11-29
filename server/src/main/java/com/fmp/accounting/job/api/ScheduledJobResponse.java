package com.fmp.accounting.job.api;

import com.fmp.accounting.job.domain.ScheduledJob;
import io.swagger.v3.oas.annotations.media.Schema;

import java.time.OffsetDateTime;

/**
 * 计划任务响应（工单 09 任务中心）。
 */
@Schema(description = "计划任务")
public record ScheduledJobResponse(
        @Schema(description = "计划任务 ID", example = "1") Long id,
        @Schema(description = "任务编码（全局唯一）", example = "ACCOUNTING_DAILY") String jobCode,
        @Schema(description = "任务类型（须有已注册 BatchHandler）", example = "ACCOUNTING_GENERATION") String jobType,
        @Schema(description = "Cron 表达式（Spring 6 字段格式）", example = "0 0 1 * * *") String cron,
        @Schema(description = "批次参数（JSON 文本，透传 handler）", nullable = true, example = "{\"dateFrom\":\"TODAY\"}")
        String params,
        @Schema(description = "是否启用", example = "true") boolean enabled,
        @Schema(description = "下次调度时间（null 表示从未排期）", nullable = true) OffsetDateTime nextRunAt,
        @Schema(description = "最近一次触发时间", nullable = true) OffsetDateTime lastRunAt,
        @Schema(description = "乐观锁版本号", example = "0") int rowVersion,
        @Schema(description = "创建时间") OffsetDateTime createdAt,
        @Schema(description = "更新时间") OffsetDateTime updatedAt) {

    public static ScheduledJobResponse from(ScheduledJob job) {
        return new ScheduledJobResponse(job.getId(), job.getJobCode(), job.getJobType(), job.getCron(),
                job.getParams(), job.isEnabled(), job.getNextRunAt(), job.getLastRunAt(),
                job.getRowVersion(), job.getCreatedAt(), job.getUpdatedAt());
    }
}
