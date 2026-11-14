import type { ReactNode } from 'react';

import { useSession } from '@/app/session/session-context';

/**
 * 角色渲染守卫（P1-03-c 前端一侧：按角色隐藏按钮/区块）。
 *
 * 用法：
 * ```tsx
 * <RequireRole role="ROLE_ADMIN">
 *   <Button danger>仅管理员可见的操作</Button>
 * </RequireRole>
 * ```
 *
 * 注意：隐藏只是 UX；后端对应端点必须仍用 `@PreAuthorize` 等做服务端鉴权。
 */
export function RequireRole({ role, children }: { role: string; children: ReactNode }) {
  const { hasRole } = useSession();
  if (!hasRole(role)) {
    return null;
  }
  return <>{children}</>;
}
