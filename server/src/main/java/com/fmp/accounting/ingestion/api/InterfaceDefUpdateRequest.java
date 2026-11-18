package com.fmp.accounting.ingestion.api;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/**
 * 接口更新命令（P3-05）：更新携带 {@code rowVersion} 做乐观锁，冲突 409（概要设计 §10.1）。
 */
@Schema(description = "接口更新命令")
public record InterfaceDefUpdateRequest(
        @Schema(description = "接口编码（大写字母/数字/下划线，全局唯一）", example = "PAY_ORDER", requiredMode = Schema.RequiredMode.REQUIRED)
        @NotBlank(message = "code 不能为空")
        @Pattern(regexp = "^[A-Z][A-Z0-9_]{0,63}$", message = "code 须为大写字母开头的字母数字下划线，最长 64")
        String code,

        @Schema(description = "接口名称", example = "付款单接口", requiredMode = Schema.RequiredMode.REQUIRED)
        @NotBlank(message = "name 不能为空")
        @Size(max = 128, message = "name 最长 128")
        String name,

        @Schema(description = "描述（补充性说明）", example = "付款业务上游接入接口", nullable = true)
        @Size(max = 512, message = "description 最长 512")
        String description,

        @Schema(description = "乐观锁版本号：原样携带当前值，冲突返回 409", example = "0", requiredMode = Schema.RequiredMode.REQUIRED)
        @NotNull(message = "rowVersion 不能为空")
        Long rowVersion) {
}
