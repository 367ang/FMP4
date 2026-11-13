import { createHashRouter, Navigate } from 'react-router-dom'
import Layout from './Layout'
import Subjects from '@/pages/base/Subjects'
import ValueSets from '@/pages/base/ValueSets'
import VoucherTemplates from '@/pages/base/VoucherTemplates'
import Interfaces from '@/pages/ingestion/Interfaces'
import DataRules from '@/pages/ingestion/DataRules'
import FilterGroups from '@/pages/ingestion/FilterGroups'
import Mappings from '@/pages/ingestion/Mappings'
import ImportData from '@/pages/ingestion/ImportData'
import EventSources from '@/pages/engine/EventSources'
import Events from '@/pages/engine/Events'
import Classes from '@/pages/engine/Classes'
import EngineMappings from '@/pages/engine/EngineMappings'
import EventAccounting from '@/pages/posting/EventAccounting'
import ManualVouchers from '@/pages/posting/ManualVouchers'
import CloseCheck from '@/pages/posting/CloseCheck'
import Vouchers from '@/pages/reports/Vouchers'
import Ledger from '@/pages/reports/Ledger'
import Balances from '@/pages/reports/Balances'
import Reconciliation from '@/pages/reports/Reconciliation'
import ScheduledJobs from '@/pages/jobs/ScheduledJobs'

export const router = createHashRouter([
  {
    path: '/',
    element: <Layout />,
    children: [
      { index: true, element: <Navigate to="/posting/event-accounting" replace /> },
      { path: 'base/subjects', element: <Subjects /> },
      { path: 'base/value-sets', element: <ValueSets /> },
      { path: 'base/voucher-templates', element: <VoucherTemplates /> },
      { path: 'ingestion/interfaces', element: <Interfaces /> },
      { path: 'ingestion/data-rules', element: <DataRules /> },
      { path: 'ingestion/filter-groups', element: <FilterGroups /> },
      { path: 'ingestion/mappings', element: <Mappings /> },
      { path: 'ingestion/import-data', element: <ImportData /> },
      { path: 'engine/event-sources', element: <EventSources /> },
      { path: 'engine/events', element: <Events /> },
      { path: 'engine/classes', element: <Classes /> },
      { path: 'engine/mappings', element: <EngineMappings /> },
      { path: 'posting/event-accounting', element: <EventAccounting /> },
      { path: 'posting/manual-vouchers', element: <ManualVouchers /> },
      { path: 'posting/close-check', element: <CloseCheck /> },
      { path: 'reports/vouchers', element: <Vouchers /> },
      { path: 'reports/ledger', element: <Ledger /> },
      { path: 'reports/balances', element: <Balances /> },
      { path: 'reports/reconciliation', element: <Reconciliation /> },
      { path: 'jobs/scheduled', element: <ScheduledJobs /> },
      { path: '*', element: <Navigate to="/posting/event-accounting" replace /> },
    ],
  },
])
