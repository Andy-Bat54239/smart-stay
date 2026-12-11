import { defineConfig, loadEnv } from 'vite';
import path from 'path';
import react from '@vitejs/plugin-react';
import tailwindcss from '@tailwindcss/vite';

export default defineConfig(({ mode }) => {
  const env = loadEnv(mode, process.cwd(), 'VITE_');
  return {
    plugins: [react(), tailwindcss()],
    resolve: { alias: { '@': path.resolve(__dirname, './src') } },
    // Same origin for the app and the API in dev, so the session and CSRF cookies just work.
    server: {
      proxy: { '/api': { target: env.VITE_API_TARGET || 'http://localhost:8088', changeOrigin: false } },
      // the end-to-end tests write files here while pages are open; a change must not reload the app
      watch: { ignored: ['**/e2e/**', '**/test-results/**', '**/playwright-report/**'] },
    },
  };
});
