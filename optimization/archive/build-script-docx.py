#!/usr/bin/env python3
"""Rebuild Script-ThuyetTrinh.docx from Script-ThuyetTrinh.md, keeping the docx's own styles and page setup.

Run: uv run --no-project --with python-docx python3 optimization/archive/build-script-docx.py
Markdown subset: "# " title, "## " slide heading, a line in [brackets] = action (italic grey), "- " bullet,
"**Q?** answer" = question and answer; [placeholders] inside a sentence are greyed too.
The closing "Slide | Nội dung | Thời lượng" table is generated from the slide headings.
"""
import re
from pathlib import Path

from docx import Document
from docx.shared import RGBColor
from docx.enum.text import WD_ALIGN_PARAGRAPH

HERE = Path(__file__).resolve().parent
SRC, OUT = HERE / 'Script-ThuyetTrinh.md', HERE / 'Script-ThuyetTrinh.docx'
GREY = RGBColor(0x5A, 0x64, 0x70)

doc = Document(OUT)
body = doc.element.body
for el in list(body):
    if not el.tag.endswith('sectPr'):
        body.remove(el)


def runs(p, text, italic=False):
    # grey italic for [placeholders] inside normal text, plain otherwise
    for part in re.split(r'(\[[^\]]+\])', text):
        if not part:
            continue
        r = p.add_run(part)
        if italic or (part.startswith('[') and part.endswith(']')):
            r.italic, r.font.color.rgb = True, GREY


slides = []
for line in SRC.read_text(encoding='utf-8').splitlines():
    s = line.strip()
    if not s:
        continue
    if s.startswith('# '):
        p = doc.add_paragraph()
        p.alignment = WD_ALIGN_PARAGRAPH.CENTER
        p.add_run(s[2:]).bold = True
    elif s.startswith('## '):
        doc.add_paragraph(s[3:], style='Heading 2')
        if m := re.match(r'Slide (\d+)\. (.+)', s[3:]):
            slides.append([m.group(1), m.group(2), ''])
    elif s.startswith('[') and s.endswith(']'):
        if m := re.match(r'\[Thời lượng: (.+)\]', s):
            slides[-1][2] = m.group(1)
        runs(doc.add_paragraph(), s, italic=True)
    elif s.startswith('- '):
        runs(doc.add_paragraph(style='List Bullet'), s[2:])
    elif m := re.match(r'\*\*(.+?)\*\* (.+)', s):
        doc.add_paragraph().add_run(m.group(1)).bold = True
        runs(doc.add_paragraph(), m.group(2))
    else:
        runs(doc.add_paragraph(), s)

t = doc.add_table(rows=1, cols=3)
t.style = 'Table Grid'
for c, h in zip(t.rows[0].cells, ('Slide', 'Nội dung', 'Thời lượng')):
    c.text = h
for row in slides:
    for c, v in zip(t.add_row().cells, row):
        c.text = v
doc.save(OUT)
print(f'{OUT.name}: {len(slides)} slides')
