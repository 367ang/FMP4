package com.fmp.accounting.job.api;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;

/**
 * 计划任务启停命令（工单 09）：CAS 更新，rowVersion 不匹配冲突 409。
 */
@Schema(description = "计划任务启停命令")
public record ScheduledJobEnableRequest(
        @Schema(description = "目标状态", example = "false", requiredMode = Schema.RequiredMode.REQUIRED)
        @NotNull(message = "enabled 不能为空")
        Boolean enabled,

        @Schema(description = "乐观锁版本号：原样携带当前值，冲突返回 409", example = "0", requiredMode = Schema.RequiredMode.REQUIRED)
        @NotNull(message = "rowVersion 不能为空")
        Integer rowVersion) {
}
