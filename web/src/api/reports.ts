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

/** 科目明细账行（契约 components.schemas.SubjectLedgerRow） */
export type SubjectLedgerRow = components['schemas']['SubjectLedgerRow'];
/** 科目明细账分页响应（契约 components.schemas.PageResponseSubjectLedgerRow） */
export type SubjectLedgerPage = components['schemas']['PageResponseSubjectLedgerRow'];
/** 科目明细账查询参数（契约 operations.subjectLedger query） */
export type SubjectLedgerQuery = NonNullable<operations['subjectLedger']['parameters']['query']>;
/** 科目明细账分录行（契约 components.schemas.SubjectLedgerEntryRow） */
export type SubjectLedgerEntryRow = components['schemas']['SubjectLedgerEntryRow'];
/** 科目明细账分录分页响应（契约 components.schemas.PageResponseSubjectLedgerEntryRow） */
export type SubjectLedgerEntryPage = components['schemas']['PageResponseSubjectLedgerEntryRow'];
/** 分录明细查询参数（契约 operations.subjectLedgerEntries query） */
export type SubjectLedgerEntryQuery = NonNullable<operations['subjectLedgerEntries']['parameters']['query']>;

/** 查询科目明细账：三级科目 × 会计月，monthFrom/monthTo 连续 ≤12 个月、科目编码前缀、币种、服务端分页 */
export function pageSubjectLedger(query: SubjectLedgerQuery) {
    return httpClient.get<SubjectLedgerPage>('/api/v1/reports/subject-ledger', { query });
}

/** 查询分录明细：某三级科目某月有效凭证分录（科目穿透第二跳），服务端分页 */
export function pageSubjectLedgerEntries(query: SubjectLedgerEntryQuery) {
    return httpClient.get<SubjectLedgerEntryPage>('/api/v1/reports/subject-ledger/entries', { query });
}
