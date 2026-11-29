package com.fmp.accounting.accounting.api;

import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;
import io.swagger.v3.oas.annotations.media.Schema;

import java.time.OffsetDateTime;

/**
 * 处理历史行响应（accounting_attempt 逐条，append-only；remark 完整定位失败原因）。
 */
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
@Schema(description = "事件处理历史行")
public record EventAttemptResponse(
        @Schema(description = "处理历史主键", example = "1") Long id,
        @Schema(description = "批次 ID", example = "9") Long batchId,
        @Schema(description = "规则快照版本 ID", example = "15") Long releaseId,
        @Schema(description = "处理状态", example = "SUCCEEDED") String status,
        @Schema(description = "处理说明（完整）", nullable = true) String remark,
        @Schema(description = "生成凭证 ID（未生成为 NULL）", nullable = true) Long voucherId,
        @Schema(description = "处理时间（ISO 8601）") OffsetDateTime createdAt) {
}
