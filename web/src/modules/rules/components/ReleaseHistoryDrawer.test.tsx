import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { fireEvent, render, screen } from '@testing-library/react';
import dayjs from 'dayjs';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

import ReleaseHistoryDrawer from './ReleaseHistoryDrawer';

// jsdom 未实现带伪元素参数的 getComputedStyle，而 rc-table 会用
// getComputedStyle(elt, '::-webkit-scrollbar') 探测滚动条宽度；此处忽略伪元素参数规避
const originalGetComputedStyle = window.getComputedStyle.bind(window);

function jsonResponse(body: unknown, status = 200): Response {
  return new Response(JSON.stringify(body), {
    status,
    headers: { 'Content-Type': 'application/json' },
  });
}

const releases = [
  {
    releaseId: 20,
    configType: 'filter_group',
    configId: 1,
    versionNo: 2,
    contentJson: '{"code":"PAY_ORDER_FILTER","name":"付款单筛选","logic":"AND","conditions":[]}',
    contentHash: 'b'.repeat(64),
    dependencyJson: '{"fields":[]}',
    effectiveFrom: '2026-01-01',
    effectiveTo: null,
    operator: 'zhangsan',
    createdAt: '2026-11-14T10:30:00+08:00',
  },
  {
    releaseId: 10,
    configType: 'filter_group',
    configId: 1,
    versionNo: 1,
    contentJson: '{"code":"PAY_ORDER_FILTER","name":"付款单筛选","logic":"OR","conditions":[]}',
    contentHash: 'a'.repeat(64),
    dependencyJson: '{"fields":[]}',
    effectiveFrom: '2026-01-01',
    effectiveTo: '2026-06-30',
    operator: 'lisi',
    createdAt: '2026-11-13T09:00:00+08:00',
  },
];

function renderDrawer(overrides: { open?: boolean } = {}) {
  const queryClient = new QueryClient({
    defaultOptions: { queries: { retry: false } },
  });
  return render(
    <QueryClientProvider client={queryClient}>
      <ReleaseHistoryDrawer
        configType="filter_group"
        configId={1}
        configLabel="PAY_ORDER_FILTER 付款单筛选"
        open={overrides.open ?? true}
        onClose={() => {}}
      />
    </QueryClientProvider>,
  );
}

describe('ReleaseHistoryDrawer 版本历史抽屉', () => {
  beforeEach(() => {
    window.getComputedStyle = ((elt: Element) => originalGetComputedStyle(elt)) as typeof window.getComputedStyle;
  });

  afterEach(() => {
    window.getComputedStyle = originalGetComputedStyle;
    vi.unstubAllGlobals();
  });

  it('渲染版本列表：版本号、内容哈希、操作人、创建时间与有效期', async () => {
    vi.stubGlobal('fetch', vi.fn(async () => jsonResponse(releases)));

    renderDrawer();

    expect(await screen.findByText(/版本历史/)).toBeInTheDocument();
    expect(await screen.findByText('v2')).toBeInTheDocument();
    expect(screen.getByText('v1')).toBeInTheDocument();
    expect(screen.getByText('b'.repeat(64))).toBeInTheDocument();
    expect(screen.getByText('zhangsan')).toBeInTheDocument();
    // 组件用 dayjs 转本地时区展示：CI（UTC）与本地（+08:00）不同，
    // 期望值按同一逻辑计算，保证断言时区无关
    const expectedCreatedAt = dayjs('2026-11-14T10:30:00+08:00').format('YYYY-MM-DD HH:mm:ss');
    expect(screen.getByText(expectedCreatedAt)).toBeInTheDocument();
    expect(screen.getByText('[2026-01-01, ∞)')).toBeInTheDocument();
  });

  it('最新版本（首条）高亮「当前版本」', async () => {
    vi.stubGlobal('fetch', vi.fn(async () => jsonResponse(releases)));

    renderDrawer();

    expect(await screen.findByText('当前版本')).toBeInTheDocument();
  });

  it('点击历史条目查看只读 JSON：格式化展示 contentJson，且无编辑输入框', async () => {
    vi.stubGlobal('fetch', vi.fn(async () => jsonResponse(releases)));

    renderDrawer();

    // 点击 v1 行查看其只读 JSON（v1 无「当前版本」标记，行文本唯一）
    fireEvent.click(await screen.findByText('v1'));

    const content = await screen.findByTestId('release-content-json');
    expect(content.textContent).toContain('"logic": "OR"');

    expect(screen.queryByRole('textbox')).not.toBeInTheDocument();
    expect(screen.queryByRole('textbox', { name: /JSON/ })).not.toBeInTheDocument();
  });
});
