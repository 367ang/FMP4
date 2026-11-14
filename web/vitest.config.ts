import { fileURLToPath, URL } from 'node:url';
import react from '@vitejs/plugin-react';
import { defineConfig } from 'vitest/config';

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
    // 全量测试文件较多（19+），forks 进程池在 macOS 上并发运行 antd 组件测试易出现
    // 偶发超时/竞态；threads 池复用线程、调度更稳，实测 110 用例稳定通过。
    pool: 'threads',
    // antd 组件测试单用例可达 7~15s：限制并发 worker 降低 CPU 争抢，并放宽全局用例超时，
    // 避免全量并发时偶发超时假失败（个别用例显式声明 timeout 不受全局值影响）。
    maxWorkers: 4,
    testTimeout: 30000,
    // e2e/ 为 Playwright 用例（pnpm e2e 运行），不纳入 Vitest 收集范围
    exclude: ['**/node_modules/**', '**/e2e/**'],
  },
});
