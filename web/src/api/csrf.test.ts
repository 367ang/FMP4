/**
 * CSRF 工具单测（P3 前端 CSRF 写请求封装）：jsdom 下设置/清除 XSRF-TOKEN cookie，
 * 验证 token 读取与写方法头注入约定（与后端 SecurityConfig 链 2 配对）。
 */
import { afterEach, describe, expect, it } from 'vitest';

import { getCsrfToken, withCsrfHeaders } from './csrf';

const CSRF_COOKIE_PREFIX = 'XSRF-TOKEN=';

function setCsrfCookie(value: string) {
    document.cookie = `${CSRF_COOKIE_PREFIX}${value}; path=/`;
}

function clearCsrfCookie() {
    document.cookie = `${CSRF_COOKIE_PREFIX}; expires=Thu, 01 Jan 1970 00:00:00 GMT; path=/`;
}

describe('api/csrf', () => {
    afterEach(() => {
        clearCsrfCookie();
    });

    it('cookie 存在时读取 XSRF-TOKEN 原值', () => {
        setCsrfCookie('token-abc');
        expect(getCsrfToken()).toBe('token-abc');
    });

    it('cookie 不存在时返回 null', () => {
        clearCsrfCookie();
        expect(getCsrfToken()).toBeNull();
    });

    it('写方法（POST/PUT/PATCH/DELETE）且 token 存在时注入 X-XSRF-TOKEN 头', () => {
        setCsrfCookie('token-abc');
        for (const method of ['POST', 'PUT', 'PATCH', 'DELETE']) {
            expect(withCsrfHeaders(method)).toEqual({ 'X-XSRF-TOKEN': 'token-abc' });
        }
    });

    it('写方法注入时与既有 Content-Type 头合并', () => {
        setCsrfCookie('token-abc');
        expect(withCsrfHeaders('POST', { 'Content-Type': 'application/json' })).toEqual({
            'X-XSRF-TOKEN': 'token-abc',
            'Content-Type': 'application/json',
        });
    });

    it('GET 等安全方法不注入，headers 原样返回', () => {
        setCsrfCookie('token-abc');
        expect(withCsrfHeaders('GET')).toBeUndefined();
        const headers = { 'Content-Type': 'application/json' };
        expect(withCsrfHeaders('GET', headers)).toBe(headers);
    });

    it('写方法但 token 不存在时不注入（后端 403 兜底），headers 原样返回', () => {
        clearCsrfCookie();
        expect(withCsrfHeaders('POST')).toBeUndefined();
        const headers = { 'Content-Type': 'application/json' };
        expect(withCsrfHeaders('POST', headers)).toBe(headers);
    });
});
