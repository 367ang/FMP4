package com.fmp.accounting.rule.api;

import io.swagger.v3.oas.annotations.media.Schema;

import java.util.List;

/**
 * 事件来源样本预览响应（P4-01BE）：列名 + 行数据（值统一十进制/ISO 文本字符串，红线第 1 条）；
 * truncated 表示返回行数达到上限可能截断。
 */
@Schema(description = "事件来源样本预览响应")
public record EventSourcePreviewResponse(
        @Schema(description = "列名（模式二冻结前校验据此判断基准表主键列）")
        List<String> columns,

        @Schema(description = "样本行（每行为列对应的字符串值）")
        List<List<String>> rows,

        @Schema(description = "返回行数达到上限，可能截断", example = "false")
        boolean truncated) {
}

