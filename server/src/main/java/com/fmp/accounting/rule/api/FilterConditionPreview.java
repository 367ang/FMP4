package com.fmp.accounting.rule.api;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * 条件组样本预览的逐条件结果（P2-17）。
 *
 * @param path      命中路径描述（形如 {@code condition[field=amount][GE] 命中}）
 * @param fieldName 字段名
 * @param operator  操作符
 * @param value     条件值（IS_NULL/NOT_NULL 时为 {@code null}）
 * @param hit       该条件是否命中
 */
@Schema(description = "条件组样本预览的逐条件结果")
public record FilterConditionPreview(
        @Schema(description = "命中路径描述（如 condition[field=amount][GE] 命中）", example = "condition[field=amount][GE] 命中")
        String path,
        @Schema(description = "字段名", example = "amount") String fieldName,
        @Schema(description = "操作符", example = "GE") String operator,
        @Schema(description = "条件值（IS_NULL/NOT_NULL 时为 null）", example = "100.00", nullable = true) String value,
        @Schema(description = "该条件是否命中", example = "true") boolean hit) {
}
