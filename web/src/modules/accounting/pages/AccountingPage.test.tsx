import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { render, screen, waitFor } from '@testing-library/react';
import dayjs from 'dayjs';
import { MemoryRouter } from 'react-router-dom';
import { beforeEach, describe, expect, it, vi } from 'vitest';

import { httpClient } from '@/api/client';
import AccountingPage from './AccountingPage';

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

const days = Array.from({ length: 7 }, (_, index) =>
  dayjs().subtract(6 - index, 'day').format('YYYY-MM-DD'),
);
const DAILY = [1, 2, 3, 4, 5, 6, 7];

const recentRow = {
  id: 11,
  voucher_no: 'MAN-20261222-0001',
  voucher_family: 'MAN',
  accounting_date: '2026-12-22',
  source_type: 'MANUAL',
  review_status: 'PENDING',
  effective_status: 'INACTIVE',
  reversal_status: 'NONE',
  entry_kind: 'NORMAL',
  reversal_of_voucher_id: null,
  summary: '待复核手工凭证',
  batch_id: null,
};

function mockAccountingGet() {
  mockedGet.mockImplementation((path: string, options?: { query?: Record<string, unknown> }) => {
    const query = options?.query ?? {};
    if (path !== '/api/v1/vouchers') return Promise.reject(new Error(`未预期请求 ${path}`));

    if (query.pageSize === 5) {
      return Promise.resolve({ total: 5, page: 1, pageSize: 5, list: [recentRow] });
    }
    if (query.dateFrom && query.dateFrom === query.dateTo) {
      const index = days.indexOf(String(query.dateFrom));
      return Promise.resolve({ total: index >= 0 ? DAILY[index] : 0, page: 1, pageSize: 1, list: [] });
    }
    if (query.dateFrom) {
      if (query.effectiveStatus === 'EFFECTIVE') return Promise.resolve({ total: 80, page: 1, pageSize: 1, list: [] });
      if (query.effectiveStatus === 'INACTIVE') return Promise.resolve({ total: 20, page: 1, pageSize: 1, list: [] });
      return Promise.resolve({ total: 100, page: 1, pageSize: 1, list: [] });
    }
    if (query.reviewStatus === 'PENDING') return Promise.resolve({ total: 10, page: 1, pageSize: 1, list: [] });
    if (query.reviewStatus === 'APPROVED') return Promise.resolve({ total: 30, page: 1, pageSize: 1, list: [] });
    if (query.reviewStatus === 'REJECTED') return Promise.resolve({ total: 10, page: 1, pageSize: 1, list: [] });
    return Promise.reject(new Error(`未预期查询 ${JSON.stringify(query)}`));
  });
}

function renderPage() {
  const queryClient = new QueryClient({ defaultOptions: { queries: { retry: false } } });
  return render(
    <QueryClientProvider client={queryClient}>
      <MemoryRouter>
        <AccountingPage />
      </MemoryRouter>
    </QueryClientProvider>,
  );
}

beforeEach(() => {
  mockedGet.mockReset();
  mockAccountingGet();
});

describe('AccountingPage 账务处理概览「待复核作业台」', () => {
  it('主数字、次位数字与点击落点正确', async () => {
    renderPage();
    await waitFor(() => expect(screen.getByTestId('accounting-pending-link')).toHaveTextContent('10'));
    expect(screen.getByTestId('accounting-rejected-link')).toHaveTextContent('10');
    expect(screen.getByTestId('accounting-pending-link')).toHaveAttribute(
      'href',
      '/accounting/vouchers?reviewStatus=PENDING',
    );
    expect(screen.getByTestId('accounting-rejected-link')).toHaveAttribute(
      'href',
      '/accounting/vouchers?reviewStatus=REJECTED',
    );
  });

  it('复核状态分布显示三段张数占比并排除 NOT_REQUIRED，图例可点', async () => {
    renderPage();
    const chart = await screen.findByRole('img', { name: /^复核状态分布：/ });
    expect(chart).toHaveAccessibleName(/待复核 10 张（20%）/);
    expect(chart).toHaveAccessibleName(/已复核 30 张（60%）/);
    expect(chart).toHaveAccessibleName(/已驳回 10 张（20%）/);
    expect(screen.queryByText('无需复核')).not.toBeInTheDocument();
    expect(screen.getByRole('link', { name: /已复核\s*30\s*张（60%）/ })).toHaveAttribute(
      'href',
      '/accounting/vouchers?reviewStatus=APPROVED',
    );
  });

  it('近 7 日待复核柱状图和本月三格正确渲染', async () => {
    renderPage();
    const dailyChart = await screen.findByRole('img', { name: /^近 7 日待复核分布：/ });
    expect(dailyChart).toHaveAccessibleName(new RegExp(`${days[0]} 1 张`));
    expect(dailyChart).toHaveAccessibleName(new RegExp(`${days[6]} 7 张`));
    expect(screen.getByTestId('accounting-month-total')).toHaveTextContent('100');
    expect(screen.getByTestId('accounting-month-effective')).toHaveTextContent('80');
    expect(screen.getByTestId('accounting-month-inactive')).toHaveTextContent('20');
  });

  it('最近 5 张待复核手工凭证小表列齐全', async () => {
    renderPage();
    expect(await screen.findByText('MAN-20261222-0001')).toBeInTheDocument();
    expect(screen.getAllByText('待复核手工凭证').length).toBeGreaterThan(0);
    expect(screen.getAllByText('手工凭证').length).toBeGreaterThan(0);
    expect(screen.getAllByText('待复核').length).toBeGreaterThan(0);
    for (const column of ['凭证号', '会计日期', '摘要', '来源', '复核状态']) {
      expect(screen.getByText(column)).toBeInTheDocument();
    }
    expect(mockedGet).toHaveBeenCalledWith('/api/v1/vouchers', {
      query: { reviewStatus: 'PENDING', sortField: 'accountingDate', sortOrder: 'desc', page: 1, pageSize: 5 },
    });
  });

  it('三个二级入口存在，页面不再有「建设中」', async () => {
    renderPage();
    await screen.findByTestId('accounting-pending-link');
    expect(screen.getByRole('link', { name: '手工凭证' })).toHaveAttribute('href', '/accounting/manual-vouchers');
    expect(screen.getByRole('link', { name: '凭证查询' })).toHaveAttribute('href', '/accounting/vouchers');
    expect(screen.getByRole('link', { name: '事件账务' })).toHaveAttribute('href', '/accounting/event-accounting');
    expect(screen.queryByText('建设中')).not.toBeInTheDocument();
  });

  it('请求失败显示完整 ErrorAlert', async () => {
    mockedGet.mockRejectedValue(new Error('概览加载失败'));
    renderPage();
    expect((await screen.findAllByRole('alert')).length).toBeGreaterThan(0);
    expect(screen.getAllByText('概览加载失败').length).toBeGreaterThan(0);
  });

  it('所有计数为 0 时显示 0 与空态，不显示假数据', async () => {
    mockedGet.mockResolvedValue({ total: 0, page: 1, pageSize: 1, list: [] });
    renderPage();
    await waitFor(() => expect(screen.getByTestId('accounting-pending-link')).toHaveTextContent('0'));
    expect(screen.getByTestId('accounting-month-total')).toHaveTextContent('0');
    expect(screen.getByText('暂无复核状态数据')).toBeInTheDocument();
  });
});
