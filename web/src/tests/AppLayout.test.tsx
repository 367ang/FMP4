import { render, screen, within } from '@testing-library/react';
import { MemoryRouter } from 'react-router-dom';
import { describe, expect, it, vi } from 'vitest';

import AppLayout from '@/app/layouts/AppLayout';
import { SessionContext } from '@/app/session/session-context';
import type { SessionContextValue } from '@/app/session/session-context';
import { ThemeProvider } from '@/app/theme/ThemeContext';

// 一级菜单 + P2 子菜单入口（二级，按父组是否展开分别断言）
const TOP_LABELS = ['首页', '基础管理', '数据引擎', '会计引擎', '账务处理', '查询报表', '任务中心'];
// /masterdata 路由下 masterdata-group 默认展开，其子项在 DOM 中
const MASTERDATA_SUB_LABELS = ['概览', '科目管理', '值集管理', '凭证表'];

function buildSession(overrides: Partial<SessionContextValue> = {}): SessionContextValue {
  return {
    user: { id: 1, username: 'admin', displayName: '管理员', roles: ['ROLE_ADMIN'] },
    ready: true,
    authenticated: true,
    hasRole: (role: string) => ['ROLE_ADMIN'].includes(role),
    login: vi.fn(),
    logout: vi.fn(),
    ...overrides,
  };
}

function renderWithSession(
  ui: React.ReactElement,
  session?: SessionContextValue,
  initialPath = '/masterdata',
) {
  return render(
    <MemoryRouter initialEntries={[initialPath]}>
      <ThemeProvider>
        <SessionContext.Provider value={session ?? buildSession()}>{ui}</SessionContext.Provider>
      </ThemeProvider>
    </MemoryRouter>,
  );
}

describe('全局布局 AppLayout', () => {
  it('侧边菜单包含一级模块与基础管理组子菜单（默认展开）', () => {
    renderWithSession(<AppLayout />);

    // 面包屑与菜单文案同名，断言限定在菜单容器内
    const menu = within(document.querySelector('.ant-menu') as HTMLElement);
    for (const label of TOP_LABELS) {
      expect(menu.getAllByText(label).length).toBeGreaterThan(0);
    }
    for (const label of MASTERDATA_SUB_LABELS) {
      expect(menu.getAllByText(label).length).toBeGreaterThan(0);
    }
  });

  it('子路由与菜单选中联动：/masterdata/subjects 选中「科目管理」', () => {
    renderWithSession(<AppLayout />, undefined, '/masterdata/subjects');

    const selected = document.querySelector('.ant-menu-item-selected');
    expect(selected).not.toBeNull();
    expect(selected?.textContent).toContain('科目管理');
  });

  it('会计引擎组：/rules/filter-groups 下「条件组」可见并选中', () => {
    renderWithSession(<AppLayout />, undefined, '/rules/filter-groups');

    const menu = within(document.querySelector('.ant-menu') as HTMLElement);
    expect(menu.getByText('条件组')).toBeInTheDocument();
    expect(menu.getByText('映射定义')).toBeInTheDocument();
    const selected = document.querySelector('.ant-menu-item-selected');
    expect(selected).not.toBeNull();
    expect(selected?.textContent).toContain('条件组');
  });

  it('模块首页与菜单选中联动：/masterdata 选中「概览」', () => {
    renderWithSession(<AppLayout />);

    const selected = document.querySelector('.ant-menu-item-selected');
    expect(selected).not.toBeNull();
    expect(selected?.textContent).toContain('概览');
  });

  it('面包屑展示菜单祖先链（设计规范 §13）', () => {
    renderWithSession(<AppLayout />, undefined, '/masterdata/subjects');

    const crumbs = document.querySelectorAll('.ant-breadcrumb-link');
    expect(crumbs.length).toBeGreaterThanOrEqual(3);
    expect(crumbs[0].textContent).toBe('首页');
    expect(crumbs[1].textContent).toBe('基础管理');
    expect(crumbs[2].textContent).toBe('科目管理');
  });

  it('顶栏提供三态主题切换入口（设计规范 §9）', () => {
    renderWithSession(<AppLayout />);

    expect(screen.getByRole('button', { name: '切换主题' })).toBeInTheDocument();
  });
});
