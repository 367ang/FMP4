package com.fmp.accounting.rule.domain;

import java.time.LocalDate;
import java.time.OffsetDateTime;

/**
 * 会计规则（对应表 {@code accounting_rule}，属主：rule；P4-03BE）。
 *
 * <p>分类下的一行分录定义（一个会计规则代表一行分录，概要设计 §5.3）；
 * 取值行见 {@link AccountingRuleField}（同规则多行拼接段/多字段）。规则级筛选为
 * 分类条件命中后的进一步收窄（PRD §6.4）。无独立 FROZEN（事件级冻结产品抓手，§5.2）。
 */
public record AccountingRule(
        Long id,
        Long accountingClassId,
        String code,
        String name,
        String description,
        Long filterGroupId,
        Integer displayOrder,
        LocalDate effectiveFrom,
        LocalDate effectiveTo,
        String status,
        String requestId,
        Long rowVersion,
        OffsetDateTime createdAt,
        OffsetDateTime updatedAt) {

    /** 状态：草稿 */
    public static final String STATUS_DRAFT = "DRAFT";

    /** 状态：停用 */
    public static final String STATUS_DISABLED = "DISABLED";
}
