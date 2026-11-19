package com.fmp.accounting.ingestion.api;

import io.swagger.v3.oas.annotations.media.Schema;

import java.util.List;
import java.util.Map;

/**
 * 数据规则校验预览响应（P3-06）：只校验不落库，返回 valid 与完整错误明细
 * （结构与发布前校验 {@code details.errors} 一致：targetField/rule/message）。
 */
@Schema(description = "数据规则校验预览响应")
public record DataRuleValidateResponse(
        @Schema(description = "是否通过校验", example = "false")
        boolean valid,

        @Schema(description = "命中的校验错误明细（通过时为空数组）")
        List<Map<String, String>> errors) {
}
