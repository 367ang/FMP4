import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { fireEvent, render, screen, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { MemoryRouter, useLocation } from 'react-router-dom';
import { beforeEach, describe, expect, it, vi } from 'vitest';

import { ApiError, httpClient } from '@/api/client';
import BatchRunsPage from './BatchRunsPage';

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

const rowSucceeded = {
  id: 101,
  jobType: 'ACCOUNTING_GENERATION',
  status: 'SUCCEEDED',
  retryCount: 0,
  scheduledJobId: null,
  startedAt: '2026-11-29T01:00:00+08:00',
  finishedAt: '2026-11-29T01:05:00+08:00',
  createdAt: '2026-11-29T01:00:00+08:00',
  updatedAt: '2026-11-29T01:05:00+08:00',
  itemStatistics: { pending: 0, succeeded: 10, failed: 0, skipped: 0 },
};

const rowFailed = {
  id: 102,
  jobType: 'ACCOUNTING_GENERATION',
  status: 'FAILED',
  retryCount: 1,
  scheduledJobId: 1,
  errorMessage: '批次处理失败：1 项失败（第 3 条借贷不平）',
  startedAt: '2026-11-29T02:00:00+08:00',
  finishedAt: '2026-11-29T02:03:00+08:00',
  createdAt: '2026-11-29T02:00:00+08:00',
  updatedAt: '2026-11-29T02:03:00+08:00',
  itemStatistics: { pending: 2, succeeded: 8, failed: 2, skipped: 0 },
};

const rowInterrupted = {
  id: 103,
  jobType: 'INGESTION_SYNC',
  status: 'INTERRUPTED',
  retryCount: 0,
  scheduledJobId: null,
  startedAt: '2026-11-29T03:00:00+08:00',
  finishedAt: null,
  createdAt: '2026-11-29T03:00:00+08:00',
  updatedAt: '2026-11-29T03:30:00+08:00',
  itemStatistics: { pending: 5, succeeded: 3, failed: 0, skipped: 0 },
};

const rowPending = {
  id: 104,
  jobType: 'ACCOUNTING_ROLLBACK',
  status: 'PENDING',
  retryCount: 0,
  scheduledJobId: null,
  startedAt: null,
  finishedAt: null,
  createdAt: '2026-11-29T04:00:00+08:00',
  updatedAt: '2026-11-29T04:00:00+08:00',
  itemStatistics: { pending: 4, succeeded: 0, failed: 0, skipped: 0 },
};

const detailFailed = {
  id: 102,
  jobType: 'ACCOUNTING_GENERATION',
  status: 'FAILED',
  params: '{"dateFrom":"2026-11-01"}',
  retryCount: 1,
  errorMessage: '第 3 条借贷不平：贷方合计 12,000.00 ≠ 借方合计 12,001.00',
  scheduledJobId: 1,
  startedAt: '2026-11-29T02:00:00+08:00',
  finishedAt: '2026-11-29T02:03:00+08:00',
  createdAt: '2026-11-29T02:00:00+08:00',
  updatedAt: '2026-11-29T02:03:00+08:00',
  itemStatistics: { pending: 2, succeeded: 8, failed: 2, skipped: 0 },
  latestRun: {
    id: 55,
    batchId: 102,
    workerId: 'worker-9f2c',
    status: 'FAILED',
    startedAt: '2026-11-29T02:00:00+08:00',
    heartbeatAt: '2026-11-29T02:01:00+08:00',
    finishedAt: '2026-11-29T02:03:00+08:00',
    errorMessage: '租约超期前处理失败：第 3 条借贷不平',
  },
};

/** 逐条明细（工单 09b：排序 updated_at 倒序，b 后处理在前） */
const itemRows = [
  {
    itemKey: 'biz-0002',
    status: 'SUCCEEDED',
    resultMessage: 'IT 处理完成：biz-0002',
    createdAt: '2026-11-29T02:00:00+08:00',
    updatedAt: '2026-11-29T02:02:00+08:00',
  },
  {
    itemKey: 'biz-0001',
    status: 'FAILED',
    resultMessage: '第 3 条借贷不平：贷方合计 12,000.00 ≠ 借方合计 12,001.00',
    createdAt: '2026-11-29T02:00:00+08:00',
    updatedAt: '2026-11-29T02:01:00+08:00',
  },
];

const runRows = [
  {
    id: 55,
    batchId: 102,
    workerId: 'worker-9f2c',
    status: 'FAILED',
    startedAt: '2026-11-29T02:00:00+08:00',
    heartbeatAt: '2026-11-29T02:01:00+08:00',
    finishedAt: '2026-11-29T02:03:00+08:00',
    errorMessage: '租约超期前处理失败：第 3 条借贷不平',
  },
  {
    id: 54,
    batchId: 101,
    workerId: 'worker-a1b2',
    status: 'SUCCEEDED',
    startedAt: '2026-11-29T01:00:00+08:00',
    heartbeatAt: '2026-11-29T01:02:00+08:00',
    finishedAt: '2026-11-29T01:05:00+08:00',
    errorMessage: null,
  },
];

function renderPage(initialEntry = '/jobs/batches') {
  const queryClient = new QueryClient({ defaultOptions: { queries: { retry: false } } });
  return {
    queryClient,
    ...render(
      <QueryClientProvider client={queryClient}>
        <MemoryRouter initialEntries={[initialEntry]}>
          <BatchRunsPage />
          <LocationProbe />
        </MemoryRouter>
      </QueryClientProvider>,
    ),
  };
}

/** 批次 102 的账务生成业务扩展（GET /api/v1/accounting-batches/102，P5-11） */
const accountingDetail102 = {
  batchId: 102,
  jobType: 'ACCOUNTING_GENERATION',
  accountingEventId: 5,
  accountingDateFrom: '2026-11-29',
  accountingDateTo: '2026-11-29',
  releaseId: 9,
  requestId: 'sched-102',
  createdBy: 'system',
  createdAt: '2026-11-29T02:00:00+08:00',
  dateWindow: 'TODAY',
};

/** 手动发起的账务生成批（#101，绝对日期 + 显式版本，无日期窗口） */
const detailSucceededManual = {
  id: 101,
  jobType: 'ACCOUNTING_GENERATION',
  status: 'SUCCEEDED',
  params: '{"eventId":5,"releaseId":8,"dateFrom":"2026-11-01","dateTo":"2026-11-01"}',
  retryCount: 0,
  errorMessage: null,
  scheduledJobId: null,
  startedAt: '2026-11-29T01:00:00+08:00',
  finishedAt: '2026-11-29T01:05:00+08:00',
  createdAt: '2026-11-29T01:00:00+08:00',
  updatedAt: '2026-11-29T01:05:00+08:00',
  itemStatistics: { pending: 0, succeeded: 10, failed: 0, skipped: 0 },
  latestRun: null,
};

/** 手动发起的账务生成批 #101 的业务扩展 */
const accountingDetail101 = {
  ...accountingDetail102,
  batchId: 101,
  requestId: 'manual-101',
  createdBy: 'fin-user-01',
  releaseId: 8,
  dateWindow: null,
};

function mockBatches(
  rows = [rowSucceeded, rowFailed, rowInterrupted, rowPending],
  total = rows.length,
) {
  mockedGet.mockImplementation((path: string, options?: { query?: Record<string, unknown> }) => {
    if (path === '/api/v1/batch-jobs')
      return Promise.resolve({
        total,
        page: options?.query?.page,
        pageSize: options?.query?.pageSize,
        list: rows,
      });
    if (path === '/api/v1/batch-jobs/101') return Promise.resolve(detailSucceededManual);
    if (path === '/api/v1/batch-jobs/102') return Promise.resolve(detailFailed);
    if (path === '/api/v1/batch-jobs/102/items')
      return Promise.resolve({
        total: itemRows.length,
        page: options?.query?.page ?? 1,
        pageSize: options?.query?.pageSize ?? 10,
        list: itemRows,
      });
    if (path === '/api/v1/accounting-batches/101') return Promise.resolve(accountingDetail101);
    if (path === '/api/v1/accounting-batches/102') return Promise.resolve(accountingDetail102);
    if (path === '/api/v1/job-runs')
      return Promise.resolve({ total: runRows.length, page: 1, pageSize: 20, list: runRows });
    return Promise.reject(new Error(`未预期的请求 ${path}`));
  });
}

beforeEach(() => {
  mockedGet.mockReset();
  mockedPost.mockReset();
  mockBatches();
});

describe('BatchRunsPage 运行日志与批次页（P5-10）', () => {
  it('批次列表渲染：状态走 StatusTag 字典、四态统计、时间列；重跑按钮仅 INTERRUPTED/FAILED 可用', async () => {
    renderPage();

    expect((await screen.findAllByText('#102')).length).toBeGreaterThan(0);
    // 状态字典：已成功 / 失败 / 已中断 / 等待执行
    expect(screen.getAllByText('已成功').length).toBeGreaterThan(0);
    expect(screen.getAllByText('失败').length).toBeGreaterThan(0);
    expect(screen.getAllByText('已中断').length).toBeGreaterThan(0);
    expect(screen.getAllByText('等待执行').length).toBeGreaterThan(0);
    // 四态统计（SQL 聚合）
    expect(screen.getByText(/成功 8 · 失败 2 · 跳过 0 · 等待 2/)).toBeInTheDocument();
    expect(screen.getByText(/成功 10 · 失败 0 · 跳过 0 · 等待 0/)).toBeInTheDocument();
    // 重跑仅对 INTERRUPTED/FAILED 开放（101 成功、104 等待无入口）
    expect(screen.getAllByRole('button', { name: '重跑' }).length).toBe(2);
    expect(screen.getByText('2026-11-29 01:00')).toBeInTheDocument();
    expect(screen.getByText('2026-11-29 01:05')).toBeInTheDocument();
  });

  it('筛选进 URL：状态筛选触发携带 status 的服务端查询（默认当月）', async () => {
    const user = userEvent.setup();
    renderPage();
    await screen.findAllByText('#102');

    // combobox 顺序：任务类型、状态、分页大小
    await user.click(screen.getAllByRole('combobox')[1]);
    const dropdown = await vi.waitFor(() => {
      const el = document.querySelector('.ant-select-dropdown:not(.ant-select-dropdown-hidden)');
      expect(el).not.toBeNull();
      return el as HTMLElement;
    });
    await user.click(within(dropdown).getByText('失败'));

    await vi.waitFor(() => {
      expect(mockedGet).toHaveBeenCalledWith(
        '/api/v1/batch-jobs',
        expect.objectContaining({
          query: expect.objectContaining({ status: 'FAILED' }),
        }),
      );
    });
    expect(mockedGet).toHaveBeenCalledWith(
      '/api/v1/batch-jobs',
      expect.objectContaining({
        query: expect.objectContaining({ dateFrom: expect.stringMatching(/^\d{4}-\d{2}-01$/) }),
      }),
    );
  });

  it('运行日志 Tab：切换后渲染运行记录列表（worker/状态/错误信息）', async () => {
    const user = userEvent.setup();
    renderPage();
    await screen.findAllByText('#102');

    await user.click(screen.getByText('运行日志'));

    expect(await screen.findByText('worker-9f2c')).toBeInTheDocument();
    expect(screen.getByText('worker-a1b2')).toBeInTheDocument();
    expect(screen.getByText(/租约超期前处理失败：第 3 条借贷不平/)).toBeInTheDocument();
    expect(mockedGet).toHaveBeenCalledWith('/api/v1/job-runs', expect.anything());
  });

  it('批次详情抽屉：params、item 统计、批次错误信息、最近一次运行及其错误信息', async () => {
    const user = userEvent.setup();
    renderPage();
    await screen.findAllByText('#102');

    await user.click(screen.getAllByRole('button', { name: '详情' })[1]);
    const drawer = document.querySelector('.ant-drawer-content') as HTMLElement;
    expect(await within(drawer).findByText('批次详情 #102')).toBeInTheDocument();
    // params 美化展示
    expect(within(drawer).getByText(/"dateFrom": "2026-11-01"/)).toBeInTheDocument();
    // item 四态统计
    expect(within(drawer).getByText('成功 8')).toBeInTheDocument();
    expect(within(drawer).getByText('失败 2')).toBeInTheDocument();
    expect(within(drawer).getByText('等待 2')).toBeInTheDocument();
    expect(within(drawer).getByText('跳过 0')).toBeInTheDocument();
    // 批次级错误信息 + 最近一次运行（worker/状态/错误信息）；错误文案与逐条 resultMessage 重复出现
    expect(
      within(drawer).getAllByText(/第 3 条借贷不平：贷方合计 12,000.00 ≠ 借方合计 12,001.00/)
        .length,
    ).toBeGreaterThan(0);
    expect(within(drawer).getByText('最近一次运行')).toBeInTheDocument();
    expect(within(drawer).getByText('worker-9f2c')).toBeInTheDocument();
    expect(within(drawer).getByText(/租约超期前处理失败：第 3 条借贷不平/)).toBeInTheDocument();
    // 账务生成批业务块（P5-11）：日期窗口、解析后的会计日期范围、release_id、版本来源（计划）
    expect(within(drawer).getByText('账务生成批次')).toBeInTheDocument();
    expect(within(drawer).getByText('TODAY')).toBeInTheDocument();
    expect(within(drawer).getByText('2026-11-29 ~ 2026-11-29')).toBeInTheDocument();
    expect(within(drawer).getByText('#9')).toBeInTheDocument();
    expect(within(drawer).getByText('计划')).toBeInTheDocument();
  });

  it('批次详情抽屉：手动批版本来源展示「手动」且无日期窗口；非会计类型不请求 accounting-batches 端点', async () => {
    const user = userEvent.setup();
    renderPage();
    await screen.findAllByText('#102');

    // 手动账务生成批（#101，scheduledJobId 为空）：版本来源「手动」，日期窗口 —
    await user.click(screen.getAllByRole('button', { name: '详情' })[0]);
    let drawer = document.querySelector('.ant-drawer-content') as HTMLElement;
    expect(await within(drawer).findByText('账务生成批次')).toBeInTheDocument();
    expect(within(drawer).getByText('手动')).toBeInTheDocument();
    expect(within(drawer).getByText('#8')).toBeInTheDocument();

    await user.click(document.querySelector('.ant-drawer-close') as HTMLElement);

    // 打开 INGESTION_SYNC 批次（#103）的抽屉：不应请求 /api/v1/accounting-batches/*
    await user.click(screen.getAllByRole('button', { name: '详情' })[2]);
    drawer = document.querySelector('.ant-drawer-content') as HTMLElement;
    expect(await within(drawer).findByText('批次详情 #103')).toBeInTheDocument();
    expect(mockedGet.mock.calls.some((call) => String(call[0]).startsWith('/api/v1/accounting-batches/103'))).toBe(false);
    expect(within(drawer).queryByText('账务生成批次')).not.toBeInTheDocument();
  });

  it('批次详情抽屉：逐条结果表渲染明细键/状态/失败原因（服务端分页默认首页）', async () => {
    const user = userEvent.setup();
    renderPage();
    await screen.findAllByText('#102');

    await user.click(screen.getAllByRole('button', { name: '详情' })[1]);
    const drawer = document.querySelector('.ant-drawer-content') as HTMLElement;
    expect(await within(drawer).findByText('逐条结果')).toBeInTheDocument();
    // 明细键与状态字典文案
    expect(within(drawer).getByText('biz-0002')).toBeInTheDocument();
    expect(within(drawer).getByText('biz-0001')).toBeInTheDocument();
    // resultMessage 完整展示（不省略）；失败原因与批次错误信息文案相同，可能多处出现
    expect(within(drawer).getByText('IT 处理完成：biz-0002')).toBeInTheDocument();
    expect(
      within(drawer).getAllByText(/第 3 条借贷不平：贷方合计 12,000.00 ≠ 借方合计 12,001.00/)
        .length,
    ).toBeGreaterThan(0);
    // 服务端分页：默认第 1 页、pageSize 10
    expect(mockedGet).toHaveBeenCalledWith(
      '/api/v1/batch-jobs/102/items',
      expect.objectContaining({
        query: expect.objectContaining({ page: 1, pageSize: 10 }),
      }),
    );
    expect(within(drawer).getByText('共 2 条')).toBeInTheDocument();
  });

  it('批次详情抽屉：逐条结果状态筛选与服务端翻页', async () => {
    const user = userEvent.setup();
    mockedGet.mockImplementation((path: string, options?: { query?: Record<string, unknown> }) => {
      if (path === '/api/v1/batch-jobs')
        return Promise.resolve({
          total: 4,
          page: 1,
          pageSize: 20,
          list: [rowSucceeded, rowFailed, rowInterrupted, rowPending],
        });
      if (path === '/api/v1/batch-jobs/102') return Promise.resolve(detailFailed);
      // total 15 才能翻到第 2 页
      if (path === '/api/v1/batch-jobs/102/items')
        return Promise.resolve({
          total: 15,
          page: options?.query?.page ?? 1,
          pageSize: options?.query?.pageSize ?? 10,
          list: itemRows,
        });
      return Promise.reject(new Error(`未预期的请求 ${path}`));
    });
    renderPage();
    await screen.findAllByText('#102');

    await user.click(screen.getAllByRole('button', { name: '详情' })[1]);
    const drawer = document.querySelector('.ant-drawer-content') as HTMLElement;
    await within(drawer).findByText('逐条结果');

    // 状态筛选：选「失败」→ 服务端查询携带 status
    await user.click(within(drawer).getAllByRole('combobox')[0]);
    const dropdown = await vi.waitFor(() => {
      const el = document.querySelector('.ant-select-dropdown:not(.ant-select-dropdown-hidden)');
      expect(el).not.toBeNull();
      return el as HTMLElement;
    });
    await user.click(within(dropdown).getByText('失败'));
    await vi.waitFor(() => {
      expect(mockedGet).toHaveBeenCalledWith(
        '/api/v1/batch-jobs/102/items',
        expect.objectContaining({
          query: expect.objectContaining({ status: 'FAILED' }),
        }),
      );
    });

    // 服务端翻页：点第 2 页 → 携带 page=2
    const page2 = drawer.querySelector('.ant-pagination-item-2');
    expect(page2).not.toBeNull();
    await user.click(page2 as HTMLElement);
    await vi.waitFor(() => {
      expect(mockedGet).toHaveBeenCalledWith(
        '/api/v1/batch-jobs/102/items',
        expect.objectContaining({
          query: expect.objectContaining({ page: 2 }),
        }),
      );
    });
  });

  it('批次详情抽屉：逐条结果空态', async () => {
    const user = userEvent.setup();
    mockedGet.mockImplementation((path: string) => {
      if (path === '/api/v1/batch-jobs')
        return Promise.resolve({ total: 1, page: 1, pageSize: 20, list: [rowFailed] });
      if (path === '/api/v1/batch-jobs/102') return Promise.resolve(detailFailed);
      if (path === '/api/v1/batch-jobs/102/items')
        return Promise.resolve({ total: 0, page: 1, pageSize: 10, list: [] });
      return Promise.reject(new Error(`未预期的请求 ${path}`));
    });
    renderPage();
    await screen.findAllByText('#102');

    await user.click(screen.getAllByRole('button', { name: '详情' })[0]);
    const drawer = document.querySelector('.ant-drawer-content') as HTMLElement;
    expect(await within(drawer).findByText('暂无明细')).toBeInTheDocument();
  });

  it('批次列表错误信息列：摘要展示且 Tooltip 显示全文', async () => {
    const user = userEvent.setup();
    renderPage();
    await screen.findAllByText('#102');

    const cell = screen.getByText('批次处理失败：1 项失败（第 3 条借贷不平）');
    expect(cell).toBeInTheDocument();
    await user.hover(cell);
    const tooltip = await screen.findByRole('tooltip');
    expect(tooltip).toHaveTextContent('批次处理失败：1 项失败（第 3 条借贷不平）');
  });

  it('重跑：二次确认展示影响范围 → rerun → 轮询至终态 → 失效批次与运行日志缓存', async () => {
    const user = userEvent.setup();
    const { queryClient } = renderPage();
    const invalidateSpy = vi.spyOn(queryClient, 'invalidateQueries');
    mockedPost.mockImplementation((path: string) => {
      if (path === '/api/v1/batch-jobs/102/rerun')
        return Promise.resolve({
          id: 102,
          jobType: 'ACCOUNTING_GENERATION',
          status: 'PENDING',
          retryCount: 2,
        });
      return Promise.reject(new Error(`未预期的请求 ${path}`));
    });
    let pollCount = 0;
    mockedGet.mockImplementation((path: string) => {
      if (path === '/api/v1/batch-jobs' && pollCount === 0)
        return Promise.resolve({
          total: 4,
          page: 1,
          pageSize: 20,
          list: [rowSucceeded, rowFailed, rowInterrupted, rowPending],
        });
      if (path === '/api/v1/batch-jobs/102') {
        pollCount += 1;
        return Promise.resolve({
          ...detailFailed,
          status: pollCount === 1 ? 'RUNNING' : 'SUCCEEDED',
          errorMessage: null,
        });
      }
      if (path === '/api/v1/batch-jobs')
        return Promise.resolve({ total: 4, page: 1, pageSize: 20, list: [] });
      if (path === '/api/v1/job-runs')
        return Promise.resolve({ total: 0, page: 1, pageSize: 20, list: [] });
      return Promise.reject(new Error(`未预期的请求 ${path}`));
    });
    await screen.findAllByText('#102');

    await user.click(screen.getAllByRole('button', { name: '重跑' })[0]);
    // 二次确认展示影响范围：批次号、任务类型、幂等重跑说明
    const modal = document.querySelector('.ant-modal-content') as HTMLElement;
    expect(within(modal).getByText('影响范围')).toBeInTheDocument();
    expect(within(modal).getAllByText('#102').length).toBeGreaterThan(0);
    expect(within(modal).getAllByText('ACCOUNTING_GENERATION').length).toBeGreaterThan(0);
    expect(within(modal).getByText(/已成功明细靠 item_key 幂等跳过/)).toBeInTheDocument();

    await user.click(within(modal).getByRole('button', { name: '确认重跑' }));
    await vi.waitFor(() => {
      expect(mockedPost).toHaveBeenCalledWith('/api/v1/batch-jobs/102/rerun');
    });
    // 轮询至终态（终态后组件随批次号清空而卸载）
    expect(await screen.findByText('重跑批次已完成，列表已刷新')).toBeInTheDocument();
    expect(mockedGet).toHaveBeenCalledWith('/api/v1/batch-jobs/102', expect.anything());
    // 终态后失效批次列表与运行日志缓存
    await vi.waitFor(() => {
      expect(invalidateSpy).toHaveBeenCalledWith({ queryKey: ['batchJobs'] });
      expect(invalidateSpy).toHaveBeenCalledWith({ queryKey: ['jobRuns'] });
    });
  });

  it('批次列表查询失败：ErrorAlert 展示统一错误体 code 与 traceId', async () => {
    mockedGet.mockRejectedValue(
      new ApiError(400, {
        code: 'JOB_QUERY_SPAN_TOO_LARGE',
        message: '日期跨度最多 31 天',
        traceId: 'trace-batch',
      }),
    );
    renderPage();

    expect(await screen.findByText('JOB_QUERY_SPAN_TOO_LARGE')).toBeInTheDocument();
    expect(screen.getByText(/日期跨度最多 31 天/)).toBeInTheDocument();
    expect(screen.getByText('trace-batch')).toBeInTheDocument();
  });
});

describe('BatchRunsPage B 端列表模式（B3b-2）', () => {
  /** 最近一次列表查询的 query 参数 */
  function lastQuery(path: string): Record<string, unknown> {
    const calls = mockedGet.mock.calls.filter(([p]) => p === path);
    return (calls.at(-1)?.[1] as { query?: Record<string, unknown> })?.query ?? {};
  }

  function currentSearch(): string {
    return document.querySelector('[data-testid="location-search"]')?.textContent ?? '';
  }

  it('批次表排序三态：点击状态表头写入 URL 并随请求发送；第三击取消清参（ADR-0010）', async () => {
    renderPage();
    await screen.findAllByText('#102');

    // 第一次点击：升序（scroll.y + fixed 列时 rc-table 渲染两份列头，取第一份）
    fireEvent.click(screen.getAllByRole('columnheader', { name: '状态' })[0]);
    await vi.waitFor(() => {
      expect(currentSearch()).toContain('sortField=status');
      expect(currentSearch()).toContain('sortOrder=asc');
    });
    await vi.waitFor(() => {
      expect(lastQuery('/api/v1/batch-jobs')).toMatchObject({ sortField: 'status', sortOrder: 'asc' });
    });

    // 第二次点击：降序
    fireEvent.click(screen.getAllByRole('columnheader', { name: '状态' })[0]);
    await vi.waitFor(() => {
      expect(lastQuery('/api/v1/batch-jobs')).toMatchObject({ sortField: 'status', sortOrder: 'desc' });
    });

    // 第三次点击：取消排序 → 清两参
    fireEvent.click(screen.getAllByRole('columnheader', { name: '状态' })[0]);
    await vi.waitFor(() => {
      expect(currentSearch()).not.toContain('sortField');
      expect(lastQuery('/api/v1/batch-jobs').sortField).toBeUndefined();
    });
  });

  it('批次表排序变更页码归 1（§8.7）', async () => {
    renderPage('/jobs/batches?page=2');
    await screen.findAllByText('#102');

    fireEvent.click(screen.getAllByRole('columnheader', { name: '任务类型' })[0]);
    await vi.waitFor(() => {
      expect(currentSearch()).toContain('sortField=jobType');
      expect(currentSearch()).not.toContain('page=2');
      expect(lastQuery('/api/v1/batch-jobs').page).toBe(1);
    });
  });

  it('运行日志表排序：点击批次 ID 表头写入 URL 并随请求发送（ADR-0010）', async () => {
    const user = userEvent.setup();
    renderPage();
    await screen.findAllByText('#102');

    await user.click(screen.getByText('运行日志'));
    await screen.findByText('worker-9f2c');

    fireEvent.click(screen.getAllByRole('columnheader', { name: '批次 ID' })[0]);
    await vi.waitFor(() => {
      expect(currentSearch()).toContain('sortField=batchId');
      expect(lastQuery('/api/v1/job-runs')).toMatchObject({ sortField: 'batchId', sortOrder: 'asc' });
    });
  });

  it('另一 Tab 的残留排序键不写入本端点请求（跨端点白名单隔离）', async () => {
    const user = userEvent.setup();
    renderPage();
    await screen.findAllByText('#102');

    // 批次表按 jobType 排序后切到运行日志：jobType 不在 /job-runs 白名单，请求不携带
    fireEvent.click(screen.getAllByRole('columnheader', { name: '任务类型' })[0]);
    await vi.waitFor(() => {
      expect(lastQuery('/api/v1/batch-jobs')).toMatchObject({ sortField: 'jobType' });
    });
    await user.click(screen.getByText('运行日志'));
    await screen.findByText('worker-9f2c');
    await vi.waitFor(() => {
      expect(lastQuery('/api/v1/job-runs').sortField).toBeUndefined();
    });
  });

  it('列设置：批次表隐藏错误信息列并持久化（fmp4-cols.batch-jobs）', async () => {
    renderPage();
    await screen.findAllByText('#102');

    fireEvent.click(screen.getAllByRole('button', { name: '列设置' })[0]);
    expect(screen.getByRole('checkbox', { name: '批次 ID' })).toBeDisabled();
    expect(screen.getByRole('checkbox', { name: '操作' })).toBeDisabled();

    fireEvent.click(screen.getByRole('checkbox', { name: '错误信息' }));
    await vi.waitFor(() => {
      expect(screen.queryAllByRole('columnheader', { name: '错误信息' })).toHaveLength(0);
    });
    expect(window.localStorage.getItem('fmp4-cols.batch-jobs')).toContain('errorMessage');
  });

  it('列设置：运行日志表齿轮在末列表头，隐藏 worker 列并持久化（fmp4-cols.job-runs）', async () => {
    const user = userEvent.setup();
    renderPage();
    await screen.findAllByText('#102');
    await user.click(screen.getByText('运行日志'));
    await screen.findByText('worker-9f2c');

    // 运行日志表无操作列，齿轮置于末列（错误信息）表头；批次 Tab 面板仍挂载，取运行日志面板内的齿轮
    const runsPane = document.querySelectorAll('.ant-tabs-tabpane')[1] as HTMLElement;
    expect(runsPane).toBeDefined();
    fireEvent.click(within(runsPane).getAllByRole('button', { name: '列设置' })[0]);
    // Dropdown 弹层挂在 body 门户（不在面板内），勾选项以全局查询；同一时刻仅一个弹层开启
    expect(screen.getByRole('checkbox', { name: '运行 ID' })).toBeDisabled();

    fireEvent.click(screen.getByRole('checkbox', { name: 'worker' }));
    await vi.waitFor(() => {
      expect(within(runsPane).queryAllByRole('columnheader', { name: 'worker' })).toHaveLength(0);
    });
    expect(window.localStorage.getItem('fmp4-cols.job-runs')).toContain('workerId');
  });

  it('空态两态之 no-result：批次表有筛选空提示「清空筛选条件」并触发重置（§8.6 / §8.3 D-R1）', async () => {
    mockedGet.mockImplementation((path: string) => {
      if (path === '/api/v1/batch-jobs') return Promise.resolve({ total: 0, page: 1, pageSize: 20, list: [] });
      if (path === '/api/v1/job-runs') return Promise.resolve({ total: 0, page: 1, pageSize: 20, list: [] });
      return Promise.reject(new Error(`未预期的请求 ${path}`));
    });
    renderPage('/jobs/batches?jobType=ACCOUNTING_GENERATION&status=FAILED');
    expect(await screen.findByText('未找到符合条件的数据')).toBeInTheDocument();

    fireEvent.click(screen.getByRole('button', { name: '清空筛选条件' }));
    await vi.waitFor(() => {
      const search = currentSearch();
      expect(search).not.toContain('jobType=');
      expect(search).not.toContain('status=FAILED');
    });
    // 重置后无条件 → 回到 no-data 态
    expect(await screen.findByText('暂无数据')).toBeInTheDocument();
  });

  it('空态两态之 no-data：无条件空展示「暂无数据」（批次经各业务入口创建，无页内引导动作）', async () => {
    mockedGet.mockImplementation((path: string) => {
      if (path === '/api/v1/batch-jobs') return Promise.resolve({ total: 0, page: 1, pageSize: 20, list: [] });
      if (path === '/api/v1/job-runs') return Promise.resolve({ total: 0, page: 1, pageSize: 20, list: [] });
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
