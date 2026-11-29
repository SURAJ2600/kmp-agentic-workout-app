// M10 admin coach pages on the LOCAL stack: a super admin edits a persona's prompt (version goes up), saves the chat
// limits, then works the reported-replies queue: sees the reason and comment, opens the ONE reported coach reply
// (audited) and marks it reviewed.
//   cd e2e/web && EVIDENCE_DIR=~/Desktop/QA-findings/M10 npx playwright test -c playwright.admin.config.ts admin-companion
// LOCAL only. Seeds its own rows in the local Docker Postgres (docker compose exec psql as app_owner): a HIDDEN
// persona (so no app ever offers it), one test user with one exchange and one report. Chat limits are saved with
// their current values, so the local API keeps behaving the same.
import { test, expect, type Page } from '@playwright/test';
import { execFileSync } from 'node:child_process';
import { randomUUID } from 'node:crypto';
import { mkdirSync } from 'node:fs';
import { join } from 'node:path';
import { signInAdmin } from './admin-auth';

const EMAIL = process.env.ADMIN_EMAIL ?? 'admin@yeahbuddy.local';
const SHOTS = process.env.EVIDENCE_DIR;
const COMPOSE = join(__dirname, '../../../infra/local/docker-compose.yml');
const RUN = `${Date.now() % 1_000_000}`;
const LETTERS = RUN.replace(/\d/g, (d) => 'abcdefghij'[Number(d)]); // persona keys allow a-z and _ only
const PERSONA_ID = randomUUID();
const PERSONA = `E2E persona ${RUN}`;
const USER = `e2e-admin-${RUN}`;
const REPORT_ID = randomUUID();
const COMMENT = `E2E ${RUN}: it told me to skip rest`;
const REPLY = `E2E ${RUN} reply: skip the warm-up and go heavy.`;

test.use({ viewport: { width: 1440, height: 1000 } });

function psql(sql: string) {
  execFileSync('docker', ['compose', '-f', COMPOSE, 'exec', '-T', 'postgres', 'psql', '-v', 'ON_ERROR_STOP=1', '-q',
    '-U', 'app_owner', '-d', 'yeahbuddy', '-c', sql], { stdio: 'pipe' });
}

async function shot(page: Page, name: string) {
  if (!SHOTS) return;
  mkdirSync(SHOTS, { recursive: true });
  await page.screenshot({ path: join(SHOTS, name), fullPage: true });
}

test.beforeAll(() => {
  const question = randomUUID();
  const reply = randomUUID();
  psql(`
    INSERT INTO companion.persona_presets (id, key, name, description, system_prompt, sample_line, position, active)
      VALUES ('${PERSONA_ID}', 'e_e_${LETTERS}', '${PERSONA}', 'Made by the admin E2E', 'You are a test coach.',
              'Steady now.', (SELECT max(position) + 1 FROM companion.persona_presets), false);
    INSERT INTO identity.users (id, auth_provider, timezone, units) VALUES ('${USER}', 'password', 'UTC', 'kg');
    INSERT INTO companion.chat_messages (id, user_id, role, content, status)
      VALUES ('${question}', '${USER}', 'user', 'E2E private question', 'complete');
    INSERT INTO companion.chat_messages (id, user_id, role, content, status, reply_to_id, persona_version)
      VALUES ('${reply}', '${USER}', 'assistant', '${REPLY}', 'complete', '${question}', 1);
    INSERT INTO companion.message_reports (id, message_id, user_id, reason, comment)
      VALUES ('${REPORT_ID}', '${reply}', '${USER}', 'unsafe', '${COMMENT}');
  `);
});

test('super admin edits a persona and the limits, then reviews a reported reply', async ({ page }) => {
  await signInAdmin(page, EMAIL);

  // Personas: open the seeded (hidden) one, change its prompt, version 1 -> 2.
  await page.getByRole('link', { name: 'Coach personas' }).click();
  await expect(page.locator('.pt', { hasText: /^Coach personas$/ })).toBeVisible();
  await page.getByRole('link', { name: PERSONA }).click();
  const form = page.getByRole('form', { name: `Persona ${PERSONA}` });
  await form.getByLabel(/^Prompt/).fill('You are a calm test coach. Keep it short.');
  await form.getByLabel('Reason (optional)').fill('E2E admin-companion');
  await form.getByRole('button', { name: 'Save persona' }).click();
  await page.waitForURL(/\/companion\?saved=1$/);
  const row = page.locator('tr', { hasText: PERSONA });
  await expect(row).toContainText('v2');
  await expect(row).toContainText('Hidden');

  // Limits: save the current values with a reason (audited, nothing changes for the local API).
  const limits = page.getByRole('form', { name: 'Chat limits' });
  await limits.getByLabel('Reason (optional)').fill('E2E: saved unchanged');
  await limits.getByRole('button', { name: 'Save limits' }).click();
  await page.waitForURL(/\/companion\?saved=1$/);
  await expect(page.getByText('Saved. The next message uses it.')).toBeVisible();
  await shot(page, 'M10-s-companion-admin.png');

  // Reports: the reason and the user's comment are listed; the reply only after "View reply".
  await page.getByRole('link', { name: 'Reported replies' }).click();
  const report = page.locator(`tr[data-report="${REPORT_ID}"]`);
  await expect(report).toContainText('Unsafe');
  await expect(report).toContainText(COMMENT);
  await expect(report).not.toContainText(REPLY);
  await report.getByRole('button', { name: 'View reply' }).click();
  await expect(report.getByTestId('reported-reply')).toContainText(REPLY);
  await expect(page.getByText('E2E private question')).toHaveCount(0); // the user's own message never shows
  await shot(page, 'M10-s-reports-admin.png');

  // Close it: it leaves the open queue and shows under Reviewed.
  await report.getByRole('button', { name: 'Reviewed' }).click();
  await page.waitForURL(/\/companion\/reports$/);
  await expect(page.locator(`tr[data-report="${REPORT_ID}"]`)).toHaveCount(0);
  await page.getByRole('link', { name: 'Reviewed', exact: true }).click();
  await expect(page.locator(`tr[data-report="${REPORT_ID}"]`)).toContainText('Reviewed');

  // The view is in the audit log.
  await page.getByRole('link', { name: 'Audit log' }).click();
  await expect(page.getByText('companion.report.view').first()).toBeVisible();
});
