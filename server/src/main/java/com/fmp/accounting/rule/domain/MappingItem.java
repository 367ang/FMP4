package com.fmp.accounting.rule.domain;

import java.time.OffsetDateTime;

/**
 * 映射行领域模型（对应表 {@code mapping_item}，属主：rule）。
 *
 * <p>逐目标字段描述取值方式（概要设计 §4.3 映射表格行编辑）：
 * {@code valueMethod} 四值——SOURCE（来源字段）/ CONSTANT（常数）/ VALUESET（值集映射）/ CONCAT（拼接）；
 * {@code sourceField} 为 SOURCE/CONCAT 时使用，{@code constantValue} 为 CONSTANT 时使用，
 * {@code valueSetId} 为 VALUESET 时引用 {@code value_set(id)}，{@code concatOrder} 为 CONCAT 时使用；
 * {@code symbol}（如 +/×/拼接符）为预留列，本期只存不解释。
 *
 * <p>{@code targetField} 在同一映射内唯一（数据库唯一索引兜底）；
 * 字段名通过元数据选择，不手输列名（概要设计 §4.3）。
 */
public record MappingItem(
        Long id,
        Long mappingId,
        String targetField,
        String valueMethod,
        String sourceField,
        String constantValue,
        Long valueSetId,
        String symbol,
        Integer concatOrder,
        Integer displayOrder,
        Long rowVersion,
        OffsetDateTime createdAt,
        OffsetDateTime updatedAt) {
}
