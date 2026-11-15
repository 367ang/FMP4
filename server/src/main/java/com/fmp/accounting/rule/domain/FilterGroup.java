package com.fmp.accounting.rule.domain;

import java.time.LocalDate;
import java.time.OffsetDateTime;

/**
 * 条件组领域模型（对应表 {@code filter_group}，属主：rule）。
 *
 * <p>条件组为结构化 AST：叶子为 {@link FilterCondition}，组内子项间由 {@code logic}（AND/OR）
 * 连接；{@code parentGroupId} 为 NULL 表示顶层，非空支持组嵌套（概要设计 §4.3 / §7.3）。
 *
 * <p>{@code status} 复用 {@link ConfigStatus} 字符串值（DRAFT/FROZEN/DISABLED）；
 * 有效期统一 {@code [effectiveFrom, effectiveTo)}，空失效日表示长期有效（账务红线第 7 条）。
 */
public record FilterGroup(
        Long id,
        String code,
        String name,
        String logic,
        Long parentGroupId,
        String status,
        LocalDate effectiveFrom,
        LocalDate effectiveTo,
        String requestId,
        Long rowVersion,
        OffsetDateTime createdAt,
        OffsetDateTime updatedAt) {
}
