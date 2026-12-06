import { defineConfig } from '@playwright/test';

export default defineConfig({
  testDir: './e2e',
  outputDir: './test-results',
  workers: 1,
  retries: 0,
  timeout: 120_000,
  use: {
    baseURL: 'http://localhost:4200',
    browserName: 'chromium',
    headless: true,
    viewport: { width: 1366, height: 950 },
    // Traces can contain bearer headers; keep them off.
    trace: 'off',
  },
});
