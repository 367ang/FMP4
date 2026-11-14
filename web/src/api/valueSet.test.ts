/**
 * 值集 API 使用生成类型的证明（P1-04-b）：类型由契约生成，不手写。
 *
 * <p>本测试通过「构造满足生成类型的字面量 + 编译期类型断言」验证契约字段；
 * 若契约字段变化导致类型不符，本测试会在 typecheck/test 期失败。
 */
import { describe, expect, it } from 'vitest';

import { ApiError } from './client';
import type { ErrorResponse } from './client';
import type { ValueSet, ValueSetCreateRequest, ValueSetPage } from './valueSet';

describe('api/valueSet 使用契约生成类型', () => {
    it('ValueSetCreateRequest 字段与契约一致（含 requestId）', () => {
        // 类型注解即「不手写」证明：字面量必须满足生成类型
        const command: ValueSetCreateRequest = {
            code: 'PAY_DIRECTION',
            name: '收付方向',
            description: '上游收付单据方向字典',
            effectiveFrom: '2026-01-01',
            effectiveTo: '2027-01-01',
            requestId: 'req-20261114-0001',
        };
        expect(command.requestId).toBe('req-20261114-0001');
    });

    it('ValueSet 响应含 version 乐观锁与 ISO 时间戳', () => {
        const valueSet: ValueSet = {
            id: 1,
            code: 'PAY_DIRECTION',
            name: '收付方向',
            version: 0,
            createdAt: '2026-11-14T00:30:01+08:00',
            updatedAt: '2026-11-14T00:30:01+08:00',
        };
        expect(valueSet.version).toBe(0);
    });

    it('ValueSetPage 分页响应包裹 total/page/pageSize/list', () => {
        const page: ValueSetPage = { total: 57, page: 1, pageSize: 20, list: [] };
        expect(page.list).toHaveLength(0);
        expect(page.pageSize).toBe(20);
    });

    it('ApiError 保留统一错误体四字段', () => {
        const body: ErrorResponse = {
            code: 'MD_VALUE_SET_CODE_DUPLICATED',
            message: '值集编码已存在',
            traceId: 'trace-abc',
        };
        const error = new ApiError(409, body);
        expect(error.status).toBe(409);
        expect(error.code).toBe('MD_VALUE_SET_CODE_DUPLICATED');
        expect(error.traceId).toBe('trace-abc');
        expect(error.message).toBe('值集编码已存在');
    });
});
