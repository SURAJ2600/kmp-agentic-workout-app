import { defineConfig, devices } from '@playwright/test';

// The admin panel (server/admin) on the LOCAL stack: ./scripts/dev-up.sh starts it on :8090 with the Auth emulator.
// Run: cd e2e/web && npx playwright test -c playwright.admin.config.ts
// Never point it at staging/prod: the tests sign in through the Auth emulator and publish catalog versions.
export default defineConfig({
  testDir: './tests',
  testMatch: /admin-.*\.spec\.ts/,
  outputDir: './test-results/admin',
  reporter: [['list'], ['html', { open: 'never', outputFolder: 'playwright-report/admin' }]],
  // One admin, one shared catalog: tests change shared state, so never in parallel.
  workers: 1,
  fullyParallel: false,
  use: {
    baseURL: process.env.ADMIN_URL ?? 'http://localhost:8090',
    colorScheme: 'dark',
    trace: 'retain-on-failure',
    screenshot: 'only-on-failure',
    video: 'on',
  },
  projects: [{ name: 'desktop', use: { ...devices['Desktop Chrome'] } }],
});
