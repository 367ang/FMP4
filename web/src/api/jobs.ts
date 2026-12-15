/**
 * 任务中心 API（P5-10）：计划任务 / 运行日志 / 批次。
 * 字段类型全部来自契约生成（{@link ./schema.d.ts}），不手写。
 */
import { httpClient } from './client';
import type { components, paths } from './schema';

/** 计划任务（契约 components.schemas.ScheduledJobResponse） */
export type ScheduledJob = components['schemas']['ScheduledJobResponse'];
/** 计划任务分页响应 */
export type ScheduledJobPage = components['schemas']['PageResponseScheduledJobResponse'];
/** 计划任务创建命令 */
export type ScheduledJobCreateRequest = components['schemas']['ScheduledJobCreateRequest'];
/** 计划任务更新命令（携带 rowVersion，冲突 409） */
export type ScheduledJobUpdateRequest = components['schemas']['ScheduledJobUpdateRequest'];
/** 立即执行响应（202 + batchId） */
export type RunNowResponse = components['schemas']['RunNowResponse'];
/** 运行记录分页响应 */
export type JobRunPage = components['schemas']['PageResponseJobRunResponse'];
/** 运行记录行 */
export type JobRunRow = components['schemas']['JobRunResponse'];
/** 批次列表行（含 item 四态统计） */
export type BatchJobListRow = components['schemas']['BatchJobListResponse'];
/** 批次分页响应 */
export type BatchJobListPage = components['schemas']['PageResponseBatchJobListResponse'];
/** 批次详情（params、四态统计、最近一次运行、错误信息） */
export type BatchJobDetail = components['schemas']['BatchJobDetailResponse'];
/** 批次逐条明细行（工单 09b：itemKey/status/resultMessage/时间） */
export type BatchItemRow = components['schemas']['BatchItemResponse'];
/** 批次逐条明细分页响应 */
export type BatchItemPage = components['schemas']['PageResponseBatchItemResponse'];
/** 计划任务列表查询参数（契约生成：期间必填 + sortField 白名单 / sortOrder） */
export type PageScheduledJobsParams = NonNullable<paths['/api/v1/scheduled-jobs']['get']['parameters']['query']>;
/** 批次列表查询参数（契约生成：期间必填 + sortField 白名单 / sortOrder） */
export type PageBatchJobsParams = NonNullable<paths['/api/v1/batch-jobs']['get']['parameters']['query']>;
/** 运行日志列表查询参数（契约生成：期间必填 + sortField 白名单 / sortOrder） */
export type PageJobRunsParams = NonNullable<paths['/api/v1/job-runs']['get']['parameters']['query']>;

/** 分页查询计划任务：期间必填（dateFrom/dateTo 缺失 400，按 updated_at 过滤），服务端分页 */
export function pageScheduledJobs(params: PageScheduledJobsParams) {
    return httpClient.get<ScheduledJobPage>('/api/v1/scheduled-jobs', { query: params });
}

/** 创建计划任务（Cron 非法 / jobType 未注册 / params 非法 JSON 返回 400；job_code 重复 409） */
export function createScheduledJob(command: ScheduledJobCreateRequest) {
    return httpClient.post<ScheduledJob>('/api/v1/scheduled-jobs', { body: command });
}

/** 更新计划任务：原样携带 rowVersion，冲突返回 409 */
export function updateScheduledJob(id: number, command: ScheduledJobUpdateRequest) {
    return httpClient.put<ScheduledJob>(`/api/v1/scheduled-jobs/${id}`, { body: command });
}

/** 启停计划任务（CAS）：携带目标状态与 rowVersion，冲突返回 409 */
export function setScheduledJobEnabled(
    id: number,
    command: components['schemas']['ScheduledJobEnableRequest'],
) {
    return httpClient.put<ScheduledJob>(`/api/v1/scheduled-jobs/${id}/enabled`, { body: command });
}

/** 立即执行：创建 PENDING 批次并返回 batchId（不影响 cron 排期；停用任务仍可立即执行） */
export function runScheduledJobNow(id: number) {
    return httpClient.post<RunNowResponse>(`/api/v1/scheduled-jobs/${id}/run-now`);
}

/** 分页查询批次列表：jobType/status/创建日期范围筛选（期间必填，缺失 400），每行携带 item 四态统计（SQL 聚合） */
export function pageBatchJobs(params: PageBatchJobsParams) {
    return httpClient.get<BatchJobListPage>('/api/v1/batch-jobs', { query: params });
}

/** 批次详情：批次头全量 + item 四态统计 + 最近一次运行记录 */
export function getBatchJobDetail(id: number, options: { signal?: AbortSignal } = {}) {
    return httpClient.get<BatchJobDetail>(`/api/v1/batch-jobs/${id}`, options);
}

/** 触发重跑：INTERRUPTED/FAILED 批次重置回 PENDING（其他状态 409）；只补做仍需处理项 */
export function rerunBatchJob(id: number) {
    return httpClient.post<components['schemas']['BatchResponse']>(`/api/v1/batch-jobs/${id}/rerun`);
}

/** 分页查询运行日志：batchId/运行状态/创建日期范围筛选（期间必填，缺失 400） */
export function pageJobRuns(params: PageJobRunsParams) {
    return httpClient.get<JobRunPage>('/api/v1/job-runs', { query: params });
}

/**
 * 分页查询批次逐条明细（工单 09b，P4 规格「逐条失败原因在批次查询中可见」）：
 * 可选 status 过滤（非法值 400），排序 updated_at 倒序、再按 id，服务端分页。
 */
export function pageBatchJobItems(
    id: number,
    params: { status?: string; page?: number; pageSize?: number },
) {
    // 显式过滤 undefined 再拼接（不依赖 httpClient 的序列化行为）
    const query: Record<string, string | number> = {};
    if (params.status !== undefined) query.status = params.status;
    if (params.page !== undefined) query.page = params.page;
    if (params.pageSize !== undefined) query.pageSize = params.pageSize;
    return httpClient.get<BatchItemPage>(`/api/v1/batch-jobs/${id}/items`, { query });
}

/**
 * 批次状态轮询（BatchStatusPoller 的 fetchStatus 注入）：将批次五态映射为轮询器四态；
 * 失败/中断时携带错误信息作 detail。
 *
 * <p>返回类型在此自行声明（结构兼容 components/BatchStatusPoller 的 BatchStatusResult，
 * 不 import 其类型），避免 api → components 的反向依赖（工单 09b）。
 */
export interface BatchPollResult {
    status: 'pending' | 'running' | 'success' | 'failure';
    detail?: string;
}

export async function fetchBatchStatus(batchId: string, signal?: AbortSignal): Promise<BatchPollResult> {
    const detail = await getBatchJobDetail(Number(batchId), { signal });
    if (detail.status === 'SUCCEEDED') return { status: 'success' };
    if (detail.status === 'FAILED' || detail.status === 'INTERRUPTED') {
        return { status: 'failure', detail: detail.errorMessage ?? undefined };
    }
    return { status: detail.status === 'RUNNING' ? 'running' : 'pending' };
}
