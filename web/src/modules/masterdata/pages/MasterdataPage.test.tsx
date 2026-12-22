import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { render, screen, waitFor } from '@testing-library/react';
import { MemoryRouter } from 'react-router-dom';
import { beforeEach, describe, expect, it, vi } from 'vitest';

import { httpClient } from '@/api/client';
import MasterdataPage from './MasterdataPage';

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

const tree = [
  { id: 1, level: 1, children: [{ id: 2, level: 2, children: [{ id: 3, level: 3, children: [] }] }] },
  { id: 4, level: 1, children: [{ id: 5, level: 2, children: [] }] },
];

function mockMasterdataGet() {
  mockedGet.mockImplementation((path: string) => {
    if (path === '/api/v1/subjects') return Promise.resolve({ total: 6, page: 1, pageSize: 1, list: [] });
    if (path === '/api/v1/value-sets') return Promise.resolve({ total: 4, page: 1, pageSize: 1, list: [] });
    if (path === '/api/v1/voucher-templates') return Promise.resolve({ total: 2, page: 1, pageSize: 1, list: [] });
    if (path === '/api/v1/subjects/tree') return Promise.resolve(tree);
    return Promise.reject(new Error(`未预期请求 ${path}`));
  });
}

function renderPage() {
  const queryClient = new QueryClient({ defaultOptions: { queries: { retry: false } } });
  return render(
    <QueryClientProvider client={queryClient}>
      <MemoryRouter>
        <MasterdataPage />
      </MemoryRouter>
    </QueryClientProvider>,
  );
}

beforeEach(() => {
  mockedGet.mockReset();
  mockMasterdataGet();
});

describe('MasterdataPage 基础管理概览「主数据盘点」', () => {
  it('显示科目、值集、凭证表总数与科目层级分布', async () => {
    renderPage();
    await waitFor(() => expect(screen.getByTestId('masterdata-subject-total')).toHaveTextContent('6'));
    expect(screen.getByTestId('masterdata-value-set-total')).toHaveTextContent('4');
    expect(screen.getByTestId('masterdata-voucher-template-total')).toHaveTextContent('2');
    expect(screen.getByTestId('masterdata-level-1')).toHaveTextContent('一级 2');
    expect(screen.getByTestId('masterdata-level-2')).toHaveTextContent('二级 2');
    expect(screen.getByTestId('masterdata-level-3')).toHaveTextContent('三级 1');
  });

  it('三个资源块各有直达入口，并有初始化导入科目入口', async () => {
    renderPage();
    await waitFor(() => expect(screen.getByTestId('masterdata-subject-total')).toHaveTextContent('6'));
    expect(screen.getByText('科目总数').closest('a')).toHaveAttribute('href', '/masterdata/subjects');
    expect(screen.getByText('值集总数').closest('a')).toHaveAttribute('href', '/masterdata/value-sets');
    expect(screen.getByText('凭证表总数').closest('a')).toHaveAttribute('href', '/masterdata/voucher-templates');
    expect(screen.getByRole('link', { name: '初始化导入科目' })).toHaveAttribute(
      'href',
      '/masterdata/subjects?import=1',
    );
  });

  it('不显示待办数字，且无「建设中」', async () => {
    renderPage();
    await screen.findByTestId('masterdata-subject-total');
    expect(screen.queryByText(/待办/)).not.toBeInTheDocument();
    expect(screen.queryByText('建设中')).not.toBeInTheDocument();
  });

  it('请求失败显示 ErrorAlert', async () => {
    mockedGet.mockRejectedValue(new Error('主数据加载失败'));
    renderPage();
    expect((await screen.findAllByRole('alert')).length).toBeGreaterThan(0);
    expect(screen.getAllByText('主数据加载失败').length).toBeGreaterThan(0);
  });

  it('所有计数为 0 时显示 0', async () => {
    mockedGet.mockImplementation((path: string) => {
      if (path === '/api/v1/subjects/tree') return Promise.resolve([]);
      return Promise.resolve({ total: 0, page: 1, pageSize: 1, list: [] });
    });
    renderPage();
    await waitFor(() => expect(screen.getByTestId('masterdata-subject-total')).toHaveTextContent('0'));
    expect(screen.getByTestId('masterdata-value-set-total')).toHaveTextContent('0');
    expect(screen.getByTestId('masterdata-level-1')).toHaveTextContent('一级 0');
  });
});
