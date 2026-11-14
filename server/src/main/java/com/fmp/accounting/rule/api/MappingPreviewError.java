package com.fmp.accounting.rule.api;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * 映射定义样本预览的错误明细（P2-17）：缺失来源/值集未匹配等预览期计算问题。
 *
 * @param targetField 目标字段名（定位到具体映射行）
 * @param rule        规则码（{@code SOURCE_FIELD_MISSING} / {@code VALUE_SET_ITEM_NOT_MATCHED}）
 * @param message     面向调用方的错误描述（中文）
 */
@Schema(description = "映射定义样本预览错误明细")
public record MappingPreviewError(
        @Schema(description = "目标字段名", example = "subject_code") String targetField,
        @Schema(description = "规则码", example = "SOURCE_FIELD_MISSING") String rule,
        @Schema(description = "错误描述", example = "样本缺少来源字段：pay_amount") String message) {
}
