import { defineConfig, devices } from '@playwright/test';

export default defineConfig({
  testDir: './tests/e2e',
  use: { ...devices['Desktop Chrome'], baseURL: 'http://127.0.0.1:8768' },
  webServer: {
    command: 'java -jar ../backend/target/crawl-sight-0.5.0.jar serve 8768',
    url: 'http://127.0.0.1:8768/api/v1/status',
  },
});
