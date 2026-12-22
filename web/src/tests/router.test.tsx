import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { render, screen } from '@testing-library/react';
import { MemoryRouter, Route, Routes, RouterProvider } from 'react-router-dom';
import { beforeEach, describe, expect, it, vi } from 'vitest';

import { httpClient } from '@/api/client';
import { router } from '@/app/router';
import { SessionContext } from '@/app/session/session-context';
import type { SessionContextValue } from '@/app/session/session-context';
import { ThemeProvider } from '@/app/theme/ThemeContext';

vi.mock('@/api/client', async (importOriginal) => {
  const actual = await importOriginal<typeof import('@/api/client')>();
  return {
    ...actual,
    httpClient: {
      get: vi.fn(),
      post: vi.fn(),
      put: vi.fn(),
      delete: vi.fn(),
      upload: vi.fn(),
    },
  };
});

const mockedGet = httpClient.get as unknown as ReturnType<typeof vi.fn>;

const MODULES: Array<{
  path: string;
  title: string;
  load: () => Promise<{ default: React.ComponentType }>;
}> = [
  { path: '/masterdata', title: '基础管理', load: () => import('@/modules/masterdata/pages/MasterdataPage') },
  { path: '/ingestion', title: '数据引擎', load: () => import('@/modules/ingestion/pages/IngestionPage') },
  { path: '/rules', title: '会计引擎', load: () => import('@/modules/rules/pages/RulesPage') },
  { path: '/accounting', title: '账务处理', load: () => import('@/modules/accounting/pages/AccountingPage') },
];

function buildSession(): SessionContextValue {
  return {
    user: { id: 1, username: 'admin', displayName: '管理员', roles: ['ROLE_ADMIN'] },
    ready: true,
    authenticated: true,
    hasRole: (role: string) => ['ROLE_ADMIN'].includes(role),
    login: vi.fn(),
    logout: vi.fn(),
  };
}

describe('路由懒加载壳：模块概览页', () => {
  beforeEach(() => {
    mockedGet.mockReset();
    mockedGet.mockImplementation((path: string) => {
      if (path === '/api/v1/subjects/tree') return Promise.resolve([]);
      return Promise.resolve({ total: 0, page: 1, pageSize: 1, list: [] });
    });
  });

  it.each(MODULES)('%s 路由可渲染「%s」概览页', async ({ path, title, load }) => {
    const { default: Page } = await load();
    const queryClient = new QueryClient({ defaultOptions: { queries: { retry: false } } });

    render(
      <QueryClientProvider client={queryClient}>
        <MemoryRouter initialEntries={[path]}>
          <Routes>
            <Route path={path} element={<Page />} />
          </Routes>
        </MemoryRouter>
      </QueryClientProvider>,
    );

    expect(await screen.findByRole('heading', { name: title })).toBeInTheDocument();
    expect(screen.queryByText('建设中')).not.toBeInTheDocument();
  });
});

describe('任务中心路由（P5-10）', () => {
  beforeEach(() => {
    mockedGet.mockReset();
    mockedGet.mockImplementation((path: string) => {
      if (path === '/api/v1/scheduled-jobs') {
        return Promise.resolve({ total: 0, page: 1, pageSize: 20, list: [] });
      }
      return Promise.reject(new Error(`未预期的请求 ${path}`));
    });
  });

  it('/jobs 重定向到 /jobs/scheduled-jobs 并渲染计划任务页', async () => {
    // router 实例在模块加载时创建，pushState 后需补发 popstate 让其重读 window.location
    window.history.pushState({}, '', '/jobs');
    window.dispatchEvent(new PopStateEvent('popstate'));
    const queryClient = new QueryClient({ defaultOptions: { queries: { retry: false } } });
    render(
      <QueryClientProvider client={queryClient}>
        <ThemeProvider>
          <SessionContext.Provider value={buildSession()}>
            <RouterProvider router={router} />
          </SessionContext.Provider>
        </ThemeProvider>
      </QueryClientProvider>,
    );
    expect(await screen.findByRole('heading', { name: '计划任务' })).toBeInTheDocument();
    expect(window.location.pathname).toBe('/jobs/scheduled-jobs');
  });
});
