package com.fmp.accounting.rule.api;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * 事件来源冻结/解冻命令（P4-01BE）：{@code operator} 为空时按 {@code system} 处理。
 */
@Schema(description = "事件来源冻结/解冻命令")
public record EventSourceActionRequest(
        @Schema(description = "操作人（当前登录用户，为空时按 system）", example = "zhangsan", nullable = true)
        String operator) {
}

