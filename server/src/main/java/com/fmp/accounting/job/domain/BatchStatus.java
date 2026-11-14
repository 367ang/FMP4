package com.fmp.accounting.job.domain;

/**
 * 批次状态机。合法迁移见 {@code BatchJobService}：
 * PENDING → RUNNING / INTERRUPTED（认领或取消）
 * RUNNING → SUCCEEDED / FAILED / INTERRUPTED（执行结束）
 * INTERRUPTED → PENDING（重跑重置）
 */
public enum BatchStatus {
    PENDING,
    RUNNING,
    SUCCEEDED,
    FAILED,
    INTERRUPTED
}
