import { fileURLToPath, URL } from 'node:url';
import react from '@vitejs/plugin-react';
import { defineConfig } from 'vitest/config';

// CI runner 仅 2 vCPU：threads 池多 worker 并行 antd 组件测试会大面积超时，
// 改用单 forks 顺序执行 + 放宽超时；本地多核保持 threads 池 + 4 workers 快跑。
const isCI = !!process.env.CI;

export default defineConfig({
  plugins: [react()],
  resolve: {
    alias: {
      '@': fileURLToPath(new URL('./src', import.meta.url)),
    },
  },
  test: {
    environment: 'jsdom',
    globals: true,
    setupFiles: './src/tests/setup.ts',
    css: false,
    // 本地：forks 进程池在 macOS 上并发运行 antd 组件测试易出现偶发超时/竞态，
    // threads 池复用线程、调度更稳；antd 组件测试单用例可达 7~17s（vitest 4 较 v3
    // 略慢，最慢的 SubjectListPage 冻结用例单独跑即 ~17s），4 workers 并发争抢下
    // 按 ~1.3x 放大，故本地预算统一 60s；CI forks 单 worker 顺序执行用例 ≤15s。
    pool: isCI ? 'forks' : 'threads',
    maxWorkers: isCI ? 1 : 4,
    testTimeout: isCI ? 120000 : 60000,
    hookTimeout: isCI ? 60000 : 30000,
    // e2e/ 为 Playwright 用例（pnpm e2e 运行），不纳入 Vitest 收集范围
    exclude: ['**/node_modules/**', '**/e2e/**'],
  },
});
