package com.fmp.accounting.accounting.api;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

import java.time.LocalDate;

/**
 * 回滚命令请求（P4-09；概要设计 §6.4）：回滚类型为命令参数（操作员显式二选一），
 * 条件必含会计事件 + 会计日期范围（可选 bizNo 精确过滤）；异步批次执行（202 + batchId）。
 *
 * <p>不引入「仅限本人创建的账务才可回滚」限制（grilling 决议 D12/D16/D20、D-R9）。
 */
@Schema(description = "回滚命令（异步批次，202 + batchId）")
public record RollbackRequest(
        @Schema(description = "回滚类型：ERROR（错误回滚）/ FINANCIAL（财务回滚）", example = "FINANCIAL")
        @NotBlank String rollbackType,
        @Schema(description = "会计事件（目标记录与凭证的关联事件）", example = "1")
        @NotNull Long eventId,
        @Schema(description = "会计日期范围起（含）", example = "2026-11-01")
        @NotNull LocalDate accountingDateFrom,
        @Schema(description = "会计日期范围止（含）", example = "2026-11-30")
        @NotNull LocalDate accountingDateTo,
        @Schema(description = "业务单号（可选，精确过滤）", example = "PAY-GOLD-0001")
        String bizNo,
        @Schema(description = "幂等键（重复请求返回原批次）", example = "rb-20261201-001")
        @NotNull String requestId,
        @Schema(description = "操作员", example = "fin-user-01")
        @NotNull String operator) {
}
