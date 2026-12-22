import { useQuery } from '@tanstack/react-query';
import { Link } from 'react-router-dom';

import { httpClient, toApiError } from '@/api/client';
import type { components } from '@/api/schema';
import ErrorAlert from '@/components/ErrorAlert';
import PageShell from '@/components/PageShell';
import Panel from '@/components/Panel';

const CHAIN = [
  { key: 'event-sources', title: '事件来源', api: '/api/v1/event-sources', to: '/rules/event-sources' },
  { key: 'accounting-events', title: '会计事件', api: '/api/v1/accounting-events', to: '/rules/accounting-events' },
  { key: 'accounting-classes', title: '会计分类与规则', api: '/api/v1/accounting-classes', to: '/rules/accounting-classes' },
  { key: 'filter-groups', title: '条件组', api: '/api/v1/filter-groups', to: '/rules/filter-groups' },
  { key: 'mappings', title: '映射定义', api: '/api/v1/mappings', to: '/rules/mappings' },
] as const;

type CountPage =
  | components['schemas']['PageResponseEventSourceResponse']
  | components['schemas']['PageResponseAccountingEventResponse']
  | components['schemas']['PageResponseAccountingClassResponse']
  | components['schemas']['PageResponseFilterGroupResponse']
  | components['schemas']['PageResponseMappingDefResponse'];

async function count(path: string): Promise<number> {
  const response = await httpClient.get<CountPage>(path, { query: { page: 1, pageSize: 1 } });
  return response.total ?? 0;
}

function RulesPage() {
  const countsQuery = useQuery({
    queryKey: ['rules-overview', 'chain-counts'],
    queryFn: () => Promise.all(CHAIN.map((node) => count(node.api))),
  });

  const apiError = countsQuery.isError ? toApiError(countsQuery.error) : null;

  return (
    <PageShell title="会计引擎" description="会计引擎概览：从事件来源到映射定义的配置链路。">
      <div className="fmp4-section">
        <h2 className="fmp4-section-title">配置链路</h2>
        {apiError ? (
          <ErrorAlert
            code={apiError.code}
            message={apiError.message}
            details={apiError.details ?? undefined}
            traceId={apiError.traceId ?? undefined}
          />
        ) : null}
        {countsQuery.isPending ? <span>加载中…</span> : null}
        {countsQuery.data ? (
          <Panel padded>
            <div
              aria-label="配置链路：事件来源 → 会计事件 → 会计分类与规则 → 条件组 → 映射定义"
              style={{ display: 'grid', gridTemplateColumns: 'repeat(5, minmax(0, 1fr))', gap: 8, alignItems: 'stretch' }}
            >
              {CHAIN.map((node, index) => (
                <div key={node.key} style={{ display: 'flex', alignItems: 'center', gap: 4 }}>
                  <Link
                    to={node.to}
                    data-testid={`rules-chain-${node.key}`}
                    style={{ flex: 1, padding: '14px 12px', border: '1px solid var(--border)', borderRadius: 'var(--radius)', color: 'inherit', textDecoration: 'none', textAlign: 'center' }}
                  >
                    <span style={{ display: 'block', fontSize: 'var(--text-data)', fontWeight: 600 }}>{node.title}</span>
                    <strong className="num" style={{ display: 'block', fontSize: 24, marginTop: 4 }}>
                      {countsQuery.data[index] ?? 0}
                    </strong>
                    <span style={{ display: 'block', fontSize: 'var(--text-aux)', color: 'var(--fg-3)' }}>个对象</span>
                  </Link>
                  {index < CHAIN.length - 1 ? <span aria-hidden="true" style={{ color: 'var(--fg-3)' }}>→</span> : null}
                </div>
              ))}
            </div>
          </Panel>
        ) : null}
      </div>
    </PageShell>
  );
}

export default RulesPage;
