package com.fmp.accounting.rule.api;

import io.swagger.v3.oas.annotations.media.Schema;

import java.time.OffsetDateTime;

/**
 * 条件叶子响应。更新时需携带其中的 {@code rowVersion} 做乐观锁（概要设计 §10.1）。
 */
@Schema(description = "条件叶子")
public record FilterConditionResponse(
        @Schema(description = "主键", example = "10") Long id,
        @Schema(description = "所属条件组 ID", example = "1") Long groupId,
        @Schema(description = "字段名", example = "amount") String fieldName,
        @Schema(description = "操作符", example = "GE") String operator,
        @Schema(description = "条件值", example = "100.00", nullable = true) String value,
        @Schema(description = "显示顺序", example = "10") Integer displayOrder,
        @Schema(description = "乐观锁版本号：更新时原样携带，冲突返回 409", example = "0") Long rowVersion,
        @Schema(description = "创建时间（ISO 8601）", example = "2026-11-14T00:30:01+08:00") OffsetDateTime createdAt,
        @Schema(description = "更新时间（ISO 8601）", example = "2026-11-14T00:30:01+08:00") OffsetDateTime updatedAt) {
}
