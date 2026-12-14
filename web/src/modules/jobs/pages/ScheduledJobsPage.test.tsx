import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { fireEvent, render, screen, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { MemoryRouter, useLocation } from 'react-router-dom';
import { ApiError } from '@/api/client';
import { beforeEach, describe, expect, it, vi } from 'vitest';

import { httpClient } from '@/api/client';
import ScheduledJobsPage from './ScheduledJobsPage';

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
const mockedPut = httpClient.put as unknown as ReturnType<typeof vi.fn>;

const jobEnabled = {
  id: 1,
  jobCode: 'INGESTION_SYNC',
  jobType: 'INGESTION_SYNC',
  cron: '0 */5 * * * *',
  params: null,
  enabled: true,
  nextRunAt: '2026-11-29T16:05:00+08:00',
  lastRunAt: '2026-11-29T16:00:00+08:00',
  rowVersion: 0,
  createdAt: '2026-11-01T09:00:00+08:00',
  updatedAt: '2026-11-29T10:00:00+08:00',
};

const jobDisabled = {
  id: 2,
  jobCode: 'ACCOUNTING_DAILY',
  jobType: 'ACCOUNTING_GENERATION',
  cron: '0 0 1 * * *',
  params: '{"dateFrom":"TODAY"}',
  enabled: false,
  nextRunAt: null,
  lastRunAt: '2026-11-28T01:00:00+08:00',
  rowVersion: 3,
  createdAt: '2026-11-20T09:00:00+08:00',
  updatedAt: '2026-11-28T10:00:00+08:00',
};

function renderPage(initialEntry = '/jobs/scheduled-jobs') {
  const queryClient = new QueryClient({ defaultOptions: { queries: { retry: false } } });
  return { queryClient, ...render(
    <QueryClientProvider client={queryClient}>
      <MemoryRouter initialEntries={[initialEntry]}>
        <ScheduledJobsPage />
        <LocationProbe />
      </MemoryRouter>
    </QueryClientProvider>,
  ) };
}

function mockList(rows: unknown[] = [jobEnabled, jobDisabled], total = rows.length) {
  mockedGet.mockImplementation((path: string, options?: { query?: Record<string, unknown> }) => {
    if (path === '/api/v1/scheduled-jobs') return Promise.resolve({ total, page: options?.query?.page, pageSize: options?.query?.pageSize, list: rows });
    if (path === '/api/v1/accounting-events') return Promise.resolve({ total: 2, page: 1, pageSize: 200, list: [frozenEvent, draftEvent] });
    if (/^\/api\/v1\/batch-jobs\/\d+$/.test(path)) return Promise.resolve({ id: Number(path.split('/').pop()), jobType: 'ACCOUNTING_GENERATION', status: 'SUCCEEDED', retryCount: 0 });
    return Promise.reject(new Error(`未预期的请求 ${path}`));
  });
}

/** 会计事件下拉夹具：一冻结一草稿（下拉仅列已冻结，P5-11） */
const frozenEvent = { id: 5, code: 'EV-PAY', name: '支付单入账', status: 'FROZEN' };
const draftEvent = { id: 6, code: 'EV-DRAFT', name: '草稿事件', status: 'DRAFT' };

/** 结构化参数的账务生成计划（编辑回显与类型切换用例） */
const jobAccounting = {
  id: 3,
  jobCode: 'ACCOUNTING_DAILY_2',
  jobType: 'ACCOUNTING_GENERATION',
  cron: '0 0 2 * * *',
  params: '{"eventId":5,"dateWindow":"TODAY"}',
  enabled: true,
  nextRunAt: null,
  lastRunAt: null,
  rowVersion: 1,
  createdAt: '2026-11-29T09:00:00+08:00',
  updatedAt: '2026-11-29T10:00:00+08:00',
};

beforeEach(() => {
  mockedGet.mockReset();
  mockedPost.mockReset();
  mockedPut.mockReset();
  mockList();
});

describe('ScheduledJobsPage 计划任务页（P5-10）', () => {
  it('渲染列表：编码/Cron/启停走 StatusTag 字典/参数摘要/下次·最近运行时间', async () => {
    renderPage();

    expect((await screen.findAllByText('INGESTION_SYNC')).length).toBeGreaterThan(0);
    expect(screen.getByText('0 */5 * * * *')).toBeInTheDocument();
    // 启停状态走字典：启用（success 色）/已停用（中性灰），文字始终在
    expect(screen.getByText('启用')).toBeInTheDocument();
    expect(screen.getByText('已停用')).toBeInTheDocument();
    expect(screen.getByText('{"dateFrom":"TODAY"}')).toBeInTheDocument();
    // ISO 时间戳格式化展示
    expect(screen.getByText('2026-11-29 16:05')).toBeInTheDocument();
    expect(screen.getByText('2026-11-28 01:00')).toBeInTheDocument();
  });

  it('服务端分页：翻页写入 page 并携带分页参数重新查询（默认当月）', async () => {
    const user = userEvent.setup();
    mockList([jobEnabled, jobDisabled], 41);
    renderPage();

    await screen.findAllByText('INGESTION_SYNC');
    // 默认当月：查询参数带当月 1 日至月末
    const firstCall = mockedGet.mock.calls[0];
    expect(firstCall[1].query.dateFrom).toMatch(/^\d{4}-\d{2}-01$/);

    await user.click(document.querySelector('.ant-pagination-item-2') as HTMLElement);
    await vi.waitFor(() => {
      expect(mockedGet).toHaveBeenLastCalledWith('/api/v1/scheduled-jobs', expect.objectContaining({
        query: expect.objectContaining({ page: 2 }),
      }));
    });
  });

  it('新建表单校验：Cron 非法提示（6 字段）与必填校验', async () => {
    const user = userEvent.setup();
    renderPage();
    await screen.findAllByText('INGESTION_SYNC');

    await user.click(screen.getByRole('button', { name: '新建计划任务' }));
    const modal = document.querySelector('.ant-modal-content') as HTMLElement;
    await user.type(within(modal).getByLabelText('任务编码'), 'ACCOUNTING_DAILY');
    await user.click(within(modal).getByLabelText('Cron 表达式'));
    await user.keyboard('0 0 1 * *');
    await user.click(modal.querySelector('.ant-modal-footer .ant-btn-primary') as HTMLElement);

    expect(await within(modal).findByText('Cron 须为 Spring 6 字段格式（秒 分 时 日 月 周），如 0 0 1 * * *')).toBeInTheDocument();
    // 未提交：创建接口未被调用
    expect(mockedPost).not.toHaveBeenCalled();
  });

  it('新建提交成功：POST 携带表单值并失效列表缓存', async () => {
    const user = userEvent.setup();
    const { queryClient } = renderPage();
    const invalidateSpy = vi.spyOn(queryClient, 'invalidateQueries');
    mockedPost.mockResolvedValueOnce(jobEnabled);
    await screen.findAllByText('INGESTION_SYNC');

    await user.click(screen.getByRole('button', { name: '新建计划任务' }));
    const modal = document.querySelector('.ant-modal-content') as HTMLElement;
    await user.type(within(modal).getByLabelText('任务编码'), 'INGESTION_NIGHTLY');
    // 任务类型下拉选择（接口同步：JSON 文本框路径）
    await user.click(within(modal).getAllByRole('combobox')[0]);
    const dropdown = await vi.waitFor(() => {
      const el = document.querySelector('.ant-select-dropdown:not(.ant-select-dropdown-hidden)');
      expect(el).not.toBeNull();
      return el as HTMLElement;
    });
    await user.click(within(dropdown).getByText('接口同步（INGESTION_SYNC）'));
    await user.type(within(modal).getByLabelText('Cron 表达式'), '0 0 1 * * *');
    await user.click(modal.querySelector('.ant-modal-footer .ant-btn-primary') as HTMLElement);

    await vi.waitFor(() => {
      expect(mockedPost).toHaveBeenCalledWith('/api/v1/scheduled-jobs', expect.objectContaining({
        body: expect.objectContaining({ jobCode: 'INGESTION_NIGHTLY', jobType: 'INGESTION_SYNC', cron: '0 0 1 * * *' }),
      }));
    });
    await vi.waitFor(() => {
      expect(invalidateSpy).toHaveBeenCalledWith({ queryKey: ['scheduledJobs'] });
    });
    // 非账务生成类型：不请求会计事件端点（P5-11）
    expect(mockedGet.mock.calls.some((call) => call[0] === '/api/v1/accounting-events')).toBe(false);
  });

  it('编辑会计类型计划切换任务类型：清空结构化参数残留，提交不携带原 params', async () => {
    const user = userEvent.setup();
    mockedPut.mockResolvedValueOnce({ ...jobAccounting, rowVersion: 2 });
    mockList([jobEnabled, jobDisabled, jobAccounting]);
    renderPage();
    await screen.findAllByText('INGESTION_SYNC');

    // 打开结构化参数计划的编辑表单：会计事件已从 params 还原
    const row = screen.getByText('ACCOUNTING_DAILY_2').closest('tr') as HTMLElement;
    await user.click(within(row).getByRole('button', { name: '编辑' }));
    const modal = document.querySelector('.ant-modal-content') as HTMLElement;
    expect(await within(modal).findByText('EV-PAY 支付单入账')).toBeInTheDocument();

    // 切换任务类型为接口同步 → 结构化字段与参数残留一并清空
    await user.click(within(modal).getAllByRole('combobox')[0]);
    const dropdown = await vi.waitFor(() => {
      const el = document.querySelector('.ant-select-dropdown:not(.ant-select-dropdown-hidden)');
      expect(el).not.toBeNull();
      return el as HTMLElement;
    });
    await user.click(within(dropdown).getByText('接口同步（INGESTION_SYNC）'));
    await user.click(modal.querySelector('.ant-modal-footer .ant-btn-primary') as HTMLElement);

    // 提交不再携带上一类型生成的 params（切到该类型的空白参数）
    await vi.waitFor(() => {
      expect(mockedPut).toHaveBeenCalledWith('/api/v1/scheduled-jobs/3', expect.objectContaining({
        body: expect.objectContaining({ jobType: 'INGESTION_SYNC', params: undefined }),
      }));
    });
  });

  it('账务生成结构化表单：会计事件下拉（仅已冻结）+ 日期窗口生成 params JSON', async () => {
    const user = userEvent.setup();
    mockedPost.mockResolvedValueOnce(jobDisabled);
    renderPage();
    await screen.findAllByText('INGESTION_SYNC');

    await user.click(screen.getByRole('button', { name: '新建计划任务' }));
    const modal = document.querySelector('.ant-modal-content') as HTMLElement;
    await user.type(within(modal).getByLabelText('任务编码'), 'ACCOUNTING_DAILY');
    // 选择任务类型 = 账务生成 → 结构化字段出现并请求会计事件端点
    await user.click(within(modal).getAllByRole('combobox')[0]);
    let dropdown = await vi.waitFor(() => {
      const el = document.querySelector('.ant-select-dropdown:not(.ant-select-dropdown-hidden)');
      expect(el).not.toBeNull();
      return el as HTMLElement;
    });
    await user.click(within(dropdown).getByText('账务生成（ACCOUNTING_GENERATION）'));
    expect(await within(modal).findByText('会计事件')).toBeInTheDocument();
    await vi.waitFor(() => {
      expect(mockedGet.mock.calls.some((call) => call[0] === '/api/v1/accounting-events')).toBe(true);
    });

    // 会计事件下拉：仅已冻结（EV-PAY 可选，草稿事件不出现）
    await user.click(within(modal).getAllByRole('combobox')[1]);
    dropdown = await vi.waitFor(() => {
      const el = document.querySelector('.ant-select-dropdown:not(.ant-select-dropdown-hidden)');
      expect(el).not.toBeNull();
      return el as HTMLElement;
    });
    expect(within(dropdown).queryByText('EV-DRAFT 草稿事件')).not.toBeInTheDocument();
    await user.click(within(dropdown).getByText('EV-PAY 支付单入账'));

    // 日期窗口 = 当天（TODAY）
    await user.click(within(modal).getAllByRole('combobox')[2]);
    dropdown = await vi.waitFor(() => {
      const el = document.querySelector('.ant-select-dropdown:not(.ant-select-dropdown-hidden)');
      expect(el).not.toBeNull();
      return el as HTMLElement;
    });
    await user.click(within(dropdown).getByText('当天（TODAY）'));

    await user.type(within(modal).getByLabelText('Cron 表达式'), '0 0 1 * * *');
    await user.click(modal.querySelector('.ant-modal-footer .ant-btn-primary') as HTMLElement);

    // 结构化字段生成 params JSON（计划任务本身不持有版本与绝对日期，ADR-0009）
    await vi.waitFor(() => {
      expect(mockedPost).toHaveBeenCalledWith('/api/v1/scheduled-jobs', expect.objectContaining({
        body: expect.objectContaining({
          jobCode: 'ACCOUNTING_DAILY',
          jobType: 'ACCOUNTING_GENERATION',
          cron: '0 0 1 * * *',
          params: '{"eventId":5,"dateWindow":"TODAY"}',
        }),
      }));
    });
  });

  it('启停 CAS 冲突 409：提示刷新并展示 traceId，随后拉新列表', async () => {
    const user = userEvent.setup();
    const { queryClient } = renderPage();
    const invalidateSpy = vi.spyOn(queryClient, 'invalidateQueries');
    mockedPut.mockRejectedValueOnce(
      new ApiError(409, { code: 'JOB_VERSION_CONFLICT', message: '版本冲突', traceId: 'trace-409' }),
    );
    await screen.findAllByText('INGESTION_SYNC');

    await user.click(screen.getByRole('switch', { name: '启停 INGESTION_SYNC' }));

    // 409 提示刷新 + traceId 完整展示
    expect(await screen.findByText(/已被他人修改，请刷新后重试/)).toBeInTheDocument();
    expect(screen.getByText('JOB_VERSION_CONFLICT')).toBeInTheDocument();
    expect(screen.getByText('trace-409')).toBeInTheDocument();
    // 冲突即拉新列表，避免界面停留过期版本
    await vi.waitFor(() => {
      expect(invalidateSpy).toHaveBeenCalledWith({ queryKey: ['scheduledJobs'] });
    });
  });

  it('立即执行：二次确认展示影响范围（任务编码/任务类型）→ run-now → 轮询至终态 → 失效列表与运行日志缓存', async () => {
    const user = userEvent.setup();
    const { queryClient } = renderPage();
    const invalidateSpy = vi.spyOn(queryClient, 'invalidateQueries');
    mockedPost.mockImplementation((path: string) => {
      if (path === '/api/v1/scheduled-jobs/1/run-now') return Promise.resolve({ batchId: 101 });
      return Promise.reject(new Error(`未预期的请求 ${path}`));
    });
    // 首次轮询 RUNNING，第二次 SUCCEEDED（页内轮询间隔 2s，第二次命中即终态）
    let pollCount = 0;
    mockedGet.mockImplementation((path: string, options?: { query?: Record<string, unknown> }) => {
      if (path === '/api/v1/scheduled-jobs') return Promise.resolve({ total: 2, page: options?.query?.page, pageSize: options?.query?.pageSize, list: [jobEnabled, jobDisabled] });
      if (path === '/api/v1/batch-jobs/101') {
        pollCount += 1;
        return Promise.resolve({ id: 101, jobType: 'ACCOUNTING_GENERATION', status: pollCount === 1 ? 'RUNNING' : 'SUCCEEDED', retryCount: 0 });
      }
      return Promise.reject(new Error(`未预期的请求 ${path}`));
    });
    await screen.findAllByText('INGESTION_SYNC');

    // 仅停用行可演示（本用例直接用第一行也可），点击第一行「立即执行」
    await user.click(screen.getAllByRole('button', { name: '立即执行' })[0]);
    // 二次确认展示影响范围：任务编码 + 任务类型
    const modal = document.querySelector('.ant-modal-content') as HTMLElement;
    expect(within(modal).getAllByText('INGESTION_SYNC').length).toBeGreaterThan(0);
    expect(within(modal).getByText('影响范围')).toBeInTheDocument();

    await user.click(within(modal).getByRole('button', { name: '确认立即执行' }));
    await vi.waitFor(() => {
      expect(mockedPost).toHaveBeenCalledWith('/api/v1/scheduled-jobs/1/run-now');
    });
    // 轮询组件以批次号拉取状态并推进至终态（终态后组件随批次号清空而卸载）
    expect(await screen.findByText('立即执行批次已完成，列表已刷新')).toBeInTheDocument();
    expect(mockedGet).toHaveBeenCalledWith('/api/v1/batch-jobs/101', expect.anything());
    // 终态后失效计划任务列表与批次/运行日志缓存
    await vi.waitFor(() => {
      expect(invalidateSpy).toHaveBeenCalledWith({ queryKey: ['scheduledJobs'] });
      expect(invalidateSpy).toHaveBeenCalledWith({ queryKey: ['batchJobs'] });
      expect(invalidateSpy).toHaveBeenCalledWith({ queryKey: ['jobRuns'] });
    });
  });

  it('run-now 失败：ErrorAlert 展示统一错误体 code 与 traceId', async () => {
    const user = userEvent.setup();
    mockedPost.mockRejectedValueOnce(
      new ApiError(500, { code: 'COMMON_INTERNAL_ERROR', message: '调度器不可用', traceId: 'trace-run-now' }),
    );
    renderPage();
    await screen.findAllByText('INGESTION_SYNC');

    await user.click(screen.getAllByRole('button', { name: '立即执行' })[0]);
    const modal = document.querySelector('.ant-modal-content') as HTMLElement;
    await user.click(within(modal).getByRole('button', { name: '确认立即执行' }));

    expect(await screen.findByText('COMMON_INTERNAL_ERROR')).toBeInTheDocument();
    expect(screen.getByText(/调度器不可用/)).toBeInTheDocument();
    expect(screen.getByText('trace-run-now')).toBeInTheDocument();
  });
});

describe('ScheduledJobsPage B 端列表模式（B3b-2）', () => {
  /** 最近一次列表查询的 query 参数 */
  function lastQuery(): Record<string, unknown> {
    const calls = mockedGet.mock.calls.filter(([path]) => path === '/api/v1/scheduled-jobs');
    return (calls.at(-1)?.[1] as { query?: Record<string, unknown> })?.query ?? {};
  }

  function currentSearch(): string {
    return document.querySelector('[data-testid="location-search"]')?.textContent ?? '';
  }

  it('主操作迁移（§8.3）：新建计划任务按钮全页唯一、置于页头', async () => {
    renderPage();
    await screen.findAllByText('INGESTION_SYNC');

    const buttons = screen.getAllByRole('button', { name: '新建计划任务' });
    expect(buttons).toHaveLength(1);
    // 页头 extra 容器内（不再位于查询工具条）
    expect(buttons[0].closest('.fmp4-page-extra')).not.toBeNull();
    expect(buttons[0].closest('.fmp4-toolbar')).toBeNull();
  });

  it('排序三态：点击任务编码表头写入 URL 并随请求发送；第三击取消清参（ADR-0010）', async () => {
    renderPage();
    await screen.findAllByText('INGESTION_SYNC');

    // 第一次点击：升序（scroll.y + fixed 列时 rc-table 渲染两份列头，取第一份）
    fireEvent.click(screen.getAllByRole('columnheader', { name: '任务编码' })[0]);
    await vi.waitFor(() => {
      expect(currentSearch()).toContain('sortField=jobCode');
      expect(currentSearch()).toContain('sortOrder=asc');
    });
    await vi.waitFor(() => {
      expect(lastQuery()).toMatchObject({ sortField: 'jobCode', sortOrder: 'asc' });
    });

    // 第二次点击：降序
    fireEvent.click(screen.getAllByRole('columnheader', { name: '任务编码' })[0]);
    await vi.waitFor(() => {
      expect(lastQuery()).toMatchObject({ sortField: 'jobCode', sortOrder: 'desc' });
    });

    // 第三次点击：取消排序 → 清两参
    fireEvent.click(screen.getAllByRole('columnheader', { name: '任务编码' })[0]);
    await vi.waitFor(() => {
      expect(currentSearch()).not.toContain('sortField');
      expect(lastQuery().sortField).toBeUndefined();
    });
  });

  it('排序变更页码归 1（§8.7）', async () => {
    renderPage('/jobs/scheduled-jobs?page=2');
    await screen.findAllByText('INGESTION_SYNC');

    fireEvent.click(screen.getAllByRole('columnheader', { name: '更新时间' })[0]);
    await vi.waitFor(() => {
      expect(currentSearch()).toContain('sortField=updatedAt');
      expect(currentSearch()).not.toContain('page=2');
      expect(lastQuery().page).toBe(1);
    });
  });

  it('列设置：隐藏 Cron 列并持久化；主标识列与操作列不可隐藏（§8.4）', async () => {
    renderPage();
    await screen.findAllByText('INGESTION_SYNC');

    fireEvent.click(screen.getAllByRole('button', { name: '列设置' })[0]);
    expect(screen.getByRole('checkbox', { name: '任务编码' })).toBeDisabled();
    expect(screen.getByRole('checkbox', { name: '操作' })).toBeDisabled();

    fireEvent.click(screen.getByRole('checkbox', { name: 'Cron' }));
    await vi.waitFor(() => {
      expect(screen.queryAllByRole('columnheader', { name: 'Cron' })).toHaveLength(0);
    });
    expect(window.localStorage.getItem('fmp4-cols.scheduled-jobs')).toContain('cron');
  });

  it('空态两态之 no-data：无条件空引导新建（§8.6）', async () => {
    mockList([], 0);
    renderPage();

    expect(await screen.findByText('暂无数据')).toBeInTheDocument();
    // 页头主按钮 + 空态引导动作同名（scroll.y 固定表头渲染多 table，按按钮名全局取——
    // 筛选区在前、页头 extra 在 DOM 前、空态引导在后，取最后一个）
    const createButtons = screen.getAllByRole('button', { name: '新建计划任务' });
    expect(createButtons.length).toBe(2);
    fireEvent.click(createButtons[1]);
    expect(await screen.findByRole('dialog')).toBeInTheDocument();
  });
});

function LocationProbe() {
  const location = useLocation();
  return <output data-testid="location-search">{location.search}</output>;
}
