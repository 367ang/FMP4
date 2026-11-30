import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { render, screen } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { MemoryRouter, Route, Routes, useLocation } from 'react-router-dom';
import { SessionContext } from '@/app/session/session-context';
import type { SessionContextValue } from '@/app/session/session-context';
import { afterEach, describe, expect, it, vi, type Mock } from 'vitest';

import type { ReconciliationRow } from '@/api/reports';
import ReconciliationPage from './ReconciliationPage';

function jsonResponse(body: unknown, status = 200): Response {
    return new Response(JSON.stringify(body), {
        status,
        headers: { 'Content-Type': 'application/json' },
    });
}

function pageBody(list: ReconciliationRow[], total = list.length, page = 1, pageSize = 20) {
    return { total, page, pageSize, list };
}

const eventOptions = {
    total: 1,
    page: 1,
    pageSize: 200,
    list: [{ id: 101, code: 'EV-PAY', name: '支付事件' }],
};

/** 系统锚点行（GENERATED、跳 B 不一致差异行） */
function anchorRow(over: Partial<ReconciliationRow> = {}): ReconciliationRow {
    return {
        targetRecordId: 201,
        bizNo: 'PAY20261101001',
        accountingDate: '2099-01-15',
        accountingStatus: 'GENERATED',
        accountingStatusLabel: '已记账',
        reversalStatus: 'NONE',
        rolledBack: false,
        remark: null,
        voucherNo: 'SYS-209901-000001',
        voucherAccountingDate: '2099-01-15',
        debitAmount: '90.00',
        creditAmount: '90.00',
        netAmount: '0.00',
        diffTypes: [{ type: 'TARGET_VOUCHER_MISMATCH', advisory: false }],
        businessValue: null,
        anchorValue: '100.00',
        voucherValue: '90.00',
        manualVoucher: false,
        createdBy: null,
        reviewStatus: null,
        ...over,
    };
}

/** 手工凭证行（财务自录来源域） */
function manualRow(over: Partial<ReconciliationRow> = {}): ReconciliationRow {
    return {
        targetRecordId: undefined,
        bizNo: undefined,
        accountingDate: '2099-01-15',
        accountingStatus: 'MANUAL_SOURCE',
        accountingStatusLabel: '财务自录',
        reversalStatus: 'NONE',
        rolledBack: false,
        remark: null,
        voucherNo: 'MAN-209901-000001',
        voucherAccountingDate: '2099-01-15',
        debitAmount: '500.00',
        creditAmount: '500.00',
        netAmount: '0.00',
        diffTypes: [],
        businessValue: null,
        anchorValue: null,
        voucherValue: null,
        manualVoucher: true,
        createdBy: 'fin-01',
        reviewStatus: 'PENDING',
        ...over,
    };
}

function LocationProbe() {
    const location = useLocation();
    return <output data-testid="location-search">{location.search}</output>;
}

function renderPage(initialEntry = '/reports/reconciliation?eventId=101') {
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
                        <Route path="/reports/reconciliation" element={<ReconciliationPage />} />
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

describe('ReconciliationPage 业财对账页', () => {
    afterEach(() => {
        vi.unstubAllGlobals();
    });

    it('渲染行：状态中文、差异 Tag（提示项中性灰）、金额右对齐、手工凭证财务自录列', async () => {
        vi.stubGlobal(
            'fetch',
            vi.fn().mockImplementation(async (input: RequestInfo | URL) => {
                const url = String(input);
                if (url.includes('/api/v1/accounting-events?')) return jsonResponse(eventOptions);
                return jsonResponse(pageBody([
                    anchorRow(),
                    anchorRow({
                        targetRecordId: 202,
                        bizNo: 'PAY20261101002',
                        accountingStatus: 'NEW',
                        accountingStatusLabel: '未生成',
                        voucherNo: null,
                        voucherValue: null,
                        diffTypes: [{ type: 'AMOUNT_RULE_UNSUPPORTED', advisory: true }],
                    }),
                    manualRow(),
                ]));
            }),
        );

        renderPage();

        // 差异行 Tag（阻断差异红色语义 + 提示项中性灰）
        expect(await screen.findByText('目标与凭证金额不一致')).toBeInTheDocument();
        expect(screen.getByText('无法沿配置比对')).toBeInTheDocument();
        expect(screen.getByText('无法沿配置比对').className).not.toContain('ant-tag-error');
        expect(screen.getByText('目标与凭证金额不一致').className).toContain('ant-tag-error');
        // 状态列 StatusTag 字典中文
        expect(screen.getAllByText('已记账').length).toBeGreaterThanOrEqual(1);
        expect(screen.getByText('未生成')).toBeInTheDocument();
        // NEW 行未生成不伪装闭环：无正向凭证号则显示 —，金额右对齐渲染
        expect(screen.getAllByText('—').length).toBeGreaterThanOrEqual(2);
        expect(screen.getAllByTestId('amount-text').length).toBeGreaterThanOrEqual(3);
        // 手工凭证行：财务自录来源域（状态 label + 业务单号位 Tag）+ 录入人 + 复核状态（StatusTag 字典）
        expect(screen.getAllByText('财务自录').length).toBeGreaterThanOrEqual(2);
        expect(screen.getByText('fin-01')).toBeInTheDocument();
        expect(screen.getByText('待复核')).toBeInTheDocument();
        // 默认请求：eventId 随查询发送 + 服务端分页参数
        expect(fetchUrls()[0]).toContain('/api/v1/accounting-events?');
        expect(fetchUrls().some((u) => u.includes('/api/v1/reports/reconciliation?'))).toBe(true);
    }, 60000);

    it('未选事件时不发起对账查询并提示选择', async () => {
        vi.stubGlobal(
            'fetch',
            vi.fn().mockImplementation(async (input: RequestInfo | URL) => {
                const url = String(input);
                if (url.includes('/api/v1/accounting-events?')) return jsonResponse(eventOptions);
                return jsonResponse(pageBody([]));
            }),
        );

        renderPage('/reports/reconciliation');

        await screen.findByText('请先选择会计事件');
        // 无 eventId → 不请求对账端点
        expect(fetchUrls().some((u) => u.includes('/api/v1/reports/reconciliation?'))).toBe(false);
    }, 60000);

    it('筛选条件落地 URL：bizNo/批次/状态/差异类型/币种查询并回第 1 页；重置清空条件', async () => {
        vi.stubGlobal(
            'fetch',
            vi.fn().mockImplementation(async (input: RequestInfo | URL) => {
                const url = String(input);
                if (url.includes('/api/v1/accounting-events?')) return jsonResponse(eventOptions);
                return jsonResponse(pageBody([]));
            }),
        );
        const user = userEvent.setup();

        renderPage('/reports/reconciliation?eventId=101&page=2');

        await screen.findByPlaceholderText('精确匹配');
        await user.type(screen.getByLabelText('业务单号'), 'PAY20261101001');
        await user.type(screen.getByLabelText('批次 ID'), '1001');
        // 状态下拉（工具栏第 2 个 Select）：选择「未生成」
        await user.click(document.querySelectorAll('.ant-select-selector')[1] as HTMLElement);
        await user.click(await screen.findByText('未生成'));
        // 差异类型下拉（工具栏第 3 个 Select）：选择「借贷不平」
        await user.click(document.querySelectorAll('.ant-select-selector')[2] as HTMLElement);
        await user.click(await screen.findByText('借贷不平'));
        await user.type(screen.getByLabelText('币种'), 'CNY');
        await user.click(screen.getByRole('button', { name: '查 询' }));

        await vi.waitFor(() => {
            const search = screen.getByTestId('location-search').textContent ?? '';
            expect(search).toContain('bizNo=PAY20261101001');
            expect(search).toContain('batchId=1001');
            expect(search).toContain('status=NEW');
            expect(search).toContain('diffType=UNBALANCED');
            expect(search).toContain('currency=CNY');
            expect(search).not.toContain('page=2'); // 查询回到第 1 页（page=1 省略）
        });
        // 查询请求带筛选参数（batchId/status 随行发送）
        expect(
            fetchUrls().some(
                (u) =>
                    u.includes('bizNo=PAY20261101001') &&
                    u.includes('batchId=1001') &&
                    u.includes('status=NEW') &&
                    u.includes('diffType=UNBALANCED'),
            ),
        ).toBe(true);

        await user.click(screen.getByRole('button', { name: '重 置' }));
        await vi.waitFor(() => {
            const search = screen.getByTestId('location-search').textContent ?? '';
            expect(search).not.toContain('bizNo=');
            expect(search).not.toContain('batchId=');
            expect(search).not.toContain('status=');
            expect(search).not.toContain('diffType=');
            expect(search).not.toContain('currency=');
            expect(search).not.toContain('eventId='); // 重置一并清空事件选择
        });
    }, 60000);

    it('URL 同步可刷新：eventId 与日期范围随查询请求发送', async () => {
        vi.stubGlobal(
            'fetch',
            vi.fn().mockImplementation(async (input: RequestInfo | URL) => {
                const url = String(input);
                if (url.includes('/api/v1/accounting-events?')) return jsonResponse(eventOptions);
                return jsonResponse(pageBody([anchorRow()]));
            }),
        );

        renderPage('/reports/reconciliation?eventId=101&dateFrom=2099-01-01&dateTo=2099-01-31');

        await screen.findAllByText('PAY20261101001', {}, { timeout: 10000 });
        const url = fetchUrls().find((u) => u.includes('/api/v1/reports/reconciliation?'));
        expect(url).toContain('eventId=101');
        expect(url).toContain('dateFrom=2099-01-01');
        expect(url).toContain('dateTo=2099-01-31');
    }, 60000);

    it('服务端分页：URL pageSize 请求一致；翻页写入 URL page=2', async () => {
        vi.stubGlobal(
            'fetch',
            vi.fn().mockImplementation(async (input: RequestInfo | URL) => {
                const url = String(input);
                if (url.includes('/api/v1/accounting-events?')) return jsonResponse(eventOptions);
                return jsonResponse(pageBody([anchorRow()], 5));
            }),
        );
        const user = userEvent.setup();

        renderPage('/reports/reconciliation?eventId=101&pageSize=2');
        await vi.waitFor(() => {
            expect(fetchUrls().some((u) => u.includes('page=1') && u.includes('pageSize=2'))).toBe(true);
        });

        await screen.findAllByText('PAY20261101001', {}, { timeout: 10000 });
        await user.click(document.querySelector('.ant-pagination-next') as HTMLElement);
        await vi.waitFor(() => {
            const search = screen.getByTestId('location-search').textContent ?? '';
            expect(search).toContain('page=2');
        });
        expect(fetchUrls().some((u) => u.includes('page=2') && u.includes('pageSize=2'))).toBe(true);
    }, 60000);

    it('事件下拉：选项来自会计事件列表端点，选择后即时落地 URL', async () => {
        vi.stubGlobal(
            'fetch',
            vi.fn().mockImplementation(async (input: RequestInfo | URL) => {
                const url = String(input);
                if (url.includes('/api/v1/accounting-events?')) return jsonResponse(eventOptions);
                return jsonResponse(pageBody([]));
            }),
        );
        const user = userEvent.setup();

        renderPage('/reports/reconciliation');
        // 下拉打开后选择事件 → eventId 进 URL、对账查询发起
        await user.click(screen.getAllByRole('combobox')[0]);
        await user.click(await screen.findByText('EV-PAY 支付事件'));

        await vi.waitFor(() => {
            const search = screen.getByTestId('location-search').textContent ?? '';
            expect(search).toContain('eventId=101');
        });
        expect(fetchUrls().some((u) => u.includes('/api/v1/reports/reconciliation?'))).toBe(true);
    }, 60000);

    it('错误展示统一错误体（含 traceId）', async () => {
        vi.stubGlobal(
            'fetch',
            vi.fn().mockImplementation(async (input: RequestInfo | URL) => {
                const url = String(input);
                if (url.includes('/api/v1/accounting-events?')) return jsonResponse(eventOptions);
                return new Response(
                    JSON.stringify({ code: 'REPORT_RESULT_TOO_LARGE', message: '查询结果超过上限', traceId: 'trace-12' }),
                    { status: 422, headers: { 'Content-Type': 'application/json' } },
                );
            }),
        );

        renderPage();

        expect(await screen.findByText('REPORT_RESULT_TOO_LARGE', {}, { timeout: 10000 })).toBeInTheDocument();
        expect(screen.getByText(/trace-12/)).toBeInTheDocument();
    }, 60000);
});
