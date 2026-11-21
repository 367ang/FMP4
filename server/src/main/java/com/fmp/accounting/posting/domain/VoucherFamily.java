package com.fmp.accounting.posting.domain;

/**
 * 凭证编号族（概要设计 §6.7）：系统凭证 SYS-、手工凭证 MAN- 两族独立按月序列；
 * 红冲凭证沿用原凭证编号族并获得独立凭证号（§6.5 条 6）。
 *
 * <p>数据库列使用 VARCHAR（voucher.voucher_family、voucher_sequence.sequence_type），新增族无需迁移。
 */
public enum VoucherFamily {

    /** 系统族：执行批生成与人工红冲命令生成 */
    SYS,

    /** 手工族：手工录入凭证 */
    MAN
}
