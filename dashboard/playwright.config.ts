import pkg from './package.json' with { type: 'json' };
import { defineConfig, devices } from '@playwright/test';

export default defineConfig({
  testDir: './tests/e2e',
  use: { ...devices['Desktop Chrome'], baseURL: 'http://127.0.0.1:8768' },
  webServer: [
    {
      command: `java -jar ../backend/target/crawl-sight-${pkg.version}.jar serve 8768`,
      url: 'http://127.0.0.1:8768/api/v1/status',
    },
    {
      command: `java -Dcrawlsight.crawl.max-pages=350 -Dcrawlsight.crawl.max-pending=400 -Dloader.path=../backend/target/test-classes -Dloader.main=com.crawlsight.api.jobs.BrowserCrawlFixture -cp ../backend/target/crawl-sight-${pkg.version}.jar org.springframework.boot.loader.launch.PropertiesLauncher`,
      url: 'http://127.0.0.1:8770/api/v1/status',
    },
  ],
});
