package com.fmp.accounting.rule.api;

import io.swagger.v3.oas.annotations.media.Schema;

import java.util.List;
import java.util.Map;

/**
 * 事件级分类/分录样本预览命令（P4-03BE）：模拟执行场景分类命中与取值（不写正式账）；
 * 样本行缺省从事件来源基准视图取样，亦可显式传入（行值为字符串）。
 */
@Schema(description = "事件级样本预览命令")
public record EventClassPreviewRequest(
        @Schema(description = "样本行（可选；缺省从基准视图取样）", nullable = true)
        List<Map<String, String>> sampleRows) {
}

