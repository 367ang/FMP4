package com.fmp.accounting.reporting.api;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * 科目明细账行（工单 05，概要设计 §9.1）：行 = 三级科目 × 会计月 × 币种（三级科目为最小维度，
 * 所属一级/二级科目只作归属信息展示）。
 *
 * <p>口径与科目余额表三级行完全一致（数据源仅 {@code subject_daily_activity} 有效凭证投影，
 * 期初 = 期间开始前 {@code debit − credit} 累计净额、期末 = 期初 + 本期净额）；
 * 期初/期末余额以「方向（DEBIT/CREDIT/ZERO）+ 绝对金额」展示；金额一律十进制字符串，不使用浮点。
 */
@Schema(description = "科目明细账行")
public record SubjectLedgerRow(
        @Schema(description = "科目 ID", example = "101") Long subjectId,
        @Schema(description = "三级科目编码", example = "1002.01") String subjectCode,
        @Schema(description = "三级科目名称", example = "银行存款—工行") String subjectName,
        @Schema(description = "所属一级科目编码", example = "1002") String rootCode,
        @Schema(description = "所属一级科目名称", example = "银行存款") String rootName,
        @Schema(description = "所属二级科目编码", example = "1002.01") String parentCode,
        @Schema(description = "所属二级科目名称", example = "银行存款—工行") String parentName,
        @Schema(description = "币种（按币种分行，一期不折算）", example = "CNY") String currency,
        @Schema(description = "会计期间 yyyy-MM", example = "2026-01") String period,
        @Schema(description = "期初余额方向：DEBIT 借 / CREDIT 贷 / ZERO 平", example = "DEBIT") String openingDirection,
        @Schema(description = "期初余额（绝对金额，十进制字符串）", example = "1000.00") String openingAmount,
        @Schema(description = "借方发生额合计（红冲负数行为负，十进制字符串）", example = "500.00") String debitAmount,
        @Schema(description = "贷方发生额合计（十进制字符串）", example = "0.00") String creditAmount,
        @Schema(description = "期末余额方向：DEBIT 借 / CREDIT 贷 / ZERO 平", example = "DEBIT") String closingDirection,
        @Schema(description = "期末余额（绝对金额，十进制字符串）", example = "1500.00") String closingAmount) {
}
