package com.fmp.accounting.audit.domain;

/**
 * 审计动作六类（一期口径，概要设计 §11.2：新增、修改、删除、审核、创建、回滚）。
 *
 * <p>枚举预留扩展位：红冲、冻结、解冻、配置导入导出、原始数据清理后续按批次补充。
 * 数据库 action 列使用 VARCHAR 而非 PG ENUM，新增动作无需迁移。
 */
public enum AuditAction {

    /** 新增（INSERT 语义：业务/配置记录的新增录入） */
    INSERT,
    /** 修改既有记录 */
    UPDATE,
    /** 删除记录 */
    DELETE,
    /** 审核（如手工凭证复核） */
    REVIEW,
    /** 创建（CREATE 语义：如凭证创建、批次创建等系统侧生成动作） */
    CREATE,
    /** 回滚（错误回滚/财务回滚） */
    ROLLBACK,
    /** 红冲（人工红冲命令与数据驱动冲销统一动作，ADR-0005） */
    REVERSE
}
