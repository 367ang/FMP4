package com.fmp.accounting.reporting.api;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * 关账检查逐项结果（工单 14）：六类检查逐项——状态/计数/命中摘要。
 * status：PENDING 待执行 / RUNNING 执行中 / PASSED 通过（含仅提示项命中）/ EXCEPTION 存在阻断异常。
 */
@Schema(description = "关账检查逐项结果")
public record PeriodCloseCheckItemResponse(
        @Schema(description = "检查类型", example = "UNREVIEWED_VOUCHERS") String checkType,
        @Schema(description = "批次项键（= check_type）", example = "UNREVIEWED_VOUCHERS") String itemKey,
        @Schema(description = "逐项状态：PENDING/RUNNING/PASSED/EXCEPTION", example = "EXCEPTION") String status,
        @Schema(description = "命中摘要或提示项说明（阻断异常红色、提示项中性灰渲染）",
                nullable = true,
                example = "命中未复核手工凭证：#12 MAN-209901-000001（手工凭证）；…（异常清单仅列前 5 条）")
        String resultMessage,
        @Schema(description = "本类扫描的候选对象数", example = "12") Long total,
        @Schema(description = "通过（无异常无提示）对象数", example = "11") Long passed,
        @Schema(description = "命中阻断异常数", example = "1") Long exception,
        @Schema(description = "提示项命中数（提示项命中时 status 仍为 PASSED）", example = "0") Long advisory) {
}
