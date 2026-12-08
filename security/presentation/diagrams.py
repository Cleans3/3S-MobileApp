#!/usr/bin/env python3
"""Diagrams for the security pack, drawn with Pillow so they are reproducible (no hand-made images).

build.py calls render_all(); run this file directly to draw them without building the documents.
Every number on a chart comes from security/EVIDENCE.md through build.load_data().
Output: out/img/*.png (generated; edit this file, not the PNGs). Canvases are about 1800 px wide so that
text stays at least 12 pt when a diagram fills a slide; the slide's own Nguồn line carries the source.
"""
from pathlib import Path

from PIL import Image, ImageDraw, ImageFont

# DejaVu Sans on Linux; on a machine without it (Windows) Arial, which also covers Vietnamese.
_FONTS = [('/usr/share/fonts/truetype/dejavu/DejaVuSans.ttf', '/usr/share/fonts/truetype/dejavu/DejaVuSans-Bold.ttf'),
          ('C:/Windows/Fonts/arial.ttf', 'C:/Windows/Fonts/arialbd.ttf')]
FONT, FONT_B = next((r, b) for r, b in _FONTS if Path(r).is_file() and Path(b).is_file())
INK, MUTED, ACCENT, LINE = (27, 31, 36), (70, 77, 88), (30, 70, 209), (110, 118, 130)
SOFT, WARN, OK = (243, 245, 250), (239, 108, 0), (46, 125, 50)
STATUS_COLOR = {'VERIFIED': (46, 125, 50), 'IMPLEMENTED': (30, 70, 209), 'PARTIAL': (249, 168, 37),
                'KNOWN LIMIT': (239, 108, 0), 'PLANNED': (117, 117, 117)}


def font(size, bold=False):
    return ImageFont.truetype(FONT_B if bold else FONT, size)


def wrap(draw, text, fnt, width):
    lines = []
    for para in text.split('\n'):
        cur = ''
        for word in para.split(' '):
            trial = (cur + ' ' + word).strip()
            if draw.textlength(trial, font=fnt) <= width or not cur:
                cur = trial
            else:
                lines.append(cur)
                cur = word
        lines.append(cur)
    return lines


def box(d, xy, title, body='', fill=SOFT, edge=ACCENT, title_size=36, body_size=29):
    x0, y0, x1, y1 = xy
    d.rounded_rectangle(xy, radius=20, fill=fill, outline=edge, width=4)
    ft, fb = font(title_size, True), font(body_size)
    y = y0 + 14
    for ln in wrap(d, title, ft, x1 - x0 - 32):
        d.text((x0 + 16, y), ln, font=ft, fill=INK)
        y += title_size + 8
    if body:
        y += 4
        for ln in wrap(d, body, fb, x1 - x0 - 32):
            d.text((x0 + 16, y), ln, font=fb, fill=MUTED)
            y += body_size + 7
    if y > y1:
        raise SystemExit(f'diagram box "{title}" overflows by {y - y1} px')
    return y


def arrow(d, a, b, label='', size=28, color=LINE, dx=0, dy=-38, width=5):
    d.line([a, b], fill=color, width=width)
    ax, ay = a
    bx, by = b
    ddx, ddy = bx - ax, by - ay
    n = (ddx * ddx + ddy * ddy) ** 0.5 or 1
    ux, uy = ddx / n, ddy / n
    p1 = (bx - 24 * ux + 12 * uy, by - 24 * uy - 12 * ux)
    p2 = (bx - 24 * ux - 12 * uy, by - 24 * uy + 12 * ux)
    d.polygon([b, p1, p2], fill=color)
    if label:
        f = font(size, True)
        w = d.textlength(label, font=f)
        d.text(((ax + bx) / 2 - w / 2 + dx, (ay + by) / 2 + dy), label, font=f, fill=INK)


def luong_du_lieu(path):
    im = Image.new('RGB', (1400, 760), 'white')
    d = ImageDraw.Draw(im)
    box(d, (5, 190, 375, 570), 'Thẻ thư viện', 'Khoá RSA không rời chip. Hồ sơ mã hoá AES. PIN thử 3 lần.', edge=OK, title_size=34, body_size=28)
    box(d, (455, 5, 825, 340), 'Ứng dụng Android', 'Token mã hoá trong Keystore; access token ở RAM.', title_size=34, body_size=28)
    box(d, (455, 420, 825, 755), 'Desktop: quầy, kiosk', 'Token chỉ ở RAM; PIN tới thẻ, không tới server.', title_size=34, body_size=28)
    arrow(d, (455, 230), (375, 320), 'NFC', size=30, dx=-30, dy=-70)
    arrow(d, (455, 540), (375, 440), 'PC/SC', size=30, dx=-30, dy=14)
    d.rounded_rectangle((905, 5, 1395, 755), radius=26, outline=ACCENT, width=5, fill=(250, 251, 255))
    d.text((925, 14), 'Server quyết định', font=font(32, True), fill=ACCENT)
    box(d, (925, 70, 1380, 360), 'Server', 'TLS, JWT, phân quyền, nghiệp vụ, ví, kiểm toán.', title_size=34, body_size=28)
    box(d, (925, 470, 1380, 740), 'PostgreSQL', 'Băm mật khẩu, ví, lịch sử; CCCD chưa mã hoá.', edge=WARN, title_size=34, body_size=28)
    arrow(d, (1150, 360), (1150, 470), 'JDBC', size=28, dx=62, dy=-18)
    arrow(d, (825, 150), (925, 190), 'HTTPS', size=28, dx=-4, dy=-48)
    arrow(d, (825, 590), (925, 330), 'HTTPS', size=28, dx=-28, dy=28)
    im.save(path)


def khoa_the(path):
    im = Image.new('RGB', (1400, 700), 'white')
    d = ImageDraw.Draw(im)
    box(d, (5, 5, 300, 150), 'PIN + salt', '6 số + 16 byte', title_size=30, body_size=27)
    box(d, (380, 5, 760, 150), 'KEK_pin', 'SHA-256(salt ‖ PIN)', title_size=30, body_size=27)
    box(d, (840, 5, 1130, 150), 'wrapPin', 'AES-ECB(KEK, DK)', title_size=30, body_size=27)
    arrow(d, (300, 78), (380, 78)); arrow(d, (760, 78), (840, 78))
    box(d, (5, 210, 300, 355), 'K_master', 'chỉ ở server', title_size=30, body_size=27, edge=WARN)
    box(d, (380, 210, 760, 355), 'K_admin', 'HMAC(K_master, cardId)', title_size=30, body_size=27)
    box(d, (840, 210, 1130, 355), 'wrapAdmin', 'AES-ECB(K_admin, DK)', title_size=30, body_size=27)
    arrow(d, (300, 283), (380, 283)); arrow(d, (760, 283), (840, 283))
    box(d, (1215, 95, 1395, 265), 'DK', 'khoá dữ liệu', title_size=32, body_size=26, edge=OK)
    arrow(d, (1130, 78), (1215, 140)); arrow(d, (1130, 283), (1215, 220))
    box(d, (1130, 380, 1395, 520), 'Hồ sơ, ảnh', 'AES-128-CBC', title_size=30, body_size=27)
    arrow(d, (1305, 265), (1305, 380))
    box(d, (5, 430, 1050, 690), 'Khoá RSA-2048 sinh trên chip', 'Khoá riêng không rời chip. Chip ký SHA-256(cardId ‖ nonce); server kiểm bằng khoá công khai ghi một lần.', title_size=32, body_size=28, edge=OK)
    im.save(path)


def vong_doi_token(path):
    im = Image.new('RGB', (1400, 600), 'white')
    d = ImageDraw.Draw(im)
    box(d, (5, 5, 440, 270), '1. Đăng nhập', 'Access JWT 15 phút; refresh 256 bit, 30 ngày.', title_size=32, body_size=28)
    box(d, (480, 5, 920, 270), '2. Nơi lưu', 'Server: SHA-256. Máy: AES-256-GCM, khoá Keystore.', title_size=32, body_size=28)
    box(d, (960, 5, 1395, 270), '3. Làm mới', 'Refresh cũ bị thu hồi, cấp mới, gắn mã thiết bị.', title_size=32, body_size=28)
    arrow(d, (440, 138), (480, 138), width=4); arrow(d, (920, 138), (960, 138), width=4)
    box(d, (300, 350, 1100, 590), '4. Dùng lại token đã xoay vòng', 'Server thu hồi cả họ token; app xoá kho, đăng xuất, báo đỏ.', title_size=32, body_size=28, edge=WARN)
    arrow(d, (1177, 270), (1100, 400), 'token cũ', size=26, dx=70, dy=-8)
    im.save(path)


def tien_do(path, data):
    rows = data['rows']
    comps = [('A', 'Ứng dụng Android'), ('S', 'Server'), ('C', 'Thẻ + xác thực thẻ'), ('D', 'Desktop / kiosk')]
    W, H = 1800, 620
    im = Image.new('RGB', (W, H), 'white')
    d = ImageDraw.Draw(im)
    statuses = list(STATUS_COLOR)
    mx = max(sum(1 for r in rows.values() if r['comp'] == c) for c, _ in comps)
    x0 = 420
    scale = (W - x0 - 30) / mx
    for i, (c, label) in enumerate(comps):
        y = 20 + i * 110
        d.text((10, y + 22), label, font=font(30), fill=INK)
        x = x0
        for s in statuses:
            n = sum(1 for r in rows.values() if r['comp'] == c and r['status'] == s)
            if n:
                d.rectangle((x, y, x + n * scale, y + 84), fill=STATUS_COLOR[s])
                fnt = font(32, True)
                tw = d.textlength(str(n), font=fnt)
                d.text((x + (n * scale - tw) / 2, y + 20), str(n), font=fnt, fill='white' if s != 'PARTIAL' else INK)
                x += n * scale
    lx = 10
    for s in statuses:
        d.rectangle((lx, 520, lx + 34, 554), fill=STATUS_COLOR[s])
        label = f"{s} ({sum(1 for r in rows.values() if r['status'] == s)})"
        d.text((lx + 46, 516), label, font=font(28), fill=INK)
        lx += 46 + d.textlength(label, font=font(28)) + 36
    im.save(path)


def render_all(outdir, data):
    outdir = Path(outdir)
    outdir.mkdir(parents=True, exist_ok=True)
    luong_du_lieu(outdir / 'luong-du-lieu.png')
    khoa_the(outdir / 'khoa-the.png')
    vong_doi_token(outdir / 'vong-doi-token.png')
    tien_do(outdir / 'tien-do.png', data)
    return sorted(p.name for p in outdir.glob('*.png'))


if __name__ == '__main__':
    import importlib.util
    spec = importlib.util.spec_from_file_location('build', Path(__file__).with_name('build.py'))
    build = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(build)
    print(render_all(build.OUT / 'img', build.load_data()))
