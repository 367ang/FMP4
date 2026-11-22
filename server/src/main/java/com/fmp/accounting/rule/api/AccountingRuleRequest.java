package com.fmp.accounting.rule.api;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.time.LocalDate;

/**
 * 会计规则创建/更新命令（P4-03BE）：一行分录定义；取值行经行端点维护。
 */
@Schema(description = "会计规则命令")
public record AccountingRuleRequest(
        @Schema(description = "规则编码（分类内唯一）", example = "RULE-STANDARD-01", requiredMode = Schema.RequiredMode.REQUIRED)
        @NotBlank(message = "code 不能为空")
        @Size(max = 64, message = "code 最长 64 字符")
        String code,

        @Schema(description = "规则名称", example = "标准分录-主表行", requiredMode = Schema.RequiredMode.REQUIRED)
        @NotBlank(message = "name 不能为空")
        @Size(max = 128, message = "name 最长 128 字符")
        String name,

        @Schema(description = "描述", nullable = true)
        @Size(max = 512, message = "description 最长 512 字符")
        String description,

        @Schema(description = "规则级筛选组（分类条件命中后的进一步收窄，空 = 不再筛选）", nullable = true)
        Long filterGroupId,

        @Schema(description = "分录顺序（display_order 升序即凭证分录次序）", example = "10", requiredMode = Schema.RequiredMode.REQUIRED)
        @NotNull(message = "displayOrder 不能为空")
        Integer displayOrder,

        @Schema(description = "生效日期（含当日）", example = "2026-01-01", requiredMode = Schema.RequiredMode.REQUIRED)
        @NotNull(message = "effectiveFrom 不能为空")
        LocalDate effectiveFrom,

        @Schema(description = "失效日期（不含当日，空=长期有效）", nullable = true)
        LocalDate effectiveTo,

        @Schema(description = "创建幂等 ID（创建命令必填）", example = "f47ac10b-58cc-4372-a567-0e02b2c3d479", nullable = true)
        String requestId) {
}

