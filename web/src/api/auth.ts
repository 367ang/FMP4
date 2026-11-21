/**
 * 后端会话与认证 API 客户端。
 *
 * 约定：
 * - 后端在同源部署，经 `credentials: 'include'` 携带 HttpOnly 会话 Cookie。
 * - login/logout 为写请求，统一携带 `X-XSRF-TOKEN` 头（后端登录/登出 CSRF 豁免已退役，
 *   cookie + header 机制见 `./csrf.ts`）。
 * - 金额、traceId 等红线字段不在此处出现（登录/会话接口不涉及）。
 */
import { withCsrfHeaders } from './csrf';

export interface LoginUser {
  id: number;
  username: string;
  displayName: string | null;
  roles: string[];
}

export interface ErrorResponse {
  code: string;
  message: string;
  details: Record<string, unknown> | null;
  traceId: string;
}

async function parseError(resp: Response): Promise<never> {
  let body: ErrorResponse | null = null;
  try {
    body = (await resp.json()) as ErrorResponse;
  } catch {
    // ignore
  }
  const err = new Error(body?.message ?? `HTTP ${resp.status}`) as Error & {
    status: number;
    code?: string;
  };
  err.status = resp.status;
  err.code = body?.code;
  throw err;
}

async function request<T>(path: string, init?: RequestInit): Promise<T> {
  const resp = await fetch(path, {
    credentials: 'include',
    ...init,
    headers: withCsrfHeaders(init?.method ?? 'GET', {
      'Content-Type': 'application/json',
      ...((init?.headers as Record<string, string>) ?? {}),
    }),
  });
  if (!resp.ok) {
    await parseError(resp);
  }
  if (resp.status === 204) {
    return undefined as T;
  }
  return (await resp.json()) as T;
}

export async function login(username: string, password: string): Promise<LoginUser> {
  return request<LoginUser>('/api/v1/auth/login', {
    method: 'POST',
    body: JSON.stringify({ username, password }),
  });
}

export async function logout(): Promise<void> {
  await request<void>('/api/v1/auth/logout', { method: 'POST' });
}

/** 返回当前会话用户；未认证返回 null（而非抛错）。 */
export async function fetchCurrentUser(): Promise<LoginUser | null> {
  const resp = await fetch('/api/v1/auth/me', { credentials: 'include' });
  if (resp.status === 401) {
    return null;
  }
  if (!resp.ok) {
    await parseError(resp);
  }
  return (await resp.json()) as LoginUser;
}
