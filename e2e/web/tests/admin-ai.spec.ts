// M09 admin AI pages on the LOCAL stack: a super admin adds two model prices, points the chat route at them, turns
// the whole companion off with a reason (confirm dialog), sees the state, turns it back on, and opens the usage log.
//   cd e2e/web && EVIDENCE_DIR=~/Desktop/QA-findings/M09 npx playwright test -c playwright.admin.config.ts admin-ai
// LOCAL only. It leaves the chat route on its two yb-e2e/* test models (the S8 demo sets the real ones) and always
// turns the companion back on (also in afterEach, if the test failed half-way), so the local API keeps answering.
import { test, expect, type Page } from '@playwright/test';
import { mkdirSync } from 'node:fs';
import { join } from 'node:path';
import { signInAdmin } from './admin-auth';

const EMAIL = process.env.ADMIN_EMAIL ?? 'admin@yeahbuddy.local';
const SHOTS = process.env.EVIDENCE_DIR; // optional: where the design-check screenshots go
const RUN = `${Date.now() % 1_000_000}`;
const PRIMARY = `yb-e2e/primary-${RUN}`;
const FALLBACK = `yb-e2e/fallback-${RUN}`;

test.use({ viewport: { width: 1440, height: 1000 } }); // the width of the design frames (s-ai, s-usage)

async function shot(page: Page, name: string) {
  if (!SHOTS) return;
  mkdirSync(SHOTS, { recursive: true });
  await page.screenshot({ path: join(SHOTS, name), fullPage: true });
}

async function addPrice(page: Page, model: string, input: string, output: string) {
  const form = page.getByRole('form', { name: 'Add or change a price' });
  await form.getByLabel('Model id').fill(model);
  await form.getByLabel('Input $ / M tokens').fill(input);
  await form.getByLabel('Output $ / M tokens').fill(output);
  await form.getByRole('button', { name: 'Save price' }).click();
  await page.waitForURL(/\/ai\/models\?saved=1$/);
  await expect(page.locator('#prices tr', { hasText: model })).toContainText(input);
}

// Runs even when an assertion above failed: a paused companion would leave the local API refusing every chat.
test.afterEach(async ({ page }) => {
  await page.goto('/ai/models');
  const turnOn = page.locator('.swr[data-key="companion"]').getByRole('button', { name: 'Turn on' });
  if (await turnOn.isVisible()) {
    await turnOn.click();
    await expect(page.locator('.swr[data-key="companion"] summary', { hasText: 'Turn off…' })).toBeVisible();
  }
});

test('super admin sets prices, the chat route and the companion switch; usage page loads', async ({ page }) => {
  page.on('dialog', (dialog) => dialog.accept()); // hx-confirm uses the browser's confirm()
  await signInAdmin(page, EMAIL);

  await page.getByRole('link', { name: 'Models & switches' }).click();
  await expect(page.locator('.pt', { hasText: /^Models and kill switches$/ })).toBeVisible();

  await addPrice(page, PRIMARY, '0.50', '3.00');
  await addPrice(page, FALLBACK, '1.00', '5.00');

  // Chat route: open its editor, pick both models, $0.01 max per call.
  await page.locator('details.redit summary', { hasText: 'Edit · Chat reply' }).click();
  const route = page.getByRole('form', { name: 'Chat reply route' });
  await route.getByLabel('Primary model', { exact: true }).selectOption(PRIMARY);
  await route.getByLabel('Fallback', { exact: true }).selectOption(FALLBACK);
  await route.getByLabel('Max $ per call').fill('0.01');
  await route.getByLabel('Reason (optional)').fill('E2E admin-ai');
  await route.getByRole('button', { name: 'Save route' }).click();
  await page.waitForURL(/\/ai\/models\?saved=1$/);
  const chat = page.locator('#routes tr[data-task="chat"]');
  await expect(chat).toContainText(PRIMARY);
  await expect(chat).toContainText(FALLBACK);
  await expect(chat).toContainText('$0.010');
  await expect(chat).toContainText('On');

  // Whole companion OFF: a reason is required, the confirm dialog names what users will see.
  const companion = page.locator('.swr[data-key="companion"]');
  await companion.locator('summary', { hasText: 'Turn off…' }).click();
  await companion.getByLabel('Reason for turning off Whole companion').fill('E2E check');
  const confirm = page.waitForEvent('dialog');
  await companion.getByRole('button', { name: 'Turn off' }).click();
  expect((await confirm).message()).toContain('The companion is taking a short break');
  await page.waitForURL(/\/ai\/models\?saved=1$/);
  await expect(companion).toContainText('Off: E2E check');
  await expect(companion.getByRole('button', { name: 'Turn on' })).toBeVisible();
  await shot(page, 'M09-s-ai-companion-off.png');

  // ...and back on, so the local API keeps answering.
  await companion.getByRole('button', { name: 'Turn on' }).click();
  await expect(companion.locator('summary', { hasText: 'Turn off…' })).toBeVisible();
  await expect(companion).toContainText('Users see “The companion is taking a short break”');
  await shot(page, 'M09-s-ai-admin.png');

  // Usage log: loads for this admin, says no text is stored, shows today's stats.
  await page.getByRole('link', { name: 'AI usage' }).click();
  await expect(page.locator('.pt', { hasText: /^AI usage$/ })).toBeVisible();
  await expect(page.getByText('Prompt and reply text are never stored here.')).toBeVisible();
  await expect(page.locator('.pnl.stats')).toContainText('Calls today');
  await shot(page, 'M09-s-usage-admin.png');
});
