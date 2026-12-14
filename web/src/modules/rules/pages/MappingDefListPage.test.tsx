import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { fireEvent, render, screen, waitFor } from '@testing-library/react';
import { MemoryRouter, Route, Routes, useLocation } from 'react-router-dom';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

import MappingDefListPage from './MappingDefListPage';

// jsdom 未实现带伪元素参数的 getComputedStyle，而 rc-table 会用
// getComputedStyle(elt, '::-webkit-scrollbar') 探测滚动条宽度；此处忽略伪元素参数规避
const originalGetComputedStyle = window.getComputedStyle.bind(window);

function jsonResponse(body: unknown, status = 200): Response {
  return new Response(JSON.stringify(body), {
    status,
    headers: { 'Content-Type': 'application/json' },
  });
}

const mappingPage = {
  total: 1,
  page: 1,
  pageSize: 20,
  list: [
    {
      id: 1,
      code: 'PAY_ORDER_MAPPING',
      name: '付款单映射',
      status: 'DRAFT',
      effectiveFrom: '2026-01-01',
      effectiveTo: null,
      rowVersion: 0,
      createdAt: '2026-11-14T00:30:01+08:00',
      updatedAt: '2026-11-14T00:30:01+08:00',
    },
  ],
};

const valueSetOptionsPage = {
  total: 1,
  page: 1,
  pageSize: 200,
  list: [
    {
      id: 7,
      code: 'PAY_DIRECTION',
      name: '收付方向',
    },
  ],
};

const emptyItems: unknown[] = [];

function LocationProbe() {
  const location = useLocation();
  return <output data-testid="location-search">{location.search}</output>;
}

function renderPage(initialEntry = '/rules/mappings') {
  const queryClient = new QueryClient({
    defaultOptions: { queries: { retry: false } },
  });
  return render(
    <QueryClientProvider client={queryClient}>
      <MemoryRouter initialEntries={[initialEntry]}>
        <Routes>
          <Route path="/rules/mappings" element={<MappingDefListPage />} />
        </Routes>
        <LocationProbe />
      </MemoryRouter>
    </QueryClientProvider>,
  );
}

describe('MappingDefListPage 映射定义页', () => {
  beforeEach(() => {
    window.getComputedStyle = ((elt: Element) => originalGetComputedStyle(elt)) as typeof window.getComputedStyle;
  });

  afterEach(() => {
    window.getComputedStyle = originalGetComputedStyle;
    vi.unstubAllGlobals();
    window.localStorage.clear();
  });

  it('映射列表渲染：展示编码、名称与状态', async () => {
    // 每次调用返回全新 Response：Response.body 只能读取一次，共享实例会导致并发读取失败
    vi.stubGlobal('fetch', vi.fn(async () => jsonResponse(mappingPage)));

    renderPage();

    expect(screen.getByRole('heading', { name: '映射定义' })).toBeInTheDocument();
    expect(await screen.findByText('PAY_ORDER_MAPPING')).toBeInTheDocument();
    expect(screen.getByText('付款单映射')).toBeInTheDocument();
    expect(screen.getByText('草稿')).toBeInTheDocument();
  });

  it('映射行编辑取值方式联动：SOURCE 显示来源字段，切到 CONSTANT 显示常数值并提交', async () => {
    const fetchMock = vi.fn(async (input: RequestInfo | URL, init?: RequestInit) => {
      const url = String(input);
      const method = (init?.method ?? 'GET').toUpperCase();
      if (url.includes('/api/v1/mappings/1/items') && method === 'GET') {
        return jsonResponse(emptyItems);
      }
      if (url.includes('/api/v1/mappings/1/items') && method === 'POST') {
        return jsonResponse({
          id: 10,
          mappingId: 1,
          targetField: 'currency',
          valueMethod: 'CONSTANT',
          constantValue: 'CNY',
          displayOrder: 0,
          rowVersion: 0,
        });
      }
      if (url.includes('/api/v1/value-sets')) {
        return jsonResponse(valueSetOptionsPage);
      }
      if (url.includes('/api/v1/mappings')) {
        return jsonResponse(mappingPage);
      }
      return jsonResponse({}, 404);
    });
    vi.stubGlobal('fetch', fetchMock);

    renderPage();

    // 打开映射行抽屉
    expect(await screen.findByText('PAY_ORDER_MAPPING')).toBeInTheDocument();
    fireEvent.click(screen.getByRole('button', { name: '维护映射行' }));

    // 默认取值方式 SOURCE：显示来源字段，不显示常数值/值集
    expect(await screen.findByLabelText('来源字段')).toBeInTheDocument();
    expect(screen.queryByLabelText('常数值')).not.toBeInTheDocument();
    expect(screen.queryByLabelText('值集')).not.toBeInTheDocument();

    // 切到 CONSTANT：来源字段隐藏、常数值显示
    fireEvent.mouseDown(screen.getByLabelText('取值方式'));
    fireEvent.click(await screen.findByText('常数（CONSTANT）'));
    expect(screen.queryByLabelText('来源字段')).not.toBeInTheDocument();
    expect(await screen.findByLabelText('常数值')).toBeInTheDocument();

    // 填写目标字段与常数值并提交
    fireEvent.change(screen.getByLabelText('目标字段'), { target: { value: 'currency' } });
    fireEvent.change(screen.getByLabelText('常数值'), { target: { value: 'CNY' } });
    fireEvent.click(screen.getByRole('button', { name: '添 加' }));

    await waitFor(() => {
      const postCalls = fetchMock.mock.calls.filter(
        ([input, init]) =>
          String(input).includes('/api/v1/mappings/1/items') &&
          (init?.method ?? 'GET').toUpperCase() === 'POST',
      );
      expect(postCalls.length).toBeGreaterThanOrEqual(1);
      const body = JSON.parse(String(postCalls[0][1]?.body)) as { valueMethod: string; constantValue: string };
      expect(body.valueMethod).toBe('CONSTANT');
      expect(body.constantValue).toBe('CNY');
    });
  }, 60000);

  it('映射行抽屉联动缺失就地提示：SOURCE 未填来源字段不提交', async () => {
    const fetchMock = vi.fn(async (input: RequestInfo | URL, init?: RequestInit) => {
      const url = String(input);
      const method = (init?.method ?? 'GET').toUpperCase();
      if (url.includes('/api/v1/mappings/1/items') && method === 'GET') {
        return jsonResponse(emptyItems);
      }
      if (url.includes('/api/v1/value-sets')) {
        return jsonResponse(valueSetOptionsPage);
      }
      if (url.includes('/api/v1/mappings')) {
        return jsonResponse(mappingPage);
      }
      return jsonResponse({}, 404);
    });
    vi.stubGlobal('fetch', fetchMock);

    renderPage();

    expect(await screen.findByText('PAY_ORDER_MAPPING')).toBeInTheDocument();
    fireEvent.click(screen.getByRole('button', { name: '维护映射行' }));

    // 只填目标字段，来源字段留空并提交：Form 就地提示，不发起 POST
    fireEvent.change(await screen.findByLabelText('目标字段'), { target: { value: 'amount' } });
    fireEvent.click(screen.getByRole('button', { name: '添 加' }));

    expect(await screen.findByText('请输入来源字段')).toBeInTheDocument();
    const postCalls = fetchMock.mock.calls.filter(
      ([input, init]) =>
        String(input).includes('/api/v1/mappings/1/items') &&
        (init?.method ?? 'GET').toUpperCase() === 'POST',
    );
    expect(postCalls).toHaveLength(0);
  }, 60000);

  it('映射行抽屉重复目标列就地提示：targetField 与已有行重复不提交', async () => {
    const existingItems = [
      {
        id: 10,
        mappingId: 1,
        targetField: 'amount',
        valueMethod: 'SOURCE',
        sourceField: 'pay_amount',
        displayOrder: 0,
        rowVersion: 0,
      },
    ];
    const fetchMock = vi.fn(async (input: RequestInfo | URL, init?: RequestInit) => {
      const url = String(input);
      const method = (init?.method ?? 'GET').toUpperCase();
      if (url.includes('/api/v1/mappings/1/items') && method === 'GET') {
        return jsonResponse(existingItems);
      }
      if (url.includes('/api/v1/value-sets')) {
        return jsonResponse(valueSetOptionsPage);
      }
      if (url.includes('/api/v1/mappings')) {
        return jsonResponse(mappingPage);
      }
      return jsonResponse({}, 404);
    });
    vi.stubGlobal('fetch', fetchMock);

    renderPage();

    expect(await screen.findByText('PAY_ORDER_MAPPING')).toBeInTheDocument();
    fireEvent.click(screen.getByRole('button', { name: '维护映射行' }));

    // 等待抽屉内已有映射行加载完成（表格展示其来源字段）
    expect(await screen.findByText('pay_amount')).toBeInTheDocument();

    fireEvent.change(screen.getByLabelText('目标字段'), { target: { value: 'amount' } });
    fireEvent.change(screen.getByLabelText('来源字段'), { target: { value: 'other_amount' } });
    fireEvent.click(screen.getByRole('button', { name: '添 加' }));

    expect(await screen.findByText('目标字段已存在')).toBeInTheDocument();
    const postCalls = fetchMock.mock.calls.filter(
      ([input, init]) =>
        String(input).includes('/api/v1/mappings/1/items') &&
        (init?.method ?? 'GET').toUpperCase() === 'POST',
    );
    expect(postCalls).toHaveLength(0);
  }, 60000);

  it('映射行保存失败时 ErrorAlert 展示完整错误（code/details.errors/traceId）', async () => {
    const fetchMock = vi.fn(async (input: RequestInfo | URL, init?: RequestInit) => {
      const url = String(input);
      const method = (init?.method ?? 'GET').toUpperCase();
      if (url.includes('/api/v1/mappings/1/items') && method === 'GET') {
        return jsonResponse(emptyItems);
      }
      if (url.includes('/api/v1/mappings/1/items') && method === 'POST') {
        return jsonResponse(
          {
            code: 'RULE_MAPPING_ITEM_INVALID',
            message: '映射行校验失败',
            traceId: 'trace-map-001',
            details: {
              errors: [
                {
                  itemId: null,
                  targetField: 'amount',
                  rule: 'SOURCE_FIELD_REQUIRED',
                  message: '取值方式 SOURCE 需要来源字段 sourceField',
                },
              ],
            },
          },
          422,
        );
      }
      if (url.includes('/api/v1/value-sets')) {
        return jsonResponse(valueSetOptionsPage);
      }
      if (url.includes('/api/v1/mappings')) {
        return jsonResponse(mappingPage);
      }
      return jsonResponse({}, 404);
    });
    vi.stubGlobal('fetch', fetchMock);

    renderPage();

    expect(await screen.findByText('PAY_ORDER_MAPPING')).toBeInTheDocument();
    fireEvent.click(screen.getByRole('button', { name: '维护映射行' }));

    fireEvent.change(await screen.findByLabelText('目标字段'), { target: { value: 'amount' } });
    fireEvent.change(screen.getByLabelText('来源字段'), { target: { value: 'pay_amount' } });
    fireEvent.click(screen.getByRole('button', { name: '添 加' }));

    expect(await screen.findByText('映射行保存失败')).toBeInTheDocument();
    expect(screen.getByText('RULE_MAPPING_ITEM_INVALID')).toBeInTheDocument();
    expect(screen.getByText('amount[SOURCE_FIELD_REQUIRED]：取值方式 SOURCE 需要来源字段 sourceField')).toBeInTheDocument();
    expect(screen.getByText('trace-map-001')).toBeInTheDocument();
  }, 60000);

  it('排序三态写入 URL 并随列表请求发送（ADR-0010）', async () => {
    const requestUrls: string[] = [];
    vi.stubGlobal(
      'fetch',
      vi.fn(async (input: RequestInfo | URL) => {
        requestUrls.push(String(input));
        return jsonResponse(mappingPage);
      }),
    );

    renderPage();
    expect(await screen.findByText('PAY_ORDER_MAPPING')).toBeInTheDocument();

    // 第一次点击表头：升序（scroll.x + fixed 列时 rc-table 渲染主/固定两份列头，取第一份）
    fireEvent.click(screen.getAllByRole('columnheader', { name: '编码' })[0]);
    await vi.waitFor(() => {
      const search = screen.getByTestId('location-search').textContent ?? '';
      expect(search).toContain('sortField=code');
      expect(search).toContain('sortOrder=asc');
    });
    await vi.waitFor(() => {
      const sorted = requestUrls.filter((url) => url.includes('sortField=code'));
      expect(sorted.at(-1)).toContain('sortOrder=asc');
    });

    // 第二次点击：降序；第三次点击：取消排序 → 清两参
    fireEvent.click(screen.getAllByRole('columnheader', { name: '编码' })[0]);
    await vi.waitFor(() => {
      expect(screen.getByTestId('location-search').textContent ?? '').toContain('sortOrder=desc');
    });
    fireEvent.click(screen.getAllByRole('columnheader', { name: '编码' })[0]);
    await vi.waitFor(() => {
      const search = screen.getByTestId('location-search').textContent ?? '';
      expect(search).not.toContain('sortField');
      expect(search).not.toContain('sortOrder');
    });
  }, 60000);

  it('排序变更页码归 1；非法 URL 排序值视为未排序（§8.7 / ADR-0010）', async () => {
    const requestUrls: string[] = [];
    vi.stubGlobal(
      'fetch',
      vi.fn(async (input: RequestInfo | URL) => {
        requestUrls.push(String(input));
        return jsonResponse(mappingPage);
      }),
    );

    renderPage('/rules/mappings?page=2&sortField=evil');
    expect(await screen.findByText('PAY_ORDER_MAPPING')).toBeInTheDocument();

    // 白名单守卫：非法 sortField=evil 视为未排序，请求不携带排序参数
    await vi.waitFor(() => {
      expect(requestUrls.at(-1)).not.toContain('sortField=evil');
    });

    fireEvent.click(screen.getAllByRole('columnheader', { name: '编码' })[0]);
    await vi.waitFor(() => {
      const search = screen.getByTestId('location-search').textContent ?? '';
      expect(search).toContain('sortField=code');
      expect(search).not.toContain('page=2');
    });
    await vi.waitFor(() => {
      expect(requestUrls.filter((url) => url.includes('sortField=code')).at(-1)).toContain('page=1');
    });
  }, 60000);

  it('列设置：隐藏名称列并持久化；主标识列与操作列不可隐藏（§8.4）', async () => {
    vi.stubGlobal('fetch', vi.fn(async () => jsonResponse(mappingPage)));

    const first = renderPage();
    expect(await screen.findByText('PAY_ORDER_MAPPING')).toBeInTheDocument();

    fireEvent.click(screen.getAllByRole('button', { name: '列设置' })[0]);
    expect(screen.getByRole('checkbox', { name: '编码' })).toBeDisabled();
    expect(screen.getByRole('checkbox', { name: '操作' })).toBeDisabled();

    fireEvent.click(screen.getByRole('checkbox', { name: '名称' }));
    await vi.waitFor(() => {
      expect(screen.queryAllByRole('columnheader', { name: '名称' })).toHaveLength(0);
    });
    expect(window.localStorage.getItem('fmp4-cols.mappings')).toContain('name');

    // 重新挂载后偏好保持
    first.unmount();
    renderPage();
    expect(await screen.findByText('PAY_ORDER_MAPPING')).toBeInTheDocument();
    expect(screen.queryAllByRole('columnheader', { name: '名称' })).toHaveLength(0);

    // 恢复默认：清空隐藏集并移除持久化键
    fireEvent.click(screen.getAllByRole('button', { name: '列设置' })[0]);
    fireEvent.click(screen.getByRole('button', { name: '恢复默认' }));
    await vi.waitFor(() => {
      expect(screen.queryAllByRole('columnheader', { name: '名称' }).length).toBeGreaterThan(0);
    });
    expect(window.localStorage.getItem('fmp4-cols.mappings')).toBeNull();
  }, 60000);

  it('空态两态之 no-data：无条件空引导新建（§8.6）', async () => {
    vi.stubGlobal('fetch', vi.fn(async () => jsonResponse({ total: 0, page: 1, pageSize: 20, list: [] })));

    renderPage();
    expect(await screen.findByText('暂无数据')).toBeInTheDocument();
    // 引导动作接「新建映射」入口（页头 extra 与空态引导同名，DOM 顺序页头在前，取 [1]）
    const createButtons = screen.getAllByRole('button', { name: '新建映射' });
    expect(createButtons.length).toBe(2);
    fireEvent.click(createButtons[1]);
    expect(await screen.findByRole('dialog')).toBeInTheDocument();
  }, 60000);

  it('空态两态之 no-result：有筛选空提示「清空筛选条件」并触发重置（§8.6 / §8.3 D-R1）', async () => {
    const requestUrls: string[] = [];
    vi.stubGlobal(
      'fetch',
      vi.fn(async (input: RequestInfo | URL) => {
        requestUrls.push(String(input));
        return jsonResponse({ total: 0, page: 1, pageSize: 20, list: [] });
      }),
    );

    renderPage('/rules/mappings?code=ZZZ');
    expect(await screen.findByText('未找到符合条件的数据')).toBeInTheDocument();

    fireEvent.click(screen.getByRole('button', { name: '清空筛选条件' }));
    await vi.waitFor(() => {
      const search = screen.getByTestId('location-search').textContent ?? '';
      expect(search).not.toContain('code=');
    });
    // 重置后无条件 → 回到 no-data 态，重查请求不再携带 code
    expect(await screen.findByText('暂无数据')).toBeInTheDocument();
    await vi.waitFor(() => {
      expect(requestUrls.at(-1)).not.toContain('code=');
    });
  }, 60000);
});
