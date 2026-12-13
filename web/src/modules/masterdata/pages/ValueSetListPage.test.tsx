import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { fireEvent, render, screen, waitFor } from '@testing-library/react';
import { MemoryRouter, Route, Routes, useLocation } from 'react-router-dom';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

import ValueSetListPage from './ValueSetListPage';

// jsdom 未实现带伪元素参数的 getComputedStyle，而 rc-table 会用
// getComputedStyle(elt, '::-webkit-scrollbar') 探测滚动条宽度；此处忽略伪元素参数规避
const originalGetComputedStyle = window.getComputedStyle.bind(window);

function jsonResponse(body: unknown, status = 200): Response {
  return new Response(JSON.stringify(body), {
    status,
    headers: { 'Content-Type': 'application/json' },
  });
}

const valueSetPage = {
  total: 1,
  page: 1,
  pageSize: 20,
  list: [
    {
      id: 1,
      code: 'PAY_DIRECTION',
      name: '收付方向',
      description: '上游收付单据方向字典',
      definitionType: 'FREE',
      effectiveFrom: '2026-01-01',
      effectiveTo: null,
      version: 0,
      createdAt: '2026-11-14T00:30:01+08:00',
      updatedAt: '2026-11-14T00:30:01+08:00',
    },
  ],
};

const itemsPayload = [
  {
    id: 10,
    valueSetId: 1,
    itemCode: 'PAY',
    itemLabel: '支付',
    displayOrder: 1,
    enabled: true,
    version: 0,
  },
];

function LocationProbe() {
  const location = useLocation();
  return <output data-testid="location-search">{location.search}</output>;
}

function renderPage(initialEntry = '/masterdata/value-sets') {
  const queryClient = new QueryClient({
    defaultOptions: { queries: { retry: false } },
  });
  return render(
    <QueryClientProvider client={queryClient}>
      <MemoryRouter initialEntries={[initialEntry]}>
        <Routes>
          <Route path="/masterdata/value-sets" element={<ValueSetListPage />} />
        </Routes>
        <LocationProbe />
      </MemoryRouter>
    </QueryClientProvider>,
  );
}

describe('ValueSetListPage 值集页', () => {
  beforeEach(() => {
    window.getComputedStyle = ((elt: Element) => originalGetComputedStyle(elt)) as typeof window.getComputedStyle;
  });

  afterEach(() => {
    window.getComputedStyle = originalGetComputedStyle;
    vi.unstubAllGlobals();
    window.localStorage.clear();
  });

  it('值集列表渲染：展示编码、名称与定义类型', async () => {
    vi.stubGlobal('fetch', vi.fn().mockResolvedValue(jsonResponse(valueSetPage)));

    renderPage();

    expect(screen.getByRole('heading', { name: '值集字典' })).toBeInTheDocument();
    expect(await screen.findByText('PAY_DIRECTION')).toBeInTheDocument();
    expect(screen.getByText('收付方向')).toBeInTheDocument();
    expect(screen.getByText('自由')).toBeInTheDocument();
  });

  it('值项维护交互：打开抽屉查看值项并调用新增接口', async () => {
    const fetchMock = vi.fn(async (input: RequestInfo | URL, init?: RequestInit) => {
      const url = String(input);
      const method = (init?.method ?? 'GET').toUpperCase();
      if (url.includes('/api/v1/value-sets/1/items') && method === 'GET') {
        return jsonResponse(itemsPayload);
      }
      if (url.includes('/api/v1/value-sets/1/items') && method === 'POST') {
        return jsonResponse({
          id: 11,
          valueSetId: 1,
          itemCode: 'REFUND',
          itemLabel: '退款',
          displayOrder: 2,
          enabled: true,
          version: 0,
        });
      }
      if (url.includes('/api/v1/value-sets')) {
        return jsonResponse(valueSetPage);
      }
      return jsonResponse({}, 404);
    });
    vi.stubGlobal('fetch', fetchMock);

    renderPage();

    // 先等待列表行渲染完成，再操作行内按钮
    expect(await screen.findByText('PAY_DIRECTION')).toBeInTheDocument();
    fireEvent.click(screen.getByRole('button', { name: '维护值项' }));
    expect(await screen.findByText('支付')).toBeInTheDocument();

    fireEvent.change(screen.getByLabelText('值项编码'), { target: { value: 'REFUND' } });
    fireEvent.change(screen.getByLabelText('显示名'), { target: { value: '退款' } });
    fireEvent.click(screen.getByRole('button', { name: '添 加' }));

    await waitFor(() => {
      const postCalls = fetchMock.mock.calls.filter(
        ([input, init]) =>
          String(input).includes('/api/v1/value-sets/1/items') &&
          (init?.method ?? 'GET').toUpperCase() === 'POST',
      );
      expect(postCalls.length).toBeGreaterThanOrEqual(1);
      const body = JSON.parse(String(postCalls[0][1]?.body)) as { itemCode: string };
      expect(body.itemCode).toBe('REFUND');
    });
  }, 60000);

  it('引用查询抽屉：打开后展示暂无引用方', async () => {
    const fetchMock = vi.fn(async (input: RequestInfo | URL) => {
      const url = String(input);
      if (url.includes('/api/v1/value-sets/1/references')) {
        return jsonResponse([]);
      }
      if (url.includes('/api/v1/value-sets')) {
        return jsonResponse(valueSetPage);
      }
      return jsonResponse({}, 404);
    });
    vi.stubGlobal('fetch', fetchMock);

    renderPage();

    expect(await screen.findByText('PAY_DIRECTION')).toBeInTheDocument();
    fireEvent.click(screen.getByRole('button', { name: '引用查询' }));
    expect(await screen.findByText('暂无引用方')).toBeInTheDocument();
  });

  it('停用交互：二次确认后调用停用接口', async () => {
    const fetchMock = vi.fn(async (input: RequestInfo | URL, init?: RequestInit) => {
      const url = String(input);
      const method = (init?.method ?? 'GET').toUpperCase();
      if (url.includes('/api/v1/value-sets/1/disable') && method === 'PUT') {
        return jsonResponse({ ...valueSetPage.list[0], effectiveTo: '2026-11-14', version: 1 });
      }
      if (url.includes('/api/v1/value-sets')) {
        return jsonResponse(valueSetPage);
      }
      return jsonResponse({}, 404);
    });
    vi.stubGlobal('fetch', fetchMock);

    renderPage();

    expect(await screen.findByText('PAY_DIRECTION')).toBeInTheDocument();
    fireEvent.click(screen.getByRole('button', { name: '停用' }));
    fireEvent.click(await screen.findByRole('button', { name: '确认停用' }));

    await waitFor(() => {
      const putCalls = fetchMock.mock.calls.filter(
        ([input, init]) =>
          String(input).includes('/api/v1/value-sets/1/disable') &&
          (init?.method ?? 'GET').toUpperCase() === 'PUT',
      );
      expect(putCalls.length).toBeGreaterThanOrEqual(1);
      const body = JSON.parse(String(putCalls[0][1]?.body)) as { version: number };
      expect(body.version).toBe(0);
    });
  }, 60000);

  it('排序三态写入 URL 并随列表请求发送（ADR-0010）', async () => {
    const requestUrls: string[] = [];
    vi.stubGlobal(
      'fetch',
      vi.fn(async (input: RequestInfo | URL) => {
        requestUrls.push(String(input));
        return jsonResponse(valueSetPage);
      }),
    );

    renderPage();
    expect(await screen.findByText('PAY_DIRECTION')).toBeInTheDocument();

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

    // 第二次点击：降序
    fireEvent.click(screen.getAllByRole('columnheader', { name: '编码' })[0]);
    await vi.waitFor(() => {
      const search = screen.getByTestId('location-search').textContent ?? '';
      expect(search).toContain('sortOrder=desc');
    });

    // 第三次点击：取消排序 → 清两参
    fireEvent.click(screen.getAllByRole('columnheader', { name: '编码' })[0]);
    await vi.waitFor(() => {
      const search = screen.getByTestId('location-search').textContent ?? '';
      expect(search).not.toContain('sortField');
      expect(search).not.toContain('sortOrder');
    });
  }, 60000);

  it('排序变更页码归 1（§8.7）', async () => {
    const requestUrls: string[] = [];
    vi.stubGlobal(
      'fetch',
      vi.fn(async (input: RequestInfo | URL) => {
        requestUrls.push(String(input));
        return jsonResponse(valueSetPage);
      }),
    );

    renderPage('/masterdata/value-sets?page=2');
    expect(await screen.findByText('PAY_DIRECTION')).toBeInTheDocument();

    fireEvent.click(screen.getAllByRole('columnheader', { name: '编码' })[0]);
    await vi.waitFor(() => {
      const search = screen.getByTestId('location-search').textContent ?? '';
      expect(search).toContain('sortField=code');
      expect(search).not.toContain('page=2');
    });
    await vi.waitFor(() => {
      const sorted = requestUrls.filter((url) => url.includes('sortField=code'));
      expect(sorted.at(-1)).toContain('page=1');
    });
  }, 60000);

  it('列设置：隐藏名称列并持久化；主标识列与操作列不可隐藏（§8.4）', async () => {
    // 注意须每次调用新建 Response（Response body 只可消费一次，二次挂载重查会失败）
    vi.stubGlobal('fetch', vi.fn(async () => jsonResponse(valueSetPage)));

    const first = renderPage();
    expect(await screen.findByText('PAY_DIRECTION')).toBeInTheDocument();

    fireEvent.click(screen.getAllByRole('button', { name: '列设置' })[0]);
    expect(screen.getByRole('checkbox', { name: '编码' })).toBeDisabled();
    expect(screen.getByRole('checkbox', { name: '操作' })).toBeDisabled();

    fireEvent.click(screen.getByRole('checkbox', { name: '名称' }));
    await vi.waitFor(() => {
      expect(screen.queryAllByRole('columnheader', { name: '名称' })).toHaveLength(0);
    });
    expect(window.localStorage.getItem('fmp4-cols.value-sets')).toContain('name');

    // 重新挂载后偏好保持
    first.unmount();
    renderPage();
    expect(await screen.findByText('PAY_DIRECTION')).toBeInTheDocument();
    expect(screen.queryAllByRole('columnheader', { name: '名称' })).toHaveLength(0);

    // 恢复默认：清空隐藏集并移除持久化键
    fireEvent.click(screen.getAllByRole('button', { name: '列设置' })[0]);
    fireEvent.click(screen.getByRole('button', { name: '恢复默认' }));
    await vi.waitFor(() => {
      expect(screen.queryAllByRole('columnheader', { name: '名称' }).length).toBeGreaterThan(0);
    });
    expect(window.localStorage.getItem('fmp4-cols.value-sets')).toBeNull();
  }, 60000);

  it('空态两态之 no-data：无条件空引导新建（§8.6）', async () => {
    vi.stubGlobal('fetch', vi.fn().mockResolvedValue(jsonResponse({ total: 0, page: 1, pageSize: 20, list: [] })));

    renderPage();
    expect(await screen.findByText('暂无数据')).toBeInTheDocument();
    // 引导动作接「新建值集」入口：点击打开新建弹窗（scroll.y 固定表头渲染多 table，按按钮名全局取——
    // 筛选区与空态引导同名，DOM 顺序筛选区在前，取 [1]）
    const createButtons = screen.getAllByRole('button', { name: '新建值集' });
    expect(createButtons.length).toBe(2);
    fireEvent.click(createButtons[1]);
    expect(await screen.findByRole('dialog')).toBeInTheDocument();
  }, 60000);

  it('空态两态之 no-result：有筛选空提示「清空筛选条件」并触发重置（§8.6 / §8.3 D-R1）', async () => {
    const requestUrls: string[] = [];
    const fetchMock = vi.fn(async (input: RequestInfo | URL) => {
      requestUrls.push(String(input));
      return jsonResponse({ total: 0, page: 1, pageSize: 20, list: [] });
    });
    vi.stubGlobal('fetch', fetchMock);

    renderPage('/masterdata/value-sets?codeLike=ZZZ');
    expect(await screen.findByText('未找到符合条件的数据')).toBeInTheDocument();

    // 「清空筛选条件」按钮唯一（emptyText 仅渲染于 body 表内），无需限定 table 区域
    fireEvent.click(screen.getByRole('button', { name: '清空筛选条件' }));
    await vi.waitFor(() => {
      const search = screen.getByTestId('location-search').textContent ?? '';
      expect(search).not.toContain('codeLike');
    });
    // 重置后无条件 → 回到 no-data 态，重查请求不再携带 codeLike
    expect(await screen.findByText('暂无数据')).toBeInTheDocument();
    await vi.waitFor(() => {
      expect(requestUrls.at(-1)).not.toContain('codeLike');
    });
  }, 60000);
});
