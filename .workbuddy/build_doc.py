# -*- coding: utf-8 -*-
import re, os, struct
from docx import Document
from docx.shared import Pt, Cm, RGBColor
from docx.enum.text import WD_ALIGN_PARAGRAPH
from docx.enum.table import WD_TABLE_ALIGNMENT
from docx.oxml.ns import qn
from docx.oxml import OxmlElement

DOC = r"C:\Users\13107\Desktop\实验3.docx"
BASE = r"E:\Intellij+datagrip\Intellij idea\Code\Aniamtion Website\.workbuddy"
IMGS = {
    "3-1": "shots/dia/01_architecture.png",
    "3-2": "shots/dia/05_deploy.png",
    "3-3": "shots/dia/04_transform.png",
    "3-4": "shots/dia/02_sc.png",
    "3-5": "shots/dia/03_er.png",
    "3-6": "shots/02_home.png",
    "3-7": "shots/03_catalog.png",
    "3-8": "shots/04_detail.png",
}
CONTENT_CM = 14.4

doc = Document(DOC)
tbl = doc.tables[1]
cell = tbl.rows[5].cells[0]
body = doc.element.body
before_count = len(list(body.iterchildren()))


def png_size(path):
    with open(path, "rb") as f:
        head = f.read(26)
    if head[:8] == b"\x89PNG\r\n\x1a\n":
        w, h = struct.unpack(">II", head[16:24])
        return w, h
    return 1000, 500


def set_run(run, size=12, bold=False, font="宋体"):
    run.font.size = Pt(size)
    run.font.bold = bold
    run.font.name = font
    rPr = run._element.get_or_add_rPr()
    rFonts = rPr.find(qn("w:rFonts"))
    if rFonts is None:
        rFonts = OxmlElement("w:rFonts")
        rPr.append(rFonts)
    rFonts.set(qn("w:eastAsia"), font)
    rFonts.set(qn("w:ascii"), font)
    rFonts.set(qn("w:hAnsi"), font)
    run.font.color.rgb = RGBColor(0, 0, 0)


def add_runs(p, text, size=12, font="宋体"):
    for i, seg in enumerate(re.split(r"\*\*(.+?)\*\*", text)):
        if not seg:
            continue
        r = p.add_run(seg)
        set_run(r, size=size, bold=(i % 2 == 1), font=font)


def para(text="", size=12, bold=False, font="宋体", align=None, indent=True,
         before=0, after=0, line=1.5):
    p = doc.add_paragraph()
    pf = p.paragraph_format
    pf.space_before = Pt(before)
    pf.space_after = Pt(after)
    pf.line_spacing = line
    if indent:
        pf.first_line_indent = Pt(size * 2)
    if align is not None:
        p.alignment = align
    if text:
        if bold:
            r = p.add_run(text)
            set_run(r, size=size, bold=True, font=font)
        else:
            add_runs(p, text, size=size, font=font)
    return p


def heading(text, level):
    if level == 1:
        para(text, size=15, bold=True, font="黑体", indent=False, before=18, after=8)
    else:
        para(text, size=12.5, bold=True, font="黑体", indent=False, before=10, after=4)


def caption(text):
    para(text, size=10.5, bold=True, font="宋体", align=WD_ALIGN_PARAGRAPH.CENTER,
         indent=False, before=8, after=4, line=1.2)


def add_picture(fig):
    path = os.path.join(BASE, IMGS[fig])
    w, h = png_size(path)
    ratio = h / w
    width_cm = CONTENT_CM - 0.2
    p = doc.add_paragraph()
    p.alignment = WD_ALIGN_PARAGRAPH.CENTER
    p.paragraph_format.space_before = Pt(6)
    p.paragraph_format.space_after = Pt(2)
    p.paragraph_format.first_line_indent = Pt(0)
    p.paragraph_format.line_spacing = 1.0
    p.add_run().add_picture(path, width=Cm(width_cm))


def split_row(line):
    return [c.strip() for c in line.strip().strip("|").split("|")]


def add_table(rows):
    header, _ = rows[0], rows[1:]
    ncol = max(len(r) for r in rows)
    t = doc.add_table(rows=len(rows), cols=ncol)
    try:
        t.style = "Table Grid"
    except Exception:
        pass
    t.alignment = WD_TABLE_ALIGNMENT.CENTER
    t.autofit = False

    lens = []
    for c in range(ncol):
        mx = 4
        for r in rows:
            if c < len(r):
                mx = max(mx, min(len(r[c]), 46))
        lens.append(mx)
    total = sum(lens)
    widths = [max(1.4, (CONTENT_CM - 0.3) * l / total) for l in lens]
    scale = (CONTENT_CM - 0.3) / sum(widths)
    widths = [w * scale for w in widths]

    for ri, r in enumerate(rows):
        for ci in range(ncol):
            txt = r[ci] if ci < len(r) else ""
            cellobj = t.cell(ri, ci)
            cellobj.width = Cm(widths[ci])
            p = cellobj.paragraphs[0]
            pf = p.paragraph_format
            pf.space_before = Pt(2)
            pf.space_after = Pt(2)
            pf.line_spacing = 1.15
            pf.first_line_indent = Pt(0)
            if ri == 0:
                p.alignment = WD_ALIGN_PARAGRAPH.CENTER
            add_runs(p, txt, size=10.5)
            if ri == 0:
                for run in p.runs:
                    run.font.bold = True
    trPr = t.rows[0]._tr.get_or_add_trPr()
    el = OxmlElement("w:tblHeader")
    el.set(qn("w:val"), "true")
    trPr.append(el)
    return t


lines = open(os.path.join(BASE, "report.md"), encoding="utf-8").read().split("\n")
i = 0
while i < len(lines):
    st = lines[i].strip()
    if not st:
        i += 1
        continue

    m = re.match(r"^\[FIG:([\d-]+)\]$", st)
    if m:
        add_picture(m.group(1))
        i += 1
        continue

    if st.startswith("|") and i + 1 < len(lines) and set(lines[i + 1].strip()) <= set("|-: "):
        rows = []
        while i < len(lines) and lines[i].strip().startswith("|"):
            if not set(lines[i].strip()) <= set("|-: "):
                rows.append(split_row(lines[i]))
            i += 1
        add_table(rows)
        sp = doc.add_paragraph()
        sp.paragraph_format.space_before = Pt(0)
        sp.paragraph_format.space_after = Pt(0)
        sp.paragraph_format.line_spacing = 0.7
        r = sp.add_run("")
        r.font.size = Pt(6)
        continue

    m1 = re.match(r"^\*\*([一二三四五六七八九十]+、[^*]+)\*\*$", st)
    if m1:
        heading(m1.group(1), 1)
        i += 1
        continue

    m2 = re.match(r"^\*\*(\d+\.\d+\s*[^*]+)\*\*$", st)
    if m2:
        heading(m2.group(1), 2)
        i += 1
        continue

    m3 = re.match(r"^\*\*((?:表|图)\s*3-\d+[^*]*)\*\*$", st)
    if m3:
        caption(m3.group(1))
        i += 1
        continue

    m4 = re.match(r"^\d+\.\s+", st)
    if m4:
        p = para(st, indent=False)
        p.paragraph_format.left_indent = Pt(24)
        p.paragraph_format.first_line_indent = Pt(-12)
        i += 1
        continue

    para(st)
    i += 1

# 移动新块到目标单元格
children = list(body.iterchildren())
new_elems = [ch for ch in children[before_count:] if ch.tag != qn("w:sectPr")]

for ch in list(cell._tc.iterchildren()):
    if ch.tag != qn("w:tcPr"):
        cell._tc.remove(ch)

for el in new_elems:
    cell._tc.append(el)

cell._tc.append(OxmlElement("w:p"))

doc.save(DOC)
print("saved; blocks moved =", len(new_elems))
