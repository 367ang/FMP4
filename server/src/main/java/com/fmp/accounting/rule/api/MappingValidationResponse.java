package com.fmp.accounting.rule.api;

import io.swagger.v3.oas.annotations.media.Schema;

import java.util.List;

/**
 * 映射校验结果（P2-13，为 P2-16 冻结前完整性校验预留）。
 *
 * <p>{@code POST /api/v1/mappings/{id}/validate} 只校验不落库：
 * {@code valid=false} 时 {@code errors} 返回命中的校验错误明细。
 */
@Schema(description = "映射校验结果")
public record MappingValidationResponse(
        @Schema(description = "是否通过校验", example = "false") boolean valid,
        @Schema(description = "命中的校验错误明细（通过时为空数组）") List<MappingValidationError> errors) {

    public static MappingValidationResponse of(List<MappingValidationError> errors) {
        return new MappingValidationResponse(errors.isEmpty(), errors);
    }
}
