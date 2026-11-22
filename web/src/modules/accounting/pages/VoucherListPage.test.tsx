import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { render, screen, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { MemoryRouter, useLocation } from 'react-router-dom';
import { SessionContext } from '@/app/session/session-context';
import type { SessionContextValue } from '@/app/session/session-context';
import { beforeEach, describe, expect, it, vi } from 'vitest';

import { httpClient } from '@/api/client';
import VoucherListPage from './VoucherListPage';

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
const mockedPost = httpClient.post as unknown as ReturnType<typeof vi.fn>;

const voucherRow = {
  id: 11,
  voucher_no: 'MAN-20261101-0001',
  voucher_family: 'MAN',
  accounting_date: '2026-11-01',
  source_type: 'MANUAL',
  review_status: 'PENDING',
  effective_status: 'INACTIVE',
  reversal_status: 'NONE',
  entry_kind: 'NORMAL',
  summary: '手工补录摊销',
  batch_id: null,
};

const systemRow = {
  id: 12,
  voucher_no: 'SYS-20261101-0001',
  voucher_family: 'STD',
  accounting_date: '2026-11-01',
  source_type: 'SYSTEM',
  review_status: 'NOT_REQUIRED',
  effective_status: 'EFFECTIVE',
  reversal_status: 'NONE',
  entry_kind: 'NORMAL',
  summary: '系统生成',
  batch_id: 5,
};

const voucherDetail = {
  id: 11,
  voucherNo: 'MAN-20261101-0001',
  voucherFamily: 'MAN',
  accountingDate: '2026-11-01',
  sourceType: 'MANUAL',
  reviewStatus: 'PENDING',
  effectiveStatus: 'INACTIVE',
  reversalStatus: 'NONE',
  entryKind: 'NORMAL',
  summary: '手工补录摊销',
};

const entries = [
  { lineNo: 1, subjectCode: '6602', subjectName: '管理费用', direction: 'DEBIT', amount: '100.00', currency: 'CNY', attrs: {} },
  { lineNo: 2, subjectCode: '1002', subjectName: '银行存款', direction: 'CREDIT', amount: '100.00', currency: 'CNY', attrs: {} },
];

function renderPage(initialEntry = '/accounting/vouchers') {
  const queryClient = new QueryClient({ defaultOptions: { queries: { retry: false } } });
  const session = {
    user: { id: 1, username: 'reviewer01', displayName: '复核员', roles: ['ROLE_ADMIN'] },
    ready: true,
    authenticated: true,
    hasRole: () => true,
  } as unknown as SessionContextValue;
  return render(
    <QueryClientProvider client={queryClient}>
      <SessionContext.Provider value={session as SessionContextValue}>
        <MemoryRouter initialEntries={[initialEntry]}>
          <VoucherListPage />
        </MemoryRouter>
      </SessionContext.Provider>
    </QueryClientProvider>,
  );
}

beforeEach(() => {
  mockedGet.mockReset();
  mockedPost.mockReset();
  mockedGet.mockImplementation((path: string) => {
    if (path === '/api/v1/vouchers') {
      return Promise.resolve({ total: 2, page: 1, pageSize: 20, list: [voucherRow, systemRow] });
    }
    if (path === '/api/v1/vouchers/11') return Promise.resolve(voucherDetail);
    if (path === '/api/v1/vouchers/11/entries') return Promise.resolve(entries);
    return Promise.reject(new Error(`未预期的请求 ${path}`));
  });
});

describe('VoucherListPage 凭证查询页（12FE）', () => {
  it('渲染列表：三态/来源/种类/冲销状态走 StatusTag 字典', async () => {
    renderPage();
    expect(await screen.findByText('MAN-20261101-0001')).toBeInTheDocument();
    expect(screen.getByText('待复核')).toBeInTheDocument();
    expect(screen.getByText('无需复核')).toBeInTheDocument();
    expect(screen.getByText('手工凭证')).toBeInTheDocument();
    expect(screen.getByText('系统凭证')).toBeInTheDocument();
    expect(screen.queryByText('已红冲')).toBeNull(); // 冲销状态 NONE 显示占位，无「已红冲」标签
  });

  it('明细抽屉：凭证头三态 + 分录金额右对齐 + 复核/驳回入口（手工 PENDING）', async () => {
    const user = userEvent.setup();
    renderPage();
    await screen.findByText('MAN-20261101-0001');

    await user.click(screen.getAllByRole('button', { name: '分录明细' })[0]);
    const drawer = document.querySelector('.ant-drawer-content') as HTMLElement;
    expect(await within(drawer).findByText('凭证明细 · MAN-20261101-0001')).toBeInTheDocument();
    expect(within(drawer).getAllByText('待复核').length).toBeGreaterThan(0);
    expect(within(drawer).getByTestId('voucher-entries')).toBeInTheDocument();
    expect(within(drawer).getAllByText('100.00').length).toBe(2);
    // 手工 PENDING：复核入口可见
    expect(within(drawer).getByRole('button', { name: '复核通过' })).toBeInTheDocument();
    expect(within(drawer).getByRole('button', { name: /驳\s*回/ })).toBeInTheDocument();
  });

  it('复核通过：危险确认后 POST review-approve 携带会话操作员', async () => {
    mockedPost.mockResolvedValue({ voucherId: 11, reviewStatus: 'APPROVED', effectiveStatus: 'EFFECTIVE' });
    const user = userEvent.setup();
    renderPage();
    await screen.findByText('MAN-20261101-0001');

    await user.click(screen.getAllByRole('button', { name: '分录明细' })[0]);
    const drawer = document.querySelector('.ant-drawer-content') as HTMLElement;
    await within(drawer).findByText('凭证明细 · MAN-20261101-0001');

    await user.click(within(drawer).getByRole('button', { name: '复核通过' }));
    expect(await screen.findByText(/确认复核通过凭证「MAN-20261101-0001/)).toBeInTheDocument();
    expect(screen.getByText(/汇总投影/)).toBeInTheDocument();

    await user.click(screen.getByRole('button', { name: '确认复核通过' }));
    await vi.waitFor(() => {
      expect(mockedPost).toHaveBeenCalledWith(
        '/api/v1/vouchers/11/review-approve',
        expect.objectContaining({
          body: expect.objectContaining({ operator: 'reviewer01', requestId: expect.any(String) }),
        }),
      );
    });
    expect(await screen.findByText(/复核通过，凭证已生效/)).toBeInTheDocument();
  });

  it('系统凭证 NOT_REQUIRED：抽屉不展示复核入口', async () => {
    mockedGet.mockImplementation((path: string) => {
      if (path === '/api/v1/vouchers/12') {
        return Promise.resolve({ ...voucherDetail, id: 12, voucherNo: 'SYS-20261101-0001', sourceType: 'SYSTEM', reviewStatus: 'NOT_REQUIRED', effectiveStatus: 'EFFECTIVE', reversalStatus: 'NONE', entryKind: 'NORMAL' });
      }
      if (path === '/api/v1/vouchers/12/entries') return Promise.resolve([]);
      if (path === '/api/v1/vouchers') {
        return Promise.resolve({ total: 1, page: 1, pageSize: 20, list: [systemRow] });
      }
      return Promise.reject(new Error(`未预期的请求 ${path}`));
    });
    const user = userEvent.setup();
    renderPage();
    await screen.findByText('SYS-20261101-0001');

    await user.click(screen.getAllByRole('button', { name: '分录明细' })[0]);
    const drawer = document.querySelector('.ant-drawer-content') as HTMLElement;
    await within(drawer).findByText(/凭证明细 · SYS-20261101-0001/);
    expect(within(drawer).queryByRole('button', { name: '复核通过' })).toBeNull();
  });

  it('筛选条件进 URL search params', async () => {
    const user = userEvent.setup();
    const session = {
      user: { id: 1, username: 'reviewer01', displayName: '复核员', roles: ['ROLE_ADMIN'] },
      ready: true,
      authenticated: true,
      hasRole: () => true,
    } as unknown as SessionContextValue;
    const { container } = render(
      <QueryClientProvider client={new QueryClient({ defaultOptions: { queries: { retry: false } } })}>
        <SessionContext.Provider value={session}>
          <MemoryRouter initialEntries={['/accounting/vouchers']}>
            <VoucherListPage />
            <LocationProbe />
          </MemoryRouter>
        </SessionContext.Provider>
      </QueryClientProvider>,
    );
    await screen.findByText('MAN-20261101-0001');
    const input = container.querySelector('#voucherNo') as HTMLInputElement;
    await user.type(input, 'MAN-2026');
    await user.click(screen.getByRole('button', { name: /查\s*询/ }));
    await vi.waitFor(() => {
      expect(document.querySelector('[data-testid="location-search"]')?.textContent).toContain('voucherNo=MAN-2026');
    });
    expect(mockedGet).toHaveBeenCalledWith(
      '/api/v1/vouchers',
      expect.objectContaining({
        query: expect.objectContaining({ voucherNo: 'MAN-2026' }),
      }),
    );
  });
});

function LocationProbe() {
  const location = useLocation();
  return <output data-testid="location-search">{location.search}</output>;
}
