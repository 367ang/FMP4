import { Spin } from 'antd';
import type { ReactNode } from 'react';
import { Navigate, useLocation } from 'react-router-dom';

import { useSession } from '@/app/session/session-context';

/**
 * 路由守卫（P1-03-b/c 前端一侧）。
 *
 * 未认证访问受保护路由时跳转 `/login`，并把当前完整路径（pathname + search）
 * 作为 {@code state.from} 传递；登录成功后由 LoginPage 恢复原目标路由。
 *
 * 注意：本守卫只是 UX 层；真正的权限判定在后端 API（P1-03-c 双重校验）。
 */
export function RequireAuth({ children }: { children: ReactNode }) {
  const { ready, authenticated } = useSession();
  const location = useLocation();

  if (!ready) {
    return (
      <div
        style={{
          minHeight: '100vh',
          display: 'flex',
          alignItems: 'center',
          justifyContent: 'center',
        }}
      >
        <Spin size="large" tip="正在恢复会话…" />
      </div>
    );
  }

  if (!authenticated) {
    const from = location.pathname + location.search;
    return <Navigate to="/login" replace state={{ from }} />;
  }

  return <>{children}</>;
}
