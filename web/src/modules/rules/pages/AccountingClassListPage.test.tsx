import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { render, screen, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { MemoryRouter, useLocation } from 'react-router-dom';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

import { httpClient } from '@/api/client';
import AccountingClassListPage from './AccountingClassListPage';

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

const forwardEvent = {
  id: 2,
  code: 'EV-PAY-FORWARD',
  name: '付款单正向（冻结）',
  eventSourceId: 1,
  reverseBaseOriginal: false,
  status: 'FROZEN',
  rowVersion: 1,
  effectiveFrom: '2026-01-01',
  subEvents: [
    { id: 100, accountingEventId: 2, name: '标准子事件', primaryKeyField: 'target_id', bizNoField: 'biz_no', dateField: 'trans_date', displayOrder: 0, rowVersion: 0 },
  ],
};

const reverseEvent = {
  id: 3,
  code: 'EV-PAY-CANCEL',
  name: '付款单取消冲销',
  eventSourceId: 1,
  reverseBaseOriginal: true,
  status: 'DRAFT',
  rowVersion: 0,
  effectiveFrom: '2026-01-01',
  subEvents: [],
};

const voucherTemplate = {
  id: 1,
  code: 'PAY_VOUCHER',
  name: '付款凭证表',
  status: 'FROZEN',
  rowVersion: 1,
};

const voucherFields = [
  { id: 1, templateId: 1, fieldCode: 'ACCOUNT', fieldName: '科目', fieldType: 'CHAR', required: true, rowVersion: 0 },
  { id: 2, templateId: 1, fieldCode: 'VALUE1', fieldName: '金额', fieldType: 'DECIMAL', required: true, rowVersion: 0 },
  { id: 3, templateId: 1, fieldCode: 'SUMMARY', fieldName: '摘要', fieldType: 'CHAR', required: false, rowVersion: 0 },
];

const mappingRow = { id: 5, code: 'MAP-PAY-STD', name: '付款标准映射', status: 'FROZEN' };

const filterGroupRow = { id: 11, code: 'PAY_SUCCESS', name: '成交筛选', logic: 'AND' };

const ruleRow = {
  id: 20,
  accountingClassId: 10,
  code: 'RULE-STD-01',
  name: '标准分录-主表行',
  displayOrder: 10,
  status: 'DRAFT',
  rowVersion: 0,
  effectiveFrom: '2026-01-01',
};

const ruleFields = [
  { id: 30, accountingRuleId: 20, voucherFieldCode: 'VALUE1', valueMethod: 'SOURCE_FIELD', sourceField: 'amount', concatOrder: 0, rowVersion: 0 },
  { id: 31, accountingRuleId: 20, voucherFieldCode: 'ACCOUNT', valueMethod: 'MAPPING', mappingDefId: 5, concatOrder: 0, rowVersion: 0 },
];

const classRow = {
  id: 10,
  code: 'CLS-PAY-STANDARD',
  name: '付款单标准场景',
  accountingEventId: 2,
  subEventId: 100,
  voucherTemplateId: 1,
  filterGroupId: 11,
  status: 'DRAFT',
  rowVersion: 0,
  effectiveFrom: '2026-01-01',
};

function classDetailPath(id: number): string {
  return `/api/v1/accounting-classes/${id}`;
}

function LocationProbe() {
  const location = useLocation();
  return <output data-testid="location-search">{location.search}</output>;
}

function renderPage(initialEntry = '/rules/accounting-classes') {
  const queryClient = new QueryClient({ defaultOptions: { queries: { retry: false } } });
  return render(
    <QueryClientProvider client={queryClient}>
      <MemoryRouter initialEntries={[initialEntry]}>
        <AccountingClassListPage />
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
    if (path === '/api/v1/accounting-classes/view-columns') {
      return Promise.resolve([
        { columnName: 'amount', dataType: 'numeric' },
        { columnName: 'biz_no', dataType: 'varchar' },
        { columnName: 'target_id', dataType: 'bigint' },
      ]);
    }
    if (path === '/api/v1/accounting-classes') {
      return Promise.resolve({ total: 1, page: 1, pageSize: 20, list: [classRow] });
    }
    if (path === classDetailPath(10)) return Promise.resolve(classRow);
    if (path === classDetailPath(10) + '/rules') return Promise.resolve([ruleRow]);
    if (path === classDetailPath(10) + '/rules/20/fields') return Promise.resolve(ruleFields);
    if (path === '/api/v1/accounting-events/view-columns') {
      return Promise.resolve([
        { columnName: 'amount', dataType: 'numeric' },
        { columnName: 'biz_no', dataType: 'varchar' },
      ]);
    }
    if (path === '/api/v1/accounting-events') {
      return Promise.resolve({ total: 2, page: 1, pageSize: 200, list: [forwardEvent, reverseEvent] });
    }
    if (path === '/api/v1/accounting-events/2') return Promise.resolve(forwardEvent);
    if (path === '/api/v1/event-sources') {
      return Promise.resolve({ total: 1, page: 1, pageSize: 200, list: [sourceRow] });
    }
    if (path === '/api/v1/voucher-templates') {
      return Promise.resolve({ total: 1, page: 1, pageSize: 200, list: [voucherTemplate] });
    }
    if (path === '/api/v1/voucher-templates/1/fields') return Promise.resolve(voucherFields);
    if (path === '/api/v1/mappings') {
      return Promise.resolve({ total: 1, page: 1, pageSize: 200, list: [mappingRow] });
    }
    if (path === '/api/v1/filter-groups') {
      return Promise.resolve({ total: 1, page: 1, pageSize: 200, list: [filterGroupRow] });
    }
    return Promise.reject(new Error(`未预期的请求 ${path}`));
  });
});

describe('AccountingClassListPage 会计分类页', () => {
  afterEach(() => {
    window.localStorage.clear();
  });

  it('渲染分类列表：编码/名称/所属事件/子事件/凭证表/状态', async () => {
    renderPage();

    expect(await screen.findByText('CLS-PAY-STANDARD')).toBeInTheDocument();
    expect(screen.getByText(/EV-PAY-FORWARD 付款单正向/)).toBeInTheDocument();
    expect(screen.getByText('标准子事件')).toBeInTheDocument();
    expect(screen.getByText(/PAY_VOUCHER 付款凭证表/)).toBeInTheDocument();
    expect(screen.getByText('草稿')).toBeInTheDocument();
    // 编辑/校验/复制/停用/删除操作列（DRAFT 行）
    expect(screen.getByRole('button', { name: /编\s*辑/ })).toBeInTheDocument();
    expect(screen.getByRole('button', { name: /校\s*验/ })).toBeInTheDocument();
    expect(screen.getByRole('button', { name: /停\s*用/ })).toBeInTheDocument();
  });

  it('新建：冲销事件不出现分类配置入口；选事件联动子事件；提交携带 requestId 与绑定身份', async () => {
    mockedPost.mockImplementation((path: string) => {
      if (path === '/api/v1/accounting-classes') return Promise.resolve(classRow);
      return Promise.reject(new Error(`未预期的请求 ${path}`));
    });
    const user = userEvent.setup();
    renderPage();
    await screen.findByText('CLS-PAY-STANDARD');

    await user.click(screen.getByRole('button', { name: /新建会计分类/ }));
    const dialog = await screen.findByRole('dialog');

    // 冲销事件不出现在事件下拉（前端约束，与后端双重）
    const eventCombobox = within(dialog).getAllByRole('combobox')[0];
    await user.click(eventCombobox);
    const dropdown = await vi.waitFor(() => {
      const el = document.querySelector('.ant-select-dropdown:not(.ant-select-dropdown-hidden)');
      expect(el).not.toBeNull();
      return el as HTMLElement;
    });
    expect(within(dropdown).getByText(/EV-PAY-FORWARD 付款单正向/)).toBeInTheDocument();
    expect(within(dropdown).queryByText(/EV-PAY-CANCEL/)).not.toBeInTheDocument();

    // 选事件联动子事件
    await user.click(within(dropdown).getByText(/EV-PAY-FORWARD 付款单正向/));
    const subCombobox = (await within(dialog).findAllByRole('combobox'))[1];
    await user.click(subCombobox);
    const subDropdown = await vi.waitFor(() => {
      const el = document.querySelector('.ant-select-dropdown:not(.ant-select-dropdown-hidden)');
      expect(el).not.toBeNull();
      return el as HTMLElement;
    });
    await user.click(within(subDropdown).getByText('标准子事件'));

    // 凭证表（限定当前可见下拉，避免与已选标签多元素命中）
    const voucherCombobox = (await within(dialog).findAllByRole('combobox'))[2];
    await user.click(voucherCombobox);
    const voucherDropdown = await vi.waitFor(() => {
      const el = document.querySelector('.ant-select-dropdown:not(.ant-select-dropdown-hidden)');
      expect(el).not.toBeNull();
      return el as HTMLElement;
    });
    await user.click(within(voucherDropdown).getByText(/PAY_VOUCHER 付款凭证表/));

    await user.type(within(dialog).getByPlaceholderText('如 CLS-PAY-STANDARD'), 'CLS-NEW');
    await user.type(within(dialog).getByPlaceholderText('如 付款单标准场景'), '新分类');
    const startInput = within(dialog).getByPlaceholderText('Start date') as HTMLInputElement;
    await user.type(startInput, '2026-01-01{Enter}');

    await user.click(within(dialog).getByRole('button', { name: /创\s*建/ }));

    await vi.waitFor(() => {
      expect(mockedPost).toHaveBeenCalledWith(
        '/api/v1/accounting-classes',
        expect.objectContaining({
          body: expect.objectContaining({
            code: 'CLS-NEW',
            name: '新分类',
            accountingEventId: 2,
            subEventId: 100,
            voucherTemplateId: 1,
            effectiveFrom: '2026-01-01',
            requestId: expect.any(String),
          }),
        }),
      );
    });
    expect(await screen.findByText('会计分类编辑 · CLS-PAY-STANDARD')).toBeInTheDocument();
  });

  it('编辑抽屉：绑定身份只读；分录规则表格与展开取值行渲染；保存携带 rowVersion', async () => {
    mockedPut.mockResolvedValue(classRow);
    const user = userEvent.setup();
    renderPage();
    await screen.findByText('CLS-PAY-STANDARD');

    await user.click(screen.getByRole('button', { name: /编\s*辑/ }));
    const drawerContent = document.querySelector('.ant-drawer-content') as HTMLElement;
    expect(await within(drawerContent).findByText('会计分类编辑 · CLS-PAY-STANDARD')).toBeInTheDocument();
    // 分录规则行渲染
    expect(within(drawerContent).getByText('RULE-STD-01')).toBeInTheDocument();

    // 展开规则行加载取值行（AntD 行展开图标无「展开」role name，用类名定位）
    const expandIcon = drawerContent.querySelector('.ant-table-row-expand-icon') as HTMLElement;
    expect(expandIcon).not.toBeNull();
    await user.click(expandIcon);
    await vi.waitFor(() => {
      expect(mockedGet).toHaveBeenCalledWith(classDetailPath(10) + '/rules/20/fields');
    });
    expect(await screen.findByText('VALUE1')).toBeInTheDocument();
    expect(screen.getByText('来源字段')).toBeInTheDocument();
    expect(screen.getByText('MAP-PAY-STD 付款标准映射')).toBeInTheDocument();

    await user.click(within(drawerContent).getByRole('button', { name: /保\s*存/ }));
    await vi.waitFor(() => {
      expect(mockedPut).toHaveBeenCalledWith(
        classDetailPath(10),
        expect.objectContaining({
          body: expect.objectContaining({ name: '付款单标准场景', filterGroupId: 11, rowVersion: 0 }),
        }),
      );
    });
  });

  it('添加分录规则：Modal 提交 POST rules 并刷新规则列表', async () => {
    mockedPost.mockImplementation((path: string) => {
      if (path === classDetailPath(10) + '/rules') {
        return Promise.resolve({ ...ruleRow, id: 21, code: 'RULE-STD-02' });
      }
      return Promise.reject(new Error(`未预期的请求 ${path}`));
    });
    const user = userEvent.setup();
    renderPage();
    await screen.findByText('CLS-PAY-STANDARD');

    await user.click(screen.getByRole('button', { name: /编\s*辑/ }));
    const drawerContent = document.querySelector('.ant-drawer-content') as HTMLElement;
    await within(drawerContent).findByText('RULE-STD-01');

    await user.click(within(drawerContent).getByRole('button', { name: /添加分录规则/ }));
    const modalRoot = (await screen.findByText('添加分录规则', { selector: '.ant-modal-title' })).closest(
      '.ant-modal',
    ) as HTMLElement;
    await user.type(within(modalRoot).getByPlaceholderText('如 RULE-STANDARD-01'), 'RULE-STD-02');
    await user.type(within(modalRoot).getByPlaceholderText('如 标准分录-主表行'), '第二行分录');
    const startInput = within(modalRoot).getByPlaceholderText('Start date') as HTMLInputElement;
    await user.type(startInput, '2026-01-01{Enter}');

    await user.click(within(modalRoot).getByRole('button', { name: /保\s*存/ }));

    await vi.waitFor(() => {
      expect(mockedPost).toHaveBeenCalledWith(
        classDetailPath(10) + '/rules',
        expect.objectContaining({
          body: expect.objectContaining({
            code: 'RULE-STD-02',
            name: '第二行分录',
            displayOrder: 0,
            effectiveFrom: '2026-01-01',
            requestId: expect.any(String),
          }),
        }),
      );
    });
  });

  it('添加取值行：取值方式联动（MAPPING 选映射定义）并提交字段行', async () => {
    mockedPost.mockImplementation((path: string) => {
      if (path === classDetailPath(10) + '/rules/20/fields') {
        return Promise.resolve({ id: 32, accountingRuleId: 20, voucherFieldCode: 'SUMMARY', valueMethod: 'MAPPING', mappingDefId: 5, concatOrder: 0, rowVersion: 0 });
      }
      return Promise.reject(new Error(`未预期的请求 ${path}`));
    });
    const user = userEvent.setup();
    renderPage();
    await screen.findByText('CLS-PAY-STANDARD');

    await user.click(screen.getByRole('button', { name: /编\s*辑/ }));
    const drawerContent = document.querySelector('.ant-drawer-content') as HTMLElement;
    await within(drawerContent).findByText('RULE-STD-01');

    // 展开规则行（AntD 行展开图标无「展开」role name，用类名定位）
    const expandIcon = drawerContent.querySelector('.ant-table-row-expand-icon') as HTMLElement;
    expect(expandIcon).not.toBeNull();
    await user.click(expandIcon);
    await screen.findByText('VALUE1');

    await user.click(within(drawerContent).getByRole('button', { name: /添加取值行/ }));
    const modalRoot = (await screen.findByText(/添加取值行 · RULE-STD-01/, { selector: '.ant-modal-title' })).closest(
      '.ant-modal',
    ) as HTMLElement;

    // 凭证表字段下拉（元数据）
    const fieldCombobox = within(modalRoot).getAllByRole('combobox')[0];
    await user.click(fieldCombobox);
    await user.click(await screen.findByText(/SUMMARY 摘要（CHAR）/));

    // 取值方式切到映射（AntD radio-button 原生 input 为 pointer-events: none，点击其文本标签）
    await user.click(within(modalRoot).getByText('映射'));
    const mappingCombobox = (await within(modalRoot).findAllByRole('combobox'))[1];
    await user.click(mappingCombobox);
    const mappingDropdown = await vi.waitFor(() => {
      const el = document.querySelector('.ant-select-dropdown:not(.ant-select-dropdown-hidden)');
      expect(el).not.toBeNull();
      return el as HTMLElement;
    });
    await user.click(within(mappingDropdown).getByText(/MAP-PAY-STD 付款标准映射/));

    await user.click(within(modalRoot).getByRole('button', { name: /保\s*存/ }));

    await vi.waitFor(() => {
      expect(mockedPost).toHaveBeenCalledWith(
        classDetailPath(10) + '/rules/20/fields',
        expect.objectContaining({
          body: expect.objectContaining({
            voucherFieldCode: 'SUMMARY',
            valueMethod: 'MAPPING',
            mappingDefId: 5,
            concatOrder: 0,
          }),
        }),
      );
    });
  });

  it('冻结前校验未过时展示错误明细', async () => {
    mockedPost.mockImplementation((path: string) => {
      if (path === classDetailPath(10) + '/validate') {
        return Promise.resolve({
          valid: false,
          errors: ['取值行 VALUE1 缺少来源字段'],
        });
      }
      return Promise.reject(new Error(`未预期的请求 ${path}`));
    });
    const user = userEvent.setup();
    renderPage();
    await screen.findByText('CLS-PAY-STANDARD');

    await user.click(screen.getByRole('button', { name: /校\s*验/ }));

    expect(await screen.findByText(/冻结前校验未通过 · CLS-PAY-STANDARD/)).toBeInTheDocument();
    expect(screen.getByText('取值行 VALUE1 缺少来源字段')).toBeInTheDocument();
  });

  it('分类级样本预览：执行预览展示分录取值草稿与错误明细', async () => {
    mockedPost.mockImplementation((path: string) => {
      if (path === classDetailPath(10) + '/preview') {
        return Promise.resolve({
          columns: ['biz_no'],
          sampleCount: 2,
          vouchers: [
            { ACCOUNT: '1001', VALUE1: '100.00', SUMMARY: '付款单 P001' },
            { ACCOUNT: '1002', VALUE1: '-36.00', SUMMARY: '付款单 P002' },
          ],
          errors: ['规则 RULE-STD-02 零命中'],
        });
      }
      return Promise.reject(new Error(`未预期的请求 ${path}`));
    });
    const user = userEvent.setup();
    renderPage();
    await screen.findByText('CLS-PAY-STANDARD');

    await user.click(screen.getAllByRole('button', { name: /样本预览/ })[0]);
    await user.click(await screen.findByTestId('class-preview-run'));

    expect(await screen.findByText('100.00')).toBeInTheDocument();
    expect(screen.getByText('-36.00')).toBeInTheDocument();
    expect(screen.getByText('样本行数：2')).toBeInTheDocument();
    expect(screen.getByText('规则 RULE-STD-02 零命中')).toBeInTheDocument();
  });

  it('事件级预览：逐行预览展示凭证草稿与错误', async () => {
    mockedPost.mockImplementation((path: string) => {
      if (path === '/api/v1/accounting-events/2/preview') {
        return Promise.resolve({
          totalRows: 1,
          rows: [
            { rowKey: 'target-1', voucher: { ACCOUNT: '1001', VALUE1: '100.00' }, errors: ['分类条件多命中'] },
          ],
        });
      }
      return Promise.reject(new Error(`未预期的请求 ${path}`));
    });
    const user = userEvent.setup();
    renderPage();
    await screen.findByText('CLS-PAY-STANDARD');

    await user.click(screen.getAllByRole('button', { name: /样本预览/ })[0]);
    await user.click(await screen.findByRole('tab', { name: '事件级预览' }));
    await user.click(await screen.findByTestId('event-preview-run'));

    expect(await screen.findByText('分类条件多命中')).toBeInTheDocument();
    expect(screen.getByText('100.00')).toBeInTheDocument();
    expect(screen.getByText('样本行数：1')).toBeInTheDocument();
  });

  it('停用：危险确认后调用 status 端点', async () => {
    mockedPost.mockImplementation((path: string) => {
      if (path === classDetailPath(10) + '/status') {
        return Promise.resolve(undefined);
      }
      return Promise.reject(new Error(`未预期的请求 ${path}`));
    });
    const user = userEvent.setup();
    renderPage();
    await screen.findByText('CLS-PAY-STANDARD');

    await user.click(screen.getByRole('button', { name: /停\s*用/ }));
    expect(await screen.findByText(/确认停用会计分类「CLS-PAY-STANDARD/)).toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: '确认停用' }));

    await vi.waitFor(() => {
      expect(mockedPost).toHaveBeenCalledWith(
        classDetailPath(10) + '/status',
        expect.objectContaining({ query: { disable: true } }),
      );
    });
    expect(await screen.findByText(/分类已停用/)).toBeInTheDocument();
  });

  it('排序三态写入 URL 并随列表请求发送（ADR-0010）', async () => {
    const user = userEvent.setup();
    renderPage();
    await screen.findByText('CLS-PAY-STANDARD');

    // 第一次点击表头：升序（scroll.x + fixed 列时 rc-table 渲染主/固定两份列头，取第一份）
    await user.click(screen.getAllByRole('columnheader', { name: '编码' })[0]);
    await vi.waitFor(() => {
      const search = screen.getByTestId('location-search').textContent ?? '';
      expect(search).toContain('sortField=code');
      expect(search).toContain('sortOrder=asc');
      expect(mockedGet).toHaveBeenCalledWith(
        '/api/v1/accounting-classes',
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
    renderPage('/rules/accounting-classes?page=2&sortField=evil');
    await screen.findByText('CLS-PAY-STANDARD');

    // 白名单守卫：非法 sortField=evil 视为未排序，请求不携带排序参数
    await vi.waitFor(() => {
      expect(mockedGet).toHaveBeenCalledWith(
        '/api/v1/accounting-classes',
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
        '/api/v1/accounting-classes',
        expect.objectContaining({
          query: expect.objectContaining({ page: 1, sortField: 'code' }),
        }),
      );
    });
  });

  it('列设置：隐藏名称列并持久化；主标识列与操作列不可隐藏（§8.4）', async () => {
    const user = userEvent.setup();
    const first = renderPage();
    await screen.findByText('CLS-PAY-STANDARD');

    await user.click(screen.getAllByRole('button', { name: '列设置' })[0]);
    expect(screen.getByRole('checkbox', { name: '编码' })).toBeDisabled();
    expect(screen.getByRole('checkbox', { name: '操作' })).toBeDisabled();

    await user.click(screen.getByRole('checkbox', { name: '名称' }));
    await vi.waitFor(() => {
      expect(screen.queryAllByRole('columnheader', { name: '名称' })).toHaveLength(0);
    });
    expect(window.localStorage.getItem('fmp4-cols.accounting-classes')).toContain('name');

    // 重新挂载后偏好保持
    first.unmount();
    renderPage();
    await screen.findByText('CLS-PAY-STANDARD');
    expect(screen.queryAllByRole('columnheader', { name: '名称' })).toHaveLength(0);

    // 恢复默认：清空隐藏集并移除持久化键
    await user.click(screen.getAllByRole('button', { name: '列设置' })[0]);
    await user.click(screen.getByRole('button', { name: '恢复默认' }));
    await vi.waitFor(() => {
      expect(screen.queryAllByRole('columnheader', { name: '名称' }).length).toBeGreaterThan(0);
    });
    expect(window.localStorage.getItem('fmp4-cols.accounting-classes')).toBeNull();
  });

  it('空态两态之 no-data：无条件空引导新建（§8.6）', async () => {
    mockedGet.mockImplementation((path: string) => {
      if (path === '/api/v1/accounting-classes') {
        return Promise.resolve({ total: 0, page: 1, pageSize: 20, list: [] });
      }
      return Promise.reject(new Error(`未预期的请求 ${path}`));
    });
    const user = userEvent.setup();
    renderPage();

    expect(await screen.findByText('暂无数据')).toBeInTheDocument();
    // 引导动作接「新建会计分类」入口（页头 extra 与空态引导同名，DOM 顺序页头在前，取 [1]）
    const createButtons = screen.getAllByRole('button', { name: '新建会计分类' });
    expect(createButtons.length).toBe(2);
    await user.click(createButtons[1]);
    expect(await screen.findByRole('dialog')).toBeInTheDocument();
  });

  it('空态两态之 no-result：有筛选空提示「清空筛选条件」并触发重置（§8.6 / §8.3 D-R1）', async () => {
    mockedGet.mockImplementation((path: string) => {
      if (path === '/api/v1/accounting-classes') {
        return Promise.resolve({ total: 0, page: 1, pageSize: 20, list: [] });
      }
      return Promise.reject(new Error(`未预期的请求 ${path}`));
    });
    const user = userEvent.setup();
    renderPage('/rules/accounting-classes?code=ZZZ');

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
