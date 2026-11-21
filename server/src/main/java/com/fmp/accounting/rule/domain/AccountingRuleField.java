package com.fmp.accounting.rule.domain;

import java.time.OffsetDateTime;

/**
 * 分录取值行（对应表 {@code accounting_rule_field}，属主：rule；P4-03BE）。
 *
 * <p>凭证表字段 × 取值段：{@code valueMethod} 三值——SOURCE_FIELD（来源视图列）、
 * MAPPING（映射定义，targetField 约定与凭证字段编码对应）、CONSTANT（常数，执行期按凭证
 * 字段类型解析）；同一凭证字段多行按 {@code concatOrder} 升序拼接（字符型摘要等）；
 * 数值/金额字段可配 {@code symbol}=-1 取相反数（红冲场景，反冲标识由凭证表字段承载）。
 */
public record AccountingRuleField(
        Long id,
        Long accountingRuleId,
        String voucherFieldCode,
        String valueMethod,
        String sourceField,
        Long mappingDefId,
        String constantValue,
        String symbol,
        Integer concatOrder,
        Long rowVersion,
        OffsetDateTime createdAt,
        OffsetDateTime updatedAt) {

    /** 取值方式：来源视图列 */
    public static final String METHOD_SOURCE_FIELD = "SOURCE_FIELD";

    /** 取值方式：映射定义 */
    public static final String METHOD_MAPPING = "MAPPING";

    /** 取值方式：常数 */
    public static final String METHOD_CONSTANT = "CONSTANT";
}
