package com.fmp.accounting.masterdata.api;

import io.swagger.v3.oas.annotations.media.Schema;

import java.time.OffsetDateTime;

/**
 * 凭证表字段行响应。更新时需携带其中的 {@code rowVersion} 做乐观锁（概要设计 §10.1）。
 */
@Schema(description = "凭证表字段行")
public record VoucherTemplateFieldResponse(
        @Schema(description = "主键", example = "1") Long id,
        @Schema(description = "所属凭证表 ID", example = "10") Long templateId,
        @Schema(description = "字段编码", example = "VALUE1") String fieldCode,
        @Schema(description = "字段名称", example = "金额") String fieldName,
        @Schema(description = "值类型：CHAR/NUMBER/DECIMAL/DATE/BOOLEAN", example = "DECIMAL") String fieldType,
        @Schema(description = "是否必输", example = "true") Boolean required,
        @Schema(description = "字段长度", example = "150", nullable = true) Integer length,
        @Schema(description = "小数位数", example = "2", nullable = true) Integer precision,
        @Schema(description = "汇总方式", example = "SUM", nullable = true) String summaryMethod,
        @Schema(description = "反冲标识", example = "false") Boolean reversalFlag,
        @Schema(description = "显示顺序", example = "10") Integer displayOrder,
        @Schema(description = "乐观锁版本号", example = "0") Long rowVersion,
        @Schema(description = "创建时间（ISO 8601）", example = "2026-11-14T00:30:01+08:00") OffsetDateTime createdAt,
        @Schema(description = "更新时间（ISO 8601）", example = "2026-11-14T00:30:01+08:00") OffsetDateTime updatedAt) {
}
