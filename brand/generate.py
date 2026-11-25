"""Generate Glimpse brand SVGs from brand/dotmatrix-5x7.json and brand/tokens.json.

Usage:  python brand/generate.py
Writes: brand/svg/*.svg and checks WCAG contrast of the token pairs (exits 1 on failure).
Pure standard library. Every glyph is a real <circle>, so the SVGs need no font
and render identically on GitHub, in docs and in the app.
"""
import json
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent
OUT = ROOT / "svg"
FONT = json.loads((ROOT / "dotmatrix-5x7.json").read_text(encoding="utf-8"))
TOK = json.loads((ROOT / "tokens.json").read_text(encoding="utf-8"))
GLYPHS = FONT["glyphs"]
THEMES = {k: TOK["color"][k] for k in ("light", "dark")}


# ---------- contrast (WCAG 2.x) ----------
def _lum(hex_color):
    c = [int(hex_color[i:i + 2], 16) / 255 for i in (1, 3, 5)]
    c = [x / 12.92 if x <= 0.03928 else ((x + 0.055) / 1.055) ** 2.4 for x in c]
    return 0.2126 * c[0] + 0.7152 * c[1] + 0.0722 * c[2]


def contrast(a, b):
    la, lb = sorted((_lum(a), _lum(b)), reverse=True)
    return (la + 0.05) / (lb + 0.05)


def check_contrast():
    failures = []
    for name, t in THEMES.items():
        pairs = {
            "onBackground/background": (t["onBackground"], t["background"], 7.0),
            "onBackground/surface": (t["onBackground"], t["surface"], 7.0),
            "onSurfaceVariant/surface": (t["onSurfaceVariant"], t["surface"], 4.5),
            "primary/background": (t["primary"], t["background"], 4.5),
            "onPrimary/primary": (t["onPrimary"], t["primary"], 4.5),
        }
        for label, (fg, bg, need) in pairs.items():
            ratio = contrast(fg, bg)
            ok = ratio >= need
            print(f"  {name:5} {label:26} {ratio:5.2f}:1  need {need}  {'OK' if ok else 'FAIL'}")
            if not ok:
                failures.append(f"{name} {label}")
    return failures


# ---------- dot rendering ----------
def text_bitmap(text):
    """Return a list of rows ('#'/'.') for text, uppercase, with 1-column letter spacing."""
    rows = [""] * FONT["rows"]
    for i, ch in enumerate(text.upper()):
        g = GLYPHS.get(ch)
        if g is None:
            raise ValueError(f"glyph {ch!r} not in table")
        for r in range(FONT["rows"]):
            rows[r] += g[r] + ("." if i < len(text) - 1 else "")
    return rows


def dots_svg(rows, x0, y0, pitch, ink, off=None, accent=None, radius=0.38):
    """Circles for a '#'/'*'/'.' bitmap. off=None skips unlit dots."""
    parts = []
    r = pitch * radius
    for y, row in enumerate(rows):
        for x, c in enumerate(row):
            cx, cy = x0 + x * pitch + pitch / 2, y0 + y * pitch + pitch / 2
            if c == "#":
                parts.append(f'<circle cx="{cx:.1f}" cy="{cy:.1f}" r="{r:.2f}" fill="{ink}"/>')
            elif c == "*":
                parts.append(f'<circle cx="{cx:.1f}" cy="{cy:.1f}" r="{r:.2f}" fill="{accent or ink}"/>')
            elif off:
                parts.append(f'<circle cx="{cx:.1f}" cy="{cy:.1f}" r="{r:.2f}" fill="{off}"/>')
    return "".join(parts)


def svg(w, h, body, bg=None, title="Glimpse"):
    bgrect = f'<rect width="{w}" height="{h}" rx="28" fill="{bg}"/>' if bg else ""
    return (f'<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 {w} {h}" width="{w}" height="{h}" '
            f'role="img" aria-label="{title}"><title>{title}</title>{bgrect}{body}</svg>\n')


def write(name, content):
    OUT.mkdir(exist_ok=True)
    (OUT / name).write_text(content, encoding="utf-8")
    print(f"  wrote brand/svg/{name}")


def main():
    print("Contrast:")
    failures = check_contrast()
    if failures:
        print("Contrast failures:", failures)
        sys.exit(1)

    mark = FONT["mark"]["rows"]
    mw, mh = len(mark[0]), len(mark)
    word = text_bitmap("GLIMPSE")
    ww = len(word[0])

    print("SVGs:")
    for name, t in THEMES.items():
        ink, off, acc = t["onBackground"], t["dotOff"], t["primary"] if name == "dark" else TOK["color"]["green"]

        # 1. Mark on a tile (app icon / avatar), 512x512
        pitch = 512 / (mw + 3)
        ox, oy = (512 - mw * pitch) / 2, (512 - mh * pitch) / 2
        write(f"mark-{name}.svg", svg(512, 512, dots_svg(mark, ox, oy, pitch, ink, off, acc), bg=t["background"],
                                      title="Glimpse mark"))

        # 2. Wordmark (transparent), dot pitch 12
        p = 12
        write(f"wordmark-{name}.svg",
              svg(ww * p, 7 * p, dots_svg(word, 0, 0, p, ink), title="Glimpse"))

        # 3. README banner, 1280x400: mark + wordmark + tagline + caption, unlit-dot field behind
        W, H, P = 1280, 400, 16
        field = ['.' * (W // P)] * (H // P)
        body = dots_svg(field, 0, 0, P, ink, off=off, radius=0.18)  # faint LED field
        mp = 22
        body += dots_svg(mark, 96, (H - mh * mp) / 2, mp, ink, None, acc)
        wp = 18  # wordmark: 41 cols * 18 = 738 px
        wx = 96 + mw * mp + 64
        wy = 100
        body += dots_svg(word, wx, wy, wp, ink)
        tag = text_bitmap("SAY IT. HEAR IT. DONE.")
        body += dots_svg(tag, wx, wy + 7 * wp + 36, 5.5, acc)  # tagline: 131 cols * 5.5 = 720 px
        write(f"banner-{name}.svg", svg(W, H, body, bg=t["background"], title="Glimpse: say it, hear it, done"))

    # 4. README section headers (transparent, dot pitch 6, ink + accent underline dot row)
    headers = {
        "why": "WHY GLIMPSE", "what": "WHAT IT DOES", "how": "HOW IT WORKS", "trust": "TRUST",
        "build": "BUILD & RUN", "repo": "REPO MAP", "roadmap": "ROADMAP", "docs": "DOCS",
    }
    for name, t in THEMES.items():
        acc = t["primary"] if name == "dark" else TOK["color"]["green"]
        for key, label in headers.items():
            rows = text_bitmap(label)
            p = 6
            w = len(rows[0]) * p
            body = dots_svg(rows, 0, 0, p, t["onBackground"])
            body += dots_svg(["#"], 0, 9 * p, p, acc)  # single accent dot under the heading
            write(f"h-{key}-{name}.svg", svg(w, 10 * p, body, title=label.title()))

    print("Done.")


if __name__ == "__main__":
    main()
