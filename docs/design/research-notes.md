# Design research notes

Why the YeahBuddy design looks the way it does, and what the evidence does and doesn't support. Researched 2026-11-16.

## 1. Attention comes from contrast, not from a "magic" colour — strong evidence
- The **isolation (von Restorff) effect**: the one element that differs from its surroundings is noticed and acted on. Call-to-action research consistently finds that **contrast with the page**, not the hue itself, moves clicks.
- **Our use:** Olympic orange `#FF8A2A` is the complement of the night-blue ground `#0D1726` (opposite on the colour wheel → maximum contrast) and appears **only** on Start / Complete. Keep it rare: every extra orange element weakens the effect.

## 2. Colour "feelings" — weak evidence, treat as a bonus
- Common claims: orange = energy/motivation, blue = trust/calm/focus; fitness apps need an energetic action colour on a calm data base. Our palette matches this story.
- Caution: most sources are design blogs; numbers like "red raises perceived exertion 10–15%" or "orange button +214%" could not be verified. Effects in research are small and vary by person and culture. Don't make design decisions on these alone.

## 3. Colour + shape is recognised before reading — supported by how vision works
- The split hue **plus** pictogram lets a lifter recognise "Pull day" mid-set without reading, and keeps working for colour-blind users (shape carries it). Never show split colour without its name or pictogram.

## 4. Dark vs light — a real finding that changed the design
- In **bright light, light mode reads better**; dark mode wins in dim rooms. People with **astigmatism** (common) often see light-on-dark text as blurry. Gyms range from dim to very bright.
- **Decision (2026-11-16):** dark stays the **brand look** (web, store screenshots, marketing), but the app **follows the system appearance** by default with Profile → Appearance (System / Dark / Light). Both themes are contrast-checked in `tokens.json`.

## 5. What actually keeps people training
Colour earns the first tap; habits come from fast logging (< 3 s per set), visible progress (PRs, week strip, muscle balance), celebrations, and personal relevance (the coach remembers the knee). Protect these over any visual flourish.

## 6. How we'll validate (instead of trusting blogs)
- **Beta (M19):** 5-second test with 5+ testers on the Today screen — what would you tap first?
- **After launch (M18):** PostHog — Today "Start workout" tap rate.

## Sources
- Isolation effect & CTA contrast: [Atticus Li — CTA button psychology](https://www.atticusli.com/blog/posts/cta-button-psychology-size-color-copy-research/), [Poper — CTA colour & conversion](https://www.poper.ai/blog/cta-button-color-conversion/), [Orbit Media — buttons that get clicked](https://www.orbitmedia.com/blog/how-to-design-button/)
- Fitness colour psychology (blog-level evidence): [Coloracci — gym colours](https://coloracci.ai/blog/gym-fitness-colors), [InspoAI — fitness app palettes](https://www.inspoai.io/blogs/fitness-app-color-palette), [Affective — colour psychology in app design](https://weareaffective.com/learning-centre/what-colours-psychology-should-i-use-in-my-app-design), [Advantage Fitness — colour psychology](https://advantagefitness.com/insights/color-psychology-how-it-affects-your-fitness-center/)
- Dark vs light readability: [Dark mode vs light mode summary](https://docs.jacobg.co/personal/saved/Dark-Mode-vs.-Light-Mode), [UXPin — dark mode benefits](https://uxpin.com/studio/blog/dark-mode-benefits/)
