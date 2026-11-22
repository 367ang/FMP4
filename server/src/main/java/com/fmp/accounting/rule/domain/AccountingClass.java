package com.fmp.accounting.rule.domain;

import java.time.LocalDate;
import java.time.OffsetDateTime;

/**
 * 会计分类（对应表 {@code accounting_class}，属主：rule；P4-03BE）。
 *
 * <p>「子事件 × 凭证表 × 场景筛选条件」的记账分流单元（概要设计 §5.3：同一子事件的分类条件
 * 必须能确定唯一分类，零命中/多命中在执行时记为失败）；条件经既有 {@link FilterEvaluator}
 * 结构化 AST 解释。{@code subEventId}/{@code voucherTemplateId} 为绑定身份（保存后不可更改，
 * BR-C3）。无独立 FROZEN——事件级冻结产品抓手（概要设计 §5.2），status 仅 DRAFT/DISABLED
 * （停用后不再被事件级快照内联，历史批次与快照仍可读取）。
 */
public record AccountingClass(
        Long id,
        String code,
        String name,
        String description,
        Long accountingEventId,
        Long subEventId,
        Long voucherTemplateId,
        Long filterGroupId,
        LocalDate effectiveFrom,
        LocalDate effectiveTo,
        String status,
        String requestId,
        Long rowVersion,
        OffsetDateTime createdAt,
        OffsetDateTime updatedAt) {

    /** 状态：草稿（可编辑、被事件快照内联） */
    public static final String STATUS_DRAFT = "DRAFT";

    /** 状态：停用（不再被事件级快照内联） */
    public static final String STATUS_DISABLED = "DISABLED";
}
