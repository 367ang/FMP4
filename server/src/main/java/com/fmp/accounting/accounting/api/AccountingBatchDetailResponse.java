package com.fmp.accounting.accounting.api;

import com.fmp.accounting.accounting.domain.AccountingBatch;
import com.fmp.accounting.accounting.service.AccountingBatchService;
import io.swagger.v3.oas.annotations.media.Schema;

import java.time.LocalDate;
import java.time.OffsetDateTime;

/**
 * 执行批业务详情响应（工单 11 / 概要设计 §10.3）。
 *
 * <p>只返回 {@code accounting_batch} 自身字段（accounting 不读 batch_job，模块边界）：
 * 批次状态/统计/来源计划任务继续走 job 的 {@code GET /api/v1/batch-jobs/{id}}，前端组合两者；
 * 版本来源（计划/手动）由前端按 batch-jobs 详情的 scheduledJobId 是否为空判定，
 * 本端点不承载。
 */
@Schema(description = "执行批业务详情（accounting_batch 自身字段；状态/统计经 GET /api/v1/batch-jobs/{id}）")
public record AccountingBatchDetailResponse(
        @Schema(description = "批次 ID（batch_job 主键，1:1）", example = "101")
        Long batchId,
        @Schema(description = "任务类型（本表批次均为账务生成）", example = "ACCOUNTING_GENERATION")
        String jobType,
        @Schema(description = "会计事件", example = "1")
        Long accountingEventId,
        @Schema(description = "会计日期范围起（含；窗口批为批次创建时解析的绝对日期）", example = "2026-11-29")
        LocalDate accountingDateFrom,
        @Schema(description = "会计日期范围止（含）", example = "2026-11-29")
        LocalDate accountingDateTo,
        @Schema(description = "批次固定的会计事件级发布快照（红线 4）", example = "2")
        Long releaseId,
        @Schema(description = "创建幂等键（计划批由 handler 生成 sched-{batchId}）", example = "acc-batch-20261101-001")
        String requestId,
        @Schema(description = "创建人（计划批为 system）", example = "fin-user-01")
        String createdBy,
        @Schema(description = "创建时间", example = "2026-11-29T10:00:00+08:00")
        OffsetDateTime createdAt,
        @Schema(description = "相对日期窗口（TODAY/YESTERDAY；手动批为空）", example = "TODAY", nullable = true)
        String dateWindow) {

    public static AccountingBatchDetailResponse from(AccountingBatch batch) {
        return new AccountingBatchDetailResponse(
                batch.batchId(), AccountingBatchService.JOB_TYPE, batch.accountingEventId(),
                batch.accountingDateFrom(), batch.accountingDateTo(), batch.releaseId(),
                batch.requestId(), batch.createdBy(), batch.createdAt(), batch.dateWindow());
    }
}
