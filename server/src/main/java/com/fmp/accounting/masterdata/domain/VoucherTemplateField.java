package com.fmp.accounting.masterdata.domain;

import java.time.OffsetDateTime;

/**
 * 凭证表字段行领域模型（对应表 {@code voucher_template_field}，属主：masterdata）。
 *
 * <p>{@code fieldType} 五值：CHAR/NUMBER/DECIMAL/DATE/BOOLEAN（数据库 CHECK 与 service 校验共同兜底）；
 * {@code precision} 仅 DECIMAL 有意义；{@code summaryMethod} 如 SUM/NONE；
 * {@code reversalFlag} 为反冲标识（逆向账取相反数，PRD §4.1）。
 */
public record VoucherTemplateField(
        Long id,
        Long templateId,
        String fieldCode,
        String fieldName,
        String fieldType,
        Boolean required,
        Integer length,
        Integer precision,
        String summaryMethod,
        Boolean reversalFlag,
        Integer displayOrder,
        Long rowVersion,
        OffsetDateTime createdAt,
        OffsetDateTime updatedAt) {
}
