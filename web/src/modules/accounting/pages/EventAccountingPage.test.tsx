import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { fireEvent, render, screen, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { MemoryRouter, useLocation } from 'react-router-dom';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

import { httpClient } from '@/api/client';
import EventAccountingPage from './EventAccountingPage';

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

const eventOption = { id: 2, code: 'EV-PAY-FORWARD', name: '付款单正向' };

const recordRow = {
  id: 301,
  target_type: 'tgt_pay_order',
  biz_no: 'P20261101001',
  accounting_date: '2026-11-01',
  accounting_status: 'GENERATED_ERROR',
  reversal_status: 'NONE',
  remark: '生成失败：分类条件多命中（CLS-A 与 CLS-B 同时命中子事件 100），执行时记失败不取第一条',
  batch_id: 33,
  source_line_id: 501,
};

const recordDetail = {
  eventId: 2,
  record: recordRow,
  attempts: [
    { id: 1, batch_id: 33, release_id: 7, status: 'FAILED', remark: '分类条件多命中（零命中/多命中执行时记失败）', voucher_id: null, created_at: '2026-11-01T10:00:00+08:00' },
  ],
  sourceLine: { source_line_id: 501, interface_code: 'PAY_ORDER', line_no: 1, line_biz_no: 'P20261101001', line_status: 'SYNCED' },
};

function renderPage(initialEntry = '/accounting/event-accounting?eventId=2') {
  const queryClient = new QueryClient({ defaultOptions: { queries: { retry: false } } });
  return render(
    <QueryClientProvider client={queryClient}>
      <MemoryRouter initialEntries={[initialEntry]}>
        <EventAccountingPage />
        <LocationProbe />
      </MemoryRouter>
    </QueryClientProvider>,
  );
}

beforeEach(() => {
  mockedGet.mockReset();
  mockedGet.mockImplementation((path: string) => {
    if (path === '/api/v1/accounting-events') {
      return Promise.resolve({ total: 1, page: 1, pageSize: 200, list: [eventOption] });
    }
    if (path === '/api/v1/accounting-events/2/records') {
      return Promise.resolve({ total: 1, page: 1, pageSize: 20, list: [recordRow] });
    }
    if (path === '/api/v1/accounting-events/2/records/301') return Promise.resolve(recordDetail);
    if (path === '/api/v1/batch-jobs/33') return Promise.resolve({ id: 33, jobType: 'ACCOUNTING', status: 'SUCCEEDED', retryCount: 0 });
    return Promise.reject(new Error(`未预期的请求 ${path}`));
  });
});

describe('EventAccountingPage 导出（P5-06）', () => {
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
    renderPage('/accounting/event-accounting?eventId=2&dateFrom=2026-11-01&dateTo=2026-11-30');
    await screen.findByText('P20261101001');

    await user.click(screen.getByRole('button', { name: /导\s*出/ }));
    await vi.waitFor(() => expect(fetchMock).toHaveBeenCalledTimes(1));
    const [url] = fetchMock.mock.calls[0] as [string];
    expect(url).toContain('/api/v1/accounting-events/2/records/export?');
    expect(url).toContain('dateFrom=2026-11-01');
    expect(url).toContain('dateTo=2026-11-30');
  });

  it('导出失败展示统一错误体（含 traceId）', async () => {
    const fetchMock = vi.fn().mockResolvedValue(
      new Response(
        JSON.stringify({ code: 'ACC_EXPORT_TOO_LARGE', message: '导出行数超过上限', traceId: 'trace-8' }),
        { status: 422, headers: { 'Content-Type': 'application/json' } },
      ),
    );
    stubDownloadFetch(fetchMock);
    const user = userEvent.setup();
    renderPage();
    await screen.findByText('P20261101001');

    await user.click(screen.getByRole('button', { name: /导\s*出/ }));
    expect(await screen.findByText('ACC_EXPORT_TOO_LARGE')).toBeInTheDocument();
    expect(screen.getByText('trace-8')).toBeInTheDocument();
  });
});

describe('EventAccountingPage 事件账务页（12FE）', () => {
  it('渲染记录列表：三态走 StatusTag、remark 完整展示', async () => {
    renderPage();
    expect(await screen.findByText('P20261101001')).toBeInTheDocument();
    expect(screen.getByText('生成失败')).toBeInTheDocument();
    expect(screen.getByText(/生成失败：分类条件多命中/)).toBeInTheDocument();
    expect(screen.getByText(/执行时记失败不取第一条/)).toBeInTheDocument();
  });

  it('记录抽屉：处理历史（attempt 完整 remark）+ 批次运行态 + 原单穿透至接口行', async () => {
    const user = userEvent.setup();
    renderPage();
    await screen.findByText('P20261101001');

    // 操作列 fixed:right + scroll.x 时 rc-table 渲染主/固定两份单元格，取主表第一份
    await user.click(screen.getAllByRole('button', { name: '详情与历史' })[0]);
    const drawer = document.querySelector('.ant-drawer-content') as HTMLElement;
    expect(await within(drawer).findByText('记录详情 · P20261101001')).toBeInTheDocument();

    // 处理历史 append-only，完整 remark
    expect(within(drawer).getByText(/分类条件多命中（零命中\/多命中执行时记失败）/)).toBeInTheDocument();
    // 批次运行态（GET /batch-jobs/{id} 组合）；状态走 StatusTag 全局字典（P5-07 收回颜色旁路）
    expect(within(drawer).getByText('#33')).toBeInTheDocument();
    expect(within(drawer).getAllByText('已成功').length).toBeGreaterThan(0);
    const succeededTag = within(drawer).getAllByText('已成功')[0];
    expect(succeededTag.className).toContain('fmp4-badge--success');
    // 原单穿透：接口编码/行号/业务单号/行状态
    expect(within(drawer).getByText('PAY_ORDER')).toBeInTheDocument();
    expect(within(drawer).getAllByText('已同步').length).toBeGreaterThan(0);
  });

  it('未选事件时提示选择；事件选择进 URL search params', async () => {
    const user = userEvent.setup();
    renderPage('/accounting/event-accounting');

    expect(await screen.findByText('请先选择会计事件。')).toBeInTheDocument();
    expect(mockedGet).not.toHaveBeenCalledWith(
      '/api/v1/accounting-events/undefined/records',
      expect.anything(),
    );

    await user.click(screen.getAllByRole('combobox')[0]);
    const dropdown = await vi.waitFor(() => {
      const el = document.querySelector('.ant-select-dropdown:not(.ant-select-dropdown-hidden)');
      expect(el).not.toBeNull();
      return el as HTMLElement;
    });
    await user.click(within(dropdown).getByText(/EV-PAY-FORWARD 付款单正向/));
    await vi.waitFor(() => {
      expect(mockedGet).toHaveBeenCalledWith(
        '/api/v1/accounting-events/2/records',
        expect.anything(),
      );
    });
  });
});

describe('EventAccountingPage 统一交互（P5-07 N5）', () => {
  /** 计算当月起止（与 queryParams.currentMonthRange 同口径，供断言） */
  function currentMonthRange(): [string, string] {
    const now = new Date();
    const pad = (n: number) => String(n).padStart(2, '0');
    const first = `${now.getFullYear()}-${pad(now.getMonth() + 1)}-01`;
    const last = new Date(now.getFullYear(), now.getMonth() + 1, 0);
    return [first, `${last.getFullYear()}-${pad(last.getMonth() + 1)}-${last.getDate().toString().padStart(2, '0')}`];
  }

  function renderWithProbe(initialEntry: string) {
    return render(
      <QueryClientProvider client={new QueryClient({ defaultOptions: { queries: { retry: false } } })}>
        <MemoryRouter initialEntries={[initialEntry]}>
          <EventAccountingPage />
          <LocationProbe />
        </MemoryRouter>
      </QueryClientProvider>,
    );
  }

  it('默认期间为整月（替换「月初～今天」）：查询请求携带当月 1 日至月末', async () => {
    renderPage('/accounting/event-accounting?eventId=2');
    await screen.findByText('P20261101001');
    const [from, to] = currentMonthRange();
    expect(mockedGet).toHaveBeenCalledWith(
      '/api/v1/accounting-events/2/records',
      expect.objectContaining({
        query: expect.objectContaining({ dateFrom: from, dateTo: to }),
      }),
    );
  });

  it('bizNo 条件经查询按钮进 URL；请求携带该条件', async () => {
    const user = userEvent.setup();
    renderWithProbe('/accounting/event-accounting?eventId=2');
    await screen.findByText('P20261101001');

    // 可排序表头 th 亦携带 aria-label，与输入框同名——改用 placeholder 定位输入框
    await user.type(screen.getByPlaceholderText('精确匹配'), 'P2026');
    await user.click(screen.getAllByRole('button', { name: /查\s*询/ })[0]);
    await vi.waitFor(() => {
      expect(document.querySelector('[data-testid="location-search"]')?.textContent).toContain('bizNo=P2026');
    });
    expect(mockedGet).toHaveBeenCalledWith(
      '/api/v1/accounting-events/2/records',
      expect.objectContaining({
        query: expect.objectContaining({ bizNo: 'P2026' }),
      }),
    );
  });

  it('未选事件时导出按钮为禁用态（占位不隐藏，评审收口）', async () => {
    renderPage('/accounting/event-accounting');
    expect(await screen.findByText('请先选择会计事件。')).toBeInTheDocument();
    expect(screen.getByRole('button', { name: /导\s*出/ })).toBeDisabled();
  });

  it('重置：清空筛选条件并恢复整月默认', async () => {
    const user = userEvent.setup();
    renderWithProbe('/accounting/event-accounting?eventId=2&status=GENERATED_ERROR&bizNo=P2026');
    await screen.findByText('P20261101001');

    await user.click(screen.getByRole('button', { name: /重\s*置/ }));
    await vi.waitFor(() => {
      const search = document.querySelector('[data-testid="location-search"]')?.textContent ?? '';
      expect(search).not.toContain('status=GENERATED_ERROR');
      expect(search).not.toContain('bizNo=P2026');
      expect(search).not.toContain('eventId=2');
      const [from, to] = currentMonthRange();
      expect(search).toContain(`dateFrom=${from}`);
      expect(search).toContain(`dateTo=${to}`);
    });
    // 草稿态同步清空（§4.2：重置清空条件并恢复默认期间；可排序表头 th 同名 aria-label，
    // 输入框以 placeholder 定位）
    expect((screen.getByPlaceholderText('精确匹配') as HTMLInputElement).value).toBe('');
  });
});

describe('EventAccountingPage B 端列表模式（B3b-2）', () => {
  /** 列表查询调用（不含事件下拉/批次组合请求）的最近 query 参数 */
  function lastRecordsQuery(): Record<string, unknown> {
    const calls = mockedGet.mock.calls.filter(([path]) => path === '/api/v1/accounting-events/2/records');
    return (calls.at(-1)?.[1] as { query?: Record<string, unknown> })?.query ?? {};
  }

  it('排序三态：点击会计日期表头写入 URL 并随请求发送；第三击取消清参（ADR-0010）', async () => {
    renderPage('/accounting/event-accounting?eventId=2');
    await screen.findByText('P20261101001');

    // 第一次点击：升序（scroll.y + fixed 列时 rc-table 渲染两份列头，取第一份）
    fireEvent.click(screen.getAllByRole('columnheader', { name: '会计日期' })[0]);
    await vi.waitFor(() => {
      expect(document.querySelector('[data-testid="location-search"]')?.textContent).toContain('sortField=accountingDate');
      expect(document.querySelector('[data-testid="location-search"]')?.textContent).toContain('sortOrder=asc');
    });
    await vi.waitFor(() => {
      expect(lastRecordsQuery()).toMatchObject({ sortField: 'accountingDate', sortOrder: 'asc' });
    });

    // 第二次点击：降序
    fireEvent.click(screen.getAllByRole('columnheader', { name: '会计日期' })[0]);
    await vi.waitFor(() => {
      expect(lastRecordsQuery()).toMatchObject({ sortField: 'accountingDate', sortOrder: 'desc' });
    });

    // 第三次点击：取消排序 → 清两参
    fireEvent.click(screen.getAllByRole('columnheader', { name: '会计日期' })[0]);
    await vi.waitFor(() => {
      const search = document.querySelector('[data-testid="location-search"]')?.textContent ?? '';
      expect(search).not.toContain('sortField');
      expect(search).not.toContain('sortOrder');
    });
    await vi.waitFor(() => {
      expect(lastRecordsQuery().sortField).toBeUndefined();
    });
  });

  it('排序变更页码归 1（§8.7）', async () => {
    renderPage('/accounting/event-accounting?eventId=2&page=2');
    await screen.findByText('P20261101001');

    fireEvent.click(screen.getAllByRole('columnheader', { name: '会计日期' })[0]);
    await vi.waitFor(() => {
      const search = document.querySelector('[data-testid="location-search"]')?.textContent ?? '';
      expect(search).toContain('sortField=accountingDate');
      expect(search).not.toContain('page=2');
      expect(lastRecordsQuery().page).toBe(1);
    });
  });

  it('列设置：隐藏冲销状态列并持久化；主标识列与操作列不可隐藏（§8.4）', async () => {
    renderPage('/accounting/event-accounting?eventId=2');
    await screen.findByText('P20261101001');

    fireEvent.click(screen.getAllByRole('button', { name: '列设置' })[0]);
    expect(screen.getByRole('checkbox', { name: '业务单号' })).toBeDisabled();
    expect(screen.getByRole('checkbox', { name: '操作' })).toBeDisabled();

    fireEvent.click(screen.getByRole('checkbox', { name: '冲销状态' }));
    await vi.waitFor(() => {
      expect(screen.queryAllByRole('columnheader', { name: '冲销状态' })).toHaveLength(0);
    });
    expect(window.localStorage.getItem('fmp4-cols.target-records')).toContain('reversal_status');

    // 恢复默认：清空隐藏集并移除持久化键
    // 勾选切换不关闭弹层（open 为组件内部 state），直接恢复默认
    fireEvent.click(screen.getByRole('button', { name: '恢复默认' }));
    await vi.waitFor(() => {
      expect(screen.queryAllByRole('columnheader', { name: '冲销状态' }).length).toBeGreaterThan(0);
    });
    expect(window.localStorage.getItem('fmp4-cols.target-records')).toBeNull();
  });

  it('空态两态之 no-result：有筛选空提示「清空筛选条件」并触发重置（§8.6 / §8.3 D-R1）', async () => {
    mockedGet.mockImplementation((path: string) => {
      if (path === '/api/v1/accounting-events') {
        return Promise.resolve({ total: 1, page: 1, pageSize: 200, list: [eventOption] });
      }
      if (path === '/api/v1/accounting-events/2/records') {
        return Promise.resolve({ total: 0, page: 1, pageSize: 20, list: [] });
      }
      return Promise.reject(new Error(`未预期的请求 ${path}`));
    });

    renderPage('/accounting/event-accounting?eventId=2&status=GENERATED_ERROR');
    expect(await screen.findByText('未找到符合条件的数据')).toBeInTheDocument();

    fireEvent.click(screen.getByRole('button', { name: '清空筛选条件' }));
    await vi.waitFor(() => {
      const search = document.querySelector('[data-testid="location-search"]')?.textContent ?? '';
      expect(search).not.toContain('status=GENERATED_ERROR');
    });
    // 重置口径清空全部可清条件（含作为查询前提的 eventId）→ 回到「请先选择会计事件」引导态
    expect(await screen.findByText('请先选择会计事件。')).toBeInTheDocument();
    await vi.waitFor(() => {
      const cleared = document.querySelector('[data-testid="location-search"]')?.textContent ?? '';
      expect(cleared).not.toContain('eventId=2');
    });
  });

  it('空态两态之 no-data：无条件空展示「暂无数据」（记录经执行批生成，无页内引导动作）', async () => {
    mockedGet.mockImplementation((path: string) => {
      if (path === '/api/v1/accounting-events') {
        return Promise.resolve({ total: 1, page: 1, pageSize: 200, list: [eventOption] });
      }
      if (path === '/api/v1/accounting-events/2/records') {
        return Promise.resolve({ total: 0, page: 1, pageSize: 20, list: [] });
      }
      return Promise.reject(new Error(`未预期的请求 ${path}`));
    });

    renderPage('/accounting/event-accounting?eventId=2');
    expect(await screen.findByText('暂无数据')).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: '清空筛选条件' })).toBeNull();
  });
});

function LocationProbe() {
  const location = useLocation();
  return <output data-testid="location-search">{location.search}</output>;
}
