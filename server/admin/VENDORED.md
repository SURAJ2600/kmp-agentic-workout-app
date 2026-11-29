# Vendored browser files (admin panel)

The admin pages load scripts only from their own origin (CSP `script-src 'self'`), so these files are copied into
`src/main/resources/static/` instead of coming from a CDN. The only change to each upstream file is the removed
`//# sourceMappingURL=` line at the end (the `.map` files aren't shipped).

| File | Upstream | Version | sha256 (as committed) |
|---|---|---|---|
| `htmx.min.js` | `https://unpkg.com/htmx.org@2.0.11/dist/htmx.min.js` (BSD-0) | 2.0.11 | `d6fdc75f204e6bdefa99b69bf1e6d4ac69b8a364f77929f45c13476b4000f717` |
| `firebase-app-compat.js` | `https://unpkg.com/firebase@13.4.0/firebase-app-compat.js` (Apache-2.0) | 13.4.0 | `1e6e69e047beb124ac44e31daf37fc476a52853c0b4783f95aa774a1b8df8c3f` |
| `firebase-auth-compat.js` | `https://unpkg.com/firebase@13.4.0/firebase-auth-compat.js` (Apache-2.0) | 13.4.0 | `b7f3885c59c09de69a2cfeb043b4581802e992b54ad6e02670e0254e70422ea0` |
| `fonts/archivo_*.ttf` | byte-identical copies of `androidApp/src/main/res/font/` (see `third_party/fonts/README.md`) | — | — |

htmx runs with `allowEval: false`, `includeIndicatorStyles: false`, `allowScriptTags: false` (meta `htmx-config` in
`Layout.kt`). Firebase's compat build is used because it is a plain script (a global `firebase`), with no ES module
imports pointing back at gstatic.com.

**Upgrade:** download the same paths at the new version, strip the sourcemap line, update this table
(`shasum -a 256 src/main/resources/static/*.js`), then sign in once locally (emulator popup) and run
`./gradlew :server:admin:test`.
