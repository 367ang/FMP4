package com.fmp.accounting.rule.api;

import io.swagger.v3.oas.annotations.media.Schema;

import java.util.List;
import java.util.Map;

/**
 * 事件级样本预览响应（P4-03BE）：逐行分类命中与凭证草稿值（命中 0/多分类在 errors 明细标注，
 * 概要设计 §5.3 零命中/多命中执行时记失败不取第一条）。
 */
@Schema(description = "事件级样本预览响应")
public record EventClassPreviewResponse(
        @Schema(description = "样本行数", example = "10")
        int totalRows,

        @Schema(description = "逐行预览")
        List<RowPreview> rows) {

    @Schema(description = "单行预览")
    public record RowPreview(
            @Schema(description = "行标识（基准表主键或序号）", example = "1")
            String rowKey,

            @Schema(description = "凭证草稿值（fieldCode → 字符串值；命中分类全部规则拼接结果）")
            Map<String, String> voucher,

            @Schema(description = "错误明细（零命中/多命中/取值/映射错误，执行时同口径记失败）")
            List<String> errors) {
    }
}

