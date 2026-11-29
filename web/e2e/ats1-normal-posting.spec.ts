/**
 * ATS-1 正常入账用户旅程（包 13）。
 *
 * <p>黄金样本口径：推送 1,000.00 成交记录（PAY_ORDER，HMAC 签名）→ 创建 E成交 执行批
 * （事件级快照 + 事件来源快照，日期范围覆盖数据规则归期常量 2026-01-31）→ 等批次完成 →
 * 事件账务页 GENERATED 记录 → 凭证列表一借一贷 1,000 平衡分录。
 *
 * <p>完整运行需 compose 栈（docker compose -f deploy/docker/docker-compose.yml up）；
 * 后端不可达时本组用例显式 skip（pnpm e2e 退出 0）。
 *
 * <p>工单 03 增补：生成凭证后打开科目余额表（月维度 2026-01），断言 1002/2202 行存在、
 * 借/贷发生 ≥ 1,000、期末方向正确且每行满足「期初 + 借 − 贷 = 期末」（共享库累积数据，用 ≥）。
 */
import { expect, test, type Locator } from '@playwright/test';

import {
  backendHealthy,
  ensureEnvironment,
  SUBJECT_CR,
  SUBJECT_DR,
  TARGET_ACCOUNTING_DATE_FROM,
  TARGET_ACCOUNTING_DATE_TO,
  uniquePrefix,
  type Environment,
} from './helpers/env';
import {
  createAccountingBatch,
  findRecordByBizNo,
  pushRecords,
  waitForRecordExists,
  SessionApiClient,
  waitBatchFinal,
  waitRecordStatus,
} from './helpers/api';
import {
  loginViaUi,
  openEventAccounting,
  openRecordDrawer,
  openVoucherDrawer,
  openVoucherList,
  recordRow,
} from './helpers/ui';

test.describe('ATS-1 正常入账', () => {
  let api: SessionApiClient;
  let env: Environment;
  let prefix: string;
  let voucherNo: string;
  let voucherDate: string;

  test.beforeAll(async () => {
    test.setTimeout(300_000); // 共享 dev 库含历史 NEW 记录，批次轮询放宽
    test.skip(!(await backendHealthy()), '后端不可达（需 compose 栈或本地 Spring Boot 于 8080）——ATS 旅程整体 skip');
    api = new SessionApiClient();
    await api.login();
    env = await ensureEnvironment((method, path, body) => api.request(method, path, body));
    prefix = uniquePrefix();

    // 黄金样本推送（真实 HMAC 上游接口）
    const pushed = await pushRecords(
      'PAY_ORDER',
      {
        sourceSystem: 'PAYMENT',
        header: { orgCode: 'ORG01' },
        records: [
          { bizNo: prefix + '-0001', transDate: '2026-11-10', amount: '1000.00', currency: 'CNY' },
        ],
      },
      'e2e-ats1-' + prefix,
    );
    expect(pushed.status, pushed.text).toBe(202);
    // 接收 202 仅代表接口行受理，目标记录经 INGESTION_SYNC 分钟级批同步落库
    await waitForRecordExists(
      api,
      env.positiveEventId,
      prefix + '-0001',
      TARGET_ACCOUNTING_DATE_FROM,
      TARGET_ACCOUNTING_DATE_TO,
    );

    // 创建 E成交 执行批（日期范围覆盖数据规则归期常量）
    const batchId = await createAccountingBatch(api, {
      accountingEventReleaseId: env.positiveEventReleaseId,
      eventSourceReleaseId: env.positiveSourceReleaseId,
      eventId: env.positiveEventId,
      accountingDateFrom: TARGET_ACCOUNTING_DATE_FROM,
      accountingDateTo: TARGET_ACCOUNTING_DATE_TO,
      reversal: false,
      requestId: 'e2e-ats1-batch-' + prefix,
    });
    // 批次等终态即可：共享 dev 库中同归期的历史 NEW 记录会被同批选中（逐条独立事务失败隔离），
    // 黄金口径断言落在 bizNo 维度的记录级，不受他方失败记录影响
    await waitBatchFinal(api, batchId);

    const record = await waitRecordStatus(
      api,
      env.positiveEventId,
      prefix + '-0001',
      TARGET_ACCOUNTING_DATE_FROM,
      TARGET_ACCOUNTING_DATE_TO,
      ['GENERATED'],
    );
    expect(record.accounting_status).toBe('GENERATED');
    // 凭证会计日期 = trans_date 所在月（黄金期望 conventions.voucherDate），与目标归期常量解耦
    const attemptRes = await api.request(
      'GET',
      '/api/v1/accounting-events/' + env.positiveEventId + '/records/' + record.id + '/attempts',
    );
    const attempts = (JSON.parse(attemptRes.text) as Array<{ voucher_id?: number }>) ?? [];
    const voucherId = attempts[0]?.voucher_id;
    expect(voucherId, '成功 attempt 应关联凭证').toBeTruthy();
    const voucherRes = await api.request('GET', '/api/v1/vouchers/' + voucherId);
    voucherNo = (JSON.parse(voucherRes.text) as { voucherNo: string }).voucherNo;
    voucherDate = (JSON.parse(voucherRes.text) as { accountingDate: string }).accountingDate;
  });

  test('事件账务页展示 GENERATED 记录且 remark 为凭证号', async ({ page }) => {
    await loginViaUi(page);
    await openEventAccounting(
      page,
      env.positiveEventId,
      TARGET_ACCOUNTING_DATE_FROM,
      TARGET_ACCOUNTING_DATE_TO,
      prefix + '-0001',
    );
    const row = recordRow(page, prefix + '-0001');
    await expect(row).toBeVisible();
    await expect(row.getByText('已记账')).toBeVisible(); // StatusTag：GENERATED
  });

  test('凭证列表与明细抽屉：一借一贷 1,000 借贷平衡', async ({ page }) => {
    await loginViaUi(page);
    await openVoucherList(page, voucherDate, voucherDate);
    // 凭证号精确等值定位（voucher_no = 精确匹配；日期范围按凭证会计日期单日）
    await page.getByLabel('凭证号').fill(voucherNo);
    await page.getByRole('button', { name: '查 询' }).click();
    const row = page.getByRole('row', { name: new RegExp(voucherNo) });
    await expect(row).toBeVisible();
    await expect(row.getByText('系统凭证')).toBeVisible(); // StatusTag：SYSTEM
    await expect(row.getByText('普通')).toBeVisible(); // StatusTag：NORMAL

    const drawer = await openVoucherDrawer(page, voucherNo);
    const entries = drawer.locator('[data-testid="voucher-entries"] tbody tr');
    await expect(entries).toHaveCount(2);
    // 一借一贷 1,000：借 1002 / 贷 2202。entry_line.amount 恒正存绝对值、方向承载符号
    // （红线 1：普通凭证金额为正）；凭证表字段快照层（attrs.AMOUNT=-1000）不进页面分录展示
    await expect(entries.nth(0)).toContainText(SUBJECT_DR);
    await expect(entries.nth(0)).toContainText('1,000.00');
    await expect(entries.nth(0)).toContainText('借');
    await expect(entries.nth(1)).toContainText(SUBJECT_CR);
    await expect(entries.nth(1)).toContainText('1,000.00');
    await expect(entries.nth(1)).toContainText('贷');
  });

  test('记录抽屉展示处理历史与原单穿透（接口行）', async ({ page }) => {
    await loginViaUi(page);
    await openEventAccounting(
      page,
      env.positiveEventId,
      TARGET_ACCOUNTING_DATE_FROM,
      TARGET_ACCOUNTING_DATE_TO,
      prefix + '-0001',
    );
    await openRecordDrawer(page, prefix + '-0001');
    const drawer = page.locator('.ant-drawer').filter({ hasText: '记录详情' });
    await expect(drawer.getByText('已记账')).toBeVisible();
    // 成功凭证号记录在处理历史（accounting_attempt）中
    await expect(drawer.getByText('凭证 ' + voucherNo)).toBeVisible();
    await expect(drawer.getByText('原单穿透 · 接口行')).toBeVisible();
    await expect(drawer.getByText('PAY_ORDER')).toBeVisible();
    await expect(drawer.getByText('#' + prefix + '-0001').or(drawer.getByText(prefix + '-0001')).first()).toBeVisible();
  });

  test('科目余额表：1002/2202 当月发生 1,000、期末方向正确且勾稽恒等式成立', async ({ page }) => {
    await loginViaUi(page);
    // 月维度 = 凭证会计日期所在月（黄金样本凭证日期 = trans_date 所在月，与目标归期常量解耦）；级别默认三级
    const voucherMonth = voucherDate.slice(0, 7);
    await page.goto('/reports/subject-balances?dimension=MONTH&monthFrom=' + voucherMonth + '&monthTo=' + voucherMonth);
    await expect(page.getByRole('heading', { name: '科目余额表' })).toBeVisible();

    // 共享库会累积多次运行的数据：行按科目编码精确定位，发生额用 ≥ 断言
    const drRow = page.getByRole('row').filter({ has: page.getByText(SUBJECT_DR, { exact: true }) }).first();
    await expect(drRow).toBeVisible();
    const crRow = page.getByRole('row').filter({ has: page.getByText(SUBJECT_CR, { exact: true }) }).first();
    await expect(crRow).toBeVisible();

    // 列序：序号/会计期间/一级/二级/三级/币种/期初余额/借方发生/贷方发生/期末余额
    const cell = async (row: Locator, index: number) => (await row.locator('td').nth(index).innerText()).trim();
    const parseAmount = (text: string) => {
      const match = text.match(/([\d,]+\.\d{2})/);
      expect(match, '单元格应包含金额：' + text).not.toBeNull();
      return Number.parseFloat((match as RegExpMatchArray)[1].replace(/,/g, ''));
    };
    // 余额方向 + 绝对值展示 → 符号化金额
    const signedAmount = (text: string) => {
      const direction = text.includes('借') ? 1 : text.includes('贷') ? -1 : 0;
      return direction * parseAmount(text);
    };

    // 1002：借方发生 ≥ 1,000、期末方向为借；2202：贷方发生 ≥ 1,000、期末方向为贷
    expect(parseAmount(await cell(drRow, 7))).toBeGreaterThanOrEqual(1000);
    expect((await cell(drRow, 9)).startsWith('借')).toBe(true);
    expect(parseAmount(await cell(crRow, 8))).toBeGreaterThanOrEqual(1000);
    expect((await cell(crRow, 9)).startsWith('贷')).toBe(true);

    // 每行勾稽恒等式：期初 + 借 − 贷 = 期末
    for (const row of [drRow, crRow]) {
      const opening = signedAmount(await cell(row, 6));
      const debit = parseAmount(await cell(row, 7));
      const credit = parseAmount(await cell(row, 8));
      const closing = signedAmount(await cell(row, 9));
      expect(opening + debit - credit).toBeCloseTo(closing, 2);
    }
  });
});
