package com.fmp.accounting.job.api;

import com.fmp.accounting.job.domain.BatchItem;
import com.fmp.accounting.job.domain.BatchItemStatus;
import io.swagger.v3.oas.annotations.media.Schema;

import java.time.OffsetDateTime;

/**
 * 批次逐条明细行（工单 09b）：P4 规格要求「逐条失败原因在批次查询中可见」——
 * result_message 承载单项处理摘要/失败原因，完整展示。
 */
@Schema(description = "批次逐条明细行")
public record BatchItemResponse(
        @Schema(description = "明细键（同批次内唯一，重跑幂等依据）", example = "biz-2026-11-29-0003") String itemKey,
        @Schema(description = "明细状态：PENDING/SUCCEEDED/FAILED/SKIPPED", example = "FAILED") BatchItemStatus status,
        @Schema(description = "单项处理摘要或失败原因（完整展示，空为无）", nullable = true) String resultMessage,
        @Schema(description = "创建时间") OffsetDateTime createdAt,
        @Schema(description = "更新时间") OffsetDateTime updatedAt) {

    public static BatchItemResponse from(BatchItem item) {
        return new BatchItemResponse(item.getItemKey(), item.getStatus(), item.getResultMessage(),
                item.getCreatedAt(), item.getUpdatedAt());
    }
}
