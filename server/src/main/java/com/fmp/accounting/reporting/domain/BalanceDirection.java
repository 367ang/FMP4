package com.fmp.accounting.reporting.domain;

import java.math.BigDecimal;

/**
 * 余额方向（科目余额表展示口径）：净额为正表示借方余额、为负表示贷方余额、为零则平
 * （概要设计 §7.7、GLOSSARY「期初余额 / 期末余额」）。
 *
 * <p>方向由累计净额推导，与科目的 {@code balance_direction} 配置无关——后者只影响展示习惯，
 * 不得对所有科目套用「期初 + 借 − 贷」以外的口径。
 */
public enum BalanceDirection {

    /** 借方余额（净额 &gt; 0） */
    DEBIT,

    /** 贷方余额（净额 &lt; 0） */
    CREDIT,

    /** 借贷相平（净额 = 0） */
    ZERO;

    /** 由累计净额推导展示方向：&gt;0 借、&lt;0 贷、=0 平 */
    public static BalanceDirection fromNet(BigDecimal net) {
        int cmp = net.compareTo(BigDecimal.ZERO);
        if (cmp > 0) {
            return DEBIT;
        }
        if (cmp < 0) {
            return CREDIT;
        }
        return ZERO;
    }

    /** 展示文案（与科目余额表页方向字典逐字一致：借/贷/平） */
    public String label() {
        return switch (this) {
            case DEBIT -> "借";
            case CREDIT -> "贷";
            case ZERO -> "平";
        };
    }
}
