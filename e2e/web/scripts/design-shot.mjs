// Capture screens from the design docs as PNGs, to compare with real app screenshots.
// Usage (from e2e/web): node scripts/design-shot.mjs <screen-id> <out.png> [<screen-id> <out.png> ...]
//                         [--phone N] [--theme light] [--doc design-system.html]
//   screen ids: see the Screens index in docs/design/design-system.html (e.g. s-today, s-active-session, s-chat)
// Several pairs share one browser and one page load; the options apply to all of them.
import { chromium } from '@playwright/test';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const usage =
  'usage: node scripts/design-shot.mjs <screen-id> <out.png> [<screen-id> <out.png> ...] [--phone N] [--theme light] [--doc file.html]';
const options = {};
const positional = [];
for (let i = 2; i < process.argv.length; i++) {
  const arg = process.argv[i];
  if (arg.startsWith('--')) options[arg.slice(2)] = process.argv[++i];
  else positional.push(arg);
}
if (positional.length === 0 || positional.length % 2 !== 0) {
  console.error(usage);
  process.exit(1);
}

const here = path.dirname(fileURLToPath(import.meta.url));
const doc = path.resolve(here, '../../../docs/design', options.doc ?? 'design-system.html');
const theme = options.theme ?? 'dark';
const phone = Number(options.phone ?? '0');

const browser = await chromium.launch();
const page = await browser.newPage({ viewport: { width: 1440, height: 1000 }, deviceScaleFactor: 3 });
await page.goto(`file://${doc}${theme === 'light' ? '?theme=light' : ''}`);
await page.evaluate(() => document.fonts.ready);

let failed = 0;
for (let i = 0; i < positional.length; i += 2) {
  const [screenId, out] = [positional[i], positional[i + 1]];
  // Phone screens use .phone frames; the adaptive ones (foldable, tablet: s-ad-*) use .dev frames.
  const phones = page.locator(`#${screenId} .phone`);
  const frames = (await phones.count()) > 0 ? phones : page.locator(`#${screenId} .dev`);
  const frame = frames.nth(phone);
  if ((await frame.count()) === 0) {
    console.error(`No device frame #${phone} in #${screenId} of ${path.basename(doc)}`);
    failed++;
    continue;
  }
  await frame.screenshot({ path: out, animations: 'disabled' });
  console.log(`saved ${out}`);
}
await browser.close();
process.exit(failed > 0 ? 1 : 0);
