import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { render, screen, waitFor } from '@testing-library/react';
import dayjs from 'dayjs';
import { MemoryRouter } from 'react-router-dom';
import { beforeEach, describe, expect, it, vi } from 'vitest';

import { httpClient } from '@/api/client';
import IngestionPage from './IngestionPage';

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

const batchRow = {
  batchId: 102,
  interfaceCode: 'PAY_ORDER',
  sourceSystem: 'ERP',
  status: 'SYNC_FAILED',
  errorMessage: '目标同步失败',
  traceId: 'trace-102',
  receivedAt: '2026-12-22T09:00:00+08:00',
  lineCount: 12,
};

const ALL_COUNTS: Record<string, number> = { VALIDATED: 4, REJECTED: 1, SYNCED: 5, SYNC_FAILED: 2 };
const DIST_COUNTS: Record<string, number> = { VALIDATED: 8, REJECTED: 3, SYNCED: 20, SYNC_FAILED: 6 };

function mockIngestionGet() {
  mockedGet.mockImplementation((path: string, options?: { query?: Record<string, unknown> }) => {
    const query = options?.query ?? {};
    if (path === '/api/v1/ingestion/batches') {
      if (query.pageSize === 5) {
        return Promise.resolve({ total: 5, page: 1, pageSize: 5, list: [batchRow] });
      }
      if (query.receivedFrom) {
        return Promise.resolve({ total: DIST_COUNTS[String(query.status)] ?? 0, page: 1, pageSize: 1, list: [] });
      }
      return Promise.resolve({ total: ALL_COUNTS[String(query.status)] ?? 0, page: 1, pageSize: 1, list: [] });
    }
    if (path === '/api/v1/interfaces') return Promise.resolve({ total: 3, page: 1, pageSize: 1, list: [] });
    if (path === '/api/v1/data-rules') return Promise.resolve({ total: 7, page: 1, pageSize: 1, list: [] });
    return Promise.reject(new Error(`未预期请求 ${path}`));
  });
}

function renderPage() {
  const queryClient = new QueryClient({ defaultOptions: { queries: { retry: false } } });
  return render(
    <QueryClientProvider client={queryClient}>
      <MemoryRouter>
        <IngestionPage />
      </MemoryRouter>
    </QueryClientProvider>,
  );
}

beforeEach(() => {
  mockedGet.mockReset();
  mockIngestionGet();
});

describe('IngestionPage 数据引擎概览「接入运行看板」', () => {
  it('待同步批次、同步失败批次数字与点击落点正确', async () => {
    renderPage();
    await waitFor(() => expect(screen.getByTestId('ingestion-validated-link')).toHaveTextContent('4'));
    expect(screen.getByTestId('ingestion-failed-link')).toHaveTextContent('2');
    expect(screen.getByTestId('ingestion-validated-link')).toHaveAttribute(
      'href',
      '/ingestion/import-view?bStatus=VALIDATED',
    );
    expect(screen.getByTestId('ingestion-failed-link')).toHaveAttribute(
      'href',
      '/ingestion/import-view?bStatus=SYNC_FAILED',
    );
  });

  it('近 7 日批次状态分布使用 receivedFrom/receivedTo 并覆盖四态', async () => {
    renderPage();
    const chart = await screen.findByRole('img', { name: /^近 7 日批次状态分布：/ });
    expect(chart).toHaveAccessibleName(/已校验 8 个/);
    expect(chart).toHaveAccessibleName(/已拒绝 3 个/);
    expect(chart).toHaveAccessibleName(/已同步 20 个/);
    expect(chart).toHaveAccessibleName(/同步失败 6 个/);
    expect(mockedGet).toHaveBeenCalledWith('/api/v1/ingestion/batches', {
      query: {
        status: 'VALIDATED',
        receivedFrom: dayjs().subtract(6, 'day').format('YYYY-MM-DD'),
        receivedTo: dayjs().format('YYYY-MM-DD'),
        page: 1,
        pageSize: 1,
      },
    });
  });

  it('最近 5 个接收批次小表与配置总数正确', async () => {
    renderPage();
    expect(await screen.findByText('PAY_ORDER')).toBeInTheDocument();
    expect(screen.getByText('102')).toBeInTheDocument();
    expect(screen.getAllByText('同步失败').length).toBeGreaterThan(0);
    expect(screen.getByText('12')).toBeInTheDocument();
    await waitFor(() => expect(screen.getByTestId('ingestion-interface-count')).toHaveTextContent('3'));
    expect(screen.getByTestId('ingestion-rule-count')).toHaveTextContent('7');
  });

  it('三个二级入口存在且无「建设中」', async () => {
    renderPage();
    await screen.findByTestId('ingestion-validated-link');
    expect(screen.getByRole('link', { name: '接口定义' })).toHaveAttribute('href', '/ingestion/interfaces');
    expect(screen.getByRole('link', { name: '数据规则' })).toHaveAttribute('href', '/ingestion/data-rules');
    expect(screen.getByRole('link', { name: '导入数据' })).toHaveAttribute('href', '/ingestion/import-view');
    expect(screen.queryByText('建设中')).not.toBeInTheDocument();
  });

  it('请求失败显示 ErrorAlert', async () => {
    mockedGet.mockRejectedValue(new Error('接入看板加载失败'));
    renderPage();
    expect((await screen.findAllByRole('alert')).length).toBeGreaterThan(0);
    expect(screen.getAllByText('接入看板加载失败').length).toBeGreaterThan(0);
  });

  it('所有计数为 0 时显示 0 与空态', async () => {
    mockedGet.mockResolvedValue({ total: 0, page: 1, pageSize: 1, list: [] });
    renderPage();
    await waitFor(() => expect(screen.getByTestId('ingestion-validated-link')).toHaveTextContent('0'));
    expect(screen.getByText('暂无批次数据')).toBeInTheDocument();
    expect(screen.getByTestId('ingestion-interface-count')).toHaveTextContent('0');
  });
});
