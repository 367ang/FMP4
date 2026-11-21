package com.fmp.accounting.rule.domain;

import java.time.OffsetDateTime;

/**
 * 会计子事件（对应表 {@code sub_event}，属主：rule；P4-02BE）。
 *
 * <p>事件下行颗粒度字段映射（主键/公司段/单据号/日期字段，均为来源视图列名），
 * 随会计事件整体冻结（事件级冻结产品抓手，概要设计 §5.2；子事件不独立冻结）。
 * 会计分类按 {@code id} 绑定子事件（包 03），保存后绑定不可更改（BR-C3）。
 * 一期单组织：{@code companyField} 可空（目标层无组织列），二期多组织启用后收紧必填。
 */
public record SubEvent(
        Long id,
        Long accountingEventId,
        String name,
        String description,
        String primaryKeyField,
        String companyField,
        String bizNoField,
        String dateField,
        Integer displayOrder,
        Long rowVersion,
        OffsetDateTime createdAt,
        OffsetDateTime updatedAt) {
}
