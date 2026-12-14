import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import { MemoryRouter, Route, Routes, useLocation } from 'react-router-dom';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

import InterfaceDefinitionListPage from './InterfaceDefinitionListPage';

// jsdom 未实现带伪元素参数的 getComputedStyle，而 rc-table 会用
// getComputedStyle(elt, '::-webkit-scrollbar') 探测滚动条宽度；此处忽略伪元素参数规避
const originalGetComputedStyle = window.getComputedStyle.bind(window);

function jsonResponse(body: unknown, status = 200): Response {
  return new Response(JSON.stringify(body), {
    status,
    headers: { 'Content-Type': 'application/json' },
  });
}

const interfacePage = {
  total: 1,
  page: 1,
  pageSize: 20,
  list: [
    {
      id: 1,
      code: 'PAY_ORDER',
      name: '付款单接口',
      description: '付款业务上游接入接口',
      status: 'DRAFT',
      rowVersion: 0,
      createdAt: '2026-11-18T00:30:01+08:00',
      updatedAt: '2026-11-18T00:30:01+08:00',
    },
  ],
};

const fieldsPayload = [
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
  {
    id: 11,
    interfaceId: 1,
    fieldCode: 'transDate',
    fieldName: '交易日期',
    scope: 'LINE',
    fieldType: 'DATE',
    required: true,
    length: null,
    precision: null,
    valueSetCode: null,
    uniqueKeyFlag: true,
    uniqueKeyOrder: 2,
    displayOrder: 20,
    rowVersion: 0,
  },
];

function LocationProbe() {
  const location = useLocation();
  return <output data-testid="location-search">{location.search}</output>;
}

function renderPage(initialEntry = '/ingestion/interfaces') {
  const queryClient = new QueryClient({
    defaultOptions: { queries: { retry: false } },
  });
  return render(
    <QueryClientProvider client={queryClient}>
      <MemoryRouter initialEntries={[initialEntry]}>
        <Routes>
          <Route path="/ingestion/interfaces" element={<InterfaceDefinitionListPage />} />
        </Routes>
        <LocationProbe />
      </MemoryRouter>
    </QueryClientProvider>,
  );
}

describe('InterfaceDefinitionListPage 接口定义页', () => {
  beforeEach(() => {
    window.getComputedStyle = ((elt: Element) => originalGetComputedStyle(elt)) as typeof window.getComputedStyle;
  });

  afterEach(() => {
    window.getComputedStyle = originalGetComputedStyle;
    vi.unstubAllGlobals();
    window.localStorage.clear();
  });

  it('接口列表渲染：展示编码、名称与状态', async () => {
    vi.stubGlobal('fetch', vi.fn().mockResolvedValue(jsonResponse(interfacePage)));

    renderPage();

    expect(screen.getByRole('heading', { name: '接口定义' })).toBeInTheDocument();
    expect(await screen.findByText('PAY_ORDER')).toBeInTheDocument();
    expect(screen.getByText('付款单接口')).toBeInTheDocument();
    expect(screen.getByText('草稿')).toBeInTheDocument();
  });

  it('创建接口携带 requestId 幂等键', async () => {
    const fetchMock = vi.fn(async (input: RequestInfo | URL, init?: RequestInit) => {
      const url = String(input);
      const method = (init?.method ?? 'GET').toUpperCase();
      if (url === 'http://localhost:3000/api/v1/interfaces' && method === 'POST') {
        return jsonResponse({ id: 2, code: 'NEW_IFACE', name: '新接口', status: 'DRAFT', rowVersion: 0 });
      }
      return jsonResponse(interfacePage);
    });
    vi.stubGlobal('fetch', fetchMock);

    renderPage();

    expect(await screen.findByText('PAY_ORDER')).toBeInTheDocument();
    fireEvent.click(screen.getByRole('button', { name: '新建接口' }));
    // Modal 与筛选表单的 input id 重复（code/name），且开启动画期 label 关联不稳定，用 dialog 内唯一 placeholder 定位
    const dialog = within(screen.getByRole('dialog'));
    fireEvent.change(dialog.getByPlaceholderText('如 PAY_ORDER'), { target: { value: 'NEW_IFACE' } });
    fireEvent.change(dialog.getByPlaceholderText('如 付款单接口'), { target: { value: '新接口' } });
    fireEvent.click(dialog.getByRole('button', { name: 'OK' }));

    await waitFor(() => {
      const postCalls = fetchMock.mock.calls.filter(
        ([input, init]) =>
          String(input).endsWith('/api/v1/interfaces') &&
          (init?.method ?? 'GET').toUpperCase() === 'POST',
      );
      expect(postCalls).toHaveLength(1);
      const body = JSON.parse(String(postCalls[0][1]?.body)) as { code: string; requestId: string };
      expect(body.code).toBe('NEW_IFACE');
      expect(body.requestId).toBeTruthy();
    });
  }, 60000);

  it('业务唯一键组合预览按序号升序拼接 fieldCode', async () => {
    const fetchMock = vi.fn(async (input: RequestInfo | URL, init?: RequestInit) => {
      const url = String(input);
      const method = (init?.method ?? 'GET').toUpperCase();
      if (url.includes('/api/v1/interfaces/1/fields') && method === 'GET') {
        return jsonResponse(fieldsPayload);
      }
      return jsonResponse(interfacePage);
    });
    vi.stubGlobal('fetch', fetchMock);

    renderPage();

    expect(await screen.findByText('PAY_ORDER')).toBeInTheDocument();
    fireEvent.click(screen.getByRole('button', { name: '维护字段' }));

    // 预览展示按 uniqueKeyOrder 升序拼接的组合键（与后端 SourceRecordKeyBuilder 顺序一致）
    expect(await screen.findByText('bizNo|transDate')).toBeInTheDocument();
    // 字段行表格渲染唯一键序号
    expect((await screen.findAllByText('业务单号')).length).toBeGreaterThanOrEqual(1);
    expect(screen.getAllByText('#1').length).toBeGreaterThanOrEqual(1);
    expect(screen.getAllByText('#2').length).toBeGreaterThanOrEqual(1);
  }, 60000);

  it('新增字段行携带范围与业务唯一键声明', async () => {
    const fetchMock = vi.fn(async (input: RequestInfo | URL, init?: RequestInit) => {
      const url = String(input);
      const method = (init?.method ?? 'GET').toUpperCase();
      if (url.includes('/api/v1/interfaces/1/fields') && method === 'GET') {
        return jsonResponse(fieldsPayload);
      }
      if (url.includes('/api/v1/interfaces/1/fields') && method === 'POST') {
        return jsonResponse({
          id: 12,
          interfaceId: 1,
          fieldCode: 'amount',
          fieldName: '金额',
          scope: 'LINE',
          fieldType: 'DECIMAL',
          required: true,
          length: null,
          precision: 2,
          valueSetCode: null,
          uniqueKeyFlag: false,
          uniqueKeyOrder: null,
          displayOrder: 30,
          rowVersion: 0,
        });
      }
      return jsonResponse(interfacePage);
    });
    vi.stubGlobal('fetch', fetchMock);

    renderPage();

    expect(await screen.findByText('PAY_ORDER')).toBeInTheDocument();
    fireEvent.click(screen.getByRole('button', { name: '维护字段' }));
    expect(await screen.findByText('bizNo|transDate')).toBeInTheDocument();

    fireEvent.change(screen.getByLabelText('字段编码'), { target: { value: 'amount' } });
    fireEvent.change(screen.getByLabelText('字段名称'), { target: { value: '金额' } });

    // 值类型改为 DECIMAL 并填精度
    const typeSelect = (screen.getByLabelText('值类型') as HTMLElement).closest('.ant-select') as HTMLElement;
    fireEvent.mouseDown(typeSelect.querySelector('.ant-select-selector') as HTMLElement);
    fireEvent.click(await screen.findByText('金额（DECIMAL）'));
    await waitFor(() => {
      expect(typeSelect.querySelector('.ant-select-selection-item')?.textContent).toBe('金额（DECIMAL）');
    });
    fireEvent.change(screen.getByLabelText('精度'), { target: { value: '2' } });

    fireEvent.click(screen.getByRole('button', { name: '添 加' }));

    await waitFor(() => {
      const postCalls = fetchMock.mock.calls.filter(
        ([input, init]) =>
          String(input).includes('/api/v1/interfaces/1/fields') &&
          (init?.method ?? 'GET').toUpperCase() === 'POST',
      );
      expect(postCalls).toHaveLength(1);
      const body = JSON.parse(String(postCalls[0][1]?.body)) as {
        fieldCode: string;
        scope: string;
        fieldType: string;
        precision: number;
        uniqueKeyFlag: boolean;
        requestId: string;
      };
      expect(body.fieldCode).toBe('amount');
      expect(body.scope).toBe('LINE');
      expect(body.fieldType).toBe('DECIMAL');
      expect(body.precision).toBe(2);
      expect(body.uniqueKeyFlag).toBe(false);
      expect(body.requestId).toBeTruthy();
    });
  }, 60000);

  it('更新接口携带 rowVersion 乐观锁', async () => {
    const fetchMock = vi.fn(async (input: RequestInfo | URL, init?: RequestInit) => {
      const url = String(input);
      const method = (init?.method ?? 'GET').toUpperCase();
      if (url === 'http://localhost:3000/api/v1/interfaces/1' && method === 'PUT') {
        return jsonResponse({ id: 1, code: 'PAY_ORDER', name: '付款单接口（改）', status: 'DRAFT', rowVersion: 1 });
      }
      return jsonResponse(interfacePage);
    });
    vi.stubGlobal('fetch', fetchMock);

    renderPage();

    expect(await screen.findByText('PAY_ORDER')).toBeInTheDocument();
    fireEvent.click(screen.getByRole('button', { name: /编\s*辑/ }));
    // Modal 与筛选表单的 input id 重复（code/name），且开启动画期 label 关联不稳定，用 dialog 内唯一 placeholder 定位
    const dialog = within(screen.getByRole('dialog'));
    fireEvent.change(dialog.getByPlaceholderText('如 付款单接口'), { target: { value: '付款单接口（改）' } });
    fireEvent.click(dialog.getByRole('button', { name: 'OK' }));

    await waitFor(() => {
      const putCalls = fetchMock.mock.calls.filter(
        ([input, init]) =>
          String(input).endsWith('/api/v1/interfaces/1') &&
          (init?.method ?? 'GET').toUpperCase() === 'PUT',
      );
      expect(putCalls).toHaveLength(1);
      const body = JSON.parse(String(putCalls[0][1]?.body)) as { name: string; rowVersion: number };
      expect(body.name).toBe('付款单接口（改）');
      expect(body.rowVersion).toBe(0);
    });
  }, 60000);

  it('保存失败时 ErrorAlert 展示完整错误（code/details.errors/traceId）', async () => {
    const fetchMock = vi.fn(async (input: RequestInfo | URL, init?: RequestInit) => {
      const url = String(input);
      const method = (init?.method ?? 'GET').toUpperCase();
      if (url.includes('/api/v1/interfaces/1/fields') && method === 'POST') {
        return jsonResponse(
          {
            code: 'ING_INTERFACE_FIELD_INVALID',
            message: '接口字段行校验失败',
            traceId: 'trace-interface-001',
            details: {
              errors: [{ fieldCode: 'amount', rule: 'FIELD_TYPE_INVALID', message: 'fieldType 须为 CHAR/NUMBER/DECIMAL/DATE/BOOLEAN 之一：TEXT' }],
            },
          },
          422,
        );
      }
      if (url.includes('/api/v1/interfaces/1/fields') && method === 'GET') {
        return jsonResponse(fieldsPayload);
      }
      return jsonResponse(interfacePage);
    });
    vi.stubGlobal('fetch', fetchMock);

    renderPage();

    expect(await screen.findByText('PAY_ORDER')).toBeInTheDocument();
    fireEvent.click(screen.getByRole('button', { name: '维护字段' }));
    expect(await screen.findByText('bizNo|transDate')).toBeInTheDocument();

    fireEvent.change(screen.getByLabelText('字段编码'), { target: { value: 'amount' } });
    fireEvent.change(screen.getByLabelText('字段名称'), { target: { value: '金额' } });
    // 默认 CHAR 类型须填长度，越过前端校验让请求发出（422 由 mock 返回）
    fireEvent.change(screen.getByLabelText('长度'), { target: { value: '64' } });
    fireEvent.click(screen.getByRole('button', { name: '添 加' }));

    expect(await screen.findByText('字段行保存失败')).toBeInTheDocument();
    expect(screen.getByText('ING_INTERFACE_FIELD_INVALID')).toBeInTheDocument();
    expect(screen.getByText(/fieldType 须为 CHAR\/NUMBER\/DECIMAL\/DATE\/BOOLEAN 之一：TEXT/)).toBeInTheDocument();
    expect(screen.getByText('trace-interface-001')).toBeInTheDocument();
  }, 60000);

  // ===== P3-07 发布生命周期与配置模板导入导出 =====

  const publishVersionPayload = {
    id: 100,
    interfaceId: 1,
    versionNo: 1,
    contentJson: '{"code":"PAY_ORDER"}',
    contentHash: 'a'.repeat(64),
    operator: 'system',
    createdAt: '2026-11-18T00:40:00+08:00',
  };

  const templatePayload = {
    templateVersion: 1,
    interface: {
      code: 'PAY_ORDER',
      name: '付款单接口',
      description: null,
      fields: [
        {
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
        },
      ],
    },
    contentHash: 'b'.repeat(64),
  };

  /** 204 无内容响应（解冻/停用） */
  function noContentResponse(): Response {
    return new Response(null, { status: 204 });
  }

  it('发布接口：危险确认后 POST publish 并展示版本号', async () => {
    const fetchMock = vi.fn(async (input: RequestInfo | URL, init?: RequestInit) => {
      const method = (init?.method ?? 'GET').toUpperCase();
      if (String(input).includes('/api/v1/interfaces/1/publish') && method === 'POST') {
        return jsonResponse(publishVersionPayload);
      }
      return jsonResponse(interfacePage);
    });
    vi.stubGlobal('fetch', fetchMock);

    renderPage();

    expect(await screen.findByText('PAY_ORDER')).toBeInTheDocument();
    fireEvent.click(screen.getByRole('button', { name: '发布' }));
    const dialog = within(screen.getByRole('dialog'));
    fireEvent.click(dialog.getByRole('button', { name: '确认发布' }));

    await waitFor(() => {
      expect(screen.getByText(/接口已发布（v1）/)).toBeInTheDocument();
    });
    expect(
      fetchMock.mock.calls.filter(
        ([input, init]) =>
          String(input).includes('/api/v1/interfaces/1/publish') &&
          (init?.method ?? 'GET').toUpperCase() === 'POST',
      ),
    ).toHaveLength(1);
  }, 60000);

  it('已发布接口展示解冻/停用且均需危险确认', async () => {
    const frozenPage = {
      ...interfacePage,
      list: [{ ...interfacePage.list[0], status: 'FROZEN', rowVersion: 1 }],
    };
    const fetchMock = vi.fn(async (input: RequestInfo | URL, init?: RequestInit) => {
      const method = (init?.method ?? 'GET').toUpperCase();
      if (String(input).includes('/api/v1/interfaces/1/disable') && method === 'POST') {
        return noContentResponse();
      }
      if (String(input).includes('/api/v1/interfaces/1/unfreeze') && method === 'POST') {
        return noContentResponse();
      }
      return jsonResponse(frozenPage);
    });
    vi.stubGlobal('fetch', fetchMock);

    renderPage();

    expect(await screen.findByText('已冻结')).toBeInTheDocument();
    // FROZEN 状态无编辑/发布/删除，展示解冻与停用
    expect(screen.queryByRole('button', { name: '编辑' })).not.toBeInTheDocument();
    expect(screen.queryByRole('button', { name: '发布' })).not.toBeInTheDocument();
    expect(screen.queryByRole('button', { name: '删除' })).not.toBeInTheDocument();

    // 停用：确认后 POST disable
    fireEvent.click(screen.getByRole('button', { name: '停用' }));
    fireEvent.click(within(screen.getByRole('dialog')).getByRole('button', { name: '确认停用' }));
    await waitFor(() => {
      expect(screen.getByText('接口已停用')).toBeInTheDocument();
    });
    // 解冻：确认后 POST unfreeze
    fireEvent.click(screen.getByRole('button', { name: '解冻' }));
    fireEvent.click(within(screen.getByRole('dialog')).getByRole('button', { name: '确认解冻' }));
    await waitFor(() => {
      expect(screen.getByText('接口已解冻回草稿')).toBeInTheDocument();
    });
    expect(
      fetchMock.mock.calls.filter(([input, init]) =>
        /\/api\/v1\/interfaces\/1\/(disable|unfreeze)$/.test(String(input)) &&
        (init?.method ?? 'GET').toUpperCase() === 'POST',
      ),
    ).toHaveLength(2);
  }, 60000);

  it('版本历史抽屉展示发布版本与只读内容快照', async () => {
    const fetchMock = vi.fn(async (input: RequestInfo | URL) => {
      if (String(input).includes('/api/v1/interfaces/1/versions')) {
        return jsonResponse([publishVersionPayload]);
      }
      return jsonResponse(interfacePage);
    });
    vi.stubGlobal('fetch', fetchMock);

    renderPage();

    expect(await screen.findByText('PAY_ORDER')).toBeInTheDocument();
    fireEvent.click(screen.getByRole('button', { name: '版本' }));

    expect(await screen.findByText('v1')).toBeInTheDocument();
    expect(screen.getByText('当前版本')).toBeInTheDocument();
    expect(screen.getByText('system')).toBeInTheDocument();
    expect(screen.getByTestId('interface-version-content-json')).toHaveTextContent('PAY_ORDER');
  }, 60000);

  it('导出模板：拉取 /template 并触发本地下载', async () => {
    const createObjectURL = vi.fn(() => 'blob:mock-template');
    const revokeObjectURL = vi.fn();
    const originalCreate = window.URL.createObjectURL;
    const originalRevoke = window.URL.revokeObjectURL;
    window.URL.createObjectURL = createObjectURL as unknown as typeof window.URL.createObjectURL;
    window.URL.revokeObjectURL = revokeObjectURL as unknown as typeof window.URL.revokeObjectURL;

    const fetchMock = vi.fn(async (input: RequestInfo | URL) => {
      if (String(input).includes('/api/v1/interfaces/1/template')) {
        return jsonResponse(templatePayload);
      }
      return jsonResponse(interfacePage);
    });
    vi.stubGlobal('fetch', fetchMock);

    renderPage();

    expect(await screen.findByText('PAY_ORDER')).toBeInTheDocument();
    fireEvent.click(screen.getByRole('button', { name: '导出' }));

    await waitFor(() => {
      expect(
        fetchMock.mock.calls.filter(
          ([input]) => String(input).includes('/api/v1/interfaces/1/template'),
        ),
      ).toHaveLength(1);
      expect(createObjectURL).toHaveBeenCalled();
    });
    window.URL.createObjectURL = originalCreate;
    window.URL.revokeObjectURL = originalRevoke;
  }, 60000);

  it('导入模板：上传 JSON 后 POST /import 并展示新草稿编码', async () => {
    const fetchMock = vi.fn(async (input: RequestInfo | URL, init?: RequestInit) => {
      const method = (init?.method ?? 'GET').toUpperCase();
      if (String(input).endsWith('/api/v1/interfaces/import') && method === 'POST') {
        return jsonResponse({ id: 2, code: 'NEW_IFACE', name: '新接口', status: 'DRAFT', rowVersion: 0 });
      }
      return jsonResponse(interfacePage);
    });
    vi.stubGlobal('fetch', fetchMock);

    renderPage();

    expect(await screen.findByText('PAY_ORDER')).toBeInTheDocument();
    const input = document.querySelector('input[type="file"]') as HTMLInputElement;
    expect(input).not.toBeNull();
    const templateFile = new File([JSON.stringify(templatePayload)], 'interface-PAY_ORDER-template.json', {
      type: 'application/json',
    });
    fireEvent.change(input, { target: { files: [templateFile] } });

    await waitFor(() => {
      expect(screen.getByText(/模板导入成功，已生成新草稿：NEW_IFACE/)).toBeInTheDocument();
    });
    const postCalls = fetchMock.mock.calls.filter(
      ([input2, init]) =>
        String(input2).endsWith('/api/v1/interfaces/import') &&
        (init?.method ?? 'GET').toUpperCase() === 'POST',
    );
    expect(postCalls).toHaveLength(1);
    const body = JSON.parse(String(postCalls[0][1]?.body)) as typeof templatePayload;
    expect(body.templateVersion).toBe(1);
    expect(body.interface.code).toBe('PAY_ORDER');
    expect(body.contentHash).toBe(templatePayload.contentHash);
  }, 60000);

  it('导入模板哈希不一致 422 展示统一错误体', async () => {
    const fetchMock = vi.fn(async (input: RequestInfo | URL, init?: RequestInit) => {
      const method = (init?.method ?? 'GET').toUpperCase();
      if (String(input).endsWith('/api/v1/interfaces/import') && method === 'POST') {
        return jsonResponse(
          {
            code: 'ING_TEMPLATE_HASH_MISMATCH',
            message: '模板内容哈希校验失败，内容可能被篡改，拒绝导入',
            traceId: 'trace-template-001',
            details: {
              errors: [{ rule: 'TEMPLATE_HASH_MISMATCH', message: 'contentHash 与 interface 内容重算值不一致' }],
            },
          },
          422,
        );
      }
      return jsonResponse(interfacePage);
    });
    vi.stubGlobal('fetch', fetchMock);

    renderPage();

    expect(await screen.findByText('PAY_ORDER')).toBeInTheDocument();
    const input = document.querySelector('input[type="file"]') as HTMLInputElement;
    const templateFile = new File([JSON.stringify(templatePayload)], 'template.json', {
      type: 'application/json',
    });
    fireEvent.change(input, { target: { files: [templateFile] } });

    expect(await screen.findByText('ING_TEMPLATE_HASH_MISMATCH')).toBeInTheDocument();
    expect(screen.getByText(/contentHash 与 interface 内容重算值不一致/)).toBeInTheDocument();
    expect(screen.getByText('trace-template-001')).toBeInTheDocument();
  }, 60000);

  it('排序三态写入 URL 并随列表请求发送（ADR-0010）', async () => {
    const requestUrls: string[] = [];
    vi.stubGlobal(
      'fetch',
      vi.fn(async (input: RequestInfo | URL) => {
        requestUrls.push(String(input));
        return jsonResponse(interfacePage);
      }),
    );

    renderPage();
    expect(await screen.findByText('PAY_ORDER')).toBeInTheDocument();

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
        return jsonResponse(interfacePage);
      }),
    );

    renderPage('/ingestion/interfaces?page=2&sortField=evil');
    expect(await screen.findByText('PAY_ORDER')).toBeInTheDocument();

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
    vi.stubGlobal('fetch', vi.fn(async () => jsonResponse(interfacePage)));

    const first = renderPage();
    expect(await screen.findByText('PAY_ORDER')).toBeInTheDocument();

    fireEvent.click(screen.getAllByRole('button', { name: '列设置' })[0]);
    expect(screen.getByRole('checkbox', { name: '编码' })).toBeDisabled();
    expect(screen.getByRole('checkbox', { name: '操作' })).toBeDisabled();

    fireEvent.click(screen.getByRole('checkbox', { name: '名称' }));
    await vi.waitFor(() => {
      expect(screen.queryAllByRole('columnheader', { name: '名称' })).toHaveLength(0);
    });
    expect(window.localStorage.getItem('fmp4-cols.interfaces')).toContain('name');

    // 重新挂载后偏好保持
    first.unmount();
    renderPage();
    expect(await screen.findByText('PAY_ORDER')).toBeInTheDocument();
    expect(screen.queryAllByRole('columnheader', { name: '名称' })).toHaveLength(0);

    // 恢复默认：清空隐藏集并移除持久化键
    fireEvent.click(screen.getAllByRole('button', { name: '列设置' })[0]);
    fireEvent.click(screen.getByRole('button', { name: '恢复默认' }));
    await vi.waitFor(() => {
      expect(screen.queryAllByRole('columnheader', { name: '名称' }).length).toBeGreaterThan(0);
    });
    expect(window.localStorage.getItem('fmp4-cols.interfaces')).toBeNull();
  }, 60000);

  it('空态两态之 no-data：无条件空引导新建（§8.6）', async () => {
    vi.stubGlobal('fetch', vi.fn(async () => jsonResponse({ total: 0, page: 1, pageSize: 20, list: [] })));

    renderPage();
    expect(await screen.findByText('暂无数据')).toBeInTheDocument();
    // 引导动作接「新建接口」入口（页头 extra 与空态引导同名，DOM 顺序页头在前，取 [1]）
    const createButtons = screen.getAllByRole('button', { name: '新建接口' });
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

    renderPage('/ingestion/interfaces?code=ZZZ');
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
