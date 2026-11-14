import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { render, screen, waitFor } from '@testing-library/react';
import { MemoryRouter } from 'react-router-dom';
import { beforeEach, describe, expect, it, vi } from 'vitest';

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

function renderPage() {
  return render(
    <QueryClientProvider client={new QueryClient()}>
      <MemoryRouter initialEntries={['/rules/filter-groups']}>
        <FilterGroupListPage />
      </MemoryRouter>
    </QueryClientProvider>,
  );
}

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
    expect(screen.getByRole('button', { name: /新建条件组/ })).toBeInTheDocument();
    // 查询按钮在加载中带 "loading" 前缀，用正则匹配
    expect(screen.getByRole('button', { name: /查\s*询/ })).toBeInTheDocument();

    await waitFor(() => {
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
});
