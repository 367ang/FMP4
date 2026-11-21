package com.fmp.accounting.posting.domain;

import java.math.BigDecimal;
import java.time.OffsetDateTime;

/**
 * 分录行领域模型（对应表 {@code entry_line}，属主：posting；概要设计 §7.5）。
 *
 * <p>金额一律 {@link BigDecimal}（红线 1）；{@code attrs} 为凭证表动态字段的 JSON 字符串
 * （键 = field_code，值一律字符串化：NUMBER/DECIMAL 十进制字符串、DATE yyyy-MM-dd、CHAR/BOOLEAN 文本），
 * 以 {@code attrs::jsonb} 落库。
 */
public record EntryLine(
        Long id,
        Long voucherId,
        Integer lineNo,
        Long subjectId,
        String subjectCode,
        String subjectName,
        Direction direction,
        BigDecimal amount,
        String currency,
        Long targetRecordId,
        Long ruleReleaseId,
        String attrs,
        OffsetDateTime createdAt) {
}
