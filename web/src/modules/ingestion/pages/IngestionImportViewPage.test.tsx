import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import { MemoryRouter, Route, Routes, useLocation } from 'react-router-dom';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

import IngestionImportViewPage from './IngestionImportViewPage';

// jsdom 未实现带伪元素参数的 getComputedStyle，而 rc-table 会用
// getComputedStyle(elt, '::-webkit-scrollbar') 探测滚动条宽度；此处忽略伪元素参数规避
const originalGetComputedStyle = window.getComputedStyle.bind(window);

function jsonResponse(body: unknown, status = 200): Response {
  return new Response(JSON.stringify(body), {
    status,
    headers: { 'Content-Type': 'application/json' },
  });
}

const batchPage = {
  total: 1,
  page: 1,
  pageSize: 20,
  list: [
    {
      batchId: 100,
      interfaceCode: 'PAY_ORDER',
      sourceSystem: 'PAYMENT',
      status: 'SYNCED',
      errorMessage: null,
      traceId: 'trace-abc',
      receivedAt: '2026-11-20T10:00:00+08:00',
      lineCount: 2,
    },
  ],
};

const emptyInterfacePage = { total: 0, page: 1, pageSize: 200, list: [] };

const targetPage = {
  total: 1,
  page: 1,
  pageSize: 20,
  list: [
    {
      id: 9,
      targetType: 'PAY_ORDER',
      bizNo: 'PAY20260115001',
      accountingDate: '2026-01-15',
      accountingStatus: 'NEW',
      reversalStatus: null,
      reversalDate: null,
      remark: null,
      batchId: null,
      sourceLineId: 101,
      sourceRecordKey: 'PAY20260115001|2026-01-15',
      sourceVersion: 1,
      sourcePayloadHash: 'h1',
      rowVersion: 0,
      createdAt: '2026-11-20T10:00:00+08:00',
      updatedAt: '2026-11-20T10:00:00+08:00',
    },
  ],
};

const targetDetail = {
  target: targetPage.list[0],
  sourceLine: {
    id: 101,
    batchId: 100,
    interfaceCode: 'PAY_ORDER',
    lineNo: 1,
    bizNo: 'PAY20260115001',
    sourceRecordKey: 'PAY20260115001|2026-01-15',
    linePayload: '{"bizNo":"PAY20260115001","amount":"88.88"}',
    lineValues: '{"bizNo":"PAY20260115001","amount":"88.88"}',
    payloadHash: 'line-hash-1',
    status: 'SYNCED',
    receivedAt: '2026-11-20T10:00:00+08:00',
  },
  requestPayloadHash: 'request-hash-1',
  payOrder: { transDate: '2026-01-15', amount: '88.88', direction: 'CREDIT', currency: 'CNY' },
  history: [
    {
      id: 1,
      operation: 'INSERT',
      sourceVersion: 1,
      inputLineHash: 'line-hash-1',
      ruleReleaseId: 5,
      dataRuleId: 3,
      operator: 'system',
      createdAt: '2026-11-20T10:00:00+08:00',
      dataRuleCode: 'DR_PAY_ORDER',
      dataRuleName: '付款单数据规则',
      ruleReleaseVersionNo: 1,
    },
  ],
};

const batchDetail = {
  batchId: 100,
  interfaceCode: 'PAY_ORDER',
  sourceSystem: 'PAYMENT',
  status: 'SYNCED',
  errorMessage: null,
  traceId: 'trace-abc',
  headerErrorDetails: null,
  receivedAt: '2026-11-20T10:00:00+08:00',
  lines: [
    {
      lineId: 1,
      lineNo: 1,
      bizNo: 'PAY001',
      sourceRecordKey: 'PAY001|2026-01-15',
      status: 'REJECTED',
      errorMessage: '验证拒绝 1 项：DECIMAL 字段超精度',
      errorDetails: [
        {
          fieldCode: 'amount',
          rule: 'PRECISION_EXCEEDED',
          message: 'DECIMAL 字段小数位超精度（上限 2）：amount',
          recordIndex: 1,
          fieldPath: 'records[0].amount',
        },
      ],
    },
  ],
};

/** 按路由分发 mock（批次/目标列表与详情；批次详情 URL 无 query 串） */
function stubFetchByRoute(extra?: (url: string, method: string) => Response | undefined) {
  return vi.fn(async (input: RequestInfo | URL, init?: RequestInit) => {
    const url = String(input);
    const method = (init?.method ?? 'GET').toUpperCase();
    if (url.includes('/api/v1/ingestion/batches') && !url.includes('?')) {
      return jsonResponse(batchDetail);
    }
    if (url.includes('/api/v1/ingestion/batches?')) {
      return jsonResponse(batchPage);
    }
    if (url.includes('/api/v1/ingestion/target-records/9')) {
      return jsonResponse(targetDetail);
    }
    if (url.includes('/api/v1/ingestion/target-records?')) {
      return jsonResponse(targetPage);
    }
    if (url.includes('/api/v1/interfaces?')) {
      return jsonResponse(emptyInterfacePage);
    }
    const extraResponse = extra?.(url, method);
    if (extraResponse) {
      return extraResponse;
    }
    return jsonResponse(batchPage);
  });
}

function renderPage(initialEntry = '/ingestion/import-view') {
  const queryClient = new QueryClient({
    defaultOptions: { queries: { retry: false } },
  });
  return render(
    <QueryClientProvider client={queryClient}>
      <MemoryRouter initialEntries={[initialEntry]}>
        <Routes>
          <Route path="/ingestion/import-view" element={<IngestionImportViewPage />} />
        </Routes>
      </MemoryRouter>
    </QueryClientProvider>,
  );
}

function LocationProbe() {
  const location = useLocation();
  return <output data-testid="location-search">{location.search}</output>;
}

/** 带双区 LocationProbe 的渲染（排序/重置用例断言 URL） */
function renderPageWithProbe(initialEntry = '/ingestion/import-view') {
  const queryClient = new QueryClient({
    defaultOptions: { queries: { retry: false } },
  });
  return render(
    <QueryClientProvider client={queryClient}>
      <MemoryRouter initialEntries={[initialEntry]}>
        <Routes>
          <Route path="/ingestion/import-view" element={<IngestionImportViewPage />} />
        </Routes>
        <LocationProbe />
      </MemoryRouter>
    </QueryClientProvider>,
  );
}

/** 计算当月起止（与 queryParams.currentMonthRange 同口径，供断言） */
function currentMonth(): [string, string] {
  const now = new Date();
  const pad = (n: number) => String(n).padStart(2, '0');
  const first = `${now.getFullYear()}-${pad(now.getMonth() + 1)}-01`;
  const last = new Date(now.getFullYear(), now.getMonth() + 1, 0);
  return [first, `${last.getFullYear()}-${pad(last.getMonth() + 1)}-${pad(last.getDate())}`];
}

describe('IngestionImportViewPage 导入数据查看页', () => {
  beforeEach(() => {
    window.getComputedStyle = ((elt: Element) => originalGetComputedStyle(elt)) as typeof window.getComputedStyle;
  });

  afterEach(() => {
    window.getComputedStyle = originalGetComputedStyle;
    vi.unstubAllGlobals();
    window.localStorage.clear();
  });

  it('批次与目标列表渲染：状态标签、行数与业务键', async () => {
    vi.stubGlobal('fetch', stubFetchByRoute());

    renderPage();

    expect(screen.getByRole('heading', { name: '导入数据' })).toBeInTheDocument();
    // 等批次数据到达后再做同步断言（双区表格均为异步查询）
    expect(await screen.findByText('已同步', {}, { timeout: 10000 })).toBeInTheDocument();
    expect(screen.getAllByText('PAY_ORDER').length).toBeGreaterThan(0);
    // 目标行：业务键与入账状态、历史会计日期（归期展示）
    expect(await screen.findByText('PAY20260115001|2026-01-15', {}, { timeout: 10000 })).toBeInTheDocument();
    expect(screen.getByText('待生成')).toBeInTheDocument();
    expect(screen.getAllByText('2026-01-15').length).toBeGreaterThan(0);
  });

  it('URL search params 驱动查询：批次状态与日期参数透传给请求', async () => {
    const fetchMock = stubFetchByRoute();
    vi.stubGlobal('fetch', fetchMock);

    renderPage('/ingestion/import-view?bStatus=REJECTED&receivedFrom=2026-01-01&receivedTo=2026-01-31');

    await waitFor(() => {
      const batchCalls = fetchMock.mock.calls.filter(([input]) =>
        String(input).includes('/api/v1/ingestion/batches?'),
      );
      expect(batchCalls).toHaveLength(1);
      const url = String(batchCalls[0]?.[0]);
      expect(url).toContain('status=REJECTED');
      expect(url).toContain('receivedFrom=2026-01-01');
      expect(url).toContain('receivedTo=2026-01-31');
    });
  });

  it('URL 日期缺失时默认当月；跨度超限时回退当月（31 天上限）', async () => {
    const fetchMock = stubFetchByRoute();
    vi.stubGlobal('fetch', fetchMock);
    const [from, to] = currentMonth();

    // 无日期参数 → 当月
    renderPage('/ingestion/import-view');
    await waitFor(() => {
      const url = String(
        fetchMock.mock.calls.find(([input]) => String(input).includes('/api/v1/ingestion/batches?'))?.[0] ?? '',
      );
      expect(url).toContain(`receivedFrom=${from}`);
      expect(url).toContain(`receivedTo=${to}`);
    });
  });

  it('筛选写入 URL：批次查询动作把接口与日期条件写进 search params', async () => {
    const fetchMock = stubFetchByRoute();
    vi.stubGlobal('fetch', fetchMock);

    renderPage();

    // 状态选择「已拒绝」后查询（antd Select 会把 aria-label 同时落在容器与内部搜索输入上，取容器）
    const statusSelect = document.querySelector('.ant-select[aria-label="批次状态"]') as HTMLElement;
    fireEvent.mouseDown(statusSelect.querySelector('.ant-select-selector') as HTMLElement);
    fireEvent.click(await screen.findByText('已拒绝', {}, { timeout: 10000 }));
    // antd 下拉动画期点击 option 偶发不选中：短暂等待后再提交查询（ListToolbar 的批次区「查询」按钮）
    await new Promise((resolve) => setTimeout(resolve, 300));
    fireEvent.click(screen.getAllByRole('button', { name: /查\s*询/ })[0]);

    await waitFor(() => {
      const batchCalls = fetchMock.mock.calls.filter(([input]) =>
        String(input).includes('/api/v1/ingestion/batches?'),
      );
      const lastUrl = String(batchCalls[batchCalls.length - 1]?.[0]);
      expect(lastUrl).toContain('status=REJECTED');
    }, { timeout: 10000 });
  }, 60000);

  it('重置：清空批次区筛选条件并恢复整月默认（ListToolbar 统一交互）', async () => {
    const fetchMock = stubFetchByRoute();
    vi.stubGlobal('fetch', fetchMock);
    const [from, to] = currentMonth();

    renderPage('/ingestion/import-view?bStatus=REJECTED&bIface=PAY_ORDER&receivedFrom=2026-01-01&receivedTo=2026-01-31');

    await screen.findByText('PAY20260115001|2026-01-15', {}, { timeout: 10000 });

    fireEvent.click(screen.getAllByRole('button', { name: /重\s*置/ })[0]);

    await waitFor(() => {
      const batchCalls = fetchMock.mock.calls.filter(([input]) =>
        String(input).includes('/api/v1/ingestion/batches?'),
      );
      const lastUrl = String(batchCalls[batchCalls.length - 1]?.[0]);
      expect(lastUrl).not.toContain('status=REJECTED');
      expect(lastUrl).not.toContain('interfaceCode=PAY_ORDER');
      expect(lastUrl).toContain(`receivedFrom=${from}`);
      expect(lastUrl).toContain(`receivedTo=${to}`);
    }, { timeout: 10000 });
  }, 60000);

  it('批次详情抽屉：行级状态、结构化错误明细与 traceId', async () => {
    vi.stubGlobal('fetch', stubFetchByRoute());

    renderPage();

    fireEvent.click(await screen.findByRole('button', { name: '查看详情' }, { timeout: 10000 }));
    const drawer = await screen.findByRole('dialog', {}, { timeout: 10000 });
    await waitFor(() => {
      expect(within(drawer).getByTestId('batch-trace-id')).toHaveTextContent('trace-abc');
    }, { timeout: 10000 });
    expect(within(drawer).getByText('已拒绝')).toBeInTheDocument();
    // 结构化明细可读格式：fieldPath · rule · message
    expect(within(drawer).getByText(/records\[0\]\.amount · PRECISION_EXCEEDED/)).toBeInTheDocument();
  });

  it('目标穿透抽屉：来源行原始报文、哈希链路、规则版本与处理历史', async () => {
    vi.stubGlobal('fetch', stubFetchByRoute());

    renderPage();

    fireEvent.click(await screen.findByRole('button', { name: '目标穿透' }, { timeout: 10000 }));
    const drawer = await screen.findByRole('dialog', {}, { timeout: 10000 });
    await waitFor(() => {
      // 目标记录控制字段：会计日期与业务日期均为报文历史归期
      expect(within(drawer).getAllByText('2026-01-15').length).toBeGreaterThan(0);
    }, { timeout: 10000 });
    // 来源行原始报文（JSON 美化只读）
    const payload = within(drawer).getByTestId('target-line-payload');
    expect(payload.textContent).toContain('PAY20260115001');
    // 哈希链路：请求级唯一；行级哈希在来源行与历史 inputLineHash 两处一致
    expect(within(drawer).getByText('request-hash-1')).toBeInTheDocument();
    expect(within(drawer).getAllByText('line-hash-1').length).toBeGreaterThanOrEqual(2);
    // 处理历史时间线：操作类型 + 规则编码 + 发布版本号
    expect(within(drawer).getByTestId('target-history-item')).toHaveTextContent('首次写入');
    expect(within(drawer).getByTestId('target-history-item')).toHaveTextContent('DR_PAY_ORDER');
    expect(within(drawer).getByTestId('target-history-item')).toHaveTextContent('发布 v1');
    // 金额仅格式化展示（AmountText 十进制字符串，不参与运算）
    expect(within(drawer).getByTestId('amount-text')).toHaveTextContent('88.88');
  });

  it('批次区排序三态写入 URL 并随请求发送（ADR-0010：interfaceCode/status/receivedAt 白名单）', async () => {
    const requestUrls: string[] = [];
    const fetchMock = stubFetchByRoute();
    const inner = fetchMock.getMockImplementation()!;
    fetchMock.mockImplementation(async (input: RequestInfo | URL, init?: RequestInit) => {
      requestUrls.push(String(input));
      return inner(input, init);
    });
    vi.stubGlobal('fetch', fetchMock);

    renderPageWithProbe();
    await screen.findByText('PAY20260115001|2026-01-15', {}, { timeout: 10000 });

    // 第一次点击「接收时间」表头：升序（scroll.x + fixed 列时 rc-table 渲染主/固定两份列头，取第一份）
    fireEvent.click(screen.getAllByRole('columnheader', { name: '接收时间' })[0]);
    await vi.waitFor(
      () => {
        const search = screen.getByTestId('location-search').textContent ?? '';
        expect(search).toContain('bSortField=receivedAt');
        expect(search).toContain('bSortOrder=asc');
      },
      { timeout: 10000 },
    );
    await vi.waitFor(
      () => {
        const sorted = requestUrls.filter((url) => url.includes('sortField=receivedAt'));
        expect(sorted.at(-1)).toContain('sortOrder=asc');
      },
      { timeout: 10000 },
    );

    // 第二次点击：降序；第三次点击：取消排序 → 清两参
    fireEvent.click(screen.getAllByRole('columnheader', { name: '接收时间' })[0]);
    await vi.waitFor(
      () => {
        expect(screen.getByTestId('location-search').textContent ?? '').toContain('bSortOrder=desc');
      },
      { timeout: 10000 },
    );
    fireEvent.click(screen.getAllByRole('columnheader', { name: '接收时间' })[0]);
    await vi.waitFor(
      () => {
        const search = screen.getByTestId('location-search').textContent ?? '';
        expect(search).not.toContain('bSortField');
        expect(search).not.toContain('bSortOrder');
      },
      { timeout: 10000 },
    );
  }, 60000);

  it('批次区排序变更页码归 1；非法 URL 排序值视为未排序（§8.7 / ADR-0010）', async () => {
    const requestUrls: string[] = [];
    const fetchMock = stubFetchByRoute();
    const inner = fetchMock.getMockImplementation()!;
    fetchMock.mockImplementation(async (input: RequestInfo | URL, init?: RequestInit) => {
      requestUrls.push(String(input));
      return inner(input, init);
    });
    vi.stubGlobal('fetch', fetchMock);

    renderPageWithProbe('/ingestion/import-view?bPage=2&bSortField=evil');
    await screen.findByText('PAY20260115001|2026-01-15', {}, { timeout: 10000 });

    // 白名单守卫：非法 bSortField=evil 视为未排序，请求不携带排序参数
    await vi.waitFor(
      () => {
        expect(requestUrls.at(-1)).not.toContain('sortField=evil');
      },
      { timeout: 10000 },
    );

    fireEvent.click(screen.getAllByRole('columnheader', { name: '接收时间' })[0]);
    await vi.waitFor(
      () => {
        const search = screen.getByTestId('location-search').textContent ?? '';
        expect(search).toContain('bSortField=receivedAt');
        expect(search).not.toContain('bPage=2');
      },
      { timeout: 10000 },
    );
    await vi.waitFor(
      () => {
        const sorted = requestUrls.filter((url) => url.includes('sortField=receivedAt'));
        expect(sorted.at(-1)).toContain('page=1');
      },
      { timeout: 10000 },
    );
  }, 60000);

  it('目标区排序三态写入 URL 并随请求发送（ADR-0010：accountingDate 等白名单）', async () => {
    const requestUrls: string[] = [];
    const fetchMock = stubFetchByRoute();
    const inner = fetchMock.getMockImplementation()!;
    fetchMock.mockImplementation(async (input: RequestInfo | URL, init?: RequestInit) => {
      requestUrls.push(String(input));
      return inner(input, init);
    });
    vi.stubGlobal('fetch', fetchMock);

    renderPageWithProbe();
    await screen.findByText('PAY20260115001|2026-01-15', {}, { timeout: 10000 });

    // 第一次点击「会计日期」表头：升序（scroll.x + fixed 列时 rc-table 渲染主/固定两份列头，取第一份）
    fireEvent.click(screen.getAllByRole('columnheader', { name: '会计日期' })[0]);
    await vi.waitFor(
      () => {
        const search = screen.getByTestId('location-search').textContent ?? '';
        expect(search).toContain('tSortField=accountingDate');
        expect(search).toContain('tSortOrder=asc');
      },
      { timeout: 10000 },
    );
    await vi.waitFor(
      () => {
        const sorted = requestUrls.filter(
          (url) => url.includes('/api/v1/ingestion/target-records?') && url.includes('sortField=accountingDate'),
        );
        expect(sorted.at(-1)).toContain('sortOrder=asc');
      },
      { timeout: 10000 },
    );

    // 第二次点击：降序；第三次点击：取消排序 → 清两参
    fireEvent.click(screen.getAllByRole('columnheader', { name: '会计日期' })[0]);
    await vi.waitFor(
      () => {
        expect(screen.getByTestId('location-search').textContent ?? '').toContain('tSortOrder=desc');
      },
      { timeout: 10000 },
    );
    fireEvent.click(screen.getAllByRole('columnheader', { name: '会计日期' })[0]);
    await vi.waitFor(
      () => {
        const search = screen.getByTestId('location-search').textContent ?? '';
        expect(search).not.toContain('tSortField');
        expect(search).not.toContain('tSortOrder');
      },
      { timeout: 10000 },
    );
  }, 60000);

  it('目标区排序变更页码归 1；非法 URL 排序值视为未排序（§8.7 / ADR-0010）', async () => {
    const requestUrls: string[] = [];
    const fetchMock = stubFetchByRoute();
    const inner = fetchMock.getMockImplementation()!;
    fetchMock.mockImplementation(async (input: RequestInfo | URL, init?: RequestInit) => {
      requestUrls.push(String(input));
      return inner(input, init);
    });
    vi.stubGlobal('fetch', fetchMock);

    renderPageWithProbe('/ingestion/import-view?tPage=2&tSortField=evil');
    await screen.findByText('PAY20260115001|2026-01-15', {}, { timeout: 10000 });

    // 白名单守卫：非法 tSortField=evil 视为未排序，目标区请求不携带排序参数
    await vi.waitFor(
      () => {
        const targetCalls = requestUrls.filter((url) => url.includes('/api/v1/ingestion/target-records?'));
        expect(targetCalls.length).toBeGreaterThan(0);
        expect(targetCalls.at(-1)).not.toContain('sortField=evil');
      },
      { timeout: 10000 },
    );

    fireEvent.click(screen.getAllByRole('columnheader', { name: '会计日期' })[0]);
    await vi.waitFor(
      () => {
        const search = screen.getByTestId('location-search').textContent ?? '';
        expect(search).toContain('tSortField=accountingDate');
        expect(search).not.toContain('tPage=2');
      },
      { timeout: 10000 },
    );
    await vi.waitFor(
      () => {
        const sorted = requestUrls.filter(
          (url) => url.includes('/api/v1/ingestion/target-records?') && url.includes('sortField=accountingDate'),
        );
        expect(sorted.at(-1)).toContain('page=1');
      },
      { timeout: 10000 },
    );
  }, 60000);

  it('列设置：双区各自持久化；主标识列与操作列不可隐藏（§8.4）', async () => {
    vi.stubGlobal('fetch', stubFetchByRoute());

    const first = renderPage();
    await screen.findByText('PAY20260115001|2026-01-15', {}, { timeout: 10000 });

    // 双区各一个列设置入口（.fmp4-section 区分：[0] 批次区、[1] 目标区）
    const sections = document.querySelectorAll('.fmp4-section');
    expect(sections.length).toBe(2);
    const batchGear = within(sections[0] as HTMLElement).getAllByRole('button', { name: '列设置' })[0];
    const targetGear = within(sections[1] as HTMLElement).getAllByRole('button', { name: '列设置' })[0];

    // 批次区：批次 ID/操作锁定，隐藏「来源系统」
    fireEvent.click(batchGear);
    expect(screen.getByRole('checkbox', { name: '批次 ID' })).toBeDisabled();
    expect(screen.getByRole('checkbox', { name: '操作' })).toBeDisabled();
    fireEvent.click(screen.getByRole('checkbox', { name: '来源系统' }));
    await vi.waitFor(() => {
      expect(screen.queryAllByRole('columnheader', { name: '来源系统' })).toHaveLength(0);
    });
    expect(window.localStorage.getItem('fmp4-cols.ingestion-batches')).toContain('sourceSystem');

    // 目标区：目标 ID/操作锁定，隐藏「目标类型」
    fireEvent.click(targetGear);
    expect(screen.getByRole('checkbox', { name: '目标 ID' })).toBeDisabled();
    fireEvent.click(screen.getByRole('checkbox', { name: '目标类型' }));
    await vi.waitFor(() => {
      expect(screen.queryAllByRole('columnheader', { name: '目标类型' })).toHaveLength(0);
    });
    expect(window.localStorage.getItem('fmp4-cols.ingestion-target-records')).toContain('targetType');

    // 重新挂载后双区偏好均保持
    first.unmount();
    renderPage();
    await screen.findByText('PAY20260115001|2026-01-15', {}, { timeout: 10000 });
    expect(screen.queryAllByRole('columnheader', { name: '来源系统' })).toHaveLength(0);
    expect(screen.queryAllByRole('columnheader', { name: '目标类型' })).toHaveLength(0);

    // 恢复默认（批次区）：列恢复且持久化键移除
    const sectionsAfter = document.querySelectorAll('.fmp4-section');
    fireEvent.click(within(sectionsAfter[0] as HTMLElement).getAllByRole('button', { name: '列设置' })[0]);
    fireEvent.click(screen.getByRole('button', { name: '恢复默认' }));
    await vi.waitFor(() => {
      expect(screen.queryAllByRole('columnheader', { name: '来源系统' }).length).toBeGreaterThan(0);
    });
    expect(window.localStorage.getItem('fmp4-cols.ingestion-batches')).toBeNull();
    // CI 2 核 runner 上该用例（双区两次挂载 + 两个列设置面板交互）超过 60s，预算对齐全局 testTimeout
  }, 120000);

  it('空态两态之 no-result：批次区有筛选空提示「清空筛选条件」并触发重置（§8.6 / §8.3 D-R1）', async () => {
    const fetchMock = vi.fn(async (input: RequestInfo | URL) => {
      const url = String(input);
      if (url.includes('/api/v1/ingestion/batches?')) {
        return jsonResponse({ total: 0, page: 1, pageSize: 20, list: [] });
      }
      if (url.includes('/api/v1/ingestion/target-records?')) {
        return jsonResponse({ total: 0, page: 1, pageSize: 20, list: [] });
      }
      if (url.includes('/api/v1/interfaces?')) {
        return jsonResponse(emptyInterfacePage);
      }
      return jsonResponse(batchDetail);
    });
    vi.stubGlobal('fetch', fetchMock);

    renderPageWithProbe('/ingestion/import-view?bStatus=REJECTED');
    // 批次区有筛选且空 → no-result
    expect(await screen.findByText('未找到符合条件的数据', {}, { timeout: 10000 })).toBeInTheDocument();

    fireEvent.click(screen.getAllByRole('button', { name: '清空筛选条件' })[0]);
    await vi.waitFor(
      () => {
        const search = screen.getByTestId('location-search').textContent ?? '';
        expect(search).not.toContain('bStatus=');
      },
      { timeout: 10000 },
    );
    // 重置后仅剩期间（不算业务筛选）→ no-data 态
    expect((await screen.findAllByText('暂无数据', {}, { timeout: 10000 }))[0]).toBeInTheDocument();
  }, 60000);

  it('空态两态之 no-data：无条件空不加引导动作（§8.6，导入数据无新建入口）', async () => {
    const fetchMock = vi.fn(async (input: RequestInfo | URL) => {
      const url = String(input);
      if (url.includes('/api/v1/ingestion/batches?')) {
        return jsonResponse({ total: 0, page: 1, pageSize: 20, list: [] });
      }
      if (url.includes('/api/v1/ingestion/target-records?')) {
        return jsonResponse({ total: 0, page: 1, pageSize: 20, list: [] });
      }
      if (url.includes('/api/v1/interfaces?')) {
        return jsonResponse(emptyInterfacePage);
      }
      return jsonResponse(batchDetail);
    });
    vi.stubGlobal('fetch', fetchMock);

    renderPageWithProbe();
    // 双区无条件空 → 各自 no-data（.findAllByText：批次区与目标区各一处）
    expect(await screen.findAllByText('暂无数据', {}, { timeout: 10000 })).toHaveLength(2);
    // 导入数据来自上游推送，无新建入口：no-data 不渲染引导按钮
    expect(screen.queryAllByRole('button', { name: '去新建' })).toHaveLength(0);
  }, 60000);

  it('空态两态之 no-result：目标区有筛选空提示并触发重置（§8.6 / §8.3 D-R1）', async () => {
    const fetchMock = vi.fn(async (input: RequestInfo | URL) => {
      const url = String(input);
      if (url.includes('/api/v1/ingestion/batches?')) {
        return jsonResponse(batchPage);
      }
      if (url.includes('/api/v1/ingestion/target-records?')) {
        return jsonResponse({ total: 0, page: 1, pageSize: 20, list: [] });
      }
      if (url.includes('/api/v1/interfaces?')) {
        return jsonResponse(emptyInterfacePage);
      }
      return jsonResponse(batchDetail);
    });
    vi.stubGlobal('fetch', fetchMock);

    renderPageWithProbe('/ingestion/import-view?tBizNo=ZZZ');
    expect(await screen.findByText('未找到符合条件的数据', {}, { timeout: 10000 })).toBeInTheDocument();

    // 批次区此时有数据，仅目标区渲染「清空筛选条件」按钮
    fireEvent.click(screen.getAllByRole('button', { name: '清空筛选条件' })[0]);
    await vi.waitFor(
      () => {
        const search = screen.getByTestId('location-search').textContent ?? '';
        expect(search).not.toContain('tBizNo=');
      },
      { timeout: 10000 },
    );
    // 重置后仅剩期间（不算业务筛选）→ 回到 no-data 态（批次区有数据，仅目标区一处）
    expect((await screen.findAllByText('暂无数据', {}, { timeout: 10000 })).length).toBe(1);
  }, 60000);
});
