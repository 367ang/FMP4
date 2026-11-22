package com.fmp.accounting.rule.api;

import io.swagger.v3.oas.annotations.media.Schema;

import java.time.OffsetDateTime;

/**
 * 分录取值行响应（P4-03BE）：对应 {@code accounting_rule_field} 一行。
 */
@Schema(description = "分录取值行")
public record AccountingRuleFieldResponse(
        @Schema(description = "主键", example = "1")
        Long id,

        @Schema(description = "所属规则 ID", example = "1")
        Long accountingRuleId,

        @Schema(description = "凭证表字段编码", example = "VALUE1")
        String voucherFieldCode,

        @Schema(description = "取值方式：SOURCE_FIELD/MAPPING/CONSTANT", example = "SOURCE_FIELD")
        String valueMethod,

        @Schema(description = "来源视图列", example = "biz_no", nullable = true)
        String sourceField,

        @Schema(description = "映射定义 ID", example = "1", nullable = true)
        Long mappingDefId,

        @Schema(description = "常数值", nullable = true)
        String constantValue,

        @Schema(description = "符号", example = "+1")
        String symbol,

        @Schema(description = "拼接顺序", example = "0")
        Integer concatOrder,

        @Schema(description = "乐观锁版本号", example = "0")
        Long rowVersion,

        @Schema(description = "创建时间（ISO 8601）")
        OffsetDateTime createdAt,

        @Schema(description = "更新时间（ISO 8601）")
        OffsetDateTime updatedAt) {
}

