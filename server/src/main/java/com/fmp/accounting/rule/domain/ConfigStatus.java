package com.fmp.accounting.rule.domain;

/**
 * 配置对象统一版本状态（概要设计 §5.2 生命周期与版本）。
 *
 * <p>所有配置对象（科目、值集、凭证表、条件组、映射、事件、分类、分录规则）
 * 共享同一版本状态模型；数据库 status 列使用 VARCHAR 而非 PG ENUM，新增状态无需迁移。
 * 本枚举后续供 masterdata 等模块复用。
 */
public enum ConfigStatus {

    /**
     * 草稿：可编辑，不可被生产执行批次引用。
     */
    DRAFT,

    /**
     * 已冻结：接口语义为“已发布”，事件语义为“已冻结”；内容不可变。
     */
    FROZEN,

    /**
     * 已停用：不再被新批次选择，但历史批次和历史凭证仍可读取。
     */
    DISABLED
}
