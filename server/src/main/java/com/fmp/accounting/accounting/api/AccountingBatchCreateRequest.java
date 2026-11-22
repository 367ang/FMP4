package com.fmp.accounting.accounting.api;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;

import java.time.LocalDate;

/**
 * 执行批创建请求（P4-06；概要设计 §6.2）。
 *
 * <p>{@code accountingEventReleaseId} 为批次固定的主快照（会计事件级，红线 4；
 * accounting_batch.release_id 同源）——03BE 事件级快照内联筛选/分类/分录后为其最终形态；
 * {@code eventSourceReleaseId} 为事件来源快照（01BE 冻结，选数筛选条件），03BE 收尾后并入事件级快照。
 * {@code reversal} 为过渡判定字段（收尾后从事件快照三属性判定）。
 */
@Schema(description = "执行批创建命令（异步，202 + batchId）")
public record AccountingBatchCreateRequest(
        @Schema(description = "会计事件级发布快照（批次固定主快照，红线 4）", example = "2")
        @NotNull Long accountingEventReleaseId,
        @Schema(description = "事件来源发布快照（选数筛选条件；03BE 后并入事件级快照）", example = "1")
        Long eventSourceReleaseId,
        @Schema(description = "会计事件", example = "1")
        @NotNull Long eventId,
        @Schema(description = "会计日期范围起（含）", example = "2026-11-01")
        @NotNull LocalDate accountingDateFrom,
        @Schema(description = "会计日期范围止（含）", example = "2026-11-30")
        @NotNull LocalDate accountingDateTo,
        @Schema(description = "冲销事件路径（过渡判定；收尾后从事件快照三属性判定）", example = "false")
        Boolean reversal,
        @Schema(description = "幂等键（重复请求返回原批次）", example = "acc-batch-20261101-001")
        @NotNull String requestId,
        @Schema(description = "创建人", example = "fin-user-01")
        @NotNull String createdBy) {
}
