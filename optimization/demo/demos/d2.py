import re

ID = "d2"
TITLE = "Debounce và luồng nền khi gõ tìm kiếm"
SLIDES = "21, 33"
NEEDS = ("android",)

SRC = "android/app/src/main/kotlin/optdemo/data/DebounceSearch.kt"
KX = "https://github.com/Kotlin/kotlinx.coroutines/blob/1.11.0/kotlinx-coroutines-core/common/src/flow/"
DEBOUNCE = KX + "operators/Delay.kt#L56"
LATEST = KX + "internal/Merge.kt"
DISPATCH = "https://kotlinlang.org/docs/coroutine-context-and-dispatchers.html"
ANR = "https://developer.android.com/topic/performance/vitals/anr"


def ev(lines, kind):
    return [l for l in lines if re.match(rf"t=\d+ {kind} ", l)]


def run(k):
    k.problem("""
        Người dùng gõ "ao thun" (7 phím, mỗi phím cách 120 ms). Kho giả có độ trễ nhân tạo, được in ở mỗi dòng start:
        từ khóa ngắn khớp nhiều dòng nên trả về chậm hơn. Biến thể "-pause" cho người dùng dừng 500 ms sau chữ "ao",
        lâu hơn mức chờ 300 ms của debounce.""")
    k.code((SRC, "d2-before"), (SRC, "d2-after"))
    runs = {v: k.android("D2", v) for v in ("before", "after", "before-pause", "after-pause")}
    k.evidence("Gõ liền 7 phím", runs["before"], runs["after"], "adb shell am start ... --es demo D2 --es variant before|after")
    t_final, s_final = k.tag("final", "T"), k.tag("final", "S")
    t_last = k.tag("show query", "T")
    s_start = k.tag("start query", "S")
    t_ao = k.tag("start query='ao' ", "T")
    k.evidence("Dừng 500 ms sau 'ao'", runs["before-pause"], runs["after-pause"],
               "adb shell am start ... --es demo D2 --es variant before-pause|after-pause")
    p_start, p_cancel, p_final = k.tag("start query='ao' ", "S"), k.tag("cancel", "S"), k.tag("final", "S")
    p_show = k.tag("show query", "S")

    count = {v: len(ev(l, "start")) for v, l in runs.items()}
    k.table([[v, count[v], len(ev(l, "cancel")), re.search(r"screen='([^']*)'", l[-1])[1]] for v, l in runs.items()],
            ["biến thể", "truy vấn chạy", "bị hủy", "màn hình cuối cùng"])
    k.internals([
        (f"Trước: mỗi phím launch một coroutine riêng, {count['before']} truy vấn chạy chồng thời gian lên nhau trên cùng "
         "luồng main (đồng thời, không phải song song) và không ai hủy ai. Kết quả nào về sau cùng thì thắng, không phải kết quả của từ khóa mới nhất: 'ao' bắt đầu sớm, chạy lâu, về cuối và "
         "đè lên 'ao thun'.", [t_ao, t_last, t_final]),
        ("debounce(300) gom các giá trị trong một vòng select: có giá trị mới trước khi hết 300 ms thì bỏ giá trị cũ và "
         "đặt lại đồng hồ, chỉ phát đi giá trị đứng yên đủ 300 ms.", [s_start, DEBOUNCE]),
        ("collectLatest chạy khối xử lý trong một coroutine con. Có giá trị mới thì nó cancel() coroutine cũ và join() "
         "chờ dừng hẳn rồi mới chạy khối mới, nên 'ao' bị hủy ngay ở delay() đang treo, kết quả cũ không bao giờ hiện.",
         [p_start, p_cancel, LATEST]),
        ("withContext(Dispatchers.IO) đưa truy vấn sang luồng nền (tên DefaultDispatcher-worker-n), show() quay về luồng "
         "main. Trong demo này việc đổi luồng không tạo ra khác biệt: kho giả treo ở delay(), tức là nhường luồng chứ không "
         "chặn, nên bản trước cũng vẫn nhận phím đều. Nó cần thiết khi truy vấn thật chặn luồng (SQLite, đọc tệp, gọi mạng kiểu "
         "chờ): chặn luồng main quá 5 s thì Android báo ANR.", [t_ao, s_start, p_show, DISPATCH, ANR]),
    ])
    k.check("Trước: kết quả cũ đè lên từ khóa cuối", "screen='ao thun'" not in runs["before"][-1], runs["before"][-1])
    k.check("Sau: gõ liền chỉ chạy 1 truy vấn", count["after"] == 1)
    k.check("Sau: màn hình là kết quả của từ khóa cuối", all(runs[v][-1].endswith("screen='ao thun'") for v in ("after", "after-pause")))
    k.check("Sau: truy vấn cũ bị hủy khi có từ khóa mới", any("cancel query='ao' " in l for l in runs["after-pause"]))
    k.check("Sau: truy vấn chạy ngoài luồng main",
            all("thread=main" not in l for v in ("after", "after-pause") for l in ev(runs[v], "start")))
    k.tradeoff("""
        Kết quả hiện chậm thêm 300 ms sau phím cuối. Người gõ chậm hơn 300 ms mỗi phím thì vẫn ra nhiều truy vấn, như
        biến thể "-pause". Hủy chỉ có tác dụng khi truy vấn chịu hủy: delay(), truy vấn suspend của Room và hàm
        suspend của Retrofit thì chịu hủy. Gọi thẳng execute() của OkHttp thì không, phải tự gọi call.cancel(); vòng lặp CPU
        thuần thì phải tự gọi ensureActive(). Độ trễ của kho là nhân tạo, để lỗi xảy ra mỗi lần chạy.""")
