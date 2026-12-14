import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { render, screen, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { MemoryRouter, useLocation } from 'react-router-dom';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

import { httpClient } from '@/api/client';
import AccountingEventListPage from './AccountingEventListPage';

// 保留 ApiError 真实实现（错误形态判定依赖 instanceof），仅 mock httpClient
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

const sourceRow = {
  id: 1,
  code: 'ES-PAY-ORDER-DEFAULT',
  name: '付款单成交来源',
  sourceMode: 'TARGET_TABLE',
  targetType: 'PAY_ORDER',
  baseView: 'v_tgt_pay_order',
  status: 'FROZEN',
};

const viewColumns = [
  { columnName: 'trans_date', dataType: 'date' },
  { columnName: 'biz_no', dataType: 'varchar' },
  { columnName: 'accounting_status', dataType: 'varchar' },
  { columnName: 'remark', dataType: 'text' },
  { columnName: 'target_id', dataType: 'bigint' },
  { columnName: 'order_no', dataType: 'varchar' },
];

const forwardFrozenRow = {
  id: 2,
  code: 'EV-PAY-FORWARD',
  name: '付款单正向（冻结）',
  eventSourceId: 1,
  accountingDateField: 'trans_date',
  accountingStatusField: 'accounting_status',
  remarkField: 'remark',
  bizNoField: 'biz_no',
  reverseBaseOriginal: false,
  status: 'FROZEN',
  rowVersion: 1,
  effectiveFrom: '2026-01-01',
};

const draftRow = {
  id: 10,
  code: 'EV-PAY-ORDER',
  name: '付款单成交入账',
  eventSourceId: 1,
  accountingDateField: 'trans_date',
  accountingStatusField: 'accounting_status',
  remarkField: 'remark',
  bizNoField: 'biz_no',
  reverseBaseOriginal: false,
  status: 'DRAFT',
  rowVersion: 0,
  effectiveFrom: '2026-01-01',
  subEvents: [
    {
      id: 100,
      accountingEventId: 10,
      name: '标准子事件',
      primaryKeyField: 'target_id',
      bizNoField: 'biz_no',
      dateField: 'trans_date',
      displayOrder: 0,
      rowVersion: 0,
    },
  ],
};

const reverseDraftRow = {
  id: 11,
  code: 'EV-PAY-CANCEL',
  name: '付款单取消冲销',
  eventSourceId: 1,
  accountingDateField: 'trans_date',
  accountingStatusField: 'accounting_status',
  remarkField: 'remark',
  bizNoField: 'biz_no',
  reverseBaseOriginal: true,
  forwardEventId: 2,
  reverseKeyBField: 'order_no',
  reverseKeyAField: 'biz_no',
  status: 'DRAFT',
  rowVersion: 0,
  effectiveFrom: '2026-01-01',
  subEvents: [],
};

function LocationProbe() {
  const location = useLocation();
  return <output data-testid="location-search">{location.search}</output>;
}

function renderPage(initialEntry = '/rules/accounting-events') {
  const queryClient = new QueryClient({ defaultOptions: { queries: { retry: false } } });
  return render(
    <QueryClientProvider client={queryClient}>
      <MemoryRouter initialEntries={[initialEntry]}>
        <AccountingEventListPage />
        <LocationProbe />
      </MemoryRouter>
    </QueryClientProvider>,
  );
}

function detailPath(id: number): string {
  return `/api/v1/accounting-events/${id}`;
}

beforeEach(() => {
  mockedGet.mockReset();
  mockedPost.mockReset();
  mockedPut.mockReset();
  mockedDelete.mockReset();
  mockedGet.mockImplementation((path: string) => {
    if (path === '/api/v1/accounting-events/view-columns') {
      // 视图列元数据端点（GET /accounting-events/view-columns?baseView=...）
      return Promise.resolve(viewColumns);
    }
    if (path === '/api/v1/accounting-events') {
      return Promise.resolve({
        total: 3,
        page: 1,
        pageSize: 20,
        list: [draftRow, reverseDraftRow, forwardFrozenRow],
      });
    }
    if (path === '/api/v1/event-sources') {
      return Promise.resolve({ total: 1, page: 1, pageSize: 200, list: [sourceRow] });
    }
    if (path === detailPath(10)) return Promise.resolve(draftRow);
    if (path === detailPath(11)) return Promise.resolve(reverseDraftRow);
    if (path === detailPath(2)) return Promise.resolve(forwardFrozenRow);
    if (path === `/api/v1/accounting-events/${10}/sub-events`) {
      return Promise.resolve(draftRow.subEvents);
    }
    return Promise.reject(new Error(`未预期的请求 ${path}`));
  });
});

describe('AccountingEventListPage 会计事件页', () => {
  afterEach(() => {
    window.localStorage.clear();
  });

  it('渲染会计事件列表：编码/名称/事件来源/类型/状态', async () => {
    renderPage();

    expect(await screen.findByText('EV-PAY-ORDER')).toBeInTheDocument();
    expect(screen.getByText('付款单成交入账')).toBeInTheDocument();
    // 多行引用同一来源，事件来源列重复出现
    expect(screen.getAllByText(/ES-PAY-ORDER-DEFAULT 付款单成交来源/).length).toBeGreaterThan(0);
    // 正向与冲销类型并列；状态多行重复
    expect(screen.getByText('冲销事件')).toBeInTheDocument();
    expect(screen.getAllByText('草稿').length).toBeGreaterThan(0);
    expect(screen.getByText('已冻结')).toBeInTheDocument();
  });

  it('新建：选来源后加载视图列并启用四件套下拉；提交携带 requestId 与绑定身份', async () => {
    mockedPost.mockImplementation((path: string) => {
      if (path === '/api/v1/accounting-events') return Promise.resolve(draftRow);
      return Promise.reject(new Error(`未预期的请求 ${path}`));
    });
    const user = userEvent.setup();
    renderPage();
    await screen.findByText('EV-PAY-ORDER');

    await user.click(screen.getByRole('button', { name: /新建会计事件/ }));
    const dialog = await screen.findByRole('dialog');

    // 未选来源时四件套禁用
    const comboboxes = within(dialog).getAllByRole('combobox');
    expect(comboboxes).toHaveLength(5);
    const entryComboboxes = comboboxes.slice(1);
    for (const combobox of entryComboboxes) {
      expect(combobox.closest('.ant-select')).toHaveClass('ant-select-disabled');
    }

    /** 在当前打开的下拉容器中点击选项（多个下拉共享 options，避免全局多命中） */
    const pickOption = async (text: string | RegExp) => {
      const dropdown = await vi.waitFor(() => {
        const el = document.querySelector('.ant-select-dropdown:not(.ant-select-dropdown-hidden)');
        expect(el).not.toBeNull();
        return el as HTMLElement;
      });
      await user.click(await within(dropdown).findByText(text));
    };

    // 选择事件来源
    await user.click(comboboxes[0]);
    await pickOption(/ES-PAY-ORDER-DEFAULT 付款单成交来源/);
    expect(mockedGet).toHaveBeenCalledWith(
      '/api/v1/accounting-events/view-columns',
      expect.objectContaining({ query: expect.objectContaining({ baseView: 'v_tgt_pay_order' }) }),
    );

    // 四件套从元数据下拉选择（选来源后启用；每次重新抓取 combobox 引用）
    const entryLabels = ['入账日期字段', '入账状态字段', '账务信息字段', '单据编码字段'];
    const entryValues = ['trans_date（date）', 'accounting_status（varchar）', 'remark（text）', 'biz_no（varchar）'];
    for (let i = 0; i < entryValues.length; i += 1) {
      const entryCombobox = (await within(dialog).findAllByRole('combobox'))[i + 1];
      await user.click(entryCombobox);
      await pickOption(entryValues[i]);
    }
    expect(within(dialog).getByLabelText(entryLabels[0])).not.toBeDisabled();

    await user.type(within(dialog).getByPlaceholderText('如 EV-PAY-ORDER'), 'EV-NEW');
    await user.type(within(dialog).getByPlaceholderText('如 付款单成交入账'), '新事件');

    // 有效期开始日期（rc-picker input 键入 + Enter 确认；测试环境无 ConfigProvider，placeholder 为英文）
    const startInput = within(dialog).getByPlaceholderText('Start date') as HTMLInputElement;
    await user.type(startInput, '2026-01-01{Enter}');

    await user.click(within(dialog).getByRole('button', { name: /创\s*建/ }));

    await vi.waitFor(() => {
      expect(mockedPost).toHaveBeenCalledWith(
        '/api/v1/accounting-events',
        expect.objectContaining({
          body: expect.objectContaining({
            code: 'EV-NEW',
            name: '新事件',
            eventSourceId: 1,
            accountingDateField: 'trans_date',
            accountingStatusField: 'accounting_status',
            remarkField: 'remark',
            bizNoField: 'biz_no',
            effectiveFrom: '2026-01-01',
            requestId: expect.any(String),
          }),
        }),
      );
    });
    // 创建成功自动打开编辑抽屉
    expect(await screen.findByText('会计事件编辑 · EV-PAY-ORDER')).toBeInTheDocument();
  });

  it('编辑抽屉：绑定身份只读、子事件表格行渲染；保存携带 rowVersion 且正向事件不携带冲销属性', async () => {
    mockedPut.mockResolvedValue(draftRow);
    const user = userEvent.setup();
    renderPage();
    await screen.findByText('EV-PAY-ORDER');

    await user.click(screen.getAllByRole('button', { name: /编\s*辑/ })[0]);
    const drawerContent = document.querySelector('.ant-drawer-content') as HTMLElement;
    expect(await within(drawerContent).findByText('会计事件编辑 · EV-PAY-ORDER')).toBeInTheDocument();
    expect(within(drawerContent).getByText('v_tgt_pay_order')).toBeInTheDocument();
    // 子事件表格行渲染
    expect(within(drawerContent).getByText('标准子事件')).toBeInTheDocument();

    await user.click(within(drawerContent).getByRole('button', { name: /保\s*存/ }));
    await vi.waitFor(() => {
      expect(mockedPut).toHaveBeenCalledWith(
        detailPath(10),
        expect.objectContaining({
          body: expect.objectContaining({
            name: '付款单成交入账',
            reverseBaseOriginal: false,
            rowVersion: 0,
            effectiveFrom: '2026-01-01',
          }),
        }),
      );
      const body = JSON.parse(JSON.stringify((mockedPut.mock.calls[0][1] as { body: Record<string, unknown> }).body)) as Record<string, unknown>;
      expect(body).not.toHaveProperty('forwardEventId');
      expect(body).not.toHaveProperty('reverseKeyAField');
      expect(body).not.toHaveProperty('reverseKeyBField');
    });
  });

  it('冲销事件编辑：三属性展示、正向事件引用仅列已冻结事件、A 侧字段来自正向事件视图', async () => {
    mockedPut.mockResolvedValue(reverseDraftRow);
    const user = userEvent.setup();
    renderPage();
    await screen.findByText('EV-PAY-CANCEL');

    await user.click(screen.getAllByRole('button', { name: /编\s*辑/ })[1]);
    const drawerContent = document.querySelector('.ant-drawer-content') as HTMLElement;
    expect(await within(drawerContent).findByText('冲销三属性（§6.5）')).toBeInTheDocument();
    // 冲销事件不配置分类/分录规则的说明
    expect(within(drawerContent).getByText(/冲销事件不配置分类\/分录规则/)).toBeInTheDocument();
    // 正向事件详情与视图列请求发出（A 侧字段下拉数据源）
    await vi.waitFor(() => {
      expect(mockedGet).toHaveBeenCalledWith(detailPath(2));
      expect(mockedGet).toHaveBeenCalledWith(
        '/api/v1/accounting-events/view-columns',
        expect.objectContaining({ query: expect.objectContaining({ baseView: 'v_tgt_pay_order' }) }),
      );
    });

    await user.click(within(drawerContent).getByRole('button', { name: /保\s*存/ }));
    await vi.waitFor(() => {
      expect(mockedPut).toHaveBeenCalledWith(
        detailPath(11),
        expect.objectContaining({
          body: expect.objectContaining({
            reverseBaseOriginal: true,
            forwardEventId: 2,
            reverseKeyBField: 'order_no',
            reverseKeyAField: 'biz_no',
            rowVersion: 0,
          }),
        }),
      );
    });
  });

  it('子事件添加：表格行编辑弹窗提交并刷新事件详情', async () => {
    mockedPost.mockImplementation((path: string) => {
      if (path === detailPath(10) + '/sub-events') {
        return Promise.resolve({ id: 101, accountingEventId: 10, name: '退款子事件', rowVersion: 0 });
      }
      return Promise.reject(new Error(`未预期的请求 ${path}`));
    });
    const user = userEvent.setup();
    renderPage();
    await screen.findByText('EV-PAY-ORDER');

    await user.click(screen.getAllByRole('button', { name: /编\s*辑/ })[0]);
    const drawerContent = document.querySelector('.ant-drawer-content') as HTMLElement;
    await within(drawerContent).findByText('标准子事件');

    await user.click(within(drawerContent).getByRole('button', { name: /添加子事件/ }));
    // 编辑抽屉（role=dialog）与子事件 Modal 并存，且 Card 按钮与 Modal 标题同名，按 title 容器定位
    const modalRoot = (await screen.findByText('添加子事件', { selector: '.ant-modal-title' })).closest(
      '.ant-modal',
    ) as HTMLElement;
    expect(modalRoot).not.toBeNull();
    await user.type(within(modalRoot).getByPlaceholderText('如 付款单成交-标准'), '退款子事件');

    const comboboxes = within(modalRoot).getAllByRole('combobox');
    /** 在当前打开的下拉容器中点击选项 */
    const pickSubOption = async (text: string | RegExp) => {
      const dropdown = await vi.waitFor(() => {
        const el = document.querySelector('.ant-select-dropdown:not(.ant-select-dropdown-hidden)');
        expect(el).not.toBeNull();
        return el as HTMLElement;
      });
      await user.click(await within(dropdown).findByText(text));
    };
    // 主键字段 / 公司段（可空，跳过）/ 单据号 / 日期：combobox 顺序为 primaryKey, company, bizNo, date
    await user.click(comboboxes[0]);
    await pickSubOption(/target_id（bigint）/);
    await user.click(comboboxes[2]);
    await pickSubOption(/biz_no（varchar）/);
    await user.click(comboboxes[3]);
    await pickSubOption(/trans_date（date）/);

    await user.click(within(modalRoot).getByRole('button', { name: /保\s*存/ }));

    await vi.waitFor(() => {
      expect(mockedPost).toHaveBeenCalledWith(
        detailPath(10) + '/sub-events',
        expect.objectContaining({
          body: expect.objectContaining({
            name: '退款子事件',
            primaryKeyField: 'target_id',
            bizNoField: 'biz_no',
            dateField: 'trans_date',
          }),
        }),
      );
    });
    // 保存成功后刷新事件详情（GET detail 再次调用）
    await vi.waitFor(() => {
      const detailCalls = mockedGet.mock.calls.filter(([path]) => path === detailPath(10));
      expect(detailCalls.length).toBeGreaterThanOrEqual(2);
    });
  });

  it('子事件删除：危险确认，取消不请求，确认后调用删除端点', async () => {
    mockedDelete.mockResolvedValue(undefined);
    const user = userEvent.setup();
    renderPage();
    await screen.findByText('EV-PAY-ORDER');

    await user.click(screen.getAllByRole('button', { name: /编\s*辑/ })[0]);
    const drawerContent = document.querySelector('.ant-drawer-content') as HTMLElement;
    await within(drawerContent).findByText('标准子事件');

    await user.click(within(drawerContent).getByRole('button', { name: /删\s*除/ }));
    expect(await screen.findByText(/确认删除子事件「标准子事件」/)).toBeInTheDocument();
    expect(mockedDelete).not.toHaveBeenCalled();

    mockedDelete.mockResolvedValue(undefined);
    await user.click(screen.getByRole('button', { name: '确认删除' }));
    await vi.waitFor(() => {
      expect(mockedDelete).toHaveBeenCalledWith(detailPath(10) + '/sub-events/100');
    });
  });

  it('冻结与解冻：先二次确认，确认后调用对应端点', async () => {
    const user = userEvent.setup();
    renderPage();
    await screen.findByText('EV-PAY-ORDER');

    // 冻结（DRAFT 行）：取消不请求
    await user.click(screen.getAllByRole('button', { name: /冻\s*结/ })[0]);
    expect(await screen.findByText(/确认冻结会计事件「EV-PAY-ORDER/)).toBeInTheDocument();
    expect(mockedPost).not.toHaveBeenCalled();
    await user.click(screen.getByRole('button', { name: /取\s*消/ }));
    await vi.waitFor(() => {
      expect(screen.queryByText(/确认冻结会计事件/)).not.toBeInTheDocument();
    });

    // 确认冻结
    mockedPost.mockImplementation((path: string) => {
      if (path === '/api/v1/accounting-events/10/freeze') {
        return Promise.resolve({ releaseId: 9, versionNo: 1, contentHash: 'a'.repeat(64) });
      }
      if (path === '/api/v1/accounting-events/2/unfreeze') {
        return Promise.resolve(undefined);
      }
      return Promise.reject(new Error(`未预期的请求 ${path}`));
    });
    await user.click(screen.getAllByRole('button', { name: /冻\s*结/ })[0]);
    await screen.findByText(/确认冻结会计事件/);
    await user.click(screen.getByRole('button', { name: '确认冻结' }));
    await vi.waitFor(() => {
      expect(mockedPost).toHaveBeenCalledWith('/api/v1/accounting-events/10/freeze', expect.anything());
    });
    expect(await screen.findByText(/冻结成功，快照 v1 已写入 rule_release/)).toBeInTheDocument();

    // 解冻（FROZEN 行）
    await user.click(screen.getByRole('button', { name: /解\s*冻/ }));
    await screen.findByText(/确认解冻会计事件「EV-PAY-FORWARD/);
    await user.click(screen.getByRole('button', { name: '确认解冻' }));
    await vi.waitFor(() => {
      expect(mockedPost).toHaveBeenCalledWith('/api/v1/accounting-events/2/unfreeze', expect.anything());
    });
    expect(await screen.findByText(/解冻成功，已回到可编辑草稿/)).toBeInTheDocument();
  }, 120000); // 全文件顺序运行时 AntD 组件测试整体偏慢，冻结/解冻两段交互显式放宽超时

  it('冻结前校验未过时展示错误明细', async () => {
    mockedPost.mockImplementation((path: string) => {
      if (path === '/api/v1/accounting-events/10/validate') {
        return Promise.resolve({
          valid: false,
          errors: ['同一子事件的分类条件无法确定唯一分类', '单据编码字段缺失'],
        });
      }
      return Promise.reject(new Error(`未预期的请求 ${path}`));
    });
    const user = userEvent.setup();
    renderPage();
    await screen.findByText('EV-PAY-ORDER');

    await user.click(screen.getAllByRole('button', { name: /校\s*验/ })[0]);

    expect(await screen.findByText(/冻结前校验未通过 · EV-PAY-ORDER/)).toBeInTheDocument();
    expect(screen.getByText('同一子事件的分类条件无法确定唯一分类')).toBeInTheDocument();
    expect(screen.getByText('单据编码字段缺失')).toBeInTheDocument();
  });

  it('排序三态写入 URL 并随列表请求发送（ADR-0010）', async () => {
    const user = userEvent.setup();
    renderPage();
    await screen.findByText('EV-PAY-ORDER');

    // 第一次点击表头：升序（scroll.x + fixed 列时 rc-table 渲染主/固定两份列头，取第一份）
    await user.click(screen.getAllByRole('columnheader', { name: '编码' })[0]);
    await vi.waitFor(() => {
      const search = screen.getByTestId('location-search').textContent ?? '';
      expect(search).toContain('sortField=code');
      expect(search).toContain('sortOrder=asc');
      expect(mockedGet).toHaveBeenCalledWith(
        '/api/v1/accounting-events',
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
    renderPage('/rules/accounting-events?page=2&sortField=evil');
    await screen.findByText('EV-PAY-ORDER');

    // 白名单守卫：非法 sortField=evil 视为未排序，请求不携带排序参数
    await vi.waitFor(() => {
      expect(mockedGet).toHaveBeenCalledWith(
        '/api/v1/accounting-events',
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
        '/api/v1/accounting-events',
        expect.objectContaining({
          query: expect.objectContaining({ page: 1, sortField: 'code' }),
        }),
      );
    });
  });

  it('列设置：隐藏名称列并持久化；主标识列与操作列不可隐藏（§8.4）', async () => {
    const user = userEvent.setup();
    const first = renderPage();
    await screen.findByText('EV-PAY-ORDER');

    await user.click(screen.getAllByRole('button', { name: '列设置' })[0]);
    expect(screen.getByRole('checkbox', { name: '编码' })).toBeDisabled();
    expect(screen.getByRole('checkbox', { name: '操作' })).toBeDisabled();

    await user.click(screen.getByRole('checkbox', { name: '名称' }));
    await vi.waitFor(() => {
      expect(screen.queryAllByRole('columnheader', { name: '名称' })).toHaveLength(0);
    });
    expect(window.localStorage.getItem('fmp4-cols.accounting-events')).toContain('name');

    // 重新挂载后偏好保持
    first.unmount();
    renderPage();
    await screen.findByText('EV-PAY-ORDER');
    expect(screen.queryAllByRole('columnheader', { name: '名称' })).toHaveLength(0);

    // 恢复默认：清空隐藏集并移除持久化键
    await user.click(screen.getAllByRole('button', { name: '列设置' })[0]);
    await user.click(screen.getByRole('button', { name: '恢复默认' }));
    await vi.waitFor(() => {
      expect(screen.queryAllByRole('columnheader', { name: '名称' }).length).toBeGreaterThan(0);
    });
    expect(window.localStorage.getItem('fmp4-cols.accounting-events')).toBeNull();
  });

  it('空态两态之 no-data：无条件空引导新建（§8.6）', async () => {
    mockedGet.mockImplementation((path: string) => {
      if (path === '/api/v1/accounting-events') {
        return Promise.resolve({ total: 0, page: 1, pageSize: 20, list: [] });
      }
      if (path === '/api/v1/event-sources') {
        return Promise.resolve({ total: 1, page: 1, pageSize: 200, list: [sourceRow] });
      }
      if (path === '/api/v1/accounting-events/view-columns') {
        return Promise.resolve(viewColumns);
      }
      return Promise.reject(new Error(`未预期的请求 ${path}`));
    });
    const user = userEvent.setup();
    renderPage();

    expect(await screen.findByText('暂无数据')).toBeInTheDocument();
    // 引导动作接「新建会计事件」入口（页头 extra 与空态引导同名，DOM 顺序页头在前，取 [1]）
    const createButtons = screen.getAllByRole('button', { name: '新建会计事件' });
    expect(createButtons.length).toBe(2);
    await user.click(createButtons[1]);
    expect(await screen.findByRole('dialog')).toBeInTheDocument();
  });

  it('空态两态之 no-result：有筛选空提示「清空筛选条件」并触发重置（§8.6 / §8.3 D-R1）', async () => {
    mockedGet.mockImplementation((path: string) => {
      if (path === '/api/v1/accounting-events') {
        return Promise.resolve({ total: 0, page: 1, pageSize: 20, list: [] });
      }
      if (path === '/api/v1/event-sources') {
        return Promise.resolve({ total: 1, page: 1, pageSize: 200, list: [sourceRow] });
      }
      if (path === '/api/v1/accounting-events/view-columns') {
        return Promise.resolve(viewColumns);
      }
      return Promise.reject(new Error(`未预期的请求 ${path}`));
    });
    const user = userEvent.setup();
    renderPage('/rules/accounting-events?code=ZZZ');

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
