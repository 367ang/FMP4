/**
 * 轻量请求客户端（P1-04-b）：基于 fetch 封装，统一错误处理。
 *
 * <p>与 {@link ./schema.d.ts}（openapi-typescript 从契约生成）配套；
 * 不手写字段类型。错误体遵循统一约定 {@code code/message/details/traceId}（概要设计 §10.1）。
 */
import type { components } from './schema';
import { withCsrfHeaders } from './csrf';

/** 统一错误体（契约 components.schemas.ErrorResponse） */
export type ErrorResponse = components['schemas']['ErrorResponse'];

/** 业务/网络请求异常：保留统一错误体四字段，便于页面展示 traceId */
export class ApiError extends Error {
    readonly status: number;
    readonly code: string;
    readonly details?: Record<string, unknown> | null;
    readonly traceId?: string | null;

    constructor(status: number, body: ErrorResponse) {
        super(body.message ?? `请求失败（HTTP ${status}）`);
        this.name = 'ApiError';
        this.status = status;
        this.code = body.code ?? 'COMMON_INTERNAL_ERROR';
        this.details = body.details;
        this.traceId = body.traceId;
    }
}

/**
 * 统一错误体 → {@link ApiError}；后端兜底结构不完整时构造最小错误。
 * 导出给 download.ts 复用（文件下载不走 parse 的 JSON 解析，但错误口径必须一致）。
 */
export function toErrorResponse(status: number, body: unknown): ApiError {
    const errorBody: ErrorResponse =
        body && typeof body === 'object' && 'code' in body
            ? (body as ErrorResponse)
            : { code: 'COMMON_INTERNAL_ERROR', message: `请求失败（HTTP ${status}）` };
    return new ApiError(status, errorBody);
}

/**
 * 任意抛出值归一化为 {@link ApiError}：已是 ApiError 原样返回，普通 Error 包装为内部错误。
 * 仓库共享实现（P5-09b 收敛任务中心第 4 份同构拷贝）：供新代码复用；
 * 其它模块既有的同构拷贝按「精准修改」原则暂不迁移。
 */
export function toApiError(error: unknown): ApiError {
    if (error instanceof ApiError) {
        return error;
    }
    return new ApiError(0, {
        code: 'COMMON_INTERNAL_ERROR',
        message: error instanceof Error ? error.message : String(error),
    });
}

/** 解析响应：非 2xx 统一抛 {@link ApiError}；空响应返回 undefined */
async function parse<T>(response: Response): Promise<T> {
    const text = await response.text();
    const body = text ? (JSON.parse(text) as unknown) : undefined;
    if (!response.ok) {
        throw toErrorResponse(response.status, body);
    }
    return body as T;
}

export interface RequestOptions {
    /** 查询参数（自动拼接到 URL，undefined 忽略） */
    query?: Record<string, string | number | boolean | undefined>;
    /** 请求体（自动 JSON 序列化） */
    body?: unknown;
    signal?: AbortSignal;
}

/** 拼装请求 URL（base + path + query；导出给 download.ts 复用） */
export function buildUrl(path: string, query?: RequestOptions['query']): string {
    const base = import.meta.env.VITE_API_BASE_URL ?? '';
    const url = new URL(base + path, window.location.origin);
    if (query) {
        for (const [key, value] of Object.entries(query)) {
            if (value !== undefined) {
                url.searchParams.set(key, String(value));
            }
        }
    }
    return url.toString();
}

async function request<T>(method: string, path: string, options: RequestOptions = {}): Promise<T> {
    const response = await fetch(buildUrl(path, options.query), {
        method,
        // 写请求自动携带 X-XSRF-TOKEN 头（CSRF cookie 机制见 ./csrf.ts），与 Content-Type 合并
        headers: withCsrfHeaders(
            method,
            options.body !== undefined ? { 'Content-Type': 'application/json' } : undefined,
        ),
        body: options.body !== undefined ? JSON.stringify(options.body) : undefined,
        credentials: 'same-origin',
        signal: options.signal,
    });
    return parse<T>(response);
}

/**
 * multipart 文件上传（临时附件确认流第一步）：不设 Content-Type（由浏览器生成 multipart boundary），
 * 写请求仍注入 CSRF 头；错误解析与 JSON 路径一致（统一错误体）。
 */
async function upload<T>(path: string, form: FormData, options: { signal?: AbortSignal } = {}): Promise<T> {
    const response = await fetch(buildUrl(path), {
        method: 'POST',
        headers: withCsrfHeaders('POST'),
        body: form,
        credentials: 'same-origin',
        signal: options.signal,
    });
    return parse<T>(response);
}

export const httpClient = {
    get: <T>(path: string, options?: RequestOptions) => request<T>('GET', path, options),
    post: <T>(path: string, options?: RequestOptions) => request<T>('POST', path, options),
    put: <T>(path: string, options?: RequestOptions) => request<T>('PUT', path, options),
    delete: <T>(path: string, options?: RequestOptions) => request<T>('DELETE', path, options),
    upload,
};
