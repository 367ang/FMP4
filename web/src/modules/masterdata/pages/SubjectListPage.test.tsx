import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { render, screen } from '@testing-library/react';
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

describe('SubjectListPage 科目页（只读）', () => {
    afterEach(() => {
        vi.unstubAllGlobals();
    });

    it('空树可渲染：接口返回空列表时显示「暂无科目」', async () => {
        vi.stubGlobal('fetch', vi.fn().mockResolvedValue(jsonResponse([])));

        renderPage();

        expect(screen.getByRole('heading', { name: '科目管理' })).toBeInTheDocument();
        expect(await screen.findByText('暂无科目')).toBeInTheDocument();
    });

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
    });
});
