import { render, screen } from '@testing-library/react';
import { MemoryRouter, Route, Routes } from 'react-router-dom';
import { describe, expect, it } from 'vitest';

const MODULES: Array<{
  path: string;
  title: string;
  load: () => Promise<{ default: React.ComponentType }>;
}> = [
  { path: '/masterdata', title: '基础管理', load: () => import('@/modules/masterdata/pages/MasterdataPage') },
  { path: '/ingestion', title: '数据引擎', load: () => import('@/modules/ingestion/pages/IngestionPage') },
  { path: '/rules', title: '会计引擎', load: () => import('@/modules/rules/pages/RulesPage') },
  { path: '/accounting', title: '账务处理', load: () => import('@/modules/accounting/pages/AccountingPage') },
  { path: '/reports', title: '查询报表', load: () => import('@/modules/reports/pages/ReportsPage') },
  { path: '/jobs', title: '任务中心', load: () => import('@/modules/jobs/pages/JobsPage') },
];

describe('路由懒加载壳：六个模块占位页', () => {
  it.each(MODULES)('%s 路由可渲染「%s + 建设中」', async ({ path, title, load }) => {
    const { default: Page } = await load();

    render(
      <MemoryRouter initialEntries={[path]}>
        <Routes>
          <Route path={path} element={<Page />} />
        </Routes>
      </MemoryRouter>,
    );

    expect(screen.getByRole('heading', { name: title })).toBeInTheDocument();
    expect(screen.getByText('建设中')).toBeInTheDocument();
  });
});
