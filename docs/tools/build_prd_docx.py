"""Build the team-shareable Glimpse PRD (Word + PDF) from docs/PRD.md.

Usage (from repo root):
    python docs/tools/build_prd_docx.py            # writes docs/Glimpse-PRD.docx
    python docs/tools/build_prd_pdf.py             # writes docs/Glimpse-PRD.pdf (HTML + headless Edge)

Needs python-docx. Brand: brand/tokens.json colours; images from docs/tools/assets/.
The Markdown subset handled is exactly what PRD.md uses: #-headings, paragraphs,
nested -/1. lists, pipe tables, > quotes, fenced code, ---, **bold**, *italic*,
`code`, [links](url).
"""
import re
from pathlib import Path

from docx import Document
from docx.enum.section import WD_SECTION
from docx.enum.table import WD_TABLE_ALIGNMENT
from docx.enum.text import WD_ALIGN_PARAGRAPH, WD_BREAK
from docx.oxml import OxmlElement
from docx.oxml.ns import qn
from docx.shared import Cm, Pt, RGBColor

ROOT = Path(__file__).resolve().parents[2]
SRC = ROOT / "docs" / "PRD.md"
OUT = ROOT / "docs" / "Glimpse-PRD.docx"
ASSETS = Path(__file__).resolve().parent / "assets"
SECTIONS = []

FOREST = RGBColor(0x0B, 0x3B, 0x2D)
GREEN = RGBColor(0x12, 0x70, 0x4A)
INK = RGBColor(0x0B, 0x1A, 0x14)
MUTED = RGBColor(0x3A, 0x4A, 0x42)
TINT = "E7EAE2"      # surfaceVariant (light)
HEADER_FILL = "0B3B2D"
BODY_FONT = "Aptos"   # ships with current Word; falls back to Calibri
MONO_FONT = "Consolas"


# ---------------------------------------------------------------- low-level helpers
def shade(cell_or_par, fill):
    pr = cell_or_par._tc.get_or_add_tcPr() if hasattr(cell_or_par, "_tc") else cell_or_par._p.get_or_add_pPr()
    shd = OxmlElement("w:shd")
    shd.set(qn("w:val"), "clear")
    shd.set(qn("w:color"), "auto")
    shd.set(qn("w:fill"), fill)
    pr.append(shd)


def border(par, side="left", color="12704A", size=18, space=10):
    ppr = par._p.get_or_add_pPr()
    bdr = ppr.find(qn("w:pBdr"))
    if bdr is None:
        bdr = OxmlElement("w:pBdr")
        ppr.append(bdr)
    el = OxmlElement(f"w:{side}")
    el.set(qn("w:val"), "single")
    el.set(qn("w:sz"), str(size))
    el.set(qn("w:space"), str(space))
    el.set(qn("w:color"), color)
    bdr.append(el)


def cell_margins(table, top=80, bottom=80, left=110, right=110):
    tblpr = table._tbl.tblPr
    mar = OxmlElement("w:tblCellMar")
    for side, v in (("top", top), ("bottom", bottom), ("left", left), ("right", right)):
        e = OxmlElement(f"w:{side}")
        e.set(qn("w:w"), str(v))
        e.set(qn("w:type"), "dxa")
        mar.append(e)
    tblpr.append(mar)


def table_borders(table, color="C9CFC5"):
    tblpr = table._tbl.tblPr
    b = OxmlElement("w:tblBorders")
    for side in ("top", "left", "bottom", "right", "insideH", "insideV"):
        e = OxmlElement(f"w:{side}")
        e.set(qn("w:val"), "single")
        e.set(qn("w:sz"), "4")
        e.set(qn("w:color"), color)
        b.append(e)
    tblpr.append(b)


def repeat_header(row):
    trpr = row._tr.get_or_add_trPr()
    e = OxmlElement("w:tblHeader")
    e.set(qn("w:val"), "true")
    trpr.append(e)


def add_field(par, instr):
    """Insert a Word field (TOC, PAGE...). Word computes it on open/update."""
    r = par.add_run()
    for kind, text in (("begin", None), ("instr", instr), ("separate", None), ("text", "Right-click → Update field to build the table of contents."), ("end", None)):
        if kind == "instr":
            t = OxmlElement("w:instrText")
            t.set(qn("xml:space"), "preserve")
            t.text = text
            r._r.append(t)
        elif kind == "text":
            r2 = par.add_run(text)
            r2.italic = True
            r2.font.color.rgb = MUTED
            r = par.add_run()
        else:
            f = OxmlElement("w:fldChar")
            f.set(qn("w:fldCharType"), kind)
            r._r.append(f)


def hyperlink(par, text, url):
    part = par.part
    rid = part.relate_to(url, "http://schemas.openxmlformats.org/officeDocument/2006/relationships/hyperlink", is_external=True)
    h = OxmlElement("w:hyperlink")
    h.set(qn("r:id"), rid)
    r = OxmlElement("w:r")
    rpr = OxmlElement("w:rPr")
    c = OxmlElement("w:color")
    c.set(qn("w:val"), "12704A")
    u = OxmlElement("w:u")
    u.set(qn("w:val"), "single")
    rpr.append(c)
    rpr.append(u)
    r.append(rpr)
    t = OxmlElement("w:t")
    t.text = text
    t.set(qn("xml:space"), "preserve")
    r.append(t)
    h.append(r)
    par._p.append(h)


# ---------------------------------------------------------------- inline markdown
INLINE = re.compile(r"(\*\*[^*]+\*\*|\*[^*\s][^*]*\*|`[^`]+`|\[[^\]]+\]\([^)]+\))")
REPO_URL = "https://github.com/AmRitJain0442/glimpse/blob/main/docs/"


def inline(par, text, bold=False, color=None, size=None):
    for tok in INLINE.split(text):
        if not tok:
            continue
        if tok.startswith("**") and tok.endswith("**"):
            inline(par, tok[2:-2], bold=True, color=color, size=size)
            continue
        if tok.startswith("`") and tok.endswith("`"):
            r = par.add_run(tok[1:-1])
            r.font.name = MONO_FONT
            r.font.size = Pt(size - 1 if size else 9.5)
            r.font.color.rgb = FOREST
            r.bold = bold
            continue
        m = re.fullmatch(r"\[([^\]]+)\]\(([^)]+)\)", tok)
        if m:
            label, url = m.groups()
            label = label.strip("`")
            if not re.match(r"https?://", url):
                url = REPO_URL + url
            hyperlink(par, label, url)
            continue
        if tok.startswith("*") and tok.endswith("*") and len(tok) > 2:
            r = par.add_run(tok[1:-1])
            r.italic = True
        else:
            r = par.add_run(tok)
        r.bold = bold
        if color is not None:
            r.font.color.rgb = color
        if size:
            r.font.size = Pt(size)


# ---------------------------------------------------------------- document setup
def setup(doc):
    sec = doc.sections[0]
    sec.page_width, sec.page_height = Cm(21.0), Cm(29.7)  # A4: the team is in India
    for side in ("left_margin", "right_margin"):
        setattr(sec, side, Cm(2.2))
    sec.top_margin, sec.bottom_margin = Cm(2.2), Cm(2.0)

    st = doc.styles
    normal = st["Normal"]
    normal.font.name = BODY_FONT
    normal.font.size = Pt(10.5)
    normal.font.color.rgb = INK
    normal.element.rPr.rFonts.set(qn("w:eastAsia"), BODY_FONT)
    normal.paragraph_format.space_after = Pt(6)
    normal.paragraph_format.line_spacing = 1.2

    spec = {
        "Title": (30, FOREST, 0, 6),
        "Heading 1": (19, FOREST, 22, 8),
        "Heading 2": (14, GREEN, 16, 6),
        "Heading 3": (12, FOREST, 12, 4),
    }
    for name, (size, color, before, after) in spec.items():
        s = st[name]
        s.font.name = BODY_FONT
        s.font.size = Pt(size)
        s.font.bold = True
        s.font.color.rgb = color
        pf = s.paragraph_format
        pf.space_before, pf.space_after = Pt(before), Pt(after)
        pf.keep_with_next = True
        rpr = s.element.get_or_add_rPr()
        fonts = rpr.find(qn("w:rFonts"))
        if fonts is None:
            fonts = OxmlElement("w:rFonts")
            rpr.append(fonts)
        for a in ("w:ascii", "w:hAnsi", "w:cs", "w:eastAsia"):
            fonts.set(qn(a), BODY_FONT)
        for a in ("w:asciiTheme", "w:hAnsiTheme", "w:cstheme", "w:eastAsiaTheme"):
            if fonts.get(qn(a)) is not None:
                del fonts.attrib[qn(a)]
    for lst in ("List Bullet", "List Bullet 2", "List Bullet 3", "List Number", "List Number 2"):
        st[lst].font.name = BODY_FONT
        st[lst].font.size = Pt(10.5)
        st[lst].paragraph_format.space_after = Pt(3)


def footer(doc):
    for sec in doc.sections:
        f = sec.footer.paragraphs[0]
        f.text = ""
        r = f.add_run("GLIMPSE · PRD v1.0 · Confidential: internal team use")
        r.font.size = Pt(8)
        r.font.color.rgb = MUTED
        f.add_run("\t")
        add_page = f.add_run()
        fc = OxmlElement("w:fldChar"); fc.set(qn("w:fldCharType"), "begin"); add_page._r.append(fc)
        it = OxmlElement("w:instrText"); it.set(qn("xml:space"), "preserve"); it.text = "PAGE"; add_page._r.append(it)
        fc2 = OxmlElement("w:fldChar"); fc2.set(qn("w:fldCharType"), "end"); add_page._r.append(fc2)
        add_page.font.size = Pt(8)
        add_page.font.color.rgb = MUTED
        f.paragraph_format.tab_stops.add_tab_stop(Cm(16.6), alignment=2)  # right
        h = sec.header.paragraphs[0]
        h.text = ""
        h.add_run().add_picture(str(ASSETS / "wordmark-light.png"), height=Cm(0.45))
        h.alignment = WD_ALIGN_PARAGRAPH.RIGHT


def cover(doc, meta_rows, one_liner):
    doc.add_picture(str(ASSETS / "banner-light.png"), width=Cm(16.6))
    doc.paragraphs[-1].alignment = WD_ALIGN_PARAGRAPH.CENTER
    p = doc.add_paragraph()
    p.paragraph_format.space_before = Pt(36)
    r = p.add_run("PRODUCT REQUIREMENTS DOCUMENT")
    r.font.size, r.bold, r.font.color.rgb = Pt(11), True, GREEN
    r.font.name = MONO_FONT
    t = doc.add_paragraph(style="Title")
    t.add_run("Glimpse")
    s = doc.add_paragraph()
    inline(s, "A voice-first assistant for people who can't see the screen. It sees, writes and does, and never moves a rupee you didn't hear first.", color=MUTED, size=13)
    s.paragraph_format.space_after = Pt(28)

    tbl = doc.add_table(rows=0, cols=2)
    table_borders(tbl, "E7EAE2")
    cell_margins(tbl)
    for k, v in meta_rows:
        row = tbl.add_row().cells
        row[0].width, row[1].width = Cm(4.2), Cm(12.4)
        shade(row[0], TINT)
        inline(row[0].paragraphs[0], k.replace("**", ""), bold=True, color=FOREST, size=9.5)
        inline(row[1].paragraphs[0], v, size=9.5)
    q = doc.add_paragraph()
    q.paragraph_format.space_before = Pt(24)
    border(q, "left")
    q.paragraph_format.left_indent = Cm(0.4)
    inline(q, one_liner.lstrip("> ").strip(), color=FOREST, size=11.5)

    br = doc.add_paragraph().add_run()
    br.add_break(WD_BREAK.PAGE)
    h = doc.add_paragraph(style="Heading 1")
    h.add_run("Contents")
    for title in SECTIONS:
        p = doc.add_paragraph()
        p.paragraph_format.space_after = Pt(4)
        num, _, rest = title.partition(". ")
        r = p.add_run(f"{num:>2}  ")
        r.font.name, r.font.color.rgb, r.bold = MONO_FONT, GREEN, True
        inline(p, rest, color=INK)
    doc.add_paragraph().add_run().add_break(WD_BREAK.PAGE)


# ---------------------------------------------------------------- block parser
def new_list_num(doc, style_name):
    """Create a fresh numbering instance (restarting at 1) for a numbered-list style.
    Without this, Word continues one counter through every 'List Number' paragraph."""
    numbering = doc.part.numbering_part.element
    style_num_id = doc.styles[style_name].element.pPr.numPr.numId.val
    abstract_id = numbering.num_having_numId(style_num_id).abstractNumId.val
    num = numbering.add_num(abstract_id)
    for lvl in range(2):
        num.add_lvlOverride(ilvl=lvl).add_startOverride(1)
    return num.numId


def set_num(par, num_id, ilvl):
    numpr = par._p.get_or_add_pPr().get_or_add_numPr()
    numpr.get_or_add_numId().val = num_id
    numpr.get_or_add_ilvl().val = ilvl


def parse_table(lines):
    rows = []
    for ln in lines:
        cells = [c.strip() for c in ln.strip().strip("|").split("|")]
        if all(re.fullmatch(r":?-{3,}:?", c) for c in cells if c):
            continue
        rows.append(cells)
    return rows


def emit_table(doc, rows):
    ncols = max(len(r) for r in rows)
    tbl = doc.add_table(rows=0, cols=ncols)
    tbl.alignment = WD_TABLE_ALIGNMENT.CENTER
    table_borders(tbl)
    cell_margins(tbl)
    header_is_empty = all(not c for c in rows[0])
    for i, cells in enumerate(rows):
        if i == 0 and header_is_empty:
            continue
        row = tbl.add_row()
        for j in range(ncols):
            text = cells[j] if j < len(cells) else ""
            c = row.cells[j]
            p = c.paragraphs[0]
            p.paragraph_format.space_after = Pt(0)
            if i == 0:
                shade(c, HEADER_FILL)
                inline(p, text.replace("**", ""), bold=True, color=RGBColor(0xFF, 0xFF, 0xFF), size=9)
            else:
                if i % 2 == 0:
                    shade(c, "F6F7F3")
                inline(p, text, size=9)
        if i == 0:
            repeat_header(row)
    doc.add_paragraph().paragraph_format.space_after = Pt(2)


def build():
    md = SRC.read_text(encoding="utf-8").splitlines()
    doc = Document()
    setup(doc)

    # Front matter: title line, metadata table, one-liner quote → cover page.
    i = 0
    while not md[i].startswith("|"):
        i += 1
    tstart = i
    while md[i].startswith("|"):
        i += 1
    meta = [r for r in parse_table(md[tstart:i]) if any(r)]
    while not md[i].startswith(">"):
        i += 1
    SECTIONS[:] = [re.sub(r"^##\s+", "", l).replace("**", "") for l in md if re.match(r"^##\s+\d+\.", l)]
    cover(doc, [(r[0], r[1]) for r in meta], md[i])
    i += 1

    in_code, code = False, []
    list_nums = {}  # (style, level) -> numId of the numbered list currently running
    while i < len(md):
        ln = md[i]
        if ln.startswith(("#", "|", ">", "```")):
            list_nums.clear()  # headings, tables, quotes and code end a numbered list
        if ln.startswith("```"):
            if in_code:
                p = doc.add_paragraph()
                shade(p, "F3F4EE")
                border(p, "left", "C9CFC5", 12, 8)
                for k, cl in enumerate(code):
                    r = p.add_run(cl)
                    r.font.name, r.font.size = MONO_FONT, Pt(7.5)
                    if k < len(code) - 1:
                        r.add_break()
                code, in_code = [], False
            else:
                in_code = True
            i += 1
            continue
        if in_code:
            code.append(ln)
            i += 1
            continue
        if not ln.strip():
            i += 1
            continue
        if re.fullmatch(r"-{3,}", ln.strip()):
            i += 1
            continue
        m = re.match(r"^(#{1,4})\s+(.*)", ln)
        if m:
            level = len(m.group(1))
            text = m.group(2)
            if level == 1:
                i += 1
                continue  # document title already on the cover
            style = {2: "Heading 1", 3: "Heading 2", 4: "Heading 3"}[level]
            if level == 2:
                doc.add_paragraph().add_run().add_break(WD_BREAK.PAGE) if text.startswith(("1.", "8.", "15.")) else None
            p = doc.add_paragraph(style=style)
            inline(p, text.replace("**", ""))
            i += 1
            continue
        if ln.startswith("|"):
            j = i
            while j < len(md) and md[j].startswith("|"):
                j += 1
            emit_table(doc, parse_table(md[i:j]))
            i = j
            continue
        if ln.startswith(">"):
            p = doc.add_paragraph()
            border(p, "left")
            p.paragraph_format.left_indent = Cm(0.4)
            shade(p, "EEF3EF")
            inline(p, ln.lstrip("> ").strip(), color=FOREST)
            i += 1
            continue
        lm = re.match(r"^(\s*)([-*]|\d+\.)\s+(.*)", ln)
        if lm:
            indent, marker, text = len(lm.group(1)), lm.group(2), lm.group(3)
            level = 0 if indent < 2 else (1 if indent < 5 else 2)
            numbered = marker[0].isdigit()
            if numbered and level == 0:
                style = "List Number"
            elif numbered:
                style = "List Number 2"
            else:
                style = ["List Bullet", "List Bullet 2", "List Bullet 3"][level]
            p = doc.add_paragraph(style=style)
            if numbered:
                key = (style, level)
                if key not in list_nums:
                    list_nums[key] = new_list_num(doc, style)
                set_num(p, list_nums[key], 0)
            inline(p, text)
            i += 1
            continue
        # indented continuation inside a list item, or a plain paragraph
        if not ln.startswith("  "):
            list_nums.clear()  # a top-level paragraph ends any running numbered list
        p = doc.add_paragraph()
        if ln.startswith("  "):
            p.paragraph_format.left_indent = Cm(1.27)
        inline(p, ln.strip())
        i += 1

    footer(doc)
    doc.core_properties.title = "Glimpse: Product Requirements Document"
    doc.core_properties.subject = "PRD v1.0"
    doc.core_properties.author = "Glimpse team"
    doc.save(OUT)
    print(f"wrote {OUT.relative_to(ROOT)}")


if __name__ == "__main__":
    build()
