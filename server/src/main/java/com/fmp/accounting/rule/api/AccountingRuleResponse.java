package com.fmp.accounting.rule.api;

import io.swagger.v3.oas.annotations.media.Schema;

import java.time.LocalDate;
import java.time.OffsetDateTime;

/**
 * 会计规则响应（P4-03BE）：对应 {@code accounting_rule} 一行（一行分录）。
 */
@Schema(description = "会计规则")
public record AccountingRuleResponse(
        @Schema(description = "主键", example = "1")
        Long id,

        @Schema(description = "所属分类 ID", example = "1")
        Long accountingClassId,

        @Schema(description = "规则编码（分类内唯一）", example = "RULE-STANDARD-01")
        String code,

        @Schema(description = "规则名称", example = "标准分录-主表行")
        String name,

        @Schema(description = "描述", nullable = true)
        String description,

        @Schema(description = "规则级筛选组", example = "1", nullable = true)
        Long filterGroupId,

        @Schema(description = "分录顺序", example = "10")
        Integer displayOrder,

        @Schema(description = "生效日期（含当日）", example = "2026-01-01")
        LocalDate effectiveFrom,

        @Schema(description = "失效日期（不含当日，空=长期有效）", nullable = true)
        LocalDate effectiveTo,

        @Schema(description = "状态：DRAFT/DISABLED", example = "DRAFT")
        String status,

        @Schema(description = "乐观锁版本号", example = "0")
        Long rowVersion,

        @Schema(description = "创建时间（ISO 8601）")
        OffsetDateTime createdAt,

        @Schema(description = "更新时间（ISO 8601）")
        OffsetDateTime updatedAt) {
}

