package com.fmp.accounting.reporting.api;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * 科目余额表行（工单 03）：行 = 报表层级科目 × 会计期间 × 币种。
 *
 * <p>展示口径（概要设计 §9.1）：期初/期末余额以「方向（DEBIT/CREDIT/ZERO）+ 绝对金额」展示，
 * 借/贷方发生额为投影表原始发生合计（红冲负数行按负值参与合计）；金额一律十进制字符串
 * （{@code BigDecimal.toPlainString}），不使用浮点。
 */
@Schema(description = "科目余额表行")
public record SubjectBalanceRow(
        @Schema(description = "科目 ID", example = "101") Long subjectId,
        @Schema(description = "科目编码", example = "1002.01") String subjectCode,
        @Schema(description = "科目名称", example = "银行存款—工行") String subjectName,
        @Schema(description = "科目级别（本行报表层级）", example = "3") Integer level,
        @Schema(description = "所属一级科目编码（一级行为自身）", example = "1002") String rootCode,
        @Schema(description = "所属一级科目名称", example = "银行存款") String rootName,
        @Schema(description = "直接上级科目编码（一级行为空）", nullable = true, example = "1002.01") String parentCode,
        @Schema(description = "直接上级科目名称", nullable = true, example = "银行存款—工行") String parentName,
        @Schema(description = "币种（按币种分行，一期不折算）", example = "CNY") String currency,
        @Schema(description = "会计期间：日维度 yyyy-MM-dd、月维度 yyyy-MM", example = "2026-01") String period,
        @Schema(description = "期初余额方向：DEBIT 借 / CREDIT 贷 / ZERO 平", example = "DEBIT") String openingDirection,
        @Schema(description = "期初余额（绝对金额，十进制字符串）", example = "1000.00") String openingAmount,
        @Schema(description = "借方发生额合计（红冲负数行为负，十进制字符串）", example = "500.00") String debitAmount,
        @Schema(description = "贷方发生额合计（十进制字符串）", example = "0.00") String creditAmount,
        @Schema(description = "期末余额方向：DEBIT 借 / CREDIT 贷 / ZERO 平", example = "DEBIT") String closingDirection,
        @Schema(description = "期末余额（绝对金额，十进制字符串）", example = "1500.00") String closingAmount) {
}
