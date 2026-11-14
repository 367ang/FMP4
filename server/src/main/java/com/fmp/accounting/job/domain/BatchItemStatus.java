package com.fmp.accounting.job.domain;

/**
 * 批次内明细状态。SKIPPED 表示重跑时因幂等命中而跳过（不重复执行）。
 */
public enum BatchItemStatus {
    PENDING,
    SUCCEEDED,
    FAILED,
    SKIPPED
}
