package com.fmp.accounting.job.api;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * 计划任务更新命令（工单 09）：更新携带 {@code rowVersion} 做乐观锁，冲突 409（概要设计 §10.1）。
 */
@Schema(description = "计划任务更新命令")
public record ScheduledJobUpdateRequest(
        @Schema(description = "任务编码（全局唯一）", example = "ACCOUNTING_DAILY", requiredMode = Schema.RequiredMode.REQUIRED)
        @NotBlank(message = "jobCode 不能为空")
        @Size(max = 64, message = "jobCode 最长 64")
        String jobCode,

        @Schema(description = "任务类型（须有已注册 BatchHandler）", example = "ACCOUNTING_GENERATION", requiredMode = Schema.RequiredMode.REQUIRED)
        @NotBlank(message = "jobType 不能为空")
        @Size(max = 64, message = "jobType 最长 64")
        String jobType,

        @Schema(description = "Cron 表达式（Spring 6 字段格式）", example = "0 0 1 * * *", requiredMode = Schema.RequiredMode.REQUIRED)
        @NotBlank(message = "cron 不能为空")
        @Size(max = 64, message = "cron 最长 64")
        String cron,

        @Schema(description = "批次参数（JSON 文本，透传 handler）", nullable = true, example = "{\"dateFrom\":\"TODAY\"}")
        @Size(max = 4096, message = "params 最长 4096")
        String params,

        @Schema(description = "是否启用（缺省 true）", example = "true")
        Boolean enabled,

        @Schema(description = "乐观锁版本号：原样携带当前值，冲突返回 409", example = "0", requiredMode = Schema.RequiredMode.REQUIRED)
        @NotNull(message = "rowVersion 不能为空")
        Integer rowVersion) {
}
