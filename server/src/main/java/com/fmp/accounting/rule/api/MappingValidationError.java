package com.fmp.accounting.rule.api;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * 映射校验错误明细（P2-13）：可定位到具体映射项/目标字段/规则码。
 *
 * <p>来源缺失与重复目标列校验命中时，通过统一错误体 {@code details.errors} 返回本结构；
 * 冻结前 {@code /validate} 端点亦返回本结构（概要设计 §4.3「契约校验与业务校验」、§5.3）。
 *
 * @param itemId      映射行 ID（新增行尚未落库，为 {@code null}；映射头级错误亦为 {@code null}）
 * @param targetField 目标字段名（映射头级错误为 {@code null}）
 * @param rule        校验规则码（如 {@code SOURCE_FIELD_REQUIRED}、{@code TARGET_FIELD_DUPLICATED}）
 * @param message     面向调用方的错误描述（中文）
 */
@Schema(description = "映射校验错误明细")
public record MappingValidationError(
        @Schema(description = "映射行 ID（新增行或映射头级错误为 null）", example = "10", nullable = true) Long itemId,
        @Schema(description = "目标字段名（映射头级错误为 null）", example = "subject_code", nullable = true) String targetField,
        @Schema(description = "校验规则码", example = "SOURCE_FIELD_REQUIRED") String rule,
        @Schema(description = "错误描述", example = "取值方式 SOURCE 需要来源字段 sourceField") String message) {
}
