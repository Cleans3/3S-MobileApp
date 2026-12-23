import re

import labkit

ID = "e2"
TITLE = "Token ngắn hạn, xoay vòng refresh token và gộp refresh"
SLIDES = "24, 35"
NEEDS = ("android",)

SRC = "android/app/src/main/kotlin/optdemo/data/RefreshRotation.kt"
RFC9700 = "https://www.rfc-editor.org/rfc/rfc9700#section-4.14.2"
MUTEX = "https://github.com/Kotlin/kotlinx.coroutines/blob/1.11.0/kotlinx-coroutines-core/common/src/sync/Mutex.kt"


def server(lines):
    return [l for l in lines if " server " in l]


def run(k):
    k.problem("""
        Mở lại app sau khi access token (mã ngắn hạn gửi kèm mỗi request) hết hạn, trang chủ gửi cùng lúc 4 request và
        cả 4 nhận 401. Refresh token (mã dài hạn dùng để xin access token mới) được xoay vòng: mỗi mã chỉ dùng một lần.
        Server xác thực giả chạy ngay trong app, mỗi lượt gọi trễ đúng số ms in ở dòng latency_ms. Nhật ký của server
        là bằng chứng. Mọi token đều là chuỗi giả.""")
    k.code((SRC, "e2-before"), (SRC, "e2-after"))
    first, lines = labkit.region(SRC, "e2-rotation")
    k.print()
    k.print(f"SERVER GIẢ, DÙNG CHUNG CHO CẢ HAI BÊN  {SRC}:{first}", "1")
    for n, line in enumerate(lines, first):
        k.print(f"{n:5} | {line}")
    k.code((SRC, "e2-revoke-before"), (SRC, "e2-revoke-after"))
    runs = {v: k.android("E2", v) for v in ("before", "after", "revoke-before", "revoke-after", "theft")}
    k.evidence("4 request cùng gặp 401", runs["before"], runs["after"], "adb shell am start ... --es demo E2 --es variant before|after")
    t_reuse, t_ok = k.tag("reuse_detected", "T"), k.tag("POST /refresh from=", "T")
    t_sum, s_sum = k.tag("summary", "T"), k.tag("summary", "S")
    t_next, s_next = k.tag("next_request", "T"), k.tag("next_request", "S")
    s_ref = k.tag("POST /refresh", "S")
    t_issue = next(t for t, l in k.tags.items() if t.startswith("T") and "status=200 issued" in l)
    k.evidence("Đăng xuất từ xa rồi dùng lại access token cũ", runs["revoke-before"], runs["revoke-after"],
               "adb shell am start ... --es demo E2 --es variant revoke-before|revoke-after")
    t_rev, s_rev = k.tag("remote_sign_out", "T"), k.tag("remote_sign_out", "S")
    t_after_rev = k.tag("GET /account access=demo-access-1 status=200", "T")
    s_after_rev = k.tag("session_revoked", "S")
    k.evidence("Kẻ gian dùng lại refresh token cũ sau khi chủ đã refresh", [], runs["theft"],
               "adb shell am start ... --es demo E2 --es variant theft", extra=True)
    s_thief, s_owner = k.tag("from=thief", "S"), k.tag("status=401 reason=session_revoked", "S")

    num = lambda tag, key: int(re.search(key + r"=(\d+)", k.tags[tag])[1])
    k.table([["mỗi request tự refresh", num(t_sum, "refresh_calls"), num(t_sum, "ok"), k.tags[t_next].split("=")[-1]],
             ["single flight", num(s_sum, "refresh_calls"), num(s_sum, "ok"), k.tags[s_next].split("=")[-1]]],
            ["", "lượt refresh", "request thành công / 4", "request kế tiếp"])
    k.internals([
        ("Xoay vòng: refresh thành công thì cấp cặp mã mới và đánh dấu mã cũ đã dùng. Thấy lại một mã đã dùng, server "
         "không biết ai là chủ thật nên thu hồi cả phiên, đúng như RFC 9700 mô tả.", [t_issue, t_reuse, RFC9700]),
        ("Trước: 4 request cùng gửi demo-refresh-1. Request tới trước được cấp mã mới, 3 request sau bị coi là dùng lại "
         "và cả phiên bị thu hồi, nên ngay cả mã vừa cấp cũng hết dùng được. App tự kích hoạt cơ chế chống trộm của "
         "chính mình.", [t_ok, t_reuse, t_sum, t_next]),
        ("Sau: Mutex cho một coroutine vào refresh, các coroutine khác treo ở lock() mà không chặn luồng. Ra khỏi khóa, "
         "request sau so token hiện tại với token nó đã gửi: khác nhau tức là đã có người refresh, dùng luôn mã mới. "
         "Thiếu bước so lại này thì 4 request vẫn refresh 4 lần, chỉ là lần lượt.", [s_ref, s_sum, MUTEX]),
        ("Access token cũ chỉ bị từ chối ngay sau đăng xuất khi server tra trạng thái phiên ở mỗi request. Chỉ xem hạn "
         "dùng thì mã còn dùng được tới lúc hết hạn.", [t_rev, t_after_rev, s_rev, s_after_rev]),
        ("Kẻ gian dùng mã cũ thì chính chủ cũng bị đá ra: đó là cái giá RFC 9700 chấp nhận để chặn mã bị đánh cắp.",
         [s_thief, s_owner, RFC9700]),
    ])
    k.check("Trước: 4 lượt refresh, phiên bị thu hồi", num(t_sum, "refresh_calls") == 4 and any("reuse_detected" in l for l in runs["before"]))
    k.check("Trước: phiên đã chết, request kế tiếp vẫn 401", k.tags[t_next].endswith("=401"))
    k.check("Sau: đúng 1 lượt refresh, 4/4 thành công", num(s_sum, "refresh_calls") == 1 and num(s_sum, "ok") == 4)
    k.check("Sau: không có dòng reuse_detected", not any("reuse_detected" in l for l in runs["after"]))
    k.check("Đăng xuất từ xa: mã cũ bị từ chối ngay", "status=401" in server(runs["revoke-after"])[-1] and "status=200" in server(runs["revoke-before"])[-1])
    k.check("Mã cũ bị dùng lại: thu hồi cả phiên", "status=401" in server(runs["theft"])[-1])
    k.tradeoff("""
        Server thêm một lần tra trạng thái phiên ở mỗi request (một truy vấn có chỉ mục hoặc một bộ nhớ đệm). Mutex
        chỉ gộp refresh trong một tiến trình: hai tiến trình, hoặc app và widget, vẫn có thể refresh cùng lúc. Độ trễ
        mạng là giả lập; server giả chỉ giữ đúng phần logic cần cho demo, không phải một máy chủ OAuth thật.""")
