# Self-hosted web fonts

The site makes **no requests to Google Fonts or any other host**: these files are served from `/assets/fonts/`
and declared with `@font-face` at the top of `assets/site.css`. Downloaded 2026-11-17.

| File | What | Source | Licence | sha256 |
|---|---|---|---|---|
| `archivo-latin.woff2` | Archivo variable (wdth 62–125, wght 100–900), latin subset | Google Fonts `https://fonts.gstatic.com/s/archivo/v25/k3kQo8UDI-1M0wlSfdnoLmvDIaI.woff2` (the `/* latin */` face of `css2?family=Archivo:wdth,wght@62..125,100..900`). Same family as the app TTFs in `third_party/fonts/`. | SIL OFL 1.1 ([Archivo-OFL.txt](Archivo-OFL.txt), copy of `third_party/fonts/archivo/OFL.txt`) | `4c98b9d490d1698ec95f2ff17a6c7d0e72691864c0c5d7bc2a2c161b45afe5ad` |
| `material-symbols-rounded-subset.woff2` | Material Symbols Rounded, opsz 24, wght 400, GRAD 0, FILL 0–1, only the icons the pages use | Google Fonts `css2?family=Material+Symbols+Rounded:opsz,wght,FILL,GRAD@24,400,0..1,0&icon_names=…` (list below) | Apache 2.0 ([MaterialSymbols-LICENSE.txt](MaterialSymbols-LICENSE.txt), from google/material-design-icons) | `55fcae27bf4ac5cc3bfc060fb8abdf3d75f1b60ce4d439eb042ffc2151ee2492` |

Icons in the subset (`icon_names`, alphabetical, comma-separated):

```
add,arrow_back,arrow_upward,battery_full,bolt,bookmark_added,check,delete,error,expand_more,forum,home,info,mail,personal_injury,play_arrow,remove,schedule,signal_cellular_alt,smartphone,swap_horiz,warning,wifi
```

**Adding an icon:** a ligature that is not in the subset renders as its plain name. List the icons the pages use,
re-download the subset with the new list, and update the list and hash above:

```sh
cd web && grep -oh 'class="ms[^"]*"[^>]*>[a-z_]*<' *.html | sed -E 's/.*>([a-z_]+)<$/\1/' | sort -u | paste -sd, -
# then fetch the css2 URL above with a modern browser User-Agent and download the woff2 it points to
```
