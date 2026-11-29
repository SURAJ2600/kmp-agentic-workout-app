# Third-party fonts

## Archivo (display type: headlines, titles, numerals)

- **Source:** https://github.com/Omnibus-Type/Archivo, static TTFs from `fonts/ttf/`
- **Pinned commit:** `211127690e8ff106c36c935f7e5e697114cff103` (2026-09-02, "Update OFL.txt")
- **Licence:** SIL Open Font License 1.1, no Reserved Font Name ([OFL.txt](archivo/OFL.txt)). Copyright 2020 The Archivo Project Authors.
- **Why static files, not the variable font:** the same rendering on both platforms, simple Swift (`Font.custom`), and
  Dynamic Type through `relativeTo:`. Only the three faces the tokens use are bundled (see `type.*` in
  `docs/design/tokens.json`).

| Upstream file | Token use | Android (`androidApp/src/main/res/font/`) | iOS (`iosApp/iosApp/Fonts/`, PostScript name) | sha256 |
|---|---|---|---|---|
| `Archivo-Bold.ttf` | headlineL, headlineM (700, width 100) | `archivo_bold.ttf` | `Archivo-Bold.ttf` (`Archivo-Bold`) | `951a0ebab63b1bb0d90a26c27625bda803d570dace3851fa2f1eea65852d8983` |
| `Archivo-SemiBold.ttf` | titleL (600, width 100) | `archivo_semibold.ttf` | `Archivo-SemiBold.ttf` (`Archivo-SemiBold`) | `6598b6ed816158767a7633bdfb01d78daf54cab4cd4d9d3cc0cfd995f4723083` |
| `ArchivoCondensed-Bold.ttf` | numeralXL, numeralL (700, width 75) | `archivo_condensed_bold.ttf` | `ArchivoCondensed-Bold.ttf` (`ArchivoCondensed-Bold`) | `8e2e9499adb31d79a5f50079c4a350dc4083f16a9b4826a3f464eebbfdcf7fc3` |

`OFL.txt` sha256: `108b4e57c9c796d3d38d0428ca7ee39de47ad93187302718d9b2d8864b9b716b` (a copy ships in the iOS app
next to the fonts). The Android copies are byte-identical to the upstream files, only renamed because Android resource
names must be lowercase with underscores.

**Check or refresh:**

```sh
shasum -a 256 androidApp/src/main/res/font/*.ttf iosApp/iosApp/Fonts/*.ttf third_party/fonts/archivo/OFL.txt
# Upgrade: download the same paths at a newer commit from
#   https://raw.githubusercontent.com/Omnibus-Type/Archivo/<commit>/fonts/ttf/<file>
# then update the commit and hashes above.
```
