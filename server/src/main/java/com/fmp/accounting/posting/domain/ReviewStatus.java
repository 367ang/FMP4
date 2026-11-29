package com.fmp.accounting.posting.domain;

/**
 * 复核状态（红线 2 三态分离之一，概要设计 §6.6）：仅手工凭证使用复核流，系统凭证固定 NOT_REQUIRED。
 */
public enum ReviewStatus {

    /** 无需复核：系统凭证（执行批生成、红冲凭证） */
    NOT_REQUIRED,

    /** 待复核：手工凭证保存后初始态，不进入有效账表 */
    PENDING,

    /** 复核通过：与 EFFECTIVE 同事务落定（ATS-4 通过只应用一次） */
    APPROVED,

    /** 复核驳回：仅改复核状态，不产生投影，可编辑重提 */
    REJECTED;

    /** 展示文案（与前端 StatusTag 字典 web/src/components/StatusTag/statusDictionary.ts 逐字一致） */
    public String label() {
        return switch (this) {
            case NOT_REQUIRED -> "无需复核";
            case PENDING -> "待复核";
            case APPROVED -> "已复核";
            case REJECTED -> "已驳回";
        };
    }
}
