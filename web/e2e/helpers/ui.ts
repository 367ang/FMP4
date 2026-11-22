import { expect, type Page } from '@playwright/test';

/**
 * 页面断言公共步骤（选择器全部走语义角色/文本，不依赖脆弱 CSS）。
 *
 * <p>登录走真实 UI（/login 表单提交）；日期范围经 URL search params 预置
 * （页面筛选条件进 URL 的交互约定，绕开 RangePicker 交互脆弱性）。
 */

export const ADMIN_USERNAME = 'admin';
export const ADMIN_PASSWORD = 'admin123';

/** 经登录页 UI 登录（RequireAuth 重定向流）。 */
export async function loginViaUi(page: Page): Promise<void> {
  await page.goto('/accounting/event-accounting');
  await expect(page).toHaveURL(/\/login/);
  await page.getByPlaceholder('admin / viewer').fill(ADMIN_USERNAME);
  await page.getByPlaceholder('请输入密码').fill(ADMIN_PASSWORD);
  await page.getByRole('button', { name: '登 录' }).click();
  // 登录成功后回到来源路由（事件账务页）
  await expect(page).toHaveURL(/accounting\/event-accounting/, { timeout: 15000 });
}

/** 事件账务页（指定事件 + 记录日期范围 + bizNo 过滤）。 */
export async function openEventAccounting(
  page: Page,
  eventId: number,
  dateFrom: string,
  dateTo: string,
  bizNo?: string,
): Promise<void> {
  const query = new URLSearchParams({ eventId: String(eventId), dateFrom, dateTo });
  if (bizNo) query.set('bizNo', bizNo);
  await page.goto('/accounting/event-accounting?' + query.toString());
  await expect(page.getByRole('heading', { name: '事件账务' })).toBeVisible();
}

/** 凭证列表页（日期范围覆盖凭证会计日期）。 */
export async function openVoucherList(page: Page, dateFrom: string, dateTo: string): Promise<void> {
  const query = new URLSearchParams({ dateFrom, dateTo });
  await page.goto('/accounting/vouchers?' + query.toString());
  await expect(page.getByRole('heading', { name: '凭证查询' })).toBeVisible();
}

/** 事件账务列表行（按业务单号定位）。 */
export function recordRow(page: Page, bizNo: string) {
  return page.getByRole('row', { name: new RegExp(bizNo.replace(/[.*+?^${}()|[\]\\]/g, '\\$&')) });
}

/** 打开记录详情抽屉并等待处理历史加载；rowText 用于同 bizNo 多行的行内文本筛选。 */
export async function openRecordDrawer(page: Page, bizNo: string, rowText?: string): Promise<void> {
  const row = rowText
    ? recordRow(page, bizNo).filter({ hasText: rowText })
    : recordRow(page, bizNo);
  await row.getByRole('button', { name: '详情与历史' }).click();
  const drawer = page.locator('.ant-drawer').filter({ hasText: '记录详情' });
  await expect(drawer).toBeVisible();
  await expect(
    drawer.getByText('处理历史（accounting_attempt，append-only）'),
  ).toBeVisible();
  return void 0;
}

/** 凭证列表行打开分录明细抽屉，返回抽屉容器。 */
export async function openVoucherDrawer(page: Page, voucherNo: string) {
  await page
    .getByRole('row', { name: new RegExp(voucherNo.replace(/[.*+?^${}()|[\]\\]/g, '\\$&')) })
    .first()
    .getByRole('button', { name: '分录明细' })
    .click();
  const drawer = page.locator('.ant-drawer').filter({ hasText: '凭证明细 · ' + voucherNo });
  await expect(drawer).toBeVisible();
  await expect(drawer.locator('[data-testid="voucher-entries"] tr')).toHaveCount(3); // 表头 + 2 分录行
  return drawer;
}
