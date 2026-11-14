package com.fmp.accounting.rule.api;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * 冻结前完整性校验错误明细（P2-16）：可定位到具体规则路径、字段与规则码。
 *
 * <p>{@code path} 形如 {@code filter_condition[3].fieldName} 或 {@code mapping_item[2].targetField}；
 * 配置头级错误为 {@code filter_group} / {@code mapping_def} 或其字段路径（如 {@code mapping_def.status}）。
 *
 * @param path    错误定位路径（条件/映射行下标按树遍历顺序、映射行显示顺序从 0 起）
 * @param rule    校验规则码（{@code RULE_VALIDATE_*}）
 * @param message 面向调用方的错误描述（中文）
 */
@Schema(description = "冻结前完整性校验错误明细")
public record ConfigValidationError(
        @Schema(description = "错误定位路径（如 filter_condition[3].fieldName / mapping_item[2].targetField）",
                example = "filter_condition[3].fieldName")
        String path,
        @Schema(description = "校验规则码（RULE_VALIDATE_*）", example = "RULE_VALIDATE_FIELD_NOT_ALLOWED")
        String rule,
        @Schema(description = "错误描述", example = "字段名不在元数据白名单内：not_allowed_field")
        String message) {
}
