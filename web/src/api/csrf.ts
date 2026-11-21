/**
 * CSRF token 读取与写请求头组装（P3 遗留观察项：前端 CSRF 写请求封装）。
 *
 * <p>机制（与后端 SecurityConfig 链 2 的 Spring Security 6.5 官方 SPA 指引配置配对）：
 * <ul>
 *   <li>后端 {@code CsrfCookieFilter} 在任意请求（含登录页首屏 GET）上强制将 deferred token
 *       写入 {@code XSRF-TOKEN} cookie（HttpOnly=false，JS 可读）；</li>
 *   <li>写请求（POST/PUT/PATCH/DELETE）须携带 {@code X-XSRF-TOKEN} 头，值为 cookie 中的
 *       raw token（后端显式配置非 XOR 的 {@code CsrfTokenRequestAttributeHandler}，raw 值可校验）；</li>
 *   <li>token 不存在（极端时序/cookie 丢失）时不注入头，由后端 403 兜底——错误展示走既有统一
 *       错误处理，不做 token 自动重取/自动重试（未要求，保持极简）。</li>
 * </ul>
 */

const CSRF_COOKIE_NAME = 'XSRF-TOKEN';
const CSRF_HEADER_NAME = 'X-XSRF-TOKEN';

/** 需要 CSRF 防护的写方法（GET 等安全方法不注入） */
const WRITE_METHODS = new Set(['POST', 'PUT', 'PATCH', 'DELETE']);

/** 从 document.cookie 解析 XSRF-TOKEN 原值（HttpOnly=false 可读）；cookie 不存在返回 null */
export function getCsrfToken(): string | null {
    const prefix = `${CSRF_COOKIE_NAME}=`;
    const entry = document.cookie.split('; ').find((row) => row.startsWith(prefix));
    return entry ? entry.slice(prefix.length) : null;
}

/**
 * 组装请求头：写方法且 token 存在时注入 {@code X-XSRF-TOKEN}，否则原样返回 headers。
 *
 * <p>headers 参数为调用方合并 Content-Type 等既有头之后的最终头；返回值直接用作 fetch headers。
 */
export function withCsrfHeaders(
    method: string,
    headers?: Record<string, string>,
): Record<string, string> | undefined {
    if (!WRITE_METHODS.has(method.toUpperCase())) {
        return headers;
    }
    const token = getCsrfToken();
    if (!token) {
        return headers;
    }
    return { [CSRF_HEADER_NAME]: token, ...(headers ?? {}) };
}
