# The design system — how it was made and how to use it

A guide for the owner. It covers how the YeahBuddy look was chosen, what design tokens are, every token group in `docs/design/tokens.json`, how to read the HTML design docs, how to compare the real app with the design, and how to design a new screen yourself.

Related: how the tokens become Compose code → [android-compose.md](android-compose.md) §6; SwiftUI → [ios-swiftui.md](ios-swiftui.md) §10.

> **Today vs target.** The design (`docs/design/`) is finished for V1. The **apps don't use it yet**: Android has a lime placeholder theme (`androidApp/.../ui/Theme.kt`), iOS has none. Turning `tokens.json` into code is **planned (M01)** — see `docs/status/M01-foundation.md` › "Design tokens → generated `YeahBuddyTheme`…" and "…generated `Tokens.swift`…".

---

## 1. The files

| File | What it is | Open with |
|---|---|---|
| `docs/design/tokens.json` | **Source of truth**: colours, fonts, type scale, space, radius, sizes, borders, elevation, motion, layout | any editor |
| `docs/design/design-system.html` (+ `.pdf`) | Visual doc: colour, type, space/shape/motion/layout, pictograms, components, **all app screens**, adaptive layouts, platform mapping, accessibility | browser |
| `docs/design/web-landing.html` | The marketing landing page design ("Founding member pass" waitlist) | browser |
| `docs/design/web-pages.html` | Privacy, terms, support, delete-account, waitlist confirmed, unsubscribe, 404 | browser |
| `docs/design/admin.html` (+ `.pdf`) | Admin panel (Ktor + HTMX) screens, "dashboard first" | browser |
| `docs/design/research-notes.md` | **Why**: contrast research, colour psychology (weak evidence), dark vs light | editor |
| `PRODUCT.md` | Product brief for the design tools: users, context, brand commitments, principles | editor |
| `.impeccable/surfaces/docs-design-design-system-html.md` | The **direction contract** (thesis, own world, story, first viewport, form) | editor |
| `e2e/web/scripts/design-shot.mjs` | Screenshots one design frame for comparison with the app | `node` |

---

## 2. How the design was made (the story of this session)

### Tools
| Tool | What it is | How we used it |
|---|---|---|
| **Impeccable** (Claude Code plugin, enabled in `.claude/settings.json`) | An "anti-AI-slop" design skill: it pushes away from the generic look AI tools produce and runs mechanical checks | `impeccable context` to load `PRODUCT.md`; a **concept-seed roll** to get distinct directions; a **surface brief** to write the direction contract; `detect` to scan HTML for banned patterns |
| **frontend-design** (Anthropic plugin) | A skill that makes you pick palette, type and a "signature" before writing UI | Used while building the HTML docs |
| **Figma plugin** | Figma MCP + skills (`figma-use`, `figma-generate-design`, …) | **Installed but not used yet**: the connected Figma account was an account with only a view seat, so nothing could be created there |

Impeccable telemetry is off: `"env": { "DO_NOT_TRACK": "1" }` in `.claude/settings.json`.

### Steps
1. **Context.** `PRODUCT.md` summarises the PRD for design: who the users are (beginner, regular lifter, returner), the gym context (sweaty hands, bright light, < 3 s per set), brand commitments.
2. **Roll for directions.** Impeccable's concept-seed roll offers several "worlds" (visual directions with a reference system). The owner picked **"Munich '72 Sport System"** — Otl Aicher's design for the 1972 Munich Olympics: a spectrum of colours, geometric athlete pictograms, strict grids. The alternatives on the table were a **"Meet Night"** direction (powerlifting meet) and the **category standard** (grey cards + one neon accent, which the contract explicitly refuses). The roll files are in `.impeccable/questions/` (seeds are hashed; the chosen one is `seed:024a0b5900d4e65d`, named in the direction contract).
3. **Direction contract** (`.impeccable/surfaces/…md`): *"A gym logger read like an Olympic sports system: every split owns a hue and a pictogram, so the plan is recognisable at a glance mid-set."*
4. **Tokens** written in **W3C design-token format** (§3).
5. **Contrast check.** Every text/background pair was checked against **WCAG AA** (≥ 4.5:1 for body text, ≥ 3:1 for large text and UI edges) with a script. The light theme failed on a few pairs — the **legs** split hue, the **accent**, and the **outline** — and was fixed. You can see the result in the light values: legs is a dark olive `#5E6C08` (not the dark theme's lime), orange is "fill only, never text" in light mode with a separate `accentInk #A64B00` (5.3:1) for orange text, and the outlines are split into a decorative `outline` and a ≥ 3:1 `outlineStrong`. The ratios are written into the `$description`s (e.g. `text` "16:1 on background"). The contrast script itself was a one-off and is not in the repo.
6. **Research → theme decision.** `research-notes.md` §4: light mode reads better in bright light and for people with astigmatism. So the app **follows the system appearance** (with an override), while dark stays the brand look.
7. **HTML design docs**, self-contained (no build step): each screen has a heading, a purpose line and a **token legend**; a **"Show specs"** toggle draws redlines naming the tokens; a theme toggle shows light.
8. **Visual QA.** Pages were screenshotted with headless Chrome, cropped with Python **PIL** (Pillow) to inspect details, then exported to PDF.
9. **Web and admin.** The landing page structure chosen was **"Founding member pass"** (reserve the founding price, get a numbered pass); the admin panel structure chosen was **"Dashboard first"**.
10. **Pictograms** were redrawn on one grid and copied between all four HTML files via `<!-- pictograms:start -->` … `<!-- pictograms:end -->` markers, so one edit can be synced everywhere.

### The look in one paragraph
Night-blue ground `#0D1726` with tonal surfaces; the '72 spectrum as **working colour** — each training split owns one hue (push sky, pull meadow, legs lime, core silver, cardio lavender) shown with a **pictogram**; **Olympic orange `#FF8A2A` only for Start and Complete**; Archivo (condensed for numerals, normal for titles) over the platform UI font; split bands (4px) on cards; radius by hierarchy.

---

## 3. What design tokens are

A **design token** is a named design decision: `color.dark.accent = #FF8A2A`, `space.lg = 16`, `radius.md = 12`. Android analogy: `res/values/colors.xml` + `dimens.xml` + your `Typography` — but **platform-neutral**, so one file feeds Compose, SwiftUI, the web and the HTML docs. Change a value once, every platform follows.

We use the **W3C Design Tokens Community Group format**:

```json
"accent": {
  "$type": "color",
  "$value": "#FF8A2A",
  "$description": "Olympic orange. ONLY for Start and Complete (start workout, finish, set done, PR)."
}
```
- `$type` — what kind of value (color, dimension, typography, duration, cubicBezier, shadow, number, fontFamily).
- `$value` — the value. Units: **dp on Android, pt on iOS, px in the HTML** — all 1:1.
- `$description` — the rule for using it. Read these; they are the design rules.
- **References** in braces point at another token: `"fontFamily": "{font.display}"`, `"level1": { "$value": "{color.dark.surface}" }`.
- Groups (`color`, `type`, …) can carry their own `$description` with group rules.

### From tokens to code (planned, M01)
```
docs/design/tokens.json
        │  generator script (planned M01)
        ├──▶ androidApp …/ui/theme/  YeahBuddyTheme: ColorScheme + extended colours, Typography, Shapes, space/size
        ├──▶ iosApp …/Tokens.swift   Color.yb.*, Font.yb.* (relativeTo: for Dynamic Type), CGFloat.yb.*
        └──▶ (HTML docs already read the same values as CSS variables)
```
The exact names per platform are in `design-system.html` › **Platform mapping** (e.g. `accent` → Material `primary` → `YeahBuddyTheme.colors.accent` → `Color.yb.accent`). Generated code is never edited by hand; change `tokens.json` and regenerate.

> **Gotcha — skills vs tokens.** `compose-ui` and `swiftui-ui` skills show an older spacing set (`xs 4, s 8, m 16, l 24, xl 32`, `minTouch`); `tokens.json` uses `space.xxs 2 … 6xl 64` and `size.touchMin`. **tokens.json wins.**

---

## 4. Every token group, with examples

### `color.dark` / `color.light`
| Token | Dark | Light | Rule |
|---|---|---|---|
| `background` | `#0D1726` | `#F3F6FA` | App ground ("never cream" in light) |
| `surface` | `#14213A` | `#FFFFFF` | Cards, rows, tab bar |
| `surfaceRaised` | `#1C2C47` | `#E8EEF5` | Sheets, inputs, selected rows |
| `outline` | `#2C3F5E` | `#C9D4E1` | Decorative dividers only (1.5:1) |
| `outlineStrong` | `#5A6F8F` | `#7A8AA0` | Input borders (≥ 3:1) |
| `text` | `#EEF2F7` | `#0D1726` | Primary text (16:1) |
| `textSecondary` | `#AEBBCC` | `#44546B` | Supporting text |
| `textTertiary` | `#8495AD` | `#5C6B80` | Hints, timestamps (still ≥ 4.5:1) |
| `accent` | `#FF8A2A` | `#FF8A2A` | **Start / Complete only**; in light mode **fill only, never text** |
| `onAccent` | `#0D1726` | `#0D1726` | Text on orange (7.6:1) |
| `accentInk` | `#FF9A47` | `#A64B00` | Accent **as text** (e.g. "PR") |
| `error` / `warning` | `#FF7A7A` / `#F5B83D` | `#C62F2F` / `#8A5A00` | Always with an icon + words |
| `scrim` | 70% night | 60% night | Behind sheets/dialogs |

### `color.split` — the signature
| Split | Dark | Light | Muscles |
|---|---|---|---|
| push | `#6CBBF2` sky | `#1A69AA` | chest, shoulders, triceps |
| pull | `#56C493` meadow | `#13744B` | back, biceps, rear delts |
| legs | `#CCD66A` lime | `#5E6C08` | quads, hamstrings, glutes, calves |
| core | `#B9C5D3` silver | `#56677C` | abs, obliques, lower back |
| cardio | `#A99CF2` lavender | `#5B4CC4` | conditioning |

`tintAlpha 0.16` = split hue at 16% over surface for a split's background tint. Rules: split hues are **never on buttons**, and **never alone** — always with the split's name or pictogram (works for colour-blind users too, `research-notes.md` §3).

### `font` and `type`
- `font.display` = **Archivo** (open-source, Google Fonts), variable: weight 100–900, **width 62–125**. Width is the expressive axis.
- `font.ui` = the platform face (SF Pro on iOS, Roboto on Android) for native legibility and text scaling.

| Token | Size/line | Weight | Width | Used for |
|---|---|---|---|---|
| `numeralXL` | 64/64 | 700 | 75 | Weight & reps in the active set |
| `numeralL` | 40/44 | 700 | 75 | Rest timer, week stats |
| `headlineL` | 34/40 | 700 | 100 | Screen titles |
| `headlineM` | 28/34 | 700 | 100 | Onboarding questions, paywall |
| `titleL` | 22/28 | 600 | 100 | Card titles |
| `titleM` | 17/22 | 600 | ui | Row titles, section headers |
| `bodyL` / `bodyM` | 17/24 · 15/20 | 400 | ui | Reading text / secondary |
| `labelL` / `labelM` | 16/20 · 13/18 | 600 / 500 | ui | Buttons / chips, units |
| `caption` | 12/16 | 400 | ui | Fine print (floor 11) |

Numerals use `tnum` (tabular figures: every digit the same width, so numbers don't jump).

### `space` — 4-point grid
`xxs 2 · xs 4 · sm 8 · md 12 · lg 16 · xl 20 (screen side margin) · 2xl 24 · 3xl 32 (between sections) · 4xl 40 · 5xl 48 · 6xl 64`. Rule: tight inside groups, generous between them, more space above a heading than below.

### `radius` — by hierarchy
`none 0 · xs 4 (tags, split band ends) · sm 8 (set rows, inputs, chips) · md 12 (buttons, cards) · lg 20 (bottom sheets) · full 999 (roundels, avatars)`. "Never one radius on everything."

### `size`
`touchMin 48` (every tappable thing, 8 apart) · `buttonPrimary 56` · `buttonSecondary 48` · `setRow 64` · `stepper 56` · `icon 24` · `iconSmall 20` · `pictogram 40` · `pictogramLarge 96` · `miniBar 64`.

### `border`
`hairline 1` · `strong 2` (focus ring, selected option) · `splitBand 4` (top band on plan/program cards in the split's hue).

### `elevation`
Dark theme uses **tonal** elevation: higher = lighter surface (`level0` background → `level1` surface → `level2` surfaceRaised). Real shadow (`sheetShadow`: 0, -8, blur 24, 35% black) only on sheets and the mini bar.

### `motion`
`fast 150ms` (press, toggle) · `base 250ms` (row state, sheet content) · `slow 400ms` (sheet open, PR moment) · `easeOut` cubic-bezier(0.16, 1, 0.3, 1) default · `standard` (0.2, 0, 0, 1) · `reduced 0ms` (Reduce Motion: crossfade/cut, PR celebration off).

### `layout` — adaptive (phones, foldables, tablets, iPhone Duo)
| Group | Values |
|---|---|
| `windowClass` | compact < 600 · medium 600 · expanded 840 · large 1200 (decide by **window** width, never device) |
| `columns` | compact 4 (margin 20, gutter 16) · medium 8 · expanded 12 (margin/gutter 24) |
| `pane` | list 360 · supporting 360 · navRail 80 · sidebar 280 |
| `maxWidth` | form 560 · reading 680 · content 1200 |
| `posture` | tabletop (top = glanceable numbers, bottom = controls) · book (split at the fold) · `hingeGap` = real fold bounds + `space.lg` each side |
| `iosSizeClass` | iPhone Duo: closed portrait compact/regular, closed landscape compact/compact, open regular/regular |

How each platform applies these: android-compose.md §7, ios-swiftui.md §12.

---

## 5. How to read the design docs

Open `docs/design/design-system.html` in a browser (double-click; it's self-contained). Sections, in order:

| Section (`id`) | What's there |
|---|---|
| Colour (`#colour`) | Dark, Light, the split spectrum, **Usage rules** |
| Type (`#type`) | The Archivo + UI scale, with sizes |
| Space, shape, motion and layout (`#scale`) | Spacing, Radius, Borders, Sizes, Elevation, Motion, Layout |
| Pictograms (`#pictograms`) | The five athletes: 48-unit grid, solid round head, limbs as rounded 4.5-unit strokes at 0°/45°/90°, on a 16% tinted roundel |
| Components (`#components`) | Buttons, Stepper, Set row, Split-band card, Chips, List row, Text field, Bottom sheet, Plan/log-confirm cards, Memory chip, Banners, Tab/navigation bar |
| Screens (`#screens`) | Every app screen grouped: Onboarding, Today, Workouts, Session, Companion, Profile, States, Android, Light theme |
| Adaptive layouts (`#adaptive`) | Big-window and foldable screens + adaptive rules |
| Platform mapping (`#platform`) | Token → Material 3 role → Compose name → SwiftUI name |
| Accessibility (`#a11y`) | Targets, labels, contrast, motion |

Header buttons: **Light theme** (switches the whole doc; you can also add `?theme=light` to the URL) and **Show specs** (outlines measured parts and labels their tokens — redlines). Under each screen, the **legend** lists the tokens it uses (colour swatches, type, space).

**Screen ids** are anchors starting with `s-`: e.g. `s-today`, `s-active-session`, `s-rest-timer`, `s-chat`, `s-paywall`, `s-exercises`, Android frames `s-android-today`, `s-android-session`, light frames `s-light-today`, adaptive frames `s-ad-today`, `s-ad-tabletop`, `s-ad-duo-closed`. Find all with:
```sh
grep -o 'id="s-[a-z0-9-]*"' docs/design/design-system.html | sort -u
```
Plans and milestone files refer to screens by these ids.

The other docs work the same way: `web-landing.html` (sections: Founding member pass, three proof sections, a 30-second demo, pricing "Pay for the coach. Logging stays free.", FAQ), `web-pages.html` (privacy, terms, support, delete, waitlist confirmed, unsubscribe, 404) and `admin.html` (how the admin is built — grid, rail, tables, forms, destructive-only confirm dialogs, HTMX partial updates — then screens 1–9: sign in + 2FA, home dashboard, users, exercises, programs, plans & credits, cohorts, AI models & usage log, companion config). The PDFs are exports of the HTML for reading on a phone/iPad.

---

## 6. Compare the app with the design (Definition of done step 6)

Every UI change ends with a side-by-side check (`CLAUDE.md` › Definition of done, `.claude/skills/e2e/SKILL.md` › Design check).

### `design-shot.mjs`, line by line
```js
const [screenId, out] = args;                                    // e.g. s-today, out.png
const doc = path.resolve(here, '../../../docs/design', option('doc', 'design-system.html'));
const theme = option('theme', 'dark');
const phone = Number(option('phone', '0'));                      // which phone frame inside the section
const browser = await chromium.launch();                         // headless Chrome via Playwright
const page = await browser.newPage({ viewport: { width: 1440, height: 1000 }, deviceScaleFactor: 3 });
await page.goto(`file://${doc}${theme === 'light' ? '?theme=light' : ''}`);
await page.evaluate(() => document.fonts.ready);                 // wait for Archivo to load
const frame = page.locator(`#${screenId} .phone`).nth(phone);    // the .phone element inside #s-today
await frame.screenshot({ path: out, animations: 'disabled' });
```
(`e2e/web/scripts/design-shot.mjs:8-34`)

- `deviceScaleFactor: 3` = render at **3×**, roughly an iPhone's pixel density, so the design PNG and a simulator screenshot are comparable in size.
- `.phone` + `--phone N` — some sections have several phone frames (states); pick by index.
- `--doc admin.html` lets you capture other docs (they must use the same `.phone` frame class).

### Steps
```sh
cd e2e/web && npm install && npx playwright install chromium     # once
node scripts/design-shot.mjs s-today ../mobile/artifacts/M01/s-today-design.png
node scripts/design-shot.mjs s-today ../mobile/artifacts/M01/s-today-design-light.png --theme light
node scripts/design-shot.mjs s-android-today ../mobile/artifacts/M01/s-android-today-design.png
xcrun simctl io booted screenshot ../mobile/artifacts/M01/s-today-ios.png       # app, iOS
adb exec-out screencap -p > ../mobile/artifacts/M01/s-today-android.png         # app, Android
```
(`e2e/mobile/artifacts/` is git-ignored.) Then open both images and compare: **layout order and hierarchy, colours (orange only on Start/Complete), type roles and sizes, spacing rhythm, radii, icons/pictograms, copy, and the state shown** (empty/error/offline). Not pixel-perfect — fonts and OS chrome differ. Fix real mismatches; write intentional differences in the milestone file's Log.

---

## 7. Anti-slop rules (what we refuse)

"AI slop" = the generic look you get when nobody decides anything. Impeccable's **craft floor** (`~/.claude/plugins/cache/impeccable/…/reference/craft-floor.md`) lists defaults to refuse; our own **Usage rules** add project rules.

Impeccable (selection):
- **No eyebrow / kicker labels** above headings ("FEATURES" in small caps over a title). This one is a hard ban — the heading carries itself.
- **No gradient text.** Emphasis comes from weight or size.
- No same-size "icon + heading + text" card grids as page structure; **no nested cards**.
- No hero-metric template (big number, small label, accent).
- No section numbers (01/02/03) unless the order matters.
- No glass/blur as decoration; no coloured `border-left` stripes > 1px on cards/alerts; no hard offset "neobrutalist" shadows.
- No emoji or Unicode glyphs as icons — drawn icons, one stroke weight.
- No system display face as the brand voice (we use Archivo).
- **Don't pick light/dark by category** — pick from the use scene (we did: the gym, bright light → follow system).
- Verify: contrast ≥ 4.5:1, spacing rhythm, body measure 65–75 characters, one authored motion moment, all states (hover, disabled, loading, error, empty).

Ours (`design-system.html` › Usage rules, `tokens.json` descriptions):
- **Orange only for Start and Complete** (start workout, complete set, set-done tick, finish, PR). Save/Continue/purchases use the neutral button. Every extra orange element weakens the attention effect (`research-notes.md` §1).
- **Split hues never on buttons**; they mark identity (bands, roundels, week cells, muscle map, course).
- **Colour never alone** — hue + pictogram/name; error/warning + icon + words.
- **Elevation is tonal**; shadows only on sheets and the mini bar.
- **Text sits on ground or surface**; on tints use `textSecondary`.
- No fabricated logos, photos, testimonials or user data (`PRODUCT.md` › Evidence on hand).

---

## 8. Do it yourself: design a new screen

Example: an "About" screen.

1. **Read the context:** `PRODUCT.md`, the direction contract in `.impeccable/surfaces/`, and the closest existing screen in `design-system.html` (e.g. `s-profile`).
2. **List the states:** loading, content, offline, error. Each gets a frame.
3. **Use only tokens.** Colours from `color.*`, text from `type.*`, spacing from `space.*`, radius from `radius.*`. If you need a value that doesn't exist, add a token to `tokens.json` (with `$type`, `$value`, `$description`) instead of a one-off number. New colour? Check contrast against `background` and `surface` in **both** themes (WebAIM contrast checker, or a few lines of Python using the WCAG relative-luminance formula).
4. **Add the frame** to `design-system.html` › Screens: copy an existing screen block (heading, purpose line, `.phone` frame, token legend) and give the section a new id `s-about`.
5. **Check it:** open the file, toggle **Light theme** and **Show specs**; screenshot it with `node e2e/web/scripts/design-shot.mjs s-about out.png` and `--theme light`.
6. **Run the anti-slop pass:** `/impeccable critique` (or `audit`) in Claude Code on the file; fix findings. `CLAUDE.md` asks for an Impeccable critique on every screen before it's built.
7. **Adaptive:** if it has a list/detail, add an `s-ad-…` frame for expanded width.
8. **Platform frames** if Android differs (Material navigation bar, bottom sheets) — like `s-android-today`.
9. **Commit** as `docs(design): add about screen` (git-commit skill).
10. Then build it in the apps and run the design check (§6).

---

## 9. Check yourself

1. In `tokens.json`, what do `$type`, `$value` and `$description` hold, and what does `{color.dark.surface}` mean?
2. Why is `accent` the same in dark and light, but `accentInk` different? When may you use `accent` as text colour?
3. Which light-theme colours were fixed after the contrast check, and why does light mode exist at all?
4. A teammate makes the "Save" button orange and a "Push day" chip sky-blue with no label. Which two rules did they break?
5. How do you capture the light-theme design of the Android Today frame at iPhone-like resolution?
6. Name three things Impeccable refuses and one thing it bans outright.

Next topics to `/explain`: W3C design tokens & generators (Style Dictionary) · WCAG contrast maths · variable fonts on Android/iOS.
