package com.fmp.accounting.posting.api;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

import java.time.LocalDate;

/**
 * 人工红冲命令请求体（P4-10；概要设计 §6.5）。
 *
 * <p>数据驱动冲销不经此端点（由冲销事件执行批调用 posting 服务，任务包 06/10）。
 */
@Schema(description = "人工红冲命令")
public record VoucherReversalRequest(
        @Schema(description = "红冲日期（红冲凭证会计日期，落取消/红冲事实发生期间）", example = "2026-11-21")
        @NotNull LocalDate reversalDate,
        @Schema(description = "操作员标识（审计留痕；后续接入会话上下文）", example = "fin-user-01")
        @NotBlank String operator,
        @Schema(description = "幂等键（审计留痕；防重由「同一原凭证仅一张有效红冲」先到先得承担）",
                example = "rev-20261121-001")
        String requestId) {
}
