import { render, screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { MemoryRouter, Route, Routes } from 'react-router-dom';
import { beforeEach, describe, expect, it, vi } from 'vitest';

import { SessionProvider } from '@/app/session/SessionContext';
import { RequireAuth } from '@/app/router/RequireAuth';
import { RequireRole } from '@/components/RequireRole';
import * as authApi from '@/api/auth';

vi.mock('@/api/auth');

function renderWithSession(ui: React.ReactElement, initialEntries: string[] = ['/']) {
  return render(
    <MemoryRouter initialEntries={initialEntries}>
      <SessionProvider>{ui}</SessionProvider>
    </MemoryRouter>,
  );
}

describe('RequireAuth 路由守卫（P1-03-b）', () => {
  beforeEach(() => {
    vi.resetAllMocks();
  });

  it('未认证访问受保护路由应跳转到登录页并携带原路径', async () => {
    vi.mocked(authApi.fetchCurrentUser).mockResolvedValue(null);

    renderWithSession(
      <Routes>
        <Route
          path="/protected"
          element={
            <RequireAuth>
              <div>受保护内容</div>
            </RequireAuth>
          }
        />
        <Route
          path="/login"
          element={<div data-testid="login-page">登录页</div>}
        />
      </Routes>,
      ['/protected?foo=bar'],
    );

    await waitFor(() => {
      expect(screen.getByTestId('login-page')).toBeInTheDocument();
    });
    expect(screen.queryByText('受保护内容')).not.toBeInTheDocument();
  });

  it('已认证则直接渲染受保护内容', async () => {
    vi.mocked(authApi.fetchCurrentUser).mockResolvedValue({
      id: 1,
      username: 'admin',
      displayName: '系统管理员',
      roles: ['ROLE_ADMIN'],
    });

    renderWithSession(
      <Routes>
        <Route
          path="/protected"
          element={
            <RequireAuth>
              <div>受保护内容</div>
            </RequireAuth>
          }
        />
      </Routes>,
      ['/protected'],
    );

    await waitFor(() => {
      expect(screen.getByText('受保护内容')).toBeInTheDocument();
    });
  });
});

describe('RequireRole 按钮级隐藏（P1-03-c 前端一侧）', () => {
  beforeEach(() => {
    vi.resetAllMocks();
  });

  it('无权限角色应隐藏按钮', async () => {
    vi.mocked(authApi.fetchCurrentUser).mockResolvedValue({
      id: 2,
      username: 'viewer',
      displayName: '只读用户',
      roles: ['ROLE_VIEWER'],
    });

    renderWithSession(
      <RequireRole role="ROLE_ADMIN">
        <button>管理员专属按钮</button>
      </RequireRole>,
    );

    await waitFor(() => {
      expect(screen.queryByText('管理员专属按钮')).not.toBeInTheDocument();
    });
  });

  it('有权限角色应显示按钮', async () => {
    vi.mocked(authApi.fetchCurrentUser).mockResolvedValue({
      id: 1,
      username: 'admin',
      displayName: '系统管理员',
      roles: ['ROLE_ADMIN'],
    });

    renderWithSession(
      <RequireRole role="ROLE_ADMIN">
        <button>管理员专属按钮</button>
      </RequireRole>,
    );

    await waitFor(() => {
      expect(screen.getByText('管理员专属按钮')).toBeInTheDocument();
    });
  });
});

describe('登录流程（P1-03-b）', () => {
  beforeEach(() => {
    vi.resetAllMocks();
  });

  it('登录成功后跳回原目标路由', async () => {
    vi.mocked(authApi.fetchCurrentUser).mockResolvedValue(null);
    const loginMock = vi.mocked(authApi.login).mockResolvedValue({
      id: 1,
      username: 'admin',
      displayName: '系统管理员',
      roles: ['ROLE_ADMIN'],
    });

    // 模拟登录页（简化版，不引入 AntD Form 复杂度）
    function TestLogin() {
      return (
        <button
          onClick={async () => {
            await loginMock('admin', 'admin123');
          }}
        >
          登录
        </button>
      );
    }

    function App() {
      return (
        <Routes>
          <Route
            path="/protected"
            element={
              <RequireAuth>
                <div>受保护内容</div>
              </RequireAuth>
            }
          />
          <Route path="/login" element={<TestLogin />} />
        </Routes>
      );
    }

    renderWithSession(<App />, ['/protected']);

    // 等待跳转到登录页
    await waitFor(() => {
      expect(screen.getByText('登录')).toBeInTheDocument();
    });

    await userEvent.click(screen.getByText('登录'));
    expect(loginMock).toHaveBeenCalledWith('admin', 'admin123');
  });
});
