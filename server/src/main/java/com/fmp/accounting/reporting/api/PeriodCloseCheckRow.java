package com.fmp.accounting.reporting.api;

import io.swagger.v3.oas.annotations.media.Schema;

import java.time.OffsetDateTime;

/**
 * 关账检查历史运行行（工单 14 列表）：期间/状态/发起时间/发起人，无计数明细（详情端点取）。
 */
@Schema(description = "关账检查历史运行行")
public record PeriodCloseCheckRow(
        @Schema(description = "运行 ID", example = "101") Long id,
        @Schema(description = "检查期间 yyyy-MM", example = "2099-01") String period,
        @Schema(description = "幂等键（未传为空）", nullable = true) String requestId,
        @Schema(description = "批次 ID（批次状态经 /batch-jobs/{batchId} 组合）", example = "201") Long batchId,
        @Schema(description = "运行状态：PENDING/RUNNING/CHECK_PASSED/HAS_EXCEPTIONS/FAILED",
                example = "HAS_EXCEPTIONS") String status,
        @Schema(description = "开始时间", nullable = true) OffsetDateTime startedAt,
        @Schema(description = "完成时间", nullable = true) OffsetDateTime finishedAt,
        @Schema(description = "发起人", example = "fin-lead-01") String createdBy,
        @Schema(description = "发起时间") OffsetDateTime createdAt) {
}
