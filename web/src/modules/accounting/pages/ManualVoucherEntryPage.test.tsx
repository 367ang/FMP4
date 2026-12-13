import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { fireEvent, render, screen, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { MemoryRouter } from 'react-router-dom';
import { beforeEach, describe, expect, it, vi } from 'vitest';

import { httpClient } from '@/api/client';
import ManualVoucherEntryPage from './ManualVoucherEntryPage';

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
      upload: vi.fn(),
    },
  };
});

const mockedGet = httpClient.get as unknown as ReturnType<typeof vi.fn>;
const mockedPost = httpClient.post as unknown as ReturnType<typeof vi.fn>;
const mockedPut = httpClient.put as unknown as ReturnType<typeof vi.fn>;
const mockedUpload = httpClient.upload as unknown as ReturnType<typeof vi.fn>;

const frozenTemplate = { id: 1, code: 'PAY_MAN', name: '手工付款凭证', status: 'FROZEN' };
const draftTemplate = { id: 2, code: 'DRAFT_TPL', name: '草稿凭证表', status: 'DRAFT' };

// 保留字段（AMOUNT/DIRECTION/SUBJECT/SUMMARY）+ 一个动态必输 CHAR 字段
const templateFields = [
  { id: 1, templateId: 1, fieldCode: 'AMOUNT', fieldName: '金额', fieldType: 'DECIMAL', required: true, precision: 2, summaryMethod: 'SUM' },
  { id: 2, templateId: 1, fieldCode: 'DIRECTION', fieldName: '方向', fieldType: 'CHAR', required: true },
  { id: 3, templateId: 1, fieldCode: 'SUBJECT', fieldName: '科目', fieldType: 'CHAR', required: true },
  { id: 4, templateId: 1, fieldCode: 'SUMMARY', fieldName: '摘要', fieldType: 'CHAR', required: false, summaryMethod: 'FIRST' },
  { id: 5, templateId: 1, fieldCode: 'DEPT', fieldName: '部门', fieldType: 'CHAR', required: true, length: 20 },
];

// 科目状态机 DRAFT/FROZEN/DISABLED（无 ACTIVE）：可用科目=已冻结（后端 ManualVoucherService 同口径）
const subjectTree = [
  { id: 1, code: '1001', name: '库存现金', status: 'FROZEN', children: [] },
  { id: 2, code: '1002', name: '银行存款', status: 'FROZEN', children: [] },
  { id: 4, code: '1003', name: '应收票据', status: 'DRAFT', children: [] },
  { id: 5, code: '1004', name: '其他应收款', status: 'DISABLED', children: [] },
  { id: 3, code: '2241', name: '应付账款', status: 'FROZEN', children: [{ id: 31, code: '224101', name: '应付供应商款', status: 'FROZEN', children: [] }] },
];

function renderPage(initialEntry = '/accounting/manual-vouchers') {
  const queryClient = new QueryClient({ defaultOptions: { queries: { retry: false } } });
  return render(
    <QueryClientProvider client={queryClient}>
      <MemoryRouter initialEntries={[initialEntry]}>
        <ManualVoucherEntryPage />
      </MemoryRouter>
    </QueryClientProvider>,
  );
}

/** 等待当前可见下拉并返回 */
async function visibleDropdown(): Promise<HTMLElement> {
  return vi.waitFor(() => {
    const el = document.querySelector('.ant-select-dropdown:not(.ant-select-dropdown-hidden)');
    expect(el).not.toBeNull();
    return el as HTMLElement;
  });
}

/** 行控件定位：antd Form.Item 按名字路径生成控件 id（Select 占位为 span，不能用 placeholder 查询） */
function lineControl(rowIndex: number, key: string): HTMLElement {
  const el = document.getElementById(`lines_${rowIndex}_${key}`);
  expect(el).not.toBeNull();
  return el as HTMLElement;
}

/** 选择凭证表（限定当前可见下拉，只出现 FROZEN 模板） */
async function pickTemplate(user: ReturnType<typeof userEvent.setup>) {
  await user.click(screen.getAllByRole('combobox')[0]);
  const dropdown = await visibleDropdown();
  await user.click(within(dropdown).getByText(/PAY_MAN 手工付款凭证/));
}

/** 选择行科目（叶子科目下拉） */
async function pickSubject(user: ReturnType<typeof userEvent.setup>, rowIndex: number, label: string) {
  await user.click(lineControl(rowIndex, 'subjectCode'));
  const dropdown = await visibleDropdown();
  await user.click(within(dropdown).getByText(label));
}

/** 选择行借贷方向 */
async function pickDirection(user: ReturnType<typeof userEvent.setup>, rowIndex: number, label: string) {
  await user.click(lineControl(rowIndex, 'direction'));
  const dropdown = await visibleDropdown();
  await user.click(within(dropdown).getByText(label));
}

/** 录入一行完整分录（科目/方向/金额/动态必输字段） */
async function fillLine(
  user: ReturnType<typeof userEvent.setup>,
  rowIndex: number,
  input: { subject: string; direction: string; amount: string; dept: string },
) {
  await user.click(screen.getByText('添加分录行'));
  await pickSubject(user, rowIndex, input.subject);
  await pickDirection(user, rowIndex, input.direction);
  await user.type(lineControl(rowIndex, 'amount'), input.amount);
  await user.type(lineControl(rowIndex, 'DEPT'), input.dept);
}

beforeEach(() => {
  mockedGet.mockReset();
  mockedPost.mockReset();
  mockedPut.mockReset();
  mockedUpload.mockReset();
  mockedGet.mockImplementation((path: string) => {
    if (path === '/api/v1/voucher-templates') {
      return Promise.resolve({ total: 2, page: 1, pageSize: 200, list: [frozenTemplate, draftTemplate] });
    }
    if (path === '/api/v1/voucher-templates/1/fields') return Promise.resolve(templateFields);
    if (path === '/api/v1/subjects/tree') return Promise.resolve(subjectTree);
    return Promise.reject(new Error(`未预期的请求 ${path}`));
  });
});

describe('ManualVoucherEntryPage 手工凭证录入页（11FE）', () => {
  it('凭证表下拉只出现 FROZEN 模板；选模板后分录行动态字段按定义渲染', async () => {
    const user = userEvent.setup();
    renderPage();

    expect(await screen.findByText('手工凭证录入')).toBeInTheDocument();
    await pickTemplate(user);

    await user.click(screen.getByText('添加分录行'));
    expect(await screen.findByPlaceholderText('部门')).toBeInTheDocument();
    expect(document.getElementById('lines_0_subjectCode')).not.toBeNull();
    expect(document.getElementById('lines_0_amount')).not.toBeNull();
    // 动态字段为 DEPT（CHAR 必输）；保留字段由行要素承载，不重复渲染
    expect(document.getElementById('lines_0_AMOUNT')).toBeNull();
    expect(document.getElementById('lines_0_DIRECTION')).toBeNull();
  });

  it('凭证表下拉按编码搜索：输入防抖后携带 code 参数走服务端筛选（US-23）', async () => {
    const user = userEvent.setup();
    renderPage();
    expect(await screen.findByText('手工凭证录入')).toBeInTheDocument();

    await user.click(screen.getAllByRole('combobox')[0]);
    await visibleDropdown();
    await user.type(screen.getAllByRole('combobox')[0], 'PAY');

    // 防抖后重查：携带 code=PAY 的服务端查询（非仅前端过滤）
    await vi.waitFor(() => {
      expect(mockedGet).toHaveBeenCalledWith(
        '/api/v1/voucher-templates',
        expect.objectContaining({ query: expect.objectContaining({ code: 'PAY' }) }),
      );
    });
  });

  it('借贷不平预检拦截：差额精确展示、保存被阻止不发请求', async () => {
    const user = userEvent.setup();
    renderPage();
    await pickTemplate(user);

    await user.type((document.getElementById('summary') as HTMLInputElement), '手工补录摊销');
    await fillLine(user, 0, { subject: '1001 库存现金', direction: 'DR 借', amount: '100.00', dept: '研发中心' });
    await fillLine(user, 1, { subject: '1002 银行存款', direction: 'CR 贷', amount: '90.00', dept: '财务部' });

    // 差额精确展示（BigInt 按分求和，无浮点）
    expect(await screen.findByText(/账务不平（差额/)).toBeInTheDocument();

    await user.click(screen.getByRole('button', { name: /^保\s*存$/ }));
    expect(await screen.findByText(/账务不平，保存失败/)).toBeInTheDocument();
    expect(mockedPost).not.toHaveBeenCalled();
  });

  it('借贷平衡保存：POST /vouchers 载荷为十进制字符串 + requestId + extraAttrs；成功后提示凭证号', async () => {
    mockedPost.mockResolvedValue({ voucherId: 9001, voucherNo: 'MAN-20261122-0001', reviewStatus: 'PENDING' });
    const user = userEvent.setup();
    renderPage();
    await pickTemplate(user);

    await user.type((document.getElementById('summary') as HTMLInputElement), '手工补录摊销');
    await fillLine(user, 0, { subject: '1001 库存现金', direction: 'DR 借', amount: '100.00', dept: '研发中心' });
    await fillLine(user, 1, { subject: '1002 银行存款', direction: 'CR 贷', amount: '100', dept: '财务部' });

    expect(await screen.findByText('借贷平衡')).toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: /^保\s*存$/ }));

    await vi.waitFor(() => {
      expect(mockedPost).toHaveBeenCalledWith(
        '/api/v1/vouchers',
        expect.objectContaining({
          body: expect.objectContaining({
            voucherTemplateId: 1,
            summary: '手工补录摊销',
            lines: [
              expect.objectContaining({
                subjectCode: '1001',
                direction: 'DR',
                amount: '100.00',
                extraAttrs: { DEPT: '研发中心' },
              }),
              expect.objectContaining({
                subjectCode: '1002',
                direction: 'CR',
                amount: '100',
                extraAttrs: { DEPT: '财务部' },
              }),
            ],
            requestId: expect.any(String),
          }),
        }),
      );
    });
    expect(await screen.findByText(/手工凭证已保存/)).toBeInTheDocument();
    expect(screen.getByText(/MAN-20261122-0001/)).toBeInTheDocument();
  });

  it('附件临时上传：upload 调 /attachments/temp，attachmentIds 随保存载荷携带', async () => {
    mockedPost.mockResolvedValue({ voucherId: 9002, voucherNo: 'MAN-20261122-0002' });
    mockedUpload.mockResolvedValue({ attachmentId: 501, fileName: 'invoice.pdf', status: 'PENDING' });
    const user = userEvent.setup();
    const { container } = renderPage();
    await pickTemplate(user);

    const fileInput = container.querySelector('input[type="file"]') as HTMLInputElement;
    expect(fileInput).not.toBeNull();
    fireEvent.change(fileInput, {
      target: { files: [new File(['pdf'], 'invoice.pdf', { type: 'application/pdf' })] },
    });
    await vi.waitFor(() => {
      expect(mockedUpload).toHaveBeenCalledWith('/api/v1/attachments/temp', expect.any(FormData));
    });
    expect(await screen.findByText('invoice.pdf')).toBeInTheDocument();

    await user.type((document.getElementById('summary') as HTMLInputElement), '手工补录摊销');
    await fillLine(user, 0, { subject: '1001 库存现金', direction: 'DR 借', amount: '50.00', dept: '研发中心' });
    await fillLine(user, 1, { subject: '1002 银行存款', direction: 'CR 贷', amount: '50.00', dept: '财务部' });

    await user.click(screen.getByRole('button', { name: /^保\s*存$/ }));
    await vi.waitFor(() => {
      expect(mockedPost).toHaveBeenCalledWith(
        '/api/v1/vouchers',
        expect.objectContaining({
          body: expect.objectContaining({ attachmentIds: [501] }),
        }),
      );
    });
  });

  it('重提模式：详情+分录回填、驳回原因展示、提交 PUT /vouchers/{id}', async () => {
    mockedPut.mockResolvedValue({ voucherId: 77, voucherNo: 'MAN-20261122-0003' });
    mockedGet.mockImplementation((path: string) => {
      if (path === '/api/v1/vouchers/77') {
        // voucherTemplateId/rejectReason 为已上报后端补充键；前端防御式读取
        return Promise.resolve({
          id: 77,
          voucherNo: 'MAN-20261122-0003',
          accountingDate: '2026-11-20',
          sourceType: 'MANUAL',
          reviewStatus: 'REJECTED',
          effectiveStatus: 'INACTIVE',
          summary: '驳回修正重提',
          voucherTemplateId: 1,
          rejectReason: '金额方向有误，请修正后重提',
        });
      }
      if (path === '/api/v1/vouchers/77/entries') {
        return Promise.resolve([
          { lineNo: 1, subjectCode: '1001', direction: 'DEBIT', amount: '80.00', attrs: { SUBJECT: '1001', DIRECTION: 'DR', AMOUNT: '80.00', DEPT: '研发中心' } },
          { lineNo: 2, subjectCode: '1002', direction: 'CREDIT', amount: '80.00', attrs: { SUBJECT: '1002', DIRECTION: 'CR', AMOUNT: '80.00', DEPT: '财务部' } },
        ]);
      }
      if (path === '/api/v1/voucher-templates') {
        return Promise.resolve({ total: 1, page: 1, pageSize: 200, list: [frozenTemplate] });
      }
      if (path === '/api/v1/voucher-templates/1/fields') return Promise.resolve(templateFields);
      if (path === '/api/v1/subjects/tree') return Promise.resolve(subjectTree);
      return Promise.reject(new Error(`未预期的请求 ${path}`));
    });
    const user = userEvent.setup();
    renderPage('/accounting/manual-vouchers?voucherId=77');

    expect(await screen.findByText(/手工凭证重提 · MAN-20261122-0003/)).toBeInTheDocument();
    // 三态摘要（§8.9 红线：状态只走 StatusTag 字典）与驳回原因展示
    const summaryStatusTags = await screen.findAllByTestId('status-tag');
    expect(summaryStatusTags).toHaveLength(2);
    expect(screen.getByText('已驳回')).toBeInTheDocument();
    expect(screen.getByText('未生效')).toBeInTheDocument();
    expect(await screen.findByText(/驳回原因：金额方向有误/)).toBeInTheDocument();

    // 回填后直接重提（金额绝对值、方向 DR/CR、动态字段进 extraAttrs）
    await vi.waitFor(async () => {
      expect(document.getElementById('lines_0_amount')).not.toBeNull();
    });
    expect((document.getElementById('lines_0_amount') as HTMLInputElement).value).toBe('80.00');
    await user.click(screen.getByRole('button', { name: /重提保存/ }));

    await vi.waitFor(() => {
      expect(mockedPut).toHaveBeenCalledWith(
        '/api/v1/vouchers/77',
        expect.objectContaining({
          body: expect.objectContaining({
            voucherTemplateId: 1,
            summary: '驳回修正重提',
            lines: [
              expect.objectContaining({ subjectCode: '1001', direction: 'DR', amount: '80.00', extraAttrs: { DEPT: '研发中心' } }),
              expect.objectContaining({ subjectCode: '1002', direction: 'CR', amount: '80.00', extraAttrs: { DEPT: '财务部' } }),
            ],
          }),
        }),
      );
    });
    expect(await screen.findByText(/手工凭证已重提/)).toBeInTheDocument();
  });

  it('已生效凭证不可直接编辑：提交禁用并展示引导', async () => {
    mockedGet.mockImplementation((path: string) => {
      if (path === '/api/v1/vouchers/88') {
        return Promise.resolve({
          id: 88,
          voucherNo: 'MAN-20261122-0004',
          accountingDate: '2026-11-20',
          reviewStatus: 'APPROVED',
          effectiveStatus: 'EFFECTIVE',
          summary: '已生效凭证',
        });
      }
      if (path === '/api/v1/vouchers/88/entries') return Promise.resolve([]);
      if (path === '/api/v1/voucher-templates') {
        return Promise.resolve({ total: 1, page: 1, pageSize: 200, list: [frozenTemplate] });
      }
      if (path === '/api/v1/voucher-templates/1/fields') return Promise.resolve(templateFields);
      if (path === '/api/v1/subjects/tree') return Promise.resolve(subjectTree);
      return Promise.reject(new Error(`未预期的请求 ${path}`));
    });
    const user = userEvent.setup();
    renderPage('/accounting/manual-vouchers?voucherId=88');

    // 三态摘要走 StatusTag 字典（§8.9 红线）：APPROVED→已复核、EFFECTIVE→已生效
    expect(await screen.findByText('已复核')).toBeInTheDocument();
    expect(screen.getByText('已生效')).toBeInTheDocument();
    const submit = await screen.findByRole('button', { name: /重提保存/ });
    expect(submit).toBeDisabled();
    expect(screen.getByText(/已生效凭证不可直接编辑（只能红冲\/回滚）/)).toBeInTheDocument();
    void user;
  });

  it('科目下拉只出现 FROZEN 末级科目（DRAFT/DISABLED 不出现，修复 e2e 揪出的 UI 阻断缺陷）', async () => {
    const user = userEvent.setup();
    renderPage();
    await pickTemplate(user);

    await user.click(screen.getByText('添加分录行'));
    await user.click(lineControl(0, 'subjectCode'));
    const dropdown = await visibleDropdown();
    // FROZEN 叶子可选
    expect(within(dropdown).getByText('1001 库存现金')).toBeInTheDocument();
    expect(within(dropdown).getByText('1002 银行存款')).toBeInTheDocument();
    expect(within(dropdown).getByText('224101 应付供应商款')).toBeInTheDocument();
    // DRAFT / DISABLED 叶子不可选
    expect(within(dropdown).queryByText('1003 应收票据')).toBeNull();
    expect(within(dropdown).queryByText('1004 其他应收款')).toBeNull();
    // 非叶子父级（即便 FROZEN）不可选（分录只落末级）
    expect(within(dropdown).queryByText('2241 应付账款')).toBeNull();
  });

  it('金额三位小数被表单校验拦截（镜像后端 scale≤2）', async () => {
    const user = userEvent.setup();
    renderPage();
    await pickTemplate(user);

    await user.type((document.getElementById('summary') as HTMLInputElement), '手工补录摊销');
    await user.click(screen.getByText('添加分录行'));
    await pickSubject(user, 0, '1001 库存现金');
    await pickDirection(user, 0, 'DR 借');
    await user.type(lineControl(0, 'amount'), '100.555');
    await user.type(lineControl(0, 'DEPT'), '研发中心');

    await user.click(screen.getByRole('button', { name: /^保\s*存$/ }));
    expect(await screen.findByText(/金额须为正数十进制字符串（最多两位小数）/)).toBeInTheDocument();
    expect(mockedPost).not.toHaveBeenCalled();
  });
});
