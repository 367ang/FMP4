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
    // dev 环境将 /api 代理到后端（生产由 Nginx 同源反代，见 deploy/nginx/nginx.conf）；
    // 缺失时前端所有 API 请求在 5173 上 404
    proxy: {
      '/api': {
        target: 'http://127.0.0.1:8080',
        changeOrigin: true,
      },
    },
  },
});
