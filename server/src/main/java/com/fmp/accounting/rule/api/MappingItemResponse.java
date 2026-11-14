package com.fmp.accounting.rule.api;

import io.swagger.v3.oas.annotations.media.Schema;

import java.time.OffsetDateTime;

/**
 * 映射行响应。更新时需携带其中的 {@code rowVersion} 做乐观锁（概要设计 §10.1）。
 */
@Schema(description = "映射行")
public record MappingItemResponse(
        @Schema(description = "主键", example = "10") Long id,
        @Schema(description = "所属映射定义 ID", example = "1") Long mappingId,
        @Schema(description = "目标字段名", example = "subject_code") String targetField,
        @Schema(description = "取值方式：SOURCE/CONSTANT/VALUESET/CONCAT", example = "SOURCE") String valueMethod,
        @Schema(description = "来源字段名", example = "pay_amount", nullable = true) String sourceField,
        @Schema(description = "常数值", example = "CNY", nullable = true) String constantValue,
        @Schema(description = "值集 ID（引用 value_set(id)）", example = "1", nullable = true) Long valueSetId,
        @Schema(description = "符号（预留）", example = "+", nullable = true) String symbol,
        @Schema(description = "拼接顺序", example = "1", nullable = true) Integer concatOrder,
        @Schema(description = "显示顺序", example = "10") Integer displayOrder,
        @Schema(description = "乐观锁版本号：更新时原样携带，冲突返回 409", example = "0") Long rowVersion,
        @Schema(description = "创建时间（ISO 8601）", example = "2026-11-14T00:30:01+08:00") OffsetDateTime createdAt,
        @Schema(description = "更新时间（ISO 8601）", example = "2026-11-14T00:30:01+08:00") OffsetDateTime updatedAt) {
}
