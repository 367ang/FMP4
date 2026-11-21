package com.fmp.accounting.ingestion.domain;

import java.time.OffsetDateTime;

/**
 * 数据规则头领域模型（对应表 {@code data_rule}，属主：ingestion）。
 *
 * <p>把已发布接口绑定到目标表（目标类型以 {@code TargetSpecs} 注册为准），配置字段传递行
 * （见 {@link DataRuleField}）、记录级筛选门控（{@code filterGroupId} 软引用 rule.filter_group，
 * 执行时条件不满足的记录不写目标）与记录级插入/更新方式（{@code updateExisting}）。
 *
 * <p>{@code interfaceId} 与 {@code targetType} 为绑定身份：一经创建不可变，
 * 其他内容只能经发布新版本调整（issue #10 验收项 3）。
 * {@code status} 复用 rule 模块 ConfigStatus 字符串值（DRAFT/FROZEN/DISABLED），
 * FROZEN 语义为「已发布」，发布快照归 {@code rule_release}（config_type='data_rule'）。
 */
public record DataRule(
        Long id,
        String code,
        String name,
        String description,
        Long interfaceId,
        String targetType,
        Long filterGroupId,
        Boolean updateExisting,
        String status,
        String requestId,
        Long rowVersion,
        OffsetDateTime createdAt,
        OffsetDateTime updatedAt) {
}
