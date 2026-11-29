package com.fmp.accounting.accounting.domain;

import java.time.LocalDate;
import java.time.OffsetDateTime;

/**
 * 执行批业务扩展模型（对应表 {@code accounting_batch}，属主：accounting；概要设计 §7.3）。
 *
 * <p>与 {@code batch_job} 1:1（batchId 即其主键），只存账务口径事实（release_id/事件/日期范围/
 * requestId/dateWindow），不复制批次状态与计数——批次状态、计数与重试的唯一来源是 batch_job（job 模块）。
 *
 * <p>{@code sourceReleaseId} 为批次固定的来源快照（选数筛选条件）：手动批为创建请求显式版本，
 * 窗口批（工单 11 / ADR-0009）为 prepare 解析出的当时最新来源快照。{@code dateWindow} 为相对
 * 日期窗口（TODAY/YESTERDAY）：窗口批在 prepare 以批次创建时刻为基准解析并固化后，把窗口
 * 原样留痕于本列；手动批为 null。{@code batchKind} 为批次业务类型（本表承载账务生成与
 * 执行回滚两类，详情端点据实返回）。
 */
public record AccountingBatch(
        Long batchId,
        String batchKind,
        Long releaseId,
        Long sourceReleaseId,
        Long accountingEventId,
        LocalDate accountingDateFrom,
        LocalDate accountingDateTo,
        String requestId,
        String createdBy,
        OffsetDateTime createdAt,
        String dateWindow) {
}
