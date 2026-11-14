import { createContext, useContext } from 'react';

import type { LoginUser } from '@/api/auth';

export interface SessionContextValue {
  /** 当前登录用户；未登录为 null。 */
  user: LoginUser | null;
  /** 首次进入应用时的会话探测是否完成。 */
  ready: boolean;
  /** 是否已认证（ready 且 user 非空）。 */
  authenticated: boolean;
  /** 是否拥有某角色（后端角色编码，如 'ROLE_ADMIN'）。 */
  hasRole: (role: string) => boolean;
  login: (username: string, password: string) => Promise<LoginUser>;
  logout: () => Promise<void>;
}

export const SessionContext = createContext<SessionContextValue | null>(null);

export function useSession(): SessionContextValue {
  const ctx = useContext(SessionContext);
  if (!ctx) {
    throw new Error('useSession 必须在 <SessionProvider> 内使用');
  }
  return ctx;
}
