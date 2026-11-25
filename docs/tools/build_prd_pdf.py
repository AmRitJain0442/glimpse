"""Build docs/Glimpse-PRD.pdf from docs/PRD.md: branded HTML printed by headless Microsoft Edge.

Usage (from repo root):  python docs/tools/build_prd_pdf.py
Needs the `markdown` package and Microsoft Edge (Chromium). Colours come from brand/tokens.json.
"""
import html
import json
import re
import subprocess
from pathlib import Path

import markdown

ROOT = Path(__file__).resolve().parents[2]
SRC = ROOT / "docs" / "PRD.md"
HTML_OUT = Path(__file__).resolve().parent / "assets" / "prd.html"
PDF_OUT = ROOT / "docs" / "Glimpse-PRD.pdf"
EDGE_CANDIDATES = [
    Path(r"C:\Program Files (x86)\Microsoft\Edge\Application\msedge.exe"),
    Path(r"C:\Program Files\Microsoft\Edge\Application\msedge.exe"),
]
T = json.loads((ROOT / "brand" / "tokens.json").read_text(encoding="utf-8"))["color"]
L = T["light"]
REPO_URL = "https://github.com/AmRitJain0442/glimpse/blob/main/docs/"


def normalise_lists(text):
    """python-markdown needs 4-space nesting; the PRD uses 2-3 spaces."""
    out = []
    is_item = lambda s: re.match(r"^\s*([-*]|\d+\.)\s+", s) is not None
    for ln in text.splitlines():
        m = re.match(r"^( +)(\S.*)$", ln)
        if m:
            n = len(m.group(1))
            depth = 1 if n <= 4 else 2
            ln = " " * (4 * depth) + m.group(2)
        # Markdown needs a blank line between a paragraph and a following list,
        # or the items run on inline ("Why now: - a - b").
        if is_item(ln) and out and out[-1].strip() and not is_item(out[-1]):
            out.append("")
        out.append(ln)
    return "\n".join(out)


def build():
    md = SRC.read_text(encoding="utf-8")
    lines = md.splitlines()
    # Split the front matter (title, metadata table, one-liner) out for the cover.
    first_hr = next(i for i, l in enumerate(lines) if l.strip() == "---")
    front, body = "\n".join(lines[1:first_hr]), "\n".join(lines[first_hr + 1:])
    exts = ["tables", "fenced_code", "sane_lists"]
    cover_html = markdown.markdown(front, extensions=exts)
    body_html = markdown.markdown(normalise_lists(body), extensions=exts)
    # Relative doc links → GitHub URLs so they work from a shared PDF.
    fix = lambda h: re.sub(r'href="(?!https?://|#)([^"]+)"', lambda m: f'href="{REPO_URL}{m.group(1)}"', h)
    cover_html, body_html = fix(cover_html), fix(body_html)
    sections = [re.sub(r"^##\s+", "", l).replace("**", "") for l in lines if re.match(r"^##\s+\d+\.", l)]
    toc = "".join(f"<li><span>{html.escape(s.split('. ', 1)[0])}</span>{html.escape(s.split('. ', 1)[1])}</li>" for s in sections)
    banner = (ROOT / "brand" / "svg" / "banner-light.svg").read_text(encoding="utf-8")
    mark = (ROOT / "brand" / "svg" / "wordmark-light.svg").read_text(encoding="utf-8")

    page = f"""<!doctype html><html lang="en"><head><meta charset="utf-8">
<title>Glimpse: Product Requirements Document</title>
<style>
@page {{ size: A4; margin: 18mm 17mm 18mm 17mm; }}
:root {{ --bg:{L['background']}; --ink:{L['onBackground']}; --muted:{L['onSurfaceVariant']}; --green:{T['green']};
         --forest:{T['forest']}; --tint:{L['surfaceVariant']}; --line:{L['outline']}; }}
* {{ box-sizing: border-box; }}
html {{ -webkit-print-color-adjust: exact; print-color-adjust: exact; }}
body {{ font-family: "Aptos", "Segoe UI", system-ui, sans-serif; color: var(--ink); font-size: 10.2pt; line-height: 1.5; margin: 0; }}
.cover {{ height: 255mm; display: flex; flex-direction: column; page-break-after: always; }}
.cover svg {{ width: 100%; height: auto; border-radius: 10px; }}
.kicker {{ font-family: Consolas, monospace; letter-spacing: .14em; color: var(--green); font-weight: 700; font-size: 9.5pt; margin: 28px 0 4px; }}
.cover h1 {{ font-size: 40pt; margin: 0; color: var(--forest); letter-spacing: -.01em; }}
.sub {{ font-size: 13pt; color: var(--muted); margin: 6px 0 22px; max-width: 150mm; }}
.cover table {{ margin-top: 6px; }}
.cover table thead {{ display: none; }}
.cover blockquote {{ margin-top: auto; }}
.toc {{ page-break-after: always; }}
.toc ol {{ list-style: none; padding: 0; columns: 1; }}
.toc li {{ padding: 7px 0; border-bottom: 1px solid var(--tint); font-size: 11.5pt; }}
.toc li span {{ display: inline-block; width: 34px; font-family: Consolas, monospace; color: var(--green); font-weight: 700; }}
h2 {{ font-size: 17pt; color: var(--forest); margin: 26px 0 8px; padding-bottom: 6px; border-bottom: 2px solid var(--green); page-break-after: avoid; }}
h3 {{ font-size: 12.5pt; color: var(--green); margin: 18px 0 6px; page-break-after: avoid; }}
h4 {{ font-size: 11pt; color: var(--forest); margin: 14px 0 4px; }}
p, li {{ orphans: 3; widows: 3; }}
a {{ color: var(--green); }}
strong {{ color: var(--forest); }}
code {{ font-family: Consolas, monospace; font-size: 9pt; background: var(--tint); padding: 1px 4px; border-radius: 4px; color: var(--forest); }}
pre {{ background: {L['background']}; border-left: 3px solid var(--line); padding: 10px 12px; font-size: 7.4pt; line-height: 1.3; overflow: hidden; page-break-inside: avoid; }}
pre code {{ background: none; padding: 0; }}
blockquote {{ margin: 14px 0; padding: 10px 14px; border-left: 4px solid var(--green); background: #EEF3EF; color: var(--forest); border-radius: 0 6px 6px 0; }}
blockquote p {{ margin: 0; }}
table {{ border-collapse: collapse; width: 100%; margin: 10px 0 14px; font-size: 8.8pt; page-break-inside: auto; }}
thead {{ display: table-header-group; }}
tr {{ page-break-inside: avoid; }}
th {{ background: var(--forest); color: #fff; text-align: left; padding: 6px 8px; font-weight: 700; }}
td {{ padding: 6px 8px; border-bottom: 1px solid var(--line); vertical-align: top; }}
tbody tr:nth-child(even) td {{ background: #F6F7F3; }}
.cover td:first-child {{ background: var(--tint); font-weight: 700; color: var(--forest); width: 42mm; }}
hr {{ border: 0; border-top: 1px solid var(--tint); margin: 18px 0; }}
.runner {{ display: flex; justify-content: space-between; align-items: center; margin-bottom: 6px; }}
.runner svg {{ height: 10px; width: auto; }}
.runner small {{ color: var(--muted); font-size: 7.5pt; letter-spacing: .06em; }}
</style></head><body>
<section class="cover">
  {banner}
  <div class="kicker">PRODUCT REQUIREMENTS DOCUMENT · v1.0</div>
  <h1>Glimpse</h1>
  <p class="sub">A voice-first assistant for people who can't see the screen. It sees, writes and does, and never moves a rupee you didn't hear first.</p>
  {cover_html}
</section>
<section class="toc">
  <div class="runner">{mark}<small>CONFIDENTIAL: INTERNAL TEAM USE</small></div>
  <h2>Contents</h2><ol>{toc}</ol>
</section>
<main>{body_html}</main>
</body></html>"""
    HTML_OUT.write_text(page, encoding="utf-8")
    edge = next((p for p in EDGE_CANDIDATES if p.exists()), None)
    if edge is None:
        raise SystemExit("Microsoft Edge not found; open the HTML and print to PDF manually: " + str(HTML_OUT))
    subprocess.run([str(edge), "--headless=new", "--disable-gpu", "--no-pdf-header-footer",
                    f"--print-to-pdf={PDF_OUT}", HTML_OUT.as_uri()], check=True, timeout=120,
                   stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
    print(f"wrote {PDF_OUT.relative_to(ROOT)}")


if __name__ == "__main__":
    build()
