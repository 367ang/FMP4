import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { fireEvent, render, screen, waitFor } from '@testing-library/react';
import { MemoryRouter, Route, Routes } from 'react-router-dom';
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

function renderPage() {
  const queryClient = new QueryClient({
    defaultOptions: { queries: { retry: false } },
  });
  return render(
    <QueryClientProvider client={queryClient}>
      <MemoryRouter initialEntries={['/rules/mappings']}>
        <Routes>
          <Route path="/rules/mappings" element={<MappingDefListPage />} />
        </Routes>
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
  }, 15000);
});
