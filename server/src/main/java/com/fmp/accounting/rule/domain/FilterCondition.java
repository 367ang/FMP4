package com.fmp.accounting.rule.domain;

import java.time.OffsetDateTime;

/**
 * 条件叶子领域模型（对应表 {@code filter_condition}，属主：rule）。
 *
 * <p>{@code operator} 为类型化操作符：EQ/NE/GT/GE/LT/LE/BETWEEN/IN/LIKE/CONTAINS/IS_NULL/NOT_NULL；
 * {@code value} 本期只存不解释（解释归 P2-11）：BETWEEN 存两值以半角逗号分隔、IN 存逗号分隔多值、
 * IS_NULL/NOT_NULL 时为空（账务红线第 7 条：空值只由 IS_NULL/NOT_NULL 显式处理）。
 *
 * <p>{@code fieldName} 须通过 {@link FilterFieldMeta} 元数据白名单校验（概要设计 §4.3，不手输列名）。
 */
public record FilterCondition(
        Long id,
        Long groupId,
        String fieldName,
        String operator,
        String value,
        Integer displayOrder,
        Long rowVersion,
        OffsetDateTime createdAt,
        OffsetDateTime updatedAt) {
}
