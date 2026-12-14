import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import { MemoryRouter, Route, Routes, useLocation } from 'react-router-dom';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

import DataRuleListPage from './DataRuleListPage';

// jsdom 未实现带伪元素参数的 getComputedStyle，而 rc-table 会用
// getComputedStyle(elt, '::-webkit-scrollbar') 探测滚动条宽度；此处忽略伪元素参数规避
const originalGetComputedStyle = window.getComputedStyle.bind(window);

function jsonResponse(body: unknown, status = 200): Response {
  return new Response(JSON.stringify(body), {
    status,
    headers: { 'Content-Type': 'application/json' },
  });
}

const dataRulePage = {
  total: 1,
  page: 1,
  pageSize: 20,
  list: [
    {
      id: 1,
      code: 'PAY_ORDER_RULE',
      name: '付款单数据规则',
      description: '付款单接入目标层的数据规则',
      interfaceId: 1,
      targetType: 'PAY_ORDER',
      filterGroupId: null,
      updateExisting: false,
      status: 'DRAFT',
      rowVersion: 0,
      createdAt: '2026-11-19T10:00:00+08:00',
      updatedAt: '2026-11-19T10:00:00+08:00',
    },
  ],
};

const ruleFields = [
  {
    id: 10,
    dataRuleId: 1,
    targetField: 'biz_no',
    sourceType: 'SOURCE_FIELD',
    sourceFieldCode: 'bizNo',
    constantValue: null,
    mappingDefId: null,
    symbol: '+1',
    updateFlag: false,
    displayOrder: 10,
    rowVersion: 0,
  },
];

const filterFields = [
  { id: 1, fieldName: 'biz_no', fieldType: 'CHAR', description: '业务单据号', length: 128, precision: null },
  { id: 2, fieldName: 'amount', fieldType: 'DECIMAL', description: '金额（本位币）', length: null, precision: 2 },
];

const interfaceFields = [
  {
    id: 10,
    interfaceId: 1,
    fieldCode: 'bizNo',
    fieldName: '业务单号',
    scope: 'LINE',
    fieldType: 'CHAR',
    required: true,
    length: 64,
    precision: null,
    valueSetCode: null,
    uniqueKeyFlag: true,
    uniqueKeyOrder: 1,
    displayOrder: 10,
    rowVersion: 0,
  },
];

const filterGroupPage = {
  total: 0,
  page: 1,
  pageSize: 200,
  list: [],
};

const mappingPage = {
  total: 0,
  page: 1,
  pageSize: 200,
  list: [],
};

const interfacePage = {
  total: 1,
  page: 1,
  pageSize: 200,
  list: [
    {
      id: 1,
      code: 'PAY_ORDER',
      name: '付款单接口',
      status: 'DRAFT',
      rowVersion: 0,
    },
  ],
};

function LocationProbe() {
  const location = useLocation();
  return <output data-testid="location-search">{location.search}</output>;
}

function renderPage(initialEntry = '/ingestion/data-rules') {
  const queryClient = new QueryClient({
    defaultOptions: { queries: { retry: false } },
  });
  return render(
    <QueryClientProvider client={queryClient}>
      <MemoryRouter initialEntries={[initialEntry]}>
        <Routes>
          <Route path="/ingestion/data-rules" element={<DataRuleListPage />} />
        </Routes>
        <LocationProbe />
      </MemoryRouter>
    </QueryClientProvider>,
  );
}

describe('DataRuleListPage 数据规则页', () => {
  beforeEach(() => {
    window.getComputedStyle = ((elt: Element) => originalGetComputedStyle(elt)) as typeof window.getComputedStyle;
  });

  afterEach(() => {
    window.getComputedStyle = originalGetComputedStyle;
    vi.unstubAllGlobals();
    window.localStorage.clear();
  });

  it('数据规则列表渲染：展示编码、名称与状态', async () => {
    vi.stubGlobal('fetch', vi.fn().mockResolvedValue(jsonResponse(dataRulePage)));

    renderPage();

    expect(screen.getByRole('heading', { name: '数据规则' })).toBeInTheDocument();
    expect(await screen.findByText('PAY_ORDER_RULE')).toBeInTheDocument();
    expect(screen.getByText('付款单数据规则')).toBeInTheDocument();
    expect(screen.getByText('草稿')).toBeInTheDocument();
  });

  it('创建数据规则携带 requestId 幂等键与绑定身份', async () => {
    const fetchMock = vi.fn(async (input: RequestInfo | URL, init?: RequestInit) => {
      const url = String(input);
      const method = (init?.method ?? 'GET').toUpperCase();
      if (url === 'http://localhost:3000/api/v1/data-rules' && method === 'POST') {
        return jsonResponse({ id: 2, code: 'NEW_RULE', name: '新规则', status: 'DRAFT', rowVersion: 0 });
      }
      if (url.includes('/api/v1/interfaces?') || url === 'http://localhost:3000/api/v1/interfaces') {
        return jsonResponse(interfacePage);
      }
      if (url.includes('/api/v1/filter-groups?')) {
        return jsonResponse(filterGroupPage);
      }
      return jsonResponse(dataRulePage);
    });
    vi.stubGlobal('fetch', fetchMock);

    renderPage();

    expect(await screen.findByText('PAY_ORDER_RULE')).toBeInTheDocument();
    fireEvent.click(screen.getByRole('button', { name: '新建数据规则' }));
    // Modal 与筛选表单的 input id 重复（code/name），且开启动画期 label 关联不稳定，
    // 用 dialog 内唯一 placeholder 定位（参照接口定义页测试）
    const dialog = within(screen.getByRole('dialog'));
    fireEvent.change(dialog.getByPlaceholderText('如 PAY_ORDER_RULE'), { target: { value: 'NEW_RULE' } });
    fireEvent.change(dialog.getByPlaceholderText('如 付款单数据规则'), { target: { value: '新规则' } });
    // 绑定接口 Select：mouseDown 到 ant-select-selector 后选择候选
    const interfaceSelect = (dialog.getByLabelText('绑定接口') as HTMLElement).closest('.ant-select') as HTMLElement;
    fireEvent.mouseDown(interfaceSelect.querySelector('.ant-select-selector') as HTMLElement);
    fireEvent.click(await screen.findByText('PAY_ORDER 付款单接口'));
    fireEvent.click(dialog.getByRole('button', { name: 'OK' }));

    await waitFor(() => {
      const postCalls = fetchMock.mock.calls.filter(
        ([input, init]) =>
          String(input).endsWith('/api/v1/data-rules') &&
          (init?.method ?? 'GET').toUpperCase() === 'POST',
      );
      expect(postCalls).toHaveLength(1);
      const body = JSON.parse(String(postCalls[0]?.[1]?.body ?? '{}')) as Record<string, unknown>;
      expect(body.code).toBe('NEW_RULE');
      expect(body.requestId).toBeTruthy();
      expect(body.interfaceId).toBe(1);
      expect(body.targetType).toBe('PAY_ORDER');
    });
  }, 60000);

  it('编辑时绑定身份只读展示不可修改', async () => {
    vi.stubGlobal('fetch', vi.fn().mockResolvedValue(jsonResponse(dataRulePage)));

    renderPage();

    fireEvent.click(await screen.findByRole('button', { name: '编辑' }));
    expect(await screen.findByDisplayValue('#1')).toBeDisabled();
    expect(screen.getByDisplayValue('PAY_ORDER')).toBeDisabled();
  });

  it('发布经二次确认后调用发布端点', async () => {
    const fetchMock = vi.fn(async (input: RequestInfo | URL, init?: RequestInit) => {
      const url = String(input);
      const method = (init?.method ?? 'GET').toUpperCase();
      if (url === 'http://localhost:3000/api/v1/data-rules/1/publish' && method === 'POST') {
        return jsonResponse({
          id: 1,
          dataRuleId: 1,
          versionNo: 1,
          contentJson: '{}',
          contentHash: 'a'.repeat(64),
          dependencyJson: '{}',
          operator: 'system',
          createdAt: '2026-11-19T10:00:00+08:00',
        });
      }
      return jsonResponse(dataRulePage);
    });
    vi.stubGlobal('fetch', fetchMock);

    renderPage();

    fireEvent.click(await screen.findByRole('button', { name: '发布' }));
    fireEvent.click(within(screen.getByRole('dialog')).getByRole('button', { name: '确认发布' }));

    await waitFor(() => {
      expect(fetchMock.mock.calls.some(([input]) => String(input).includes('/data-rules/1/publish'))).toBe(true);
    });
  });

  it('字段维护抽屉渲染字段行与目标必输提示', async () => {
    const fetchMock = vi.fn(async (input: RequestInfo | URL) => {
      const url = String(input);
      if (url.includes('/api/v1/data-rules/1/fields')) {
        return jsonResponse(ruleFields);
      }
      if (url === 'http://localhost:3000/api/v1/filter-fields') {
        return jsonResponse(filterFields);
      }
      if (url.includes('/api/v1/interfaces/1/fields')) {
        return jsonResponse(interfaceFields);
      }
      if (url.includes('/api/v1/mappings?')) {
        return jsonResponse(mappingPage);
      }
      if (url.includes('/api/v1/filter-groups?')) {
        return jsonResponse(filterGroupPage);
      }
      return jsonResponse(dataRulePage);
    });
    vi.stubGlobal('fetch', fetchMock);

    renderPage();

    fireEvent.click(await screen.findByRole('button', { name: '维护字段' }));
    expect(await screen.findByText('biz_no')).toBeInTheDocument();
    expect(await screen.findByText('bizNo')).toBeInTheDocument();
    // 目标必输字段完整性提示（与后端 TARGET_FIELD_REQUIRED 同口径）
    expect(await screen.findByText(/尚未配置/)).toBeInTheDocument();
  }, 60000);

  it('字段行保存失败时展示校验明细与 traceId', async () => {
    const fetchMock = vi.fn(async (input: RequestInfo | URL, init?: RequestInit) => {
      const url = String(input);
      const method = (init?.method ?? 'GET').toUpperCase();
      if (url === 'http://localhost:3000/api/v1/data-rules/1/fields' && method === 'POST') {
        return jsonResponse(
          {
            code: 'ING_DATA_RULE_FIELD_INVALID',
            message: '数据规则字段行校验失败',
            details: { errors: [{ targetField: 'amount', rule: 'CONSTANT_VALUE_UNPARSABLE', message: '常数值无法按目标类型 DECIMAL 解析：abc' }] },
            traceId: 'trace-123',
          },
          422,
        );
      }
      if (url.includes('/api/v1/data-rules/1/fields')) {
        return jsonResponse(ruleFields);
      }
      if (url === 'http://localhost:3000/api/v1/filter-fields') {
        return jsonResponse(filterFields);
      }
      if (url.includes('/api/v1/interfaces/1/fields')) {
        return jsonResponse(interfaceFields);
      }
      if (url.includes('/api/v1/mappings?')) {
        return jsonResponse(mappingPage);
      }
      if (url.includes('/api/v1/filter-groups?')) {
        return jsonResponse(filterGroupPage);
      }
      return jsonResponse(dataRulePage);
    });
    vi.stubGlobal('fetch', fetchMock);

    renderPage();

    fireEvent.click(await screen.findByRole('button', { name: '维护字段' }));
    // 目标字段 Select：白名单候选（filter_field_meta，展示目标长度/精度）
    const targetSelect = (screen.getByLabelText('目标字段') as HTMLElement).closest('.ant-select') as HTMLElement;
    fireEvent.mouseDown(targetSelect.querySelector('.ant-select-selector') as HTMLElement);
    fireEvent.click(await screen.findByText('amount（DECIMAL，P2）'));
    // 取值方式切换为 CONSTANT 并填常数
    const typeSelect = (screen.getByLabelText('取值方式') as HTMLElement).closest('.ant-select') as HTMLElement;
    fireEvent.mouseDown(typeSelect.querySelector('.ant-select-selector') as HTMLElement);
    fireEvent.click(await screen.findByText('常数（CONSTANT）'));
    fireEvent.change(screen.getByLabelText('常数值'), { target: { value: 'abc' } });
    fireEvent.click(screen.getByRole('button', { name: '添 加' }));

    expect(await screen.findByText('trace-123')).toBeInTheDocument();
    // 校验明细按 targetField：message 展示（ErrorAlert errorMessages 通道）
    expect(await screen.findByText(/amount：常数值无法按目标类型 DECIMAL 解析/)).toBeInTheDocument();
  }, 60000);

  it('排序三态写入 URL 并随列表请求发送（ADR-0010）', async () => {
    const requestUrls: string[] = [];
    vi.stubGlobal(
      'fetch',
      vi.fn(async (input: RequestInfo | URL) => {
        requestUrls.push(String(input));
        return jsonResponse(dataRulePage);
      }),
    );

    renderPage();
    expect(await screen.findByText('PAY_ORDER_RULE')).toBeInTheDocument();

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
        return jsonResponse(dataRulePage);
      }),
    );

    renderPage('/ingestion/data-rules?page=2&sortField=evil');
    expect(await screen.findByText('PAY_ORDER_RULE')).toBeInTheDocument();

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
    vi.stubGlobal('fetch', vi.fn(async () => jsonResponse(dataRulePage)));

    const first = renderPage();
    expect(await screen.findByText('PAY_ORDER_RULE')).toBeInTheDocument();

    fireEvent.click(screen.getAllByRole('button', { name: '列设置' })[0]);
    expect(screen.getByRole('checkbox', { name: '编码' })).toBeDisabled();
    expect(screen.getByRole('checkbox', { name: '操作' })).toBeDisabled();

    fireEvent.click(screen.getByRole('checkbox', { name: '名称' }));
    await vi.waitFor(() => {
      expect(screen.queryAllByRole('columnheader', { name: '名称' })).toHaveLength(0);
    });
    expect(window.localStorage.getItem('fmp4-cols.data-rules')).toContain('name');

    // 重新挂载后偏好保持
    first.unmount();
    renderPage();
    expect(await screen.findByText('PAY_ORDER_RULE')).toBeInTheDocument();
    expect(screen.queryAllByRole('columnheader', { name: '名称' })).toHaveLength(0);

    // 恢复默认：清空隐藏集并移除持久化键
    fireEvent.click(screen.getAllByRole('button', { name: '列设置' })[0]);
    fireEvent.click(screen.getByRole('button', { name: '恢复默认' }));
    await vi.waitFor(() => {
      expect(screen.queryAllByRole('columnheader', { name: '名称' }).length).toBeGreaterThan(0);
    });
    expect(window.localStorage.getItem('fmp4-cols.data-rules')).toBeNull();
  }, 60000);

  it('空态两态之 no-data：无条件空引导新建（§8.6）', async () => {
    vi.stubGlobal('fetch', vi.fn(async () => jsonResponse({ total: 0, page: 1, pageSize: 20, list: [] })));

    renderPage();
    expect(await screen.findByText('暂无数据')).toBeInTheDocument();
    // 引导动作接「新建数据规则」入口（页头 extra 与空态引导同名，DOM 顺序页头在前，取 [1]）
    const createButtons = screen.getAllByRole('button', { name: '新建数据规则' });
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

    renderPage('/ingestion/data-rules?code=ZZZ');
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
