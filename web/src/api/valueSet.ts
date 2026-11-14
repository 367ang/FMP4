/**
 * 值集资源 API（P1-04-b 示例）：字段类型全部来自契约生成（{@link ./schema.d.ts}），不手写。
 */
import { httpClient } from './client';
import type { components } from './schema';

/** 值集（契约 components.schemas.ValueSetResponse） */
export type ValueSet = components['schemas']['ValueSetResponse'];
/** 值集创建命令（契约 components.schemas.ValueSetCreateRequest） */
export type ValueSetCreateRequest = components['schemas']['ValueSetCreateRequest'];
/** 值集分页响应（契约 components.schemas.PageResponseValueSetResponse） */
export type ValueSetPage = components['schemas']['PageResponseValueSetResponse'];

/** 分页查询值集：page/pageSize + codeLike 模糊过滤 */
export function pageValueSets(params: { codeLike?: string; page?: number; pageSize?: number } = {}) {
    return httpClient.get<ValueSetPage>('/api/v1/value-sets', {
        query: { codeLike: params.codeLike, page: params.page, pageSize: params.pageSize },
    });
}

/** 创建值集（幂等）：命令携带 requestId */
export function createValueSet(command: ValueSetCreateRequest) {
    return httpClient.post<ValueSet>('/api/v1/value-sets', { body: command });
}
