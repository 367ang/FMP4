package com.fmp.accounting.reporting.api;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * 科目明细账分录行（工单 05）：某三级科目某月**有效凭证**（{@code effective_status = EFFECTIVE}）的
 * 分录行，按会计日期、凭证号、行号排序。
 *
 * <p>摘要优先取凭证头摘要，凭证头为空时回退分录 {@code attrs} 的 {@code SUMMARY}；
 * 金额为分录原始金额（红冲行允许为负），一律十进制字符串。
 */
@Schema(description = "科目明细账分录行")
public record SubjectLedgerEntryRow(
        @Schema(description = "会计日期 yyyy-MM-dd", example = "2026-01-15") String accountingDate,
        @Schema(description = "凭证号", example = "SYS-202601-000001") String voucherNo,
        @Schema(description = "摘要（凭证头摘要，缺省回退分录 attrs 的 SUMMARY）", example = "销售收款") String summary,
        @Schema(description = "方向：DEBIT 借 / CREDIT 贷", example = "DEBIT") String direction,
        @Schema(description = "金额（十进制字符串，红冲行为负）", example = "500.00") String amount,
        @Schema(description = "币种", example = "CNY") String currency,
        @Schema(description = "凭证 ID（穿透到凭证明细抽屉）", example = "33") Long voucherId) {
}
