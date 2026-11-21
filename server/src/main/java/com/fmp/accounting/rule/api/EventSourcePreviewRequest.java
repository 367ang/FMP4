package com.fmp.accounting.rule.api;

import io.swagger.v3.oas.annotations.media.Schema;

import java.util.List;

/**
 * 事件来源样本预览命令（P4-01BE）：模式二受限 SQL 的绑定变量按占位符顺序传值
 * （外部参数仅绑定变量，概要设计 §5.4-3）；预览在只读事务执行，不写正式账。
 */
@Schema(description = "事件来源样本预览命令")
public record EventSourcePreviewRequest(
        @Schema(description = "绑定变量值（按 SQL 占位符顺序；空 = 无参）", nullable = true)
        List<String> params,

        @Schema(description = "返回行数上限（默认 20，最大 200）", example = "20", nullable = true)
        Integer maxRows) {
}

