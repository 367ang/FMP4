import { fireEvent, render, screen, within } from '@testing-library/react';
import { MemoryRouter } from 'react-router-dom';
import { describe, expect, it, vi } from 'vitest';

import AppLayout from '@/app/layouts/AppLayout';
import { SessionContext } from '@/app/session/session-context';
import type { SessionContextValue } from '@/app/session/session-context';
import { ThemeProvider } from '@/app/theme/ThemeContext';

// 一级菜单 + P2 子菜单入口（二级，按父组是否展开分别断言）
const TOP_LABELS = ['首页', '账务处理', '查询报表', '数据引擎', '会计引擎', '任务中心', '基础管理'];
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

  it('侧边菜单一级分组按指定顺序展示', () => {
    renderWithSession(<AppLayout />);

    const groupTitles = Array.from(
      document.querySelectorAll('.fmp4-nav .ant-menu-submenu-title'),
    ).map((el) => el.textContent);
    expect(groupTitles).toEqual([
      '账务处理',
      '查询报表',
      '数据引擎',
      '会计引擎',
      '任务中心',
      '基础管理',
    ]);
  });

  it('侧边菜单分组与菜单项展示图标', () => {
    renderWithSession(<AppLayout />);

    expect(document.querySelectorAll('.fmp4-nav .ant-menu-submenu-title .ant-menu-item-icon')).toHaveLength(6);
    expect(document.querySelectorAll('.fmp4-nav .ant-menu-item .ant-menu-item-icon')).toHaveLength(5);
  });

  it('点击一级分组可折叠或展开其二级菜单', () => {
    renderWithSession(<AppLayout />, undefined, '/');
    const menu = document.querySelector('.ant-menu') as HTMLElement;

    expect(document.querySelectorAll('.fmp4-nav .ant-menu-submenu-open')).toHaveLength(0);
    expect(within(menu).queryByText('手工凭证')).not.toBeInTheDocument();

    fireEvent.click(within(menu).getByText('账务处理'));
    expect(document.querySelectorAll('.fmp4-nav .ant-menu-submenu-open')).toHaveLength(1);
    expect(within(menu).getByText('手工凭证')).toBeInTheDocument();

    fireEvent.click(within(menu).getByText('账务处理'));
    expect(document.querySelectorAll('.fmp4-nav .ant-menu-submenu-open')).toHaveLength(0);
  });

  it('当前路由所在的一级分组默认展开', () => {
    renderWithSession(<AppLayout />, undefined, '/masterdata/subjects');

    const openSubmenu = document.querySelector('.fmp4-nav .ant-menu-submenu-open');
    expect(openSubmenu?.querySelector('.ant-menu-submenu-title')?.textContent).toBe('基础管理');
  });

  it('侧栏可收起并恢复展开', () => {
    renderWithSession(<AppLayout />);

    fireEvent.click(screen.getByRole('button', { name: '收起侧边栏' }));
    expect(document.querySelector('.fmp4-sider')).toHaveClass('ant-layout-sider-collapsed');
    expect(screen.getByRole('button', { name: '展开侧边栏' })).toBeInTheDocument();

    fireEvent.click(screen.getByRole('button', { name: '展开侧边栏' }));
    expect(document.querySelector('.fmp4-sider')).not.toHaveClass('ant-layout-sider-collapsed');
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
