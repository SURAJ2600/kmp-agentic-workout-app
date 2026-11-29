import { defineConfig, devices } from '@playwright/test';

// Static-site pages that talk to the LOCAL stack (local-*.spec.ts): ./scripts/dev-up.sh first (API on :8080, Auth
// emulator on :9099; the API's CORS allows this site's :4173 origin).
// Run: cd e2e/web && npx playwright test -c playwright.local.config.ts
// Never point it at staging/prod: the tests make and delete accounts through the Auth emulator.
export default defineConfig({
  testDir: './tests',
  testMatch: /local-.*\.spec\.ts/,
  outputDir: './test-results/local',
  reporter: [['list'], ['html', { open: 'never', outputFolder: 'playwright-report/local' }]],
  // One shared local stack: never in parallel.
  workers: 1,
  fullyParallel: false,
  use: {
    baseURL: process.env.BASE_URL ?? 'http://localhost:4173',
    colorScheme: 'dark',
    trace: 'retain-on-failure',
    screenshot: 'only-on-failure',
  },
  projects: [{ name: 'desktop', use: { ...devices['Desktop Chrome'] } }],
  webServer: process.env.BASE_URL
    ? undefined
    : {
        command: 'npx http-server ../../web -p 4173 -e html -c-1 --silent',
        url: 'http://localhost:4173',
        reuseExistingServer: true,
      },
});
