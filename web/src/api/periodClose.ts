/**
 * 关账检查资源 API（工单 14）：字段类型全部来自契约生成（{@link ./schema.d.ts}），不手写。
 */
import { httpClient } from './client';
import type { components, operations } from './schema';

/** 关账检查创建命令（契约 components.schemas.PeriodCloseCheckCreateRequest） */
export type PeriodCloseCheckCreateRequest = components['schemas']['PeriodCloseCheckCreateRequest'];
/** 关账检查创建响应（202 + {id, batchId}） */
export type PeriodCloseCheckCreatedResponse = components['schemas']['PeriodCloseCheckCreatedResponse'];
/** 关账检查历史运行行 */
export type PeriodCloseCheckRow = components['schemas']['PeriodCloseCheckRow'];
/** 关账检查历史运行分页响应 */
export type PeriodCloseCheckPage = components['schemas']['PageResponsePeriodCloseCheckRow'];
/** 关账检查历史运行查询参数（契约 operations.list query） */
export type PeriodCloseCheckQuery = NonNullable<operations['list']['parameters']['query']>;
/** 关账检查运行详情（run 全量 + 快照摘要 + 六类计数） */
export type PeriodCloseCheckDetail = components['schemas']['PeriodCloseCheckDetailResponse'];
/** 关账检查快照摘要（不可变） */
export type PeriodCloseCheckSnapshot = components['schemas']['PeriodCloseCheckSnapshotResponse'];
/** 关账检查逐类计数 */
export type PeriodCloseCheckSummary = components['schemas']['PeriodCloseCheckSummaryResponse'];
/** 关账检查逐项结果 */
export type PeriodCloseCheckItem = components['schemas']['PeriodCloseCheckItemResponse'];

/**
 * 发起关账检查：period（yyyy-MM）+ 可选 requestId 幂等（重复提交原样返回已有运行）→
 * 202 + {id, batchId}；批次状态经 jobs 的批次详情端点轮询（前端组合）。
 */
export function createPeriodCloseCheck(command: PeriodCloseCheckCreateRequest) {
    return httpClient.post<PeriodCloseCheckCreatedResponse>('/api/v1/period-close-checks', { body: command });
}

/** 历史运行列表：期间范围（默认当月、跨度 ≤2 个连续自然月）+ 状态筛选 + 服务端分页 */
export function pagePeriodCloseChecks(query: PeriodCloseCheckQuery) {
    return httpClient.get<PeriodCloseCheckPage>('/api/v1/period-close-checks', { query });
}

/** 运行详情：run 全量 + 不可变快照摘要 + 六类计数（批次状态经 jobs 端点组合） */
export function getPeriodCloseCheck(id: number) {
    return httpClient.get<PeriodCloseCheckDetail>(`/api/v1/period-close-checks/${id}`);
}

/** 六类检查逐项结果（按检查类型声明序） */
export function getPeriodCloseCheckItems(id: number) {
    return httpClient.get<PeriodCloseCheckItem[]>(`/api/v1/period-close-checks/${id}/items`);
}
