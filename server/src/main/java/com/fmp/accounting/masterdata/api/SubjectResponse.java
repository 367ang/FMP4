package com.fmp.accounting.masterdata.api;

import io.swagger.v3.oas.annotations.media.Schema;

import java.time.LocalDate;
import java.time.OffsetDateTime;

/**
 * 科目平铺响应（GET /api/v1/subjects 列表项）。
 */
@Schema(description = "科目（平铺）")
public record SubjectResponse(
        @Schema(description = "主键", example = "1") Long id,
        @Schema(description = "上级科目 ID，NULL 表示一级科目", example = "1", nullable = true) Long parentId,
        @Schema(description = "科目编码", example = "1001") String code,
        @Schema(description = "科目名称", example = "库存现金") String name,
        @Schema(description = "英文名称", nullable = true) String nameEn,
        @Schema(description = "科目级别：1/2/3", example = "1") Integer level,
        @Schema(description = "六类科目属性编码（会计科目属性值集）", example = "ASSET") String attribute,
        @Schema(description = "余额方向：DEBIT/CREDIT", example = "DEBIT") String balanceDirection,
        @Schema(description = "币种（币种值集）", example = "CNY") String currency,
        @Schema(description = "配置状态：DRAFT/FROZEN/DISABLED", example = "DRAFT") String status,
        @Schema(description = "生效日期（含当日）", example = "2026-01-01") LocalDate effectiveFrom,
        @Schema(description = "失效日期（不含当日，空表示长期有效）", example = "2027-01-01", nullable = true) LocalDate effectiveTo,
        @Schema(description = "说明", nullable = true) String remark,
        @Schema(description = "乐观锁版本号", example = "0") Long rowVersion,
        @Schema(description = "创建时间（ISO 8601）", example = "2026-11-14T00:30:01+08:00") OffsetDateTime createdAt,
        @Schema(description = "更新时间（ISO 8601）", example = "2026-11-14T00:30:01+08:00") OffsetDateTime updatedAt) {
}
