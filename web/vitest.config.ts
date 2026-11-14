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
    // e2e/ 为 Playwright 用例（pnpm e2e 运行），不纳入 Vitest 收集范围
    exclude: ['**/node_modules/**', '**/e2e/**'],
  },
});
