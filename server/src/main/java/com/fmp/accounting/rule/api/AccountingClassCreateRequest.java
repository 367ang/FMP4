package com.fmp.accounting.rule.api;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.time.LocalDate;

/**
 * 会计分类创建命令（P4-03BE）：绑定身份（accountingEventId/subEventId/voucherTemplateId）
 * 一经创建不可变；冲销事件不允许创建分类（后端约束）；requestId 幂等。
 */
@Schema(description = "会计分类创建命令")
public record AccountingClassCreateRequest(
        @Schema(description = "分类编码，全局唯一", example = "CLS-PAY-STANDARD", requiredMode = Schema.RequiredMode.REQUIRED)
        @NotBlank(message = "code 不能为空")
        @Size(max = 64, message = "code 最长 64 字符")
        String code,

        @Schema(description = "分类名称", example = "付款单标准场景", requiredMode = Schema.RequiredMode.REQUIRED)
        @NotBlank(message = "name 不能为空")
        @Size(max = 128, message = "name 最长 128 字符")
        String name,

        @Schema(description = "描述", nullable = true)
        @Size(max = 512, message = "description 最长 512 字符")
        String description,

        @Schema(description = "所属会计事件 ID（绑定身份）", example = "1", requiredMode = Schema.RequiredMode.REQUIRED)
        @NotNull(message = "accountingEventId 不能为空")
        Long accountingEventId,

        @Schema(description = "绑定子事件 ID（保存后不可更改）", example = "1", requiredMode = Schema.RequiredMode.REQUIRED)
        @NotNull(message = "subEventId 不能为空")
        Long subEventId,

        @Schema(description = "绑定凭证表 ID（保存后不可更改）", example = "1", requiredMode = Schema.RequiredMode.REQUIRED)
        @NotNull(message = "voucherTemplateId 不能为空")
        Long voucherTemplateId,

        @Schema(description = "场景筛选条件组（软引用 rule.filter_group，空 = 无条件命中）", example = "1", nullable = true)
        Long filterGroupId,

        @Schema(description = "生效日期（含当日，yyyy-MM-dd）", example = "2026-01-01", requiredMode = Schema.RequiredMode.REQUIRED)
        @NotNull(message = "effectiveFrom 不能为空")
        LocalDate effectiveFrom,

        @Schema(description = "失效日期（不含当日，空表示长期有效）", nullable = true)
        LocalDate effectiveTo,

        @Schema(description = "创建幂等 ID", example = "f47ac10b-58cc-4372-a567-0e02b2c3d479", requiredMode = Schema.RequiredMode.REQUIRED)
        @NotBlank(message = "requestId 不能为空")
        String requestId) {
}

