#!/usr/bin/env python3
"""Build the security presentation pack from its Markdown sources.

Sources (the only files anyone edits)          Outputs (generated, never edited by hand)
  BAO-CAO-TIEN-DO.md  progress report           out/BaoCao-TienDo-BaoMat.docx
  KICH-BAN.md         spoken script             out/KichBan-ThuyetTrinh-BaoMat.docx
  SLIDES.md           slide-by-slide outline    out/Slide-BaoMat.pptx (speaker notes = KICH-BAN "Lời nói" + "Thao tác")
  PLAYBOOK.md         running order, demo, Q&A  (stays Markdown)

Before rendering, the blocks between <!-- TIMING:START --> and <!-- TIMING:END --> in KICH-BAN.md and
PLAYBOOK.md are refilled from SLIDES.md, so slide numbers, titles and timings exist in one place only.

Run (from anywhere; needs python-docx, python-pptx, markdown-it-py):
  python3 security/presentation/build.py            build everything into out/
  python3 security/presentation/build.py --pdf      also convert every output with LibreOffice (render check)
  python3 security/presentation/build.py --strict   fail on any {{placeholder}} left or SEC id not in EVIDENCE.md
  python3 security/presentation/build.py --check    exit 1 if a TIMING block is out of date (writes nothing)
  python3 security/presentation/build.py outline    print the course outline paragraphs with their index,
                                                    so every "đoạn Pnn" citation in README.md can be checked
"""
import importlib.util
import re
import shlex
import shutil
import subprocess
import sys
import tempfile
from pathlib import Path

from docx import Document
from docx.enum.section import WD_ORIENT
from docx.enum.table import WD_TABLE_ALIGNMENT
from docx.enum.text import WD_ALIGN_PARAGRAPH, WD_BREAK, WD_COLOR_INDEX
from docx.oxml import OxmlElement
from docx.oxml.ns import qn
from docx.shared import Cm, Pt, RGBColor
from markdown_it import MarkdownIt
from pptx import Presentation
from pptx.dml.color import RGBColor as PRGB
from pptx.enum.shapes import MSO_SHAPE
from pptx.enum.text import MSO_ANCHOR, PP_ALIGN
from pptx.util import Emu, Inches
from pptx.util import Pt as PPt

HERE = Path(__file__).resolve().parent
REPO = HERE.parents[1]
OUT = HERE / 'out'
EVIDENCE = REPO / 'security' / 'EVIDENCE.md'
OUTLINE_DOCX = REPO / 'optimization' / 'study' / 'De_cuong_AI_Coding_UI_UX_Hieu_nang_Bao_mat_ban_mo_rong.docx'

PLACEHOLDER = re.compile(r'\{\{[^{}]*\}\}')
SEC_ID = re.compile(r'\bSEC-\d{2,3}\b')
WORDS_PER_MIN = 120  # README.md §Ngân sách thời gian: 2.342 từ / 19:30 in optimization/archive/presentation-script.md:19

# Look measured from the precedent files (README.md §Định dạng kế thừa).
REPORT_LOOK = dict(margins=(3.0, 2.0, 2.0, 2.0), line=1.3, h1_center=True, h_color=RGBColor(0, 0, 0))
SCRIPT_LOOK = dict(margins=(2.5, 2.0, 2.0, 2.0), line=1.25, h1_center=False, h_color=RGBColor(0x1E, 0x46, 0xD1))
ACCENT = PRGB(0x1E, 0x46, 0xD1)
INK = PRGB(0x1B, 0x1F, 0x24)
MUTED = PRGB(0x5F, 0x66, 0x70)
TODO_FILL = PRGB(0xFF, 0xF1, 0xB8)
TODO_INK = PRGB(0x9A, 0x4A, 0x00)



# ---------------------------------------------------------------- evidence data and [[macros]]

STATUSES = ['VERIFIED', 'IMPLEMENTED', 'PARTIAL', 'KNOWN LIMIT', 'PLANNED']
COMPONENTS = {'A': 'Ứng dụng Android', 'S': 'Server', 'C': 'Thẻ + xác thực thẻ', 'D': 'Desktop / kiosk'}
GROUPS = ['AUTH', 'STORAGE', 'CRYPTO', 'NETWORK', 'PLATFORM', 'CODE', 'RESILIENCE', 'PRIVACY']
TEST_RUNS = REPO / 'security' / 'evidence' / 'test-runs'
# audit: main @ 6da6f4d (EVIDENCE.md §Test runs); merge: after the hardening branch was merged (test-runs/after-merge/README.md)
RUNS = {'audit': TEST_RUNS, 'merge': TEST_RUNS / 'after-merge'}
RUN_VI = {'audit': 'kiểm tra (6da6f4d)', 'merge': 'sau khi gộp'}
COCHE_TSV = HERE / 'co-che.tsv'
DETAIL_TSV = HERE / 'co-che-chi-tiet.tsv'
MACRO = re.compile(r'\[\[([A-Z]+)((?: [^\[\]]*)?)\]\]')
STATUS_VI = {'VERIFIED': 'Đã kiểm chứng', 'IMPLEMENTED': 'Đã cài đặt, chưa có kiểm thử', 'PARTIAL': 'Làm một phần',
             'KNOWN LIMIT': 'Có hạn chế đã ghi nhận', 'PLANNED': 'Chưa làm (có kế hoạch)'}
_DATA = {}


def load_data():
    """Everything numeric in the pack comes from here: EVIDENCE.md, co-che.tsv, security/evidence/test-runs/*.txt."""
    if _DATA:
        return _DATA
    text = EVIDENCE.read_text(encoding='utf-8')
    rows = {}
    for sid, body in re.findall(r'\n### (SEC-\d+)\n(.*?)(?=\n### SEC-|\n## )', text, re.S):
        st = re.search(r'status \*\*([A-Z ]+)\*\*', body).group(1)
        tests = re.search(r'\*\*Tests \(green in (?:this audit|the addendum run|addendum \d+)\):\*\* (.*)', body).group(1)
        code = re.search(r'\*\*Code:\*\* (.*)', body)
        refs = re.findall(r'`([^`]+)`', code.group(1)) if code else []
        rows[sid] = {'id': sid, 'status': st, 'tests': 0 if tests.strip().startswith('none') else tests.count('#'),
                     # audit: SEC-01..83, checked at main @ 6da6f4d; merge: addendum rows added by the merged hardening branch;
                     # deploy: rows of addendum 2 and later (SEC-100 on), checked by hand or in the run of their own addendum
                     'batch': 'deploy' if re.search(r'green in addendum \d', body) else 'merge' if 'green in the addendum run' in body else 'audit',
                     'test_names': re.findall(r'`([A-Za-z0-9_]+#[^`]+)`', tests),
                     'code_refs': [r.rsplit('/', 1)[-1] for r in refs],
                     'fn_en': re.search(r'\n\*\*(.+?)\*\*: status', '\n' + body).group(1)}
    vi = {}
    for line in COCHE_TSV.read_text(encoding='utf-8').splitlines():
        if not line.strip() or line.startswith('#'):
            continue
        sid, name, comp, group = line.split('\t')
        if comp not in COMPONENTS or group not in GROUPS:
            raise SystemExit(f'co-che.tsv: bad component/group on {sid}')
        vi[sid] = (name, comp, group)
    if set(vi) != set(rows):
        raise SystemExit(f'co-che.tsv does not match EVIDENCE.md: only in tsv {sorted(set(vi) - set(rows))}, only in EVIDENCE {sorted(set(rows) - set(vi))}')
    for sid, (name, comp, group) in vi.items():
        rows[sid].update(name=name, comp=comp, group=group)
    detail = {}
    for line in DETAIL_TSV.read_text(encoding='utf-8').splitlines():
        if not line.strip() or line.startswith('#'):
            continue
        sid, how, why = line.split('\t')
        detail[sid] = (how, why)
    if set(detail) != set(rows):
        raise SystemExit(f'co-che-chi-tiet.tsv does not match EVIDENCE.md: {sorted(set(detail) ^ set(rows))}')
    for sid, (how, why) in detail.items():
        rows[sid].update(how=how, why=why)
    runs = {}
    for run, folder in RUNS.items():
        for mod in ('card', 'server', 'desktop', 'android'):
            head = re.search(r'total (\d+)\s+pass (\d+)\s+fail (\d+)\s+error (\d+)\s+skip (\d+)', (folder / f'{mod}.txt').read_text(encoding='utf-8'))
            runs.setdefault(run, {})[mod] = dict(zip(('total', 'pass', 'fail', 'error', 'skip'), map(int, head.groups())))
    _DATA.update(rows=rows, runs=runs, order=sorted(rows, key=lambda s: int(s[4:])))
    return _DATA


def pick(rows, f):
    out = []
    for r in rows.values():
        if all(not v or r.get(k) == v for k, v in f.items()):
            out.append(r)
    return sorted(out, key=lambda r: int(r['id'][4:]))


def pt_count(sec):
    """Rows of the data inventory in security/phan-tich-du-lieu-ma-hoa.md §1.x (sec=1.1 ... 1.4, or all)."""
    text = (REPO / 'security' / 'phan-tich-du-lieu-ma-hoa.md').read_text(encoding='utf-8')
    counts = {}
    for num, block in re.findall(r'\n### (1\.\d)\. .*?\n(.*?)(?=\n### |\n## )', text, re.S):
        counts[num] = len(re.findall(r'^\| \d+ \|', block, re.M))
    if sec == 'all':
        return sum(counts.values())
    return counts[sec]


def md_cell(s):
    return str(s).replace('|', '/')


def macro_table(kind, f):
    d = load_data()
    rows = d['rows']
    if kind == 'status':
        out = ['| Trạng thái | Nghĩa | Số cơ chế |', '|---|---|---|']
        out += [f"| {s} | {STATUS_VI[s]} | {len(pick(rows, {'status': s}))} |" for s in STATUSES]
        out.append(f"| **Tổng** | | **{len(rows)}** |")
    elif kind == 'matrix':
        out = ['| Nhóm MASVS | ' + ' | '.join(STATUSES) + ' | Tổng |', '|---|' + '---|' * (len(STATUSES) + 1)]
        for g in GROUPS:
            cells = [str(len(pick(rows, {'group': g, 'status': s}))) for s in STATUSES]
            out.append(f'| {g} | ' + ' | '.join(cells) + f" | {len(pick(rows, {'group': g}))} |")
        out.append('| **Tổng** | ' + ' | '.join(f"**{len(pick(rows, {'status': s}))}**" for s in STATUSES) + f' | **{len(rows)}** |')
    elif kind == 'comp':
        out = ['| Thành phần | ' + ' | '.join(STATUSES) + ' | Tổng |', '|---|' + '---|' * (len(STATUSES) + 1)]
        for c, label in COMPONENTS.items():
            cells = [str(len(pick(rows, {'comp': c, 'status': s}))) for s in STATUSES]
            out.append(f'| {label} | ' + ' | '.join(cells) + f" | {len(pick(rows, {'comp': c}))} |")
    elif kind == 'tests':
        out = ['| Lần chạy | Bộ kiểm thử | Lệnh | Số ca | Đạt | Bỏ qua | Lỗi | Log |', '|---|---|---|---|---|---|---|---|']
        cmd = {'card': ':card:test', 'server': ':server:test', 'desktop': ':desktop:test', 'android': 'android: testDebugUnitTest'}
        runs = [f['run']] if f.get('run') else list(d['runs'])
        for run in runs:
            log = 'test-runs/' if run == 'audit' else 'test-runs/after-merge/'
            for mod, r in d['runs'][run].items():
                out.append(f"| {RUN_VI[run]} | {mod} | `{cmd[mod]}` | {r['total']} | {r['pass']} | {r['skip']} | {r['fail'] + r['error']} | `{log}{mod}.txt` |")
    elif kind == 'feat':
        sel = pick(rows, f)
        out = ['| Mã | Cơ chế | Cách hoạt động | Vì sao chọn | Trạng thái | Bằng chứng |', '|---|---|---|---|---|---|']
        for r in sel:
            ev = r['test_names'][:2]
            more = f" (+{len(r['test_names']) - 2})" if len(r['test_names']) > 2 else ''
            proof = '; '.join(ev) + more if ev else 'đọc mã: ' + (r['code_refs'][0] if r['code_refs'] else 'EVIDENCE.md')
            out.append(f"| {r['id']} | {md_cell(r['name'])} | {md_cell(r['how'])} | {md_cell(r['why'])} | {r['status']} | {md_cell(proof)} |")
    elif kind == 'secs':
        sel = pick(rows, f)
        out = ['| Mã | Cơ chế | Nhóm MASVS | Trạng thái | Ca kiểm thử |', '|---|---|---|---|---|']
        out += [f"| {r['id']} | {md_cell(r['name'])} | {r['group']} | {r['status']} | {r['tests']} |" for r in sel]
    else:
        raise SystemExit(f'unknown TABLE kind: {kind}')
    return '\n'.join(out)


def expand_macros(text, name):
    d = load_data()

    def one(m):
        op, args = m.group(1), m.group(2).strip()
        toks = shlex.split(args) if args else []
        f = dict(t.split('=', 1) for t in toks if '=' in t)
        pos = [t for t in toks if '=' not in t]
        if op == 'N':
            return str(len(pick(d['rows'], f)))
        if op == 'T':
            return str(d['runs'][f.get('run', 'audit')][f['module']][f['field']])
        if op == 'ST':
            return d['rows'][pos[0]]['status']
        if op == 'NAME':
            return d['rows'][pos[0]]['name']
        if op == 'PT':
            return str(pt_count(f['sec']))
        if op == 'TABLE':
            return macro_table(pos[0], f)
        raise SystemExit(f'{name}: unknown macro [[{op}{m.group(2)}]]')

    return MACRO.sub(one, text)


def read_src(path):
    return expand_macros(path.read_text(encoding='utf-8'), path.name)


# ---------------------------------------------------------------- SLIDES.md model

SLIDE_HEAD = re.compile(r'^## (D?\d+)\. (.+?) · (\d+):(\d{2})\s*$')
SCRIPT_HEAD = re.compile(r'^## Slide (D?\d+)\. (.+?) \((\d+:\d{2})–(\d+:\d{2})\)\s*$')


class Slide:
    def __init__(self, sid, title, secs):
        self.sid, self.title, self.secs = sid, title, secs
        self.part = ''
        self.layout = 'noi-dung'
        self.source = ''
        self.blocks = []  # ('bullets', [(level, text)]) | ('table', rows) | ('image', alt, path) | ('text', str)

    @property
    def backup(self):
        return self.sid.startswith('D')


def mmss(secs):
    return f'{secs // 60}:{secs % 60:02d}'


def parse_slides(path):
    slides, cur = [], None
    for raw in read_src(path).split('\n'):
        line = raw.rstrip()
        m = SLIDE_HEAD.match(line)
        if m:
            cur = Slide(m.group(1), m.group(2).strip(), int(m.group(3)) * 60 + int(m.group(4)))
            slides.append(cur)
            continue
        if line.startswith('## '):
            raise SystemExit(f'SLIDES.md: heading does not match "## N. Tiêu đề · m:ss": {line}')
        if cur is None or not line.strip() or line.lstrip().startswith('<!--'):
            continue
        s = line.strip()
        if s.startswith('Phần:'):
            cur.part = s[5:].strip()
        elif s.startswith('Bố cục:'):
            cur.layout = s[7:].strip()
        elif s.startswith('Nguồn:'):
            cur.source = s
        elif s.startswith('|'):
            cells = [c.strip() for c in s.strip('|').split('|')]
            if all(re.fullmatch(r':?-{3,}:?', c) for c in cells):
                continue
            if cur.blocks and cur.blocks[-1][0] == 'table':
                cur.blocks[-1][1].append(cells)
            else:
                cur.blocks.append(('table', [cells]))
        elif re.match(r'^\s*[-*] ', line):
            level = (len(line) - len(line.lstrip())) // 2
            text = re.sub(r'^\s*[-*] ', '', line)
            if cur.blocks and cur.blocks[-1][0] == 'bullets':
                cur.blocks[-1][1].append((level, text))
            else:
                cur.blocks.append(('bullets', [(level, text)]))
        elif m := re.match(r'^!\[(.*?)\]\((.+?)\)$', s):
            cur.blocks.append(('image', m.group(1), m.group(2)))
        else:
            cur.blocks.append(('text', s))
    if not slides:
        raise SystemExit('SLIDES.md: no slides found')
    missing = [s.sid for s in slides if not s.source]
    if missing:
        raise SystemExit('SLIDES.md: slide(s) without a "Nguồn:" line: ' + ', '.join(missing))
    return slides


def parse_script_notes(path):
    """KICH-BAN.md: map slide id -> (title, start, end, notes text)."""
    sections, cur, buf = {}, None, []

    def flush():
        if cur:
            body = '\n'.join(buf)
            keep = []
            for label in ('Lời nói.', 'Thao tác.'):
                m = re.search(r'\*\*' + re.escape(label) + r'\*\*\s*(.+?)(?=\n\s*\n|\n\*\*|\Z)', body, re.S)
                if m:
                    keep.append(f'{label} {m.group(1).strip()}')
            sections[cur[0]] = (cur[1], cur[2], cur[3], '\n\n'.join(keep))

    for line in read_src(path).split('\n'):
        m = SCRIPT_HEAD.match(line.rstrip())
        if m:
            flush()
            cur, buf = (m.group(1), m.group(2).strip(), m.group(3), m.group(4)), []
        elif line.startswith('## '):
            flush()
            cur, buf = None, []
        elif cur:
            buf.append(line)
    flush()
    return sections


def check_script_matches(slides, notes):
    errors, t = [], 0
    for s in slides:
        if s.backup:
            continue
        start, end = mmss(t), mmss(t + s.secs)
        t += s.secs
        n = notes.get(s.sid)
        if not n:
            errors.append(f'KICH-BAN.md: no "## Slide {s.sid}. {s.title} ({start}–{end})" section')
            continue
        if (n[0], n[1], n[2]) != (s.title, start, end):
            errors.append(f'KICH-BAN.md slide {s.sid}: heading says "{n[0]} ({n[1]}–{n[2]})", '
                          f'SLIDES.md says "{s.title} ({start}–{end})"')
        spoken = re.search(r'Lời nói\. (.+?)(?:\n\nThao tác\.|\Z)', n[3], re.S)
        if spoken and '{{' not in spoken.group(1):
            words = len(spoken.group(1).split())
            budget = s.secs * WORDS_PER_MIN / 60
            if words > budget * 1.15:
                print(f'  warn: slide {s.sid} "Lời nói" has {words} words for {s.secs}s (~{budget:.0f} at {WORDS_PER_MIN}/min)')
    return errors


def timing_block(slides):
    rows, t, parts = [], 0, []
    for s in slides:
        if s.backup:
            continue
        rows.append(f'| {s.sid} | {s.part} | {s.title} | {s.secs} giây | {mmss(t)}–{mmss(t + s.secs)} |')
        t += s.secs
    backup = [s for s in slides if s.backup]
    lines = ['<!-- generated by build.py from SLIDES.md; edit SLIDES.md, not this table -->', '',
             '| Slide | Phần | Tiêu đề | Thời lượng | Mốc |', '|---|---|---|---|---|', *rows,
             f'| **{len(rows)}** | | **Tổng phần chính** | **{mmss(t)}** | |']
    if backup:
        lines += ['', 'Slide dự phòng (không tính giờ): ' + ', '.join(f'{s.sid} {s.title}' for s in backup) + '.']
    return '\n'.join(lines), t


def sync_timing(path, block, check):
    text = path.read_text(encoding='utf-8')
    a, b = '<!-- TIMING:START -->', '<!-- TIMING:END -->'
    if a not in text or b not in text:
        raise SystemExit(f'{path.name}: missing {a} … {b} block')
    new = text[:text.index(a) + len(a)] + '\n' + block + '\n' + text[text.index(b):]
    if new != text:
        if check:
            return path.name
        path.write_text(new, encoding='utf-8')
        print(f'  synced timing block: {path.name}')
    return None


# ---------------------------------------------------------------- Markdown -> docx

def set_cell_shading(cell, hex_fill):
    tc_pr = cell._tc.get_or_add_tcPr()
    shd = OxmlElement('w:shd')
    shd.set(qn('w:val'), 'clear')
    shd.set(qn('w:color'), 'auto')
    shd.set(qn('w:fill'), hex_fill)
    tc_pr.append(shd)


def add_field(paragraph, instr, placeholder=''):
    run = paragraph.add_run()
    for kind, text in (('begin', None), (None, instr), ('separate', None), (None, None), ('end', None)):
        if kind:
            el = OxmlElement('w:fldChar')
            el.set(qn('w:fldCharType'), kind)
            run._r.append(el)
        elif text:
            el = OxmlElement('w:instrText')
            el.set(qn('xml:space'), 'preserve')
            el.text = f' {text} '
            run._r.append(el)
        elif placeholder:
            t = OxmlElement('w:t')
            t.text = placeholder
            run._r.append(t)


def style_document(doc, look, title):
    sec = doc.sections[0]
    sec.orientation = WD_ORIENT.PORTRAIT
    sec.page_width, sec.page_height = Cm(21.0), Cm(29.7)
    sec.left_margin, sec.right_margin, sec.top_margin, sec.bottom_margin = (Cm(x) for x in look['margins'])
    st = doc.styles
    normal = st['Normal']
    normal.font.name, normal.font.size = 'Times New Roman', Pt(13)
    normal.element.rPr.rFonts.set(qn('w:eastAsia'), 'Times New Roman')
    normal.paragraph_format.space_after = Pt(6)
    normal.paragraph_format.line_spacing = look['line']
    for name, size, after in (('Heading 1', 16, 18 if look['h1_center'] else 4), ('Heading 2', 14, 4), ('Heading 3', 13, 4)):
        h = st[name]
        h.font.name, h.font.size, h.font.bold, h.font.color.rgb = 'Times New Roman', Pt(size), True, look['h_color']
        h.element.rPr.rFonts.set(qn('w:eastAsia'), 'Times New Roman')
        h.paragraph_format.space_after = Pt(after)
        h.paragraph_format.space_before = Pt(12)
    if look['h1_center']:
        st['Heading 1'].paragraph_format.alignment = WD_ALIGN_PARAGRAPH.CENTER
    ttl = st['Title']
    ttl.font.name, ttl.font.size, ttl.font.bold, ttl.font.color.rgb = 'Times New Roman', Pt(18), True, RGBColor(0, 0, 0)
    ttl.paragraph_format.alignment = WD_ALIGN_PARAGRAPH.CENTER
    if 'Ma nguon' not in [s.name for s in st]:
        code = st.add_style('Ma nguon', 1)
        code.base_style = normal
        code.font.name, code.font.size = 'Consolas', Pt(10)
        code.paragraph_format.line_spacing, code.paragraph_format.space_after = 1.0, Pt(0)
    doc.core_properties.title = title
    doc.core_properties.language = 'vi-VN'
    footer = sec.footer.paragraphs[0]
    footer.alignment = WD_ALIGN_PARAGRAPH.CENTER
    add_field(footer, 'PAGE', '1')


def add_inline(par, children, bold=False, italic=False, size=None):
    state = {'b': bold, 'i': italic, 'code': False, 'href': None}
    for tok in children or []:
        t = tok.type
        if t in ('strong_open', 'strong_close'):
            state['b'] = t == 'strong_open' or bold
        elif t in ('em_open', 'em_close'):
            state['i'] = t == 'em_open' or italic
        elif t == 'link_open':
            state['href'] = tok.attrs.get('href')
        elif t == 'link_close':
            href = state['href']
            state['href'] = None
            if href and not href.startswith('#') and href not in par.text:
                r = par.add_run(f' ({href})')
                r.font.size = Pt(10)
        elif t in ('softbreak',):
            par.add_run(' ')
        elif t == 'hardbreak':
            par.add_run().add_break()
        elif t == 'image':
            img = (HERE / tok.attrs.get('src', '')).resolve()
            if img.is_file():
                par.alignment = WD_ALIGN_PARAGRAPH.CENTER
                par.add_run().add_picture(str(img), width=Cm(15.5))
                par.add_run().add_break()
                cap = par.add_run(tok.content)
                cap.italic, cap.font.size = True, Pt(11)
            else:
                par.add_run(f'[Hình chưa có: {tok.content}]')
        elif t in ('text', 'code_inline', 'html_inline'):
            text = tok.content
            if t == 'html_inline' and text.startswith('<!--'):
                continue
            for piece in re.split(r'(\{\{[^{}]*\}\})', text):
                if not piece:
                    continue
                r = par.add_run(piece)
                r.bold, r.italic = state['b'] or None, state['i'] or None
                if size:
                    r.font.size = size
                if t == 'code_inline':
                    r.font.name = 'Consolas'
                    r.font.size = Pt(11)
                if PLACEHOLDER.fullmatch(piece):
                    r.font.highlight_color = WD_COLOR_INDEX.YELLOW


def md_to_docx(src, dst, look, toc=False):
    md = read_src(src)
    tokens = MarkdownIt('commonmark', {'html': True}).enable('table').parse(md)
    doc = Document()
    title = re.search(r'^# (.+)$', md, re.M).group(1)
    style_document(doc, look, title)
    # python-docx's default template ships with one empty paragraph; drop it.
    body = doc.element.body
    for p in list(body.iterchildren(qn('w:p'))):
        body.remove(p)

    toc_items = [(int(tokens[k].tag[1]), tokens[k + 1].content) for k in range(len(tokens) - 1)
                 if tokens[k].type == 'heading_open' and tokens[k].tag in ('h2', 'h3') and tokens[k + 1].content != 'MỤC LỤC']
    lists = []          # stack of 'bullet' | 'ordered'
    in_quote = False
    i = 0
    while i < len(tokens):
        tok = tokens[i]
        t = tok.type
        if t == 'heading_open':
            level = int(tok.tag[1])
            inline = tokens[i + 1]
            if level == 1:
                p = doc.add_paragraph(style='Title')
            else:
                p = doc.add_paragraph(style=f'Heading {min(level - 1, 3)}')
            add_inline(p, inline.children)
            i += 3
            continue
        if t == 'bullet_list_open':
            lists.append('bullet')
        elif t == 'ordered_list_open':
            lists.append('ordered')
        elif t in ('bullet_list_close', 'ordered_list_close'):
            lists.pop()
        elif t == 'blockquote_open':
            in_quote = True
        elif t == 'blockquote_close':
            in_quote = False
        elif t == 'paragraph_open':
            inline = tokens[i + 1]
            if lists:
                base = 'List Bullet' if lists[-1] == 'bullet' else 'List Number'
                style = base if len(lists) == 1 else f'{base} 2'
                p = doc.add_paragraph(style=style)
            else:
                p = doc.add_paragraph()
            if in_quote:
                p.paragraph_format.left_indent = Cm(1)
            add_inline(p, inline.children, italic=in_quote)
            i += 3
            continue
        elif t in ('fence', 'code_block'):
            for line in tok.content.rstrip('\n').split('\n'):
                doc.add_paragraph(line, style='Ma nguon')
        elif t == 'hr':
            pass
        elif t == 'html_block':
            c = tok.content.strip()
            if c == '<!-- PAGEBREAK -->':
                doc.add_paragraph().add_run().add_break(WD_BREAK.PAGE)
            elif c == '<!-- TOC -->' and toc:
                doc.add_paragraph('MỤC LỤC', style='Heading 1')
                for lvl, title_text in toc_items:
                    tp = doc.add_paragraph(title_text)
                    tp.paragraph_format.left_indent = Cm(0.8 * (lvl - 2))
                    tp.paragraph_format.space_after = Pt(2)
                    if lvl == 2:
                        tp.runs[0].bold = True
        elif t == 'table_open':
            rows, j = [], i + 1
            while tokens[j].type != 'table_close':
                if tokens[j].type == 'tr_open':
                    rows.append([])
                elif tokens[j].type == 'inline':
                    rows[-1].append(tokens[j].children)
                j += 1
            ncols = max(len(r) for r in rows)
            table = doc.add_table(rows=len(rows), cols=ncols)
            table.style = 'Table Grid'
            table.alignment = WD_TABLE_ALIGNMENT.CENTER
            table.autofit = False
            cells_text = [[''.join(ch.content for ch in row[c]) if c < len(row) else '' for c in range(ncols)] for row in rows]
            weights = []
            for c in range(ncols):
                col = [t[c] for t in cells_text]
                avg = sum(len(x) for x in col) / len(col)
                longest = max(len(x) for x in col)
                word = max((len(w) for x in col for w in x.split()), default=4)
                weights.append(min(max(0.6 * avg + 0.4 * min(longest, 60), min(word, 14) * 1.3 + 2, 6), 55))
            usable_cm = 16.0 if look is REPORT_LOOK else 16.5
            char_cm = 0.155 if ncols >= 6 else 0.2
            floor = [min(max((len(w) for r_ in cells_text for w in r_[c].split()), default=4), 11) * char_cm + 0.35 for c in range(ncols)]
            spare = max(usable_cm - sum(floor), 0.0)
            widths = [Cm(floor[c] + spare * weights[c] / sum(weights)) for c in range(ncols)]
            for c, w in enumerate(widths):
                table.columns[c].width = w
            for r, row in enumerate(rows):
                for c in range(ncols):
                    cell = table.cell(r, c)
                    cell.width = widths[c]
                    cell.paragraphs[0].paragraph_format.space_after = Pt(0)
                    cell.paragraphs[0].paragraph_format.line_spacing = 1.1
                    add_inline(cell.paragraphs[0], row[c] if c < len(row) else [], bold=(r == 0), size=Pt(8.5 if ncols >= 6 else 11))
                    if r == 0:
                        set_cell_shading(cell, 'DCE3F5')
            doc.add_paragraph()
            i = j + 1
            continue
        i += 1
    dst.parent.mkdir(parents=True, exist_ok=True)
    doc.save(dst)


# ---------------------------------------------------------------- SLIDES.md -> pptx

def set_bullet(paragraph, level, char):
    p_pr = paragraph._p.get_or_add_pPr()
    indent = Emu(Inches(0.3 + 0.35 * level))
    p_pr.set('marL', str(int(indent)))
    p_pr.set('indent', str(-int(Inches(0.25))))
    for tag in ('a:buNone', 'a:buChar', 'a:buAutoNum'):
        for el in p_pr.findall(qn(tag)):
            p_pr.remove(el)
    bu = OxmlElement('a:buChar')
    bu.set('char', char)
    p_pr.append(bu)


def add_runs(paragraph, text, size, color=INK, bold=False):
    """Light inline Markdown: **bold**, `code`, {{placeholder}} (highlighted)."""
    for piece in re.split(r'(\*\*[^*]+\*\*|`[^`]+`|\{\{[^{}]*\}\})', text):
        if not piece:
            continue
        r = paragraph.add_run()
        f = r.font
        f.size, f.color.rgb, f.bold, f.name = PPt(size), color, bold, 'Arial'
        if piece.startswith('**') and piece.endswith('**'):
            r.text, f.bold = piece[2:-2], True
        elif piece.startswith('`') and piece.endswith('`'):
            r.text, f.name = piece[1:-1], 'Consolas'
        elif PLACEHOLDER.fullmatch(piece):
            r.text, f.color.rgb, f.italic = piece, TODO_INK, True
        else:
            r.text = piece


def textbox(slide, x, y, w, h, anchor=MSO_ANCHOR.TOP):
    tb = slide.shapes.add_textbox(x, y, w, h)
    tf = tb.text_frame
    tf.word_wrap = True
    tf.vertical_anchor = anchor
    tf.margin_left = tf.margin_right = Inches(0.05)
    return tf


def est_lines(text, size_pt, width_in):
    """Greedy word-wrap estimate: Arial averages about 0.52 em per character."""
    lines, cur = 1, 0.0
    for raw in re.sub(r'\*\*', '', text).split(' '):
        # monospace (code) words are wider than Arial: 0.62 em against 0.57
        per_char = size_pt * (0.62 if '`' in raw else 0.57) / 72
        word = raw.replace('`', '')
        w = len(word) * per_char
        if w > width_in:           # a word longer than the cell breaks across lines
            lines += int(w // width_in) + (1 if cur else 0)
            cur = w % width_in
            continue
        space = size_pt * 0.57 / 72 if cur else 0.0
        if cur + space + w > width_in and cur:
            lines += 1
            cur = w
        else:
            cur += space + w
    return lines


def col_widths(rows, total_in):
    ncols = max(len(r) for r in rows)
    weights = []
    for c in range(ncols):
        longest = max(len(re.sub(r'\*\*|`', '', r[c])) if c < len(r) else 0 for r in rows)
        avg = sum(len(r[c]) if c < len(r) else 0 for r in rows) / len(rows)
        longest_word = max((len(w) for r in rows if c < len(r) for w in re.sub(r'\*\*|`', '', r[c]).split()), default=4)
        weights.append(min(max(0.6 * avg + 0.4 * min(longest, 60), min(longest_word, 16) * 1.6 + 2, 6), 55))
    s = sum(weights)
    return [total_in * w / s for w in weights]


def est_row_heights(rows, total_in, size_pt):
    widths = col_widths(rows, total_in)
    out = []
    for row in rows:
        lines = max(est_lines(row[c] if c < len(row) else '', size_pt, widths[c] - 0.16) for c in range(len(widths)))
        out.append(lines * size_pt * 1.25 / 72 + 0.14)   # 0.06 in cell margins plus slack
    return out


def est_table_h(rows, total_in, size_pt):
    return sum(est_row_heights(rows, total_in, size_pt))


def est_text_h(items, size_pt, width_in):
    return sum(est_lines(t, size_pt, width_in - 0.5) * size_pt * 1.22 / 72 + 6 / 72 for t in items) + 0.12


def render_slide(prs, s, number, total_main):
    W, H = prs.slide_width, prs.slide_height
    slide = prs.slides.add_slide(prs.slide_layouts[6])
    bar = slide.shapes.add_shape(MSO_SHAPE.RECTANGLE, 0, 0, Inches(0.18), H)
    bar.fill.solid()
    bar.fill.fore_color.rgb = ACCENT
    bar.line.fill.background()

    if s.layout == 'bia':
        tf = textbox(slide, Inches(1.0), Inches(2.0), W - Inches(2.0), Inches(2.2), MSO_ANCHOR.BOTTOM)
        add_runs(tf.paragraphs[0], s.title, 40, INK, True)
        first = True
        for kind, *rest in s.blocks:
            items = rest[0] if kind == 'bullets' else [(0, rest[0])] if kind == 'text' else []
            for _, text in items:
                p = tf.add_paragraph()
                p.space_before = PPt(10 if first else 4)
                add_runs(p, text, 20, MUTED)
                first = False
    else:
        if s.part:
            tf = textbox(slide, Inches(0.6), Inches(0.25), Inches(8), Inches(0.35))
            add_runs(tf.paragraphs[0], s.part.upper(), 11, ACCENT, True)
        title_size = 30 if len(s.title) <= 48 else 26 if len(s.title) <= 62 else 22
        tf = textbox(slide, Inches(0.6), Inches(0.55), W - Inches(1.2), Inches(0.9), MSO_ANCHOR.MIDDLE)
        add_runs(tf.paragraphs[0], s.title, title_size, INK, True)

        top, left = 1.55, Inches(0.6)
        width_in = (W - Inches(1.2)) / 914400
        width = Inches(width_in)
        avail = (H - Inches(1.0)) / 914400 - top
        gap = 0.12
        text_sizes, table_sizes = [22, 20, 18, 16, 14], [16, 14, 13, 12, 11, 10, 9]
        has_img = any(b[0] == 'image' for b in s.blocks)
        min_img = 3.2 if has_img else 0.0
        plan = None
        for ts in text_sizes:
            for bs in table_sizes:
                total = 0.0
                for b in s.blocks:
                    if b[0] == 'bullets':
                        total += est_text_h([t for _, t in b[1]], ts, width_in) + gap
                    elif b[0] == 'text':
                        total += est_text_h([b[1]], ts, width_in) + gap
                    elif b[0] == 'table':
                        total += est_table_h(b[1], width_in, bs) + gap
                if total + min_img <= avail:
                    plan = (ts, bs, total)
                    break
            if plan:
                break
        if plan is None:
            plan = (text_sizes[-1], table_sizes[-1], 0.0)
            print(f'  warn: slide {s.sid} content may not fit even at the smallest sizes')
        ts, bs, used = plan
        y = top
        for block in s.blocks:
            kind = block[0]
            if kind in ('bullets', 'text'):
                items = block[1] if kind == 'bullets' else [(None, block[1])]
                h = est_text_h([t for _, t in items], ts, width_in)
                tf = textbox(slide, left, Inches(y), width, Inches(h))
                for k, (level, text) in enumerate(items):
                    p = tf.paragraphs[0] if k == 0 else tf.add_paragraph()
                    p.space_after = PPt(6)
                    if level is not None:
                        set_bullet(p, level, '•' if level == 0 else '–')
                    add_runs(p, text, ts - 3 * (level or 0))
                y += h + gap
            elif kind == 'table':
                rows = block[1]
                ncols = max(len(r) for r in rows)
                h = est_table_h(rows, width_in, bs)
                shape = slide.shapes.add_table(len(rows), ncols, left, Inches(y), width, Inches(h))
                tbl = shape.table
                for c, w in enumerate(col_widths(rows, width_in)):
                    tbl.columns[c].width = Inches(w)
                for r, rh in enumerate(est_row_heights(rows, width_in, bs)):
                    tbl.rows[r].height = Inches(rh)
                for r, row in enumerate(rows):
                    for c in range(ncols):
                        cell = tbl.cell(r, c)
                        cell.margin_left = cell.margin_right = Inches(0.06)
                        cell.margin_top = cell.margin_bottom = Inches(0.03)
                        tf = cell.text_frame
                        tf.word_wrap = True
                        tf.paragraphs[0].text = ''
                        text = row[c] if c < len(row) else ''
                        add_runs(tf.paragraphs[0], text, bs, PRGB(0xFF, 0xFF, 0xFF) if r == 0 else INK, r == 0)
                        cell.fill.solid()
                        cell.fill.fore_color.rgb = ACCENT if r == 0 else (PRGB(0xF3, 0xF5, 0xFA) if r % 2 else PRGB(0xFF, 0xFF, 0xFF))
                y += h + gap
            elif kind == 'image':
                alt, rel = block[1], block[2]
                img = (HERE / rel).resolve()
                # space left after this image for blocks that come after it
                after = 0.0
                seen = False
                for b in s.blocks:
                    if b is block:
                        seen = True
                        continue
                    if seen:
                        if b[0] in ('bullets', 'text'):
                            after += est_text_h([t for _, t in b[1]] if b[0] == 'bullets' else [b[1]], ts, width_in) + gap
                        elif b[0] == 'table':
                            after += est_table_h(b[1], width_in, bs) + gap
                h_in = max((H - Inches(1.0)) / 914400 - y - after, 1.0)
                if img.is_file():
                    pic = slide.shapes.add_picture(str(img), left, Inches(y), height=Inches(h_in))
                    if pic.width > width:
                        ratio = width / pic.width
                        pic.width, pic.height = int(width), int(pic.height * ratio)
                    pic.left = int(left + (width - pic.width) / 2)
                    h_in = pic.height / 914400
                else:
                    box = slide.shapes.add_shape(MSO_SHAPE.RECTANGLE, left, Inches(y), width, Inches(h_in))
                    box.fill.solid()
                    box.fill.fore_color.rgb = TODO_FILL
                    box.line.color.rgb = TODO_INK
                    tf = box.text_frame
                    tf.paragraphs[0].alignment = PP_ALIGN.CENTER
                    add_runs(tf.paragraphs[0], f'{{{{Hình chưa có: {rel}}}}} {alt}', 16, TODO_INK)
                y += h_in + gap

    # footer: source line left, slide number right
    if s.source:
        tf = textbox(slide, Inches(0.6), H - Inches(0.9), W - Inches(2.4), Inches(0.8), MSO_ANCHOR.BOTTOM)
        add_runs(tf.paragraphs[0], s.source, 9, MUTED)
    tf = textbox(slide, W - Inches(1.7), H - Inches(0.6), Inches(1.2), Inches(0.45), MSO_ANCHOR.BOTTOM)
    tf.paragraphs[0].alignment = PP_ALIGN.RIGHT
    add_runs(tf.paragraphs[0], s.sid if s.backup else f'{number} / {total_main}', 11, MUTED)
    return slide


def slides_to_pptx(slides, notes, dst):
    prs = Presentation()
    prs.slide_width, prs.slide_height = Inches(13.333), Inches(7.5)
    total_main = sum(1 for s in slides if not s.backup)
    n = 0
    for s in slides:
        n += 0 if s.backup else 1
        slide = render_slide(prs, s, n, total_main)
        note = notes.get(s.sid)
        timing = f'[{s.secs} giây]'
        slide.notes_slide.notes_text_frame.text = f'{timing}\n\n{note[3]}' if note else timing
    prs.core_properties.title = 'Bảo mật ứng dụng di động ShelfTap — báo cáo tiến độ'
    prs.core_properties.language = 'vi-VN'
    dst.parent.mkdir(parents=True, exist_ok=True)
    prs.save(dst)


# ---------------------------------------------------------------- checks

def evidence_ids():
    if not EVIDENCE.is_file():
        return None
    return set(SEC_ID.findall(EVIDENCE.read_text(encoding='utf-8')))


ADJ = re.compile(r'(SEC-\d{2,3})\s*(?:[·(,–-]|:)\s*(VERIFIED|IMPLEMENTED|PARTIAL|PLANNED|KNOWN LIMIT)')
OLD_DECREE = re.compile(r'13/2023')
OLD_OK = re.compile(r'hết hiệu lực|đã hết|lỗi thời|expired|SEC-83|còn trích|vẫn trích|vẫn ghi|cũ', re.I)
EMAIL = re.compile(r'[\w.+-]+@[\w-]+\.[\w.-]+')


def lint_sources(sources, strict):
    d = load_data()
    known = set(d['rows'])
    problems, todo, other = [], 0, 0
    for src in sources:
        text = read_src(src)
        holes = PLACEHOLDER.findall(text)
        todo += len(holes)
        other += sum(1 for h in holes if not h.startswith('{{NHÓM'))
        if holes:
            print(f'  {src.name}: {len(holes)} placeholder(s) left')
        for sid in sorted(set(SEC_ID.findall(PLACEHOLDER.sub('', text))) - known):
            problems.append(f'{src.name}: cites {sid}, not defined in security/EVIDENCE.md')
        for sid, st in ADJ.findall(text):
            if sid in known and d['rows'][sid]['status'] != st:
                problems.append(f"{src.name}: says {sid} is {st}, EVIDENCE.md says {d['rows'][sid]['status']}")
        for n, line in enumerate(text.split('\n'), 1):
            if OLD_DECREE.search(line) and not OLD_OK.search(line):
                problems.append(f'{src.name}:{n}: cites 13/2023 without saying it has expired')
            if EMAIL.search(line):
                problems.append(f'{src.name}:{n}: contains an e-mail address')
        if '[[' in text:
            problems.append(f'{src.name}: unexpanded [[macro]] left')
    if strict and other:
        problems.append(f'{other} placeholder(s) other than {{{{NHÓM…}}}} left (--strict)')
    return problems


def to_pdf(files):
    soffice = shutil.which('soffice') or shutil.which('libreoffice')
    if not soffice:
        return ['LibreOffice (soffice) not found']
    errs, pdf_dir = [], OUT / 'pdf'
    pdf_dir.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory(prefix='lo-sec-pack-') as profile:
        for f in files:
            cmd = [soffice, f'-env:UserInstallation=file://{profile}', '--headless',
                   '--convert-to', 'pdf', '--outdir', str(pdf_dir), str(f)]
            res = subprocess.run(cmd, capture_output=True, text=True, timeout=240)
            pdf = pdf_dir / (f.stem + '.pdf')
            ok = res.returncode == 0 and pdf.is_file() and pdf.stat().st_size > 0
            print(f'  pdf: {f.name} -> exit {res.returncode}, {pdf.name} {"ok" if ok else "MISSING"}')
            if not ok:
                errs.append(f'{f.name}: LibreOffice exit {res.returncode}: {res.stderr.strip()[:300]}')
    return errs


def dump_outline():
    doc = Document(OUTLINE_DOCX)
    body, pi, ti = doc.element.body, 0, 0
    for el in body.iterchildren():
        if el.tag == qn('w:p'):
            pi += 1
            text = ''.join(t.text or '' for t in el.iter(qn('w:t')))
            if text.strip():
                print(f'P{pi}: {text}')
        elif el.tag == qn('w:tbl'):
            ti += 1
            print(f'TABLE {ti}:')
            for row in doc.tables[ti - 1].rows:
                print('  | ' + ' | '.join(c.text.replace('\n', ' / ') for c in row.cells))


# ---------------------------------------------------------------- main

def main(argv):
    if argv[:1] == ['outline']:
        dump_outline()
        return 0
    check, strict, pdf = '--check' in argv, '--strict' in argv, '--pdf' in argv
    slides = parse_slides(HERE / 'SLIDES.md')
    block, total = timing_block(slides)
    stale = [n for n in (sync_timing(HERE / f, block, check) for f in ('KICH-BAN.md', 'PLAYBOOK.md')) if n]
    if check:
        print('out of date: ' + ', '.join(stale) if stale else 'up to date')
        return 1 if stale else 0
    notes = parse_script_notes(HERE / 'KICH-BAN.md')
    errors = check_script_matches(slides, notes)
    sources = [HERE / f for f in ('BAO-CAO-TIEN-DO.md', 'SLIDES.md', 'KICH-BAN.md', 'PLAYBOOK.md')]
    errors += lint_sources(sources, strict)
    if errors:
        print('\n'.join('  error: ' + e for e in errors))
        return 1
    spec = importlib.util.spec_from_file_location('diagrams', HERE / 'diagrams.py')
    diagrams = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(diagrams)
    print('  diagrams: ' + ', '.join(diagrams.render_all(OUT / 'img', load_data())))
    outputs = [OUT / 'BaoCao-TienDo-BaoMat.docx', OUT / 'KichBan-ThuyetTrinh-BaoMat.docx', OUT / 'Slide-BaoMat.pptx']
    md_to_docx(HERE / 'BAO-CAO-TIEN-DO.md', outputs[0], REPORT_LOOK, toc=True)
    md_to_docx(HERE / 'KICH-BAN.md', outputs[1], SCRIPT_LOOK)
    slides_to_pptx(slides, notes, outputs[2])
    (OUT / 'PLAYBOOK.md').write_text(read_src(HERE / 'PLAYBOOK.md'), encoding='utf-8')
    main_n = sum(1 for s in slides if not s.backup)
    print(f'  built: {", ".join(p.name for p in outputs)} | {main_n} main + {len(slides) - main_n} backup slides, {mmss(total)}')
    if pdf:
        errs = to_pdf(outputs)
        if errs:
            print('\n'.join('  error: ' + e for e in errs))
            return 1
    return 0


if __name__ == '__main__':
    sys.exit(main(sys.argv[1:]))
