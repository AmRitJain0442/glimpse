# Bundled fonts

Glimpse ships exactly two font files. Both are licensed under the SIL Open Font
License 1.1; the full licence text for each sits next to this file.

| File in `app/src/main/res/font/` | Family | Licence | Source |
| --- | --- | --- | --- |
| `atkinson_hyperlegible_next.ttf` | Atkinson Hyperlegible Next (variable, `wght` 200–800), Braille Institute | [OFL 1.1](AtkinsonHyperlegibleNext-OFL.txt) | `google/fonts` `ofl/atkinsonhyperlegiblenext/AtkinsonHyperlegibleNext[wght].ttf`, built from `googlefonts/atkinson-hyperlegible-next` @ `7925f50f649b3813257faf2f4c0b381011f434f1` |
| `jetbrains_mono.ttf` | JetBrains Mono (variable, `wght` 100–800) | [OFL 1.1](JetBrainsMono-OFL.txt) | `google/fonts` `ofl/jetbrainsmono/JetBrainsMono[wght].ttf`, built from `JetBrains/JetBrainsMono` @ `19371302b95d218af43299bce79ddbddd0bc364d` |

The files were renamed only to satisfy Android resource naming (lowercase,
underscores). They are otherwise byte-for-byte the upstream releases:

```
5a455d1cfa099b601ab70751bb9673e8fe1854dc4500c80e1a220d0d75e31745  atkinson_hyperlegible_next.ttf
48715a42ec242c21e9f02692891e147d022299a52e48d5e413e1a942193ffeda  jetbrains_mono.ttf
```

Usage rules (see `brand/tokens.json`):

- **Atkinson Hyperlegible Next** is the body, title and label face, and the
  fallback for any dot-matrix text containing characters the Glimpse Dot
  alphabet lacks (Hindi, ₹, emoji).
- **JetBrains Mono** is for numbers and codes only. It has no ₹ glyph, so money
  is set in Atkinson.
- The Glimpse Dot 5x7 display type is not a font file; it is drawn as dots from
  `brand/dotmatrix-5x7.json`.
