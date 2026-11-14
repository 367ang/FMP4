package com.fmp.accounting.rule.api;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.time.LocalDate;

/**
 * 映射定义创建命令（P2-12）。{@code status} 缺省 DRAFT；
 * 有效期统一 {@code [effectiveFrom, effectiveTo)}，空失效日表示长期有效（账务红线第 7 条）。
 */
@Schema(description = "映射定义创建命令")
public record MappingDefCreateRequest(
        @Schema(description = "映射编码（全局唯一）", example = "PAY_ORDER_MAPPING", requiredMode = Schema.RequiredMode.REQUIRED)
        @NotBlank(message = "code 不能为空")
        @Size(max = 64, message = "code 最长 64")
        String code,

        @Schema(description = "映射名称", example = "付款单映射", requiredMode = Schema.RequiredMode.REQUIRED)
        @NotBlank(message = "name 不能为空")
        @Size(max = 128, message = "name 最长 128")
        String name,

        @Schema(description = "配置状态：DRAFT/FROZEN/DISABLED，缺省 DRAFT", example = "DRAFT")
        @Pattern(regexp = "DRAFT|FROZEN|DISABLED", message = "status 须为 DRAFT/FROZEN/DISABLED 之一")
        String status,

        @Schema(description = "生效日期（含当日，yyyy-MM-dd）", example = "2026-01-01", requiredMode = Schema.RequiredMode.REQUIRED)
        @NotNull(message = "effectiveFrom 不能为空")
        LocalDate effectiveFrom,

        @Schema(description = "失效日期（不含当日，空表示长期有效，yyyy-MM-dd）", example = "2027-01-01", nullable = true)
        LocalDate effectiveTo) {
}
