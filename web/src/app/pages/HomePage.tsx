import { useQuery } from '@tanstack/react-query';
import { Link } from 'react-router-dom';

import { httpClient, toApiError } from '@/api/client';
import type { components } from '@/api/schema';
import ErrorAlert from '@/components/ErrorAlert';
import PageShell from '@/components/PageShell';
import Panel from '@/components/Panel';

/** 首页六个一级菜单入口：按业务流顺序（数据引擎 → 会计引擎 → 账务处理 → 查询报表 → 任务中心 → 基础管理）。 */
const HOME_ENTRIES = [
  { to: '/ingestion', title: '数据引擎', description: '接口定义、数据规则、导入数据查看。' },
  { to: '/rules', title: '会计引擎', description: '事件来源、会计事件、分类与分录规则、条件组与映射定义。' },
  { to: '/accounting', title: '账务处理', description: '事件账务、手工凭证、凭证查询。' },
  { to: '/reports', title: '查询报表', description: '科目余额表、科目明细账、业财对账、关账检查。' },
  { to: '/jobs', title: '任务中心', description: '计划任务、运行日志与批次。' },
  { to: '/masterdata', title: '基础管理', description: '科目、值集、凭证表等基础主数据。' },
] as const;

type CountPage =
  | components['schemas']['PageResponseVoucherListResponse']
  | components['schemas']['PageResponseIngestBatchSummaryResponse'];

async function count(path: string, query: Record<string, string | number | undefined>): Promise<number> {
  const response = await httpClient.get<CountPage>(path, {
    query: { ...query, page: 1, pageSize: 1 },
  });
  return response.total ?? 0;
}

/** P6 首页：全站待办数字（三个）＋六个一级菜单入口卡。 */
function HomePage() {
  const pendingVouchers = useQuery({
    queryKey: ['home-overview', 'pending-vouchers'],
    queryFn: () => count('/api/v1/vouchers', { reviewStatus: 'PENDING' }),
  });
  const pendingBatches = useQuery({
    queryKey: ['home-overview', 'pending-batches'],
    queryFn: () => count('/api/v1/ingestion/batches', { status: 'VALIDATED' }),
  });
  const failedBatches = useQuery({
    queryKey: ['home-overview', 'failed-batches'],
    queryFn: () => count('/api/v1/ingestion/batches', { status: 'SYNC_FAILED' }),
  });

  const todos = [
    {
      key: 'pending-vouchers',
      label: '待复核手工凭证',
      to: '/accounting/vouchers?reviewStatus=PENDING',
      query: pendingVouchers,
    },
    {
      key: 'pending-batches',
      label: '待同步批次',
      to: '/ingestion/import-view?bStatus=VALIDATED',
      query: pendingBatches,
    },
    {
      key: 'failed-batches',
      label: '同步失败批次',
      to: '/ingestion/import-view?bStatus=SYNC_FAILED',
      query: failedBatches,
    },
  ] as const;

  return (
    <PageShell
      title="首页"
      description="FMP4 会计中台 · 一期 P0 核算能力闭环（配置 → 数据引擎 → 会计引擎 → 账务处理 → 查询报表）。"
    >
      <div className="fmp4-section">
        <h2 className="fmp4-section-title">全站待办</h2>
        <div style={{ display: 'grid', gridTemplateColumns: 'repeat(3, minmax(0, 1fr))', gap: 12 }}>
          {todos.map((todo) => {
            const { query } = todo;
            if (query.isError) {
              const error = toApiError(query.error);
              return (
                <div key={todo.key}>
                  <ErrorAlert
                    code={error.code}
                    message={error.message}
                    details={error.details ?? undefined}
                    traceId={error.traceId ?? undefined}
                  />
                </div>
              );
            }
            return (
              <Link
                key={todo.key}
                to={todo.to}
                data-testid={`home-todo-${todo.key}`}
                style={{
                  display: 'flex',
                  flexDirection: 'column',
                  gap: 8,
                  padding: '16px 18px',
                  border: '1px solid var(--border)',
                  borderRadius: 'var(--radius)',
                  background: 'var(--panel)',
                  color: 'inherit',
                  textDecoration: 'none',
                }}
              >
                <span style={{ fontSize: 'var(--text-data)', color: 'var(--fg-2)' }}>{todo.label}</span>
                <span className="num" style={{ fontSize: 30, fontWeight: 600, lineHeight: 1.2 }}>
                  {query.isPending ? '…' : (query.data ?? 0)}
                </span>
              </Link>
            );
          })}
        </div>
      </div>

      <div className="fmp4-section">
        <h2 className="fmp4-section-title">一级菜单入口</h2>
        <Panel padded>
          <div style={{ display: 'grid', gridTemplateColumns: 'repeat(3, minmax(0, 1fr))', gap: 12 }}>
            {HOME_ENTRIES.map((entry) => (
              <Link
                key={entry.to}
                to={entry.to}
                data-testid={`home-entry-${entry.title}`}
                style={{
                  display: 'flex',
                  flexDirection: 'column',
                  gap: 6,
                  padding: '14px 16px',
                  border: '1px solid var(--border)',
                  borderRadius: 'var(--radius)',
                  background: 'var(--bg-subtle)',
                  color: 'inherit',
                  textDecoration: 'none',
                }}
              >
                <span style={{ fontSize: 'var(--text-section)', fontWeight: 600 }}>{entry.title}</span>
                <span style={{ fontSize: 'var(--text-aux)', color: 'var(--fg-2)', lineHeight: 1.6 }}>
                  {entry.description}
                </span>
              </Link>
            ))}
          </div>
        </Panel>
      </div>
    </PageShell>
  );
}

export default HomePage;
