import { fileURLToPath, URL } from 'node:url';
import react from '@vitejs/plugin-react';
import { defineConfig } from 'vite';

export default defineConfig({
  plugins: [react()],
  resolve: {
    alias: {
      '@': fileURLToPath(new URL('./src', import.meta.url)),
    },
  },
  server: {
    port: 5173,
    // 固定绑定 IPv4：Playwright webServer 探活地址为 127.0.0.1:5173，
    // 避免 Vite 默认仅监听 IPv6 ::1 导致探活超时
    host: '127.0.0.1',
  },
});
