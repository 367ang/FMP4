package com.fmp.accounting.masterdata.api;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;

/**
 * 科目状态动作命令（P2-07）：冻结/解冻共用，携带乐观锁 {@code rowVersion}（冲突 409）。
 */
@Schema(description = "科目状态动作命令（冻结/解冻）")
public record SubjectStatusRequest(
        @Schema(description = "乐观锁版本号：前置版本不匹配返回 409", example = "0", requiredMode = Schema.RequiredMode.REQUIRED)
        @NotNull(message = "rowVersion 不能为空")
        Long rowVersion) {
}
