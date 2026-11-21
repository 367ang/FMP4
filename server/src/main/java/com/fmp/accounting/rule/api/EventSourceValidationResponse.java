package com.fmp.accounting.rule.api;

import io.swagger.v3.oas.annotations.media.Schema;

import java.util.List;

/**
 * 事件来源校验响应（P4-01BE）：冻结前完整性/安全校验明细（空 = 通过）。
 */
@Schema(description = "事件来源校验响应")
public record EventSourceValidationResponse(
        @Schema(description = "是否全部通过", example = "true")
        boolean valid,

        @Schema(description = "校验错误明细（可直接展示给配置管理员）")
        List<String> errors) {
}

