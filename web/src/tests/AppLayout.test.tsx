import { render, screen } from '@testing-library/react';
import { MemoryRouter } from 'react-router-dom';
import { describe, expect, it, vi } from 'vitest';

import AppLayout from '@/app/layouts/AppLayout';
import { SessionContext } from '@/app/session/session-context';
import type { SessionContextValue } from '@/app/session/session-context';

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
      <SessionContext.Provider value={session ?? buildSession()}>{ui}</SessionContext.Provider>
    </MemoryRouter>,
  );
}

describe('全局布局 AppLayout', () => {
  it('侧边菜单包含一级模块与基础管理组子菜单（默认展开）', () => {
    renderWithSession(<AppLayout />);

    for (const label of TOP_LABELS) {
      expect(screen.getByText(label)).toBeInTheDocument();
    }
    for (const label of MASTERDATA_SUB_LABELS) {
      expect(screen.getByText(label)).toBeInTheDocument();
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

    expect(screen.getByText('条件组')).toBeInTheDocument();
    expect(screen.getByText('映射定义')).toBeInTheDocument();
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
});
