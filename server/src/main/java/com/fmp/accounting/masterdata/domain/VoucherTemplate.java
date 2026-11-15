package com.fmp.accounting.masterdata.domain;

import java.time.LocalDate;
import java.time.OffsetDateTime;

/**
 * 凭证表领域模型（对应表 {@code voucher_template}，属主：masterdata）。
 *
 * <p>定义一张凭证所包含的字段项目及属性（概要设计 §7.3「凭证结构」）。
 * 有效期统一 {@code [effectiveFrom, effectiveTo)}，空失效日表示长期有效（账务红线第 7 条）。
 *
 * <p>{@code status} 复用 rule 模块 {@code ConfigStatus} 字符串值（DRAFT/FROZEN/DISABLED），
 * 数据库以 VARCHAR 存储，由 service 层校验兜底。
 */
public record VoucherTemplate(
        Long id,
        String code,
        String name,
        String description,
        String status,
        LocalDate effectiveFrom,
        LocalDate effectiveTo,
        String requestId,
        Long rowVersion,
        OffsetDateTime createdAt,
        OffsetDateTime updatedAt) {
}
