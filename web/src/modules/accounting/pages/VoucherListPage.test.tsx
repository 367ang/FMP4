import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { fireEvent, render, screen, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { MemoryRouter, useLocation } from 'react-router-dom';
import { SessionContext } from '@/app/session/session-context';
import type { SessionContextValue } from '@/app/session/session-context';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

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
          <LocationProbe />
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
    render(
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
    // 可排序表头 th 亦携带 aria-label，与输入框同名——改用 placeholder 定位输入框
    const input = screen.getByPlaceholderText('精确匹配') as HTMLInputElement;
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

describe('VoucherListPage 统一交互（P5-07 N5）', () => {
  /** 计算当月起止（与 queryParams.currentMonthRange 同口径，供断言） */
  function currentMonthRange(): [string, string] {
    const now = new Date();
    const pad = (n: number) => String(n).padStart(2, '0');
    const first = `${now.getFullYear()}-${pad(now.getMonth() + 1)}-01`;
    const last = new Date(now.getFullYear(), now.getMonth() + 1, 0);
    return [first, `${last.getFullYear()}-${pad(last.getMonth() + 1)}-${last.getDate().toString().padStart(2, '0')}`];
  }

  it('默认期间为整月（替换「月初～今天」）：查询请求携带当月 1 日至月末', async () => {
    renderPage();
    await screen.findByText('MAN-20261101-0001');
    const [from, to] = currentMonthRange();
    expect(mockedGet).toHaveBeenCalledWith(
      '/api/v1/vouchers',
      expect.objectContaining({
        query: expect.objectContaining({ dateFrom: from, dateTo: to }),
      }),
    );
  });

  it('重置：清空筛选条件并恢复整月默认、回到第 1 页', async () => {
    const user = userEvent.setup();
    const session = {
      user: { id: 1, username: 'reviewer01', displayName: '复核员', roles: ['ROLE_ADMIN'] },
      ready: true,
      authenticated: true,
      hasRole: () => true,
    } as unknown as SessionContextValue;
    render(
      <QueryClientProvider client={new QueryClient({ defaultOptions: { queries: { retry: false } } })}>
        <SessionContext.Provider value={session}>
          <MemoryRouter initialEntries={['/accounting/vouchers?voucherNo=MAN-2026&sourceType=MANUAL&page=3&pageSize=50']}>
            <VoucherListPage />
            <LocationProbe />
          </MemoryRouter>
        </SessionContext.Provider>
      </QueryClientProvider>,
    );
    await screen.findByText('MAN-20261101-0001');

    await user.click(screen.getByRole('button', { name: /重\s*置/ }));
    await vi.waitFor(() => {
      const search = document.querySelector('[data-testid="location-search"]')?.textContent ?? '';
      expect(search).not.toContain('voucherNo=MAN-2026');
      expect(search).not.toContain('sourceType=MANUAL');
      expect(search).not.toContain('page=3');
      // 公共件口径：重置恢复默认期间与第 1 页，保留当前 pageSize
      expect(search).toContain('pageSize=50');
      const [from, to] = currentMonthRange();
      expect(search).toContain(`dateFrom=${from}`);
      expect(search).toContain(`dateTo=${to}`);
    });
  });
});

describe('VoucherListPage 导出（P5-06）', () => {
  afterEach(() => {
    vi.unstubAllGlobals();
    vi.restoreAllMocks();
  });

  function stubDownloadFetch(fetchMock: ReturnType<typeof vi.fn>) {
    vi.stubGlobal('fetch', fetchMock);
    vi.spyOn(HTMLAnchorElement.prototype, 'click').mockImplementation(() => {});
    (URL as unknown as Record<string, unknown>).createObjectURL = vi.fn(() => 'blob:mock');
    (URL as unknown as Record<string, unknown>).revokeObjectURL = vi.fn();
  }

  it('导出按钮触发下载且参数与当前筛选一致', async () => {
    const fetchMock = vi.fn().mockResolvedValue(
      new Response(new Blob(['x']), { headers: { 'Content-Type': 'application/octet-stream' } }),
    );
    stubDownloadFetch(fetchMock);
    const user = userEvent.setup();
    renderPage('/accounting/vouchers?voucherNo=MAN-2026&dateFrom=2026-11-01&dateTo=2026-11-30');
    await screen.findByText('MAN-20261101-0001');

    await user.click(screen.getByRole('button', { name: /导\s*出/ }));
    await vi.waitFor(() => expect(fetchMock).toHaveBeenCalledTimes(1));
    const [url] = fetchMock.mock.calls[0] as [string];
    expect(url).toContain('/api/v1/vouchers/export?');
    expect(url).toContain('voucherNo=MAN-2026');
    expect(url).toContain('dateFrom=2026-11-01');
    expect(url).toContain('dateTo=2026-11-30');
  });

  it('导出失败展示统一错误体（含 traceId）', async () => {
    const fetchMock = vi.fn().mockResolvedValue(
      new Response(
        JSON.stringify({ code: 'POST_EXPORT_TOO_LARGE', message: '导出行数超过上限', traceId: 'trace-9' }),
        { status: 422, headers: { 'Content-Type': 'application/json' } },
      ),
    );
    stubDownloadFetch(fetchMock);
    const user = userEvent.setup();
    renderPage();
    await screen.findByText('MAN-20261101-0001');

    await user.click(screen.getByRole('button', { name: /导\s*出/ }));
    expect(await screen.findByText('POST_EXPORT_TOO_LARGE')).toBeInTheDocument();
    expect(screen.getByText('trace-9')).toBeInTheDocument();
  });

  it('明细抽屉导出分录触发单张凭证导出', async () => {
    const fetchMock = vi.fn().mockResolvedValue(
      new Response(new Blob(['x']), { headers: { 'Content-Type': 'application/octet-stream' } }),
    );
    stubDownloadFetch(fetchMock);
    const user = userEvent.setup();
    renderPage();
    await screen.findByText('MAN-20261101-0001');

    await user.click(screen.getAllByRole('button', { name: '分录明细' })[0]);
    const drawer = document.querySelector('.ant-drawer-content') as HTMLElement;
    await within(drawer).findByText('凭证明细 · MAN-20261101-0001');
    await user.click(within(drawer).getByRole('button', { name: '导出分录' }));

    await vi.waitFor(() => expect(fetchMock).toHaveBeenCalledTimes(1));
    const [url] = fetchMock.mock.calls[0] as [string];
    expect(url).toContain('/api/v1/vouchers/11/entries/export');
  });
});

describe('VoucherListPage B 端列表模式（B3b-2）', () => {
  /** 列表查询调用的最近 query 参数 */
  function lastVouchersQuery(): Record<string, unknown> {
    const calls = mockedGet.mock.calls.filter(([path]) => path === '/api/v1/vouchers');
    return (calls.at(-1)?.[1] as { query?: Record<string, unknown> })?.query ?? {};
  }

  it('排序三态：点击凭证号表头写入 URL 并随请求发送；第三击取消清参（ADR-0010）', async () => {
    renderPage();
    await screen.findByText('MAN-20261101-0001');

    // 第一次点击：升序（scroll.y + fixed 列时 rc-table 渲染两份列头，取第一份）
    fireEvent.click(screen.getAllByRole('columnheader', { name: '凭证号' })[0]);
    await vi.waitFor(() => {
      expect(document.querySelector('[data-testid="location-search"]')?.textContent).toContain('sortField=voucherNo');
      expect(document.querySelector('[data-testid="location-search"]')?.textContent).toContain('sortOrder=asc');
    });
    await vi.waitFor(() => {
      expect(lastVouchersQuery()).toMatchObject({ sortField: 'voucherNo', sortOrder: 'asc' });
    });

    // 第二次点击：降序
    fireEvent.click(screen.getAllByRole('columnheader', { name: '凭证号' })[0]);
    await vi.waitFor(() => {
      expect(lastVouchersQuery()).toMatchObject({ sortField: 'voucherNo', sortOrder: 'desc' });
    });

    // 第三次点击：取消排序 → 清两参
    fireEvent.click(screen.getAllByRole('columnheader', { name: '凭证号' })[0]);
    await vi.waitFor(() => {
      const search = document.querySelector('[data-testid="location-search"]')?.textContent ?? '';
      expect(search).not.toContain('sortField');
      expect(search).not.toContain('sortOrder');
    });
    await vi.waitFor(() => {
      expect(lastVouchersQuery().sortField).toBeUndefined();
    });
  });

  it('排序变更页码归 1（§8.7）', async () => {
    renderPage('/accounting/vouchers?page=2');
    await screen.findByText('MAN-20261101-0001');

    fireEvent.click(screen.getAllByRole('columnheader', { name: '凭证号' })[0]);
    await vi.waitFor(() => {
      const search = document.querySelector('[data-testid="location-search"]')?.textContent ?? '';
      expect(search).toContain('sortField=voucherNo');
      expect(search).not.toContain('page=2');
      expect(lastVouchersQuery().page).toBe(1);
    });
  });

  it('列设置：隐藏会计日期列并持久化；主标识列与操作列不可隐藏（§8.4）', async () => {
    renderPage();
    await screen.findByText('MAN-20261101-0001');

    fireEvent.click(screen.getAllByRole('button', { name: '列设置' })[0]);
    expect(screen.getByRole('checkbox', { name: '凭证号' })).toBeDisabled();
    expect(screen.getByRole('checkbox', { name: '操作' })).toBeDisabled();

    fireEvent.click(screen.getByRole('checkbox', { name: '会计日期' }));
    await vi.waitFor(() => {
      expect(screen.queryAllByRole('columnheader', { name: '会计日期' })).toHaveLength(0);
    });
    expect(window.localStorage.getItem('fmp4-cols.vouchers')).toContain('accounting_date');
  });

  it('筛选折叠（§8.3）：低频条件收进「展开筛选」，展开后随查询提交', async () => {
    const user = userEvent.setup();
    renderPage();
    await screen.findByText('MAN-20261101-0001');

    // 默认折叠：低频条件不渲染（唯一 combobox 为分页每页条数）
    expect(screen.getAllByRole('combobox')).toHaveLength(1);
    await user.click(screen.getByRole('button', { name: '展开筛选' }));
    // 展开后工具条 combobox 顺序：来源、种类、复核状态、生效状态（分页每页条数在其后）
    expect(screen.getAllByRole('combobox').length).toBeGreaterThanOrEqual(4);

    await user.click(screen.getAllByRole('combobox')[2]);
    const dropdown = await vi.waitFor(() => {
      const el = document.querySelector('.ant-select-dropdown:not(.ant-select-dropdown-hidden)');
      expect(el).not.toBeNull();
      return el as HTMLElement;
    });
    await user.click(within(dropdown).getByText('待复核'));
    await user.click(screen.getByRole('button', { name: /查\s*询/ }));

    await vi.waitFor(() => {
      expect(document.querySelector('[data-testid="location-search"]')?.textContent).toContain('reviewStatus=PENDING');
    });
    expect(lastVouchersQuery()).toMatchObject({ reviewStatus: 'PENDING' });
  });

  it('空态两态之 no-result：有筛选空提示「清空筛选条件」并触发重置（§8.6 / §8.3 D-R1）', async () => {
    mockedGet.mockImplementation((path: string) => {
      if (path === '/api/v1/vouchers') return Promise.resolve({ total: 0, page: 1, pageSize: 20, list: [] });
      return Promise.reject(new Error(`未预期的请求 ${path}`));
    });
    renderPage('/accounting/vouchers?voucherNo=ZZZ');
    expect(await screen.findByText('未找到符合条件的数据')).toBeInTheDocument();

    fireEvent.click(screen.getByRole('button', { name: '清空筛选条件' }));
    await vi.waitFor(() => {
      const search = document.querySelector('[data-testid="location-search"]')?.textContent ?? '';
      expect(search).not.toContain('voucherNo=ZZZ');
    });
    expect(await screen.findByText('暂无数据')).toBeInTheDocument();
  });

  it('空态两态之 no-data：无条件空展示「暂无数据」（手工凭证入口在全局导航，无页内引导动作）', async () => {
    mockedGet.mockImplementation((path: string) => {
      if (path === '/api/v1/vouchers') return Promise.resolve({ total: 0, page: 1, pageSize: 20, list: [] });
      return Promise.reject(new Error(`未预期的请求 ${path}`));
    });
    renderPage();
    expect(await screen.findByText('暂无数据')).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: '清空筛选条件' })).toBeNull();
  });
});

function LocationProbe() {
  const location = useLocation();
  return <output data-testid="location-search">{location.search}</output>;
}
