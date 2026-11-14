import { expect, test } from '@playwright/test';

/**
 * E2E 最小用例（P1-08-e）：访问首页断言标题与品牌文案。
 *
 * <p>首页（/）在未登录时会被 RequireAuth 重定向到 /login；登录页含
 * 「FMP4 会计中台」品牌标题。本用例以登录页为入口断言，后续 ATS-1～5 用例
 * 在此基础上补充登录态后的业务页面。
 */
test('访问首页重定向到登录页并展示品牌标题', async ({ page }) => {
  await page.goto('/');
  // 未登录 → 重定向 /login，展示品牌文案
  await expect(page).toHaveURL(/\/login/);
  await expect(page.getByText('FMP4 会计中台')).toBeVisible();
});
