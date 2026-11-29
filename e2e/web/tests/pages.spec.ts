import { test, expect } from '@playwright/test';
import { tokenFontSize, tokenRgb } from './tokens';

// Every page of the static site, served by http-server with clean URLs (`-e html`, so /privacy → privacy.html).
const pages = [
  { path: '/', h1: 'The coach that trains you around your injuries.' },
  { path: '/privacy', h1: 'Privacy policy' },
  { path: '/terms', h1: 'Terms of use' },
  { path: '/support', h1: 'Support' },
  { path: '/delete-account', h1: 'Delete your account' },
];

for (const { path, h1 } of pages) {
  test(`${path} loads with its heading, styles and self-hosted fonts`, async ({ page }) => {
    const errors: string[] = [];
    page.on('pageerror', (e) => errors.push(e.message));

    const response = await page.goto(path);
    expect(response?.status()).toBe(200);
    expect(new URL(page.url()).pathname).toBe(path); // clean URL served as-is, no redirect to .html
    await expect(page.getByRole('heading', { level: 1 })).toHaveText(h1);

    // site.css + tokens.css applied: the dark background from tokens.json, not the browser's white.
    await expect(page.locator('body')).toHaveCSS('background-color', tokenRgb('dark', 'background'));
    await expect(page.locator('body')).toHaveCSS('font-size', tokenFontSize('bodyL')); // type scale from tokens.css
    const archivoLoaded = await page.evaluate(async () => {
      await document.fonts.ready;
      return document.fonts.check('700 48px Archivo');
    });
    expect(archivoLoaded).toBe(true);
    // Every icon is in the self-hosted Material Symbols subset: a missing ligature renders as its name and overflows.
    const brokenIcons = await page.evaluate(() =>
      [...document.querySelectorAll<HTMLElement>('.ms')]
        .filter((el) => el.offsetParent !== null && el.scrollWidth > el.clientWidth + 1)
        .map((el) => el.textContent),
    );
    expect(brokenIcons).toEqual([]);
    expect(errors).toEqual([]);
  });
}

test('legal pages are marked as drafts', async ({ page }) => {
  for (const path of ['/privacy', '/terms']) {
    await page.goto(path);
    await expect(page.getByRole('note').filter({ hasText: 'Placeholder text.' })).toBeVisible();
  }
});

test('delete-account offers a mailto support link', async ({ page }) => {
  await page.goto('/delete-account');
  const link = page.getByRole('link', { name: /Email us to delete your account/ });
  await expect(link).toHaveAttribute('href', /^mailto:support@yeahbuddy\.invalid\?subject=/);
});

for (const path of ['/no-such-page', '/deep/no/such/page']) {
  test(`unknown path ${path} gives the styled 404 page`, async ({ page }) => {
    const response = await page.goto(path);
    expect(response?.status()).toBe(404);
    await expect(page.getByRole('heading', { level: 1 })).toHaveText('This page went for a run.');
    // Asset links are root-absolute, so the 404 page is styled at any depth.
    await expect(page.locator('body')).toHaveCSS('background-color', tokenRgb('dark', 'background'));
    await page.getByRole('link', { name: 'Go to home' }).click();
    await expect(page).toHaveURL(/\/$/);
  });
}
