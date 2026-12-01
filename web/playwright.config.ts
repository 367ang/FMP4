import { defineConfig, devices } from '@playwright/test';

/**
 * Playwright 配置（P1-08-e 骨架 + P4 包 13 ATS-1～4 旅程）。
 *
 * <p>最小可运行：访问首页断言标题。本地开发时通过 {@code webServer} 自动启动
 * Vite dev server（复用已有 5173 端口，未启动则拉起）；CI 上同源部署时
 * 可用环境变量 {@code E2E_BASE_URL} 指向被测地址并跳过本地 dev server。
 *
 * <p>ATS 旅程依赖后端（{@code E2E_API_BASE_URL}，默认 127.0.0.1:8080）：不可达时
 * 各 spec beforeAll 显式 skip（退出 0，skipped 合法）。完整运行需 compose 栈
 * （docker compose -f deploy/docker/docker-compose.yml up）。
 *
 * <p>{@code workers: 1} 串行执行各 spec：避免并发旅程在同归期创建批次互相改变
 * 整批统计（批次级断言以串行顺序为准），环境夹具（ensureEnvironment）也因此
 * 无并发竞争。
 */

// 浏览器通道：默认 'chrome'（本地复用系统 Chrome，避免下载 chromium 网络阻塞）；
// 环境变量 PLAYWRIGHT_CHANNEL 设为 'chromium' 或空字符串时不传 channel，
// 回退 Playwright 内置 chromium（CI 已安装内置浏览器时使用）
const channel = process.env.PLAYWRIGHT_CHANNEL ?? 'chrome';
const useChannel = channel !== 'chromium' && channel !== '';

export default defineConfig({
  testDir: './e2e',
  timeout: 30_000,
  expect: { timeout: 10_000 },
  // 串行执行：并发旅程同归期批次可能互相改变整批统计，ATS 旅程按 spec 顺序逐个跑
  workers: 1,
  retries: 0,
  reporter: [['list']],
  use: {
    baseURL: process.env.E2E_BASE_URL ?? 'http://127.0.0.1:5173',
    trace: 'on-first-retry',
  },
  projects: [
    { name: 'chromium', use: { ...devices['Desktop Chrome'], ...(useChannel ? { channel } : {}) } },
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
