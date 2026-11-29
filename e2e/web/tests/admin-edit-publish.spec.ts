// M03 "Done when", admin half: an admin signs in (Google + 2FA), renames a published exercise, the list then offers
// "Publish catalog vN · 1 change", and publishing makes vN. The app half (pull-to-refresh shows the new name) is
// e2e/mobile/flows/catalog_admin_edit_refresh.yaml; e2e/mobile/scripts/catalog-edit-refresh.sh runs both in order.
//   EX_FROM="Bent Over Barbell Row" EX_TO="Bent Over Barbell Row QA1" npx playwright test -c playwright.admin.config.ts
// LOCAL stack only. Run it again with the names swapped to put the old name back (one more catalog version).
import { test, expect } from '@playwright/test';
import { mkdirSync } from 'node:fs';
import { join } from 'node:path';
import { signInAdmin } from './admin-auth';

const EMAIL = process.env.ADMIN_EMAIL ?? 'admin@yeahbuddy.local';
const FROM = process.env.EX_FROM ?? 'Bent Over Barbell Row';
const TO = process.env.EX_TO ?? `${FROM} QA${Date.now() % 100000}`;
const SHOTS = process.env.EVIDENCE_DIR; // optional: where the design-check screenshots go

async function shot(page: import('@playwright/test').Page, name: string) {
  if (!SHOTS) return;
  mkdirSync(SHOTS, { recursive: true });
  await page.screenshot({ path: join(SHOTS, name), fullPage: false });
}

test('admin renames an exercise and publishes a new catalog version', async ({ page }) => {
  const via = await signInAdmin(page, EMAIL);
  test.info().annotations.push({ type: 'sign-in', description: via });

  // s-ex: the list, nothing waiting to publish yet (the button stays, with "0 changes").
  await expect(page.locator('.pt', { hasText: /^Exercises$/ })).toBeVisible();
  await expect(page.locator('#publish-catalog')).toHaveText(/ · 0 changes$/);
  await shot(page, 'M03-s-ex-admin.png');

  // Find the exercise by name (htmx search) and open the editor.
  await page.getByRole('searchbox', { name: 'Search exercises' }).fill(FROM);
  // htmx swaps the table ~300 ms after typing: wait for exactly one row, or the unfiltered first page could fake a
  // match. (Not the "N of M" count: it sits outside the swapped table and stays stale.)
  await expect(page.locator('#exercise-table tbody tr')).toHaveCount(1);
  const link = page.locator('#exercise-table a.nm', { hasText: new RegExp(`^${FROM.replace(/[.*+?^${}()|[\]\\]/g, '\\$&')}$`) });
  await expect(link).toHaveCount(1);
  await link.click();
  await expect(page.locator('input[name="name"]')).toHaveValue(FROM);
  await shot(page, 'M03-s-ex-ed-admin.png');

  // Rename and Save (not "Save and publish": the demo publishes from the list's button).
  await page.locator('input[name="name"]').fill(TO);
  await page.getByRole('button', { name: 'Save', exact: true }).click();
  // The server redirects to ?saved=1: a "Saved." banner and the "Unpublished changes" badge (live apps unchanged).
  await page.waitForURL(/\/exercises\/[0-9a-f-]+\?saved=1$/);
  await expect(page.getByText('Saved.', { exact: true })).toBeVisible();
  await expect(page.getByText('Unpublished changes')).toBeVisible();
  await expect(page.locator('input[name="name"]')).toHaveValue(TO);

  // Back on the list: the row is "Edited" and the button counts exactly one change.
  await page.goto('/exercises');
  const publish = page.locator('#publish-catalog');
  await expect(publish).toHaveText(/^Publish catalog v(\d+) · 1 change$/);
  const version = (await publish.innerText()).match(/v(\d+)/)![1];
  // Search the PUBLISHED name: the list shows the pending name, but search only matches published values.
  await page.getByRole('searchbox', { name: 'Search exercises' }).fill(FROM);
  await expect(page.locator('#exercise-table tbody tr')).toHaveCount(1);
  await expect(page.locator('#exercise-table a.nm', { hasText: TO })).toBeVisible();
  await expect(page.locator('#exercise-table').getByText('Edited')).toBeVisible();
  await shot(page, 'M03-admin-pending-1-change.png');

  // Publish page → confirm → vN is live and nothing is waiting any more.
  await publish.click();
  await expect(page).toHaveURL(/\/publish$/);
  await page.getByRole('button', { name: new RegExp(`^Publish catalog v${version} · 1 change$`) }).click();
  await expect(page.getByText(new RegExp(`v${version}`)).first()).toBeVisible();
  await shot(page, 'M03-admin-published.png');
  await page.goto('/exercises');
  await expect(page.locator('#publish-catalog')).toHaveText(new RegExp(`^Publish catalog v${Number(version) + 1} · 0 changes$`));
  test.info().annotations.push({ type: 'published', description: `v${version}: "${FROM}" → "${TO}"` });
});
