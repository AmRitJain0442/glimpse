# Fonts

Both families are self-hosted. The site contacts no font CDN.

| Family | Use | Licence | Source |
|---|---|---|---|
| Atkinson Hyperlegible Next (variable, 200–800) | Body text | SIL OFL 1.1, see `atkinson-hyperlegible-next/OFL.txt` | Braille Institute, via `@fontsource-variable/atkinson-hyperlegible-next@5.3.0` (upstream v7) |
| JetBrains Mono (variable, 100–800) | Numbers and code | SIL OFL 1.1, see `jetbrains-mono/OFL.txt` | JetBrains, via `@fontsource-variable/jetbrains-mono@5.3.0` (upstream v24) |

Only the upright Latin and Latin Extended subsets ship. `src/styles/fonts.css`
declares them with `unicode-range`, so the Latin Extended file (which holds
the rupee sign) downloads only when a page needs it.

The display face, Glimpse Dot 5x7, is not a font file. It is rendered as SVG
dots from `brand/dotmatrix-5x7.json` at build time.

SHA-256:

```
18b2a1a39a2fa298b0ba5390aca68462669826c90925656f1c1f6796e0e1bbaf  atkinson-hyperlegible-next/latin-wght.woff2
7dae0c6c66af1aec82e096186aeb1f0e6fa36ab8061ed65422f2b7daf4dd93f3  atkinson-hyperlegible-next/latin-ext-wght.woff2
18be452724bfdc236c074ca94a249a7f41a86752c7d04ab258ce9ed5651f6a7e  jetbrains-mono/latin-wght.woff2
79bfdab9ba467e26eea4122e6f2567e188dd8a09a8c730d501fc487c4ab99c6e  jetbrains-mono/latin-ext-wght.woff2
```
