package com.fmp.accounting.reporting.api;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * 关账检查逐类计数（工单 14）：total = 本类扫描的候选对象数；exception = 命中阻断异常数；
 * advisory = 提示项命中数（提示项不计入异常、不阻断通过）；passed = total − exception − advisory。
 */
@Schema(description = "关账检查逐类计数")
public record PeriodCloseCheckSummaryResponse(
        @Schema(description = "检查类型", example = "UNREVIEWED_VOUCHERS") String checkType,
        @Schema(description = "本类扫描的候选对象数", example = "12") Long total,
        @Schema(description = "通过（无异常无提示）对象数", example = "11") Long passed,
        @Schema(description = "命中阻断异常数", example = "1") Long exception,
        @Schema(description = "提示项命中数（不计入异常、不阻断通过）", example = "0") Long advisory) {
}
