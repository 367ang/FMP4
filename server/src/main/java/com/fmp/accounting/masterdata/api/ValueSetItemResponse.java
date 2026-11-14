package com.fmp.accounting.masterdata.api;

import io.swagger.v3.oas.annotations.media.Schema;

import java.time.LocalDate;
import java.time.OffsetDateTime;

/**
 * 值项响应。
 */
@Schema(description = "值集值项")
public record ValueSetItemResponse(
        @Schema(description = "主键", example = "1") Long id,
        @Schema(description = "所属值集 ID", example = "10") Long valueSetId,
        @Schema(description = "值项编码", example = "PAY") String itemCode,
        @Schema(description = "值项显示名", example = "支付") String itemLabel,
        @Schema(description = "显示顺序", example = "10") Integer displayOrder,
        @Schema(description = "是否显示/启用", example = "true") Boolean enabled,
        @Schema(description = "生效日期（含当日）", example = "2026-01-01", nullable = true) LocalDate effectiveFrom,
        @Schema(description = "失效日期（不含当日，空表示长期有效）", example = "2027-01-01", nullable = true) LocalDate effectiveTo,
        @Schema(description = "乐观锁版本号", example = "0") Integer version,
        @Schema(description = "创建时间（ISO 8601）", example = "2026-11-14T00:30:01+08:00") OffsetDateTime createdAt,
        @Schema(description = "更新时间（ISO 8601）", example = "2026-11-14T00:30:01+08:00") OffsetDateTime updatedAt) {
}
