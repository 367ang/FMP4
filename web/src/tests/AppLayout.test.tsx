import { render, screen } from '@testing-library/react';
import { MemoryRouter } from 'react-router-dom';
import { describe, expect, it, vi } from 'vitest';

import AppLayout from '@/app/layouts/AppLayout';
import { SessionContext } from '@/app/session/session-context';
import type { SessionContextValue } from '@/app/session/session-context';

const MENU_LABELS = ['首页', '基础管理', '数据引擎', '会计引擎', '账务处理', '查询报表', '任务中心'];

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

function renderWithSession(ui: React.ReactElement, session?: SessionContextValue) {
  return render(
    <MemoryRouter initialEntries={['/masterdata']}>
      <SessionContext.Provider value={session ?? buildSession()}>{ui}</SessionContext.Provider>
    </MemoryRouter>,
  );
}

describe('全局布局 AppLayout', () => {
  it('侧边菜单包含首页与六个模块入口，路由与菜单选中联动', () => {
    renderWithSession(<AppLayout />);

    for (const label of MENU_LABELS) {
      expect(screen.getByText(label)).toBeInTheDocument();
    }

    // 当前路由 /masterdata 对应的「基础管理」菜单项应处于选中态
    const selected = document.querySelector('.ant-menu-item-selected');
    expect(selected).not.toBeNull();
    expect(selected?.textContent).toContain('基础管理');
  });
});
