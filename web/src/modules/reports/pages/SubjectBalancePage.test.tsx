import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { render, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { MemoryRouter, Route, Routes, useLocation } from 'react-router-dom';
import { afterEach, describe, expect, it, vi, type Mock } from 'vitest';

import type { SubjectBalanceRow } from '@/api/reports';
import SubjectBalancePage from './SubjectBalancePage';

function jsonResponse(body: unknown, status = 200): Response {
    return new Response(JSON.stringify(body), {
        status,
        headers: { 'Content-Type': 'application/json' },
    });
}

function pageBody(list: SubjectBalanceRow[], total = list.length, page = 1, pageSize = 20) {
    return { total, page, pageSize, list };
}

function balanceRow(over: Partial<SubjectBalanceRow> = {}): SubjectBalanceRow {
    return {
        subjectId: 11,
        subjectCode: '1002',
        subjectName: '银行存款',
        level: 3,
        rootCode: '1002',
        rootName: '银行存款',
        parentCode: '1002.01',
        parentName: '银行存款—工行',
        currency: 'CNY',
        period: '2026-11',
        openingDirection: 'DEBIT',
        openingAmount: '1000.00',
        debitAmount: '500.00',
        creditAmount: '200.00',
        closingDirection: 'CREDIT',
        closingAmount: '1300.00',
        ...over,
    };
}

function LocationProbe() {
    const location = useLocation();
    return <output data-testid="location-search">{location.search}</output>;
}

function renderPage(initialEntry = '/reports/subject-balances') {
    const queryClient = new QueryClient({
        defaultOptions: { queries: { retry: false } },
    });
    return render(
        <QueryClientProvider client={queryClient}>
            <MemoryRouter initialEntries={[initialEntry]}>
                <Routes>
                    <Route path="/reports/subject-balances" element={<SubjectBalancePage />} />
                </Routes>
                <LocationProbe />
            </MemoryRouter>
        </QueryClientProvider>,
    );
}

function fetchUrls(): string[] {
    return (fetch as Mock).mock.calls.map((call) => String(call[0]));
}

describe('SubjectBalancePage 科目余额表页', () => {
    afterEach(() => {
        vi.unstubAllGlobals();
    });

    it('默认月维度渲染行：期间/科目/方向/金额右对齐展示', async () => {
        vi.stubGlobal('fetch', vi.fn().mockImplementation(async () => jsonResponse(pageBody([balanceRow()]))));

        renderPage();

        // 一级/二级/三级列各渲染科目编码（一级行与三级行编码重复出现，用 getAllByText）
        expect((await screen.findAllByText('1002')).length).toBeGreaterThanOrEqual(2);
        expect(screen.getByText('2026-11')).toBeInTheDocument();
        expect(screen.getByText('银行存款—工行')).toBeInTheDocument();
        // 余额「方向 + 绝对值」：期初借 1,000.00、期末贷 1,300.00；借方发生 500 / 贷方发生 200
        expect(screen.getByText('借')).toBeInTheDocument();
        expect(screen.getByText('贷')).toBeInTheDocument();
        expect(screen.getAllByTestId('amount-text').length).toBeGreaterThanOrEqual(4);
        expect(screen.getByText('1,000.00')).toBeInTheDocument();
        expect(screen.getByText('1,300.00')).toBeInTheDocument();
        // 默认请求：月维度 + 默认当月（monthFrom/monthTo）+ 级别 3
        expect(fetchUrls()[0]).toContain('/api/v1/reports/subject-balances');
        expect(fetchUrls()[0]).toContain('dimension=MONTH');
        expect(fetchUrls()[0]).toContain('from=');
        expect(fetchUrls()[0]).toContain('level=3');
    }, 60000);

    it('维度切换到按日：URL 写入 dimension=DAY 并按日区间请求', async () => {
        vi.stubGlobal('fetch', vi.fn().mockImplementation(async () => jsonResponse(pageBody([]))));
        const user = userEvent.setup();

        renderPage();

        await user.click(screen.getByText('按日'));

        await vi.waitFor(() => {
            const search = screen.getByTestId('location-search').textContent ?? '';
            expect(search).toContain('dimension=DAY');
        });
        // 切换后请求携带日维度与默认当月日区间（dateFrom/dateTo 为解析默认值，不落 URL）
        expect(fetchUrls().some((u) => u.includes('dimension=DAY') && u.includes('from='))).toBe(true);
    }, 60000);

    it('筛选条件落地 URL：科目编码/级别/币种查询并回第 1 页；重置清空条件', async () => {
        vi.stubGlobal('fetch', vi.fn().mockImplementation(async () => jsonResponse(pageBody([]))));
        const user = userEvent.setup();

        renderPage('/reports/subject-balances?page=2');

        await user.type(screen.getByLabelText('科目编码'), '1002');
        await user.type(screen.getByLabelText('币种'), 'CNY');
        await user.click(screen.getByRole('button', { name: '查 询' }));

        await vi.waitFor(() => {
            const search = screen.getByTestId('location-search').textContent ?? '';
            expect(search).toContain('subjectCode=1002');
            expect(search).toContain('currency=CNY');
            expect(search).not.toContain('page=2'); // 查询回到第 1 页（page=1 省略）
        });

        await user.click(screen.getByRole('button', { name: '重 置' }));
        await vi.waitFor(() => {
            const search = screen.getByTestId('location-search').textContent ?? '';
            expect(search).not.toContain('subjectCode=');
            expect(search).not.toContain('currency=');
        });
    }, 60000);

    it('级别筛选进 URL 且随查询请求发送', async () => {
        vi.stubGlobal('fetch', vi.fn().mockImplementation(async () => jsonResponse(pageBody([]))));
        const user = userEvent.setup();

        renderPage();

        // antd Select 触发器（页内唯一的 .ant-select-selector）→ 下拉选项
        await user.click(document.querySelector('.ant-select-selector') as HTMLElement);
        // 下拉选项在 .ant-select-dropdown 门户内（注意与表头「一级科目」列名区分）
        const dropdown = await waitFor(() => {
            const el = document.querySelector('.ant-select-dropdown');
            expect(el).not.toBeNull();
            return el as HTMLElement;
        });
        await user.click(within(dropdown).getByText('一级科目'));
        await user.click(screen.getByRole('button', { name: '查 询' }));

        await vi.waitFor(() => {
            expect(fetchUrls().some((u) => u.includes('level=1'))).toBe(true);
        });
        const search = screen.getByTestId('location-search').textContent ?? '';
        expect(search).toContain('level=1');
    }, 60000);

    it('服务端分页：URL pageSize 请求一致；翻页写入 URL page=2', async () => {
        vi.stubGlobal(
            'fetch',
            vi.fn().mockImplementation(async () =>
                jsonResponse(pageBody([balanceRow(), balanceRow({ subjectCode: '2202', subjectId: 22 })], 5))),
        );
        const user = userEvent.setup();

        // 初始 page=1&pageSize=2（page=1 在 URL 省略，请求仍携带 page=1）
        renderPage('/reports/subject-balances?pageSize=2');
        await vi.waitFor(() => {
            expect(fetchUrls().some((u) => u.includes('page=1') && u.includes('pageSize=2'))).toBe(true);
        });

        // 等数据加载出分页（total=5、pageSize=2 → 2 页）后点下一页 → URL 写入 page=2
        await screen.findAllByText('1002', {}, { timeout: 10000 });
        await user.click(document.querySelector('.ant-pagination-next') as HTMLElement);
        await vi.waitFor(() => {
            const search = screen.getByTestId('location-search').textContent ?? '';
            expect(search).toContain('page=2');
        });
        expect(fetchUrls().some((u) => u.includes('page=2') && u.includes('pageSize=2'))).toBe(true);
    }, 60000);
});
