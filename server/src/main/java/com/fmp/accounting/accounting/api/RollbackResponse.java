package com.fmp.accounting.accounting.api;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * 回滚批次创建响应（202：批次号，前端据此轮询批次状态与逐条结果）。
 */
@Schema(description = "回滚批次创建响应")
public record RollbackResponse(
        @Schema(description = "回滚批次号（batch_job 主键）", example = "42")
        long batchId) {
}
