package com.fmp.accounting.posting.domain;

/**
 * 生效状态（红线 2 三态分离之一）：是否进入有效明细、汇总与科目层；
 * 回滚为逻辑失效（ROLLED_BACK），历史与血缘保留、不物理删除（概要设计 §6.4）。
 */
public enum EffectiveStatus {

    /** 未生效：未复核手工凭证可查但不进任何有效汇总 */
    INACTIVE,

    /** 已生效：进入有效明细、汇总投影与科目层 */
    EFFECTIVE,

    /** 已回滚失效：历史凭证号码不复用，账表不再计入 */
    ROLLED_BACK;

    /** 展示文案（与前端 StatusTag 字典 web/src/components/StatusTag/statusDictionary.ts 逐字一致） */
    public String label() {
        return switch (this) {
            case INACTIVE -> "未生效";
            case EFFECTIVE -> "已生效";
            // 字典未收录（StatusTag 沿用原码回显），工单 07 字典补齐后此处同步
            case ROLLED_BACK -> "ROLLED_BACK";
        };
    }
}
