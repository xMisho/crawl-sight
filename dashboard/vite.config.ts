import { defineConfig } from 'vitest/config';
import react from '@vitejs/plugin-react';
import tailwind from '@tailwindcss/vite';

export default defineConfig({
  base: '/dashboard/',
  build: { license: { fileName: 'licenses/dashboard.md' } },
  worker: { format: 'es' },
  plugins: [react(), tailwind()],
  test: { include: ['src/**/*.test.{ts,tsx}'] },
});
