/**
 * 请求客户端 CSRF 头注入单测（P3 前端 CSRF 写请求封装）：mock fetch 断言
 * 写请求自动携带 X-XSRF-TOKEN、GET 不注入、与 Content-Type 正确合并。
 */
import { afterEach, describe, expect, it, vi } from 'vitest';

import { httpClient } from './client';

/** 最小响应桩：client.parse 仅消费 ok/status/text */
function okResponse(body: unknown) {
    return {
        ok: true,
        status: 200,
        text: async () => JSON.stringify(body),
    };
}

/** mock 期间捕获的最近一次 fetch init（headers 断言用） */
let lastFetchInit: RequestInit | undefined;

// client.ts 直接调用全局 fetch：测试期以 mock 替换，不发真实网络请求
vi.stubGlobal(
    'fetch',
    vi.fn(async (_input: RequestInfo | URL, init?: RequestInit) => {
        lastFetchInit = init;
        return okResponse({ ok: true });
    }),
);

describe('api/client CSRF 头注入', () => {
    afterEach(() => {
        lastFetchInit = undefined;
        document.cookie = 'XSRF-TOKEN=; expires=Thu, 01 Jan 1970 00:00:00 GMT; path=/';
    });

    it('cookie 存在时 POST 自动携带 X-XSRF-TOKEN 且与 Content-Type 合并', async () => {
        document.cookie = 'XSRF-TOKEN=token-abc; path=/';
        await httpClient.post('/api/v1/subjects', { body: { code: '01' } });
        const headers = lastFetchInit?.headers as Record<string, string>;
        expect(headers['X-XSRF-TOKEN']).toBe('token-abc');
        expect(headers['Content-Type']).toBe('application/json');
    });

    it('GET 不注入 X-XSRF-TOKEN（安全方法）', async () => {
        document.cookie = 'XSRF-TOKEN=token-abc; path=/';
        await httpClient.get('/api/v1/subjects/tree');
        const headers = lastFetchInit?.headers as Record<string, string> | undefined;
        expect(headers?.['X-XSRF-TOKEN']).toBeUndefined();
    });

    it('cookie 不存在时 POST 不注入（后端 403 兜底），仅保留 Content-Type', async () => {
        await httpClient.post('/api/v1/value-sets', { body: { code: 'PAY_DIRECTION' } });
        const headers = lastFetchInit?.headers as Record<string, string>;
        expect(headers['X-XSRF-TOKEN']).toBeUndefined();
        expect(headers['Content-Type']).toBe('application/json');
    });

    it('DELETE 无请求体时仅注入 X-XSRF-TOKEN（不带 Content-Type）', async () => {
        document.cookie = 'XSRF-TOKEN=token-abc; path=/';
        await httpClient.delete('/api/v1/subjects/1');
        const headers = lastFetchInit?.headers as Record<string, string>;
        expect(headers['X-XSRF-TOKEN']).toBe('token-abc');
        expect(headers['Content-Type']).toBeUndefined();
    });
});
