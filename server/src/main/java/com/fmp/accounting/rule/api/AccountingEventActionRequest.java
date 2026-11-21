package com.fmp.accounting.rule.api;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * 会计事件冻结/解冻命令（P4-02BE）：{@code operator} 为空时按 {@code system} 处理。
 */
@Schema(description = "会计事件冻结/解冻命令")
public record AccountingEventActionRequest(
        @Schema(description = "操作人（当前登录用户，为空时按 system）", example = "zhangsan", nullable = true)
        String operator) {
}

