import react from '@vitejs/plugin-react';
import { defineConfig } from 'vite';
import { fileURLToPath } from 'node:url';

const api = process.env.AI_BUDDY_API_URL ?? 'http://127.0.0.1:8080';
const proxy = {
  '/api': api,
  '/actuator/health/readiness': api,
};

export default defineConfig({
  plugins: [react()],
  server: {
    host: '127.0.0.1',
    strictPort: true,
    proxy,
    fs: { allow: [
      fileURLToPath(new URL('.', import.meta.url)),
      fileURLToPath(new URL('../docs/reference/reference-assets/', import.meta.url)),
    ] },
  },
  preview: { host: '127.0.0.1', strictPort: true, proxy },
});
