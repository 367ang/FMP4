package com.fmp.accounting.rule.api;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.time.LocalDate;

/**
 * 会计分类更新命令（P4-03BE）：绑定身份（子事件/凭证表）不在更新范围（保存后不可更改，
 * BR-C3）；命令携带 rowVersion 乐观锁（冲突 409）。
 */
@Schema(description = "会计分类更新命令")
public record AccountingClassUpdateRequest(
        @Schema(description = "分类名称", example = "付款单标准场景", requiredMode = Schema.RequiredMode.REQUIRED)
        @NotBlank(message = "name 不能为空")
        @Size(max = 128, message = "name 最长 128 字符")
        String name,

        @Schema(description = "描述", nullable = true)
        @Size(max = 512, message = "description 最长 512 字符")
        String description,

        @Schema(description = "场景筛选条件组（空 = 无条件命中）", nullable = true)
        Long filterGroupId,

        @Schema(description = "生效日期（含当日）", example = "2026-01-01", requiredMode = Schema.RequiredMode.REQUIRED)
        @NotNull(message = "effectiveFrom 不能为空")
        LocalDate effectiveFrom,

        @Schema(description = "失效日期（不含当日，空=长期有效）", nullable = true)
        LocalDate effectiveTo,

        @Schema(description = "乐观锁版本号", example = "0", requiredMode = Schema.RequiredMode.REQUIRED)
        @NotNull(message = "rowVersion 不能为空")
        Long rowVersion) {
}

