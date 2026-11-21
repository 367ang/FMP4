package com.fmp.accounting.rule.domain;

import java.time.LocalDate;
import java.time.OffsetDateTime;

/**
 * 会计事件（对应表 {@code accounting_event}，属主：rule；P4-02BE）。
 *
 * <p>「目标记录 + 会计事件」处理单元的配置锚点（概要设计 §6.3）：事件头四个账务字段映射
 * （入账日期/入账状态/账务信息/单据编码，均为来源视图列名）；冲销事件
 * （{@code reverseBaseOriginal}=TRUE，ADR-0006）凭三属性执行复制取反——正向事件引用 +
 * 关联键映射（B 侧/A 侧字段对），不配置分类与分录规则。
 *
 * <p>{@code eventSourceId} 为绑定身份（事件与来源一对一，一经创建不可变）；冻结经
 * rule_release 快照（config_type='accounting_event'）三属性连同子事件内联（红线第 4 条）。
 */
public record AccountingEvent(
        Long id,
        String code,
        String name,
        String description,
        Long eventSourceId,
        String accountingDateField,
        String accountingStatusField,
        String remarkField,
        String bizNoField,
        Boolean reverseBaseOriginal,
        Long forwardEventId,
        String reverseKeyBField,
        String reverseKeyAField,
        LocalDate effectiveFrom,
        LocalDate effectiveTo,
        String status,
        String requestId,
        Long rowVersion,
        OffsetDateTime createdAt,
        OffsetDateTime updatedAt) {
}
