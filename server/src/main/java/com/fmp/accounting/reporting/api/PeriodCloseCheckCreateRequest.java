package com.fmp.accounting.reporting.api;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/**
 * 关账检查创建命令（工单 14，ADR-0007）：异步批次（202 + batchId）。
 *
 * <p>{@code period} 为检查期间（yyyy-MM 自然月）；{@code requestId} 可选幂等键——
 * 重复提交返回原运行（202 原样返回既有运行，与执行批创建同款；不传则允许多次检查，
 * 每次产生新运行与新快照）；{@code createdBy} 为发起人。
 */
@Schema(description = "关账检查创建命令（异步，202 + batchId）")
public record PeriodCloseCheckCreateRequest(
        @Schema(description = "检查期间（yyyy-MM 自然月）", example = "2099-01")
        @NotBlank
        @Pattern(regexp = "\\d{4}-(0[1-9]|1[0-2])", message = "period 须为 yyyy-MM 格式的合法自然月")
        String period,
        @Schema(description = "幂等键（可选；重复提交返回原运行）", example = "close-check-209901-001")
        @Size(max = 64)
        String requestId,
        @Schema(description = "发起人", example = "fin-lead-01")
        @NotBlank
        String createdBy) {
}
