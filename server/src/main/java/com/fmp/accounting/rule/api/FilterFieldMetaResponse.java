package com.fmp.accounting.rule.api;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * 字段名元数据响应（白名单，供前端元数据选择，概要设计 §4.3）。
 */
@Schema(description = "字段名元数据（白名单）")
public record FilterFieldMetaResponse(
        @Schema(description = "主键", example = "1") Long id,
        @Schema(description = "字段名", example = "amount") String fieldName,
        @Schema(description = "值类型：CHAR/NUMBER/DECIMAL/DATE/BOOLEAN", example = "DECIMAL") String fieldType,
        @Schema(description = "字段说明", example = "金额（本位币）", nullable = true) String description) {
}
