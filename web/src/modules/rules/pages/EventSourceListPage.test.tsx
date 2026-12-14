import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { render, screen, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { MemoryRouter, useLocation } from 'react-router-dom';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

import { ApiError, httpClient } from '@/api/client';
import EventSourceListPage from './EventSourceListPage';

// 保留 ApiError 真实实现（EventSourcePreviewDrawer 依赖 instanceof 判定错误形态），仅 mock httpClient
vi.mock('@/api/client', async (importOriginal) => {
  const actual = await importOriginal<typeof import('@/api/client')>();
  return {
    ...actual,
    httpClient: {
      get: vi.fn(),
      post: vi.fn(),
      put: vi.fn(),
      delete: vi.fn(),
    },
  };
});

const mockedGet = httpClient.get as unknown as ReturnType<typeof vi.fn>;
const mockedPost = httpClient.post as unknown as ReturnType<typeof vi.fn>;
const mockedPut = httpClient.put as unknown as ReturnType<typeof vi.fn>;
const mockedDelete = httpClient.delete as unknown as ReturnType<typeof vi.fn>;

const draftRow = {
  id: 1,
  code: 'ES-PAY-ORDER-DEFAULT',
  name: '付款单成交来源',
  description: null,
  sourceMode: 'TARGET_TABLE',
  targetType: 'PAY_ORDER',
  baseView: 'v_tgt_pay_order',
  filterGroupId: null,
  customSql: null,
  status: 'DRAFT',
  rowVersion: 0,
  createdAt: '2026-11-22T10:00:00+08:00',
  updatedAt: '2026-11-22T10:00:00+08:00',
};

const frozenRow = {
  ...draftRow,
  id: 2,
  code: 'ES-PAY-ORDER-FROZEN',
  name: '付款单冻结来源',
  status: 'FROZEN',
};

function LocationProbe() {
  const location = useLocation();
  return <output data-testid="location-search">{location.search}</output>;
}

function renderPage(initialEntry = '/rules/event-sources') {
  const queryClient = new QueryClient({ defaultOptions: { queries: { retry: false } } });
  return render(
    <QueryClientProvider client={queryClient}>
      <MemoryRouter initialEntries={[initialEntry]}>
        <EventSourceListPage />
        <LocationProbe />
      </MemoryRouter>
    </QueryClientProvider>,
  );
}

beforeEach(() => {
  mockedGet.mockReset();
  mockedPost.mockReset();
  mockedPut.mockReset();
  mockedDelete.mockReset();
  mockedGet.mockImplementation((path: string) => {
    if (path === '/api/v1/event-sources') {
      return Promise.resolve({ total: 2, page: 1, pageSize: 20, list: [draftRow, frozenRow] });
    }
    if (path === '/api/v1/filter-groups') {
      return Promise.resolve({
        total: 1,
        page: 1,
        pageSize: 200,
        list: [{ id: 11, code: 'PAY_SUCCESS', name: '成交筛选', logic: 'AND' }],
      });
    }
    if (path === '/api/v1/filter-fields') {
      return Promise.resolve([
        { id: 1, fieldName: 'amount', fieldType: 'DECIMAL', description: '金额（本位币）' },
      ]);
    }
    return Promise.reject(new Error(`未预期的请求 ${path}`));
  });
});

describe('EventSourceListPage 事件来源页', () => {
  afterEach(() => {
    window.localStorage.clear();
  });

  it('渲染事件来源列表：编码/名称/来源模式/状态与操作列', async () => {
    renderPage();

    expect(await screen.findByText('ES-PAY-ORDER-DEFAULT')).toBeInTheDocument();
    expect(screen.getByText('付款单成交来源')).toBeInTheDocument();
    expect(screen.getAllByText('目标表').length).toBeGreaterThan(0);
    expect(screen.getByText('草稿')).toBeInTheDocument();
    expect(screen.getByText('已冻结')).toBeInTheDocument();
    // DRAFT 行可冻结、FROZEN 行可解冻
    expect(screen.getByRole('button', { name: /冻\s*结/ })).toBeInTheDocument();
    expect(screen.getByRole('button', { name: /解\s*冻/ })).toBeInTheDocument();
  });

  it('查询条件编码写入 URL search params 并透传请求', async () => {
    const user = userEvent.setup();
    renderPage();
    await screen.findByText('ES-PAY-ORDER-DEFAULT');

    // 编码列启用表头排序后 th[aria-label="编码"] 与表单 label 同名，selector 限定输入框消歧
    await user.type(screen.getByLabelText('编码', { selector: 'input' }), 'ES-PAY');
    await user.click(screen.getByRole('button', { name: /查\s*询/ }));

    await vi.waitFor(() => {
      const search = screen.getByTestId('location-search').textContent ?? '';
      expect(search).toContain('code=ES-PAY');
      expect(mockedGet).toHaveBeenCalledWith(
        '/api/v1/event-sources',
        expect.objectContaining({ query: expect.objectContaining({ code: 'ES-PAY' }) }),
      );
    });
  });

  it('新建：默认目标表模式；切 SQL 视图出现受限 SQL；提交携带 requestId 与绑定身份并打开编辑抽屉', async () => {
    mockedPost.mockImplementation((path: string) => {
      if (path === '/api/v1/event-sources') return Promise.resolve(draftRow);
      return Promise.reject(new Error(`未预期的请求 ${path}`));
    });
    const user = userEvent.setup();
    renderPage();
    await screen.findByText('ES-PAY-ORDER-DEFAULT');

    await user.click(screen.getByRole('button', { name: /新建事件来源/ }));
    const dialog = await screen.findByRole('dialog');
    // 模式一默认：无受限 SQL 输入
    expect(within(dialog).queryByLabelText('受限 SQL')).not.toBeInTheDocument();

    // 切换 SQL 视图（antd Radio 按钮模式的隐藏 input 不可点，点击其 label 文本）
    await user.click(within(dialog).getByText('SQL 视图'));
    expect(await within(dialog).findByLabelText('受限 SQL')).toBeInTheDocument();
    await user.type(within(dialog).getByLabelText('受限 SQL'), 'SELECT a.* FROM v_tgt_pay_order a');

    // 选择基准目标类型与逻辑视图（antd Select 下拉交互；下拉选项与列表行文本重复时取 portal 中的最后一个）
    const comboboxes = within(dialog).getAllByRole('combobox');
    await user.click(comboboxes[0]);
    await user.click(await screen.findByText('PAY_ORDER（付款单）'));
    await user.click(comboboxes[1]);
    const baseViewOptions = await screen.findAllByText('v_tgt_pay_order');
    await user.click(baseViewOptions[baseViewOptions.length - 1]);

    // 表单字段 id 与列表查询表单同名字段冲突（label 关联歧义），改用唯一 placeholder 定位
    await user.type(within(dialog).getByPlaceholderText('如 ES-PAY-ORDER-DEFAULT'), 'ES-NEW');
    await user.type(within(dialog).getByPlaceholderText('如 付款单成交来源'), '新来源');
    await user.click(within(dialog).getByRole('button', { name: /创\s*建/ }));

    await vi.waitFor(() => {
      expect(mockedPost).toHaveBeenCalledWith(
        '/api/v1/event-sources',
        expect.objectContaining({
          body: expect.objectContaining({
            code: 'ES-NEW',
            name: '新来源',
            sourceMode: 'SQL_VIEW',
            targetType: 'PAY_ORDER',
            baseView: 'v_tgt_pay_order',
            customSql: 'SELECT a.* FROM v_tgt_pay_order a',
            requestId: expect.any(String),
          }),
        }),
      );
    });
    // 创建成功自动打开编辑抽屉
    expect(await screen.findByText('事件来源编辑 · ES-PAY-ORDER-DEFAULT')).toBeInTheDocument();
  });

  it('编辑抽屉：绑定身份只读展示；模式一显示条件组选择与字段解析；保存携带 rowVersion', async () => {
    mockedPut.mockResolvedValue(draftRow);
    const user = userEvent.setup();
    renderPage();
    await screen.findByText('ES-PAY-ORDER-DEFAULT');

    await user.click(screen.getByRole('button', { name: /编\s*辑/ }));
    expect(await screen.findByText('事件来源编辑 · ES-PAY-ORDER-DEFAULT')).toBeInTheDocument();

    // 绑定身份在 Descriptions 只读区展示（抽屉内容容器内查询，避免与列表列文本多命中）
    const drawerContent = document.querySelector('.ant-drawer-content') as HTMLElement;
    expect(drawerContent).not.toBeNull();
    expect(within(drawerContent).getAllByText('v_tgt_pay_order').length).toBeGreaterThan(0);
    expect(within(drawerContent).getByText('字段解析 · v_tgt_pay_order（只读）')).toBeInTheDocument();
    // 模式一：筛选条件组选择器存在
    expect(within(drawerContent).getByText('筛选条件组（可选）')).toBeInTheDocument();

    await user.click(screen.getByRole('button', { name: /保\s*存/ }));
    await vi.waitFor(() => {
      expect(mockedPut).toHaveBeenCalledWith(
        '/api/v1/event-sources/1',
        expect.objectContaining({
          body: expect.objectContaining({ name: '付款单成交来源', rowVersion: 0 }),
        }),
      );
    });
  });

  it('冻结前校验未过时页面展示错误明细', async () => {
    mockedPost.mockImplementation((path: string) => {
      if (path === '/api/v1/event-sources/1/validate') {
        return Promise.resolve({ valid: false, errors: ['筛选条件组不存在或已失效'] });
      }
      return Promise.reject(new Error(`未预期的请求 ${path}`));
    });
    const user = userEvent.setup();
    renderPage();
    await screen.findByText('ES-PAY-ORDER-DEFAULT');

    await user.click(screen.getByRole('button', { name: /校\s*验/ }));

    expect(await screen.findByText(/冻结前校验未通过 · ES-PAY-ORDER-DEFAULT/)).toBeInTheDocument();
    expect(screen.getByText('筛选条件组不存在或已失效')).toBeInTheDocument();
  });

  it('冻结：先二次确认，取消不请求；确认后调用 freeze 端点', async () => {
    const user = userEvent.setup();
    renderPage();
    await screen.findByText('ES-PAY-ORDER-DEFAULT');

    await user.click(screen.getByRole('button', { name: /冻\s*结/ }));
    expect(await screen.findByText(/确认冻结事件来源「ES-PAY-ORDER-DEFAULT/)).toBeInTheDocument();
    expect(screen.getByText('影响范围')).toBeInTheDocument();

    await user.click(screen.getByRole('button', { name: /取\s*消/ }));
    await vi.waitFor(() => {
      expect(screen.queryByText(/确认冻结事件来源/)).not.toBeInTheDocument();
    });
    expect(mockedPost).not.toHaveBeenCalled();

    // 重新打开并确认
    mockedPost.mockResolvedValue({ releaseId: 5, versionNo: 1, contentHash: 'a'.repeat(64) });
    await user.click(screen.getByRole('button', { name: /冻\s*结/ }));
    await screen.findByText(/确认冻结事件来源/);
    await user.click(screen.getByRole('button', { name: '确认冻结' }));

    await vi.waitFor(() => {
      expect(mockedPost).toHaveBeenCalledWith('/api/v1/event-sources/1/freeze', expect.anything());
    });
    expect(await screen.findByText(/冻结成功，快照 v1 已写入 rule_release/)).toBeInTheDocument();
  });

  it('解冻：FROZEN 行确认后调用 unfreeze 端点', async () => {
    mockedPost.mockResolvedValue(undefined);
    const user = userEvent.setup();
    renderPage();
    await screen.findByText('ES-PAY-ORDER-FROZEN');

    await user.click(screen.getByRole('button', { name: /解\s*冻/ }));
    expect(await screen.findByText(/确认解冻事件来源「ES-PAY-ORDER-FROZEN/)).toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: '确认解冻' }));

    await vi.waitFor(() => {
      expect(mockedPost).toHaveBeenCalledWith('/api/v1/event-sources/2/unfreeze', expect.anything());
    });
    expect(await screen.findByText(/解冻成功，已回到可编辑草稿/)).toBeInTheDocument();
  });

  it('样本预览抽屉：执行预览展示解析列与样本行及截断提示', async () => {
    mockedPost.mockImplementation((path: string) => {
      if (path === '/api/v1/event-sources/1/preview') {
        return Promise.resolve({
          columns: ['biz_no', 'amount'],
          rows: [
            ['P001', '100.00'],
            ['P002', '-36.00'],
          ],
          truncated: true,
        });
      }
      return Promise.reject(new Error(`未预期的请求 ${path}`));
    });
    const user = userEvent.setup();
    renderPage();
    await screen.findByText('ES-PAY-ORDER-DEFAULT');

    await user.click(screen.getAllByRole('button', { name: /样本预览/ })[0]);
    await user.click(await screen.findByTestId('preview-run'));

    // scroll.x 触发 antd 测量单元格复制列头文本，列头用 columnheader role 断言
    expect(await screen.findByRole('columnheader', { name: 'biz_no' })).toBeInTheDocument();
    expect(screen.getByRole('columnheader', { name: 'amount' })).toBeInTheDocument();
    expect(screen.getByText('P001')).toBeInTheDocument();
    expect(screen.getByText('-36.00')).toBeInTheDocument();
    expect(screen.getByText('结果已达返回行数上限，样本可能被截断')).toBeInTheDocument();
  });

  it('样本预览 422（受限 SQL 执行失败）展示统一错误体', async () => {
    // 预览端点 422 在客户端层抛 ApiError（统一错误体四字段由 ErrorAlert 完整展示）
    mockedPost.mockImplementation((path: string) => {
      if (path === '/api/v1/event-sources/1/preview') {
        return Promise.reject(
          new ApiError(422, {
            code: 'RULE_SQL_GUARD_VIOLATION',
            message: '受限 SQL 执行失败：语句超时',
            // details 为自由结构（契约未标注 schema，生成类型收窄为 Record<string, never>），测试侧断言放宽
            details: { maxRows: 20 } as unknown as Record<string, Record<string, never>>,
            traceId: 'trace-1',
          }),
        );
      }
      return Promise.reject(new Error(`未预期的请求 ${path}`));
    });
    const user = userEvent.setup();
    renderPage();
    await screen.findByText('ES-PAY-ORDER-DEFAULT');

    await user.click(screen.getAllByRole('button', { name: /样本预览/ })[0]);
    await user.click(await screen.findByTestId('preview-run'));

    expect(await screen.findByText(/受限 SQL 执行失败/)).toBeInTheDocument();
    expect(screen.getByText('RULE_SQL_GUARD_VIOLATION')).toBeInTheDocument();
    expect(screen.getByText('trace-1')).toBeInTheDocument();
  });

  it('排序三态写入 URL 并随列表请求发送（ADR-0010）', async () => {
    const user = userEvent.setup();
    renderPage();
    await screen.findByText('ES-PAY-ORDER-DEFAULT');

    // 第一次点击表头：升序（scroll.x + fixed 列时 rc-table 渲染主/固定两份列头，取第一份）
    await user.click(screen.getAllByRole('columnheader', { name: '编码' })[0]);
    await vi.waitFor(() => {
      const search = screen.getByTestId('location-search').textContent ?? '';
      expect(search).toContain('sortField=code');
      expect(search).toContain('sortOrder=asc');
      expect(mockedGet).toHaveBeenCalledWith(
        '/api/v1/event-sources',
        expect.objectContaining({
          query: expect.objectContaining({ sortField: 'code', sortOrder: 'asc' }),
        }),
      );
    });

    // 第二次点击：降序；第三次点击：取消排序 → 清两参
    await user.click(screen.getAllByRole('columnheader', { name: '编码' })[0]);
    await vi.waitFor(() => {
      expect(screen.getByTestId('location-search').textContent ?? '').toContain('sortOrder=desc');
    });
    await user.click(screen.getAllByRole('columnheader', { name: '编码' })[0]);
    await vi.waitFor(() => {
      const search = screen.getByTestId('location-search').textContent ?? '';
      expect(search).not.toContain('sortField');
      expect(search).not.toContain('sortOrder');
    });
  });

  it('排序变更页码归 1；非法 URL 排序值视为未排序（§8.7 / ADR-0010）', async () => {
    const user = userEvent.setup();
    renderPage('/rules/event-sources?page=2&sortField=evil');
    await screen.findByText('ES-PAY-ORDER-DEFAULT');

    // 白名单守卫：非法 sortField=evil 视为未排序，请求不携带排序参数
    await vi.waitFor(() => {
      expect(mockedGet).toHaveBeenCalledWith(
        '/api/v1/event-sources',
        expect.objectContaining({
          query: expect.not.objectContaining({ sortField: 'evil' }),
        }),
      );
    });

    await user.click(screen.getAllByRole('columnheader', { name: '编码' })[0]);
    await vi.waitFor(() => {
      const search = screen.getByTestId('location-search').textContent ?? '';
      expect(search).toContain('sortField=code');
      expect(search).not.toContain('page=2');
      expect(mockedGet).toHaveBeenLastCalledWith(
        '/api/v1/event-sources',
        expect.objectContaining({
          query: expect.objectContaining({ page: 1, sortField: 'code' }),
        }),
      );
    });
  });

  it('列设置：隐藏名称列并持久化；主标识列与操作列不可隐藏（§8.4）', async () => {
    const user = userEvent.setup();
    const first = renderPage();
    await screen.findByText('ES-PAY-ORDER-DEFAULT');

    await user.click(screen.getAllByRole('button', { name: '列设置' })[0]);
    expect(screen.getByRole('checkbox', { name: '编码' })).toBeDisabled();
    expect(screen.getByRole('checkbox', { name: '操作' })).toBeDisabled();

    await user.click(screen.getByRole('checkbox', { name: '名称' }));
    await vi.waitFor(() => {
      expect(screen.queryAllByRole('columnheader', { name: '名称' })).toHaveLength(0);
    });
    expect(window.localStorage.getItem('fmp4-cols.event-sources')).toContain('name');

    // 重新挂载后偏好保持
    first.unmount();
    renderPage();
    await screen.findByText('ES-PAY-ORDER-DEFAULT');
    expect(screen.queryAllByRole('columnheader', { name: '名称' })).toHaveLength(0);

    // 恢复默认：清空隐藏集并移除持久化键
    await user.click(screen.getAllByRole('button', { name: '列设置' })[0]);
    await user.click(screen.getByRole('button', { name: '恢复默认' }));
    await vi.waitFor(() => {
      expect(screen.queryAllByRole('columnheader', { name: '名称' }).length).toBeGreaterThan(0);
    });
    expect(window.localStorage.getItem('fmp4-cols.event-sources')).toBeNull();
  });

  it('空态两态之 no-data：无条件空引导新建（§8.6）', async () => {
    mockedGet.mockImplementation((path: string) => {
      if (path === '/api/v1/event-sources') {
        return Promise.resolve({ total: 0, page: 1, pageSize: 20, list: [] });
      }
      return Promise.reject(new Error(`未预期的请求 ${path}`));
    });
    const user = userEvent.setup();
    renderPage();

    expect(await screen.findByText('暂无数据')).toBeInTheDocument();
    // 引导动作接「新建事件来源」入口（页头 extra 与空态引导同名，DOM 顺序页头在前，取 [1]）
    const createButtons = screen.getAllByRole('button', { name: '新建事件来源' });
    expect(createButtons.length).toBe(2);
    await user.click(createButtons[1]);
    expect(await screen.findByRole('dialog')).toBeInTheDocument();
  });

  it('空态两态之 no-result：有筛选空提示「清空筛选条件」并触发重置（§8.6 / §8.3 D-R1）', async () => {
    mockedGet.mockImplementation((path: string) => {
      if (path === '/api/v1/event-sources') {
        return Promise.resolve({ total: 0, page: 1, pageSize: 20, list: [] });
      }
      return Promise.reject(new Error(`未预期的请求 ${path}`));
    });
    const user = userEvent.setup();
    renderPage('/rules/event-sources?code=ZZZ');

    expect(await screen.findByText('未找到符合条件的数据')).toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: '清空筛选条件' }));
    await vi.waitFor(() => {
      const search = screen.getByTestId('location-search').textContent ?? '';
      expect(search).not.toContain('code=');
    });
    // 重置后无条件 → 回到 no-data 态
    expect(await screen.findByText('暂无数据')).toBeInTheDocument();
  });
});
