"""One short video (about 6 s) per function or effect of the member app, on an emulator, at a given window size, for the app as first cloned
(BASE) and the app now (NOW); with the frame times of the same function measured in a separate pass that is NOT recorded.

    python record_steps.py prepare  --serial emulator-5554 --window tall209 --build now --apk C:\\t\\apks\\cap-now.apk
    python record_steps.py list     tall209 now
    python record_steps.py stats    tall209 now                  # every step once, not recorded: frame times + proof each step works
    python record_steps.py step     tall209 now book-open        # ONE clip: record, pull, check, print the verdict
    python record_steps.py restore  --serial emulator-5554       # window size and density as found

Output (..\\report\\video\\<window>\\<build>\\): NN-<step>.mp4, steps\\NN-<step>.json|.screen.txt|.gfx.txt, stats\\..., state.json.

Why one command per clip: each clip is made, pulled and checked by one short command that then ends; nothing keeps running between clips,
every step first goes back to the catalog and sets up what it needs outside the clip (so no step depends on the one before), and a clip can
be looked at before the next one is made. Nothing speeds animations up: the system animation scales are read and must be 1. The app is
driven with `adb input` at a person's pace (swipes of 650 ms; typing letter by letter) and filmed by the system's `screenrecord`.

A real phone is never resized: `--window` other than the device's own is refused unless the serial is an emulator.
"""
import argparse
import json
import os
import re
import struct
import subprocess
import sys
import time
import traceback
import xml.etree.ElementTree as ET

sys.stdout.reconfigure(encoding='utf-8')
sys.stderr.reconfigure(encoding='utf-8')

ADB = os.path.join(os.environ.get('LOCALAPPDATA', ''), 'Android', 'Sdk', 'platform-tools', 'adb.exe')
HERE = os.path.dirname(os.path.abspath(__file__))
OUT = os.path.normpath(os.path.join(HERE, '..', 'report', 'video'))
NO_WINDOW = 0x08000000
SWIPE_MS = 650
CLIP_S = 6.0          # target length of a clip: about 1 s still, the action, the rest still
PRE_S = 1.0
LONG_EDGE = 960
BITRATE = 4000000
# The commit the recorded build was made from (the capture APK is a patched copy of it). Clips and numbers made before this was recorded
# are of 82b6be2.
COMMIT = os.environ.get('SHELFTAP_CAPTURE_COMMIT', '82b6be2')
PKG = {'now': 'shelftap.android', 'base': 'shelftap.android.base'}
ACTIVITY = 'shelftap.android.MainActivity'

# Window sizes (px, density) and what they stand for. dp = px * 160 / density.
WINDOWS = {
    'phone169':   (None, None, 'Điện thoại 16:9 (411 × 731 dp), cỡ gốc của emulator'),
    'tall209':    ('720x1600', 280, 'Điện thoại cao 20:9 (411 × 914 dp), phổ biến nhất hiện nay'),
    'ultra219':   ('1080x2520', 420, 'Siêu cao 21:9 (411 × 960 dp): màn trong Galaxy Z Flip8, màn ngoài Z TriFold / Z Fold8 Ultra (2026)'),
    'land':       ('1280x720', 280, 'Điện thoại xoay ngang (731 × 411 dp)'),
    'flipcover':  ('948x1048', 360, 'Màn ngoài gần vuông của Galaxy Z Flip8 (2026), 421 × 466 dp'),
    'widecover':  ('1248x1972', 480, 'Màn ngoài 10:16 của Galaxy Z Fold8 "wide" (2026), 416 × 657 dp'),
    'foldopen':   ('1800x2400', 420, 'Máy gập mở ra, 3:4 dọc (686 × 914 dp): khổ Vừa'),
    'trifold':    ('2160x1584', 320, 'Galaxy Z TriFold mở hết, 4:3 ngang (1080 × 792 dp): khổ Rộng (2026)'),
}


class Skip(Exception):
    """The function does not exist in this build or at this window size (said in the report as such)."""


def run(args, timeout=120, binary=False):
    p = subprocess.run([ADB] + args, capture_output=True, timeout=timeout)
    return p.stdout if binary else p.stdout.decode('utf-8', 'replace')


# ---------------------------------------------------------------------------------------------------------------- the device
class Dev:
    def __init__(self, st):
        self.st = st
        self.s = st['serial']
        self.build = st['build']
        self.pkg = PKG[self.build]

    def sh(self, cmd, timeout=120):
        return run(['-s', self.s, 'shell', cmd], timeout)

    def dump(self):
        """The accessibility tree: [(text, desc, (l, t, r, b), scrollable)]. uiautomator refuses while the screen is busy: try again."""
        last = ''
        for _ in range(6):
            last = self.sh('uiautomator dump /sdcard/ui.xml')
            if 'dumped' in last:
                xml = run(['-s', self.s, 'exec-out', 'cat', '/sdcard/ui.xml'], binary=True).decode('utf-8', 'replace')
                nodes = []
                for e in ET.fromstring(xml).iter('node'):
                    m = re.match(r'\[(-?\d+),(-?\d+)\]\[(-?\d+),(-?\d+)\]', e.get('bounds', ''))
                    if m:
                        nodes.append((e.get('text', ''), e.get('content-desc', ''), tuple(int(g) for g in m.groups()), e.get('scrollable') == 'true'))
                return nodes
            time.sleep(1.5)
        raise RuntimeError('uiautomator cannot read the screen: ' + last.strip())

    @staticmethod
    def find(pat, nodes, last=False, top=False):
        """Where to tap for the node whose text or description matches: its middle, or just under its top edge (a tall card)."""
        hit = None
        for text, desc, (l, t, r, b), _ in nodes:
            if r - l < 4 or b - t < 4:
                continue
            if re.search(pat, text) or re.search(pat, desc):
                y = t + min(90, (b - t) // 4) if top else (t + b) // 2
                hit = ((l + r) // 2, y)
                if not last:
                    return hit
        return hit

    @staticmethod
    def size(nodes):
        return max(n[2][2] for n in nodes), max(n[2][3] for n in nodes)

    def tap(self, p):
        self.sh('input tap %d %d' % p)

    def swipe(self, x, ya, yb, ms=SWIPE_MS):
        self.sh('input swipe %d %d %d %d %d' % (x, ya, x, yb, ms))

    def back(self):
        self.sh('input keyevent KEYCODE_BACK')

    def type_slowly(self, text):
        for ch in text:
            self.sh("input text '%s'" % ch)
            time.sleep(0.12)

    def scroll_point(self, nodes=None):
        """(x, y high, y low) in the largest scrollable area: a swipe from low to high shows what is further down."""
        nodes = nodes or self.dump()
        best, area = None, 0
        for _, _, (l, t, r, b), sc in nodes:
            if sc and (r - l) * (b - t) > area:
                best, area = (l, t, r, b), (r - l) * (b - t)
        if not best:
            w, h = self.size(nodes)
            return w // 2, int(h * 0.3), int(h * 0.8)
        l, t, r, b = best
        return (l + r) // 2, int(t + 0.25 * (b - t)), int(t + 0.75 * (b - t))

    def to_top(self):
        sp = self.scroll_point()
        for _ in range(5):
            self.swipe(sp[0], sp[1], sp[2], 150)
            time.sleep(0.4)
        time.sleep(1.0)

    def launch(self):
        self.sh('am force-stop ' + self.pkg)
        self.sh('am start -n %s/%s' % (self.pkg, ACTIVITY))
        time.sleep(7)

    def is_home(self, nodes):
        return bool(self.find(self.st['home'], nodes))

    def home(self):
        """Back to the catalog, whatever is on screen (outside any clip), settled."""
        for _ in range(5):
            nodes = self.dump()
            close = self.find(r'^(Đóng menu|Close menu)$', nodes)
            if close:
                self.tap(close); time.sleep(1.2); continue
            if self.is_home(nodes):
                time.sleep(0.8)
                return
            e = self.entry('Danh mục', 'Catalog', nodes)
            if e:
                self.tap(e); time.sleep(2.0); continue
            self.back(); time.sleep(1.5)
        self.launch()
        if not self.is_home(self.dump()) and not sign_in(self):
            raise RuntimeError('cannot get back to the catalog')

    def entry(self, vi, en, nodes=None):
        """Where to tap to go to a screen. BASE: a bottom bar with plain names. NOW: a menu behind the burger (opened here, outside the
        clip), or a rail / fixed menu always on screen whose entries are named 'Chuyển đến <name>' or carry the plain name."""
        nodes = nodes or self.dump()
        if self.build == 'base':
            return self.find(r'^(%s)$' % en, nodes)
        if not self.find(r'^(Đóng menu|Close menu)$', nodes):
            burger = self.find(r'^(Mở menu|Open menu)$', nodes)
            if burger:
                self.tap(burger); time.sleep(1.4)
                nodes = self.dump()
            else:
                e = self.find(r'^(Chuyển đến|Go to) (%s|%s)$' % (vi, en), nodes)
                return e or self.find(r'^(%s|%s)$' % (vi, en), nodes, last=True)
        return self.find(r'^(%s|%s)$' % (vi, en), nodes, last=True)

    def go(self, vi, en):
        self.home()
        e = self.entry(vi, en)
        if not e:
            raise Skip('không có mục "%s" trong điều hướng ở cỡ này' % vi)
        self.tap(e); time.sleep(3.0)

    def card(self):
        self.home(); self.to_top()
        for _ in range(8):
            nodes = self.dump()
            c = self.find(self.st['card'], nodes, top=self.build == 'now')
            if c:
                return c
            sp = self.scroll_point(nodes)
            self.swipe(sp[0], sp[2], sp[1], 400); time.sleep(0.8)
        raise Skip('không thấy thẻ sách nào')

    def see_all(self):
        self.home(); self.to_top()
        for _ in range(16):
            nodes = self.dump()
            c = self.find(r'^(Xem tất cả sách|See all books)$', nodes)
            if c:
                return c
            sp = self.scroll_point(nodes)
            self.swipe(sp[0], sp[2], sp[1], 300); time.sleep(0.6)
        raise Skip('không có nút "Xem tất cả sách"')

    def find_scrolling(self, pat, tries=8):
        """A node on the current screen, scrolling down (outside the clip) until it shows."""
        for _ in range(tries):
            nodes = self.dump()
            c = self.find(pat, nodes)
            if c:
                return c
            sp = self.scroll_point(nodes)
            self.swipe(sp[0], sp[2], sp[1], 400); time.sleep(0.8)
        return None



DEV_EMAIL = 'member@shelftap.test'


def dev_password():
    """The dev member's password, read at run time from server/.env (not committed), never written anywhere by this tool."""
    env = os.path.normpath(os.path.join(HERE, '..', '..', '..', 'server', '.env'))
    for line in open(env, encoding='utf-8'):
        if line.startswith('SHELFTAP_DEV_MEMBER_PASSWORD='):
            return line.split('=', 1)[1].strip()
    raise RuntimeError('SHELFTAP_DEV_MEMBER_PASSWORD not in server/.env')


def sign_in(d):
    """The app shows its login (the first clone logs out after a few idle minutes): sign the dev member in, outside any clip."""
    nodes = d.dump()
    if not d.find(r'^(Email)$', nodes) and not d.find(r'^(Đăng nhập vào ShelfTap)$', nodes):
        # the current app first shows its welcome screen: "Bắt đầu" opens the form (scroll to it on a short window)
        go = d.find_scrolling(r'^(Bắt đầu|Log in)$', 4)
        if not go:
            return False
        d.tap(go); time.sleep(2.5)
    # On a short window the fields and the button are below the fold: each is looked for, scrolling, right before it is used.
    email = d.find_scrolling(r'^(Email)$', 4)
    if not email:
        return False
    # The emulator's keyboard (Gboard, Vietnamese Telex) rewrites typed letters ("test" -> "tét"), and switching it back on while a field
    # has focus adds a character. So: keyboard off, clear and type both fields, press the button, and only then the keyboard back on.
    ime = d.sh('settings get secure default_input_method').strip()
    if ime and ime != 'null':
        d.sh('ime disable ' + ime); time.sleep(0.8)
    try:
        for pat, text in ((r'^(Email)$', DEV_EMAIL), (r'^(Password|Mật khẩu)$', dev_password())):
            field = d.find_scrolling(pat, 4)
            if not field:
                return False
            d.tap(field); time.sleep(0.6)
            d.sh('input keycombination KEYCODE_CTRL_LEFT KEYCODE_A'); time.sleep(0.2); d.sh('input keyevent KEYCODE_DEL'); time.sleep(0.2)
            d.sh("input text '%s'" % text); time.sleep(0.4)
        # the button: the current app names it "Đăng nhập bằng email và mật khẩu" (the heading above the form also reads "Đăng nhập")
        btn = d.find_scrolling(r'^(Log in|Đăng nhập bằng email và mật khẩu)$', 4)
        if not btn:
            return False
        d.tap(btn); time.sleep(7)
        return d.is_home(d.dump())
    finally:
        if ime and ime != 'null':
            d.sh('ime enable ' + ime); d.sh('ime set ' + ime)

# ---------------------------------------------------------------------------------------------------------------- the steps
# A step: name, what it shows (Vietnamese, for the report), a setup function that goes to where the step starts (outside the clip) and
# returns the action to film, the regex the screen must match at the end, a regex it must not match, and whether to relaunch afterwards.
STEPS = {'now': [], 'base': []}


def step(build, name, what, expect, forbid=None, relaunch=False, min_frames=10):
    def deco(fn):
        STEPS[build].append(dict(name=name, what=what, fn=fn, expect=expect, forbid=forbid, relaunch=relaunch, min_frames=min_frames))
        return fn
    return deco


def do(*calls):
    def act():
        for c in calls:
            c()
    return act


def pause(s):
    return lambda: time.sleep(s)


# The catalog of the current app: its bar title on a compact window; on a window with a rail or a side menu the bar says 'Danh mục' like the
# menu entry does, so the catalog's own content is the sign there (its heading, or a strip's 'see all' button).
HOME_NOW = r'^(Thư viện ShelfTap|ShelfTap library|Hôm nay đọc gì\?|Xem tất cả, .+|Xem tất cả sách)$'
HOME_NOW_TXT = r'^(Thư viện ShelfTap|ShelfTap library|Hôm nay đọc gì\?|Xem tất cả, .+|Xem tất cả sách)$'
HOME_BASE = r'\d+ available|All copies on loan'
CARD_NOW = r', (Còn|Đã cho mượn hết|\d+ available|All copies on loan)'
CARD_BASE = r'^(\d+ available|All copies on loan)$'
SEARCH_Q = 'Android'


def need(d, vi, en):
    d.home(); d.to_top(); e = d.entry(vi, en)
    if not e:
        raise Skip('không có mục "%s" trong điều hướng ở cỡ này' % vi)
    return e


def scrollable_point(d):
    """The scroll point of the screen, or Skip when nothing on it scrolls (the page fits the window: nothing to film)."""
    nodes = d.dump()
    if not any(n[3] for n in nodes):
        raise Skip('trang vừa khít cửa sổ, không có gì để cuộn')
    return d.scroll_point(nodes)


def cold_start(d):
    d.sh('am force-stop ' + d.pkg); d.sh('input keyevent KEYCODE_HOME'); time.sleep(2.5)

    def act():
        out = d.sh('am start -W -n %s/%s' % (d.pkg, ACTIVITY))
        m = re.search(r'TotalTime: (\d+)', out)
        d.extra['start_ms'] = int(m.group(1)) if m else None
        time.sleep(2.0)
    return act


def scroll_down(d):
    d.home(); d.to_top(); sp = d.scroll_point()
    return do(lambda: d.swipe(sp[0], sp[2], sp[1]), pause(1.6))


def scroll_up(d):
    d.home(); d.to_top(); sp = d.scroll_point()
    for _ in range(2):
        d.swipe(sp[0], sp[2], sp[1], 400); time.sleep(0.8)
    time.sleep(0.8)
    return do(lambda: d.swipe(sp[0], sp[1], sp[2]), pause(1.6))


def book_open(d):
    c = d.card()
    return do(lambda: d.tap(c), pause(2.2))


def book_back(d):
    c = d.card(); d.tap(c); time.sleep(3.0)
    return do(d.back, pause(1.8))


def book_back_gesture(d):
    # Tried on the Android 16 emulator with gesture navigation on: `input swipe` from x=0/1/5, `input touchscreen swipe` and a
    # DOWN/MOVE/UP `input motionevent` path all leave the book page open (the system back gesture is not started by injected events here).
    raise Skip('cử chỉ vuốt từ mép không giả lập được bằng adb trên emulator này (đã thử 4 cách); xem nút back ở bước trước')
    if d.sh('settings get secure navigation_mode').strip() != '2':
        raise Skip('máy không dùng điều hướng bằng cử chỉ')
    c = d.card(); d.tap(c); time.sleep(3.0)
    w, h = d.size(d.dump())
    return do(lambda: d.sh('input swipe 2 %d %d %d 900' % (h // 2, int(w * 0.7), h // 2)), pause(1.8))


def search(d):
    d.home(); d.to_top()
    f = d.find(r'^(Tên sách, tác giả, ISBN|Search|Search the catalog|Title, author)', d.dump())
    if not f:
        f = d.find(r'(?i)search|tìm|ISBN', d.dump())
    if not f:
        raise Skip('không thấy ô tìm kiếm')
    return do(lambda: d.tap(f), pause(0.8), lambda: d.type_slowly(SEARCH_Q), lambda: (d.sh('input keyevent KEYCODE_ENTER') if d.build == 'base' else None), pause(2.0))


@step('now', 'cold-start', 'Mở app từ đầu (khởi động nguội): màn khởi động rồi Danh mục', HOME_NOW_TXT)
def _(d):
    return cold_start(d)


@step('now', 'home-scroll-down', 'Cuộn Danh mục xuống (dải kính trên, thẻ dựng trước khi cuộn tới)', r'Gợi ý cho bạn|Khoa học|Xem tất cả')
def _(d):
    return scroll_down(d)


@step('now', 'home-scroll-up', 'Cuộn Danh mục lên', r'Gợi ý cho bạn|Khoa học|Xem tất cả')
def _(d):
    return scroll_up(d)


@step('now', 'menu-open', 'Mở menu ☰: icon đổi hình ☰→✕, nền mờ, bảng kính', r'Đóng menu|Close menu')
def _(d):
    d.home(); d.to_top(); b = d.find(r'^(Mở menu|Open menu)$', d.dump())
    if not b:
        raise Skip('không có menu ☰: điều hướng luôn hiện ở cỡ này')
    return do(lambda: d.tap(b), pause(1.8))


@step('now', 'menu-close', 'Đóng menu ☰', r'Mở menu|Open menu')
def _(d):
    d.home(); d.to_top(); b = d.find(r'^(Mở menu|Open menu)$', d.dump())
    if not b:
        raise Skip('không có menu ☰: điều hướng luôn hiện ở cỡ này')
    d.tap(b); time.sleep(1.8)
    return do(lambda: d.tap(b), pause(1.6))


@step('now', 'book-open', 'Mở trang sách (trượt ngang, trang dựng ngay từ dữ liệu danh sách)', r'ISBN|Quay lại danh mục')
def _(d):
    return book_open(d)


@step('now', 'book-back', 'Quay lại từ trang sách bằng nút back', HOME_NOW_TXT, r'^ISBN')
def _(d):
    return book_back(d)


@step('now', 'book-back-gesture', 'Vuốt từ mép để quay lại (predictive back: trang đi theo ngón tay)', HOME_NOW_TXT, r'^ISBN')
def _(d):
    return book_back_gesture(d)


@step('now', 'search', 'Tìm khi gõ: kết quả hiện ngay theo từng chữ', r'Android', relaunch=True)
def _(d):
    return search(d)


@step('now', 'list-open', 'Mở "Xem tất cả sách" (100.013 đầu sách)', r'đầu sách|titles', min_frames=4)
def _(d):
    a = d.see_all()
    return do(lambda: d.tap(a), pause(2.5))


@step('now', 'list-scroll', 'Cuộn danh sách dài 100.013 đầu sách', r'đầu sách|titles|Khoa học|^Còn \d+ bản$|^Đã cho mượn hết$')
def _(d):
    a = d.see_all(); d.tap(a); time.sleep(3.5); sp = d.scroll_point()
    return do(lambda: d.swipe(sp[0], sp[2], sp[1]), pause(0.9), lambda: d.swipe(sp[0], sp[2], sp[1]), pause(1.4))


@step('now', 'recommend', 'Gợi ý cho bạn (tính ngay trên máy)', r'Theo sách bạn|chỉ theo sách bạn|Vì bạn đã mượn')
def _(d):
    d.home(); d.to_top(); e = d.entry('Gợi ý', 'For you')
    if not e:
        raise Skip('không có mục "Gợi ý"')
    return do(lambda: d.tap(e), pause(2.2))


@step('now', 'checkout-open', 'Tự mượn: nút nổi đổi hình thành màn chạm NFC', r'Tự mượn sách|Áp điện thoại|NFC')
def _(d):
    d.home(); d.to_top(); p = d.find(r'^(Chạm sách để mượn|Tap a book to borrow|Mượn)$', d.dump())
    if not p:
        p = d.entry('Tự mượn', 'Checkout')
    if not p:
        raise Skip('không thấy nút Tự mượn')
    return do(lambda: d.tap(p), pause(2.5))


@step('now', 'loans', 'Sách đang mượn (thẻ kính, hạn trả, nút gia hạn)', r'Gia hạn|Hạn trả|Quá hạn')
def _(d):
    e = need(d, 'Đang mượn', 'Loans')
    return do(lambda: d.tap(e), pause(2.2))


@step('now', 'loans-scroll', 'Cuộn danh sách sách đang mượn', r'Gia hạn|Hạn trả|Quá hạn')
def _(d):
    d.go('Đang mượn', 'Loans'); sp = scrollable_point(d)
    return do(lambda: d.swipe(sp[0], sp[2], sp[1]), pause(1.6))


@step('now', 'reservations', 'Sách đặt trước', r'Hủy đặt|Chưa có sách đặt trước|Đang chờ|Sẵn sàng')
def _(d):
    e = need(d, 'Đặt trước', 'Reserved')
    return do(lambda: d.tap(e), pause(2.2))


@step('now', 'history', 'Lịch sử đọc', r'Mượn .* · trả|Mượn .* · chưa trả|Chưa có gì ở đây|Cần mật khẩu')
def _(d):
    d.home(); d.to_top(); e = d.entry('Lịch sử đọc', 'Reading history')
    if not e:
        raise Skip('không có mục "Lịch sử đọc"')
    return do(lambda: d.tap(e), pause(2.2))


@step('now', 'account', 'Tài khoản', r'@shelftap\.test|Quyền riêng tư')
def _(d):
    e = need(d, 'Tài khoản', 'Account')
    return do(lambda: d.tap(e), pause(2.2))


@step('now', 'account-scroll', 'Cuộn trang Tài khoản', r'Tài khoản|Giao diện|Đăng xuất')
def _(d):
    d.go('Tài khoản', 'Account'); sp = scrollable_point(d)
    return do(lambda: d.swipe(sp[0], sp[2], sp[1]), pause(1.6))


@step('now', 'theme-dark', 'Đổi giao diện sang Tối (cả app đổi màu)', r'Giao diện|Tối', relaunch=True, min_frames=2)
def _(d):
    d.go('Tài khoản', 'Account')
    row = d.find(r'^Giao diện$', d.dump())
    nodes = d.dump()
    if not d.find(r'^Tối$', nodes) and row:
        d.tap(row); time.sleep(1.5)        # two panes: choose the section first
    t = d.find_scrolling(r'^Tối$')
    if not t:
        raise Skip('không thấy lựa chọn "Tối"')
    d.extra['cleanup'] = 'theme'
    return do(lambda: d.tap(t), pause(2.2))


@step('now', 'logout-sheet', 'Bảng xác nhận đăng xuất trượt lên, bấm "Ở lại"', r'Đăng xuất', r'Đăng xuất khỏi ShelfTap\?')
def _(d):
    d.go('Tài khoản', 'Account')
    b = d.find_scrolling(r'^Đăng xuất$')
    if not b:
        raise Skip('không thấy nút Đăng xuất')

    def act():
        d.tap(b); time.sleep(1.8)
        stay = d.find(r'^Ở lại$', d.dump())
        if stay:
            d.tap(stay)
        time.sleep(1.4)
    return act


# --- the first clone: a bottom bar with five plain names, English only
@step('base', 'cold-start', 'Mở app từ đầu (khởi động nguội)', HOME_BASE)
def _(d):
    return cold_start(d)


@step('base', 'home-scroll-down', 'Cuộn Catalog xuống', HOME_BASE)
def _(d):
    return scroll_down(d)


@step('base', 'home-scroll-up', 'Cuộn Catalog lên', HOME_BASE)
def _(d):
    return scroll_up(d)


@step('base', 'book-open', 'Mở trang sách', r'ISBN|Reserve|Borrow')
def _(d):
    return book_open(d)


@step('base', 'book-back', 'Quay lại từ trang sách bằng nút back', HOME_BASE, r'^ISBN')
def _(d):
    return book_back(d)


@step('base', 'book-back-gesture', 'Vuốt từ mép để quay lại', HOME_BASE, r'^ISBN')
def _(d):
    return book_back_gesture(d)


@step('base', 'search', 'Tìm sách (gõ rồi bấm tìm)', r'Android', relaunch=True)
def _(d):
    return search(d)


def base_tab(name, what, label, expect, scroll=False):
    @step('base', name, what, expect)
    def _(d):
        if scroll:
            d.go(label, label); sp = scrollable_point(d)
            return do(lambda: d.swipe(sp[0], sp[2], sp[1]), pause(1.6))
        d.home(); d.to_top(); e = d.entry(label, label)
        if not e:
            raise Skip('không có tab "%s"' % label)
        return do(lambda: d.tap(e), pause(2.2))


base_tab('checkout-open', 'Tab Checkout (tự mượn)', 'Checkout', r'(?i)tap|nfc|tag|hold')
base_tab('loans', 'Tab Loans (sách đang mượn)', 'Loans', r'Android Programming|Applied Cryptography|Designing Data|Due|Renew')
base_tab('loans-scroll', 'Cuộn Loans', 'Loans', r'Android Programming|Applied Cryptography|Designing Data|Due|Renew', scroll=True)
base_tab('reservations', 'Tab Reserved (đặt trước)', 'Reserved', r'(?i)cancel|no reservations|waiting|ready|reserved')
base_tab('account', 'Tab Account', 'Account', r'(?i)log ?out|sign out|password|@shelftap\.test|^privacy$|keep my reading history')
base_tab('account-scroll', 'Cuộn Account', 'Account', r'(?i)log ?out|sign out|password|account', scroll=True)


# ---------------------------------------------------------------------------------------------------------------- the numbers
def gfx_numbers(txt):
    def num(rx):
        m = re.search(rx, txt)
        return float(m.group(1)) if m else None
    out = {
        'frames': num(r'Total frames rendered: (\d+)'), 'janky': num(r'Janky frames: (\d+)'), 'janky_pct': num(r'Janky frames: \d+ \(([\d.]+)%\)'),
        'p50': num(r'50th percentile: (\d+)ms'), 'p90': num(r'90th percentile: (\d+)ms'),
        'p95': num(r'95th percentile: (\d+)ms'), 'p99': num(r'99th percentile: (\d+)ms'),
    }
    lines = txt.splitlines()
    for k, l in enumerate(lines):
        if l.startswith('Flags,'):
            header = l.split(',')
            a, b = header.index('IntendedVsync'), header.index('FrameCompleted')
            times = []
            for l2 in lines[k + 1:]:
                if l2.startswith('---'):
                    break
                p = l2.split(',')
                if len(p) > b and p[0].strip() == '0':
                    times.append((int(p[b]) - int(p[a])) / 1e6)
            s = sorted(times)
            out['ring_n'] = len(s)
            out['over_16_7'] = sum(1 for t in s if t > 16.67)
            if s:
                out['ft_p50'] = round(s[len(s) // 2], 1)
                out['ft_p90'] = round(s[min(len(s) - 1, int(len(s) * 0.9))], 1)
                out['ft_max'] = round(s[-1], 1)
            break
    return out


def fmt(n):
    if not n.get('frames'):
        return 'no frames'
    return 'frames %d janky %.1f%% | p50 %s p90 %s p99 %s ms | ring %s: p50 %s p90 %s max %s ms, >16.7ms %s' % (
        n['frames'], n['janky_pct'] or 0, n['p50'], n['p90'], n['p99'], n.get('ring_n'), n.get('ft_p50'), n.get('ft_p90'), n.get('ft_max'), n.get('over_16_7'))


# ---------------------------------------------------------------------------------------------------------------- checking a clip
def boxes(b, o, e):
    while o + 8 <= e:
        s, t = struct.unpack('>I4s', b[o:o + 8]); h = 8
        if s == 1:
            s = struct.unpack('>Q', b[o + 8:o + 16])[0]; h = 16
        if s == 0:
            s = e - o
        if s < h:
            return
        yield t.decode('latin1'), o + h, o + s
        o += s


def find_box(b, o, e, path):
    for t, s, en in boxes(b, o, e):
        if t == path[0]:
            if len(path) == 1:
                yield s, en
            else:
                yield from find_box(b, s, en, path[1:])


def clip_info(path):
    """(seconds, frames, width, height) read from the mp4 itself."""
    b = open(path, 'rb').read()
    dur = 0.0
    for ms, _ in find_box(b, 0, len(b), ['moov', 'mvhd']):
        ts, d = struct.unpack('>II', b[ms + 12:ms + 20]) if b[ms] == 0 else struct.unpack('>IQ', b[ms + 20:ms + 32])
        dur = d / ts
    n = len(video_frame_times(path)[0])
    w = h = 0
    for ts_, _ in find_box(b, 0, len(b), ['moov', 'trak', 'tkhd']):
        o = ts_ + (76 if b[ts_] == 0 else 88)
        ww, hh = struct.unpack('>II', b[o:o + 8])
        if ww >> 16 and hh >> 16:
            w, h = ww >> 16, hh >> 16
    return dur, n, w, h


# --- holding the last picture to the real end of the clip
# screenrecord writes a frame only when the screen changes, so the still screen after an action has no frame at all and the mp4 stops
# at the last change. pad_clip lengthens the time of the LAST frame (the picture that really stayed on screen until the recording
# stopped) by editing the sample table of the mp4: no frame is added, nothing is re-encoded.
CONTAINERS = {'moov', 'trak', 'mdia', 'minf', 'stbl', 'edts'}


def parse_boxes(b, o, e):
    out = []
    for t, s, en in boxes(b, o, e):
        out.append([t, parse_boxes(b, s, en) if t in CONTAINERS else bytearray(b[s:en])])
    return out


def ser_boxes(nodes):
    out = bytearray()
    for t, p in nodes:
        body = ser_boxes(p) if isinstance(p, list) else bytes(p)
        out += struct.pack('>I4s', len(body) + 8, t.encode('latin1')) + body
    return bytes(out)


def child(nodes, t):
    for n in nodes:
        if n[0] == t:
            return n[1]
    return None


def timescale_of(md):
    return struct.unpack('>I', md[12:16] if md[0] == 0 else md[20:24])[0]


def video_frame_times(path):
    """Presentation times (s) of the frames of the video track, and its timescale."""
    b = open(path, 'rb').read()
    for t, s, e in boxes(b, 0, len(b)):
        if t != 'moov':
            continue
        for trak in [n[1] for n in parse_boxes(b, s, e) if n[0] == 'trak']:
            mdia = child(trak, 'mdia')
            if bytes(child(mdia, 'hdlr')[8:12]) != b'vide':
                continue
            ts = timescale_of(child(mdia, 'mdhd'))
            st = child(child(child(mdia, 'minf'), 'stbl'), 'stts')
            t_, out = 0, []
            for i in range(struct.unpack('>I', st[4:8])[0]):
                c, dl = struct.unpack('>II', st[8 + i * 8:16 + i * 8])
                for _ in range(c):
                    out.append(t_ / ts)
                    t_ += dl
            return out, ts
    return [], 1


def pad_clip(path, total_s):
    b = open(path, 'rb').read()
    top = list(boxes(b, 0, len(b)))
    mo = next((x for x in top if x[0] == 'moov'), None)
    mdat = next((x for x in top if x[0] == 'mdat'), None)
    if not mo:
        return False
    moov = parse_boxes(b, mo[1], mo[2])
    mvhd = child(moov, 'mvhd')
    mts = timescale_of(mvhd)
    new_movie = 0
    for trak in [n[1] for n in moov if n[0] == 'trak']:
        mdia = child(trak, 'mdia')
        if bytes(child(mdia, 'hdlr')[8:12]) != b'vide':
            continue
        md = child(mdia, 'mdhd')
        ts = timescale_of(md)
        stbl = child(child(mdia, 'minf'), 'stbl')
        target = int(total_s * ts)
        for k, n in enumerate(stbl):
            if n[0] != 'stts':
                continue
            st = n[1]
            ents = [list(struct.unpack('>II', st[8 + i * 8:16 + i * 8])) for i in range(struct.unpack('>I', st[4:8])[0])]
            end = sum(c * dl for c, dl in ents)
            if not ents:
                return False
            last_start = end - ents[-1][1]
            if target <= last_start + ts // 10:
                # a change right at the end (often the frame screenrecord writes as it stops): show it for a fifth of a second
                target = last_start + ts // 5
                if target >= end:
                    return False
            # The last picture lasts until the target: longer when screenrecord wrote nothing after the action (the screen stood still),
            # shorter when it was slow to stop (on the emulator it can take seconds after the signal; the picture did not change meanwhile).
            if ents[-1][0] == 1:
                ents[-1][1] = target - last_start
            else:
                ents[-1][0] -= 1
                ents.append([1, target - last_start])
            stbl[k][1] = bytearray(bytes(st[:4]) + struct.pack('>I', len(ents)) + b''.join(struct.pack('>II', c, dl) for c, dl in ents))
        if md[0] == 0:
            md[16:20] = struct.pack('>I', target)
        else:
            md[24:32] = struct.pack('>Q', target)
        movie = int(round(target * mts / ts))
        new_movie = max(new_movie, movie)
        tk = child(trak, 'tkhd')
        if tk[0] == 0:
            tk[20:24] = struct.pack('>I', movie)
        else:
            tk[28:36] = struct.pack('>Q', movie)
        ed = child(trak, 'edts')
        el = child(ed, 'elst') if ed else None
        if el and struct.unpack('>I', el[4:8])[0] == 1:
            if el[0] == 0:
                el[8:12] = struct.pack('>I', movie)
            else:
                el[8:16] = struct.pack('>Q', movie)
    if not new_movie:
        return False
    if mvhd[0] == 0:
        mvhd[16:20] = struct.pack('>I', new_movie)
    else:
        mvhd[24:32] = struct.pack('>Q', new_movie)
    old_len = mo[2] - mo[1] + 8
    new = ser_boxes(moov)
    shift = len(new) + 8 - old_len
    if mdat and mdat[1] > mo[1] and shift:          # moov before mdat: every chunk offset moves by the change of size
        for trak in [n[1] for n in moov if n[0] == 'trak']:
            stbl = child(child(child(trak, 'mdia'), 'minf'), 'stbl')
            for n in stbl:
                w = {'stco': 4, 'co64': 8}.get(n[0])
                if not w:
                    continue
                f = '>I' if w == 4 else '>Q'
                for i in range(struct.unpack('>I', n[1][4:8])[0]):
                    o = 8 + i * w
                    n[1][o:o + w] = struct.pack(f, struct.unpack(f, n[1][o:o + w])[0] + shift)
        new = ser_boxes(moov)
    open(path, 'wb').write(b[:mo[1] - 8] + struct.pack('>I4s', len(new) + 8, b'moov') + new + b[mo[2]:])
    return True



def screen_text(d):
    nodes = d.dump()
    w, h = d.size(nodes)
    lines = ['SIZE %dx%d' % (w, h)]
    for text, desc, _, _ in nodes:
        if text:
            lines.append(text)
        if desc:
            lines.append(desc)
    return '\n'.join(lines)


def verdict(st, sp, screen, clip=None):
    why = []
    info = None
    if clip is not None:
        if not os.path.isfile(clip) or os.path.getsize(clip) < 3000:
            why.append('no clip')
        else:
            info = clip_info(clip)
            dur, n, w, h = info
            if not 4.5 <= dur <= 7.5:
                why.append('clip lasts %.1f s (want 5-7)' % dur)
            if n < sp.get('min_frames', 10):
                why.append('only %d frames in the clip (nothing moved?)' % n)
            if w and st['size'] and ((w > h) != (st['size'][0] > st['size'][1])):
                why.append('clip %dx%d does not have the shape of the window' % (w, h))
    m = re.match(r'SIZE (\d+)x(\d+)', screen)
    if m and st['size'] and (abs(int(m.group(1)) - st['size'][0]) > 4 or abs(int(m.group(2)) - st['size'][1]) > 4):
        why.append('screen is %sx%s, window is %dx%d' % (m.group(1), m.group(2), st['size'][0], st['size'][1]))
    if not re.search(sp['expect'], screen, re.M):
        why.append('screen at the end does not show /%s/' % sp['expect'])
    if sp['forbid'] and re.search(sp['forbid'], screen, re.M):
        why.append('screen at the end still shows /%s/' % sp['forbid'])
    return why, info


# ---------------------------------------------------------------------------------------------------------------- commands
def outdir(window, build):
    return os.path.join(OUT, window, build)


def load(window, build):
    p = os.path.join(outdir(window, build), 'state.json')
    if not os.path.isfile(p):
        sys.exit('no run %s/%s: run prepare first' % (window, build))
    return json.load(open(p, encoding='utf-8'))


def adbs(serial, cmd):
    return run(['-s', serial, 'shell', cmd]).strip()


def device_file(serial):
    return os.path.join(OUT, 'device-%s.json' % serial)


def cmd_prepare(a):
    s = a.serial
    os.makedirs(OUT, exist_ok=True)
    if a.window != 'phone169' and not s.startswith('emulator-'):
        sys.exit('a window size other than the device own is for an emulator only: a real phone is never resized for a demo')
    df = device_file(s)
    if not os.path.isfile(df):      # what the device was like before the first prepare, for restore
        wm = adbs(s, 'wm size') + '\n' + adbs(s, 'wm density')
        m1 = re.search(r'Override size: (\S+)', wm); m2 = re.search(r'Override density: (\d+)', wm)
        json.dump({'size': m1.group(1) if m1 else None, 'density': m2.group(1) if m2 else None,
                   'auto_rot': adbs(s, 'settings get system accelerometer_rotation'), 'user_rot': adbs(s, 'settings get system user_rotation')},
                  open(df, 'w'), indent=1)
    scales = [adbs(s, 'settings get global %s' % k) for k in ('animator_duration_scale', 'transition_animation_scale', 'window_animation_scale')]
    if any(v not in ('null', '1', '1.0', '') for v in scales):
        sys.exit('animation scales are %s: they must be 1 (nothing sped up)' % scales)
    size, dens, _ = WINDOWS[a.window]
    adbs(s, 'settings put system accelerometer_rotation 0'); adbs(s, 'settings put system user_rotation 0')
    adbs(s, 'wm size %s' % (size or 'reset')); adbs(s, 'wm density %s' % (dens or 'reset'))
    time.sleep(3)
    if a.apk:
        print(run(['-s', s, 'install', '-r', '-t', a.apk]).strip().splitlines()[-1])
    st = dict(serial=s, window=a.window, build=a.build, size=None,
              home=HOME_NOW if a.build == 'now' else HOME_BASE, card=CARD_NOW if a.build == 'now' else CARD_BASE)
    d = Dev(st)
    d.extra = {}
    if a.build == 'now':
        d.sh('cmd locale set-app-locales %s --user 0 --locales vi-VN' % d.pkg)
    d.sh('input keyevent KEYCODE_WAKEUP'); d.sh('wm dismiss-keyguard')
    d.sh('am start -n %s/%s' % (d.pkg, ACTIVITY)); time.sleep(5)
    d.sh('am broadcast -a androidx.profileinstaller.action.INSTALL_PROFILE %s/androidx.profileinstaller.ProfileInstallReceiver' % d.pkg)
    time.sleep(3)
    d.sh('cmd package compile -f -m speed-profile ' + d.pkg)
    d.launch()
    nodes = d.dump()
    if not d.is_home(nodes) and sign_in(d):
        print('signed the dev member in')
        nodes = d.dump()
    txt = ' | '.join(n[0] or n[1] for n in nodes if n[0] or n[1])
    if not d.is_home(nodes):
        sys.exit('the app is not on its catalog: sign in on the emulator by hand if it asks, then run prepare again.\nscreen: %s' % txt[:300])
    st['size'] = list(d.size(nodes))
    o = outdir(a.window, a.build); os.makedirs(o, exist_ok=True)
    json.dump(st, open(os.path.join(o, 'state.json'), 'w', encoding='utf-8'), indent=1)
    print('ready: %s %s, screen %dx%d, steps: %s' % (a.window, a.build, st['size'][0], st['size'][1], ', '.join(x['name'] for x in STEPS[a.build])))


def cmd_list(a):
    st = load(a.window, a.build)
    for i, sp in enumerate(STEPS[st['build']], 1):
        print('%02d %-18s %s' % (i, sp['name'], sp['what']))


def cleanup(d, sp):
    if d.extra.get('cleanup') == 'theme':
        t = d.find_scrolling(r'^Theo hệ thống$')
        if t:
            d.tap(t); time.sleep(1.5)
    if sp['relaunch']:
        d.launch()


def cmd_stats(a):
    st = load(a.window, a.build)
    d = Dev(st)
    sd = os.path.join(outdir(a.window, a.build), 'stats'); os.makedirs(sd, exist_ok=True)
    bad = 0
    for i, sp in enumerate(STEPS[st['build']], 1):
        if a.only and sp['name'] not in a.only:
            continue
        n = '%02d-%s' % (i, sp['name'])
        d.extra = {}
        try:
            act = sp['fn'](d)
            if sp['name'] != 'cold-start':
                d.sh('dumpsys gfxinfo %s reset' % d.pkg)
            act()
            g = d.sh('dumpsys gfxinfo %s framestats' % d.pkg)
            time.sleep(0.5)
            sc = screen_text(d)
            why, _ = verdict(st, sp, sc)
            num = gfx_numbers(g)
            open(os.path.join(sd, n + '.gfx.txt'), 'w', encoding='utf-8').write(g)
            open(os.path.join(sd, n + '.screen.txt'), 'w', encoding='utf-8').write(sc)
            json.dump({'step': sp['name'], 'ok': not why, 'why': why, 'numbers': num, 'extra': d.extra, 'commit': COMMIT},
                      open(os.path.join(sd, n + '.json'), 'w', encoding='utf-8'), indent=1)
            print('%-18s %s  %s %s %s' % (sp['name'], 'PASS' if not why else 'FAIL', fmt(num),
                                         ('start %s ms' % d.extra['start_ms']) if d.extra.get('start_ms') else '', '; '.join(why)), flush=True)
            bad += bool(why)
            cleanup(d, sp)
        except Skip as e:
            json.dump({'step': sp['name'], 'skip': str(e)}, open(os.path.join(sd, n + '.json'), 'w', encoding='utf-8'), ensure_ascii=False)
            print('%-18s SKIP  %s' % (sp['name'], e), flush=True)
        except Exception as e:
            bad += 1
            print('%-18s ERROR %s' % (sp['name'], e), flush=True)
            traceback.print_exc()
            d.launch()
    print('%d step(s) not passing' % bad)
    return 1 if bad else 0


def cmd_step(a):
    st = load(a.window, a.build)
    names = [x['name'] for x in STEPS[st['build']]]
    if a.name not in names:
        sys.exit('no step "%s". Steps: %s' % (a.name, ', '.join(names)))
    i = names.index(a.name) + 1
    sp = STEPS[st['build']][i - 1]
    n = '%02d-%s' % (i, sp['name'])
    o = outdir(a.window, a.build); sd = os.path.join(o, 'steps'); os.makedirs(sd, exist_ok=True)
    d = Dev(st); d.extra = {}
    try:
        act = sp['fn'](d)
    except Skip as e:
        json.dump({'step': sp['name'], 'skip': str(e)}, open(os.path.join(sd, n + '.json'), 'w', encoding='utf-8'), ensure_ascii=False)
        print('SKIP %s: %s' % (sp['name'], e))
        return 3
    w, h = st['size']
    k = LONG_EDGE / max(w, h)
    vsize = '%dx%d' % (round(w * k / 16) * 16, round(h * k / 16) * 16)
    remote = '/sdcard/clip.mp4'
    d.sh('pkill -INT screenrecord'); d.sh('rm -f ' + remote)
    time.sleep(0.4)
    rec = subprocess.Popen([ADB, '-s', d.s, 'shell', 'screenrecord --bit-rate %d --size %s --time-limit 30 %s' % (BITRATE, vsize, remote)],
                           stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL, creationflags=NO_WINDOW)
    t_rec = time.time()
    time.sleep(PRE_S)
    if sp['name'] != 'cold-start':
        d.sh('dumpsys gfxinfo %s reset' % d.pkg)
    t_act = time.time()
    act()
    g = d.sh('dumpsys gfxinfo %s framestats' % d.pkg)
    time.sleep(max(0.6, CLIP_S - (time.time() - t_rec)))
    t_stop = time.time()
    d.sh('pkill -INT screenrecord')
    try:
        rec.wait(timeout=20)
    except subprocess.TimeoutExpired:
        d.sh('pkill -9 screenrecord'); rec.kill()
    time.sleep(0.8)
    clip = os.path.join(o, n + '.mp4')
    if os.path.exists(clip):
        os.remove(clip)
    run(['-s', d.s, 'pull', remote, clip])
    d.sh('rm -f ' + remote)
    if os.path.isfile(clip):
        times, _ = video_frame_times(clip)
        # where the action starts in the video: the first change after the still first picture (the action is what changes the screen)
        v_act = next((t for t in times if t > 0.2), PRE_S)
        pad_clip(clip, min(7.5, v_act + (t_stop - t_act)))
    sc = screen_text(d)
    why, info = verdict(st, sp, sc, clip)
    num = gfx_numbers(g)
    open(os.path.join(sd, n + '.gfx.txt'), 'w', encoding='utf-8').write(g)
    open(os.path.join(sd, n + '.screen.txt'), 'w', encoding='utf-8').write(sc)
    d.extra['timing_s'] = {'start_to_action': round(t_act - t_rec, 2), 'action_to_stop': round(t_stop - t_act, 2)}
    json.dump({'step': sp['name'], 'what': sp['what'], 'ok': not why, 'why': why, 'numbers_while_recording': num, 'extra': d.extra, 'commit': COMMIT,
               'clip': {'file': n + '.mp4', 'seconds': round(info[0], 2), 'frames': info[1], 'size': '%dx%d' % (info[2], info[3])} if info else None},
              open(os.path.join(sd, n + '.json'), 'w', encoding='utf-8'), indent=1, ensure_ascii=False)
    cleanup(d, sp)
    print('%s  %s/%s/%s' % ('PASS' if not why else 'FAIL', a.window, a.build, n))
    if info:
        print('  clip   %.1f s, %d frames, %dx%d, %d KB' % (info[0], info[1], info[2], info[3], os.path.getsize(clip) // 1024))
    for w_ in why:
        print('  WHY    ' + w_)
    return 1 if why else 0


# A fold or an unfold, recorded while the app is open: the window changes size in the middle of the clip, as the screen does when a
# foldable phone is opened. (device: window before, window after, what is on screen when it happens)
FOLDS = {
    'flip8': ('flipcover', 'ultra219', 'scroll', 'Galaxy Z Flip8: màn ngoài 421 × 466 dp mở ra màn trong 411 × 960 dp, đang cuộn Danh mục'),
    'fold8': ('widecover', 'foldopen', 'book', 'Galaxy Z Fold8: màn ngoài 416 × 657 dp mở ra 686 × 914 dp, đang xem một cuốn sách'),
    'trifold': ('ultra219', 'trifold', 'book', 'Galaxy Z TriFold: gập (411 × 960 dp) mở hết ra 1080 × 792 dp, đang xem một cuốn sách'),
}
FOLD_VIDEO = '960x960'   # one square frame holds the window before and after; screenrecord letterboxes each


def titles_on(screen):
    """The book titles on a screen, to tell whether the same part of the catalog is still in view after the fold."""
    return set(re.findall(r'(?:Khoa học|[A-ZĐ][^\n|,]{2,40}) tập \d+|^[A-Z][^\n]{3,60}$', screen, re.M))


def cmd_fold(a):
    frm, to, scene, what = FOLDS[a.device]
    st = load(frm, a.build)
    d = Dev(st); d.extra = {}
    o = os.path.join(OUT, 'fold', a.build); os.makedirs(o, exist_ok=True)
    n = '%02d-%s' % (list(FOLDS).index(a.device) + 1, a.device)
    d.home(); d.to_top()
    if scene == 'book':
        d.tap(d.card()); time.sleep(2.5)
    else:
        sp_ = d.scroll_point()
        for _ in range(2):
            d.swipe(sp_[0], sp_[2], sp_[1], SWIPE_MS); time.sleep(1.2)
    before = screen_text(d)
    pid = d.sh('pidof %s' % d.pkg).strip()
    d.sh('logcat -c')
    size, dens, _ = WINDOWS[to]
    remote = '/sdcard/clip.mp4'
    d.sh('pkill -INT screenrecord'); d.sh('rm -f ' + remote); time.sleep(0.4)
    rec = subprocess.Popen([ADB, '-s', d.s, 'shell', 'screenrecord --bit-rate %d --size %s --time-limit 30 %s' % (BITRATE, FOLD_VIDEO, remote)],
                           stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL, creationflags=NO_WINDOW)
    t_rec = time.time()
    time.sleep(PRE_S)
    d.sh('dumpsys gfxinfo %s reset' % d.pkg)
    t_act = time.time()
    d.sh('wm size %s; wm density %s' % (size, dens))
    time.sleep(3.5)
    g = d.sh('dumpsys gfxinfo %s framestats' % d.pkg)
    time.sleep(max(0.6, CLIP_S - (time.time() - t_rec)))
    t_stop = time.time()
    d.sh('pkill -INT screenrecord')
    try:
        rec.wait(timeout=20)
    except subprocess.TimeoutExpired:
        d.sh('pkill -9 screenrecord'); rec.kill()
    time.sleep(0.8)
    clip = os.path.join(o, n + '.mp4')
    if os.path.exists(clip):
        os.remove(clip)
    run(['-s', d.s, 'pull', remote, clip]); d.sh('rm -f ' + remote)
    if os.path.isfile(clip):
        times, _ = video_frame_times(clip)
        v_act = next((t for t in times if t > 0.2), PRE_S)
        pad_clip(clip, min(7.5, v_act + (t_stop - t_act)))
    after = screen_text(d)
    same_process = pid == d.sh('pidof %s' % d.pkg).strip()
    # The window manager logs "finishDrawing of relaunch: Window{... <package>/...}" when the system destroyed the activity and made it
    # again for the new size; an app that handles the size change itself is only drawn again (no such line).
    relaunch = [l for l in run(['-s', d.s, 'logcat', '-d']).splitlines() if 'relaunch' in l and d.pkg + '/' in l]
    recreated = bool(relaunch)
    kept = {'book': bool(re.search(r'ISBN', before)) and bool(re.search(r'ISBN', after)) if scene == 'book' else None,
            'titles_before': sorted(titles_on(before))[:12], 'titles_after': sorted(titles_on(after))[:12]}
    if scene == 'scroll':
        kept['scroll'] = bool(titles_on(before) & titles_on(after))
    kept['menu'] = ('side' if re.search(r'Thu gọn menu|Mở rộng menu', after) else
                    'tabs' if re.search(r'^(Catalog|Loans|Reserved|Account|Checkout)$', after, re.M) else
                    '☰' if re.search(r'^Mở menu$', after, re.M) else 'none')
    why = []
    info = clip_info(clip) if os.path.isfile(clip) else None
    if not info:
        why.append('no clip')
    elif not 4.5 <= info[0] <= 7.5:
        why.append('clip lasts %.1f s (want 5-7)' % info[0])
    elif info[1] < 4:
        why.append('only %d frames in the clip' % info[1])
    open(os.path.join(o, n + '.before.txt'), 'w', encoding='utf-8').write(before)
    open(os.path.join(o, n + '.after.txt'), 'w', encoding='utf-8').write(after)
    open(os.path.join(o, n + '.gfx.txt'), 'w', encoding='utf-8').write(g)
    json.dump({'step': a.device, 'what': what, 'from': frm, 'to': to, 'scene': scene, 'ok': not why, 'why': why, 'same_process': same_process, 'recreated': recreated, 'relaunch_log': relaunch[:3],
               'kept': kept, 'numbers_while_recording': gfx_numbers(g), 'commit': COMMIT,
               'clip': {'file': n + '.mp4', 'seconds': round(info[0], 2), 'frames': info[1], 'size': '%dx%d' % (info[2], info[3])} if info else None},
              open(os.path.join(o, n + '.json'), 'w', encoding='utf-8'), indent=1, ensure_ascii=False)
    fs, fd, _ = WINDOWS[frm]
    d.sh('wm size %s; wm density %s' % (fs or 'reset', fd or 'reset')); time.sleep(2)
    print('%s  fold/%s/%s  activity recreated %s, kept %s' % ('PASS' if not why else 'FAIL', a.build, n, recreated,
                                                     {k: v for k, v in kept.items() if not k.startswith('titles')}))
    for w_ in why:
        print('  WHY    ' + w_)
    return 1 if why else 0


def cmd_restore(a):
    df = device_file(a.serial)
    if not os.path.isfile(df):
        sys.exit('nothing to restore for %s' % a.serial)
    o = json.load(open(df))
    adbs(a.serial, 'wm size %s' % (o['size'] or 'reset')); adbs(a.serial, 'wm density %s' % (o['density'] or 'reset'))
    adbs(a.serial, 'settings put system user_rotation %s' % o['user_rot']); adbs(a.serial, 'settings put system accelerometer_rotation %s' % o['auto_rot'])
    print('restored %s: size %s, density %s' % (a.serial, o['size'] or 'native', o['density'] or 'native'))


def main():
    ap = argparse.ArgumentParser()
    sub = ap.add_subparsers(dest='cmd', required=True)
    p = sub.add_parser('prepare')
    p.add_argument('--serial', required=True); p.add_argument('--apk')
    p.add_argument('--window', choices=list(WINDOWS), required=True); p.add_argument('--build', choices=['now', 'base'], required=True)
    p = sub.add_parser('list'); p.add_argument('window'); p.add_argument('build')
    p = sub.add_parser('stats'); p.add_argument('window'); p.add_argument('build'); p.add_argument('only', nargs='*')
    p = sub.add_parser('step'); p.add_argument('window'); p.add_argument('build'); p.add_argument('name')
    p = sub.add_parser('fold'); p.add_argument('device', choices=list(FOLDS)); p.add_argument('build')
    p = sub.add_parser('restore'); p.add_argument('--serial', required=True)
    a = ap.parse_args()
    try:
        return {'prepare': cmd_prepare, 'list': cmd_list, 'stats': cmd_stats, 'step': cmd_step, 'fold': cmd_fold, 'restore': cmd_restore}[a.cmd](a) or 0
    except SystemExit:
        raise
    except Exception as e:
        print('ERROR: %s' % e)
        traceback.print_exc()
        return 2


if __name__ == '__main__':
    sys.exit(main())
