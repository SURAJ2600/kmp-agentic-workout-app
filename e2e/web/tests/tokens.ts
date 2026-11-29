import { readFileSync } from 'node:fs';
import { join } from 'node:path';

// Colours straight from docs/design/tokens.json (the source of truth), as the rgb() string getComputedStyle returns.
// So a token change is checked by the tests without editing them.
const tokens = JSON.parse(readFileSync(join(__dirname, '../../../docs/design/tokens.json'), 'utf8'));

export function tokenRgb(theme: 'dark' | 'light', name: string): string {
  const hex: string = tokens.color[theme][name].$value;
  const [r, g, b] = [1, 3, 5].map((i) => parseInt(hex.slice(i, i + 2), 16));
  return `rgb(${r}, ${g}, ${b})`;
}

/** A type role's font size from tokens.json, e.g. `tokenFontSize('bodyL')` → "17px". */
export function tokenFontSize(role: string): string {
  return `${tokens.type[role].$value.fontSize}px`;
}
