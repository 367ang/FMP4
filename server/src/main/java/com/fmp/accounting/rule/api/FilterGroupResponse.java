package com.fmp.accounting.rule.api;

import io.swagger.v3.oas.annotations.media.Schema;

import java.time.LocalDate;
import java.time.OffsetDateTime;

/**
 * 条件组响应。更新时需携带其中的 {@code rowVersion} 做乐观锁（概要设计 §10.1）。
 */
@Schema(description = "条件组")
public record FilterGroupResponse(
        @Schema(description = "主键", example = "1") Long id,
        @Schema(description = "条件组编码", example = "PAY_ORDER_FILTER") String code,
        @Schema(description = "条件组名称", example = "付款单筛选") String name,
        @Schema(description = "组内子项间逻辑：AND/OR", example = "AND") String logic,
        @Schema(description = "父条件组 ID（空表示顶层）", example = "1", nullable = true) Long parentGroupId,
        @Schema(description = "配置状态：DRAFT/FROZEN/DISABLED", example = "DRAFT") String status,
        @Schema(description = "生效日期（含当日）", example = "2026-01-01") LocalDate effectiveFrom,
        @Schema(description = "失效日期（不含当日，空表示长期有效）", example = "2027-01-01", nullable = true) LocalDate effectiveTo,
        @Schema(description = "乐观锁版本号：更新时原样携带，冲突返回 409", example = "0") Long rowVersion,
        @Schema(description = "创建时间（ISO 8601）", example = "2026-11-14T00:30:01+08:00") OffsetDateTime createdAt,
        @Schema(description = "更新时间（ISO 8601）", example = "2026-11-14T00:30:01+08:00") OffsetDateTime updatedAt) {
}
