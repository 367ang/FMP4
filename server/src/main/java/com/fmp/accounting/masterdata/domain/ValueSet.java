package com.fmp.accounting.masterdata.domain;

import java.time.LocalDate;
import java.time.OffsetDateTime;

/**
 * 值集领域模型（对应表 {@code value_set}，属主：masterdata）。
 *
 * <p>有效期统一 {@code [effectiveFrom, effectiveTo)}，空失效日表示长期有效（账务红线第 7 条）。
 *
 * <p>{@code definitionType} 三值：FREE（自由）/ SIMILAR（类似）/ STRUCTURED（结构），
 * 由 V9 迁移的 CHECK 约束与 service 层校验共同兜底（PRD §4.4）。
 */
public record ValueSet(
        Long id,
        String code,
        String name,
        String description,
        String definitionType,
        LocalDate effectiveFrom,
        LocalDate effectiveTo,
        String requestId,
        Integer version,
        OffsetDateTime createdAt,
        OffsetDateTime updatedAt) {
}
