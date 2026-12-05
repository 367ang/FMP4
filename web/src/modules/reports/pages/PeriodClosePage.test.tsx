import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { render, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { MemoryRouter, Route, Routes, useLocation } from 'react-router-dom';
import { beforeEach, describe, expect, it, vi } from 'vitest';

import { SessionContext } from '@/app/session/session-context';
import type { SessionContextValue } from '@/app/session/session-context';
import { httpClient } from '@/api/client';
import PeriodClosePage from './PeriodClosePage';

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

/** 历史运行行（HAS_EXCEPTIONS 阻断 + CHECK_PASSED 通过两态） */
const rowExceptions = {
  id: 101,
  period: '2099-01',
  requestId: 'cc-001',
  batchId: 201,
  status: 'HAS_EXCEPTIONS',
  startedAt: '2099-01-31T10:00:00+08:00',
  finishedAt: '2099-01-31T10:00:03+08:00',
  createdBy: 'fin-lead-01',
  createdAt: '2099-01-31T09:59:00+08:00',
};
const rowPassed = {
  id: 102,
  period: '2098-12',
  requestId: null,
  batchId: 202,
  status: 'CHECK_PASSED',
  startedAt: '2098-12-31T11:00:00+08:00',
  finishedAt: '2098-12-31T11:00:02+08:00',
  createdBy: 'fin-lead-02',
  createdAt: '2098-12-31T10:59:00+08:00',
};
const listPage = { total: 2, page: 1, pageSize: 20, list: [rowExceptions, rowPassed] };

/** 运行详情（HAS_EXCEPTIONS + 不可变快照摘要） */
const detail = {
  ...rowExceptions,
  snapshot: {
    period: '2099-01',
    periodStart: '2099-01-01',
    periodEnd: '2099-01-31',
    voucherCount: 3,
    manualVoucherCount: 1,
    targetRecordCount: 5,
    interfaceLineCount: 2,
  },
  summaries: [
    { checkType: 'UNREVIEWED_VOUCHERS', total: 1, passed: 0, exception: 1, advisory: 0 },
    { checkType: 'UNGENERATED_RECORDS', total: 5, passed: 4, exception: 0, advisory: 1 },
  ],
};

/** 六项逐项结果：阻断命中（红）/ 提示项命中（中性灰）/ 无命中通过（绿） */
const itemRows = [
  { checkType: 'UNREVIEWED_VOUCHERS', itemKey: 'UNREVIEWED_VOUCHERS', status: 'EXCEPTION',
    resultMessage: '命中未复核手工凭证：#12 MAN-209901-000001（手工凭证）', total: 1, passed: 0, exception: 1, advisory: 0 },
  { checkType: 'UNBALANCED_VOUCHERS', itemKey: 'UNBALANCED_VOUCHERS', status: 'PASSED',
    resultMessage: '未发现借贷不平凭证', total: 1, passed: 1, exception: 0, advisory: 0 },
  { checkType: 'ROLLBACK_PROJECTION_MISMATCH', itemKey: 'ROLLBACK_PROJECTION_MISMATCH', status: 'PASSED',
    resultMessage: '未发现回滚投影不一致', total: 0, passed: 0, exception: 0, advisory: 0 },
  { checkType: 'GENERATED_ERROR_RECORDS', itemKey: 'GENERATED_ERROR_RECORDS', status: 'PASSED',
    resultMessage: '未发现生成失败记录', total: 5, passed: 5, exception: 0, advisory: 0 },
  { checkType: 'INTERFACE_FAILED_LINES', itemKey: 'INTERFACE_FAILED_LINES', status: 'PASSED',
    resultMessage: '未发现接口失败行', total: 2, passed: 2, exception: 0, advisory: 0 },
  { checkType: 'UNGENERATED_RECORDS', itemKey: 'UNGENERATED_RECORDS', status: 'PASSED',
    resultMessage: '提示（不阻断）：#51 CC-1（PAY_ORDER）', total: 5, passed: 4, exception: 0, advisory: 1 },
];

/** 批次详情（轮询数据源：jobs 批次详情端点，前端组合） */
const batchSucceeded = {
  id: 201,
  jobType: 'CLOSE_CHECK',
  status: 'SUCCEEDED',
  retryCount: 0,
  scheduledJobId: null,
  startedAt: '2099-01-31T10:00:00+08:00',
  finishedAt: '2099-01-31T10:00:03+08:00',
  createdAt: '2099-01-31T09:59:00+08:00',
  updatedAt: '2099-01-31T10:00:03+08:00',
  itemStatistics: { pending: 0, succeeded: 6, failed: 0, skipped: 0 },
};

/** Location 探针（URL 条件同步断言） */
function LocationProbe() {
  const location = useLocation();
  return <output data-testid="location-search">{location.search}</output>;
}

function renderPage(initialEntry = '/reports/period-close') {
  const queryClient = new QueryClient({ defaultOptions: { queries: { retry: false } } });
  const session = {
    user: { id: 1, username: 'fin-lead-01', displayName: '财务负责人', roles: ['ROLE_ADMIN'] },
    ready: true,
    authenticated: true,
    hasRole: () => true,
  } as unknown as SessionContextValue;
  return render(
    <QueryClientProvider client={queryClient}>
      <SessionContext.Provider value={session}>
        <MemoryRouter initialEntries={[initialEntry]}>
          <Routes>
            <Route path="/reports/period-close" element={<PeriodClosePage />} />
          </Routes>
          <LocationProbe />
        </MemoryRouter>
      </SessionContext.Provider>
    </QueryClientProvider>,
  );
}

/** 按 URL 分流的 GET mock；返回调用计数供列表刷新断言 */
function mockGetEndpoints(opts: { batchStatus?: string } = {}) {
  let listCalls = 0;
  mockedGet.mockImplementation((url: string) => {
    if (url === '/api/v1/period-close-checks') {
      listCalls += 1;
      return Promise.resolve(listPage);
    }
    if (/\/api\/v1\/period-close-checks\/101$/.test(url)) return Promise.resolve(detail);
    if (url === '/api/v1/period-close-checks/101/items') return Promise.resolve(itemRows);
    if (url === '/api/v1/batch-jobs/201') {
      return Promise.resolve({ ...batchSucceeded, status: opts.batchStatus ?? 'SUCCEEDED' });
    }
    return Promise.reject(new Error('unexpected GET: ' + url));
  });
  return { listCalls: () => listCalls };
}

beforeEach(() => {
  vi.clearAllMocks();
});

describe('PeriodClosePage', () => {
  it('列表渲染期间与状态字典中文（存在异常红语义/检查通过）', async () => {
    mockGetEndpoints();
    renderPage();

    expect(await screen.findByText('2099-01')).toBeInTheDocument();
    expect(screen.getByText('2098-12')).toBeInTheDocument();
    // 状态编码走 StatusTag 字典（工单 14：检查通过/存在异常中文文案）
    expect(screen.getByText('存在异常')).toBeInTheDocument();
    expect(screen.getByText('检查通过')).toBeInTheDocument();
    expect(screen.getByText('fin-lead-01')).toBeInTheDocument();
    // 列表查询按期间范围发送（月模式默认当月由 URL 状态注入）
    const firstGetOptions = mockedGet.mock.calls[0][1] as { query?: Record<string, string | undefined> };
    expect(firstGetOptions.query?.periodFrom).toMatch(/^\d{4}-\d{2}$/);
    expect(firstGetOptions.query?.periodTo).toMatch(/^\d{4}-\d{2}$/);
  });

  it('发起检查二次确认展示影响范围_确认后POST并轮询批次到终态刷新列表', async () => {
    const user = userEvent.setup();
    const { listCalls } = mockGetEndpoints();
    mockedPost.mockResolvedValueOnce({ id: 103, batchId: 201, status: 'PENDING' });
    renderPage();

    await screen.findByText('2099-01');
    const callsBefore = listCalls();

    await user.click(screen.getByRole('button', { name: '执行检查' }));
    // 危险确认（ConfirmDangerModal）展示影响范围：期间 + 将执行 6 项检查
    const modal = await screen.findByRole('dialog');
    expect(within(modal).getByText(/检查期间/)).toBeInTheDocument();
    expect(within(modal).getAllByText('6').length).toBeGreaterThanOrEqual(1);
    expect(within(modal).getByText(/未复核手工凭证/)).toBeInTheDocument();

    await user.click(within(modal).getByRole('button', { name: '确认执行检查' }));
    await waitFor(() => expect(mockedPost).toHaveBeenCalledTimes(1));
    const postOptions = mockedPost.mock.calls[0][1] as { body: { period: string; createdBy: string } };
    expect(postOptions.body.period).toMatch(/^\d{4}-\d{2}$/);
    // 发起人取当前会话用户名
    expect(postOptions.body.createdBy).toBe('fin-lead-01');

    // 202 + batchId → BatchStatusPoller 轮询（批次 #201）→ 终态刷新列表
    // （批次 mock 直接终态：轮询完成即列表重拉；Poller 在终态后卸载，不断言其残留文案）
    expect(await screen.findByText(/批次/)).toBeInTheDocument();
    await waitFor(() => expect(listCalls()).toBeGreaterThan(callsBefore));
  });

  it('详情抽屉展示快照摘要与六项结果表_提示项中性灰_阻断异常红', async () => {
    const user = userEvent.setup();
    mockGetEndpoints();
    renderPage();

    await screen.findByText('2099-01');
    const row = screen.getByText('#101').closest('tr') as HTMLElement;
    await user.click(within(row).getByRole('button', { name: '详情' }));

    // 抽屉：快照摘要（不可变）+ 运行结论提示
    expect(await screen.findByText('检查快照（不可变）')).toBeInTheDocument();
    expect(screen.getByText('2099-01-01 ~ 2099-01-31')).toBeInTheDocument();
    expect(screen.getByText(/存在未处理异常，期间账务尚未闭环/)).toBeInTheDocument();

    // 六项检查结果表：类型中文（六行）、账务一致性类标注「正常不出现，出现即 S1」
    // （标注为类型名旁的独立次级文本节点，分开断言）
    expect(screen.getByText('未复核手工凭证')).toBeInTheDocument();
    expect(screen.getByText('借贷不平凭证')).toBeInTheDocument();
    expect(screen.getAllByText('（正常不出现，出现即 S1）').length).toBe(2);
    expect(screen.getByText('生成失败记录')).toBeInTheDocument();
    expect(screen.getByText('接口失败行')).toBeInTheDocument();
    expect(screen.getByText('未生成记录（提示项）')).toBeInTheDocument();

    // 阻断异常红语义（EXCEPTION → 字典「异常」）：逐项状态 Tag 在命中行内且着 error 色；
    // 提示项命中中性灰（「提示 1」default Tag，不着红）
    const itemsTable = screen.getByText('未复核手工凭证').closest('table') as HTMLElement;
    const unreviewedRow = within(itemsTable).getByText('未复核手工凭证').closest('tr') as HTMLElement;
    const exceptionTag = within(unreviewedRow).getByText('异常');
    expect(exceptionTag.className).toContain('fmp4-badge--danger');
    expect(within(itemsTable).getByText('提示 1').className).not.toContain('ant-tag-error');
    // 批次号与批次状态（前端组合：SUCCEEDED → 批次已成功文案）
    expect(screen.getByText(/#201/)).toBeInTheDocument();
    expect(screen.getByText(/批次已成功/)).toBeInTheDocument();
  });

  it('状态筛选经URL注入查询_状态字典中文回显', async () => {
    mockGetEndpoints();
    // URL 带 status → 页面注入查询（交互 → URL 的同步由公共件 useUrlQueryState 承载，
    // 对账页测试已覆盖同款机制；此处验证关账检查页消费 URL 状态的正确性）
    renderPage('/reports/period-close?status=CHECK_PASSED');

    await screen.findByText('2098-12');
    const firstGetOptions = mockedGet.mock.calls[0][1] as { query?: Record<string, string | undefined> };
    expect(firstGetOptions.query?.status).toBe('CHECK_PASSED');
    // 筛选器回显字典中文文案
    expect(screen.getByText('检查通过', { selector: '.ant-select-selection-item' })).toBeInTheDocument();
  });
});
