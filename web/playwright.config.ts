import { defineConfig, devices } from '@playwright/test';

/**
 * Playwright 骨架配置（P1-08-e）。
 *
 * <p>最小可运行：访问首页断言标题。本地开发时通过 {@code webServer} 自动启动
 * Vite dev server（复用已有 5173 端口，未启动则拉起）；CI 上同源部署时
 * 可用环境变量 {@code E2E_BASE_URL} 指向被测地址并跳过本地 dev server。
 */
export default defineConfig({
  testDir: './e2e',
  timeout: 30_000,
  retries: 0,
  use: {
    baseURL: process.env.E2E_BASE_URL ?? 'http://127.0.0.1:5173',
    trace: 'on-first-retry',
  },
  projects: [
    // 本地复用系统 Chrome（channel: 'chrome'），避免下载 chromium 网络阻塞；
    // CI 有 chromium 时可将 channel 移除，回退 Playwright 内置浏览器
    { name: 'chromium', use: { ...devices['Desktop Chrome'], channel: 'chrome' } },
  ],
  webServer: process.env.E2E_BASE_URL
    ? undefined
    : {
        command: 'pnpm dev',
        url: 'http://127.0.0.1:5173',
        reuseExistingServer: true,
        timeout: 60_000,
      },
});
