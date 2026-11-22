package com.fmp.accounting.posting.domain;

/**
 * 凭证来源类型（概要设计 §7.5）：SYSTEM 为执行批/人工红冲命令生成（生成即有效），
 * MANUAL 为手工录入（保存后待复核，复核通过才进入有效账表，红线 2 三态分离）。
 */
public enum SourceType {

    /** 系统生成：复核状态固定 NOT_REQUIRED、生效状态固定 EFFECTIVE */
    SYSTEM,

    /** 手工录入：保存后 PENDING + INACTIVE，复核通过转 APPROVED + EFFECTIVE */
    MANUAL
}
