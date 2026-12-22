import { useQuery } from '@tanstack/react-query';
import { Table, Typography } from 'antd';
import type { TableProps } from 'antd';
import dayjs from 'dayjs';
import { Link } from 'react-router-dom';

import { httpClient, toApiError } from '@/api/client';
import type { components } from '@/api/schema';
import ErrorAlert from '@/components/ErrorAlert';
import PageShell from '@/components/PageShell';
import Panel from '@/components/Panel';
import StatusTag, { STATUS_DICTIONARY } from '@/components/StatusTag';

type VoucherRow = components['schemas']['VoucherListResponse'];
type VoucherPage = components['schemas']['PageResponseVoucherListResponse'];

const RECENT_COLUMNS: TableProps<VoucherRow>['columns'] = [
  {
    title: '凭证号',
    dataIndex: 'voucher_no',
    key: 'voucher_no',
    render: (value: string) => <Typography.Text copyable={{ text: value }}>{value}</Typography.Text>,
  },
  { title: '会计日期', dataIndex: 'accounting_date', key: 'accounting_date' },
  {
    title: '摘要',
    dataIndex: 'summary',
    key: 'summary',
    render: (value: string | null | undefined) =>
      value ? (
        <Typography.Text ellipsis={{ tooltip: true }} style={{ maxWidth: '100%' }}>
          {value}
        </Typography.Text>
      ) : (
        '—'
      ),
  },
  {
    title: '来源',
    dataIndex: 'source_type',
    key: 'source_type',
    align: 'center',
    render: (value: string) => <StatusTag status={value} />,
  },
  {
    title: '复核状态',
    dataIndex: 'review_status',
    key: 'review_status',
    align: 'center',
    render: (value: string) => <StatusTag kind="review" status={value} />,
  },
];

async function count(path: string, query: Record<string, string | number | undefined>): Promise<number> {
  const response = await httpClient.get<VoucherPage>(path, {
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

interface ReviewStatusCounts {
  pending: number;
  approved: number;
  rejected: number;
}

function ReviewDistribution({ data }: { data: ReviewStatusCounts }) {
  const total = data.pending + data.approved + data.rejected;
  if (total === 0) {
    return <p style={{ margin: 0, color: 'var(--fg-3)', fontSize: 'var(--text-data)' }}>暂无复核状态数据</p>;
  }
  const segments = [
    { key: 'pending', count: data.pending, status: 'PENDING' },
    { key: 'approved', count: data.approved, status: 'APPROVED' },
    { key: 'rejected', count: data.rejected, status: 'REJECTED' },
  ].map((segment) => {
    const meta = STATUS_DICTIONARY[`review:${segment.status}`];
    const tone = meta?.tone ?? 'muted';
    return {
      ...segment,
      label: meta?.label ?? segment.status,
      color: `var(--${tone})`,
      percent: Math.round((segment.count * 100) / total),
      width: `${(segment.count * 100) / total}%`,
    };
  });

  const ariaLabel = `复核状态分布：${segments
    .map((segment) => `${segment.label} ${segment.count} 张（${segment.percent}%）`)
    .join('，')}`;

  return (
    <div>
      <div
        role="img"
        aria-label={ariaLabel}
        style={{ display: 'flex', height: 16, overflow: 'hidden', borderRadius: 4, background: 'var(--bg-subtle)' }}
      >
        {segments.map((segment) => (
          <div key={segment.key} title={`${segment.label} ${segment.count} 张`} style={{ width: segment.width, background: segment.color }} />
        ))}
      </div>
      <ul className="fmp4-overview-legend" style={{ display: 'flex', flexWrap: 'wrap', gap: 16, margin: '12px 0 0', padding: 0, listStyle: 'none' }}>
        {segments.map((segment) => (
          <li key={segment.key}>
            <Link
              to={`/accounting/vouchers?reviewStatus=${segment.status}`}
              style={{ display: 'inline-flex', alignItems: 'center', gap: 6, color: 'var(--fg)', textDecoration: 'none' }}
            >
              <span aria-hidden="true" style={{ width: 8, height: 8, borderRadius: 2, background: segment.color, display: 'inline-block' }} />
              <StatusTag kind="review" status={segment.status} />
               <strong className="num">{segment.count}</strong> 张（{segment.percent}%）
            </Link>
          </li>
        ))}
      </ul>
    </div>
  );
}

function DailyPendingBars({ days, values }: { days: string[]; values: number[] }) {
  const max = Math.max(...values, 1);
  const ariaLabel = `近 7 日待复核分布：${days
    .map((day, index) => `${day} ${values[index] ?? 0} 张`)
    .join('，')}`;
  return (
    <div role="img" aria-label={ariaLabel} style={{ display: 'flex', alignItems: 'flex-end', gap: 12, height: 150 }}>
      {days.map((day, index) => {
        const value = values[index] ?? 0;
        return (
          <div key={day} style={{ flex: 1, display: 'flex', flexDirection: 'column', alignItems: 'center', gap: 4 }}>
            <span className="num" style={{ fontSize: 'var(--text-aux)' }}>{value}</span>
            <div
              aria-hidden="true"
              style={{
                width: '72%',
                height: `${Math.max((value / max) * 100, value > 0 ? 4 : 0)}px`,
                minHeight: value > 0 ? 4 : 0,
                background: 'var(--accent)',
                borderRadius: '2px 2px 0 0',
              }}
            />
            <span style={{ fontSize: 'var(--text-hint)', color: 'var(--fg-3)' }}>{day.slice(5)}</span>
          </div>
        );
      })}
    </div>
  );
}

function AccountingPage() {
  const days = Array.from({ length: 7 }, (_, index) =>
    dayjs().subtract(6 - index, 'day').format('YYYY-MM-DD'),
  );
  const monthFrom = dayjs().startOf('month').format('YYYY-MM-DD');
  const monthTo = dayjs().endOf('month').format('YYYY-MM-DD');

  const statusQuery = useQuery({
    queryKey: ['accounting-overview', 'review-status'],
    queryFn: async (): Promise<ReviewStatusCounts> => {
      const [pending, approved, rejected] = await Promise.all([
        count('/api/v1/vouchers', { reviewStatus: 'PENDING' }),
        count('/api/v1/vouchers', { reviewStatus: 'APPROVED' }),
        count('/api/v1/vouchers', { reviewStatus: 'REJECTED' }),
      ]);
      return { pending, approved, rejected };
    },
  });

  const monthQuery = useQuery({
    queryKey: ['accounting-overview', 'month', monthFrom, monthTo],
    queryFn: async () => {
      const [total, effective, inactive] = await Promise.all([
        count('/api/v1/vouchers', { dateFrom: monthFrom, dateTo: monthTo }),
        count('/api/v1/vouchers', { dateFrom: monthFrom, dateTo: monthTo, effectiveStatus: 'EFFECTIVE' }),
        count('/api/v1/vouchers', { dateFrom: monthFrom, dateTo: monthTo, effectiveStatus: 'INACTIVE' }),
      ]);
      return { total, effective, inactive };
    },
  });

  const dailyQuery = useQuery({
    queryKey: ['accounting-overview', 'daily', ...days],
    queryFn: () =>
      Promise.all(
        days.map((day) => count('/api/v1/vouchers', { reviewStatus: 'PENDING', dateFrom: day, dateTo: day })),
      ),
  });

  const recentQuery = useQuery({
    queryKey: ['accounting-overview', 'recent-pending'],
    queryFn: () =>
      httpClient.get<VoucherPage>('/api/v1/vouchers', {
        query: { reviewStatus: 'PENDING', sortField: 'accountingDate', sortOrder: 'desc', page: 1, pageSize: 5 },
      }),
  });

  return (
    <PageShell title="账务处理" description="账务处理概览：待复核手工凭证、复核状态分布与本月凭证。">
      <div className="fmp4-section">
        <h2 className="fmp4-section-title">待复核作业台</h2>
        {statusQuery.isError ? (
          <ErrorBlock error={statusQuery.error} />
        ) : (
          <div style={{ display: 'grid', gridTemplateColumns: 'repeat(2, minmax(0, 1fr))', gap: 12 }}>
            <Link
              to="/accounting/vouchers?reviewStatus=PENDING"
              data-testid="accounting-pending-link"
              style={{ padding: '16px 18px', border: '1px solid var(--border)', borderRadius: 'var(--radius)', color: 'inherit', textDecoration: 'none' }}
            >
              <span style={{ fontSize: 'var(--text-data)', color: 'var(--fg-2)' }}>待复核手工凭证</span>
              <div className="num" style={{ fontSize: 30, fontWeight: 600 }}>
                {statusQuery.isPending ? '…' : (statusQuery.data?.pending ?? 0)}
              </div>
            </Link>
            <Link
              to="/accounting/vouchers?reviewStatus=REJECTED"
              data-testid="accounting-rejected-link"
              style={{ padding: '16px 18px', border: '1px solid var(--border)', borderRadius: 'var(--radius)', color: 'inherit', textDecoration: 'none' }}
            >
              <span style={{ fontSize: 'var(--text-data)', color: 'var(--fg-2)' }}>已驳回待修改</span>
              <div className="num" style={{ fontSize: 30, fontWeight: 600 }}>
                {statusQuery.isPending ? '…' : (statusQuery.data?.rejected ?? 0)}
              </div>
            </Link>
          </div>
        )}
      </div>

      <Panel title="复核状态分布" extra="当前需复核凭证（张）" padded>
        {statusQuery.isError ? <ErrorBlock error={statusQuery.error} /> : null}
        {statusQuery.isPending ? <span>加载中…</span> : null}
        {statusQuery.data ? <ReviewDistribution data={statusQuery.data} /> : null}
      </Panel>

      <Panel title="近 7 日待复核分布" extra="按会计日期（张）" padded>
        {dailyQuery.isError ? <ErrorBlock error={dailyQuery.error} /> : null}
        {dailyQuery.isPending ? <span>加载中…</span> : null}
        {dailyQuery.data ? <DailyPendingBars days={days} values={dailyQuery.data} /> : null}
      </Panel>

      <Panel title="本月凭证" padded>
        {monthQuery.isError ? (
          <ErrorBlock error={monthQuery.error} />
        ) : monthQuery.isPending ? (
          <span>加载中…</span>
        ) : (
          <div style={{ display: 'grid', gridTemplateColumns: 'repeat(3, minmax(0, 1fr))', gap: 12 }}>
            <div>
              <div style={{ fontSize: 'var(--text-aux)', color: 'var(--fg-2)' }}>本月凭证总数</div>
              <div className="num" data-testid="accounting-month-total" style={{ fontSize: 24, fontWeight: 600 }}>
                {monthQuery.data?.total ?? 0}
              </div>
            </div>
            <div>
              <div style={{ fontSize: 'var(--text-aux)', color: 'var(--fg-2)' }}>已生效</div>
              <div className="num" data-testid="accounting-month-effective" style={{ fontSize: 24, fontWeight: 600 }}>
                {monthQuery.data?.effective ?? 0}
              </div>
            </div>
            <div>
              <div style={{ fontSize: 'var(--text-aux)', color: 'var(--fg-2)' }}>未生效</div>
              <div className="num" data-testid="accounting-month-inactive" style={{ fontSize: 24, fontWeight: 600 }}>
                {monthQuery.data?.inactive ?? 0}
              </div>
            </div>
          </div>
        )}
      </Panel>

      <Panel title="最近 5 张待复核手工凭证" padded>
        {recentQuery.isError ? <ErrorBlock error={recentQuery.error} /> : null}
        <Table<VoucherRow>
          size="small"
          rowKey="id"
          loading={recentQuery.isPending}
          columns={RECENT_COLUMNS}
          dataSource={recentQuery.data?.list ?? []}
          pagination={false}
        />
      </Panel>

      <div className="fmp4-section">
        <h2 className="fmp4-section-title">二级入口</h2>
        <div style={{ display: 'flex', gap: 16, flexWrap: 'wrap' }}>
          <Link to="/accounting/manual-vouchers">手工凭证</Link>
          <Link to="/accounting/vouchers">凭证查询</Link>
          <Link to="/accounting/event-accounting">事件账务</Link>
        </div>
      </div>
    </PageShell>
  );
}

export default AccountingPage;
