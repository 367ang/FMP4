package com.fmp.accounting.masterdata.api;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.time.LocalDate;

/**
 * 凭证表更新命令（P2-04）：更新携带 {@code rowVersion} 做乐观锁，冲突 409（概要设计 §10.1）。
 */
@Schema(description = "凭证表更新命令")
public record VoucherTemplateUpdateRequest(
        @Schema(description = "凭证表编码（大写字母/数字/下划线，全局唯一）", example = "PAY_VOUCHER", requiredMode = Schema.RequiredMode.REQUIRED)
        @NotBlank(message = "code 不能为空")
        @Pattern(regexp = "^[A-Z][A-Z0-9_]{0,63}$", message = "code 须为大写字母开头的字母数字下划线，最长 64")
        String code,

        @Schema(description = "凭证表名称", example = "付款凭证", requiredMode = Schema.RequiredMode.REQUIRED)
        @NotBlank(message = "name 不能为空")
        @Size(max = 128, message = "name 最长 128")
        String name,

        @Schema(description = "描述（补充性说明）", example = "付款业务记账凭证", nullable = true)
        @Size(max = 512, message = "description 最长 512")
        String description,

        @Schema(description = "配置状态：DRAFT/FROZEN/DISABLED", example = "DRAFT", requiredMode = Schema.RequiredMode.REQUIRED)
        @NotBlank(message = "status 不能为空")
        @Pattern(regexp = "DRAFT|FROZEN|DISABLED", message = "status 须为 DRAFT/FROZEN/DISABLED 之一")
        String status,

        @Schema(description = "生效日期（含当日，yyyy-MM-dd）", example = "2026-01-01", requiredMode = Schema.RequiredMode.REQUIRED)
        @NotNull(message = "effectiveFrom 不能为空")
        LocalDate effectiveFrom,

        @Schema(description = "失效日期（不含当日，空表示长期有效，yyyy-MM-dd）", example = "2027-01-01", nullable = true)
        LocalDate effectiveTo,

        @Schema(description = "乐观锁版本号：原样携带当前值，冲突返回 409", example = "0", requiredMode = Schema.RequiredMode.REQUIRED)
        @NotNull(message = "rowVersion 不能为空")
        Long rowVersion) {
}
