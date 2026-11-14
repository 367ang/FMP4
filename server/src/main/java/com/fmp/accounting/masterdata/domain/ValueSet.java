package com.fmp.accounting.masterdata.domain;

import java.time.LocalDate;
import java.time.OffsetDateTime;

/**
 * 值集领域模型（对应表 {@code value_set}，属主：masterdata）。
 *
 * <p>有效期统一 {@code [effectiveFrom, effectiveTo)}，空失效日表示长期有效（账务红线第 7 条）。
 */
public record ValueSet(
        Long id,
        String code,
        String name,
        String description,
        LocalDate effectiveFrom,
        LocalDate effectiveTo,
        String requestId,
        Integer version,
        OffsetDateTime createdAt,
        OffsetDateTime updatedAt) {
}
