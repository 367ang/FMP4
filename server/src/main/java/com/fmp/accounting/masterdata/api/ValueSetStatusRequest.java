package com.fmp.accounting.masterdata.api;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;

/**
 * 值集状态动作命令（P2-08）：停用/启用共用，携带乐观锁 {@code version}（冲突 409）。
 */
@Schema(description = "值集状态动作命令（停用/启用）")
public record ValueSetStatusRequest(
        @Schema(description = "乐观锁版本号：前置版本不匹配返回 409", example = "0", requiredMode = Schema.RequiredMode.REQUIRED)
        @NotNull(message = "version 不能为空")
        Integer version) {
}
