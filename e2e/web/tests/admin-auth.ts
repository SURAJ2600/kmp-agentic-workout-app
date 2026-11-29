// Admin sign-in for E2E on the LOCAL stack: the Google popup of the Firebase Auth emulator, then the second step
// (TOTP). On the first sign-in /mfa/setup shows the secret as text; it is kept in e2e/artifacts/ (git-ignored) so later
// runs can type codes on /mfa. Fallback when the popup misbehaves: the emulator's REST signInWithIdp + POST /session,
// i.e. the same server checks without the popup UI (plan M03 step 10).
import { createHmac } from 'node:crypto';
import { existsSync, mkdirSync, readFileSync, writeFileSync } from 'node:fs';
import { join } from 'node:path';
import { expect, type APIRequestContext, type Page } from '@playwright/test';

export const EMULATOR = process.env.FIREBASE_AUTH_EMULATOR_URL ?? 'http://localhost:9099';

/** An ID token from the Auth emulator's REST API (signUp, signInWithPassword or signInWithIdp). */
export async function emulatorIdToken(
  request: APIRequestContext,
  action: 'signUp' | 'signInWithPassword' | 'signInWithIdp',
  data: Record<string, unknown>,
): Promise<string> {
  const res = await request.post(`${EMULATOR}/identitytoolkit.googleapis.com/v1/accounts:${action}?key=demo-api-key`, {
    data: { ...data, returnSecureToken: true },
  });
  expect(res.ok(), `emulator ${action}`).toBe(true);
  return (await res.json()).idToken;
}
const STATE_DIR = join(__dirname, '../../artifacts/admin-totp');

/** RFC 6238 TOTP (SHA-1, 30 s, 6 digits) for a base32 secret. */
export function totp(secretB32: string, step: number): string {
  const alphabet = 'ABCDEFGHIJKLMNOPQRSTUVWXYZ234567';
  let bits = '';
  for (const c of secretB32.replace(/[\s=]/g, '').toUpperCase()) bits += alphabet.indexOf(c).toString(2).padStart(5, '0');
  const key = Buffer.from(bits.match(/.{8}/g)!.map((b) => parseInt(b, 2)));
  const msg = Buffer.alloc(8);
  msg.writeBigUInt64BE(BigInt(step));
  const mac = createHmac('sha1', key).update(msg).digest();
  const off = mac[mac.length - 1] & 0x0f;
  return String((mac.readUInt32BE(off) & 0x7fffffff) % 1_000_000).padStart(6, '0');
}

type Saved = { secret: string; lastStep: number };
const stateFile = (email: string) => join(STATE_DIR, `${email.replace(/[^a-z0-9@.]/gi, '_')}.json`);
const load = (email: string): Saved | null =>
  existsSync(stateFile(email)) ? JSON.parse(readFileSync(stateFile(email), 'utf8')) : null;
function save(email: string, s: Saved) {
  mkdirSync(STATE_DIR, { recursive: true });
  writeFileSync(stateFile(email), JSON.stringify(s), { mode: 0o600 });
}

/** A code for a time step not used before (the server rejects a replayed step), waiting for the next step if needed. */
async function freshCode(email: string, secret: string): Promise<string> {
  const last = load(email)?.lastStep ?? 0;
  let step = Math.floor(Date.now() / 30_000);
  while (step <= last) {
    await new Promise((r) => setTimeout(r, 1_000));
    step = Math.floor(Date.now() / 30_000);
  }
  save(email, { secret, lastStep: step });
  return totp(secret, step);
}

async function googleViaPopup(page: Page, email: string) {
  const popupPromise = page.waitForEvent('popup');
  await page.getByRole('button', { name: 'Continue with Google' }).click();
  const popup = await popupPromise;
  await popup.waitForLoadState();
  const existing = popup.getByText(email, { exact: true });
  if (await existing.isVisible().catch(() => false)) {
    await existing.click();
  } else {
    await popup.getByRole('button', { name: /add new account/i }).click();
    await popup.locator('#email-input').fill(email);
    await popup.locator('#display-name-input').fill('E2E Admin').catch(() => {});
    await popup.getByRole('button', { name: /sign in with google/i }).click();
  }
}

async function googleViaRest(page: Page, email: string) {
  const fake = JSON.stringify({ sub: `google-${email}`, email, email_verified: true });
  const idToken = await emulatorIdToken(page.request, 'signInWithIdp', {
    postBody: `id_token=${fake}&providerId=google.com`,
    requestUri: 'http://localhost',
  });
  // fetch from the page itself, so the cookie lands in the browser and Origin is the panel's own.
  const next = await page.evaluate(async (token) => {
    const r = await fetch('/session', {
      method: 'POST', credentials: 'same-origin',
      headers: { 'Content-Type': 'application/json' }, body: JSON.stringify({ idToken: token }),
    });
    return (await r.json()).next as string;
  }, idToken);
  await page.goto(next);
}

/** Signs in to the panel and returns which path was used. Ends on /exercises. */
export async function signInAdmin(page: Page, email: string): Promise<'popup' | 'rest'> {
  await page.goto('/login');
  let via: 'popup' | 'rest' = 'popup';
  try {
    await googleViaPopup(page, email);
    await page.waitForURL(/\/mfa/, { timeout: 15_000 });
  } catch {
    via = 'rest';
    await page.goto('/login');
    await googleViaRest(page, email);
    await page.waitForURL(/\/mfa/, { timeout: 15_000 });
  }

  let secret: string;
  if (page.url().includes('/mfa/setup')) {
    await expect(page.getByText('Set up two-step verification')).toBeVisible();
    secret = (await page.locator('#totp-secret').innerText()).replace(/\s/g, '');
    save(email, { secret, lastStep: 0 });
  } else {
    const saved = load(email);
    if (!saved) throw new Error(`No TOTP secret saved for ${email}; reset its 2FA in Admins or the local DB.`);
    secret = saved.secret;
  }
  await page.getByLabel('6-digit code').fill(await freshCode(email, secret));
  await page.getByLabel('6-digit code').press('Enter');
  await page.waitForURL(/\/exercises/, { timeout: 15_000 });
  return via;
}
