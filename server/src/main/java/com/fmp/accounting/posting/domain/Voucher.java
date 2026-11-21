package com.fmp.accounting.posting.domain;

import java.time.LocalDate;
import java.time.OffsetDateTime;

/**
 * 凭证头领域模型（对应表 {@code voucher}，属主：posting；概要设计 §7.5）。
 *
 * <p>三态分离（红线 2）：{@code reviewStatus} / {@code effectiveStatus} / {@code reversalStatus}
 * 独立演进、合法组合由数据库 CHECK 固化；冲销字段 {@code entryKind} + {@code reversalOfVoucherId}
 * 承载统一冲销凭证模型（红线 6，ADR-0005）。
 */
public record Voucher(
        Long id,
        String tenantId,
        String orgId,
        String bookId,
        String voucherNo,
        VoucherFamily voucherFamily,
        LocalDate accountingDate,
        String accountingMonth,
        ReviewStatus reviewStatus,
        EffectiveStatus effectiveStatus,
        ReversalStatus reversalStatus,
        SourceType sourceType,
        Long targetRecordId,
        Long eventId,
        Long ruleReleaseId,
        Long batchId,
        EntryKind entryKind,
        Long reversalOfVoucherId,
        String summary,
        String createdBy,
        String reviewedBy,
        OffsetDateTime reviewedAt,
        Long rowVersion,
        OffsetDateTime createdAt,
        OffsetDateTime updatedAt) {
}
