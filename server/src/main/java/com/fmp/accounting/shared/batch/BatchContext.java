package com.fmp.accounting.shared.batch;

import java.time.OffsetDateTime;

/**
 * 批次上下文（BatchHandler SPI 回调入参，工单 11）：承载 handler 无法直读的 batch_job 头信息。
 *
 * <p>{@code createdAt} 为批次创建时刻（batch_job.created_at，worker 从 batch_job 取值传入；
 * 业务模块不得读 batch_job）——相对日期窗口以它为基准解析，而不是运行时的 now()，
 * 避免「23:59 建批、00:00 认领」把 TODAY 解析成第二天导致日生成归错期。
 * {@code scheduledJobId} 为来源计划任务（手工发起为 null）。
 *
 * @param batchId        batch_job 主键（业务模块不得读写该表，仅作关联标识）
 * @param createdAt      批次创建时刻（batch_job.created_at）
 * @param scheduledJobId 来源计划任务 ID（手工发起为 null）
 */
public record BatchContext(long batchId, OffsetDateTime createdAt, Long scheduledJobId) {
}
