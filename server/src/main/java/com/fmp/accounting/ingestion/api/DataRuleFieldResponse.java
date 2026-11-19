package com.fmp.accounting.ingestion.api;

import io.swagger.v3.oas.annotations.media.Schema;

import java.time.OffsetDateTime;

/**
 * 数据规则字段行响应（P3-06）。
 */
@Schema(description = "数据规则字段行响应")
public record DataRuleFieldResponse(
        @Schema(description = "字段行主键", example = "10")
        Long id,

        @Schema(description = "所属数据规则 ID", example = "1")
        Long dataRuleId,

        @Schema(description = "目标字段编码", example = "amount")
        String targetField,

        @Schema(description = "取值方式：SOURCE_FIELD/CONSTANT/MAPPING", example = "SOURCE_FIELD")
        String sourceType,

        @Schema(description = "来源字段编码（SOURCE_FIELD 时非空）", example = "bizNo", nullable = true)
        String sourceFieldCode,

        @Schema(description = "常数值（CONSTANT 时非空）", example = "CNY", nullable = true)
        String constantValue,

        @Schema(description = "映射定义 ID（MAPPING 时非空）", example = "1", nullable = true)
        Long mappingDefId,

        @Schema(description = "金额符号：+1/-1", example = "+1")
        String symbol,

        @Schema(description = "字段级更新旗标", example = "false")
        Boolean updateFlag,

        @Schema(description = "显示顺序", example = "10")
        Integer displayOrder,

        @Schema(description = "乐观锁版本号", example = "0")
        Long rowVersion,

        @Schema(description = "创建时间（ISO 8601）", example = "2026-11-19T10:00:00+08:00")
        OffsetDateTime createdAt,

        @Schema(description = "更新时间（ISO 8601）", example = "2026-11-19T10:00:00+08:00")
        OffsetDateTime updatedAt) {
}
