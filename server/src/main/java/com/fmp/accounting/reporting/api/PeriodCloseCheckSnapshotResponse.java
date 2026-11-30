package com.fmp.accounting.reporting.api;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * 关账检查快照摘要（工单 14，ADR-0007）：检查输入摘要（prepare 时一次写入，不可变——
 * 重新检查产生新的运行与新的快照）。
 */
@Schema(description = "关账检查快照摘要（不可变）")
public record PeriodCloseCheckSnapshotResponse(
        @Schema(description = "检查期间 yyyy-MM", example = "2099-01") String period,
        @Schema(description = "期间首日", example = "2099-01-01") String periodStart,
        @Schema(description = "期间末日", example = "2099-01-31") String periodEnd,
        @Schema(description = "期间内凭证数（按会计月归期）", example = "30") Long voucherCount,
        @Schema(description = "期间内手工凭证数", example = "2") Long manualVoucherCount,
        @Schema(description = "期间内目标记录数（按会计日期归期）", example = "25") Long targetRecordCount,
        @Schema(description = "期间内接口行数（按接收月归期）", example = "40") Long interfaceLineCount) {
}
