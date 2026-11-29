package com.fmp.accounting.job.api;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * 立即执行响应（工单 09）：202 + batchId，前端凭批次号轮询批次状态。
 */
@Schema(description = "立即执行响应")
public record RunNowResponse(
        @Schema(description = "新建批次 ID（batch_job 主键）", example = "101") long batchId) {
}
