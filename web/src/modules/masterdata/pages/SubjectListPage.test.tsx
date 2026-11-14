import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { render, screen, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { MemoryRouter, Route, Routes, useLocation } from 'react-router-dom';
import { afterEach, describe, expect, it, vi } from 'vitest';

import SubjectListPage from './SubjectListPage';

function jsonResponse(body: unknown, status = 200): Response {
    return new Response(JSON.stringify(body), {
        status,
        headers: { 'Content-Type': 'application/json' },
    });
}

function LocationProbe() {
    const location = useLocation();
    return <output data-testid="location-search">{location.search}</output>;
}

function renderPage(initialEntry = '/masterdata/subjects') {
    const queryClient = new QueryClient({
        defaultOptions: { queries: { retry: false } },
    });
    return render(
        <QueryClientProvider client={queryClient}>
            <MemoryRouter initialEntries={[initialEntry]}>
                <Routes>
                    <Route path="/masterdata/subjects" element={<SubjectListPage />} />
                </Routes>
                <LocationProbe />
            </MemoryRouter>
        </QueryClientProvider>,
    );
}

const subjectNode = {
    id: 1,
    parentId: null,
    code: '1001',
    name: '库存现金',
    nameEn: null,
    level: 1,
    attribute: 'ASSET',
    balanceDirection: 'DEBIT',
    currency: 'CNY',
    status: 'DRAFT',
    effectiveFrom: '2026-01-01',
    effectiveTo: null,
    remark: null,
    rowVersion: 0,
    children: [],
};

describe('SubjectListPage 科目页', () => {
    afterEach(() => {
        vi.unstubAllGlobals();
    });

    it('空树可渲染：接口返回空列表时显示「暂无科目」', async () => {
        vi.stubGlobal('fetch', vi.fn().mockResolvedValue(jsonResponse([])));

        renderPage();

        expect(screen.getByRole('heading', { name: '科目管理' })).toBeInTheDocument();
        expect(await screen.findByText('暂无科目')).toBeInTheDocument();
    }, 30000);

    it('查询条件 code/name 写入 URL search params', async () => {
        vi.stubGlobal('fetch', vi.fn().mockResolvedValue(jsonResponse([])));
        const user = userEvent.setup();

        renderPage();

        await user.type(screen.getByLabelText('科目编码'), '1001');
        await user.type(screen.getByLabelText('科目名称'), '现金');
        await user.click(screen.getByRole('button', { name: '查 询' }));

        expect(await screen.findByText('暂无科目')).toBeInTheDocument();
        const search = screen.getByTestId('location-search').textContent ?? '';
        expect(search).toContain('code=1001');
        expect(search).toContain('name=');
        expect(search).toContain(encodeURIComponent('现金'));
    }, 30000);

    it('新增弹窗渲染科目字段且编码级别类别方向可编辑', async () => {
        vi.stubGlobal('fetch', vi.fn().mockResolvedValue(jsonResponse([])));
        const user = userEvent.setup();

        renderPage();

        await user.click(screen.getByRole('button', { name: '新增科目' }));

        const dialog = await screen.findByRole('dialog', undefined, { timeout: 10000 });
        expect(within(dialog).getByText('上级科目')).toBeInTheDocument();
        const codeInput = dialog.querySelector('#code') as HTMLInputElement;
        expect(codeInput).not.toBeDisabled();
        expect(within(dialog).getByPlaceholderText('如 库存现金')).toBeInTheDocument();
        expect(dialog.querySelector('.ant-select-disabled')).toBeNull();
        expect(within(dialog).queryByText('配置状态')).not.toBeInTheDocument();
    }, 30000);

    it('编辑弹窗禁用不可改项：编码/级别/类别/余额方向', async () => {
        vi.stubGlobal('fetch', vi.fn().mockResolvedValue(jsonResponse([subjectNode])));
        const user = userEvent.setup();

        renderPage();

        await screen.findByText('1001 库存现金', undefined, { timeout: 10000 });
        await user.click(screen.getByRole('button', { name: '编辑' }));

        const dialog = await screen.findByRole('dialog', undefined, { timeout: 10000 });
        expect(dialog.querySelector('#code')).toBeDisabled();
        // 上级科目/级别/类别/余额方向 4 个选择器禁用；币种/状态保持可编辑
        expect(dialog.querySelectorAll('.ant-select-disabled')).toHaveLength(4);
        expect(dialog.querySelectorAll('.ant-select:not(.ant-select-disabled)')).toHaveLength(2);
        expect(within(dialog).getByPlaceholderText('如 库存现金')).not.toBeDisabled();
        expect(within(dialog).getByText('配置状态')).toBeInTheDocument();
    }, 30000);

    it('导入交互：上传 CSV 后展示成功/失败行明细', async () => {
        const importResult = {
            total: 2,
            successCount: 1,
            failedCount: 1,
            rows: [
                { line: 2, success: true, code: '1001', id: 1, message: null },
                { line: 3, success: false, code: null, id: null, message: '名称+币种重复：库存现金/CNY' },
            ],
        };
        vi.stubGlobal(
            'fetch',
            vi.fn((input: RequestInfo | URL) => {
                const url = String(input);
                if (url.includes('/subjects/import')) {
                    return Promise.resolve(jsonResponse(importResult));
                }
                return Promise.resolve(jsonResponse([subjectNode]));
            }),
        );
        const user = userEvent.setup();

        renderPage();
        await screen.findByText('1001 库存现金', undefined, { timeout: 10000 });

        await user.click(screen.getByRole('button', { name: '导 入' }));

        const dialog = await screen.findByRole('dialog', undefined, { timeout: 10000 });
        expect(within(dialog).getByRole('button', { name: '下载模板' })).toBeInTheDocument();

        const fileInput = dialog.querySelector('input[type="file"]') as HTMLInputElement;
        const file = new File(['parentCode,code,name\n'], 'subjects.csv', { type: 'text/csv' });
        await user.upload(fileInput, file);

        expect(await screen.findByText('共 2 行：成功 1 行，失败 1 行', undefined, { timeout: 10000 })).toBeInTheDocument();
        expect(within(dialog).getByText('名称+币种重复：库存现金/CNY')).toBeInTheDocument();
    }, 30000);
});
