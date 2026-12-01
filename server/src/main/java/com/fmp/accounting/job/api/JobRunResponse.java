package com.fmp.accounting.job.api;

import com.fmp.accounting.job.domain.JobRun;
import io.swagger.v3.oas.annotations.media.Schema;

import java.time.OffsetDateTime;

/**
 * 运行记录（工单 09）：job_run 单次实际运行（认领 → 心跳 → 终态）。
 */
@Schema(description = "运行记录")
public record JobRunResponse(
        @Schema(description = "运行记录 ID", example = "55") Long id,
        @Schema(description = "批次 ID", example = "101") Long batchId,
        @Schema(description = "worker 标识", example = "worker-9f2c…") String workerId,
        @Schema(description = "运行状态：RUNNING/SUCCEEDED/FAILED/INTERRUPTED", example = "SUCCEEDED") String status,
        @Schema(description = "开始时间") OffsetDateTime startedAt,
        @Schema(description = "最近心跳时间", nullable = true) OffsetDateTime heartbeatAt,
        @Schema(description = "结束时间", nullable = true) OffsetDateTime finishedAt,
        @Schema(description = "错误信息", nullable = true) String errorMessage) {

    public static JobRunResponse from(JobRun run) {
        return new JobRunResponse(run.getId(), run.getBatchId(), run.getWorkerId(), run.getStatus(),
                run.getStartedAt(), run.getHeartbeatAt(), run.getFinishedAt(), run.getErrorMessage());
    }
}
