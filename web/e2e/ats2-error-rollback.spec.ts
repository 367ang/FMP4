/**
 * ATS-2 失败回滚重生成用户旅程（包 13）。
 *
 * <p>金额缺失记录在接收侧被拒（422 一次性明细，不落目标记录）——旅程改为覆盖「生成阶段
 * 失败」黄金口径：推送 0 金额记录（通过接收校验但分录金额为零无借贷意义）→ 批次 →
 * GENERATED_ERROR + remark 完整展示 → 错误回滚（API，回 NEW 清 remark）→ 修正重推（唯一键
 * bizNo/transDate 防重，原记录更新回 NEW）→ 新批 GENERATED 全程可查。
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
  findRecordByBizNo,
  pushRecords,
  waitForRecordExists,
  SessionApiClient,
  waitBatchFinal,
  waitRecordStatus,
} from './helpers/api';
import { loginViaUi, openEventAccounting, openRecordDrawer, recordRow } from './helpers/ui';

test.describe('ATS-2 失败回滚重生成', () => {
  let api: SessionApiClient;
  let env: Environment;
  let prefix: string;
  const bizNo = (suffix: string) => prefix + '-' + suffix;

  test.beforeAll(async () => {
    test.skip(!(await backendHealthy()), '后端不可达（需 compose 栈或本地 Spring Boot 于 8080）——ATS 旅程整体 skip');
    api = new SessionApiClient();
    await api.login();
    env = await ensureEnvironment((method, path, body) => api.request(method, path, body));
    prefix = uniquePrefix();
  });

  test('金额缺失推送被接收校验拒绝（422 一次性完整明细）', async () => {
    const pushed = await pushRecords(
      'PAY_ORDER',
      {
        sourceSystem: 'PAYMENT',
        header: { orgCode: 'ORG01' },
        records: [{ bizNo: bizNo('MISSING'), transDate: '2026-11-10', amount: null, currency: 'CNY' }],
      },
      'e2e-ats2-missing-' + prefix,
    );
    expect(pushed.status).toBe(422);
    const body = JSON.parse(pushed.text) as {
      code: string;
      details?: { errors?: Array<{ fieldCode?: string; message?: string }> };
    };
    expect(body.code).toBe('ING_RECORDS_INVALID');
    const errors = body.details?.errors ?? [];
    expect(errors.some((e) => e.fieldCode === 'amount' && (e.message ?? '').includes('必输'))).toBe(true);
    // 拒绝记录不落目标层：事件账务查不到该 bizNo
    const missing = await findRecordByBizNo(
      api,
      env.positiveEventId,
      bizNo('MISSING'),
      TARGET_ACCOUNTING_DATE_FROM,
      TARGET_ACCOUNTING_DATE_TO,
    );
    expect(missing).toBeUndefined();
  });

  test('零金额生成失败（GENERATED_ERROR + remark）→ 错误回滚回 NEW → 修正重推 → 新批 GENERATED', async ({ page }) => {
    test.setTimeout(300_000); // 两段批次 + 回滚批 + 页面断言
    // 1) 0 金额入账失败
    const pushed = await pushRecords(
      'PAY_ORDER',
      {
        sourceSystem: 'PAYMENT',
        header: { orgCode: 'ORG01' },
        records: [{ bizNo: bizNo('0002'), transDate: '2026-11-18', amount: '0.00', currency: 'CNY' }],
      },
      'e2e-ats2-zero-' + prefix,
    );
    expect(pushed.status).toBe(202);
    // 接收 202 仅代表接口行受理，目标记录经 INGESTION_SYNC 分钟级批同步落库；
    // 记录在场后建批，避免批次先认领选到空集
    await waitForRecordExists(
      api,
      env.positiveEventId,
      bizNo('0002'),
      TARGET_ACCOUNTING_DATE_FROM,
      TARGET_ACCOUNTING_DATE_TO,
    );
    const failedBatchId = await createAccountingBatch(api, {
      accountingEventReleaseId: env.positiveEventReleaseId,
      eventSourceReleaseId: env.positiveSourceReleaseId,
      eventId: env.positiveEventId,
      accountingDateFrom: TARGET_ACCOUNTING_DATE_FROM,
      accountingDateTo: TARGET_ACCOUNTING_DATE_TO,
      reversal: false,
      requestId: 'e2e-ats2-batch1-' + prefix,
    });
    await waitBatchFinal(api, failedBatchId); // 等终态即可：workers:1 串行执行，无并发同归期批次干扰整批统计（仍以记录级断言为准）
    const failed = await waitRecordStatus(
      api,
      env.positiveEventId,
      bizNo('0002'),
      TARGET_ACCOUNTING_DATE_FROM,
      TARGET_ACCOUNTING_DATE_TO,
      ['GENERATED_ERROR'],
    );
    expect(failed.remark).toContain('分录金额为零');

    // 页面断言：GENERATED_ERROR 状态 + remark 完整展示
    await loginViaUi(page);
    await openEventAccounting(
      page,
      env.positiveEventId,
      TARGET_ACCOUNTING_DATE_FROM,
      TARGET_ACCOUNTING_DATE_TO,
      bizNo('0002'),
    );
    const failedRow = recordRow(page, bizNo('0002'));
    await expect(failedRow).toBeVisible();
    await expect(failedRow.getByText('生成失败')).toBeVisible();
    await expect(failedRow.getByText('分录金额为零')).toBeVisible();

    // 2) 错误回滚（API：12FE 未含回滚入口，回 NEW 清 remark）
    const rollback = await api.request('POST', '/api/v1/accounting-rollbacks', {
      rollbackType: 'ERROR',
      eventId: env.positiveEventId,
      accountingDateFrom: TARGET_ACCOUNTING_DATE_FROM,
      accountingDateTo: TARGET_ACCOUNTING_DATE_TO,
      bizNo: bizNo('0002'),
      requestId: 'e2e-ats2-rb-' + prefix,
      operator: 'admin',
    });
    expect(rollback.status).toBe(202);
    const rolledBack = await waitRecordStatus(
      api,
      env.positiveEventId,
      bizNo('0002'),
      TARGET_ACCOUNTING_DATE_FROM,
      TARGET_ACCOUNTING_DATE_TO,
      ['NEW'],
    );
    expect(rolledBack.accounting_status).toBe('NEW');

    // 3) 修正重推：数据规则 updateExisting=false 且接口唯一键 = bizNo+transDate，
    //    修正数据以新接口行落库（同单号新行）；原失败记录保留全程可查
    const fixed = await pushRecords(
      'PAY_ORDER',
      {
        sourceSystem: 'PAYMENT',
        header: { orgCode: 'ORG01' },
        records: [{ bizNo: bizNo('0002'), transDate: '2026-11-19', amount: '800.00', currency: 'CNY' }],
      },
      'e2e-ats2-fix-' + prefix,
    );
    expect(fixed.status).toBe(202);
    await waitForRecordExists(
      api,
      env.positiveEventId,
      bizNo('0002'),
      TARGET_ACCOUNTING_DATE_FROM,
      TARGET_ACCOUNTING_DATE_TO,
    );

    // 4) 新批重新生成
    const retryBatchId = await createAccountingBatch(api, {
      accountingEventReleaseId: env.positiveEventReleaseId,
      eventSourceReleaseId: env.positiveSourceReleaseId,
      eventId: env.positiveEventId,
      accountingDateFrom: TARGET_ACCOUNTING_DATE_FROM,
      accountingDateTo: TARGET_ACCOUNTING_DATE_TO,
      reversal: false,
      requestId: 'e2e-ats2-batch2-' + prefix,
    });
    await waitBatchFinal(api, retryBatchId);
    await waitRecordStatus(
      api,
      env.positiveEventId,
      bizNo('0002'),
      TARGET_ACCOUNTING_DATE_FROM,
      TARGET_ACCOUNTING_DATE_TO,
      ['GENERATED'],
    );

    // 5) 页面全程可查：失败行（生成失败 + remark 完整）与修正行（已记账）同屏
    await openEventAccounting(
      page,
      env.positiveEventId,
      TARGET_ACCOUNTING_DATE_FROM,
      TARGET_ACCOUNTING_DATE_TO,
      bizNo('0002'),
    );
    await expect(page.getByText('生成失败').first()).toBeVisible(); // 原失败记录行
    await expect(page.getByText('已记账').first()).toBeVisible(); // 修正重推后生成成功的记录行
    // 失败记录抽屉：处理历史 append-only，完整 remark 可查
    await openRecordDrawer(page, bizNo('0002'), '生成失败');
    const drawer = page.locator('.ant-drawer').filter({ hasText: '记录详情' });
    // 同一 remark 在记录行/记录详情/处理历史三处展示，断言其一
    await expect(drawer.getByText('分录金额为零').first()).toBeVisible();
  });
});
