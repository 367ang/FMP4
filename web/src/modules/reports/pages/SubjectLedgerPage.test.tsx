import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { fireEvent, render, screen, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { MemoryRouter, Route, Routes, useLocation } from 'react-router-dom';
import { SessionContext } from '@/app/session/session-context';
import type { SessionContextValue } from '@/app/session/session-context';
import { afterEach, describe, expect, it, vi, type Mock } from 'vitest';

import type { SubjectLedgerEntryRow, SubjectLedgerRow } from '@/api/reports';
import SubjectLedgerPage from './SubjectLedgerPage';

function jsonResponse(body: unknown, status = 200): Response {
    return new Response(JSON.stringify(body), {
        status,
        headers: { 'Content-Type': 'application/json' },
    });
}

function pageBody(list: SubjectLedgerRow[], total = list.length, page = 1, pageSize = 20) {
    return { total, page, pageSize, list };
}

function entryPageBody(list: SubjectLedgerEntryRow[], total = list.length, page = 1, pageSize = 20) {
    return { total, page, pageSize, list };
}

function ledgerRow(over: Partial<SubjectLedgerRow> = {}): SubjectLedgerRow {
    return {
        subjectId: 11,
        subjectCode: '1002.01',
        subjectName: '银行存款—工行',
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

const voucherDetail = {
    id: 33,
    voucherNo: 'SYS-202611-000001',
    voucherFamily: 'SYS',
    accountingDate: '2026-11-15',
    sourceType: 'SYSTEM',
    reviewStatus: 'NOT_REQUIRED',
    effectiveStatus: 'EFFECTIVE',
    reversalStatus: 'NONE',
    entryKind: 'NORMAL',
    summary: '明细账夹具',
};

const voucherEntries = [
    { lineNo: 1, subjectCode: '1002.01', subjectName: '银行存款—工行', direction: 'DEBIT', amount: '500.00', currency: 'CNY', attrs: {} },
    { lineNo: 2, subjectCode: '6602', subjectName: '管理费用', direction: 'CREDIT', amount: '500.00', currency: 'CNY', attrs: {} },
];

function LocationProbe() {
    const location = useLocation();
    return <output data-testid="location-search">{location.search}</output>;
}

function renderPage(initialEntry = '/reports/subject-ledger') {
    const queryClient = new QueryClient({
        defaultOptions: { queries: { retry: false } },
    });
    const session = {
        user: { id: 1, username: 'viewer01', displayName: '查看者', roles: ['ROLE_VIEWER'] },
        ready: true,
        authenticated: true,
        hasRole: () => true,
    } as unknown as SessionContextValue;
    return render(
        <QueryClientProvider client={queryClient}>
            <SessionContext.Provider value={session}>
                <MemoryRouter initialEntries={[initialEntry]}>
                    <Routes>
                        <Route path="/reports/subject-ledger" element={<SubjectLedgerPage />} />
                    </Routes>
                    <LocationProbe />
                </MemoryRouter>
            </SessionContext.Provider>
        </QueryClientProvider>,
    );
}

function fetchUrls(): string[] {
    return (fetch as Mock).mock.calls.map((call) => String(call[0]));
}

describe('SubjectLedgerPage 科目明细账页', () => {
    afterEach(() => {
        vi.unstubAllGlobals();
    });

    it('默认当月渲染行：期间/一二级归属/方向/金额右对齐，按返回序展示', async () => {
        vi.stubGlobal(
            'fetch',
            vi.fn().mockImplementation(async () =>
                jsonResponse(pageBody([ledgerRow(), ledgerRow({ subjectId: 22, subjectCode: '1002.02', subjectName: '银行存款—建行' })]))),
        );

        renderPage();

        expect((await screen.findAllByText('1002')).length).toBeGreaterThanOrEqual(2);
        // 期间「2026-11」同时出现在月份选择器与行内（默认当月）
        expect(screen.getAllByText('2026-11').length).toBeGreaterThanOrEqual(2);
        expect(screen.getAllByText('银行存款—工行').length).toBeGreaterThanOrEqual(2); // 二级与三级列同为工行
        expect(screen.getByText('银行存款—建行')).toBeInTheDocument();
        // 余额「方向 + 绝对值」：期初借 1,000.00、期末贷 1,300.00；借 500 / 贷 200（两行方向标签）
        expect(screen.getAllByText('借').length).toBeGreaterThanOrEqual(2);
        expect(screen.getAllByText('贷').length).toBeGreaterThanOrEqual(2);
        expect(screen.getAllByTestId('amount-text').length).toBeGreaterThanOrEqual(4);
        expect(screen.getAllByText('1,000.00').length).toBeGreaterThanOrEqual(1);
        expect(screen.getAllByText('1,300.00').length).toBeGreaterThanOrEqual(1);
        // 默认请求：月范围缺省当月（monthFrom/monthTo）+ 服务端分页参数
        expect(fetchUrls()[0]).toContain('/api/v1/reports/subject-ledger?');
        expect(fetchUrls()[0]).toContain('monthFrom=');
        expect(fetchUrls()[0]).toContain('monthTo=');
        expect(fetchUrls()[0]).toContain('page=1');
    }, 60000);

    it('筛选条件落地 URL：科目编码/币种查询并回第 1 页；重置清空条件', async () => {
        vi.stubGlobal('fetch', vi.fn().mockImplementation(async () => jsonResponse(pageBody([]))));
        const user = userEvent.setup();

        renderPage('/reports/subject-ledger?page=2');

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

    it('穿透参数进 URL 可刷新：subjectCode 与月范围随查询请求发送', async () => {
        vi.stubGlobal('fetch', vi.fn().mockImplementation(async () => jsonResponse(pageBody([ledgerRow()]))));

        renderPage('/reports/subject-ledger?subjectCode=1002.01&monthFrom=2026-01&monthTo=2026-01');

        await screen.findAllByText('1002.01', {}, { timeout: 10000 });
        expect(fetchUrls()[0]).toContain('subjectCode=1002.01');
        expect(fetchUrls()[0]).toContain('monthFrom=2026-01');
        expect(fetchUrls()[0]).toContain('monthTo=2026-01');
    }, 60000);

    it('服务端分页：URL pageSize 请求一致；翻页写入 URL page=2', async () => {
        vi.stubGlobal(
            'fetch',
            vi.fn().mockImplementation(async () =>
                jsonResponse(pageBody([ledgerRow(), ledgerRow({ subjectId: 22, subjectCode: '1002.02' })], 5))),
        );
        const user = userEvent.setup();

        renderPage('/reports/subject-ledger?pageSize=2');
        await vi.waitFor(() => {
            expect(fetchUrls().some((u) => u.includes('page=1') && u.includes('pageSize=2'))).toBe(true);
        });

        await screen.findAllByText('1002.01', {}, { timeout: 10000 });
        await user.click(document.querySelector('.ant-pagination-next') as HTMLElement);
        await vi.waitFor(() => {
            const search = screen.getByTestId('location-search').textContent ?? '';
            expect(search).toContain('page=2');
        });
        expect(fetchUrls().some((u) => u.includes('page=2') && u.includes('pageSize=2'))).toBe(true);
    }, 60000);

    it('点行打开分录抽屉：分录请求带科目与期间，行渲染方向/金额；凭证号穿透到凭证抽屉', async () => {
        vi.stubGlobal('fetch', vi.fn().mockImplementation(async (input: RequestInfo | URL) => {
            const url = String(input);
            if (url.includes('/api/v1/reports/subject-ledger/entries')) {
                return jsonResponse(entryPageBody(
                    [{ accountingDate: '2026-11-15', voucherNo: 'SYS-202611-000001', summary: '明细账夹具', direction: 'DEBIT', amount: '500.00', currency: 'CNY', voucherId: 33 }],
                ));
            }
            if (url.includes('/api/v1/vouchers/33/entries')) return jsonResponse(voucherEntries);
            if (url.includes('/api/v1/vouchers/33')) return jsonResponse(voucherDetail);
            return jsonResponse(pageBody([ledgerRow()]));
        }));
        const user = userEvent.setup();

        renderPage('/reports/subject-ledger?subjectCode=1002.01&monthFrom=2026-11&monthTo=2026-11');
        await screen.findAllByText('1002.01', {}, { timeout: 10000 });

        // 点行打开分录抽屉（点三级科目链接）
        await user.click(screen.getByRole('button', { name: '分录明细 1002.01' }));
        const entriesUrl = fetchUrls().find((u) => u.includes('/api/v1/reports/subject-ledger/entries'));
        expect(entriesUrl).toBeDefined();
        expect(entriesUrl).toContain('subjectCode=1002.01');
        expect(entriesUrl).toContain('month=2026-11');

        const drawer = document.querySelector('.ant-drawer-content') as HTMLElement;
        expect(await within(drawer).findByText('SYS-202611-000001')).toBeInTheDocument();
        expect(within(drawer).getByText('2026-11-15')).toBeInTheDocument();
        expect(within(drawer).getByText('借')).toBeInTheDocument();
        expect(within(drawer).getByText('500.00')).toBeInTheDocument();

        // 科目穿透第三跳：点凭证号 → 全局 VoucherDetailDrawer 打开该凭证
        await user.click(within(drawer).getByRole('button', { name: '穿透到凭证 SYS-202611-000001' }));
        const voucherDrawer = document.querySelectorAll('.ant-drawer-content')[1] as HTMLElement;
        expect(await within(voucherDrawer).findByText('凭证明细 · SYS-202611-000001')).toBeInTheDocument();
    }, 60000);

    it('导出按钮触发下载且参数与当前筛选一致（不含分页）', async () => {
        vi.stubGlobal('fetch', vi.fn().mockImplementation(async (input: RequestInfo | URL) =>
            String(input).includes('/export')
                ? new Response(new Blob(['x']), { headers: { 'Content-Type': 'application/octet-stream' } })
                : jsonResponse(pageBody([ledgerRow()])),
        ));
        vi.spyOn(HTMLAnchorElement.prototype, 'click').mockImplementation(() => {});
        (URL as unknown as Record<string, unknown>).createObjectURL = vi.fn(() => 'blob:mock');
        (URL as unknown as Record<string, unknown>).revokeObjectURL = vi.fn();
        const user = userEvent.setup();

        renderPage('/reports/subject-ledger?monthFrom=2026-01&monthTo=2026-02&subjectCode=1002&currency=CNY');
        await screen.findAllByText('1002.01', {}, { timeout: 10000 });

        await user.click(screen.getByRole('button', { name: /导\s*出/ }));
        await vi.waitFor(() => {
            const exportUrl = fetchUrls().find((u) => u.includes('/export'));
            expect(exportUrl).toBeDefined();
            expect(exportUrl).toContain('/api/v1/reports/subject-ledger/export?');
            expect(exportUrl).toContain('monthFrom=2026-01');
            expect(exportUrl).toContain('monthTo=2026-02');
            expect(exportUrl).toContain('subjectCode=1002');
            expect(exportUrl).toContain('currency=CNY');
            expect(exportUrl).not.toContain('page=');
            expect(exportUrl).not.toContain('pageSize=');
        });
    }, 60000);

    it('导出失败展示统一错误体（含 traceId）', async () => {
        vi.stubGlobal('fetch', vi.fn().mockImplementation(async (input: RequestInfo | URL) =>
            String(input).includes('/export')
                ? new Response(
                      JSON.stringify({ code: 'REPORT_EXPORT_TOO_LARGE', message: '导出行数超过上限', traceId: 'trace-9' }),
                      { status: 422, headers: { 'Content-Type': 'application/json' } },
                  )
                : jsonResponse(pageBody([ledgerRow()])),
        ));
        vi.spyOn(HTMLAnchorElement.prototype, 'click').mockImplementation(() => {});
        (URL as unknown as Record<string, unknown>).createObjectURL = vi.fn(() => 'blob:mock');
        (URL as unknown as Record<string, unknown>).revokeObjectURL = vi.fn();
        const user = userEvent.setup();

        renderPage();
        await screen.findAllByText('1002.01', {}, { timeout: 10000 });

        await user.click(screen.getByRole('button', { name: /导\s*出/ }));
        expect(await screen.findByText('REPORT_EXPORT_TOO_LARGE')).toBeInTheDocument();
        expect(screen.getByText('trace-9')).toBeInTheDocument();
    }, 60000);
});

describe('SubjectLedgerPage B 端列表模式（B3b-2）', () => {
  afterEach(() => {
    vi.unstubAllGlobals();
  });

  it('列设置：隐藏币种列并持久化；主标识列不可隐藏（§8.4，齿轮置于末列表头）', async () => {
    vi.stubGlobal(
      'fetch',
      vi.fn().mockImplementation(async () => jsonResponse(pageBody([ledgerRow()]))),
    );

    renderPage();
    await screen.findAllByText('1002.01', {}, { timeout: 10000 });

    fireEvent.click(screen.getAllByRole('button', { name: '列设置' })[0]);
    expect(screen.getByRole('checkbox', { name: '一级科目' })).toBeDisabled();

    fireEvent.click(screen.getByRole('checkbox', { name: '币种' }));
    await vi.waitFor(() => {
      expect(screen.queryAllByRole('columnheader', { name: '币种' })).toHaveLength(0);
    });
    expect(window.localStorage.getItem('fmp4-cols.subject-ledger')).toContain('currency');
  });

  it('空态两态之 no-result：有筛选空提示「清空筛选条件」并触发重置（§8.6 / §8.3 D-R1）', async () => {
    vi.stubGlobal('fetch', vi.fn().mockImplementation(async () => jsonResponse(pageBody([]))));
    const user = userEvent.setup();

    renderPage('/reports/subject-ledger?subjectCode=ZZZ');
    expect(await screen.findByText('未找到符合条件的数据')).toBeInTheDocument();

    await user.click(screen.getByRole('button', { name: '清空筛选条件' }));
    await vi.waitFor(() => {
      const search = screen.getByTestId('location-search').textContent ?? '';
      expect(search).not.toContain('subjectCode=ZZZ');
    });
    expect(await screen.findByText('暂无数据')).toBeInTheDocument();
  });

  it('空态两态之 no-data：无条件空展示「暂无数据」（只读报表无引导动作）', async () => {
    vi.stubGlobal('fetch', vi.fn().mockImplementation(async () => jsonResponse(pageBody([]))));

    renderPage();
    expect(await screen.findByText('暂无数据')).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: '清空筛选条件' })).toBeNull();
  });
});
