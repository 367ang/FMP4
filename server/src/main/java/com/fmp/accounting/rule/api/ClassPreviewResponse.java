package com.fmp.accounting.rule.api;

import io.swagger.v3.oas.annotations.media.Schema;

import java.util.List;
import java.util.Map;

/**
 * 分类级样本预览响应（P4-03BE）：逐规则凭证草稿值与错误明细。
 */
@Schema(description = "分类级样本预览响应")
public record ClassPreviewResponse(
        @Schema(description = "样本列名")
        List<String> columns,

        @Schema(description = "样本行数", example = "10")
        int sampleCount,

        @Schema(description = "凭证草稿值（逐规则一行分录）")
        List<Map<String, String>> vouchers,

        @Schema(description = "错误明细")
        List<String> errors) {
}

