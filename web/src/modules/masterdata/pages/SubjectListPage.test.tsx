import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { fireEvent, render, screen, waitFor, within } from '@testing-library/react';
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

    it('空树可渲染：接口返回空列表时显示 no-data 空态「暂无数据」', async () => {
        vi.stubGlobal('fetch', vi.fn().mockResolvedValue(jsonResponse([])));

        renderPage();

        expect(screen.getByRole('heading', { name: '科目管理' })).toBeInTheDocument();
        // 空态两态（§8.6）：无筛选条件空 → no-data，文案统一为「暂无数据」
        expect(await screen.findByText('暂无数据')).toBeInTheDocument();
    }, 60000);

    it('空态引导：no-data 引导动作接「新增科目」入口（§8.6）', async () => {
        vi.stubGlobal('fetch', vi.fn().mockResolvedValue(jsonResponse([])));
        const user = userEvent.setup();

        renderPage();
        expect(await screen.findByText('暂无数据')).toBeInTheDocument();

        // 引导按钮与筛选区主操作同名：getAllByRole 按 DOM 顺序，Panel 内引导按钮在后
        const createButtons = screen.getAllByRole('button', { name: '新增科目' });
        expect(createButtons.length).toBe(2);
        await user.click(createButtons[1]);
        expect(await screen.findByRole('dialog', undefined, { timeout: 10000 })).toBeInTheDocument();
    }, 60000);

    it('筛选无结果空态：no-result + 清空筛选条件触发重置（§8.6 / §8.3 D-R1）', async () => {
        vi.stubGlobal('fetch', vi.fn().mockResolvedValue(jsonResponse([])));
        const user = userEvent.setup();

        renderPage('/masterdata/subjects?code=9999');
        expect(await screen.findByText('未找到符合条件的数据')).toBeInTheDocument();

        await user.click(screen.getByRole('button', { name: '清空筛选条件' }));
        await vi.waitFor(() => {
            const search = screen.getByTestId('location-search').textContent ?? '';
            expect(search).not.toContain('code=9999');
        });
        // 重置后无条件 → 回到 no-data 态
        expect(await screen.findByText('暂无数据')).toBeInTheDocument();
    }, 60000);

    it('查询条件 code/name 写入 URL search params', async () => {
        vi.stubGlobal('fetch', vi.fn().mockResolvedValue(jsonResponse([])));
        const user = userEvent.setup();

        renderPage();

        expect(screen.getByPlaceholderText('模糊查询，如 RB039')).toBeInTheDocument();
        expect(screen.getByPlaceholderText('模糊查询，如 余额')).toBeInTheDocument();
        await user.type(screen.getByLabelText('科目编码'), '1001');
        await user.type(screen.getByLabelText('科目名称'), '现金');
        await user.click(screen.getByRole('button', { name: '查 询' }));

        // 查询后有筛选条件且空 → no-result 态（§8.6）
        expect(await screen.findByText('未找到符合条件的数据')).toBeInTheDocument();
        // CI 高并发下 URL 同步存在异步时序，用 waitFor 轮询而非同步断言
        await vi.waitFor(() => {
            const search = screen.getByTestId('location-search').textContent ?? '';
            expect(search).toContain('code=1001');
            expect(search).toContain('name=');
            expect(search).toContain(encodeURIComponent('现金'));
        });
    }, 60000);

    it('新增弹窗渲染科目字段且编码级别类别方向可编辑', async () => {
        vi.stubGlobal('fetch', vi.fn().mockResolvedValue(jsonResponse([])));
        const user = userEvent.setup();

        renderPage();

        await user.click(screen.getByRole('button', { name: '新增科目' }));

        const dialog = await screen.findByRole('dialog', undefined, { timeout: 10000 });
        expect(within(dialog).getByText('上级科目')).toBeInTheDocument();
        // jsdom 27 升级后：nwsapi 对 #id 选择器按文档级首个匹配判定作用域，且筛选栏
        // 与弹窗表单同名字段产生重复 id 会打断 label 关联；改用弹窗内唯一的 placeholder
        expect(within(dialog).getByPlaceholderText('本级编码段，如 01')).not.toBeDisabled();
        expect(within(dialog).getByPlaceholderText('如 库存现金')).toBeInTheDocument();
        expect(dialog.querySelector('.ant-select-disabled')).toBeNull();
        expect(within(dialog).queryByText('配置状态')).not.toBeInTheDocument();
    }, 60000);

    it('编辑弹窗禁用不可改项：编码/级别/类别/余额方向', async () => {
        vi.stubGlobal('fetch', vi.fn().mockResolvedValue(jsonResponse([subjectNode])));
        const user = userEvent.setup();

        renderPage();

        await screen.findByText('库存现金', undefined, { timeout: 10000 });
        await user.click(screen.getByRole('button', { name: '编辑' }));

        const dialog = await screen.findByRole('dialog', undefined, { timeout: 10000 });
        // 同上：重复 id 下 label 关联与 #id 选择器均不可靠，改用弹窗内唯一的 placeholder
        expect(within(dialog).getByPlaceholderText('本级编码段，如 01')).toBeDisabled();
        // 上级科目/级别/类别/余额方向 4 个选择器禁用；币种可编辑；编辑不再展示配置状态（状态由冻结/解冻端点变更）
        expect(dialog.querySelectorAll('.ant-select-disabled')).toHaveLength(4);
        expect(dialog.querySelectorAll('.ant-select:not(.ant-select-disabled)')).toHaveLength(1);
        expect(within(dialog).getByPlaceholderText('如 库存现金')).not.toBeDisabled();
        expect(within(dialog).queryByText('配置状态')).not.toBeInTheDocument();
    }, 60000);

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
        await screen.findByText('库存现金', undefined, { timeout: 10000 });

        await user.click(screen.getByRole('button', { name: '导入' }));

        const dialog = await screen.findByRole('dialog', undefined, { timeout: 10000 });
        expect(within(dialog).getByRole('button', { name: '下载模板' })).toBeInTheDocument();

        const fileInput = dialog.querySelector('input[type="file"]') as HTMLInputElement;
        const file = new File(['parentCode,code,name\n'], 'subjects.csv', { type: 'text/csv' });
        await user.upload(fileInput, file);

        expect(await screen.findByText('共 2 行：成功 1 行，失败 1 行', undefined, { timeout: 10000 })).toBeInTheDocument();
        expect(within(dialog).getByText('名称+币种重复：库存现金/CNY')).toBeInTheDocument();
    }, 60000);

    it('URL import=1 直接打开初始化导入弹窗（概览页入口直达）', async () => {
        vi.stubGlobal('fetch', vi.fn().mockResolvedValue(jsonResponse([])));

        renderPage('/masterdata/subjects?import=1');

        const dialog = await screen.findByRole('dialog', undefined, { timeout: 10000 });
        expect(within(dialog).getByText('初始化导入')).toBeInTheDocument();
        expect(within(dialog).getByRole('button', { name: '下载模板' })).toBeInTheDocument();
    }, 60000);

    it('冻结动作：先二次确认，取消不请求，确认后调用 freeze 端点', async () => {
        const fetchMock = vi.fn((input: RequestInfo | URL, init?: RequestInit) => {
            const url = String(input);
            const method = init?.method ?? 'GET';
            if (method === 'GET') {
                return Promise.resolve(jsonResponse([subjectNode]));
            }
            if (method === 'PUT' && url.includes('/subjects/1/freeze')) {
                return Promise.resolve(jsonResponse({ ...subjectNode, status: 'FROZEN', rowVersion: 1 }));
            }
            return Promise.resolve(jsonResponse({}, 204));
        });
        vi.stubGlobal('fetch', fetchMock);
        const user = userEvent.setup();

        renderPage();
        await screen.findByText('库存现金', undefined, { timeout: 10000 });

        await user.click(screen.getByRole('button', { name: '冻结' }));

        // 二次确认弹窗展示影响范围，未确认前不请求
        expect(await screen.findByText('确认冻结科目「1001 库存现金」？', undefined, { timeout: 10000 })).toBeInTheDocument();
        expect(screen.getByText(/冻结后科目内容不可变/)).toBeInTheDocument();
        expect(fetchMock).not.toHaveBeenCalledWith(expect.stringContaining('/freeze'), expect.anything());

        // 取消不触发
        await user.click(screen.getByRole('button', { name: '取 消' }));
        expect(fetchMock).not.toHaveBeenCalledWith(expect.stringContaining('/freeze'), expect.anything());

        // 再次打开并确认
        await user.click(screen.getByRole('button', { name: '冻结' }));
        await user.click(await screen.findByRole('button', { name: '确认执行' }));
        await waitFor(() => {
            expect(fetchMock).toHaveBeenCalledWith(
                expect.stringContaining('/api/v1/subjects/1/freeze'),
                expect.objectContaining({ method: 'PUT' }),
            );
        });
    }, 60000);

    it('解冻动作：FROZEN 科目展示解冻按钮，确认后调用 unfreeze 端点', async () => {
        const frozenSubject = { ...subjectNode, status: 'FROZEN', rowVersion: 1 };
        const fetchMock = vi.fn((input: RequestInfo | URL, init?: RequestInit) => {
            const url = String(input);
            const method = init?.method ?? 'GET';
            if (method === 'GET') {
                return Promise.resolve(jsonResponse([frozenSubject]));
            }
            if (method === 'PUT' && url.includes('/subjects/1/unfreeze')) {
                return Promise.resolve(jsonResponse({ ...frozenSubject, status: 'DRAFT', rowVersion: 2 }));
            }
            return Promise.resolve(jsonResponse({}, 204));
        });
        vi.stubGlobal('fetch', fetchMock);
        const user = userEvent.setup();

        renderPage();
        await screen.findByText('库存现金', undefined, { timeout: 10000 });

        await user.click(screen.getByRole('button', { name: '解冻' }));

        expect(await screen.findByText('确认解冻科目「1001 库存现金」？', undefined, { timeout: 10000 })).toBeInTheDocument();
        await user.click(screen.getByRole('button', { name: '确认执行' }));
        await waitFor(() => {
            expect(fetchMock).toHaveBeenCalledWith(
                expect.stringContaining('/api/v1/subjects/1/unfreeze'),
                expect.objectContaining({ method: 'PUT' }),
            );
        });
    }, 60000);

    it('删除动作：确认后调用 delete 端点且提示影响范围', async () => {
        const fetchMock = vi.fn((input: RequestInfo | URL, init?: RequestInit) => {
            const url = String(input);
            const method = init?.method ?? 'GET';
            if (method === 'GET') {
                return Promise.resolve(jsonResponse([subjectNode]));
            }
            if (method === 'DELETE' && url.includes('/subjects/1')) {
                return Promise.resolve(jsonResponse({}, 204));
            }
            return Promise.resolve(jsonResponse({}, 204));
        });
        vi.stubGlobal('fetch', fetchMock);
        const user = userEvent.setup();

        renderPage();
        await screen.findByText('库存现金', undefined, { timeout: 10000 });

        // 删除收进「更多操作」菜单，主操作区只保留高频动作
        await user.click(screen.getByRole('button', { name: '更多操作' }));
        await user.click(await screen.findByRole('menuitem', { name: '删除' }));

        expect(await screen.findByText('确认删除科目「1001 库存现金」？', undefined, { timeout: 10000 })).toBeInTheDocument();
        expect(screen.getByText(/将物理删除该科目/)).toBeInTheDocument();

        await user.click(screen.getByRole('button', { name: '确认删除' }));
        await waitFor(() => {
            expect(fetchMock).toHaveBeenCalledWith(
                expect.stringContaining('/api/v1/subjects/1'),
                expect.objectContaining({ method: 'DELETE' }),
            );
        });
    }, 60000);

    it('状态列展示科目状态：正常（成功色）/ 已冻结（警示色）', async () => {
        const frozenSubject = {
            ...subjectNode,
            id: 2,
            parentId: null,
            code: '2001',
            name: '应付账款',
            status: 'FROZEN',
            rowVersion: 1,
        };
        vi.stubGlobal('fetch', vi.fn().mockResolvedValue(jsonResponse([subjectNode, frozenSubject])));

        renderPage();

        await screen.findByText('库存现金', undefined, { timeout: 10000 });
        const tags = screen.getAllByTestId('status-tag');
        expect(tags).toHaveLength(2);
        expect(tags[0]).toHaveTextContent('正常');
        expect(tags[0].className).toContain('fmp4-badge--success');
        expect(tags[0].className).toContain('fmp4-badge--dot');
        expect(tags[1]).toHaveTextContent('已冻结');
        expect(tags[1].className).toContain('fmp4-badge--warning');
    }, 60000);

    it('状态筛选：URL 的 status 参数过滤科目树并保留命中链路', async () => {
        const frozenChild = {
            ...subjectNode,
            id: 2,
            parentId: 1,
            code: '100101',
            name: '冻结子科目',
            level: 2,
            status: 'FROZEN',
            rowVersion: 1,
        };
        const parent = { ...subjectNode, children: [frozenChild] };
        vi.stubGlobal('fetch', vi.fn().mockResolvedValue(jsonResponse([parent])));

        renderPage('/masterdata/subjects?status=FROZEN');

        // 子节点命中状态筛选时保留其祖先链路，非命中父级仍可见
        expect(await screen.findByText('库存现金', undefined, { timeout: 10000 })).toBeInTheDocument();
        expect(screen.getByText('冻结子科目')).toBeInTheDocument();
        expect(screen.getAllByTestId('status-tag').map((tag) => tag.textContent)).toEqual(['正常', '已冻结']);
    }, 60000);

    it('状态筛选：下拉选择「已冻结」并查询后写入 URL search params', async () => {
        vi.stubGlobal('fetch', vi.fn().mockResolvedValue(jsonResponse([subjectNode])));
        const user = userEvent.setup();

        renderPage();
        await screen.findByText('库存现金', undefined, { timeout: 10000 });

        const statusSelect = (screen.getByLabelText('状态') as HTMLElement).closest('.ant-select') as HTMLElement;
        fireEvent.mouseDown(statusSelect.querySelector('.ant-select-selector') as HTMLElement);
        fireEvent.click(await screen.findByText('已冻结', { selector: '.ant-select-item-option-content' }));
        await user.click(screen.getByRole('button', { name: '查 询' }));

        await waitFor(() => {
            expect(screen.getByTestId('location-search').textContent).toContain('status=FROZEN');
        });
        expect(await screen.findByText('未找到符合条件的数据')).toBeInTheDocument();
    }, 60000);

    it('全部折叠 / 全部展开切换树表展开态', async () => {
        const child = {
            ...subjectNode,
            id: 2,
            parentId: 1,
            code: '100101',
            name: '库存现金子目',
            level: 2,
            children: [],
        };
        vi.stubGlobal('fetch', vi.fn().mockResolvedValue(jsonResponse([{ ...subjectNode, children: [child] }])));
        const user = userEvent.setup();

        renderPage();
        expect(await screen.findByText('库存现金子目', undefined, { timeout: 10000 })).toBeInTheDocument();

        await user.click(screen.getByRole('button', { name: '全部折叠' }));
        await waitFor(() => {
            expect(screen.queryByText('库存现金子目')).not.toBeInTheDocument();
        });

        await user.click(screen.getByRole('button', { name: '全部展开' }));
        expect(await screen.findByText('库存现金子目')).toBeInTheDocument();
    }, 60000);
});
