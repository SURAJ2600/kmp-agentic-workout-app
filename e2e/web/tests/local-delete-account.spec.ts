// "Sign in to delete" on /delete-account (M17 S8) against the LOCAL stack: the Auth emulator (:9099) and the API
// (:8080, CORS allows this site's :4173 origin). Runs with playwright.local.config.ts, never in the default (CI) run:
//   ./scripts/dev-up.sh && cd e2e/web && npx playwright test -c playwright.local.config.ts
// Never against staging/prod: every test makes a throwaway email user in the emulator and deletes it.
import { expect, test, type APIRequestContext, type Page } from '@playwright/test';
import { emulatorIdToken } from './admin-auth';

const API = process.env.API_URL ?? 'http://localhost:8080';
const PASSWORD = 'delete-me-123';
const DATED = /^This account is being deleted\. It’ll be gone by \d{1,2} (Jan|Feb|Mar|Apr|May|Jun|Jul|Aug|Sep|Oct|Nov|Dec) \d{4}\.$/;

/** A new account the API knows about (POST /v1/me, as the apps do after sign-in). */
async function newAccount(request: APIRequestContext): Promise<string> {
  const email = `delete-${Date.now()}-${Math.floor(Math.random() * 1e6)}@yeahbuddy.local`;
  const token = await emulatorIdToken(request, 'signUp', { email, password: PASSWORD });
  const res = await request.post(`${API}/v1/me`, {
    headers: { Authorization: `Bearer ${token}` },
    data: { timezone: 'UTC' },
  });
  expect(res.status(), 'POST /v1/me').toBe(201); // created
  return email;
}

/** Signed out -> email sign-in -> the confirm step, with Cancel as the default. */
async function signInToConfirm(page: Page, email: string) {
  await page.goto('/delete-account');
  await expect(page.getByRole('heading', { name: 'Sign in to delete' })).toBeVisible();
  await page.getByLabel('Email').fill(email);
  await page.getByLabel('Password').fill(PASSWORD);
  await page.getByRole('button', { name: 'Sign in with email' }).click();
  await expect(page.getByRole('heading', { name: 'Delete your account?' })).toBeVisible();
  await expect(page.getByRole('heading', { name: 'Sign in to delete' })).toBeHidden();
  await expect(page.getByText(`Signed in as ${email}`)).toBeVisible();
  await expect(page.getByRole('button', { name: 'Cancel' })).toBeFocused();
  // The email link stays as the fallback in every state.
  await expect(page.getByRole('link', { name: /Email us to delete your account/ })).toBeVisible();
}

const deleteButton = (page: Page) => page.getByRole('button', { name: 'Delete account' });
// The alert's text without its icon: the icon is a font ligature ("error") hidden from screen readers.
const alertMessage = (page: Page) => page.getByRole('alert').locator('span:not([aria-hidden])');
const isDelete = (url: string, method: string) => url === `${API}/v1/me` && method === 'DELETE';

test('sign in, delete: 202, the dated notice, signed out, and the API then answers account_deleting', async ({ page, request }) => {
  const email = await newAccount(request);
  await signInToConfirm(page, email);

  const response = page.waitForResponse((r) => isDelete(r.url(), r.request().method()));
  await deleteButton(page).click();

  const res = await response;
  const headers = await res.request().allHeaders();
  expect(headers.authorization).toMatch(/^Bearer \S+$/); // the ID token, not a cookie
  expect(headers.cookie).toBeUndefined();
  expect(headers['idempotency-key']).toMatch(/^[0-9a-f-]{36}$/);
  expect(res.status()).toBe(202);
  expect((await res.json()).dueAt).toBeTruthy();

  await expect(page.getByRole('status')).toHaveText(DATED);
  await expect(page.getByRole('heading', { name: 'Sign in to delete' })).toBeHidden();
  await expect(page.getByRole('status')).toBeFocused();
  expect(await page.evaluate(() => (window as any).firebase.app('yb-delete').auth().currentUser)).toBeNull();

  // Status check: a fresh sign-in still works in Firebase (deleted after 30 days), but the API refuses the account.
  const again = await emulatorIdToken(request, 'signInWithPassword', { email, password: PASSWORD });
  const status = await request.get(`${API}/v1/me`, { headers: { Authorization: `Bearer ${again}` } });
  expect(status.status()).toBe(401);
  expect((await status.json()).error.code).toBe('account_deleting');
});

test('a failed request shows the failed-delete text and the button works again', async ({ page, request }) => {
  await signInToConfirm(page, await newAccount(request));
  // Only the DELETE fails; a CORS preflight (if routed here) goes on to the real API.
  await page.route(`${API}/v1/me`, (route) =>
    route.request().method() === 'DELETE' ? route.abort('failed') : route.continue(),
  );
  await deleteButton(page).click();
  await expect(alertMessage(page)).toHaveText('Couldn’t delete your account. Try again.');
  await expect(deleteButton(page)).toBeEnabled();
  await expect(deleteButton(page)).toBeFocused();
});

test('401 account_deleting shows the notice without a date', async ({ page, request }) => {
  await signInToConfirm(page, await newAccount(request));
  await page.route(`${API}/v1/me`, (route) =>
    route.request().method() === 'DELETE'
      ? route.fulfill({
          status: 401,
          headers: { 'Access-Control-Allow-Origin': '*' },
          contentType: 'application/json',
          body: JSON.stringify({ error: { code: 'account_deleting', message: 'Account is being deleted' } }),
        })
      : route.continue(),
  );
  await deleteButton(page).click();
  await expect(page.getByRole('status')).toHaveText('This account is being deleted.');
});

test('offline shows the offline text and sends nothing', async ({ page, context, request }) => {
  await signInToConfirm(page, await newAccount(request));
  let sent = false;
  page.on('request', (r) => { if (isDelete(r.url(), r.method())) sent = true; });
  await context.setOffline(true);
  await deleteButton(page).click();
  await expect(alertMessage(page)).toHaveText('You’re offline. Connect and try again.');
  expect(sent).toBe(false);
});
