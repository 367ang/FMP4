import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { render, screen, waitFor, within } from '@testing-library/react';
import { MemoryRouter } from 'react-router-dom';
import { beforeEach, describe, expect, it, vi } from 'vitest';

import { httpClient } from '@/api/client';
import HomePage from './HomePage';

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

const TOTALS: Record<string, number> = {
  'voucher:PENDING': 7,
  'batch:VALIDATED': 3,
  'batch:SYNC_FAILED': 2,
};

function mockCounts(overrides: Partial<Record<'pending' | 'validated' | 'failed', number>> = {}) {
  mockedGet.mockImplementation((path: string, options?: { query?: Record<string, unknown> }) => {
    const query = options?.query ?? {};
    if (path === '/api/v1/vouchers' && query.reviewStatus === 'PENDING') {
      return Promise.resolve({ total: overrides.pending ?? TOTALS['voucher:PENDING'], page: 1, pageSize: 1, list: [] });
    }
    if (path === '/api/v1/ingestion/batches' && query.status === 'VALIDATED') {
      return Promise.resolve({ total: overrides.validated ?? TOTALS['batch:VALIDATED'], page: 1, pageSize: 1, list: [] });
    }
    if (path === '/api/v1/ingestion/batches' && query.status === 'SYNC_FAILED') {
      return Promise.resolve({ total: overrides.failed ?? TOTALS['batch:SYNC_FAILED'], page: 1, pageSize: 1, list: [] });
    }
    return Promise.reject(new Error(`未预期请求 ${path}`));
  });
}

function renderPage() {
  const queryClient = new QueryClient({ defaultOptions: { queries: { retry: false } } });
  return render(
    <QueryClientProvider client={queryClient}>
      <MemoryRouter>
        <HomePage />
      </MemoryRouter>
    </QueryClientProvider>,
  );
}

beforeEach(() => {
  mockedGet.mockReset();
  mockCounts();
});

describe('HomePage 首页概览', () => {
  it('展示三个全站待办数字及其筛选落点', async () => {
    renderPage();

    await waitFor(() => expect(screen.getByTestId('home-todo-pending-vouchers')).toHaveTextContent('7'));
    expect(screen.getByTestId('home-todo-pending-batches')).toHaveTextContent('3');
    expect(screen.getByTestId('home-todo-failed-batches')).toHaveTextContent('2');

    expect(screen.getByTestId('home-todo-pending-vouchers')).toHaveAttribute(
      'href',
      '/accounting/vouchers?reviewStatus=PENDING',
    );
    expect(screen.getByTestId('home-todo-pending-batches')).toHaveAttribute(
      'href',
      '/ingestion/import-view?bStatus=VALIDATED',
    );
    expect(screen.getByTestId('home-todo-failed-batches')).toHaveAttribute(
      'href',
      '/ingestion/import-view?bStatus=SYNC_FAILED',
    );
  });

  it('六个一级菜单入口按业务流顺序展示，并带说明与默认落点', async () => {
    renderPage();
    await screen.findByTestId('home-todo-pending-vouchers');

    const entries = screen.getAllByTestId(/^home-entry-/);
    expect(entries.map((entry) => entry.getAttribute('data-testid'))).toEqual([
      'home-entry-数据引擎',
      'home-entry-会计引擎',
      'home-entry-账务处理',
      'home-entry-查询报表',
      'home-entry-任务中心',
      'home-entry-基础管理',
    ]);
    for (const entry of entries) {
      expect(entry.textContent?.trim().length).toBeGreaterThan(4);
    }
    expect(screen.getByTestId('home-entry-查询报表')).toHaveAttribute('href', '/reports');
    expect(screen.getByTestId('home-entry-任务中心')).toHaveAttribute('href', '/jobs');
  });

  it('数字为 0 时显示 0，不再展示旧说明文字', async () => {
    mockCounts({ pending: 0, validated: 0, failed: 0 });
    renderPage();

    await waitFor(() => expect(screen.getByTestId('home-todo-pending-vouchers')).toHaveTextContent('0'));
    expect(screen.getByTestId('home-todo-pending-batches')).toHaveTextContent('0');
    expect(screen.getByTestId('home-todo-failed-batches')).toHaveTextContent('0');
    expect(screen.queryByText(/从左侧菜单进入各能力域/)).not.toBeInTheDocument();
  });

  it('一个区块失败只在该区块显示 ErrorAlert，其他数字照常可用', async () => {
    mockCounts();
    const original = mockedGet.getMockImplementation() as
      | ((path: string, options?: { query?: Record<string, unknown> }) => unknown)
      | undefined;
    mockedGet.mockImplementation((path: string, options?: { query?: Record<string, unknown> }) => {
      if (path === '/api/v1/vouchers') return Promise.reject(new Error('待办加载失败'));
      return original!(path, options);
    });
    renderPage();

    expect(await screen.findByText('待办加载失败')).toBeInTheDocument();
    expect(screen.getByRole('alert')).toHaveTextContent('COMMON_INTERNAL_ERROR');
    expect(screen.getByTestId('home-todo-pending-batches')).toHaveTextContent('3');
    expect(screen.getByTestId('home-todo-failed-batches')).toHaveTextContent('2');
  });

  it('入口卡文字完整可读（within 链接）', async () => {
    renderPage();
    const entry = await screen.findByTestId('home-entry-数据引擎');
    const link = within(entry);
    expect(link.getByText('数据引擎')).toBeInTheDocument();
    expect(link.getByText(/接口定义/)).toBeInTheDocument();
  });
});
