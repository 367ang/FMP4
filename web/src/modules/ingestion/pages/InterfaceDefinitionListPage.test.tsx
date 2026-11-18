import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import { MemoryRouter, Route, Routes } from 'react-router-dom';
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

function renderPage() {
  const queryClient = new QueryClient({
    defaultOptions: { queries: { retry: false } },
  });
  return render(
    <QueryClientProvider client={queryClient}>
      <MemoryRouter initialEntries={['/ingestion/interfaces']}>
        <Routes>
          <Route path="/ingestion/interfaces" element={<InterfaceDefinitionListPage />} />
        </Routes>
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
  }, 15000);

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
  }, 15000);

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
  }, 30000);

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
  }, 15000);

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
  }, 30000);
});
