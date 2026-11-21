package com.fmp.accounting.rule.api;

import io.swagger.v3.oas.annotations.media.Schema;

import java.time.LocalDate;
import java.time.OffsetDateTime;

/**
 * 会计分类响应（P4-03BE）：对应 {@code accounting_class} 一行。
 */
@Schema(description = "会计分类")
public record AccountingClassResponse(
        @Schema(description = "主键", example = "1")
        Long id,

        @Schema(description = "编码，全局唯一", example = "CLS-PAY-STANDARD")
        String code,

        @Schema(description = "名称", example = "付款单标准场景")
        String name,

        @Schema(description = "描述", nullable = true)
        String description,

        @Schema(description = "所属会计事件 ID（绑定身份）", example = "1")
        Long accountingEventId,

        @Schema(description = "绑定子事件 ID（保存后不可更改）", example = "1")
        Long subEventId,

        @Schema(description = "绑定凭证表 ID（保存后不可更改）", example = "1")
        Long voucherTemplateId,

        @Schema(description = "场景筛选条件组", example = "1", nullable = true)
        Long filterGroupId,

        @Schema(description = "生效日期（含当日）", example = "2026-01-01")
        LocalDate effectiveFrom,

        @Schema(description = "失效日期（不含当日，空=长期有效）", nullable = true)
        LocalDate effectiveTo,

        @Schema(description = "状态：DRAFT/DISABLED（无独立 FROZEN——事件级冻结产品抓手）", example = "DRAFT")
        String status,

        @Schema(description = "乐观锁版本号", example = "0")
        Long rowVersion,

        @Schema(description = "创建时间（ISO 8601）")
        OffsetDateTime createdAt,

        @Schema(description = "更新时间（ISO 8601）")
        OffsetDateTime updatedAt) {
}

