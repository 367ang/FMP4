package com.fmp.accounting.accounting.api;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * 执行批创建响应（202 + batchId；前端按批次号轮询 job 模块 /batch-jobs/{id}）。
 */
@Schema(description = "执行批创建结果")
public record AccountingBatchCreateResponse(
        @Schema(description = "执行批 ID（batch_job 主键；accounting_batch 1:1）", example = "1") Long batchId) {
}
