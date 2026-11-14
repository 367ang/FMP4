package com.fmp.accounting.rule.api;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.time.LocalDate;

/**
 * 条件组更新命令（P2-05）：更新携带 {@code rowVersion} 做乐观锁，冲突 409（概要设计 §10.1）。
 */
@Schema(description = "条件组更新命令")
public record FilterGroupUpdateRequest(
        @Schema(description = "条件组编码（全局唯一）", example = "PAY_ORDER_FILTER", requiredMode = Schema.RequiredMode.REQUIRED)
        @NotBlank(message = "code 不能为空")
        @Size(max = 64, message = "code 最长 64")
        String code,

        @Schema(description = "条件组名称", example = "付款单筛选", requiredMode = Schema.RequiredMode.REQUIRED)
        @NotBlank(message = "name 不能为空")
        @Size(max = 128, message = "name 最长 128")
        String name,

        @Schema(description = "组内子项间逻辑：AND/OR", example = "AND", requiredMode = Schema.RequiredMode.REQUIRED)
        @NotBlank(message = "logic 不能为空")
        @Pattern(regexp = "AND|OR", message = "logic 须为 AND/OR 之一")
        String logic,

        @Schema(description = "父条件组 ID（空表示顶层，支持组嵌套；不能指向自身）", example = "1", nullable = true)
        Long parentGroupId,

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
