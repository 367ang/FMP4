import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { fireEvent, render, screen, waitFor } from '@testing-library/react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

import SamplePreviewDrawer from './SamplePreviewDrawer';

function jsonResponse(body: unknown, status = 200): Response {
  return new Response(JSON.stringify(body), {
    status,
    headers: { 'Content-Type': 'application/json' },
  });
}

function renderDrawer(overrides: { configType?: 'filter_group' | 'mapping_def'; configId?: number } = {}) {
  const queryClient = new QueryClient({
    defaultOptions: { queries: { retry: false }, mutations: { retry: false } },
  });
  return render(
    <QueryClientProvider client={queryClient}>
      <SamplePreviewDrawer
        configType={overrides.configType ?? 'filter_group'}
        configId={overrides.configId ?? 1}
        configLabel="测试配置"
        open
        onClose={() => {}}
      />
    </QueryClientProvider>,
  );
}

describe('SamplePreviewDrawer 样本预览抽屉', () => {
  beforeEach(() => {
    vi.unstubAllGlobals();
  });

  afterEach(() => {
    vi.unstubAllGlobals();
  });

  it('条件组预览：输入样本字段值，调用 /preview 并展示命中结果与逐条件明细', async () => {
    const fetchMock = vi.fn(async (input: RequestInfo | URL, init?: RequestInit) => {
      const url = String(input);
      const method = (init?.method ?? 'GET').toUpperCase();
      if (url.includes('/api/v1/filter-fields') && method === 'GET') {
        return jsonResponse([
          { id: 1, fieldName: 'amount', fieldType: 'DECIMAL', description: '金额（本位币）' },
        ]);
      }
      if (url.includes('/api/v1/releases/preview') && method === 'POST') {
        return jsonResponse({
          matched: true,
          path: 'condition[field=amount][GE] 命中',
          details: [
            { path: 'condition[field=amount][GE] 命中', fieldName: 'amount', operator: 'GE', value: '100.00', hit: true },
          ],
          targetFields: null,
          errors: null,
        });
      }
      return jsonResponse({}, 404);
    });
    vi.stubGlobal('fetch', fetchMock);

    renderDrawer();

    expect(await screen.findByText(/样本预览/)).toBeInTheDocument();

    // 等字段加载完成（标签为 fieldName + 括号内的类型/描述）
    const amountInput = await screen.findByLabelText(/amount/);
    fireEvent.change(amountInput, { target: { value: '150.00' } });
    fireEvent.click(screen.getByRole('button', { name: /执行预览/ }));

    expect(await screen.findByText('样本命中')).toBeInTheDocument();
    expect(screen.getAllByText('condition[field=amount][GE] 命中').length).toBeGreaterThan(0);
    expect(screen.getAllByText('命中').length).toBeGreaterThan(0);

    await waitFor(() => {
      const postCalls = fetchMock.mock.calls.filter(
        ([input, init]) =>
          String(input).includes('/api/v1/releases/preview') && (init?.method ?? 'GET').toUpperCase() === 'POST',
      );
      expect(postCalls).toHaveLength(1);
      const body = JSON.parse(String(postCalls[0][1]?.body)) as { sample: Record<string, string> };
      expect(body.sample).toEqual({ amount: '150.00' });
    });
  });

  it('映射预览：按映射行来源字段生成输入，展示目标字段计算值与值集未匹配错误', async () => {
    const fetchMock = vi.fn(async (input: RequestInfo | URL, init?: RequestInit) => {
      const url = String(input);
      const method = (init?.method ?? 'GET').toUpperCase();
      if (url.includes('/api/v1/mappings/1/items') && method === 'GET') {
        return jsonResponse([
          { id: 10, targetField: 'subject_code', valueMethod: 'SOURCE', sourceField: 'biz_no' },
          { id: 11, targetField: 'direction', valueMethod: 'VALUESET', valueSetId: 7 },
        ]);
      }
      if (url.includes('/api/v1/releases/preview') && method === 'POST') {
        return jsonResponse({
          matched: null,
          path: null,
          details: null,
          targetFields: { subject_code: 'PO-2026-001', direction: null },
          errors: [
            { targetField: 'direction', rule: 'VALUE_SET_ITEM_NOT_MATCHED', message: '值集未匹配 item_code：XX（valueSetId=7）' },
          ],
        });
      }
      return jsonResponse({}, 404);
    });
    vi.stubGlobal('fetch', fetchMock);

    renderDrawer({ configType: 'mapping_def', configId: 1 });

    // VALUESET 行无 sourceField 时用 targetField 生成输入
    expect(await screen.findByLabelText('biz_no')).toBeInTheDocument();
    expect(screen.getByLabelText('direction')).toBeInTheDocument();

    fireEvent.change(screen.getByLabelText('biz_no'), { target: { value: 'PO-2026-001' } });
    fireEvent.change(screen.getByLabelText('direction'), { target: { value: 'XX' } });
    fireEvent.click(screen.getByRole('button', { name: /执行预览/ }));

    expect(await screen.findByText('PO-2026-001')).toBeInTheDocument();
    expect(screen.getByText(/值集未匹配 item_code：XX/)).toBeInTheDocument();
    expect(screen.getByText('—')).toBeInTheDocument();

    await waitFor(() => {
      const postCalls = fetchMock.mock.calls.filter(
        ([input, init]) =>
          String(input).includes('/api/v1/releases/preview') && (init?.method ?? 'GET').toUpperCase() === 'POST',
      );
      expect(postCalls).toHaveLength(1);
      const body = JSON.parse(String(postCalls[0][1]?.body)) as { sample: Record<string, string> };
      expect(body.sample).toEqual({ biz_no: 'PO-2026-001', direction: 'XX' });
    });
  });
});
