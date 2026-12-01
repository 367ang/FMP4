/**
 * 执行批业务 API（P5-11）：GET /api/v1/accounting-batches/{id}。
 * 字段类型全部来自契约生成（{@link ./schema.d.ts}），不手写。
 * 只返回 accounting_batch 自身字段（会计事件/日期范围/release_id/日期窗口）；
 * 批次状态、统计与来源计划任务（版本来源判定依据）继续走 {@link ./jobs.ts} 的 batch-jobs 详情。
 */
import { httpClient } from './client';
import type { components } from './schema';

/** 执行批业务详情（契约 components.schemas.AccountingBatchDetailResponse） */
export type AccountingBatchDetail = components['schemas']['AccountingBatchDetailResponse'];
/** 会计事件行（契约 components.schemas.AccountingEventResponse） */
export type AccountingEventRow = components['schemas']['AccountingEventResponse'];
/** 会计事件分页响应 */
export type AccountingEventPage = components['schemas']['PageResponseAccountingEventResponse'];

/** 执行批业务详情：只读，不存在 404；仅账务生成批（ACCOUNTING_GENERATION）请求 */
export function getAccountingBatchDetail(id: number, options: { signal?: AbortSignal } = {}) {
    return httpClient.get<AccountingBatchDetail>(`/api/v1/accounting-batches/${id}`, options);
}

/** 分页查询会计事件（任务中心结构化表单的下拉数据源；只取 status === 'FROZEN' 的行） */
export function pageAccountingEvents(params: { page: number; pageSize: number }) {
    return httpClient.get<AccountingEventPage>('/api/v1/accounting-events', { query: params });
}

