import { test, expect } from '@playwright/test';
import { tokenRgb } from './tokens';

const paths = ['/', '/privacy', '/terms', '/support', '/delete-account', '/no-such-page'];

// Privacy promise of the static site: fonts, styles and scripts are self-hosted. No request may leave localhost
// (no Google Fonts, no CDN, no analytics).
test('no request leaves localhost', async ({ page, baseURL }) => {
  const allowedHost = new URL(baseURL!).host;
  const outside: string[] = [];
  page.on('request', (request) => {
    const url = new URL(request.url());
    if (url.protocol === 'data:' || url.protocol === 'about:') return;
    if (url.host !== allowedHost) outside.push(request.url());
  });

  for (const path of paths) {
    await page.goto(path, { waitUntil: 'networkidle' });
  }

  expect(outside).toEqual([]);
});

test('follows prefers-color-scheme: light', async ({ page }, testInfo) => {
  await page.emulateMedia({ colorScheme: 'light' });
  for (const path of ['/', '/privacy']) {
    await page.goto(path);
    await expect(page.locator('body')).toHaveCSS('background-color', tokenRgb('light', 'background'));
    await expect(page.locator('body')).toHaveCSS('color', tokenRgb('light', 'text'));
    await page.evaluate(() => document.fonts.ready);
    await testInfo.attach(`light${path === '/' ? '-landing' : path.replace('/', '-')}`, {
      body: await page.screenshot(),
      contentType: 'image/png',
    });
  }
});
