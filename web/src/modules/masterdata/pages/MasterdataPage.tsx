import { useQuery } from '@tanstack/react-query';
import { Link } from 'react-router-dom';

import { httpClient, toApiError } from '@/api/client';
import type { components } from '@/api/schema';
import ErrorAlert from '@/components/ErrorAlert';
import PageShell from '@/components/PageShell';
import Panel from '@/components/Panel';

type SubjectTreeNode = components['schemas']['SubjectTreeNode'];
type CountPage =
  | components['schemas']['PageResponseSubjectResponse']
  | components['schemas']['PageResponseValueSetResponse']
  | components['schemas']['PageResponseVoucherTemplateResponse'];

async function count(path: string): Promise<number> {
  const response = await httpClient.get<CountPage>(path, { query: { page: 1, pageSize: 1 } });
  return response.total ?? 0;
}

function countLevels(tree: SubjectTreeNode[]): { level1: number; level2: number; level3: number } {
  let level1 = 0;
  let level2 = 0;
  let level3 = 0;
  const walk = (nodes: SubjectTreeNode[]) => {
    for (const node of nodes) {
      if (node.level === 1) level1 += 1;
      else if (node.level === 2) level2 += 1;
      else if (node.level === 3) level3 += 1;
      if (node.children) walk(node.children);
    }
  };
  walk(tree);
  return { level1, level2, level3 };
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

function MasterdataPage() {
  const subjectsQuery = useQuery({
    queryKey: ['masterdata-overview', 'subjects'],
    queryFn: () => count('/api/v1/subjects'),
  });
  const valueSetsQuery = useQuery({
    queryKey: ['masterdata-overview', 'value-sets'],
    queryFn: () => count('/api/v1/value-sets'),
  });
  const voucherTemplatesQuery = useQuery({
    queryKey: ['masterdata-overview', 'voucher-templates'],
    queryFn: () => count('/api/v1/voucher-templates'),
  });
  const treeQuery = useQuery({
    queryKey: ['masterdata-overview', 'subject-tree'],
    queryFn: () => httpClient.get<SubjectTreeNode[]>('/api/v1/subjects/tree'),
  });

  const levels = treeQuery.data ? countLevels(treeQuery.data) : null;

  return (
    <PageShell title="基础管理" description="基础管理概览：科目、值集、凭证表等主数据盘点。">
      <div style={{ display: 'grid', gridTemplateColumns: 'repeat(3, minmax(0, 1fr))', gap: 12 }}>
        <Panel title="科目" padded>
          {subjectsQuery.isError ? (
            <ErrorBlock error={subjectsQuery.error} />
          ) : (
            <Link to="/masterdata/subjects" style={{ color: 'inherit', textDecoration: 'none' }}>
              <span style={{ fontSize: 'var(--text-aux)', color: 'var(--fg-2)' }}>科目总数</span>
              <div className="num" data-testid="masterdata-subject-total" style={{ fontSize: 30, fontWeight: 600 }}>
                {subjectsQuery.isPending ? '…' : (subjectsQuery.data ?? 0)}
              </div>
            </Link>
          )}
          {treeQuery.isError ? <ErrorBlock error={treeQuery.error} /> : null}
          {treeQuery.isPending ? <span>加载中…</span> : null}
          {levels ? (
            <div className="num" style={{ display: 'flex', gap: 12, fontSize: 'var(--text-aux)', color: 'var(--fg-2)' }}>
              <span data-testid="masterdata-level-1">一级 {levels.level1}</span>
              <span data-testid="masterdata-level-2">二级 {levels.level2}</span>
              <span data-testid="masterdata-level-3">三级 {levels.level3}</span>
            </div>
          ) : null}
        </Panel>

        <Panel title="值集" padded>
          {valueSetsQuery.isError ? (
            <ErrorBlock error={valueSetsQuery.error} />
          ) : (
            <Link to="/masterdata/value-sets" style={{ color: 'inherit', textDecoration: 'none' }}>
              <span style={{ fontSize: 'var(--text-aux)', color: 'var(--fg-2)' }}>值集总数</span>
              <div className="num" data-testid="masterdata-value-set-total" style={{ fontSize: 30, fontWeight: 600 }}>
                {valueSetsQuery.isPending ? '…' : (valueSetsQuery.data ?? 0)}
              </div>
            </Link>
          )}
        </Panel>

        <Panel title="凭证表" padded>
          {voucherTemplatesQuery.isError ? (
            <ErrorBlock error={voucherTemplatesQuery.error} />
          ) : (
            <Link to="/masterdata/voucher-templates" style={{ color: 'inherit', textDecoration: 'none' }}>
              <span style={{ fontSize: 'var(--text-aux)', color: 'var(--fg-2)' }}>凭证表总数</span>
              <div className="num" data-testid="masterdata-voucher-template-total" style={{ fontSize: 30, fontWeight: 600 }}>
                {voucherTemplatesQuery.isPending ? '…' : (voucherTemplatesQuery.data ?? 0)}
              </div>
            </Link>
          )}
        </Panel>
      </div>

      <div className="fmp4-section">
        <h2 className="fmp4-section-title">常用入口</h2>
        <div style={{ display: 'flex', gap: 16, flexWrap: 'wrap' }}>
          <Link to="/masterdata/subjects">科目管理</Link>
          <Link to="/masterdata/value-sets">值集管理</Link>
          <Link to="/masterdata/voucher-templates">凭证表</Link>
          <Link to="/masterdata/subjects?import=1">初始化导入科目</Link>
        </div>
      </div>
    </PageShell>
  );
}

export default MasterdataPage;
