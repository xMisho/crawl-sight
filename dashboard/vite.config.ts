import { defineConfig } from 'vitest/config';
import react from '@vitejs/plugin-react';
import tailwind from '@tailwindcss/vite';

export default defineConfig({
  base: '/dashboard/',
  worker: { format: 'es' },
  plugins: [react(), tailwind()],
  test: { include: ['src/**/*.test.{ts,tsx}'] },
});
