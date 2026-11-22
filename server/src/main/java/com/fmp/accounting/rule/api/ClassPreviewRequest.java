package com.fmp.accounting.rule.api;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * 分类级样本预览命令（P4-03BE）：单分类规则取值预演（不写正式账）。
 */
@Schema(description = "分类级样本预览命令")
public record ClassPreviewRequest(
        @Schema(description = "返回行数上限（默认 20，最大 200）", example = "20", nullable = true)
        Integer maxRows) {
}

