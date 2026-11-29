# Vendored scripts (static site)

The site loads nothing from other hosts (see `../fonts/README.md`), so the Firebase JS SDK used by
`delete-account.html` is copied here. The files are **byte-identical** to the admin panel's copies in
`server/admin/src/main/resources/static/` (see `server/admin/VENDORED.md`): upgrade both together.

| File | Upstream | Version | sha256 |
|---|---|---|---|
| `firebase-app-compat.js` | `https://unpkg.com/firebase@13.4.0/firebase-app-compat.js` (Apache-2.0), sourcemap line removed | 13.4.0 | `1e6e69e047beb124ac44e31daf37fc476a52853c0b4783f95aa774a1b8df8c3f` |
| `firebase-auth-compat.js` | `https://unpkg.com/firebase@13.4.0/firebase-auth-compat.js` (Apache-2.0), sourcemap line removed | 13.4.0 | `b7f3885c59c09de69a2cfeb043b4581802e992b54ad6e02670e0254e70422ea0` |

The compat build is a plain script (one global `firebase`). The modular ES-module build imports
`https://www.gstatic.com/firebasejs/…` by absolute URL, which would load code from Google's host at run time.

**Check:** `shasum -a 256 web/assets/vendor/*.js server/admin/src/main/resources/static/firebase-*.js` prints the same
two hashes twice.
