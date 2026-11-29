package com.fmp.accounting.posting.infra;

import java.time.LocalDate;

/**
 * 凭证列表行（查询投影，{@code voucher} 表列平铺；Mapper 构造映射的行载体，
 * 由 {@code VoucherQueryService} 转换为 api 层响应 DTO）。
 */
public record VoucherListRow(
        Long id,
        String voucherNo,
        String voucherFamily,
        LocalDate accountingDate,
        String sourceType,
        String reviewStatus,
        String effectiveStatus,
        String reversalStatus,
        String entryKind,
        Long reversalOfVoucherId,
        String summary,
        Long batchId) {
}
