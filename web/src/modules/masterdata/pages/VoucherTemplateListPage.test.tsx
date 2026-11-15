import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { fireEvent, render, screen, waitFor } from '@testing-library/react';
import { MemoryRouter, Route, Routes } from 'react-router-dom';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

import VoucherTemplateListPage from './VoucherTemplateListPage';

// jsdom 未实现带伪元素参数的 getComputedStyle，而 rc-table 会用
// getComputedStyle(elt, '::-webkit-scrollbar') 探测滚动条宽度；此处忽略伪元素参数规避
const originalGetComputedStyle = window.getComputedStyle.bind(window);

function jsonResponse(body: unknown, status = 200): Response {
  return new Response(JSON.stringify(body), {
    status,
    headers: { 'Content-Type': 'application/json' },
  });
}

const voucherTemplatePage = {
  total: 1,
  page: 1,
  pageSize: 20,
  list: [
    {
      id: 1,
      code: 'PAY_VOUCHER',
      name: '付款凭证',
      description: '付款业务记账凭证',
      status: 'DRAFT',
      effectiveFrom: '2026-01-01',
      effectiveTo: null,
      rowVersion: 0,
      createdAt: '2026-11-14T00:30:01+08:00',
      updatedAt: '2026-11-14T00:30:01+08:00',
    },
  ],
};

const fieldsPayload = [
  {
    id: 10,
    templateId: 1,
    fieldCode: 'VALUE1',
    fieldName: '金额',
    fieldType: 'DECIMAL',
    required: true,
    length: null,
    precision: 2,
    summaryMethod: 'SUM',
    reversalFlag: true,
    displayOrder: 10,
    rowVersion: 0,
  },
];

function renderPage() {
  const queryClient = new QueryClient({
    defaultOptions: { queries: { retry: false } },
  });
  return render(
    <QueryClientProvider client={queryClient}>
      <MemoryRouter initialEntries={['/masterdata/voucher-templates']}>
        <Routes>
          <Route path="/masterdata/voucher-templates" element={<VoucherTemplateListPage />} />
        </Routes>
      </MemoryRouter>
    </QueryClientProvider>,
  );
}

describe('VoucherTemplateListPage 凭证表页', () => {
  beforeEach(() => {
    window.getComputedStyle = ((elt: Element) => originalGetComputedStyle(elt)) as typeof window.getComputedStyle;
  });

  afterEach(() => {
    window.getComputedStyle = originalGetComputedStyle;
    vi.unstubAllGlobals();
  });

  it('凭证表列表渲染：展示编码、名称与状态', async () => {
    vi.stubGlobal('fetch', vi.fn().mockResolvedValue(jsonResponse(voucherTemplatePage)));

    renderPage();

    expect(screen.getByRole('heading', { name: '凭证表定义' })).toBeInTheDocument();
    expect(await screen.findByText('PAY_VOUCHER')).toBeInTheDocument();
    expect(screen.getByText('付款凭证')).toBeInTheDocument();
    expect(screen.getByText('草稿')).toBeInTheDocument();
  });

  it('字段行维护交互：打开抽屉查看字段行并调用新增接口', async () => {
    const fetchMock = vi.fn(async (input: RequestInfo | URL, init?: RequestInit) => {
      const url = String(input);
      const method = (init?.method ?? 'GET').toUpperCase();
      if (url.includes('/api/v1/voucher-templates/1/fields') && method === 'GET') {
        return jsonResponse(fieldsPayload);
      }
      if (url.includes('/api/v1/voucher-templates/1/fields') && method === 'POST') {
        return jsonResponse({
          id: 11,
          templateId: 1,
          fieldCode: 'VALUE2',
          fieldName: '币种',
          fieldType: 'CHAR',
          required: false,
          length: 8,
          precision: null,
          summaryMethod: null,
          reversalFlag: false,
          displayOrder: 20,
          rowVersion: 0,
        });
      }
      if (url.includes('/api/v1/voucher-templates')) {
        return jsonResponse(voucherTemplatePage);
      }
      return jsonResponse({}, 404);
    });
    vi.stubGlobal('fetch', fetchMock);

    renderPage();

    // 先等待列表行渲染完成，再操作行内按钮
    expect(await screen.findByText('PAY_VOUCHER')).toBeInTheDocument();
    fireEvent.click(screen.getByRole('button', { name: '维护字段' }));
    // 抽屉内表格带横向滚动，rc-table 会渲染测量行导致同一单元格文本出现两次
    expect((await screen.findAllByText('金额')).length).toBeGreaterThanOrEqual(1);

    fireEvent.change(screen.getByLabelText('字段编码'), { target: { value: 'VALUE2' } });
    fireEvent.change(screen.getByLabelText('字段名称'), { target: { value: '币种' } });
    fireEvent.change(screen.getByLabelText('长度'), { target: { value: '8' } });
    fireEvent.click(screen.getByRole('button', { name: '添 加' }));

    await waitFor(() => {
      const postCalls = fetchMock.mock.calls.filter(
        ([input, init]) =>
          String(input).includes('/api/v1/voucher-templates/1/fields') &&
          (init?.method ?? 'GET').toUpperCase() === 'POST',
      );
      expect(postCalls.length).toBeGreaterThanOrEqual(1);
      const body = JSON.parse(String(postCalls[0][1]?.body)) as { fieldCode: string; fieldType: string };
      expect(body.fieldCode).toBe('VALUE2');
      expect(body.fieldType).toBe('CHAR');
    });
  }, 30000);

  it('字段行编辑抽屉内联校验：DECIMAL 未填精度时提示且不发请求', async () => {
    const fetchMock = vi.fn(async (input: RequestInfo | URL, init?: RequestInit) => {
      const url = String(input);
      const method = (init?.method ?? 'GET').toUpperCase();
      if (url.includes('/api/v1/voucher-templates/1/fields') && method === 'GET') {
        return jsonResponse(fieldsPayload);
      }
      if (url.includes('/api/v1/voucher-templates')) {
        return jsonResponse(voucherTemplatePage);
      }
      return jsonResponse({}, 404);
    });
    vi.stubGlobal('fetch', fetchMock);

    renderPage();

    expect(await screen.findByText('PAY_VOUCHER')).toBeInTheDocument();
    fireEvent.click(screen.getByRole('button', { name: '维护字段' }));
    expect((await screen.findAllByText('金额')).length).toBeGreaterThanOrEqual(1);

    fireEvent.change(screen.getByLabelText('字段编码'), { target: { value: 'VALUE2' } });
    fireEvent.change(screen.getByLabelText('字段名称'), { target: { value: '币种' } });

    // 值类型改为 DECIMAL，不填精度，提交应被内联校验拦截
    const typeSelect = (screen.getByLabelText('值类型') as HTMLElement).closest('.ant-select') as HTMLElement;
    fireEvent.mouseDown(typeSelect.querySelector('.ant-select-selector') as HTMLElement);
    fireEvent.click(await screen.findByText('金额（DECIMAL）'));
    // 等待选中生效（selector 显示所选值），再提交，避免 rules 联动竞态
    await waitFor(() => {
      expect(typeSelect.querySelector('.ant-select-selection-item')?.textContent).toBe('金额（DECIMAL）');
    });
    fireEvent.click(screen.getByRole('button', { name: '添 加' }));

    expect(await screen.findByText('DECIMAL 类型须配置精度')).toBeInTheDocument();
    const postCalls = fetchMock.mock.calls.filter(
      ([input, init]) =>
        String(input).includes('/api/v1/voucher-templates/1/fields') &&
        (init?.method ?? 'GET').toUpperCase() === 'POST',
    );
    expect(postCalls).toHaveLength(0);
  }, 30000);

  it('头编辑保存失败时 ErrorAlert 展示完整错误（code/details.errors/traceId）', async () => {
    const fetchMock = vi.fn(async (input: RequestInfo | URL, init?: RequestInit) => {
      const url = String(input);
      const method = (init?.method ?? 'GET').toUpperCase();
      if (url.includes('/api/v1/voucher-templates') && method === 'GET') {
        return jsonResponse(voucherTemplatePage);
      }
      if (url.includes('/api/v1/voucher-templates/1') && method === 'PUT') {
        return jsonResponse(
          {
            code: 'MD_VOUCHER_TEMPLATE_INVALID_PERIOD',
            message: '凭证表校验失败',
            traceId: 'trace-voucher-002',
            details: {
              errors: [{ fieldCode: 'effectiveFrom', message: '有效期须满足 effectiveFrom <= effectiveTo' }],
            },
          },
          400,
        );
      }
      return jsonResponse({}, 404);
    });
    vi.stubGlobal('fetch', fetchMock);

    renderPage();

    expect(await screen.findByText('PAY_VOUCHER')).toBeInTheDocument();
    fireEvent.click(screen.getByRole('button', { name: /编\s*辑/ }));
    fireEvent.change(screen.getByLabelText('凭证表名称'), { target: { value: '付款凭证（改）' } });
    fireEvent.click(screen.getByRole('button', { name: 'OK' }));

    expect(await screen.findByText('凭证表保存失败')).toBeInTheDocument();
    expect(screen.getByText('MD_VOUCHER_TEMPLATE_INVALID_PERIOD')).toBeInTheDocument();
    expect(screen.getByText('effectiveFrom：有效期须满足 effectiveFrom <= effectiveTo')).toBeInTheDocument();
    expect(screen.getByText('trace-voucher-002')).toBeInTheDocument();
  }, 15000);

  it('字段行保存失败时 ErrorAlert 展示完整错误（code/details.errors/traceId）', async () => {
    const fetchMock = vi.fn(async (input: RequestInfo | URL, init?: RequestInit) => {
      const url = String(input);
      const method = (init?.method ?? 'GET').toUpperCase();
      if (url.includes('/api/v1/voucher-templates/1/fields') && method === 'GET') {
        return jsonResponse(fieldsPayload);
      }
      if (url.includes('/api/v1/voucher-templates/1/fields') && method === 'POST') {
        return jsonResponse(
          {
            code: 'MD_VOUCHER_TEMPLATE_FIELD_INVALID',
            message: '字段行校验失败',
            traceId: 'trace-voucher-001',
            details: {
              errors: [{ fieldCode: 'VALUE2', message: '字段编码已存在' }],
            },
          },
          422,
        );
      }
      if (url.includes('/api/v1/voucher-templates')) {
        return jsonResponse(voucherTemplatePage);
      }
      return jsonResponse({}, 404);
    });
    vi.stubGlobal('fetch', fetchMock);

    renderPage();

    expect(await screen.findByText('PAY_VOUCHER')).toBeInTheDocument();
    fireEvent.click(screen.getByRole('button', { name: '维护字段' }));
    expect((await screen.findAllByText('金额')).length).toBeGreaterThanOrEqual(1);

    fireEvent.change(screen.getByLabelText('字段编码'), { target: { value: 'VALUE2' } });
    fireEvent.change(screen.getByLabelText('字段名称'), { target: { value: '币种' } });
    fireEvent.change(screen.getByLabelText('长度'), { target: { value: '8' } });
    fireEvent.click(screen.getByRole('button', { name: '添 加' }));

    expect(await screen.findByText('字段行保存失败')).toBeInTheDocument();
    expect(screen.getByText('MD_VOUCHER_TEMPLATE_FIELD_INVALID')).toBeInTheDocument();
    expect(screen.getByText('VALUE2：字段编码已存在')).toBeInTheDocument();
    expect(screen.getByText('trace-voucher-001')).toBeInTheDocument();
  }, 30000);

  it('头编辑弹窗有效期：编辑回显生效区间并随提交携带', async () => {
    const fetchMock = vi.fn(async (input: RequestInfo | URL, init?: RequestInit) => {
      const url = String(input);
      const method = (init?.method ?? 'GET').toUpperCase();
      if (url.includes('/api/v1/voucher-templates') && method === 'GET') {
        return jsonResponse(voucherTemplatePage);
      }
      if (url.includes('/api/v1/voucher-templates/1') && method === 'PUT') {
        return jsonResponse({
          id: 1,
          code: 'PAY_VOUCHER',
          name: '付款凭证（改）',
          status: 'DRAFT',
          effectiveFrom: '2026-01-01',
          effectiveTo: null,
          rowVersion: 1,
        });
      }
      return jsonResponse({}, 404);
    });
    vi.stubGlobal('fetch', fetchMock);

    renderPage();

    expect(await screen.findByText('PAY_VOUCHER')).toBeInTheDocument();
    fireEvent.click(screen.getByRole('button', { name: /编\s*辑/ }));

    // 编辑回显生效区间（effectiveFrom 已回填）
    const start = screen.getByPlaceholderText('Start date') as HTMLInputElement;
    expect(start.value).toBe('2026-01-01');

    fireEvent.change(screen.getByLabelText('凭证表名称'), { target: { value: '付款凭证（改）' } });
    fireEvent.click(screen.getByRole('button', { name: 'OK' }));

    await waitFor(() => {
      const putCalls = fetchMock.mock.calls.filter(
        ([input, init]) =>
          String(input).includes('/api/v1/voucher-templates/1') &&
          (init?.method ?? 'GET').toUpperCase() === 'PUT',
      );
      expect(putCalls.length).toBeGreaterThanOrEqual(1);
      const body = JSON.parse(String(putCalls[0][1]?.body)) as {
        effectiveFrom: string;
        effectiveTo?: string;
      };
      expect(body.effectiveFrom).toBe('2026-01-01');
      expect(body.effectiveTo).toBeUndefined();
    });
  }, 15000);

  it('头编辑弹窗有效期：未选择生效日期提交被就地拦截', async () => {
    const fetchMock = vi.fn(async (input: RequestInfo | URL, init?: RequestInit) => {
      const url = String(input);
      const method = (init?.method ?? 'GET').toUpperCase();
      if (url.includes('/api/v1/voucher-templates') && method === 'GET') {
        return jsonResponse(voucherTemplatePage);
      }
      return jsonResponse({}, 404);
    });
    vi.stubGlobal('fetch', fetchMock);

    renderPage();

    expect(await screen.findByText('PAY_VOUCHER')).toBeInTheDocument();
    fireEvent.click(screen.getByRole('button', { name: '新建凭证表' }));

    fireEvent.change(screen.getByLabelText('凭证表编码'), { target: { value: 'NEW_VOUCHER' } });
    fireEvent.change(screen.getByLabelText('凭证表名称'), { target: { value: '新建凭证' } });
    fireEvent.click(screen.getByRole('button', { name: 'OK' }));

    expect(await screen.findByText('请选择生效日期')).toBeInTheDocument();
    const postCalls = fetchMock.mock.calls.filter(
      ([input, init]) =>
        String(input).includes('/api/v1/voucher-templates') &&
        (init?.method ?? 'GET').toUpperCase() === 'POST',
    );
    expect(postCalls).toHaveLength(0);
  }, 15000);
});
