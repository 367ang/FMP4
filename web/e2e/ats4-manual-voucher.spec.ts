/**
 * ATS-4 手工凭证用户旅程（包 13）——回归升级版（P2-04 冻结端点 + 科目下拉 FROZEN 修复后）。
 *
 * <p>全 UI 步骤：录入页动态表单选凭证表、科目下拉选 FROZEN 末级科目（1002/2202）、
 * 录两行不平（300/500）→ 保存被拒（前端 BigInt 预检完整提示 + 后端 POST_VOUCHER_UNBALANCED
 * 权威校验兜底断言）→ 修正平衡（300/300）→ 保存 PENDING（待复核/未生效，不进汇总前置展示）→
 * 凭证列表 → 明细抽屉复核通过（危险确认 ConfirmDangerModal）→ 生效（同事务一次投影）。
 *
 * <p>凭证表下拉仅加载前 200 条（pageSize=200）：共享 dev 库模板总数超窗时 VT_PAY_P4 可能
 * 不在选项窗口（环境数据量问题，非产品缺陷）——用环境前置解析的窗口内首个无必输动态字段
 * FROZEN 模板驱动表单（分录保留字段 AMOUNT/DIRECTION/SUBJECT/SUMMARY 对任意凭证表同构）；
 * VT_PAY_P4 冻结回归经新端点在 helpers/env.ts 覆盖。
 *
 * <p>完整运行需 compose 栈（docker compose -f deploy/docker/docker-compose.yml up）。
 */
import { expect, test, type Page } from '@playwright/test';

import {
  backendHealthy,
  ensureEnvironment,
  SUBJECT_CR,
  SUBJECT_DR,
  uniquePrefix,
  type Environment,
} from './helpers/env';
import { SessionApiClient } from './helpers/api';
import { loginViaUi, openVoucherList } from './helpers/ui';

const LOCAL_TODAY = () => {
  const now = new Date();
  const offset = now.getTimezoneOffset() * 60000;
  return new Date(now.getTime() - offset).toISOString().slice(0, 10);
};

/**
 * antd Select 的 combobox 序号定位（稳定序：0=凭证表，1/2=行1科目/方向，3/4=行2科目/方向）。
 * 不按占位文本过滤——占位在选中后消失，序号会漂移；combobox 节点恒定。
 */
const headerTemplateCombobox = (page: Page) => page.getByRole('combobox').nth(0);
const subjectCombobox = (page: Page, line: 0 | 1) => page.getByRole('combobox').nth(1 + line * 2);
const directionCombobox = (page: Page, line: 0 | 1) => page.getByRole('combobox').nth(2 + line * 2);
async function pickOption(page: Page, combobox: Locator, text: string): Promise<void> {
  // antd 下拉结构：隐藏 a11y 镜像（role=option，height:0）+ 可见 rc-virtual-list 项——
  // 必须点可见的 .ant-select-item-option（:visible 过滤），role=option 是不可点击的镜像；
  // combobox 点击收进重试循环（aria-expanded 已开则不再点，防二次点击把下拉关上），
  // 虚拟列表渲染存在瞬时竞态，短超时重试三次
  const option = page
    .locator('.ant-select-dropdown:not(.ant-select-dropdown-hidden) .ant-select-item-option:visible')
    .filter({ hasText: text })
    .first();
  for (let attempt = 0; attempt < 3; attempt++) {
    try {
      if ((await combobox.getAttribute('aria-expanded')) !== 'true') {
        await combobox.click({ timeout: 5000 });
      }
      await option.click({ timeout: 5000 });
      return;
    } catch {
      await page.waitForTimeout(600);
    }
  }
  await combobox.click();
  await expect(option).toBeVisible({ timeout: 10000 });
  await option.click();
}

test.describe('ATS-4 手工凭证', () => {
  let api: SessionApiClient;
  let env: Environment;
  let prefix: string;

  test.beforeAll(async () => {
    test.skip(!(await backendHealthy()), '后端不可达（需 compose 栈或本地 Spring Boot 于 8080）——ATS 旅程整体 skip');
    api = new SessionApiClient();
    await api.login();
    env = await ensureEnvironment((method, path, body) => api.request(method, path, body));
    prefix = uniquePrefix();
  });

  test('录入页动态表单：凭证表/科目下拉/分录行/借贷合计', async ({ page }) => {
    test.setTimeout(120_000); // 表单/下拉交互链
    test.skip(!env.voucherTemplateFrozen, '凭证表 VT_PAY_P4 未能冻结（冻结端点与 psql 兜底均失败）——ATS-4 skip');
    test.skip(env.uiTemplateId === 0, '凭证表下拉前 200 窗口内无可用 FROZEN 模板——ATS-4 skip');
    await loginViaUi(page);
    await page.goto('/accounting/manual-vouchers');
    await expect(page.getByRole('heading', { name: '手工凭证录入' })).toBeVisible();

    // 凭证表下拉（仅列 FROZEN 模板）：按夹具编码选结构等价模板——
    // 共享库漂移下盲选 first() 会命中 IT_* 集成测试模板，字段结构与黄金口径不一致
    await pickOption(page, headerTemplateCombobox(page), env.uiTemplateCode);
    // 选中后「添加分录行」解禁（模板驱动动态字段渲染）
    await expect(page.getByRole('button', { name: '添加分录行' })).toBeEnabled({ timeout: 10000 });

    // 科目下拉（FROZEN 末级）：1002/2202 可选（科目下拉 FROZEN 过滤修复后回归点）
    const addLine = page.getByRole('button', { name: '添加分录行' });
    await addLine.click();
    await addLine.click();
    await expect(page.getByText('第 2 行')).toBeVisible();
    await pickOption(page, subjectCombobox(page, 0 as 0 | 1), SUBJECT_DR);
    await expect(
      page.locator('.ant-select-selection-item').filter({ hasText: SUBJECT_DR }).first(),
    ).toBeVisible();
    await pickOption(page, subjectCombobox(page, 1 as 0 | 1), SUBJECT_CR);
    await expect(
      page.locator('.ant-select-selection-item').filter({ hasText: SUBJECT_CR }).first(),
    ).toBeVisible();

    // 借贷合计展示（前端 BigInt 按分预检，不平禁止提交）
    await expect(page.getByText('借方合计')).toBeVisible();
    await expect(page.getByText('贷方合计')).toBeVisible();
    await expect(page.getByText('账务不平（差额')).not.toBeVisible();
  });

  test('UI 录两行不平 → 保存被拒 → 修正平衡 → 保存 PENDING → 危险确认复核 → 生效', async ({ page }) => {
    test.skip(!env.voucherTemplateFrozen, '凭证表 VT_PAY_P4 未能冻结（冻结端点与 psql 兜底均失败）——ATS-4 skip');
    test.skip(env.uiTemplateId === 0, '凭证表下拉前 200 窗口内无可用 FROZEN 模板——ATS-4 skip');
    test.setTimeout(120_000); // 表单交互 + 权威校验 + 列表/抽屉复核全链
    await loginViaUi(page);
    await page.goto('/accounting/manual-vouchers');
    await expect(page.getByRole('heading', { name: '手工凭证录入' })).toBeVisible();

    // 1) 选凭证表（窗口内首个可用 FROZEN 模板）+ 凭证摘要
    await pickOption(page, headerTemplateCombobox(page), env.uiTemplateCode);
    await expect(page.getByRole('button', { name: '添加分录行' })).toBeEnabled({ timeout: 10000 });
    await page.getByPlaceholder('如 手工补录摊销').fill('ATS-4 UI 手工凭证 ' + prefix);

    // 2) 两行分录：借 1002 300.00 / 贷 2202 500.00（不平）
    const addLine = page.getByRole('button', { name: '添加分录行' });
    await addLine.click();
    await addLine.click();
    await expect(page.getByText('第 2 行')).toBeVisible();
    for (const line of [0, 1] as const) {
      await pickOption(page, subjectCombobox(page, line), line === 0 ? SUBJECT_DR : SUBJECT_CR);
      await pickOption(page, directionCombobox(page, line), line === 0 ? 'DR 借' : 'CR 贷');
    }
    // 必输动态字段（凭证表定义渲染，如 VALUE1 占位符「金额」）逐行填写——
    // exact 匹配避免与保留字段金额框（占位符「金额（如 100.00）」）子串冲突
    for (const extra of env.uiRequiredExtras) {
      const extras = page.getByPlaceholder(extra, { exact: true });
      await expect(extras).toHaveCount(2);
      await extras.nth(0).fill('1.00');
      await extras.nth(1).fill('1.00');
    }
    await page.getByPlaceholder('金额（如 100.00）').nth(0).fill('300.00');
    await page.getByPlaceholder('金额（如 100.00）').nth(1).fill('500.00');

    // 3) 不平预检展示（差额 200.00）→ 保存被拒（前端预检完整提示）
    await expect(page.getByText('账务不平（差额')).toBeVisible();
    await page.getByRole('button', { name: '保 存' }).click();
    await expect(page.getByText('账务不平，保存失败')).toBeVisible(); // antd message 完整提示

    // 3b) 后端权威校验兜底断言（API 直推不平单 → POST_VOUCHER_UNBALANCED 完整错误体）
    const unbalanced = await api.request('POST', '/api/v1/vouchers', {
      voucherTemplateId: env.voucherTemplateId,
      accountingDate: LOCAL_TODAY(),
      summary: 'ATS-4 权威校验兜底 ' + prefix,
      currency: 'CNY',
      lines: [
        { subjectCode: SUBJECT_DR, direction: 'DR', amount: '300.00', summary: '不平借行' },
        { subjectCode: SUBJECT_CR, direction: 'CR', amount: '500.00', summary: '不平贷行' },
      ],
      requestId: 'e2e-ats4-bad-' + prefix,
    });
    expect(unbalanced.status).toBe(400);
    const errBody = JSON.parse(unbalanced.text) as { code: string; message: string };
    expect(errBody.code).toBe('POST_VOUCHER_UNBALANCED');
    expect(errBody.message).toContain('借贷不平衡');

    // 4) 修正平衡（贷行 500 → 300）→ 借贷平衡 → UI 保存 PENDING
    await page.getByPlaceholder('金额（如 100.00）').nth(1).fill('300.00');
    await expect(page.getByText('借贷平衡', { exact: true })).toBeVisible();
    await page.getByRole('button', { name: '保 存' }).click();
    const successToast = page.getByText(/手工凭证已保存（待复核 PENDING），凭证号 MAN-/);
    await expect(successToast).toBeVisible({ timeout: 15000 });
    const toastText = await successToast.textContent();
    const voucherNo = /MAN-\d{6}-\d{6}/.exec(toastText ?? '')?.[0];
    expect(voucherNo, '成功提示应含凭证号').toBeTruthy();

    // 5) 凭证列表（当日窗口）：PENDING 手工凭证不进汇总前置状态展示
    await openVoucherList(page, LOCAL_TODAY(), LOCAL_TODAY());
    await page.getByLabel('凭证号').fill(voucherNo as string);
    await page.getByRole('button', { name: '查 询' }).click();
    const row = page.getByRole('row', { name: new RegExp(voucherNo as string) });
    await expect(row).toBeVisible();
    await expect(row.getByText('待复核')).toBeVisible();
    await expect(row.getByText('未生效')).toBeVisible();
    await expect(row.getByText('手工凭证', { exact: true })).toBeVisible(); // StatusTag：MANUAL（摘要文本亦含该词，须精确匹配）

    // 6) 明细抽屉复核通过（危险确认：影响范围 = 同事务生效进汇总投影）
    await row.getByRole('button', { name: '分录明细' }).click();
    const drawer = page.locator('.ant-drawer').filter({ hasText: '凭证明细 · ' + voucherNo });
    await expect(drawer).toBeVisible();
    await expect(drawer.getByRole('button', { name: '复核通过' })).toBeVisible();
    await drawer.getByRole('button', { name: '复核通过' }).click();
    const confirmModal = page.locator('.ant-modal').filter({ hasText: '确认复核通过凭证' });
    await expect(confirmModal).toBeVisible();
    await expect(confirmModal.getByText('汇总投影')).toBeVisible();
    await confirmModal.getByRole('button', { name: '确认复核通过' }).click();

    // 7) 生效断言：已复核 + 已生效（同事务一次投影）
    await expect(row.getByText('已复核')).toBeVisible({ timeout: 10000 });
    await expect(row.getByText('已生效')).toBeVisible();
  });
});
