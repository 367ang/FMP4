package com.fmp.accounting.rule.api;

import io.swagger.v3.oas.annotations.media.Schema;

import java.util.List;

/**
 * 会计事件校验响应（P4-02BE）：冻结前完整性校验明细（空 = 通过）。
 */
@Schema(description = "会计事件校验响应")
public record AccountingEventValidationResponse(
        @Schema(description = "是否全部通过", example = "true")
        boolean valid,

        @Schema(description = "校验错误明细（可直接展示给配置管理员）")
        List<String> errors) {
}

