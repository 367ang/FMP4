import { fileURLToPath, URL } from 'node:url';
import react from '@vitejs/plugin-react';
import { defineConfig } from 'vitest/config';

// CI runner 默认 UTC，本地开发为 Asia/Shanghai；任务中心时间断言按带 +08:00 的夹具展期，
// 固定时区以保证 CI 与本地同口径（forks worker 继承该环境变量，Date 初始化前即生效）。
process.env.TZ = 'Asia/Shanghai';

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
    // 池与并发（跨文件互扰对策，P4-13 收口前后两轮实测收敛）：
    // 1) threads 池多 workers 并发渲染 antd 重组件时，CPU 争抢会把 findBy*/waitFor
    //    的异步等待拖过预算，表现为「单独跑绿、全量偶发红」的伪隔离问题（如
    //    FilterGroupListPage 渲染标题 / VoucherListPage 复核确认 / EventAccountingPage
    //    未选事件提示）；2) vitest 默认 isolate 每文件独立模块图与 jsdom 环境，
    //    不存在模块级状态跨文件泄漏——互扰源是并发资源竞争，不是共享状态；
    // 3) 同机有 e2e/构建等其他负载时，2 workers 仍会把单用例拖到数百秒，故本地
    //    与 CI 统一 forks 单 worker 顺序执行（与 CI 完全同口径，负载无关确定性）；
    //    代价是全量时长 ~15-25 分钟，稳定优先。
    pool: 'forks',
    maxWorkers: 1,
    testTimeout: 120000,
    hookTimeout: 60000,
    // e2e/ 为 Playwright 用例（pnpm e2e 运行），不纳入 Vitest 收集范围
    exclude: ['**/node_modules/**', '**/e2e/**'],
  },
});
