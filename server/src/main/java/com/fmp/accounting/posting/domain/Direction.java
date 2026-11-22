package com.fmp.accounting.posting.domain;

/**
 * 分录借贷方向：事实层保留原方向，红冲取反金额不改方向（负数同向，红线 6）；
 * 对向展示（负借转正贷）仅在查询层转换，不写回存储。
 */
public enum Direction {

    /** 借方 */
    DEBIT,

    /** 贷方 */
    CREDIT
}
