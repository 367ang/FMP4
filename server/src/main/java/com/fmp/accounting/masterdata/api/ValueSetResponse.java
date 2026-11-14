package com.fmp.accounting.masterdata.api;

import io.swagger.v3.oas.annotations.media.Schema;

import java.time.LocalDate;
import java.time.OffsetDateTime;

/**
 * 值集响应。更新时需携带其中的 {@code version} 做乐观锁（概要设计 §10.1）。
 */
@Schema(description = "值集")
public record ValueSetResponse(
        @Schema(description = "主键", example = "1") Long id,
        @Schema(description = "值集编码", example = "PAY_DIRECTION") String code,
        @Schema(description = "值集名称", example = "收付方向") String name,
        @Schema(description = "描述", nullable = true) String description,
        @Schema(description = "定义类型：FREE/SIMILAR/STRUCTURED", example = "FREE") String definitionType,
        @Schema(description = "生效日期（含当日）", example = "2026-01-01", nullable = true) LocalDate effectiveFrom,
        @Schema(description = "失效日期（不含当日，空表示长期有效）", example = "2027-01-01", nullable = true) LocalDate effectiveTo,
        @Schema(description = "乐观锁版本号：更新时原样携带，冲突返回 409", example = "0") Integer version,
        @Schema(description = "创建时间（ISO 8601）", example = "2026-11-14T00:30:01+08:00") OffsetDateTime createdAt,
        @Schema(description = "更新时间（ISO 8601）", example = "2026-11-14T00:30:01+08:00") OffsetDateTime updatedAt) {
}
