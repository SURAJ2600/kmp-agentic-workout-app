// Admin panel smoke, signed OUT: every page sends the browser to /login, and a write without a session (and from a
// foreign Origin) is refused, never applied. LOCAL stack only: cd e2e/web && npx playwright test -c playwright.admin.config.ts
import { test, expect } from '@playwright/test';

const PAGES = ['/exercises', '/exercises/new', '/programs', '/publish', '/audit', '/admins', '/mfa'];

for (const path of PAGES) {
  test(`signed out: ${path} → /login`, async ({ page }) => {
    await page.goto(path);
    await expect(page).toHaveURL(/\/login$/);
    await expect(page.getByRole('button', { name: 'Continue with Google' })).toBeVisible();
  });
}

test('signed out: POST /publish is refused', async ({ request }) => {
  const res = await request.post('/publish', {
    form: { note: 'e2e should never publish' },
    headers: { Origin: 'http://evil.example' },
    maxRedirects: 0,
  });
  expect([302, 303, 401, 403]).toContain(res.status());
});

test('login page sends security headers', async ({ request }) => {
  const res = await request.get('/login');
  const csp = res.headers()['content-security-policy'] ?? '';
  expect(csp).toContain("script-src 'self'");
  expect(csp).not.toContain('unsafe-inline');
  expect(res.headers()['x-frame-options'] ?? csp).toMatch(/DENY|frame-ancestors 'none'/i);
});
