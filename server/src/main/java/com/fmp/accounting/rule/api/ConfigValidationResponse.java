package com.fmp.accounting.rule.api;

import io.swagger.v3.oas.annotations.media.Schema;

import java.util.List;

/**
 * 冻结前完整性校验结果（P2-16）。
 *
 * <p>{@code POST /api/v1/releases/validate} 只校验不落库：
 * {@code valid=false} 时 {@code errors} 返回命中的校验错误明细（概设 §5.3 冻结前完整性校验）。
 */
@Schema(description = "冻结前完整性校验结果")
public record ConfigValidationResponse(
        @Schema(description = "是否通过校验", example = "false") boolean valid,
        @Schema(description = "命中的校验错误明细（通过时为空数组）") List<ConfigValidationError> errors) {

    public static ConfigValidationResponse of(List<ConfigValidationError> errors) {
        return new ConfigValidationResponse(errors.isEmpty(), errors);
    }
}
