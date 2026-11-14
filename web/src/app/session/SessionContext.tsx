import { createContext, useCallback, useContext, useEffect, useMemo, useState } from 'react';
import type { ReactNode } from 'react';

import { fetchCurrentUser, login as apiLogin, logout as apiLogout } from '@/api/auth';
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

/**
 * 会话上下文（P1-03-b）。
 *
 * 应用启动时探测一次 `/api/v1/auth/me`：后端会话存 Redis（HttpOnly Cookie），
 * 页面刷新后可无缝恢复；不持有任何凭据。
 */
export function SessionProvider({ children }: { children: ReactNode }) {
  const [user, setUser] = useState<LoginUser | null>(null);
  const [ready, setReady] = useState(false);

  useEffect(() => {
    let cancelled = false;
    fetchCurrentUser()
      .then((u) => {
        if (!cancelled) {
          setUser(u);
        }
      })
      .catch(() => {
        // 网络异常按未认证处理，避免阻塞页面
        if (!cancelled) {
          setUser(null);
        }
      })
      .finally(() => {
        if (!cancelled) {
          setReady(true);
        }
      });
    return () => {
      cancelled = true;
    };
  }, []);

  const login = useCallback(async (username: string, password: string) => {
    const u = await apiLogin(username, password);
    setUser(u);
    return u;
  }, []);

  const logout = useCallback(async () => {
    try {
      await apiLogout();
    } finally {
      setUser(null);
    }
  }, []);

  const hasRole = useCallback((role: string) => (user?.roles ?? []).includes(role), [user]);

  const value = useMemo<SessionContextValue>(
    () => ({
      user,
      ready,
      authenticated: ready && user !== null,
      hasRole,
      login,
      logout,
    }),
    [user, ready, hasRole, login, logout],
  );

  return <SessionContext.Provider value={value}>{children}</SessionContext.Provider>;
}

export function useSession(): SessionContextValue {
  const ctx = useContext(SessionContext);
  if (!ctx) {
    throw new Error('useSession 必须在 <SessionProvider> 内使用');
  }
  return ctx;
}
