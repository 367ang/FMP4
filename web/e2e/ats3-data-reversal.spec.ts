/**
 * ATS-3 红冲（数据驱动冲销）用户旅程（包 13，ADR-0005/0006）。
 *
 * <p>正常入账 600.00 → 跨月取消样本口径推 PAY_ORDER_CANCEL（cancel_date=2026-12-15）→
 * E取消 批（冲销路径）→ 冲销凭证 V' 落取消月（凭证会计日期 = cancel_date，取消账务落取消发生
 * 期间）→ 凭证列表断言：REVERSAL 红冲凭证存在、负数红字、原凭证穿透入口可点、回链展示 →
 * 事件账务 A 状态 REV_GENERATED 展示。
 *
 * <p>完整运行需 compose 栈（docker compose -f deploy/docker/docker-compose.yml up）。
 */
import { expect, test } from '@playwright/test';

import {
  backendHealthy,
  ensureEnvironment,
  TARGET_ACCOUNTING_DATE_FROM,
  TARGET_ACCOUNTING_DATE_TO,
  uniquePrefix,
  type Environment,
} from './helpers/env';
import {
  createAccountingBatch,
  pushRecords,
  waitForRecordExists,
  SessionApiClient,
  waitBatchFinal,
  waitRecordStatus,
} from './helpers/api';
import { loginViaUi, openEventAccounting, openVoucherDrawer, openVoucherList, recordRow } from './helpers/ui';

test.describe('ATS-3 红冲（数据驱动冲销）', () => {
  let api: SessionApiClient;
  let env: Environment;
  let prefix: string;
  let forwardVoucherNo: string;
  let reversalVoucherNo: string;

  test.beforeAll(async () => {
    test.setTimeout(300_000); // 正向批 + 冲销批两段异步链路
    test.skip(!(await backendHealthy()), '后端不可达（需 compose 栈或本地 Spring Boot 于 8080）——ATS 旅程整体 skip');
    api = new SessionApiClient();
    await api.login();
    env = await ensureEnvironment((method, path, body) => api.request(method, path, body));
    prefix = uniquePrefix();

    // 1) 正常入账 600.00（transDate 2026-11-12）
    const fwd = await pushRecords(
      'PAY_ORDER',
      {
        sourceSystem: 'PAYMENT',
        header: { orgCode: 'ORG01' },
        records: [{ bizNo: prefix + '-0003', transDate: '2026-11-12', amount: '600.00', currency: 'CNY' }],
      },
      'e2e-ats3-fwd-' + prefix,
    );
    expect(fwd.status).toBe(202);
    await waitForRecordExists(
      api,
      env.positiveEventId,
      prefix + '-0003',
      TARGET_ACCOUNTING_DATE_FROM,
      TARGET_ACCOUNTING_DATE_TO,
    );
    const fwdBatchId = await createAccountingBatch(api, {
      accountingEventReleaseId: env.positiveEventReleaseId,
      eventSourceReleaseId: env.positiveSourceReleaseId,
      eventId: env.positiveEventId,
      accountingDateFrom: TARGET_ACCOUNTING_DATE_FROM,
      accountingDateTo: TARGET_ACCOUNTING_DATE_TO,
      reversal: false,
      requestId: 'e2e-ats3-fwdBatch-' + prefix,
    });
    await waitBatchFinal(api, fwdBatchId); // 等终态即可（共享库历史 NEW 记录同批失败隔离，见 ATS-1 注释）
    const fwdRecord = await waitRecordStatus(
      api,
      env.positiveEventId,
      prefix + '-0003',
      TARGET_ACCOUNTING_DATE_FROM,
      TARGET_ACCOUNTING_DATE_TO,
      ['GENERATED'],
    );
    const attemptRes = await api.request(
      'GET',
      '/api/v1/accounting-events/' + env.positiveEventId + '/records/' + fwdRecord.id + '/attempts',
    );
    const attempts = (JSON.parse(attemptRes.text) as Array<{ voucher_id?: number }>) ?? [];
    const voucherRes = await api.request('GET', '/api/v1/vouchers/' + attempts[0]?.voucher_id);
    forwardVoucherNo = (JSON.parse(voucherRes.text) as { voucherNo: string }).voucherNo;

    // 2) 跨月取消样本口径（cancelBizNo 唯一键，cancel_date 2026-12-15）
    const cancel = await pushRecords(
      'PAY_ORDER_CANCEL',
      {
        sourceSystem: 'PAYMENT',
        interfaceCode: 'PAY_ORDER_CANCEL',
        header: {},
        records: [{ cancelBizNo: prefix + '-CXL', orderNo: prefix + '-0003', cancelDate: '2026-12-15' }],
      },
      'e2e-ats3-cxl-' + prefix,
    );
    expect(cancel.status).toBe(202);
    await waitForRecordExists(
      api,
      env.reverseEventId,
      prefix + '-CXL',
      '2026-12-01',
      '2026-12-31',
    );

    // 3) E取消 批（冲销路径：reversal=true，日期范围覆盖 B 表归期 = cancel_date）
    const cancelBatchId = await createAccountingBatch(api, {
      accountingEventReleaseId: env.reverseEventReleaseId,
      eventSourceReleaseId: env.reverseSourceReleaseId,
      eventId: env.reverseEventId,
      accountingDateFrom: '2026-12-01',
      accountingDateTo: '2026-12-31',
      reversal: true,
      requestId: 'e2e-ats3-cxlBatch-' + prefix,
    });
    await waitBatchFinal(api, cancelBatchId);
    const bRecord = await waitRecordStatus(
      api,
      env.reverseEventId,
      prefix + '-CXL',
      '2026-12-01',
      '2026-12-31',
      ['GENERATED'],
    );

    // 4) A 侧状态联动 REV_GENERATED + 冲销凭证定位
    const aRecord = await waitRecordStatus(
      api,
      env.positiveEventId,
      prefix + '-0003',
      TARGET_ACCOUNTING_DATE_FROM,
      TARGET_ACCOUNTING_DATE_TO,
      ['REV_GENERATED'],
    );
    expect(aRecord.reversal_status).toBe('REVERSED');
    expect(aRecord.reversal_date).toBe('2026-12-15');
    // 冲销凭证经 B 记录 attempt 精确定位（凭证号模糊查询会被共享库历史凭证污染）
    const bAttemptRes = await api.request(
      'GET',
      '/api/v1/accounting-events/' + env.reverseEventId + '/records/' + bRecord.id + '/attempts',
    );
    const bAttempts = (JSON.parse(bAttemptRes.text) as Array<{ voucher_id?: number }>) ?? [];
    const reversalRes = await api.request('GET', '/api/v1/vouchers/' + bAttempts[0]?.voucher_id);
    const reversalVoucher = JSON.parse(reversalRes.text) as { voucherNo: string; entryKind: string };
    expect(reversalVoucher.entryKind).toBe('REVERSAL');
    reversalVoucherNo = reversalVoucher.voucherNo;
  });

  test('凭证列表：红冲凭证存在（负数红字、原凭证穿透、回链）', async ({ page }) => {
    await loginViaUi(page);
    // 凭证查询 31 天跨度约束：窗口取 2026-11-15 ~ 2026-12-15（覆盖冲销凭证会计日期 12-15）
    await openVoucherList(page, '2026-11-15', '2026-12-15');
    await page.getByLabel('凭证号').fill(reversalVoucherNo);
    await page.getByRole('button', { name: '查 询' }).click();
    const reversalRow = page.getByRole('row', { name: new RegExp(reversalVoucherNo) });
    await expect(reversalRow).toBeVisible();
    await expect(reversalRow.getByText('红冲凭证')).toBeVisible(); // StatusTag：REVERSAL

    // 冲销凭证明细：负数金额（红字）+ 原凭证穿透入口可点
    const drawer = await openVoucherDrawer(page, reversalVoucherNo);
    const entries = drawer.locator('[data-testid="voucher-entries"] tbody tr');
    await expect(entries.nth(0)).toContainText('-600.00'); // 借方红字（负数）
    await expect(entries.nth(1)).toContainText('600.00'); // 贷方正数
    const link = drawer.getByRole('button', { name: new RegExp('查看原凭证') });
    await expect(link).toBeVisible();
    await expect(link).toContainText(forwardVoucherNo);
    await link.click();
    // 穿透切换到原凭证抽屉（双向回链）
    const originalDrawer = page.locator('.ant-drawer').filter({ hasText: '凭证明细 · ' + forwardVoucherNo });
    await expect(originalDrawer).toBeVisible();
    await expect(originalDrawer.getByText('原凭证已被红冲：有效红冲凭证 ' + reversalVoucherNo)).toBeVisible();
  });

  test('事件账务：A 状态 REV_GENERATED（冲销状态已红冲）', async ({ page }) => {
    await loginViaUi(page);
    await openEventAccounting(
      page,
      env.positiveEventId,
      TARGET_ACCOUNTING_DATE_FROM,
      TARGET_ACCOUNTING_DATE_TO,
      prefix + '-0003',
    );
    const row = recordRow(page, prefix + '-0003');
    await expect(row).toBeVisible();
    // 账务状态 REV_GENERATED 与冲销状态 REVERSED 的 StatusTag 文案同为「已红冲」，断言其一即可
    await expect(row.getByText('已红冲').first()).toBeVisible();
  });
});
