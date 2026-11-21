package com.fmp.accounting.rule.domain;

import java.time.OffsetDateTime;

/**
 * 会计事件来源（对应表 {@code event_source}，属主：rule；P4-01BE）。
 *
 * <p>两种来源模式（概要设计 §5.4）：{@code TARGET_TABLE} 目标表模式（绑定 v_tgt_* 逻辑视图 +
 * 单一可选筛选条件，经 {@link FilterEvaluator} 结构化 AST 解释）与 {@code SQL_VIEW} 受限 SQL
 * 视图模式（以某目标表为基准表，受限 SQL 关联其他目标表视图，回写仍回基准目标表）。
 *
 * <p>{@code sourceMode}/{@code targetType}/{@code baseView} 为绑定身份，一经创建不可变；
 * 冻结经 rule_release 快照固化（config_type='event_source'），模式二 SQL 文本与哈希内联快照
 * （账务红线第 4 条）；状态迁移走前置状态 + row_version CAS（红线第 5 条）。
 */
public record EventSource(
        Long id,
        String code,
        String name,
        String description,
        String sourceMode,
        String targetType,
        String baseView,
        Long filterGroupId,
        String customSql,
        String status,
        String requestId,
        Long rowVersion,
        OffsetDateTime createdAt,
        OffsetDateTime updatedAt) {

    /** 来源模式：目标表（模式一） */
    public static final String MODE_TARGET_TABLE = "TARGET_TABLE";

    /** 来源模式：受限 SQL 视图（模式二） */
    public static final String MODE_SQL_VIEW = "SQL_VIEW";
}
