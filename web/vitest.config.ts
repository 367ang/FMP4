import { fileURLToPath, URL } from 'node:url';
import react from '@vitejs/plugin-react';
import { defineConfig } from 'vitest/config';

// CI runner 仅 2 vCPU：threads 池多 worker 并行 antd 组件测试会大面积超时，
// 改用单 forks 顺序执行 + 放宽超时；本地多核保持 forks 池 + 2 workers 快跑。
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
    // 池与并发（跨文件互扰对策，P4-13 收口前实测）：
    // 1) threads 池 4 workers 并发渲染 antd 重组件时，CPU 争抢会把 findBy*/waitFor
    //    的异步等待拖过预算，表现为「单独跑绿、全量偶发红」的伪隔离问题（如
    //    FilterGroupListPage 渲染标题 / VoucherListPage 复核确认 / EventAccountingPage
    //    未选事件提示）；2) vitest 默认 isolate 每文件独立模块图与 jsdom 环境，
    //    不存在模块级状态跨文件泄漏——互扰源是并发资源竞争，不是共享状态。
    // 故本地改 forks 池 + 2 workers（进程隔离且并发减半，实测全量稳定），CI 维持
    // forks 单 worker 顺序执行；antd 组件测试单用例可达 7~17s，预算按此放宽。
    pool: 'forks',
    maxWorkers: isCI ? 1 : 2,
    testTimeout: isCI ? 120000 : 120000,
    hookTimeout: isCI ? 60000 : 60000,
    // e2e/ 为 Playwright 用例（pnpm e2e 运行），不纳入 Vitest 收集范围
    exclude: ['**/node_modules/**', '**/e2e/**'],
  },
});
