import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { fireEvent, render, screen } from '@testing-library/react';
import { MemoryRouter, useLocation } from 'react-router-dom';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

import { httpClient } from '@/api/client';
import FilterGroupListPage from './FilterGroupListPage';

vi.mock('@/api/client', () => ({
  httpClient: {
    get: vi.fn(),
    post: vi.fn(),
    put: vi.fn(),
    delete: vi.fn(),
  },
}));

const mockedGet = httpClient.get as unknown as ReturnType<typeof vi.fn>;

function LocationProbe() {
  const location = useLocation();
  return <output data-testid="location-search">{location.search}</output>;
}

function renderPage(initialEntry = '/rules/filter-groups') {
  return render(
    <QueryClientProvider client={new QueryClient()}>
      <MemoryRouter initialEntries={[initialEntry]}>
        <FilterGroupListPage />
        <LocationProbe />
      </MemoryRouter>
    </QueryClientProvider>,
  );
}

/** 列表请求调用清单：取 /api/v1/filter-groups 的（path, opts）对 */
function listCalls(): Array<[string, { query: Record<string, unknown> }]> {
  return mockedGet.mock.calls.filter(([path]) => path === '/api/v1/filter-groups') as Array<
    [string, { query: Record<string, unknown> }]
  >;
}

beforeEach(() => {
  // jsdom 未实现带伪元素参数的 getComputedStyle，而 rc-table 会用
  // getComputedStyle(elt, '::-webkit-scrollbar') 探测滚动条宽度；此处忽略伪元素参数规避
  const originalGetComputedStyle = window.getComputedStyle.bind(window);
  window.getComputedStyle = ((elt: Element) => originalGetComputedStyle(elt)) as typeof window.getComputedStyle;
});

afterEach(() => {
  window.localStorage.clear();
});

beforeEach(() => {
  mockedGet.mockReset();
  mockedGet.mockImplementation((path: string) => {
    if (path === '/api/v1/filter-groups') {
      return Promise.resolve({ total: 0, page: 1, pageSize: 20, list: [] });
    }
    if (path === '/api/v1/filter-fields') {
      return Promise.resolve([]);
    }
    return Promise.reject(new Error(`未预期的请求 ${path}`));
  });
});

describe('FilterGroupListPage', () => {
  it('渲染条件组配置标题、查询与新建入口，并请求列表与字段元数据', async () => {
    renderPage();

    expect(await screen.findByRole('heading', { name: '条件组配置' })).toBeInTheDocument();
    // 新建入口全页唯一置于页头 extra；无条件空列表时 no-data 空态引导按钮与页头同名（共 2 处）
    expect(screen.getAllByRole('button', { name: /新建条件组/ }).length).toBeGreaterThanOrEqual(1);
    // 查询按钮在加载中带 "loading" 前缀，用正则匹配
    expect(screen.getByRole('button', { name: /查\s*询/ })).toBeInTheDocument();

    await vi.waitFor(() => {
      expect(mockedGet).toHaveBeenCalledWith('/api/v1/filter-groups', expect.anything());
      expect(mockedGet).toHaveBeenCalledWith('/api/v1/filter-fields');
    });
  });

  it('列表展示条件组行（编码/名称/逻辑/状态）', async () => {
    mockedGet.mockImplementation((path: string) => {
      if (path === '/api/v1/filter-groups') {
        return Promise.resolve({
          total: 1,
          page: 1,
          pageSize: 20,
          list: [
            {
              id: 1,
              code: 'PAY_ORDER_FILTER',
              name: '付款单筛选',
              logic: 'AND',
              status: 'DRAFT',
              effectiveFrom: '2026-01-01',
              effectiveTo: null,
              rowVersion: 0,
            },
          ],
        });
      }
      if (path === '/api/v1/filter-fields') {
        return Promise.resolve([]);
      }
      return Promise.reject(new Error(`未预期的请求 ${path}`));
    });
    renderPage();

    expect(await screen.findByText('PAY_ORDER_FILTER')).toBeInTheDocument();
    expect(screen.getByText('付款单筛选')).toBeInTheDocument();
    expect(screen.getByText('且（AND）')).toBeInTheDocument();
    expect(screen.getByText('草稿')).toBeInTheDocument();
  });

  it('排序三态写入 URL 并随列表请求发送（ADR-0010）', async () => {
    renderPage();
    await screen.findByRole('heading', { name: '条件组配置' });

    // 第一次点击表头：升序（scroll.x + fixed 列时 rc-table 渲染主/固定两份列头，取第一份）
    fireEvent.click(screen.getAllByRole('columnheader', { name: '编码' })[0]);
    await vi.waitFor(() => {
      const search = screen.getByTestId('location-search').textContent ?? '';
      expect(search).toContain('sortField=code');
      expect(search).toContain('sortOrder=asc');
    });
    await vi.waitFor(() => {
      const lastQuery = listCalls().at(-1)?.[1].query;
      expect(lastQuery?.sortField).toBe('code');
      expect(lastQuery?.sortOrder).toBe('asc');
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
  });

  it('排序变更页码归 1；非法 URL 排序值视为未排序（§8.7 / ADR-0010）', async () => {
    renderPage('/rules/filter-groups?page=2&sortField=evil');
    await screen.findByRole('heading', { name: '条件组配置' });

    // 白名单守卫：非法 sortField=evil 视为未排序，请求不携带排序参数
    await vi.waitFor(() => {
      const query = listCalls().at(-1)?.[1].query;
      expect(query?.sortField).toBeUndefined();
      expect(query?.sortOrder).toBeUndefined();
    });

    fireEvent.click(screen.getAllByRole('columnheader', { name: '编码' })[0]);
    await vi.waitFor(() => {
      const search = screen.getByTestId('location-search').textContent ?? '';
      expect(search).toContain('sortField=code');
      expect(search).not.toContain('page=2');
    });
    await vi.waitFor(() => {
      const query = listCalls().at(-1)?.[1].query;
      expect(query?.page).toBe(1);
      expect(query?.sortField).toBe('code');
    });
  });

  it('列设置：隐藏名称列并持久化；主标识列与操作列不可隐藏（§8.4）', async () => {
    const first = renderPage();
    await screen.findByRole('heading', { name: '条件组配置' });

    fireEvent.click(screen.getAllByRole('button', { name: '列设置' })[0]);
    expect(screen.getByRole('checkbox', { name: '编码' })).toBeDisabled();
    expect(screen.getByRole('checkbox', { name: '操作' })).toBeDisabled();

    fireEvent.click(screen.getByRole('checkbox', { name: '名称' }));
    await vi.waitFor(() => {
      expect(screen.queryAllByRole('columnheader', { name: '名称' })).toHaveLength(0);
    });
    expect(window.localStorage.getItem('fmp4-cols.filter-groups')).toContain('name');

    // 重新挂载后偏好保持
    first.unmount();
    renderPage();
    await screen.findByRole('heading', { name: '条件组配置' });
    expect(screen.queryAllByRole('columnheader', { name: '名称' })).toHaveLength(0);

    // 恢复默认：清空隐藏集并移除持久化键
    fireEvent.click(screen.getAllByRole('button', { name: '列设置' })[0]);
    fireEvent.click(screen.getByRole('button', { name: '恢复默认' }));
    await vi.waitFor(() => {
      expect(screen.queryAllByRole('columnheader', { name: '名称' }).length).toBeGreaterThan(0);
    });
    expect(window.localStorage.getItem('fmp4-cols.filter-groups')).toBeNull();
  });

  it('空态两态之 no-data：无条件空引导新建（§8.6）', async () => {
    renderPage();
    expect(await screen.findByText('暂无数据')).toBeInTheDocument();
    // 引导动作接「新建条件组」入口：点击打开新建弹窗（页头 extra 与空态引导同名，
    // DOM 顺序页头在前，取 [1]）
    const createButtons = screen.getAllByRole('button', { name: '新建条件组' });
    expect(createButtons.length).toBe(2);
    fireEvent.click(createButtons[1]);
    expect(await screen.findByRole('dialog')).toBeInTheDocument();
  });

  it('空态两态之 no-result：有筛选空提示「清空筛选条件」并触发重置（§8.6 / §8.3 D-R1）', async () => {
    renderPage('/rules/filter-groups?code=ZZZ');
    expect(await screen.findByText('未找到符合条件的数据')).toBeInTheDocument();

    fireEvent.click(screen.getByRole('button', { name: '清空筛选条件' }));
    await vi.waitFor(() => {
      const search = screen.getByTestId('location-search').textContent ?? '';
      expect(search).not.toContain('code=');
    });
    // 重置后无条件 → 回到 no-data 态
    expect(await screen.findByText('暂无数据')).toBeInTheDocument();
  });
});
