package com.fmp.accounting.posting.domain;

/**
 * 凭证种类（红线 6 统一冲销凭证模型，ADR-0005）：NORMAL 正向凭证、REVERSAL 冲销凭证。
 *
 * <p>两类红冲入口（人工红冲命令与冲销事件数据驱动）产出同一种冲销凭证、共用同一条
 * 「复制原凭证取反」代码路径；红冲凭证不得再次普通红冲。
 */
public enum EntryKind {

    /** 正向凭证：分录金额恒正（红线 1） */
    NORMAL,

    /** 冲销凭证：反冲字段金额取相反数（允许为负），借贷方向不变（负数同向） */
    REVERSAL;

    /** 展示文案（与前端 StatusTag 字典 web/src/components/StatusTag/statusDictionary.ts 逐字一致） */
    public String label() {
        return switch (this) {
            case NORMAL -> "普通";
            case REVERSAL -> "红冲凭证";
        };
    }
}
