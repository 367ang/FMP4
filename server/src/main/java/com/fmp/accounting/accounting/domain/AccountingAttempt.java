package com.fmp.accounting.accounting.domain;

import java.time.OffsetDateTime;

/**
 * 逐条处理历史（对应表 {@code accounting_attempt}，属主：accounting；append-only，§7.3）。
 *
 * <p>每次实际处理追加一条，不更新（重跑产生新 attempt，处理历史完整保留）；
 * 失败 remark 承载完整原因（§6.2：失败仅置 GENERATED_ERROR + 完整 remark）。
 */
public record AccountingAttempt(
        Long id,
        Long batchId,
        Long targetRecordId,
        Long releaseId,
        String status,
        String remark,
        Long voucherId,
        OffsetDateTime createdAt) {

    /** 处理成功 */
    public static final String SUCCEEDED = "SUCCEEDED";

    /** 处理失败（业务失败分支或校验失败，可重试自愈） */
    public static final String FAILED = "FAILED";

    /** 跳过（不满足处理前置，如批次日期范围外） */
    public static final String SKIPPED = "SKIPPED";
}
