/**
 * AT-5 报表旅程（工单 15 收口：报表四页 + 关账检查的主路径闭环）。
 *
 * <p>一条旅程覆盖（数据构造走真实 API、页面断言走真实渲染，同 ATS-1～4 分工）：
 * <ol>
 *   <li>科目余额表页（月维度 = 凭证会计日期所在月，行渲染 + 「期初 + 借 − 贷 = 期末」勾稽抽查）；</li>
 *   <li>科目穿透第一跳：余额表三级行 → 科目明细账（带科目编码与期间参数）；</li>
 *   <li>科目穿透第三跳：明细账行 → 分录抽屉 → 凭证明细抽屉；</li>
 *   <li>业财对账页（UI 选择会计事件、锚点行渲染与状态列）；</li>
 *   <li>关账检查页（API 发起 202 + batchId 等终态 → 列表渲染 → 详情抽屉六项检查结果）。
 *       发起走真实后端批次（本地单实例秒级终态），避免 DatePicker 月选择交互脆弱性。</li>
 * </ol>
 *
 * <p>夹具自足：不依赖 ATS-1～4 的执行顺序与数据，单独运行本 spec 亦可重复执行
 * （黄金样本 bizNo 唯一前缀 + 关账检查 requestId 幂等、期间 2026-01 与黄金归期一致）。
 * 后端不可达时显式 skip（退出 0，同 ATS 旅程探活门约定）。
 */
import { expect, test, type Locator } from '@playwright/test';

import {
  ADMIN_USERNAME,
  backendHealthy,
  ensureEnvironment,
  POSITIVE_EVENT_CODE,
  SUBJECT_CR,
  SUBJECT_DR,
  TARGET_ACCOUNTING_DATE_FROM,
  TARGET_ACCOUNTING_DATE_TO,
  uniquePrefix,
  type Environment,
} from './helpers/env';
import {
  createAccountingBatch,
  pushRecords,
  SessionApiClient,
  waitForRecordExists,
  waitBatchFinal,
} from './helpers/api';
import { loginViaUi } from './helpers/ui';

/** 对账页与关账检查按目标记录 accounting_date（黄金归期常量 2026-01-31）过滤与归期。 */
const RECON_PERIOD_FROM = '2026-01-01';
const RECON_PERIOD_TO = '2026-01-31';
const CLOSE_CHECK_PERIOD = '2026-01';

test.describe('AT-5 报表旅程', () => {
  let api: SessionApiClient;
  let env: Environment;
  let prefix: string;
  let voucherNo: string;
  let voucherMonth: string;
  let closeCheckRunId: number;

  test.beforeAll(async () => {
    test.setTimeout(300_000);
    test.skip(!(await backendHealthy()), '后端不可达（需本地 Spring Boot 于 8080）——AT-5 旅程整体 skip');
    api = new SessionApiClient();
    await api.login();
    env = await ensureEnvironment((method, path, body) => api.request(method, path, body));
    prefix = uniquePrefix();

    // 黄金样本推送 → 目标记录落库 → 生成批次终态（同 ATS-1 模式，夹具自足）
    const pushed = await pushRecords(
      'PAY_ORDER',
      {
        sourceSystem: 'PAYMENT',
        header: { orgCode: 'ORG01' },
        records: [
          { bizNo: prefix + '-0001', transDate: '2026-11-10', amount: '1000.00', currency: 'CNY' },
        ],
      },
      'e2e-at5-' + prefix,
    );
    expect(pushed.status, pushed.text).toBe(202);
    await waitForRecordExists(
      api,
      env.positiveEventId,
      prefix + '-0001',
      TARGET_ACCOUNTING_DATE_FROM,
      TARGET_ACCOUNTING_DATE_TO,
    );
    const batchId = await createAccountingBatch(api, {
      accountingEventReleaseId: env.positiveEventReleaseId,
      eventSourceReleaseId: env.positiveSourceReleaseId,
      eventId: env.positiveEventId,
      accountingDateFrom: TARGET_ACCOUNTING_DATE_FROM,
      accountingDateTo: TARGET_ACCOUNTING_DATE_TO,
      reversal: false,
      requestId: 'e2e-at5-batch-' + prefix,
    });
    await waitBatchFinal(api, batchId);

    // 凭证号与会计月份（余额表/明细账按凭证会计日期所在月查询，与目标归期常量解耦）
    const recordRes = await api.request(
      'GET',
      '/api/v1/accounting-events/' + env.positiveEventId + '/records?dateFrom=' + TARGET_ACCOUNTING_DATE_FROM +
        '&dateTo=' + TARGET_ACCOUNTING_DATE_TO + '&bizNo=' + prefix + '-0001&pageSize=20',
    );
    const record = (JSON.parse(recordRes.text) as { list?: Array<{ id: number }> }).list?.[0];
    expect(record, '黄金样本目标记录应已落库').toBeTruthy();
    const attemptsRes = await api.request(
      'GET',
      '/api/v1/accounting-events/' + env.positiveEventId + '/records/' + (record as { id: number }).id + '/attempts',
    );
    const attempts = (JSON.parse(attemptsRes.text) as Array<{ voucher_id?: number }>) ?? [];
    const voucherId = attempts[0]?.voucher_id;
    expect(voucherId, '成功 attempt 应关联凭证').toBeTruthy();
    const voucherRes = await api.request('GET', '/api/v1/vouchers/' + voucherId);
    const voucher = JSON.parse(voucherRes.text) as { voucherNo: string; accountingDate: string };
    voucherNo = voucher.voucherNo;
    voucherMonth = voucher.accountingDate.slice(0, 7);

    // 关账检查（真实后端批次，等终态后由 UI 断言列表与详情抽屉；requestId 幂等可重复运行）
    const created = await api.request('POST', '/api/v1/period-close-checks', {
      period: CLOSE_CHECK_PERIOD,
      createdBy: ADMIN_USERNAME,
      requestId: 'e2e-at5-close-check-' + prefix,
    });
    expect(created.status, created.text).toBe(202);
    const createdBody = JSON.parse(created.text) as { id: number; batchId: number };
    closeCheckRunId = createdBody.id;
    await waitBatchFinal(api, createdBody.batchId);
  });

  test('余额表勾稽 → 穿透明细账与分录 → 业财对账 → 关账检查详情', async ({ page }) => {
    test.setTimeout(180_000); // 一条旅程串起五个页面 + 三层抽屉，放宽单测超时（默认 30s）
    await loginViaUi(page);

    // 1) 科目余额表页（月维度、三级行渲染与勾稽恒等式抽查）
    await page.goto('/reports/subject-balances?dimension=MONTH&monthFrom=' + voucherMonth + '&monthTo=' + voucherMonth);
    await expect(page.getByRole('heading', { name: '科目余额表' })).toBeVisible();
    const drRow = page.getByRole('row').filter({ has: page.getByText(SUBJECT_DR, { exact: true }) }).first();
    const crRow = page.getByRole('row').filter({ has: page.getByText(SUBJECT_CR, { exact: true }) }).first();
    await expect(drRow).toBeVisible();
    await expect(crRow).toBeVisible();
    // 列序：序号/会计期间/一级/二级/三级/币种/期初余额/借方发生/贷方发生/期末余额；
    // 「方向 + 绝对值」展示 → 期初/期末单元格含方向文字
    const cell = async (row: Locator, index: number) => (await row.locator('td').nth(index).innerText()).trim();
    const parseAmount = (text: string) => {
      const match = text.match(/([\d,]+\.\d{2})/);
      expect(match, '单元格应包含金额：' + text).not.toBeNull();
      return Number.parseFloat((match as RegExpMatchArray)[1].replace(/,/g, ''));
    };
    const signedAmount = (text: string) => {
      const direction = text.includes('借') ? 1 : text.includes('贷') ? -1 : 0;
      return direction * parseAmount(text);
    };
    expect(parseAmount(await cell(drRow, 7))).toBeGreaterThanOrEqual(1000);
    expect((await cell(drRow, 9)).startsWith('借')).toBe(true);
    expect(parseAmount(await cell(crRow, 8))).toBeGreaterThanOrEqual(1000);
    expect((await cell(crRow, 9)).startsWith('贷')).toBe(true);
    for (const row of [drRow, crRow]) {
      const opening = signedAmount(await cell(row, 6));
      const debit = parseAmount(await cell(row, 7));
      const credit = parseAmount(await cell(row, 8));
      const closing = signedAmount(await cell(row, 9));
      expect(opening + debit - credit).toBeCloseTo(closing, 2);
    }

    // 2) 科目穿透第一跳：三级行链接 → 科目明细账（科目与期间进 URL，可刷新）
    await drRow.getByRole('link', { name: '穿透到科目明细账 ' + SUBJECT_DR }).click();
    await expect(page).toHaveURL(new RegExp('/reports/subject-ledger\\?subjectCode=' + SUBJECT_DR + '&monthFrom='));
    await expect(page.getByRole('heading', { name: '科目明细账' })).toBeVisible();
    // 明细账列序同余额表（…/币种/期初/借方/贷方/期末）：借方发生 ≥ 1,000（共享库累积数据，用 ≥）
    const ledgerRow = page.getByRole('row').filter({ has: page.getByText(SUBJECT_DR, { exact: true }) }).first();
    await expect(ledgerRow).toBeVisible();
    expect(parseAmount(await cell(ledgerRow, 7))).toBeGreaterThanOrEqual(1000);
    expect(signedAmount(await cell(ledgerRow, 9))).toBeGreaterThan(0); // 期末方向为借（净额为正）

    // 3) 科目穿透第三跳：明细账行 → 分录抽屉 → 凭证明细抽屉
    await ledgerRow.getByRole('button', { name: '分录明细 ' + SUBJECT_DR }).click();
    const entriesDrawer = page.locator('.ant-drawer').filter({ hasText: '分录明细' });
    await expect(entriesDrawer).toBeVisible();
    // 抽屉列有效分录：黄金样本凭证号行 + 点击凭证号穿透到凭证明细。
    // 共享 dev 库累积多批数据（每轮 +N 行），黄金样本所在页随漂移——按 API 响应确定性翻页：
    // keepPreviousData 会让旧页数据在翻页后仍显示，仅凭页码/固定等待会跳页漏找，
    // 因此每页以 /subject-ledger/entries 响应体是否含凭证号为准。
    const entryRow = entriesDrawer.locator('tbody tr').filter({ hasText: voucherNo });
    const nextPageButton = entriesDrawer.locator('.ant-pagination-next button');
    const entriesResponse = () =>
      page.waitForResponse(
        (r) => r.url().includes('/api/v1/reports/subject-ledger/entries') && r.status() === 200,
        { timeout: 15000 },
      );
    const listHasVoucher = (bodyText: string) => {
      const body = JSON.parse(bodyText) as { list?: Array<Record<string, unknown>> };
      return (body.list ?? []).some((row) => String(row['voucherNo'] ?? row['voucher_no'] ?? '') === voucherNo);
    };
    await expect(entriesDrawer.locator('.fmp4-table-total')).toContainText('共');
    if ((await entryRow.count()) === 0) {
      for (let attempt = 0; attempt < 10; attempt++) {
        if (await nextPageButton.isDisabled()) break;
        const resPromise = entriesResponse();
        await nextPageButton.click();
        if (listHasVoucher(await (await resPromise).text())) break;
      }
    }
    await expect(entryRow).toBeVisible();
    await entryRow.getByRole('button', { name: '穿透到凭证 ' + voucherNo }).click();
    const voucherDrawer = page.locator('.ant-drawer').filter({ hasText: '凭证明细 · ' + voucherNo });
    await expect(voucherDrawer).toBeVisible();
    await page.keyboard.press('Escape'); // 关闭凭证抽屉，回到分录抽屉上下文

    // 4) 业财对账页：UI 选择会计事件 → 锚点行渲染（业务单号 + 状态列）。
    //    antd Select 的 placeholder 渲染在 .ant-select-selection-placeholder（非 input placeholder
    //    属性），按容器文本定位；showSearch 的输入框为 .ant-select-selection-search-input
    await page.goto('/reports/reconciliation?dateFrom=' + RECON_PERIOD_FROM + '&dateTo=' + RECON_PERIOD_TO);
    await expect(page.getByRole('heading', { name: '业财对账' })).toBeVisible();
    const eventSelect = page.locator('.ant-select').filter({ hasText: '选择会计事件' }).first();
    await eventSelect.click();
    await eventSelect.locator('input.ant-select-selection-search-input').fill(POSITIVE_EVENT_CODE);
    // antd 5 下拉选项的 DOM role 非.option（快照呈现为 generic），按选项类名 + 文本定位
    await page.locator('.ant-select-item-option').filter({ hasText: POSITIVE_EVENT_CODE }).first().click();
    await expect(page).toHaveURL(new RegExp('/reports/reconciliation\\?.*eventId=' + env.positiveEventId));
    // 事件选择后先等列表查询完成（查询按钮 loading 期间点击会被忽略），再按业务单号精确过滤
    await page.waitForTimeout(800);
    await page.getByRole('textbox', { name: '业务单号' }).fill(prefix + '-0001');
    await page.getByRole('button', { name: '查 询' }).click();
    const reconRow = page.getByRole('row', { name: new RegExp(prefix + '-0001') });
    await expect(reconRow).toBeVisible();
    await expect(reconRow.getByText('已记账')).toBeVisible(); // StatusTag：GENERATED

    // 5) 关账检查页：历史运行列表 + 详情抽屉（快照摘要与六项检查结果）。
    //    列表按期间范围（monthFrom/monthTo，默认当月）查询，带黄金样本期间进入
    await page.goto('/reports/period-close?monthFrom=' + CLOSE_CHECK_PERIOD + '&monthTo=' + CLOSE_CHECK_PERIOD);
    await expect(page.getByRole('heading', { name: '关账检查' })).toBeVisible();
    const runRow = page.getByRole('row').filter({ hasText: '#' + closeCheckRunId });
    await expect(runRow).toBeVisible();
    await runRow.getByRole('button', { name: '详情' }).click();
    const checkDrawer = page.locator('.ant-drawer').filter({ hasText: '关账检查详情' });
    await expect(checkDrawer).toBeVisible();
    await expect(checkDrawer.getByText('检查快照（不可变）')).toBeVisible();
    await expect(checkDrawer.getByText('六项检查结果')).toBeVisible();
    // 六类检查逐类一行（唯一 (run_id, check_type)），关闭抽屉结束旅程
    await expect(checkDrawer.getByRole('row', { name: /未复核手工凭证|借贷不平凭证|回滚投影不一致|生成失败记录|接口失败行|未生成记录/ }).first()).toBeVisible();
    await page.keyboard.press('Escape');
  });
});
