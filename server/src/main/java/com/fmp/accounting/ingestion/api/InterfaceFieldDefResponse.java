package com.fmp.accounting.ingestion.api;

import io.swagger.v3.oas.annotations.media.Schema;

import java.time.OffsetDateTime;

/**
 * 接口字段行响应。更新时需携带其中的 {@code rowVersion} 做乐观锁（概要设计 §10.1）。
 */
@Schema(description = "接口字段行")
public record InterfaceFieldDefResponse(
        @Schema(description = "主键", example = "1") Long id,
        @Schema(description = "所属接口 ID", example = "10") Long interfaceId,
        @Schema(description = "字段编码", example = "bizNo") String fieldCode,
        @Schema(description = "字段名称", example = "业务单号") String fieldName,
        @Schema(description = "头/行范围：HEADER/LINE", example = "LINE") String scope,
        @Schema(description = "值类型：CHAR/NUMBER/DECIMAL/DATE/BOOLEAN", example = "CHAR") String fieldType,
        @Schema(description = "是否必输", example = "true") Boolean required,
        @Schema(description = "字段长度", example = "64", nullable = true) Integer length,
        @Schema(description = "小数位数", example = "2", nullable = true) Integer precision,
        @Schema(description = "枚举值集编码", example = "PAY_DIRECTION", nullable = true) String valueSetCode,
        @Schema(description = "是否参与业务唯一键", example = "true") Boolean uniqueKeyFlag,
        @Schema(description = "业务唯一键序号", example = "1", nullable = true) Integer uniqueKeyOrder,
        @Schema(description = "显示顺序", example = "10") Integer displayOrder,
        @Schema(description = "乐观锁版本号", example = "0") Long rowVersion,
        @Schema(description = "创建时间（ISO 8601）", example = "2026-11-18T00:30:01+08:00") OffsetDateTime createdAt,
        @Schema(description = "更新时间（ISO 8601）", example = "2026-11-18T00:30:01+08:00") OffsetDateTime updatedAt) {
}
