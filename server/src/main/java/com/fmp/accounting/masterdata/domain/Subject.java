package com.fmp.accounting.masterdata.domain;

import java.time.LocalDate;
import java.time.OffsetDateTime;

/**
 * 科目领域模型（对应表 {@code subject}，属主：masterdata）。
 *
 * <p>三级树由 {@code parentId} 表达（NULL 为一级）；编码/属性/级别/余额方向不可改（概要设计 §7.3）。
 * 有效期统一 {@code [effectiveFrom, effectiveTo)}，空失效日表示长期有效（账务红线第 7 条）。
 */
public record Subject(
        Long id,
        Long parentId,
        String code,
        String name,
        String nameEn,
        Integer level,
        String attribute,
        String balanceDirection,
        String currency,
        String status,
        LocalDate effectiveFrom,
        LocalDate effectiveTo,
        String remark,
        String requestId,
        Long rowVersion,
        OffsetDateTime createdAt,
        OffsetDateTime updatedAt) {
}
