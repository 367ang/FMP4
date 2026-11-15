package com.fmp.accounting.rule.domain;

import java.time.LocalDate;
import java.time.OffsetDateTime;

/**
 * 映射定义领域模型（对应表 {@code mapping_def}，属主：rule）。
 *
 * <p>映射定义是数据规则/会计规则的目标字段取值构件（概要设计 §5.1：值集 → 映射 → 数据规则）；
 * 头保存稳定业务标识，行 {@link MappingItem} 保存逐目标字段的取值方式。
 *
 * <p>{@code status} 复用 {@link ConfigStatus} 字符串值（DRAFT/FROZEN/DISABLED）；
 * 有效期统一 {@code [effectiveFrom, effectiveTo)}，空失效日表示长期有效（账务红线第 7 条）。
 */
public record MappingDef(
        Long id,
        String code,
        String name,
        String status,
        LocalDate effectiveFrom,
        LocalDate effectiveTo,
        String requestId,
        Long rowVersion,
        OffsetDateTime createdAt,
        OffsetDateTime updatedAt) {
}
