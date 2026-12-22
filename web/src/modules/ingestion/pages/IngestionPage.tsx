import { useQuery } from '@tanstack/react-query';
import { Table } from 'antd';
import type { TableProps } from 'antd';
import dayjs from 'dayjs';
import { Link } from 'react-router-dom';

import { httpClient, toApiError } from '@/api/client';
import type { components } from '@/api/schema';
import ErrorAlert from '@/components/ErrorAlert';
import PageShell from '@/components/PageShell';
import Panel from '@/components/Panel';
import StatusTag, { STATUS_DICTIONARY } from '@/components/StatusTag';

type BatchSummaryRow = components['schemas']['IngestBatchSummaryResponse'];
type BatchPage = components['schemas']['PageResponseIngestBatchSummaryResponse'];
type CountPage =
  | BatchPage
  | components['schemas']['PageResponseInterfaceDefResponse']
  | components['schemas']['PageResponseDataRuleResponse'];

const BATCH_STATUSES = ['VALIDATED', 'REJECTED', 'SYNCED', 'SYNC_FAILED'] as const;
type BatchStatus = (typeof BATCH_STATUSES)[number];

const RECENT_COLUMNS: TableProps<BatchSummaryRow>['columns'] = [
  { title: '批次 ID', dataIndex: 'batchId', key: 'batchId' },
  { title: '接口', dataIndex: 'interfaceCode', key: 'interfaceCode' },
  {
    title: '状态',
    dataIndex: 'status',
    key: 'status',
    align: 'center',
    render: (value: string) => <StatusTag status={value} />,
  },
  { title: '行数', dataIndex: 'lineCount', key: 'lineCount' },
  { title: '接收时间', dataIndex: 'receivedAt', key: 'receivedAt' },
];

async function count(path: string, query: Record<string, string | number | undefined>): Promise<number> {
  const response = await httpClient.get<CountPage>(path, {
    query: { ...query, page: 1, pageSize: 1 },
  });
  return response.total ?? 0;
}

function ErrorBlock({ error }: { error: unknown }) {
  const apiError = toApiError(error);
  return (
    <ErrorAlert
      code={apiError.code}
      message={apiError.message}
      details={apiError.details ?? undefined}
      traceId={apiError.traceId ?? undefined}
    />
  );
}

function BatchStatusDistribution({ counts }: { counts: Record<BatchStatus, number> }) {
  const total = BATCH_STATUSES.reduce((sum, item) => sum + counts[item], 0);
  if (total === 0) {
    return <p style={{ margin: 0, color: 'var(--fg-3)', fontSize: 'var(--text-data)' }}>暂无批次数据</p>;
  }
  const labelOf = (status: BatchStatus) => STATUS_DICTIONARY[status]?.label ?? status;
  return (
    <div>
      <div
        role="img"
        aria-label={`近 7 日批次状态分布：${BATCH_STATUSES.map((item) => `${labelOf(item)} ${counts[item]} 个`).join('，')}`}
        style={{ display: 'flex', flexDirection: 'column', gap: 10 }}
      >
        {BATCH_STATUSES.map((item) => {
          const countValue = counts[item];
          const tone = STATUS_DICTIONARY[item]?.tone ?? 'muted';
          return (
            <div key={item} style={{ display: 'flex', alignItems: 'center', gap: 8 }}>
              <span style={{ width: 120, fontSize: 'var(--text-aux)', color: 'var(--fg-2)' }}>
                <StatusTag status={item} />
              </span>
              <div style={{ flex: 1, height: 10, background: 'var(--bg-subtle)', borderRadius: 3 }}>
                <div style={{ width: `${(countValue * 100) / total}%`, height: '100%', background: `var(--${tone})`, borderRadius: 3 }} />
              </div>
              <span className="num" style={{ width: 70, textAlign: 'right', fontSize: 'var(--text-aux)' }}>
                {countValue} 个
              </span>
            </div>
          );
        })}
      </div>
    </div>
  );
}

function IngestionPage() {
  const periodFrom = dayjs().subtract(6, 'day').format('YYYY-MM-DD');
  const periodTo = dayjs().format('YYYY-MM-DD');

  const allCountsQuery = useQuery({
    queryKey: ['ingestion-overview', 'status-counts'],
    queryFn: async (): Promise<Record<BatchStatus, number>> => {
      const values = await Promise.all(
        BATCH_STATUSES.map((item) => count('/api/v1/ingestion/batches', { status: item })),
      );
      return {
        VALIDATED: values[0] ?? 0,
        REJECTED: values[1] ?? 0,
        SYNCED: values[2] ?? 0,
        SYNC_FAILED: values[3] ?? 0,
      };
    },
  });

  const distributionQuery = useQuery({
    queryKey: ['ingestion-overview', 'status-distribution', periodFrom, periodTo],
    queryFn: async (): Promise<Record<BatchStatus, number>> => {
      const values = await Promise.all(
        BATCH_STATUSES.map((item) =>
          count('/api/v1/ingestion/batches', {
            status: item,
            receivedFrom: periodFrom,
            receivedTo: periodTo,
          }),
        ),
      );
      return {
        VALIDATED: values[0] ?? 0,
        REJECTED: values[1] ?? 0,
        SYNCED: values[2] ?? 0,
        SYNC_FAILED: values[3] ?? 0,
      };
    },
  });

  const recentQuery = useQuery({
    queryKey: ['ingestion-overview', 'recent-batches'],
    queryFn: () =>
      httpClient.get<BatchPage>('/api/v1/ingestion/batches', {
        query: { page: 1, pageSize: 5 },
      }),
  });

  const configQuery = useQuery({
    queryKey: ['ingestion-overview', 'config-counts'],
    queryFn: async () => {
      const [interfaces, dataRules] = await Promise.all([
        count('/api/v1/interfaces', {}),
        count('/api/v1/data-rules', {}),
      ]);
      return { interfaces, dataRules };
    },
  });

  const statusCount = (status: BatchStatus) => allCountsQuery.data?.[status];

  return (
    <PageShell title="数据引擎" description="数据引擎概览：接入运行看板，看批次状态与最近接收。">
      <div className="fmp4-section">
        <h2 className="fmp4-section-title">接入待办</h2>
        {allCountsQuery.isError ? (
          <ErrorBlock error={allCountsQuery.error} />
        ) : (
          <div style={{ display: 'grid', gridTemplateColumns: 'repeat(2, minmax(0, 1fr))', gap: 12 }}>
            <Link
              to="/ingestion/import-view?bStatus=VALIDATED"
              data-testid="ingestion-validated-link"
              style={{ padding: '16px 18px', border: '1px solid var(--border)', borderRadius: 'var(--radius)', color: 'inherit', textDecoration: 'none' }}
            >
              <span style={{ fontSize: 'var(--text-data)', color: 'var(--fg-2)' }}>待同步批次</span>
              <div className="num" style={{ fontSize: 30, fontWeight: 600 }}>
                {allCountsQuery.isPending ? '…' : (statusCount('VALIDATED') ?? 0)}
              </div>
            </Link>
            <Link
              to="/ingestion/import-view?bStatus=SYNC_FAILED"
              data-testid="ingestion-failed-link"
              style={{ padding: '16px 18px', border: '1px solid var(--border)', borderRadius: 'var(--radius)', color: 'inherit', textDecoration: 'none' }}
            >
              <span style={{ fontSize: 'var(--text-data)', color: 'var(--fg-2)' }}>同步失败批次</span>
              <div className="num" style={{ fontSize: 30, fontWeight: 600 }}>
                {allCountsQuery.isPending ? '…' : (statusCount('SYNC_FAILED') ?? 0)}
              </div>
            </Link>
          </div>
        )}
      </div>

      <Panel title="近 7 日批次状态分布" extra={`${periodFrom} ～ ${periodTo}（个）`} padded>
        {distributionQuery.isError ? <ErrorBlock error={distributionQuery.error} /> : null}
        {distributionQuery.isPending ? <span>加载中…</span> : null}
        {distributionQuery.data ? <BatchStatusDistribution counts={distributionQuery.data} /> : null}
      </Panel>

      <Panel title="最近 5 个接收批次" padded>
        {recentQuery.isError ? <ErrorBlock error={recentQuery.error} /> : null}
        <Table<BatchSummaryRow>
          size="small"
          rowKey="batchId"
          loading={recentQuery.isPending}
          columns={RECENT_COLUMNS}
          dataSource={recentQuery.data?.list ?? []}
          pagination={false}
        />
      </Panel>

      <Panel title="配置规模" padded>
        {configQuery.isError ? (
          <ErrorBlock error={configQuery.error} />
        ) : configQuery.isPending ? (
          <span>加载中…</span>
        ) : (
          <div style={{ display: 'grid', gridTemplateColumns: 'repeat(2, minmax(0, 1fr))', gap: 12 }}>
            <div>
              <div style={{ fontSize: 'var(--text-aux)', color: 'var(--fg-2)' }}>接口定义</div>
              <div className="num" data-testid="ingestion-interface-count" style={{ fontSize: 24, fontWeight: 600 }}>
                {configQuery.data?.interfaces ?? 0}
              </div>
            </div>
            <div>
              <div style={{ fontSize: 'var(--text-aux)', color: 'var(--fg-2)' }}>数据规则</div>
              <div className="num" data-testid="ingestion-rule-count" style={{ fontSize: 24, fontWeight: 600 }}>
                {configQuery.data?.dataRules ?? 0}
              </div>
            </div>
          </div>
        )}
      </Panel>

      <div className="fmp4-section">
        <h2 className="fmp4-section-title">二级入口</h2>
        <div style={{ display: 'flex', gap: 16, flexWrap: 'wrap' }}>
          <Link to="/ingestion/interfaces">接口定义</Link>
          <Link to="/ingestion/data-rules">数据规则</Link>
          <Link to="/ingestion/import-view">导入数据</Link>
        </div>
      </div>
    </PageShell>
  );
}

export default IngestionPage;
