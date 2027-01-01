"""Draws the report's diagrams into report/fig/ (vector PDF). Run: python diagrams.py"""
import os

import matplotlib

matplotlib.use("Agg")
import matplotlib.pyplot as plt
from matplotlib.patches import FancyBboxPatch

OUT = os.path.join(os.path.dirname(os.path.abspath(__file__)), "fig")
os.makedirs(OUT, exist_ok=True)
plt.rcParams.update({"font.family": "DejaVu Sans", "pdf.fonttype": 42})
BLUE, GREY, GREEN, AMBER, RED = "#E8F0FE", "#F1F5F9", "#E7F6EC", "#FFF4E0", "#FDECEC"
EDGE = "#334155"


def canvas(w, h):
    fig, ax = plt.subplots(figsize=(w / 10, h / 10))
    ax.set_xlim(0, w)
    ax.set_ylim(0, h)
    ax.axis("off")
    return fig, ax


def box(ax, x, y, w, h, text, fc=BLUE, size=8, bold=False):
    ax.add_patch(FancyBboxPatch((x, y), w, h, boxstyle="round,pad=0,rounding_size=0.8", fc=fc, ec=EDGE, lw=0.9))
    ax.text(x + w / 2, y + h / 2, text, ha="center", va="center", fontsize=size,
            fontweight="bold" if bold else "normal")


def arrow(ax, x1, y1, x2, y2, text="", size=7, both=False, dashed=False, off=(0, 0.9)):
    ax.annotate("", xy=(x2, y2), xytext=(x1, y1),
                arrowprops=dict(arrowstyle="<->" if both else "->", color=EDGE, lw=0.9,
                                linestyle="--" if dashed else "-"))
    if text:
        ax.text((x1 + x2) / 2 + off[0], (y1 + y2) / 2 + off[1], text, ha="center", va="center", fontsize=size,
                bbox=dict(fc="white", ec="none", pad=0.5))


def save(fig, name):
    fig.savefig(os.path.join(OUT, name + ".pdf"), bbox_inches="tight", pad_inches=0.05)
    plt.close(fig)


def architecture():
    f, ax = canvas(70, 42)
    box(ax, 0, 28, 17, 9, "Thẻ Java Card\nLibraryCardApplet", AMBER, bold=True, size=7.5)
    box(ax, 26, 20, 22, 19, "", GREY)
    ax.text(37, 37, "Desktop (JavaFX)", ha="center", fontsize=8.5, fontweight="bold")
    box(ax, 28, 31, 18, 4, "Kiosk thành viên", BLUE)
    box(ax, 28, 26, 18, 4, "Quầy thủ thư / quản trị", BLUE)
    box(ax, 28, 21, 18, 4, "Cổng sách", BLUE)
    box(ax, 52, 26, 17, 9, "Máy chủ\nSpring Boot\nREST API", GREEN, bold=True)
    box(ax, 52, 8, 17, 9, "PostgreSQL", GREEN, bold=True)
    box(ax, 1, 8, 14, 9, "Đầu đọc mã sách\n(mô phỏng:\nchọn mã sách)", GREY, size=7.5)
    arrow(ax, 17, 32.5, 26, 32.5, "APDU\n(PC/SC, jCardSim)", both=True, off=(0, 2.4))
    arrow(ax, 48, 30.5, 52, 30.5, "HTTPS", both=True)
    arrow(ax, 60.5, 26, 60.5, 17, "JDBC", both=True, off=(3, 0))
    arrow(ax, 15, 13, 28, 21, "mã sách", off=(-1, 1.5))
    save(f, "kientruc")


def usecase():
    f, ax = canvas(80, 62)
    actors = [("Thành viên", 1, 46), ("Thủ thư", 1, 24), ("Quản trị viên", 1, 4)]
    for name, x, y in actors:
        box(ax, x, y, 14, 6, name, AMBER, bold=True)
    groups = [
        (46, ["Đăng nhập kiosk bằng thẻ + PIN", "Mượn sách, xác nhận phiếu", "Gia hạn, xem sách đang mượn",
              "Ví: nạp QR, trả phạt, lịch sử", "Đổi PIN"], BLUE),
        (24, ["Đăng ký, sửa, tạm ngưng thành viên", "Phát hành, khóa, mở thẻ", "Giao sách, nhận trả, thu tiền",
              "Quản lý danh mục sách", "Xem báo cáo"], GREEN),
        (4, ["Cấp lại PIN khi quên", "Quản lý tài khoản thủ thư", "Chính sách mượn",
             "Thẻ đã phát hành, thu hồi", "Nhật ký kiểm toán"], RED),
    ]
    for (base, items, color), (_, x, y) in zip(groups, actors):
        for i, t in enumerate(items):
            col, row = divmod(i, 3)
            bx, by = 24 + col * 28, base + 8 - row * 6
            box(ax, bx, by, 26, 4.6, t, color, size=7)
            if col == 0:
                arrow(ax, x + 14, y + 3, bx, by + 2.3)
    ax.text(40, -2.5, "Quản trị viên kế thừa mọi quyền của thủ thư.", fontsize=7.5, ha="center", style="italic")
    save(f, "usecase")


def layers():
    f, ax = canvas(70, 46)
    box(ax, 4, 37, 62, 6, "Giao diện: FXML + Controller (ui/)", BLUE)
    box(ax, 4, 28, 62, 6, "Luồng nghiệp vụ: CardFlows, AppContext (một luồng nền cho thẻ và mạng)", GREY)
    box(ax, 4, 18, 19, 7, "«interface»\nCardService", AMBER, bold=True)
    box(ax, 25.5, 18, 19, 7, "«interface»\nLibraryApi,\nMemberSession", GREEN, bold=True)
    box(ax, 47, 18, 19, 7, "«interface»\nTagReader", GREY, bold=True)
    box(ax, 4, 4, 19, 9, "ApduCardService\n(PC/SC)\nFakeCardService\n(jCardSim)", AMBER, size=7.5)
    box(ax, 25.5, 4, 19, 9, "HttpLibraryApi\n(máy chủ thật)\nFakeLibraryApi\n(trong bộ nhớ)", GREEN, size=7.5)
    box(ax, 47, 4, 19, 9, "PcscTagReader\nSimulatedTagReader\n(chọn mã sách)", GREY, size=7.5)
    arrow(ax, 35, 37, 35, 34)
    for x in (13.5, 35, 56.5):
        arrow(ax, x, 28, x, 25)
        arrow(ax, x, 13, x, 18, dashed=True)
    save(f, "phanlop")


def table(ax, x, y, name, fields, w=19):
    h = 3 + 2.1 * len(fields)
    ax.add_patch(plt.Rectangle((x, y - h), w, h, fc="white", ec=EDGE, lw=0.9))
    ax.add_patch(plt.Rectangle((x, y - 3), w, 3, fc=BLUE, ec=EDGE, lw=0.9))
    ax.text(x + w / 2, y - 1.5, name, ha="center", va="center", fontsize=8, fontweight="bold")
    for i, t in enumerate(fields):
        ax.text(x + 1, y - 4.2 - 2.1 * i, t, va="center", fontsize=6.5)


def erd():
    f, ax = canvas(92, 66)
    table(ax, 1, 65, "member", ["PK id", "full_name, email", "cccd, phone", "member_type, status",
                                "balance_vnd", "fee_paid_until", "history_enabled"])
    table(ax, 36, 65, "card", ["PK card_id", "FK member_id", "public_key_modulus", "public_key_exponent",
                               "status, issued_at"])
    table(ax, 70, 65, "staff", ["PK id", "username", "password_hash", "role", "active"])
    table(ax, 1, 42, "wallet_tx", ["PK id", "FK member_id", "amount_vnd, kind", "balance_after"])
    table(ax, 36, 46, "loan", ["PK id", "FK copy_id", "FK member_id", "status, out_at, due_at", "returned_at",
                               "deposit_vnd, expires_at"])
    table(ax, 70, 46, "copy", ["PK id", "FK title_id", "barcode, tag_id", "shelf, status"])
    table(ax, 36, 23, "fine", ["PK id", "FK loan_id", "FK member_id", "amount_vnd", "paid_at"])
    table(ax, 70, 30, "title", ["PK id", "isbn, title", "authors, subjects", "deposit_vnd, price_vnd"])
    table(ax, 1, 24, "loan_policy", ["PK id = 1", "days, max_loans", "max_renewals", "fine_per_day_vnd"])
    table(ax, 70, 13, "audit_log", ["at, actor", "action, target", "outcome (chỉ thêm)"])
    arrow(ax, 36, 60, 20, 60, "n — 1", off=(0, 1))
    arrow(ax, 10, 42, 10, 46.3, "n — 1", off=(4, 0))
    arrow(ax, 36, 42, 20, 52, "n — 1")
    arrow(ax, 55, 40, 70, 40, "n — 1")
    arrow(ax, 80, 34.6, 80, 30, "n — 1", off=(4, 0))
    arrow(ax, 45, 23, 45, 30.4, "n — 1", off=(4, 0))
    arrow(ax, 36, 18, 20, 49, "n — 1", off=(3.5, -7))
    save(f, "erd")


def keys():
    f, ax = canvas(84, 40)
    box(ax, 1, 30, 14, 6, "PIN 6 số", AMBER)
    box(ax, 27, 30, 18, 6, "KEK_pin", AMBER, bold=True)
    box(ax, 27, 17, 18, 6, "DK (AES-128)\nsinh trên thẻ", RED, bold=True)
    box(ax, 1, 4, 14, 6, "K_master\n(chỉ ở máy chủ)", GREEN, size=7)
    box(ax, 27, 4, 18, 6, "K_admin", GREEN, bold=True)
    box(ax, 60, 30, 22, 6, "wrapPin (EEPROM)", GREY)
    box(ax, 60, 4, 22, 6, "wrapAdmin (EEPROM)", GREY)
    box(ax, 60, 17, 22, 6, "Hồ sơ, ảnh đã mã hóa", GREY)
    arrow(ax, 15, 33, 27, 33, "PBKDF2\nsalt, 100 vòng", off=(0, 3))
    arrow(ax, 15, 7, 27, 7, "HMAC-SHA256\n‖ cardId", off=(0, 3))
    arrow(ax, 45, 33, 60, 33, "AES-ECB bọc DK", off=(0, 1.5))
    arrow(ax, 45, 7, 60, 7, "AES-ECB bọc DK", off=(0, 1.5))
    arrow(ax, 45, 20, 60, 20, "AES-128-CBC", off=(0, 1.5))
    arrow(ax, 40, 23, 61, 30.5, dashed=True)
    arrow(ax, 40, 17, 61, 9.5, dashed=True)
    save(f, "khoa")


def card_states():
    f, ax = canvas(84, 30)
    box(ax, 1, 12, 15, 7, "BLANK\nthẻ trắng", GREY, bold=True)
    box(ax, 27, 12, 22, 7, "ACTIVE\n(mustChangePin = 1)", AMBER, bold=True)
    box(ax, 62, 12, 20, 7, "ACTIVE\nđang dùng", GREEN, bold=True)
    box(ax, 44, 0.5, 22, 6, "BLOCKED\n(sai 3 lần hoặc bị khóa)", RED, size=7.5, bold=True)
    arrow(ax, 16, 15.5, 27, 15.5, "ISSUE", off=(0, 1.5))
    arrow(ax, 49, 15.5, 62, 15.5, "CHANGE PIN", off=(0, 1.5))
    arrow(ax, 68, 12, 60, 6.5, "sai 3 lần, SET LOCK", off=(7, 0))
    arrow(ax, 50, 6.5, 40, 12, "RESET PIN (admin)", off=(-8, -0.5))
    ax.plot([72, 72, 38, 38], [19, 25, 25, 19.8], color=EDGE, lw=0, alpha=0)
    ax.annotate("", xy=(77, 12), xytext=(66, 3.5), arrowprops=dict(arrowstyle="->", color=EDGE, lw=0.9,
                connectionstyle="arc3,rad=0.35"))
    ax.text(76, 4, "SET LOCK 00\n(mở khóa)", fontsize=7, ha="center")
    save(f, "trangthai-the")


def loan_states():
    f, ax = canvas(84, 34)
    box(ax, 1, 22, 17, 6, "PENDING\nchờ nhận", AMBER, bold=True)
    box(ax, 33, 22, 17, 6, "BORROWED\nđang mượn", BLUE, bold=True)
    box(ax, 65, 22, 17, 6, "RETURNED\nđã trả", GREEN, bold=True)
    box(ax, 1, 4, 17, 6, "CANCELLED\nhủy, hoàn cọc", GREY, bold=True)
    box(ax, 65, 4, 17, 6, "LOST\nmất sách", RED, bold=True)
    arrow(ax, 18, 25, 33, 25, "thủ thư quét giao", off=(0, 1.5))
    arrow(ax, 50, 25, 65, 25, "thủ thư quét trả", off=(0, 1.5))
    arrow(ax, 9.5, 22, 9.5, 10, "30 phút\nhoặc hủy", off=(6, 0))
    arrow(ax, 47, 22, 68, 10, "quá hạn 30 ngày", off=(0, 0))
    ax.text(9.5, 31, "kiosk xác nhận: giữ cọc", ha="center", fontsize=7.5)
    arrow(ax, 9.5, 30, 9.5, 28)
    save(f, "trangthai-phieu")


def sequence(name, actors, steps, width=84):
    n = len(actors)
    h = 10 + 4.6 * len(steps)
    f, ax = canvas(width, h)
    xs = [8 + i * (width - 16) / (n - 1) for i in range(n)]
    for x, a in zip(xs, actors):
        box(ax, x - 7, h - 6, 14, 5, a, BLUE, size=7.5, bold=True)
        ax.plot([x, x], [1, h - 6], color="#94A3B8", lw=0.8, ls="--")
    y = h - 10
    for i, (a, b, text) in enumerate(steps, 1):
        label = f"{i}. {text}"
        if a == b:
            side = -1 if a == n - 1 else 1
            ax.plot([xs[a], xs[a] + side * 3, xs[a] + side * 3], [y + 1, y + 1, y - 0.6], color=EDGE, lw=0.9)
            ax.annotate("", xy=(xs[a], y - 0.6), xytext=(xs[a] + side * 3, y - 0.6),
                        arrowprops=dict(arrowstyle="->", color=EDGE, lw=0.9))
            ax.text(xs[a] + side * 3.8, y + 0.2, label, fontsize=6.8, va="center",
                    ha="left" if side > 0 else "right", bbox=dict(fc="white", ec="none", pad=0.4))
        else:
            arrow(ax, xs[a], y, xs[b], y)
            ax.text((xs[a] + xs[b]) / 2, y + 1.3, label, ha="center", fontsize=6.8,
                    bbox=dict(fc="white", ec="none", pad=0.4))
        y -= 4.6
    save(f, name)


def sequences():
    sequence("seq-phathanh", ["Thủ thư", "Desktop", "Thẻ", "Máy chủ"], [
        (0, 1, "chọn thành viên, ảnh"), (1, 2, "GET STATUS (thẻ trắng)"), (1, 3, "POST /api/cards"),
        (3, 1, "cardId, adminKey"), (1, 2, "ISSUE cardId, PIN 000000, K_admin"),
        (2, 2, "sinh DK, salt, khóa RSA"), (1, 2, "UPDATE PROFILE, PHOTO WRITE"), (1, 2, "GET PUBLIC KEY"),
        (1, 3, "PUT /api/cards/{id}/public-key"), (1, 0, "hiện PIN mặc định")])
    sequence("seq-dangnhap", ["Thành viên", "Kiosk", "Thẻ", "Máy chủ"], [
        (0, 1, "đặt thẻ"), (1, 2, "SELECT, GET STATUS"), (1, 3, "POST .../challenge"), (3, 1, "nonce 32 byte"),
        (1, 2, "AUTHENTICATE nonce"), (2, 1, "chữ ký RSA-2048"), (1, 3, "POST .../auth {nonce, signature}"),
        (3, 1, "token phiên thành viên"), (0, 1, "nhập PIN"), (1, 2, "VERIFY PIN"),
        (1, 2, "READ PROFILE, PHOTO READ"), (1, 0, "màn thành viên")])
    sequence("seq-muon", ["Thành viên", "Kiosk", "Thẻ", "Máy chủ", "Thủ thư"], [
        (0, 1, "quét mã từng cuốn"), (1, 3, "hỏi giá cọc, tình trạng"), (0, 1, "Xác nhận mượn"),
        (1, 3, "xin nonce"), (1, 2, "ký SHA-256(nonce ‖ LOAN|...)"), (1, 3, "POST /api/me/loan-requests"),
        (3, 3, "kiểm chữ ký, giữ cọc"), (4, 3, "quét sách để giao"), (3, 4, "phiếu BORROWED")])
    sequence("seq-caplai", ["Quản trị viên", "Desktop", "Thẻ", "Máy chủ"], [
        (0, 1, "kiểm tra CCCD, bấm cấp lại"), (1, 2, "GET CHALLENGE P1=01"), (2, 1, "thử thách (byte 0 = 01)"),
        (1, 3, "POST .../admin-response"), (3, 3, "chỉ trả lời ADMIN, ghi nhật ký"),
        (3, 1, "AES(K_admin, thử thách)"), (1, 2, "ADMIN AUTH"), (1, 2, "RESET PIN 000000"),
        (1, 3, "PUT status ACTIVE")])


if __name__ == "__main__":
    for draw in (architecture, usecase, layers, erd, keys, card_states, loan_states, sequences):
        draw()
    print(sorted(os.listdir(OUT)))
