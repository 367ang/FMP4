package com.fmp.accounting.masterdata.domain;

import java.time.LocalDate;
import java.time.OffsetDateTime;

/**
 * 值集值项领域模型（对应表 {@code value_set_item}，属主：masterdata）。
 *
 * <p>同值集内 {@code itemCode} 唯一（数据库唯一索引 {@code uk_value_set_item_code} 兜底）；
 * 有效期统一 {@code [effectiveFrom, effectiveTo)}，空失效日表示长期有效（账务红线第 7 条）。
 */
public record ValueSetItem(
        Long id,
        Long valueSetId,
        String itemCode,
        String itemLabel,
        Integer displayOrder,
        Boolean enabled,
        LocalDate effectiveFrom,
        LocalDate effectiveTo,
        Integer version,
        OffsetDateTime createdAt,
        OffsetDateTime updatedAt) {
}
