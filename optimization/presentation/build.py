#!/usr/bin/env python3
"""Build the optimization talk: out/ToiUu-ShelfTap.pptx and out/KichBan-ToiUu-ShelfTap.docx.

Sources: KICH-BAN.md (titles, timings, spoken text, sources), ky-thuat.tsv (the techniques; every count on the slides comes from it),
and the slide layouts below. Charts are native PowerPoint charts. Frame and memory numbers are read from optimization/ui-ux/measure/.

  python3 optimization/presentation/build.py          needs python-pptx, python-docx, Pillow
"""
import csv
import io
import re
import statistics
from pathlib import Path

from docx import Document
from docx.shared import Cm
from docx.shared import Pt as DPt
from PIL import Image
from pptx import Presentation
from pptx.chart.data import CategoryChartData
from pptx.dml.color import RGBColor
from pptx.enum.chart import XL_CHART_TYPE, XL_LABEL_POSITION, XL_LEGEND_POSITION
from pptx.enum.dml import MSO_THEME_COLOR as T
from pptx.enum.shapes import MSO_SHAPE
from pptx.enum.text import MSO_ANCHOR, PP_ALIGN
from pptx.oxml.ns import qn
from pptx.util import Inches, Pt

HERE = Path(__file__).resolve().parent
OPT = HERE.parent
OUT = HERE / 'out'
CODE = OPT.parent / 'android/app/src/main/kotlin/shelftap/android'
WPM = 120
FONT = 'Arial'
# The app's own colours (ui/theme/CoverColors.kt): teal dominates, rust is the accent.
THEME = dict(dk1='1C1B1A', lt1='FFFFFF', dk2='5C554E', lt2='F1EEE8', accent1='2F4A44', accent2='B5452B', accent3='C9A66B',
             accent4='2F5B3A', accent5='DCD5C7', accent6='6B655D', hlink='2F4A44', folHlink='5C554E')
INK, MUTED, WHITE, TINT = T.TEXT_1, T.TEXT_2, T.BACKGROUND_1, T.BACKGROUND_2
TEAL, RUST, GOLD, GREEN, SAND, GREY = T.ACCENT_1, T.ACCENT_2, T.ACCENT_3, T.ACCENT_4, T.ACCENT_5, T.ACCENT_6
STATUS = {'Đo, có lợi': GREEN, 'Đo, không khác': RUST, 'Đo chi phí': RUST, 'Có kiểm thử': TEAL, 'Chưa đo': GREY}


# ---------------------------------------------------------------- sources

def load_script():
    text = (HERE / 'KICH-BAN.md').read_text(encoding='utf-8')
    main, qa = text.split('\n## Hỏi đáp\n')
    slides = []
    for head, body in re.findall(r'^## Slide \d+\. ([^\n]*)\n(.*?)(?=^## |\Z)', main, re.S | re.M):
        title, dur = head.rsplit(' · ', 1)
        m, s = map(int, dur.split(':'))
        part = {k: v.strip() for k, v in re.findall(r'\*\*(Lời nói|Thao tác|Nguồn)\.\*\* (.*?)(?=\n\*\*(?:Thao tác|Nguồn)\.|\Z)', body, re.S)}
        need = len(part['Lời nói'].split()) / WPM * 60
        if need > (m * 60 + s) * 1.15:
            print(f'warning: "{title}" needs {need:.0f} s, has {m * 60 + s} s')
        slides.append(dict(title=title, sec=m * 60 + s, **part))
    return slides, re.findall(r'\*\*(.+?)\*\*\n\n(.+)', qa)


def load_techniques():
    rows = []
    for line in (HERE / 'ky-thuat.tsv').read_text(encoding='utf-8').splitlines():
        if line and not line.startswith('#'):
            topic, name, path, status, note = line.split('\t')
            f = (CODE / path).resolve()
            if not f.is_file() or status not in STATUS:
                raise SystemExit(f'ky-thuat.tsv: bad file or status: {line}')
            rows.append(dict(topic=topic, name=name, file=f.name, status=status, note=note))
    return rows


def measured(folder, scenario, label, column):
    with open(OPT / 'ui-ux/measure' / folder / 'results.tsv', encoding='utf-8-sig') as f:
        return [float(r[column]) for r in csv.DictReader(f, delimiter='\t') if r['scenario'] == scenario and r['label'] == label]


def med(*a):
    return statistics.median(measured(*a))


def clock(s):
    return f'{s // 60}:{s % 60:02d}'


# ---------------------------------------------------------------- deck frame: theme and two layouts

def new_deck():
    prs = Presentation()
    prs.slide_width, prs.slide_height = Inches(13.333), Inches(7.5)
    master = prs.slide_master
    part = next(r.target_part for r in master.part.rels.values() if r.reltype.endswith('/theme'))
    xml = part.blob.decode('utf-8')
    for k, v in THEME.items():
        xml = re.sub(rf'(<a:{k}>).*?(</a:{k}>)', rf'\g<1><a:srgbClr val="{v}"/>\g<2>', xml, flags=re.S)
    xml = re.sub(r'(<a:(?:major|minor)Font>\s*<a:latin typeface=")[^"]*', rf'\g<1>{FONT}', xml)
    part._blob = re.sub(r'(<a:(?:theme|clrScheme)[^>]* name=")[^"]*', r'\g<1>ShelfTap', xml).encode('utf-8')
    keep = {'Title Slide': 'Bìa', 'Title Only': 'Nội dung'}
    for lay in list(prs.slide_layouts):
        if lay.name not in keep:
            prs.slide_layouts.remove(lay)
    for lay in prs.slide_layouts:
        lay.name = keep[lay.name]
        for ph in list(lay.placeholders):
            if ph.placeholder_format.type in (16, 15):  # date, footer
                ph._element.getparent().remove(ph._element)
    for ph in list(master.placeholders):
        if ph.placeholder_format.type in (16, 15):
            ph._element.getparent().remove(ph._element)
    cover, body = prs.slide_layouts
    fill(cover.background, TEAL)
    for lay, color in ((cover, WHITE), (body, INK)):
        for ph in lay.placeholders:
            kind = ph.placeholder_format.type
            if kind in (1, 3):  # title
                place(ph, 0.6, 0.62, 12.1, 0.85) if lay is body else place(ph, 0.6, 2.2, 7.3, 2.1)
                style(ph, 34 if lay is body else 46, color, bold=True, anchor=MSO_ANCHOR.MIDDLE if lay is body else MSO_ANCHOR.BOTTOM)
            elif kind == 4:  # subtitle
                place(ph, 0.6, 4.5, 7.3, 1.2)
                style(ph, 20, SAND)
            elif kind == 13:  # slide number
                place(ph, 11.9, 6.95, 0.83, 0.35)
                style(ph, 11, MUTED if lay is body else SAND, align='r')
    return prs, cover, body


def place(s, x, y, w, h):
    s.left, s.top, s.width, s.height = (Inches(v) for v in (x, y, w, h))


def fill(s, color):
    s.fill.solid()
    s.fill.fore_color.theme_color = color


def style(ph, size, color, bold=False, align='l', anchor=None):
    """Writes size, colour and alignment into the layout placeholder's list style, so slides inherit them."""
    body = ph._element.txBody
    lst = body.find(qn('a:lstStyle'))
    for c in list(lst):
        lst.remove(c)
    name = {INK: 'tx1', MUTED: 'tx2', WHITE: 'bg1', SAND: 'accent5'}[color]
    from lxml import etree
    lst.append(etree.fromstring(
        f'<a:lvl1pPr xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main" marL="0" indent="0" algn="{align}"><a:buNone/>'
        f'<a:defRPr sz="{size * 100}" b="{int(bold)}"><a:solidFill><a:schemeClr val="{name}"/></a:solidFill></a:defRPr></a:lvl1pPr>'))
    pr = body.find(qn('a:bodyPr'))
    for k in ('lIns', 'rIns', 'tIns', 'bIns'):
        pr.set(k, '0')
    if anchor is not None:
        ph.text_frame.vertical_anchor = anchor


class Deck:
    def __init__(self):
        self.prs, self.cover, self.body = new_deck()
        self.s = None

    def slide(self, title, topic='', dark=False, notes=''):
        lay = self.cover if dark else self.body
        self.s = s = self.prs.slides.add_slide(lay)
        s.shapes.title.text = title
        for ph in lay.placeholders:  # python-pptx does not copy the number placeholder to a slide
            if ph.placeholder_format.type == 13:
                import copy
                el = copy.deepcopy(ph._element)
                s.shapes._spTree.append(el)
        if topic:
            self.text(0.6, 0.36, 9, 0.28, topic, 13, RUST, bold=True, name='Chủ đề')
        if notes:
            s.notes_slide.notes_text_frame.text = notes
        return s

    def text(self, x, y, w, h, t, size=16, color=INK, bold=False, align='l', anchor='t', name=None, gap=6):
        """t: a string, or a list of paragraphs; a paragraph is a string or a list of (text, {size, color, bold}) runs."""
        b = self.s.shapes.add_textbox(*(Inches(v) for v in (x, y, w, h)))
        b.name = name or 'Chữ'
        self.fill_text(b.text_frame, t, size, color, bold, align, anchor, gap)
        return b

    @staticmethod
    def fill_text(tf, t, size, color, bold, align, anchor, gap, margin=0.0):
        tf.word_wrap = True
        tf.margin_left = tf.margin_right = tf.margin_top = tf.margin_bottom = Inches(margin)
        tf.vertical_anchor = {'t': MSO_ANCHOR.TOP, 'm': MSO_ANCHOR.MIDDLE, 'b': MSO_ANCHOR.BOTTOM}[anchor]
        for i, para in enumerate(t if isinstance(t, list) else [t]):
            p = tf.paragraphs[0] if i == 0 else tf.add_paragraph()
            p.alignment = {'l': PP_ALIGN.LEFT, 'c': PP_ALIGN.CENTER, 'r': PP_ALIGN.RIGHT}[align]
            p.space_after = Pt(gap)
            for run in ([(para, {})] if isinstance(para, str) else para):
                r = p.add_run()
                r.text, o = run
                r.font.size = Pt(o.get('size', size))
                r.font.bold = o.get('bold', bold)
                r.font.color.theme_color = o.get('color', color)

    def box(self, x, y, w, h, color=TINT, t=None, size=16, ink=INK, bold=False, align='c', anchor='m', radius=0.12, name='Khối', margin=0.12, shape=None):
        b = self.s.shapes.add_shape(shape or MSO_SHAPE.ROUNDED_RECTANGLE, *(Inches(v) for v in (x, y, w, h)))
        if shape is None:
            b.adjustments[0] = min(0.5, radius / min(w, h))
        fill(b, color)
        b.line.fill.background()
        b._element.remove(b._element.find(qn('p:style')))  # the stock style adds a shadow
        b.name = name
        if t:
            self.fill_text(b.text_frame, t, size, ink, bold, align, anchor, 4, margin)
        return b

    def arrow(self, x, y, w=0.4, h=0.32, color=GOLD, down=False):
        self.box(x, y, w, h, color, shape=MSO_SHAPE.DOWN_ARROW if down else MSO_SHAPE.RIGHT_ARROW, name='Mũi tên')

    def foot(self, t):
        self.text(0.6, 6.95, 11.1, 0.35, t, 12, MUTED, anchor='m', name='Điều kiện đo')

    def picture(self, img, x, y, h, alt):
        buf = io.BytesIO()
        img.save(buf, 'PNG')
        buf.seek(0)
        p = self.s.shapes.add_picture(buf, Inches(x), Inches(y), height=Inches(h))
        p._element.nvPicPr.cNvPr.set('descr', alt)
        p.auto_shape_type = MSO_SHAPE.ROUNDED_RECTANGLE
        av = p._element.spPr.find(qn('a:prstGeom')).get_or_add_avLst()
        gd = av.makeelement(qn('a:gd'), {'name': 'adj', 'fmla': 'val 4000'})
        av.append(gd)
        return p

    def chart(self, x, y, w, h, cats, series, title, labels, colors, top=None, legend=False, point_colors=None, gap=70, bar=False):
        """Native bar chart. labels: the text over each bar, per series (so decimals read the Vietnamese way on every computer)."""
        d = CategoryChartData()
        d.categories = cats
        for n, v in series:
            d.add_series(n, v)
        kind = XL_CHART_TYPE.BAR_CLUSTERED if bar else XL_CHART_TYPE.COLUMN_CLUSTERED
        g = self.s.shapes.add_chart(kind, *(Inches(v) for v in (x, y, w, h)), d)
        g.name = title
        g._element.nvGraphicFramePr.cNvPr.set('descr', title + ': ' + '; '.join(f'{n} ' + ', '.join(f'{c} {t}' for c, t in zip(cats, ls)) for (n, _), ls in zip(series, labels)))
        c = g.chart
        c.font.size, c.font.color.theme_color = Pt(14), INK
        c.has_title = True
        self.fill_text(c.chart_title.text_frame, title, 15, INK, True, 'l', 't', 0)
        c.has_legend = legend
        if legend:
            c.legend.position, c.legend.include_in_layout = XL_LEGEND_POSITION.BOTTOM, False
        c.value_axis.visible = c.value_axis.has_major_gridlines = False
        c.value_axis.minimum_scale = 0
        if top:
            c.value_axis.maximum_scale = top
        c.category_axis.format.line.color.theme_color = SAND
        c.category_axis.has_major_gridlines = False
        if bar:
            c.category_axis.reverse_order = True
        plot = c.plots[0]
        plot.gap_width, plot.overlap = gap, -8
        for i, s in enumerate(plot.series):
            s.format.fill.solid()
            s.format.fill.fore_color.theme_color = colors[i]
            s.invert_if_negative = False
            for j, t in enumerate(labels[i]):
                if point_colors:
                    f = s.points[j].format.fill
                    f.solid()
                    f.fore_color.theme_color = point_colors[j]
                dl = s.points[j].data_label
                self.fill_text(dl.text_frame, t, 16, INK, True, 'c', 't', 0)
                dl.position = XL_LABEL_POSITION.OUTSIDE_END
        return c

    def table(self, x, y, widths, rows, size=13, row_h=0.42, status_col=None):
        g = self.s.shapes.add_table(len(rows), len(widths), Inches(x), Inches(y), Inches(sum(widths)), Inches(row_h * len(rows)))
        tb = g.table
        g._element.graphic.graphicData.tbl.tblPr.find(qn('a:tableStyleId')).text = '{2D5ABB26-0587-4C30-8999-92F81FD0307C}'  # no style, no grid
        tb.horz_banding = False
        for i, w in enumerate(widths):
            tb.columns[i].width = Inches(w)
        for r, row in enumerate(rows):
            tb.rows[r].height = Inches(row_h)
            for c, t in enumerate(row):
                cell = tb.cell(r, c)
                fill(cell, TEAL if r == 0 else TINT if r % 2 else WHITE)
                cell.vertical_anchor = MSO_ANCHOR.MIDDLE
                cell.margin_left = cell.margin_right = Inches(0.1)
                cell.margin_top = cell.margin_bottom = Inches(0.03)
                color = WHITE if r == 0 else STATUS.get(t, INK) if c == status_col else INK
                p = cell.text_frame.paragraphs[0]
                run = p.add_run()
                run.text, run.font.size, run.font.bold = t, Pt(size), r == 0 or c == status_col
                run.font.color.theme_color = color


def shot(name):
    """The right half of a before/after pair: the app now."""
    im = Image.open(OPT / 'ui-ux/baseline-compare/pairs' / name).convert('RGB')
    return im.crop((649, 40, im.width, im.height))


def n1(v):
    return f'{v:.1f}'.replace('.', ',')


# ---------------------------------------------------------------- the slides, in the order of KICH-BAN.md

def slides(d, sc, tech):
    count = {t: [r for r in tech if r['topic'] == t] for t in dict.fromkeys(r['topic'] for r in tech)}
    topic = {t[0]: t for t in count}
    it = iter(sc)

    def start(tag='', dark=False):
        s = next(it)
        notes = s['Lời nói'] + ''.join(f'\n\n{k}: {s[k]}' for k in ('Thao tác', 'Nguồn') if s.get(k))
        return d.slide(s['title'], tag, dark, notes)

    # 1 cover
    s = start(dark=True)
    s.placeholders[1].text = 'Tối ưu ứng dụng Android: đã làm gì, đo được gì, và chưa biết gì'
    d.picture(shot('light-catalog.jpg'), 8.55, 0.65, 6.2, 'Màn Danh mục của ShelfTap')

    # 2 targets
    start()
    pss = [v / 1024 for sn in ('openBook', 'openMenu', 'scrollHome', 'scrollList') for v in measured('results-xiaomi-now', sn, 'now', 'pssKb')]
    cards = [('5,0 ms', 'Tìm offline, 100 nghìn sách', 'mục tiêu dưới 50 ms', 'p95, emulator', TEAL),
             ('0,02%', 'Khung giật khi cuộn danh mục', 'mục tiêu 60 hình mỗi giây', 'Xiaomi, chưa có ảnh bìa thật', TEAL),
             (f'{max(pss):.0f} MB', 'Bộ nhớ cao nhất khi duyệt', 'mục tiêu dưới 150 MB', 'PSS, Xiaomi', TEAL),
             ('chưa đo', 'Chạm sách để mượn', 'mục tiêu dưới 1 giây', 'cần điện thoại NFC và thẻ sách', GREY)]
    for i, (big, what, goal, how, color) in enumerate(cards):
        x = 0.6 + i * 3.08
        d.box(x, 1.9, 2.86, 4.3, color)
        d.text(x + 0.22, 2.2, 2.5, 0.9, big, 38, WHITE, bold=True, anchor='m')
        d.text(x + 0.22, 3.3, 2.5, 1.0, what, 19, WHITE, bold=True)
        d.text(x + 0.22, 4.5, 2.5, 0.6, goal, 15, WHITE)
        d.text(x + 0.22, 5.3, 2.5, 0.7, how, 14, WHITE)
    d.foot('Xiaomi 25053RT47C là máy mạnh, Android 17. Chưa có số nào từ máy giá rẻ.')

    # 3 map
    start()
    gist = {'1': 'danh sách, khung hình, hiệu ứng theo sức máy', '2': 'phân trang, bộ đệm có trần, ảnh', '6': 'chỉ mục tìm kiếm, nạp theo khối',
            '3': 'luồng nền, hẹn giờ, hỏi server ít hơn', '5': 'gợi ý sách tính trên điện thoại', '7': 'R8, hồ sơ biên dịch'}
    for i, (k, g) in enumerate(gist.items()):
        x, y = 0.6 + (i % 3) * 4.1, 1.75 + (i // 3) * 2.1
        d.box(x, y, 3.9, 1.9, TINT)
        d.box(x + 0.2, y + 0.35, 1.0, 1.2, TEAL, str(len(count[topic[k]])), 34, WHITE, bold=True)
        d.text(x + 1.4, y + 0.3, 2.35, 0.65, topic[k].split(' · ')[1], 17, INK, bold=True, anchor='m')
        d.text(x + 1.4, y + 1.0, 2.35, 0.75, g, 14, MUTED)
    x = 0.6
    for st, color in STATUS.items():
        n = sum(r['status'] == st for r in tech)
        d.box(x, 6.1, 2.28, 0.5, color, f'{st}: {n}', 14, WHITE, bold=True, name='Nhãn')
        x += 2.46
    d.foot('Bảng đầy đủ kèm tên file ở ba slide dự phòng D1 đến D3.')

    # 4 method
    start()
    steps = [('1', 'Bản đo riêng', 'giống bản phát hành: có R8, không gỡ lỗi'), ('2', 'Cài lại mỗi lượt', 'nạp hồ sơ như khi tải từ cửa hàng'),
             ('3', 'Năm lượt xen kẽ', 'để máy nóng lên không thiên vị bản nào'), ('4', 'So hai khoảng', 'không chồng lên nhau mới gọi là khác')]
    for i, (n, a, b) in enumerate(steps):
        x = 0.6 + i * 3.117
        d.box(x, 1.8, 2.75, 2.35, TINT)
        d.box(x + 0.2, 2.0, 0.5, 0.5, RUST, n, 16, WHITE, bold=True, shape=MSO_SHAPE.OVAL, margin=0)
        d.text(x + 0.2, 2.65, 2.4, 0.4, a, 18, INK, bold=True)
        d.text(x + 0.2, 3.1, 2.4, 0.95, b, 15, MUTED)
        if i < 3:
            d.arrow(x + 2.78, 2.85, 0.29, 0.28)
    d.text(0.6, 4.6, 3.3, 1.6, [[('Vì sao không đo bản debug', {'bold': True, 'size': 18, 'color': INK})], 'Cùng thao tác mở sách, cùng máy, phân vị 90 của thời gian khung'], 15, MUTED)
    for x, big, cap, color in ((4.3, '53–125 ms', 'bản debug', GREY), (8.7, '12–16 ms', 'bản đo', TEAL)):
        d.box(x, 4.6, 4.0, 1.75, color)
        d.text(x, 4.78, 4.0, 0.85, big, 38, WHITE, bold=True, align='c', anchor='m')
        d.text(x, 5.7, 4.0, 0.4, cap, 16, WHITE, align='c')
    d.foot('Phân vị 90 (p90): 90% số khung nhanh hơn mức này. Ngân sách một khung ở 60 hình mỗi giây là 16,7 ms.')

    # 5 scroll
    start(topic['1'])
    d.text(0.6, 1.85, 5.2, 4.6, [
        [('Hàng nào hiện thì mới dựng', {'bold': True, 'size': 18, 'color': INK})], 'LazyColumn, mỗi sách một khoá riêng; mỗi trang tải 20 cuốn', '',
        [('Dựng sẵn trước ngón tay', {'bold': True, 'size': 18, 'color': INK})], '600 dp phía trước, giữ lại 200 dp phía sau', '',
        [('Bìa đã lỗi thì không xin lại', {'bold': True, 'size': 18, 'color': INK})], 'trước đó mỗi thẻ cuộn vào lại gửi một yêu cầu chắc chắn lỗi'], 16, MUTED)
    for y, cap, a, b in ((1.8, 'Khung giật', '7,0–7,2%', '1,5–2,7%'), (4.2, 'Thời gian khung, p90', '53–57 ms', '29–36 ms')):
        d.box(6.2, y, 6.5, 2.15, TINT)
        d.text(6.5, y + 0.2, 5.9, 0.35, cap, 16, INK, bold=True)
        d.text(6.5, y + 0.7, 2.6, 0.75, a, 32, GREY, bold=True, anchor='m')
        d.arrow(9.2, y + 0.9, 0.5, 0.36)
        d.text(9.95, y + 0.7, 2.7, 0.75, b, 32, RUST, bold=True, anchor='m')
        d.text(6.5, y + 1.55, 2.6, 0.35, 'trước', 14, MUTED)
        d.text(9.95, y + 1.55, 2.6, 0.35, 'sau', 14, MUTED)
    d.foot('Cuộn trang chủ, Xiaomi, bản debug, 3 và 2 lượt xen kẽ. Dựng sẵn và nhớ bìa lỗi được đo chung, không tách riêng.')

    # 6 open a book
    start(topic['1'])
    rows = [('Trước', [('chạm', 1.0, GREY), ('khung xương, chờ server', 3.3, SAND), ('dựng cả trang', 1.9, RUST), ('xong', 0.95, GREY)]),
            ('Sau', [('chạm', 1.0, GREY), ('trang hiện ngay từ danh sách', 3.3, TEAL), ('điền tổng số bản', 1.9, GOLD), ])]
    for i, (lab, parts) in enumerate(rows):
        y = 1.95 + i * 1.0
        d.text(0.6, y, 0.9, 0.7, lab, 17, INK, bold=True, anchor='m')
        x = 1.5
        for t, w, c in parts:
            d.box(x, y, w, 0.7, c, t, 14, WHITE if c in (GREY, TEAL, RUST) else INK, bold=True, name='Giai đoạn', margin=0.05)
            x += w + 0.08
    d.text(1.5, 3.95, 7.2, 0.4, 'Sơ đồ chỉ nói thứ tự, không theo tỉ lệ thời gian.', 13, MUTED)
    for i, (cap, a, b) in enumerate((('Khung giật', '1,5–1,6%', '0,35–0,82%'), ('Khung, p90', '12–16 ms', '8–9 ms'), ('Khung, p99', '29–44 ms', '13–15 ms'))):
        x = 0.6 + i * 2.82
        d.box(x, 4.55, 2.66, 2.1, TINT)
        d.text(x + 0.2, 4.7, 2.3, 0.35, cap, 15, INK, bold=True)
        d.text(x + 0.2, 5.15, 2.3, 0.4, 'từ ' + a, 16, MUTED)
        d.text(x + 0.2, 5.7, 2.4, 0.65, b, 25, RUST, bold=True, anchor='m')
    d.picture(shot('light-detail.jpg'), 9.45, 1.75, 4.9 * 1.0, 'Trang chi tiết sách của ShelfTap')
    d.foot('Xiaomi, bản đo. Gộp mọi thay đổi của trang sách, hai lần đo khác thời điểm.')

    # 7 draw phase
    start(topic['1'])
    for i, (a, b, c) in enumerate((('Dựng', 'có những gì trên màn', SAND), ('Đo', 'mỗi thứ to bao nhiêu, ở đâu', SAND), ('Vẽ', 'độ mờ, vị trí, tỉ lệ', TEAL))):
        x = 0.6 + i * 4.25
        ink = WHITE if c == TEAL else INK
        d.box(x, 1.8, 3.6, 1.45, c, [[(a, {'bold': True, 'size': 24})], b], 15, ink)
        if i < 2:
            d.arrow(x + 3.72, 2.35, 0.4, 0.34)
    d.box(9.1, 3.4, 3.6, 0.55, RUST, 'hoạt ảnh chỉ lặp lại ở đây', 15, WHITE, bold=True, name='Chú thích')
    items = [('Nút co, hàng trồi lên', 'một node chỉ vẽ; khi đứng yên không tạo lớp vẽ riêng'), ('Icon biến hình', 'khung hình lò xo tính từ lúc build, lúc chạy chỉ pha trộn vào một mảng dùng lại'),
             ('Xoay, gập máy', 'Activity không bị tạo lại, màn hình giữ nguyên trạng thái')]
    for i, (a, b) in enumerate(items):
        x = 0.6 + i * 4.1
        d.box(x, 4.35, 3.9, 2.2, TINT)
        d.text(x + 0.25, 4.6, 3.4, 0.4, a, 18, INK, bold=True)
        d.text(x + 0.25, 5.1, 3.4, 1.3, b, 15, MUTED)
    d.foot('Làm theo nguyên tắc, chưa tách ra đo riêng. Nút nổi là ngoại lệ: nó đổi kích thước ở khâu Đo.')

    # 8 tiers
    start(topic['1'])
    tiers = [('Đầy đủ', 'Android 17 trở lên', ['Kính mờ ở đầu và chân trang', 'Mờ phía sau menu', 'Icon biến hình'], TEAL, WHITE),
             ('Vừa', 'Android 12 đến 16', ['Mờ phía sau menu, chỉ khi menu mở', 'Icon mờ chéo', 'Đầu trang chỉ phai màu'], SAND, INK),
             ('Nhẹ', 'Android 8 đến 11, máy ít RAM, đang tiết kiệm pin, hoặc đã tắt hoạt ảnh', ['Không mờ', 'Gần như không chuyển động', 'Nền đặc'], TINT, INK)]
    for i, (a, b, ls, c, ink) in enumerate(tiers):
        x = 0.6 + i * 4.1
        d.box(x, 1.8, 3.9, 3.9, c)
        d.text(x + 0.3, 2.05, 3.3, 0.55, a, 26, ink, bold=True)
        d.text(x + 0.3, 2.65, 3.35, 0.95, b, 15, ink)
        d.text(x + 0.3, 3.75, 3.3, 1.8, ls, 16, ink, bold=True)
    d.box(0.6, 5.95, 12.1, 0.7, RUST, 'Bật tiết kiệm pin là app tự xuống tầng Nhẹ ngay, không cần mở lại', 18, WHITE, bold=True)
    d.foot('Luật chọn tầng có 6 bài kiểm thử. Chưa đo trên máy yếu thật.')

    # 9 glass cost
    start(topic['1'])
    sc2 = ('scrollHome', 'scrollList')
    off = [med('results-xiaomi-haze', k, 'nohaze', 'p90') for k in sc2]
    on = [med('results-xiaomi-haze', k, 'haze', 'p90') for k in sc2]
    d.chart(0.6, 1.75, 6.6, 4.95, ['Cuộn trang chủ', 'Cuộn danh sách dài'], [('Không có kính', off), ('Có kính ở đỉnh trang', on)], 'Thời gian khung, p90 (ms)',
            [[f'{v:.0f}' for v in off], [f'{v:.0f}' for v in on]], [SAND, RUST], top=11, legend=True)
    d.box(7.6, 1.8, 5.1, 1.75, TEAL)
    d.text(7.9, 1.95, 4.6, 0.7, '+3 đến 4 ms', 32, WHITE, bold=True, anchor='m')
    d.text(7.9, 2.75, 4.6, 0.6, 'mỗi khung, trên ngân sách 16,7 ms', 16, WHITE)
    d.text(7.6, 3.85, 5.1, 2.9, [[('Kính ở chân trang: thêm khoảng 2 ms', {'bold': True, 'color': INK})], 'p99 ở trang chủ lên 17–18 ms, vượt ngân sách', '',
                                 [('Nên khoanh lại', {'bold': True, 'color': INK})], 'chỉ ở tầng Đầy đủ, không dùng khi xoay ngang', 'trang chỉ được ghi lại khi menu đang mở', 'không bao giờ làm mờ từng hàng'], 16, MUTED)
    d.foot('Xiaomi, Android 17, bản đo, 5 lượt xen kẽ, 100.013 đầu sách. Hai khoảng không chồng nhau.')

    # 10 keep what is needed
    start(topic['2'])
    for i, (big, a, b) in enumerate((('20', 'cuốn mỗi trang', 'trong 100.013 đầu sách; cuộn tới cuối mới tải tiếp'), ('200', 'sách gần nhất được nhớ', 'để mở trang sách cho nhanh; cuốn cũ tự bị đẩy ra'),
                                     ('16 KB', 'bộ đệm khi tải bản cập nhật', 'ghi thẳng ra đĩa và băm ngay, không nạp cả file vào RAM'))):
        x = 0.6 + i * 4.1
        d.box(x, 1.8, 3.9, 2.95, TEAL)
        d.text(x + 0.3, 1.95, 3.4, 0.95, big, 48, WHITE, bold=True, anchor='m')
        d.text(x + 0.3, 3.0, 3.4, 0.4, a, 18, WHITE, bold=True)
        d.text(x + 0.3, 3.5, 3.35, 1.1, b, 15, WHITE)
    for x, a, b in ((0.6, 'Chỉ tạo khi có người dùng tới', 'kho sách offline và bộ gợi ý'), (6.75, 'Một HTTP client gốc', 'API, ảnh và tải bản cập nhật dùng chung bể kết nối')):
        d.box(x, 5.0, 5.95, 1.55, TINT)
        d.text(x + 0.3, 5.22, 5.4, 0.4, a, 18, INK, bold=True)
        d.text(x + 0.3, 5.75, 5.4, 0.6, b, 15, MUTED)
    d.foot('Trần 200 sách có kiểm thử (SeenTitlesTest). Các mục còn lại chưa đo riêng.')

    # 11 images
    start(topic['2'])
    d.picture(shot('light-catalog.jpg').crop((0, 340, 619, 1100)), 0.6, 1.8, 4.85, 'Bìa sách vẽ bằng mã: nền màu và tên sách')
    for i, (a, b) in enumerate((('Bìa thật', 'tải qua Coil: có bộ đệm, giải mã theo cỡ khung hiển thị'), ('Chưa có bìa', 'app tự vẽ: một màu nền cố định theo tên, và tên sách'),
                                ('Icon', 'vẽ từ nét, không phải ảnh'), ('Phông chữ', 'một file 277 KB cho mọi độ đậm'))):
        y = 1.8 + i * 0.94
        d.box(5.0, y, 7.7, 0.82, TINT)
        d.text(5.25, y, 1.9, 0.82, a, 17, INK, bold=True, anchor='m')
        d.text(7.1, y, 5.45, 0.82, b, 15, MUTED, anchor='m')
    d.box(5.0, 5.62, 7.7, 1.03, TEAL, [[('0 ', {'size': 30, 'bold': True}), ('ảnh bitmap trong tài nguyên của gói cài đặt', {'size': 18, 'bold': True})]], 18, WHITE)
    d.foot('Đệm và giải mã theo cỡ là mặc định của Coil. Dữ liệu đo chưa có ảnh bìa, nên chưa có số về giải mã ảnh.')

    # 12 memory
    start(topic['2'])
    names = {'scrollHome': 'Trang chủ', 'openMenu': 'Mở menu', 'openBook': 'Mở sách', 'scrollList': 'Danh sách dài'}
    mem = [med('results-xiaomi-now', k, 'now', 'pssKb') / 1024 for k in names]
    d.chart(0.6, 1.75, 7.6, 4.95, [*names.values(), 'Mục tiêu'], [('PSS', [*mem, 150])], 'Bộ nhớ của app, PSS trung vị (MB)',
            [[*(f'{v:.0f}' for v in mem), '150']], [TEAL], top=170, point_colors=[TEAL] * 4 + [SAND])
    rss = [med('results-xiaomi-now', k, 'now', 'rssKb') / 1024 for k in names]
    for y, a, b, c, ink in ((1.8, 'PSS: đọc số này', 'phần dùng chung được chia đều cho các app', TEAL, WHITE),
                            (4.25, f'RSS: {min(rss):.0f}–{max(rss):.0f} MB', 'tính trọn cả thư viện mà mọi app trên máy cùng dùng, nên không so với mục tiêu', TINT, INK)):
        d.box(8.5, y, 4.2, 2.25, c)
        d.text(8.8, y + 0.3, 3.7, 0.5, a, 20, ink, bold=True)
        d.text(8.8, y + 0.95, 3.65, 1.2, b, 16, ink)
    d.foot(f'Xiaomi, bản đo, 5 lượt mỗi thao tác. Lượt cao nhất: {n1(max(pss))} MB. Chưa có ảnh bìa thật.')

    # 13 offline search
    start(topic['6'])
    flow = [('Người dùng gõ', '“Đường Kách”', SAND, INK), ('Bỏ dấu', 'duong kach', SAND, INK), ('Hỏi chỉ mục', 'duong*  kach*', TEAL, WHITE), ('Đủ 50 thì dừng', 'khớp ở tên đứng trước', TEAL, WHITE)]
    for i, (a, b, c, ink) in enumerate(flow):
        x = 0.6 + i * 3.117
        d.box(x, 1.85, 2.75, 1.6, c, [[(a, {'bold': True, 'size': 18})], b], 16, ink)
        if i < 3:
            d.arrow(x + 2.78, 2.5, 0.29, 0.28)
    items = [('FTS4', 'có sẵn trong Android, không thêm thư viện. Chỉ mục tra thẳng tới sách, không đọc từ đầu'), ('Tiền tố 2 và 3 chữ', 'làm sẵn, vì người ta hay tìm khi mới gõ dở'),
             ('Không giữ bản sao chữ', 'cả kho 100 nghìn sách chiếm 26,0 MB'), ('Một quy tắc bỏ dấu', 'dùng cho cả sách lẫn chữ gõ vào; sách làm một lần lúc nạp')]
    for i, (a, b) in enumerate(items):
        x, y = 0.6 + (i % 2) * 6.15, 3.9 + (i // 2) * 1.45
        d.box(x, y, 5.95, 1.3, TINT)
        d.text(x + 0.3, y + 0.17, 5.4, 0.35, a, 17, INK, bold=True)
        d.text(x + 0.3, y + 0.57, 5.4, 0.65, b, 15, MUTED)
    d.foot('Kho offline chỉ phục vụ danh sách. Số bản còn và trang chi tiết vẫn cần mạng.')

    # 14 index vs scan
    start(topic['6'])
    d.chart(0.6, 1.75, 6.6, 4.95, ['Quét hết 100 nghìn dòng', 'Dùng chỉ mục FTS4'], [('p95', [32.34, 0.76])], 'Thời gian tìm, p95 (ms), SQLite trên laptop', [['32,3', '0,8']], [GREY], top=38,
            point_colors=[GREY, RUST])
    d.box(7.6, 1.8, 5.1, 4.85, TEAL)
    d.text(7.9, 2.05, 4.5, 0.75, 'Số của chính app, trên emulator', 18, WHITE, bold=True)
    for i, (a, b) in enumerate((('3,9 ms', 'một nửa số lần tìm'), ('5,0 ms', '95% số lần tìm'), ('8,2 ms', 'lần chậm nhất'))):
        d.text(7.9, 2.95 + i * 0.95, 2.1, 0.8, a, 29, WHITE, bold=True, anchor='m')
        d.text(10.05, 2.95 + i * 0.95, 2.5, 0.8, b, 16, WHITE, anchor='m')
    d.text(7.9, 5.9, 4.5, 0.5, 'Mục tiêu: dưới 50 ms', 16, WHITE, anchor='m')
    d.foot('Trái: trung vị 3 lần chạy, chỉ để so hai cách. Phải: 300 truy vấn, 100 nghìn sách tạo ngẫu nhiên, bản debug, 1 lần chạy.')

    # 15 swap
    start(topic['6'])
    d.box(0.6, 1.85, 8.3, 1.5, TEAL, [[('Danh mục cũ', {'bold': True, 'size': 20})], 'người dùng vẫn tìm ở đây trong suốt lúc nạp'], 16, WHITE)
    for i in range(4):
        d.box(0.6 + i * 2.1, 4.1, 1.95, 1.2, GOLD if i < 3 else SAND, ['5000 cuốn'] if i < 3 else ['…'], 16, INK, bold=True, name='Khối')
    d.text(0.6, 5.5, 8.3, 0.9, [[('Bảng tạm', {'bold': True, 'color': INK, 'size': 18})], 'mỗi khối một giao dịch, câu lệnh biên dịch sẵn'], 15, MUTED)
    d.arrow(9.05, 3.35, 0.55, 0.45)
    d.box(9.8, 2.3, 2.9, 2.6, RUST, [[('Đổi tên bảng', {'bold': True, 'size': 20})], 'trong một giao dịch: hoặc bản mới trọn vẹn, hoặc vẫn bản cũ'], 15, WHITE)
    d.text(9.8, 5.2, 2.9, 1.3, [[('33,9 s', {'bold': True, 'size': 30, 'color': INK})], 'nạp 100 nghìn sách, chạy nền'], 15, MUTED)
    d.foot('Emulator, bản debug, 1 lần chạy. WAL cho phép đọc trong lúc ghi. Danh mục đổi thì app tải lại toàn bộ.')

    # 16 threads
    start(topic['3'])
    for i, (a, b, work, c) in enumerate((('Luồng chính', 'chỉ để vẽ', ['chạm, cuộn', 'vẽ khung hình', 'trạng thái màn'], TEAL), ('Luồng IO', 'chờ đĩa, chờ mạng', ['kho sách SQLite', 'kho khoá', 'tải bản cập nhật'], GREY),
                                         ('Luồng tính toán', 'dùng CPU', ['vẽ mã QR', 'kiểm tra thiết bị', 'mở lại phiên'], GREY))):
        y = 1.8 + i * 1.12
        d.box(0.6, y, 2.9, 0.98, c, [[(a, {'bold': True, 'size': 18})], b], 14, WHITE)
        for j, t in enumerate(work):
            d.box(3.65 + j * 3.05, y, 2.95, 0.98, TINT, t, 16, INK, name='Việc')
    d.box(0.6, 5.35, 12.1, 1.3, TINT)
    d.text(0.9, 5.5, 11.5, 0.4, 'Một ổ khoá cho việc xin phiên mới', 18, INK, bold=True)
    d.text(0.9, 5.97, 11.5, 0.5, 'nhiều yêu cầu cùng hết hạn: cái đầu đi xin, những cái sau dùng chung kết quả', 16, MUTED)
    d.foot('Ổ khoá có kiểm thử (AuthRefreshTest). Lợi ích của việc tách luồng chưa đo riêng.')

    # 17 background work
    start(topic['3'])
    d.table(0.6, 1.8, [4.2, 3.2, 4.7], [
        ['Việc', 'Khi nào', 'Điều kiện'],
        ['Kiểm tra danh mục', 'mỗi lần mở app', 'có mạng; không đổi thì server trả 0 byte'],
        ['Đồng bộ danh mục', 'mỗi ngày', 'mạng không tính phí, pin không yếu'],
        ['Báo sách đặt trước đã về', '15 phút', 'người dùng bật và đang đăng nhập'],
        ['Nhắc hạn trả', 'báo thức không chính xác', 'tính trên máy, không cần server'],
        ['Kiểm tra bản cập nhật', 'nhiều nhất 6 giờ một lần', 'chỉ ở bản phát hành'],
        ['Hỏi trạng thái mã QR nạp tiền', '3 giây', 'dừng khi trả xong, hết hạn hoặc rời màn'],
        ['Bật đầu đọc NFC', 'khi màn chạm đang mở', 'rời màn là tắt'],
    ], size=15, row_h=0.6)
    d.foot('Lượng pin tiết kiệm được: chưa đo.')

    # 18 fewer requests
    start(topic['3'])
    d.chart(0.6, 1.75, 5.9, 4.95, ['Không nén', 'Nén gzip', 'Không đổi (304)'], [('byte', [20205, 5599, 0])], 'Tải danh mục 73 đầu sách (byte)', [['20.205', '5.599', '0']], [TEAL], top=23500,
            point_colors=[GREY, TEAL, TEAL])
    for i, (a, b) in enumerate((('300 ms', 'chờ sau phím cuối rồi mới tìm, huỷ câu hỏi cũ'), ('15 giây', 'mở lại cùng cuốn sách thì dùng câu trả lời cũ'), ('60 giây', 'danh mục còn mới thì không tự tải lại'))):
        y = 1.8 + i * 1.22
        d.box(6.9, y, 5.8, 1.08, TINT)
        d.text(7.15, y, 1.75, 1.08, a, 23, RUST, bold=True, anchor='m')
        d.text(8.95, y, 3.6, 1.08, b, 16, INK, anchor='m')
    d.box(6.9, 5.5, 5.8, 1.15, TEAL, 'Cả thư viện chung một Wi-Fi: server cho 120 yêu cầu mỗi phút cho mỗi địa chỉ', 17, WHITE, bold=True, margin=0.25)
    d.foot('Phần thân của câu trả lời, đo bằng curl trên server demo ngày 16/12/2026. Kéo xuống thì luôn hỏi lại.')

    # 19 recommender
    start(topic['5'])
    for i, (a, b) in enumerate((('Đọc sở thích', 'sách đang mượn, đã mượn, đã đặt; sau 90 ngày còn nặng một nửa'), ('Cái hiếm nặng hơn', 'một tác giả ít sách nói lên sở thích hơn một chủ đề ai cũng đọc'),
                                ('Chấm độ giống', 'so với từng cuốn khác; mỗi tác giả tối đa hai cuốn'))):
        x = 0.6 + i * 4.25
        d.box(x, 1.8, 3.6, 2.35, TEAL)
        d.text(x + 0.25, 2.05, 3.15, 0.45, a, 20, WHITE, bold=True)
        d.text(x + 0.25, 2.65, 3.15, 1.4, b, 16, WHITE)
        if i < 2:
            d.arrow(x + 3.72, 2.8, 0.4, 0.34)
    d.box(0.6, 4.5, 5.95, 2.15, TINT)
    d.text(0.9, 4.62, 2.2, 1.0, '≤ 15', 44, RUST, bold=True, anchor='m')
    d.text(3.0, 4.62, 3.4, 1.0, 'yêu cầu cho một lần gợi ý', 17, INK, bold=True, anchor='m')
    d.text(0.9, 5.7, 5.4, 0.8, 'server giới hạn 20 mỗi phút; sách vừa thấy trong danh sách thì không hỏi lại', 15, MUTED)
    d.box(6.75, 4.5, 5.95, 2.15, TINT)
    d.text(7.05, 4.75, 5.4, 0.4, 'Không phải mô hình học sâu', 18, INK, bold=True)
    d.text(7.05, 5.25, 5.4, 1.3, 'TF-IDF và cosine, chạy ngay trên máy. Hồ sơ sở thích chỉ nằm trong bộ nhớ, đăng xuất là xoá', 16, MUTED)
    d.foot('Có kiểm thử cho cách tính và cho số yêu cầu. Chưa đánh giá gợi ý có hợp ý người đọc không.')

    # 20 R8
    start(topic['7'])
    d.chart(0.6, 1.75, 6.6, 4.95, ['Tắt R8', 'Bật R8'], [('MB', [13.165, 3.391])], 'Kích thước APK (MB)', [['13,17', '3,39']], [GREY], top=15, point_colors=[GREY, RUST])
    d.box(7.6, 1.8, 5.1, 2.3, TINT)
    d.text(7.9, 2.0, 4.5, 0.4, 'R8: được cả hai mặt', 19, INK, bold=True)
    d.text(7.9, 2.5, 4.5, 1.5, ['bỏ mã và tài nguyên thừa, rút gọn tên', 'xoá mọi lệnh ghi log, kể cả của thư viện', 'khó đọc ngược hơn'], 16, MUTED, gap=4)
    d.box(7.6, 4.35, 5.1, 2.3, TINT)
    d.text(7.9, 4.55, 4.5, 0.4, 'Baseline Profile: không thấy khác', 19, INK, bold=True)
    d.text(7.9, 5.05, 4.5, 1.5, ['p90 có hồ sơ riêng: 12–16 ms', 'p90 không có: 12–15 ms', 'thư viện đã mang sẵn hồ sơ của chúng'], 16, MUTED, gap=4)
    d.foot('APK chưa ký, cùng mã nguồn 09987db, chỉ đổi hai cờ. Hồ sơ: 3 và 2 lượt, chưa đo khởi động nguội.')

    # 21 what did not help
    start()
    base = [med('results-xiaomi-base', 'openBook', 'base', 'p90'), med('results-xiaomi-base', 'scrollHome', 'base', 'p90')]
    now = [med('results-xiaomi-now', 'openBook', 'now', 'p90'), med('results-xiaomi-now', 'scrollList', 'now', 'p90')]
    d.text(0.6, 1.8, 5.2, 0.4, 'Làm xong, đo lại, không khác', 19, INK, bold=True)
    for i, (a, b) in enumerate((('Hiệu ứng nhấn viết lại', 'cuộn không nhanh hơn'), ('Hồ sơ biên dịch tự viết', 'p90 không đổi'))):
        y = 2.4 + i * 1.3
        d.box(0.6, y, 5.2, 1.12, TINT)
        d.text(0.9, y + 0.17, 4.7, 0.4, a, 17, INK, bold=True)
        d.text(0.9, y + 0.58, 4.7, 0.4, b, 15, MUTED)
    d.box(0.6, 5.2, 5.2, 1.45, RUST, 'Giao diện mới nặng hơn bản đầu, nhưng vẫn trong ngân sách 16,7 ms ở p90', 18, WHITE, bold=True, margin=0.25)
    d.chart(6.2, 1.75, 6.5, 4.95, ['Mở sách', 'Cuộn danh sách'], [('Bản đầu tiên', base), ('Bản hiện tại', now)], 'Thời gian khung, p90 (ms)', [[f'{v:.0f}' for v in base], [f'{v:.0f}' for v in now]],
            [SAND, RUST], top=17, legend=True)
    d.foot('Biểu đồ: Xiaomi, bản đo, 5 lượt, hai khoảng không chồng nhau. “Bản hiện tại” là bản đo ngày 28/11/2026.')

    # 22 missing
    start()
    for i, (a, b) in enumerate((('Máy giá rẻ', 'chưa có số nào, trong khi mục tiêu viết cho loại máy này'), ('Ảnh bìa thật', 'chưa đo cuộn và bộ nhớ khi phải giải mã ảnh'),
                                ('Chạm để mượn, và pin', 'chưa đo lần nào'), ('Khởi động', 'mới đo trên emulator; màn chào cố ý giữ ít nhất 0,7 giây'))):
        x, y = 0.6 + (i % 2) * 6.15, 1.8 + (i // 2) * 1.75
        d.box(x, y, 5.95, 1.55, TINT)
        d.box(x + 0.25, y + 0.45, 0.65, 0.65, GREY, str(i + 1), 20, WHITE, bold=True, shape=MSO_SHAPE.OVAL, margin=0)
        d.text(x + 1.15, y + 0.25, 4.6, 0.4, a, 19, INK, bold=True)
        d.text(x + 1.15, y + 0.72, 4.6, 0.75, b, 15, MUTED)
    d.box(0.6, 5.45, 12.1, 1.2, TEAL, [[('Việc tiếp theo: ', {'bold': True, 'color': GOLD}), ('mượn một chiếc điện thoại rẻ tiền và chạy lại đúng bộ đo này', {'bold': True})]], 20, WHITE)
    d.foot('Lệnh chạy lại từng phép đo ở slide dự phòng D4.')

    # 23 close
    s = start(dark=True)
    s.placeholders[1]._element.getparent().remove(s.placeholders[1]._element)
    place(s.shapes.title, 0.6, 0.7, 12.1, 1.0)
    for i, (a, b) in enumerate((('Việc thừa thì đừng làm', 'không dựng, không tải, không hỏi lại'), ('Việc nặng thì đừng làm ở luồng vẽ', 'đưa sang luồng khác, hoặc làm sẵn từ trước'), ('Chưa đo thì chưa được nói là nhanh hơn', 'và nói cả khi kết quả không như ý'))):
        y = 2.2 + i * 1.55
        d.box(0.6, y + 0.05, 0.95, 0.95, GOLD, str(i + 1), 30, INK, bold=True, shape=MSO_SHAPE.OVAL, margin=0)
        d.text(1.95, y, 10.5, 0.6, a, 28, WHITE, bold=True, anchor='m')
        d.text(1.95, y + 0.62, 10.5, 0.45, b, 18, SAND)
    if next(it, None):
        raise SystemExit('KICH-BAN.md has more slides than build.py')

    # backup
    for n, keys in (('D1', '1'), ('D2', '26'), ('D3', '357')):
        rows = [r for k in keys for r in count[topic[k]]]
        d.slide(f'{n}. ' + {'D1': 'Giao diện và đồ hoạ', 'D2': 'Bộ nhớ, tính toán', 'D3': 'Lập lịch, AI, bảo mật'}[n], 'Dự phòng · ' + ', '.join('chủ đề ' + k for k in keys))
        d.table(0.6, 1.65, [4.35, 2.45, 1.55, 3.75], [['Kỹ thuật', 'File', 'Trạng thái', 'Kết quả hoặc tác dụng'], *([r['name'], r['file'], r['status'], r['note']] for r in rows)],
                size=11, row_h=0.43 if len(rows) < 11 else 0.395, status_col=2)
    d.slide('D4. Chạy lại từng phép đo', 'Dự phòng')
    d.table(0.6, 1.8, [3.3, 8.8], [['Phép đo', 'Lệnh, từ thư mục gốc của repo'],
        ['Tìm offline', 'cd android && ./gradlew connectedDebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=shelftap.android.catalog.OfflineSearchBenchmark'],
        ['Khung hình, bộ nhớ', "optimization/ui-ux/measure/measure.ps1 -Serial <máy> -Apks 'a=<apk>','b=<apk>' -Rounds 5 -Tier auto -Out <thư mục>"],
        ['Chỉ mục so với quét', 'python3 optimization/presentation/fts_vs_scan.py'],
        ['Kích thước APK', 'cd android && ./gradlew :app:assembleRelease -Pshelftap.allowUnpinnedRelease=true, rồi đổi isMinifyEnabled và isShrinkResources thành false và build lại'],
        ['Tải danh mục', "curl -s -o /dev/null -w '%{size_download}' [-H 'Accept-Encoding: gzip' | -H 'If-None-Match: <etag>'] 'https://<server>/api/catalog?size=5000'"],
    ], size=14, row_h=0.75)


# ---------------------------------------------------------------- script as Word

def script_docx(sc, qa, path):
    doc = Document()
    sec = doc.sections[0]
    sec.page_width, sec.page_height = Cm(21), Cm(29.7)
    sec.left_margin = sec.right_margin = sec.top_margin = sec.bottom_margin = Cm(2.2)
    for st in ('Normal', 'Title', 'Heading 1', 'Heading 2'):
        f = doc.styles[st].font
        f.name = FONT
        rf = doc.styles[st].element.get_or_add_rPr().get_or_add_rFonts()
        for a in list(rf.attrib):
            del rf.attrib[a]
        for a in ('ascii', 'hAnsi', 'cs', 'eastAsia'):
            rf.set('{http://schemas.openxmlformats.org/wordprocessingml/2006/main}' + a, FONT)
    doc.styles['Normal'].font.size = DPt(12)
    doc.styles['Normal'].paragraph_format.line_spacing = 1.3
    doc.add_heading('Kịch bản: tối ưu ứng dụng Android ShelfTap', 0)
    doc.add_paragraph(f'{len(sc)} slide, {clock(sum(s["sec"] for s in sc))} phút. Nói theo cách của mình, miễn giữ đúng con số.')
    tb = doc.add_table(rows=1, cols=3, style='Light Grid Accent 1')
    for c, t in zip(tb.rows[0].cells, ('Slide', 'Tiêu đề', 'Mốc')):
        c.text = t
    tb.autofit = False
    for col, w in zip(tb.columns, (1.5, 11.1, 4.0)):
        col.width = Cm(w)
    at = 0
    for i, s in enumerate(sc, 1):
        for c, t in zip(tb.add_row().cells, (str(i), s['title'], f'{clock(at)} đến {clock(at + s["sec"])}')):
            c.text = t
        s['from'] = at
        at += s['sec']
    for row in tb.rows:
        for c, w in zip(row.cells, (1.5, 11.1, 4.0)):
            c.width = Cm(w)
    doc.add_page_break()
    for i, s in enumerate(sc, 1):
        doc.add_heading(f'Slide {i}. {s["title"]} ({clock(s["from"])} đến {clock(s["from"] + s["sec"])})', 2)
        for p in s['Lời nói'].split('\n\n'):
            doc.add_paragraph(p)
        for k in ('Thao tác', 'Nguồn'):
            if s.get(k):
                p = doc.add_paragraph()
                r = p.add_run(f'{k}: ')
                r.bold, r.font.size = True, DPt(10)
                p.add_run(s[k]).font.size = DPt(10)
    doc.add_heading('Hỏi đáp', 1)
    for q, a in qa:
        doc.add_paragraph().add_run(q).bold = True
        doc.add_paragraph(a)
    doc.core_properties.title = 'Kịch bản: tối ưu ứng dụng Android ShelfTap'
    doc.core_properties.author = 'Nhóm ShelfTap'
    doc.save(path)


def main():
    sc, qa = load_script()
    tech = load_techniques()
    if str(len(tech)) not in sc[0]['title'] or str(len(tech)) not in sc[2]['title']:
        raise SystemExit(f'{len(tech)} techniques, but the titles of slides 1 and 3 say otherwise')
    OUT.mkdir(exist_ok=True)
    d = Deck()
    slides(d, sc, tech)
    d.prs.core_properties.title, d.prs.core_properties.author = sc[0]['title'], 'Nhóm ShelfTap'
    files = [OUT / 'ToiUu-ShelfTap.pptx', OUT / 'KichBan-ToiUu-ShelfTap.docx']
    d.prs.save(files[0])
    script_docx(sc, qa, files[1])
    print(f'{len(sc)} slides, {clock(sum(s["sec"] for s in sc))}, {len(tech)} techniques')


if __name__ == '__main__':
    main()
