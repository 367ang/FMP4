package com.fmp.accounting.reporting.api;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * 关账检查创建响应（工单 14）：202 + 运行 ID + 批次号——批次状态经
 * {@code GET /api/v1/batch-jobs/{batchId}} 轮询（前端组合，reporting 不读 batch_job）。
 */
@Schema(description = "关账检查创建响应（异步）")
public record PeriodCloseCheckCreatedResponse(
        @Schema(description = "检查运行 ID", example = "101") Long id,
        @Schema(description = "批次 ID（轮询批次状态用）", example = "201") Long batchId,
        @Schema(description = "运行状态：PENDING/RUNNING/CHECK_PASSED/HAS_EXCEPTIONS/FAILED",
                example = "PENDING") String status) {
}
