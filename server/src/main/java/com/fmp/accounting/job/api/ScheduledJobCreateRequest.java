package com.fmp.accounting.job.api;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * 计划任务创建命令（工单 09）。Cron 非法 / jobType 未注册 / params 非法 JSON 返回 400，
 * job_code 重复返回 409（服务端校验）。
 */
@Schema(description = "计划任务创建命令")
public record ScheduledJobCreateRequest(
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

        @Schema(description = "批次参数（JSON 文本，透传 handler；可为相对窗口 TODAY/YESTERDAY，解析归会计模块）",
                nullable = true, example = "{\"dateFrom\":\"TODAY\"}")
        @Size(max = 4096, message = "params 最长 4096")
        String params,

        @Schema(description = "是否启用（缺省 true）", example = "true")
        Boolean enabled) {
}
