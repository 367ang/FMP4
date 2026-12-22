import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { render, screen, waitFor } from '@testing-library/react';
import { MemoryRouter } from 'react-router-dom';
import { beforeEach, describe, expect, it, vi } from 'vitest';

import { httpClient } from '@/api/client';
import RulesPage from './RulesPage';

vi.mock('@/api/client', async (importOriginal) => {
  const actual = await importOriginal<typeof import('@/api/client')>();
  return {
    ...actual,
    httpClient: {
      get: vi.fn(),
      post: vi.fn(),
      put: vi.fn(),
      delete: vi.fn(),
      upload: vi.fn(),
    },
  };
});

const mockedGet = httpClient.get as unknown as ReturnType<typeof vi.fn>;

const COUNTS: Record<string, number> = {
  '/api/v1/event-sources': 5,
  '/api/v1/accounting-events': 4,
  '/api/v1/accounting-classes': 3,
  '/api/v1/filter-groups': 2,
  '/api/v1/mappings': 1,
};

function mockRulesGet() {
  mockedGet.mockImplementation((path: string) => {
    if (path in COUNTS) {
      return Promise.resolve({ total: COUNTS[path], page: 1, pageSize: 1, list: [] });
    }
    return Promise.reject(new Error(`未预期请求 ${path}`));
  });
}

function renderPage() {
  const queryClient = new QueryClient({ defaultOptions: { queries: { retry: false } } });
  return render(
    <QueryClientProvider client={queryClient}>
      <MemoryRouter>
        <RulesPage />
      </MemoryRouter>
    </QueryClientProvider>,
  );
}

beforeEach(() => {
  mockedGet.mockReset();
  mockRulesGet();
});

describe('RulesPage 会计引擎概览「配置链路图」', () => {
  it('五节点按顺序展示并显示各自对象总数', async () => {
    renderPage();
    await waitFor(() => expect(screen.getByTestId('rules-chain-event-sources')).toHaveTextContent('5'));

    const nodes = screen.getAllByTestId(/^rules-chain-/);
    expect(nodes.map((node) => node.getAttribute('data-testid'))).toEqual([
      'rules-chain-event-sources',
      'rules-chain-accounting-events',
      'rules-chain-accounting-classes',
      'rules-chain-filter-groups',
      'rules-chain-mappings',
    ]);
    const expected = ['5', '4', '3', '2', '1'];
    nodes.forEach((node, index) => expect(node).toHaveTextContent(expected[index]));
    expect(screen.getByText('事件来源')).toBeInTheDocument();
    expect(screen.getByText('会计分类与规则')).toBeInTheDocument();
    expect(screen.queryByText('建设中')).not.toBeInTheDocument();
  });

  it('五节点都是可点击的对应列表链接', async () => {
    renderPage();
    await screen.findByTestId('rules-chain-event-sources');
    expect(screen.getByTestId('rules-chain-event-sources')).toHaveAttribute('href', '/rules/event-sources');
    expect(screen.getByTestId('rules-chain-accounting-events')).toHaveAttribute('href', '/rules/accounting-events');
    expect(screen.getByTestId('rules-chain-accounting-classes')).toHaveAttribute('href', '/rules/accounting-classes');
    expect(screen.getByTestId('rules-chain-filter-groups')).toHaveAttribute('href', '/rules/filter-groups');
    expect(screen.getByTestId('rules-chain-mappings')).toHaveAttribute('href', '/rules/mappings');
  });

  it('不做待办数字与状态分布', async () => {
    renderPage();
    await screen.findByTestId('rules-chain-event-sources');
    expect(screen.queryByText(/待办/)).not.toBeInTheDocument();
    expect(screen.queryByText(/状态分布/)).not.toBeInTheDocument();
  });

  it('请求失败显示 ErrorAlert', async () => {
    mockedGet.mockRejectedValue(new Error('配置链路加载失败'));
    renderPage();
    expect(await screen.findByRole('alert')).toHaveTextContent('配置链路加载失败');
  });

  it('所有计数为 0 时五个节点显示 0', async () => {
    mockedGet.mockResolvedValue({ total: 0, page: 1, pageSize: 1, list: [] });
    renderPage();
    await waitFor(() => expect(screen.getByTestId('rules-chain-event-sources')).toHaveTextContent('0'));
    expect(screen.getByTestId('rules-chain-mappings')).toHaveTextContent('0');
  });
});
