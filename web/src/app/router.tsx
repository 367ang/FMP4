/* eslint-disable react-refresh/only-export-components -- 路由表与懒加载包装集中维护在此文件 */
import { Spin } from 'antd';
import { lazy, Suspense } from 'react';
import { createBrowserRouter, Navigate, Outlet } from 'react-router-dom';

import AppLayout from '@/app/layouts/AppLayout';
import HomePage from '@/app/pages/HomePage';
import LoginPage from '@/app/pages/LoginPage';
import { RequireAuth } from '@/app/router/RequireAuth';

// 按路由懒加载：六个业务模块的占位页面
const MasterdataPage = lazy(() => import('@/modules/masterdata/pages/MasterdataPage'));
const SubjectListPage = lazy(() => import('@/modules/masterdata/pages/SubjectListPage'));
const ValueSetListPage = lazy(() => import('@/modules/masterdata/pages/ValueSetListPage'));
const VoucherTemplateListPage = lazy(() => import('@/modules/masterdata/pages/VoucherTemplateListPage'));
const IngestionPage = lazy(() => import('@/modules/ingestion/pages/IngestionPage'));
const InterfaceDefinitionListPage = lazy(() => import('@/modules/ingestion/pages/InterfaceDefinitionListPage'));
const DataRuleListPage = lazy(() => import('@/modules/ingestion/pages/DataRuleListPage'));
const IngestionImportViewPage = lazy(() => import('@/modules/ingestion/pages/IngestionImportViewPage'));
const RulesPage = lazy(() => import('@/modules/rules/pages/RulesPage'));
const EventSourceListPage = lazy(() => import('@/modules/rules/pages/EventSourceListPage'));
const AccountingEventListPage = lazy(() => import('@/modules/rules/pages/AccountingEventListPage'));
const AccountingClassListPage = lazy(() => import('@/modules/rules/pages/AccountingClassListPage'));
const MappingDefListPage = lazy(() => import('@/modules/rules/pages/MappingDefListPage'));
const FilterGroupListPage = lazy(() => import('@/modules/rules/pages/FilterGroupListPage'));
const AccountingPage = lazy(() => import('@/modules/accounting/pages/AccountingPage'));
const ManualVoucherEntryPage = lazy(() => import('@/modules/accounting/pages/ManualVoucherEntryPage'));
const VoucherListPage = lazy(() => import('@/modules/accounting/pages/VoucherListPage'));
const EventAccountingPage = lazy(() => import('@/modules/accounting/pages/EventAccountingPage'));
const SubjectBalancePage = lazy(() => import('@/modules/reports/pages/SubjectBalancePage'));
const SubjectLedgerPage = lazy(() => import('@/modules/reports/pages/SubjectLedgerPage'));
const ReconciliationPage = lazy(() => import('@/modules/reports/pages/ReconciliationPage'));
const PeriodClosePage = lazy(() => import('@/modules/reports/pages/PeriodClosePage'));
const ScheduledJobsPage = lazy(() => import('@/modules/jobs/pages/ScheduledJobsPage'));
const BatchRunsPage = lazy(() => import('@/modules/jobs/pages/BatchRunsPage'));

function LazyOutlet() {
  return (
    <Suspense
      fallback={
        <div style={{ display: 'flex', justifyContent: 'center', padding: 48 }}>
          <Spin size="large" />
        </div>
      }
    >
      <Outlet />
    </Suspense>
  );
}

export const router = createBrowserRouter([
  // 登录页不属于六业务模块，也不需要登录态
  { path: '/login', element: <LoginPage /> },
  {
    path: '/',
    element: (
      <RequireAuth>
        <AppLayout />
      </RequireAuth>
    ),
    children: [
      {
        element: <LazyOutlet />,
        children: [
          { index: true, element: <HomePage /> },
          { path: 'masterdata', element: <MasterdataPage /> },
          { path: 'masterdata/subjects', element: <SubjectListPage /> },
          { path: 'masterdata/value-sets', element: <ValueSetListPage /> },
          { path: 'masterdata/voucher-templates', element: <VoucherTemplateListPage /> },
          { path: 'ingestion', element: <IngestionPage /> },
          { path: 'ingestion/interfaces', element: <InterfaceDefinitionListPage /> },
          { path: 'ingestion/data-rules', element: <DataRuleListPage /> },
          { path: 'ingestion/import-view', element: <IngestionImportViewPage /> },
          { path: 'rules', element: <RulesPage /> },
          { path: 'rules/event-sources', element: <EventSourceListPage /> },
          { path: 'rules/accounting-events', element: <AccountingEventListPage /> },
          { path: 'rules/accounting-classes', element: <AccountingClassListPage /> },
          { path: 'rules/mappings', element: <MappingDefListPage /> },
          { path: 'rules/filter-groups', element: <FilterGroupListPage /> },
          { path: 'accounting', element: <AccountingPage /> },
          { path: 'accounting/manual-vouchers', element: <ManualVoucherEntryPage /> },
          { path: 'accounting/vouchers', element: <VoucherListPage /> },
          { path: 'accounting/event-accounting', element: <EventAccountingPage /> },
          // /reports 概览占位页由科目余额表取代（tracer），旧路径重定向
          { path: 'reports', element: <Navigate to="/reports/subject-balances" replace /> },
          { path: 'reports/subject-balances', element: <SubjectBalancePage /> },
          { path: 'reports/subject-ledger', element: <SubjectLedgerPage /> },
          { path: 'reports/reconciliation', element: <ReconciliationPage /> },
          { path: 'reports/period-close', element: <PeriodClosePage /> },
          // 任务中心两页（P5-10）：/jobs 重定向到计划任务页
          { path: 'jobs', element: <Navigate to="/jobs/scheduled-jobs" replace /> },
          { path: 'jobs/scheduled-jobs', element: <ScheduledJobsPage /> },
          { path: 'jobs/batches', element: <BatchRunsPage /> },
        ],
      },
      { path: '*', element: <Navigate to="/" replace /> },
    ],
  },
]);
