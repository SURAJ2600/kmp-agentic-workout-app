---
version: 1
slug: "docs-design-design-system-html"
primary_target: "docs/design/design-system.html"
related_targets: []
---

## Surface
Native mobile app screens (iOS SwiftUI + Android Compose, adaptive) and the design-system document that specifies them. Mode: operate.

## Direction contract
THESIS: A gym logger read like an Olympic sports system: every split owns a hue and a pictogram, so the plan is recognisable at a glance mid-set. Refuses the category default of grey cards with one neon accent.
OWN-WORLD: Night-blue ground #0D1726 with tonal surfaces; the '72 spectrum as working colour (push sky, pull meadow, legs lime, core silver, cardio lavender); Olympic orange only for Start/Complete; Archivo (condensed width for tabular numerals, normal width for titles) over the platform UI face; geometric athlete pictograms on a 45°/90° grid; split bands 4px on cards; radius by hierarchy (4/8/12/20).
STORY: The lifter opens the app, sees today's split in its colour with the companion's line, starts in one tap, logs each set with steppers in under 3 seconds, and watches the numbered course of exercises fill in.
FIRST VIEWPORT: Today tab: large title, Today card with split pictogram + split band + companion line + orange Start button in thumb reach; week strip of 7 days coloured by split; native tab bar.
FORM: Munich '72 Sport System (Otl Aicher), position 5 of 7 on the grounded list; seed:024a0b5900d4e65d. Raises: full-strength hue per division (boxed manual), set rows restyle state without breaking the grid (split-flap), numerals on a strict grid (Crouwel), numbered course progress (orienteering).
FINISH: unreviewed and undocumented is unfinished; this build ends with the finish review, the verdict, DESIGN.md, and every shipping raster carrying its provenance
