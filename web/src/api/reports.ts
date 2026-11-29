/**
 * 报表资源 API（工单 03）：字段类型全部来自契约生成（{@link ./schema.d.ts}），不手写。
 */
import { httpClient } from './client';
import type { components, operations } from './schema';

/** 科目余额表行（契约 components.schemas.SubjectBalanceRow） */
export type SubjectBalanceRow = components['schemas']['SubjectBalanceRow'];
/** 科目余额表分页响应（契约 components.schemas.PageResponseSubjectBalanceRow） */
export type SubjectBalancePage = components['schemas']['PageResponseSubjectBalanceRow'];
/** 科目余额表查询参数（契约 operations.subjectBalances query） */
export type SubjectBalanceQuery = NonNullable<operations['subjectBalances']['parameters']['query']>;

/** 查询科目余额表：dimension=DAY|MONTH、日/月期间、级别、科目编码前缀、币种、服务端分页 */
export function pageSubjectBalances(query: SubjectBalanceQuery) {
    return httpClient.get<SubjectBalancePage>('/api/v1/reports/subject-balances', { query });
}
