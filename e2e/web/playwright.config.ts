import { defineConfig, devices } from '@playwright/test';

// Serves the static site in ../../web on :4173, then runs tests against it.
// `-e html` gives clean URLs (/privacy → privacy.html); http-server serves 404.html for unknown paths; `-c-1` = no cache.
export default defineConfig({
  testDir: './tests',
  // Admin panel and local-* specs need the local stack: playwright.admin.config.ts / playwright.local.config.ts.
  testIgnore: /(admin|local)-.*\.spec\.ts/,
  outputDir: './test-results',
  reporter: [['list'], ['html', { open: 'never' }]],
  use: {
    baseURL: process.env.BASE_URL ?? 'http://localhost:4173',
    // Dark is the brand default; tests that need light switch with page.emulateMedia (Playwright defaults to light).
    colorScheme: 'dark',
    trace: 'retain-on-failure',
    screenshot: 'only-on-failure',
  },
  projects: [
    { name: 'desktop', use: { ...devices['Desktop Chrome'] } },
    { name: 'mobile', use: { ...devices['Pixel 7'] } },
  ],
  webServer: process.env.BASE_URL
    ? undefined
    : {
        command: 'npx http-server ../../web -p 4173 -e html -c-1 --silent',
        url: 'http://localhost:4173',
        reuseExistingServer: true,
      },
});
