package com.fmp.accounting.reporting.api;

import io.swagger.v3.oas.annotations.media.Schema;

import java.time.OffsetDateTime;
import java.util.List;

/**
 * 关账检查运行详情（工单 14）：run 全量 + 不可变快照摘要 + 六类计数。
 * 批次状态不在本响应内——批次状态/统计经既有 {@code GET /api/v1/batch-jobs/{batchId}}
 * 获取（batch_job 唯一来源，reporting 不读 batch_job，前端组合两者）。
 */
@Schema(description = "关账检查运行详情")
public record PeriodCloseCheckDetailResponse(
        @Schema(description = "运行 ID", example = "101") Long id,
        @Schema(description = "检查期间 yyyy-MM", example = "2099-01") String period,
        @Schema(description = "幂等键（未传为空）", nullable = true) String requestId,
        @Schema(description = "批次 ID（批次状态经 /batch-jobs/{batchId} 轮询）", example = "201") Long batchId,
        @Schema(description = "运行状态：PENDING/RUNNING/CHECK_PASSED/HAS_EXCEPTIONS/FAILED"
                + "（提示项命中不影响通过；FAILED = 存在执行失败的检查类，重跑补做）",
                example = "HAS_EXCEPTIONS") String status,
        @Schema(description = "开始时间", nullable = true) OffsetDateTime startedAt,
        @Schema(description = "完成时间", nullable = true) OffsetDateTime finishedAt,
        @Schema(description = "发起人", example = "fin-lead-01") String createdBy,
        @Schema(description = "发起时间") OffsetDateTime createdAt,
        @Schema(description = "检查快照摘要（prepare 前为空；写入后不可变）", nullable = true)
        PeriodCloseCheckSnapshotResponse snapshot,
        @Schema(description = "六类计数（检查完成前为计数 0 占位）")
        List<PeriodCloseCheckSummaryResponse> summaries) {
}
