import re

ID = "b2"
TITLE = "Giới hạn dung lượng và vòng đời của cache"
SLIDES = "18, 31, 35"
NEEDS = ("android",)

SRC = "android/app/src/main/kotlin/optdemo/data/BoundedCache.kt"
LRU = "https://android.googlesource.com/platform/frameworks/base/+/refs/tags/android-14.0.0_r1/core/java/android/util/LruCache.java"
LHM = "https://android.googlesource.com/platform/libcore/+/refs/tags/android-14.0.0_r1/ojluni/src/main/java/java/util/LinkedHashMap.java#329"
BITMAPS = "https://developer.android.com/topic/performance/memory/bitmaps"


def num(n):
    return f"{n:,}".replace(",", ".")


def kv(line):
    return dict(re.findall(r"(\S+?)=(\S+)", line))


def run(k):
    k.problem("""
        Bảng tin cuộn vô hạn giữ mọi ảnh đã xem trong RAM. Mỗi mục ở đây là 256 KB. App thêm 300 mục, đo số mục và
        heap Java. Sau đó người dùng A đăng xuất, người dùng B đăng nhập trên cùng máy và tra lại khóa "history".
        LRU (least recently used) là quy tắc bỏ mục lâu chưa dùng nhất. TTL là thời gian sống của một mục.""")
    k.code((SRC, "b2-before"), (SRC, "b2-after"))
    before, after, lru = (k.android("B2", v) for v in ("before", "after", "lru"))
    k.evidence("300 lần put, rồi đăng xuất và tra lại", before, after, "adb shell am start ... --es demo B2 --es variant before|after")
    t300, s300 = k.tag("inserts=300", "T"), k.tag("inserts=300", "S")
    t_b, s_b = k.tag("user=B", "T"), k.tag("user=B", "S")
    t_out, s_out = k.tag("sign_out", "T"), k.tag("sign_out", "S")
    k.evidence("Cache chỉ chứa 4 byte, mỗi mục 1 byte: thứ tự từ cũ nhất tới mới nhất sau mỗi bước", [], lru,
               "adb shell am start ... --es demo B2 --es variant lru")
    steps = {kv(l)["step"]: l for l in lru if l.startswith("step=")}
    s_get, s_e, s_f = k.tag("step=get(A)", "S"), k.tag("step=put(E)", "S"), k.tag("step=put(F", "S")
    s_hit, s_miss = k.tag("age_ms=0", "S"), k.tag("age_ms>=", "S")

    b, a = kv(before[-4]), kv(after[-4])
    s_in, s_pick, s_limit = k.tag("window_width=", "S"), k.tag("chosen_limit=", "S"), k.tag("limit_bytes=", "S")
    size = kv(k.tags[s_limit])
    limit, item = int(size["limit_bytes"]), int(size["item_bytes"])
    width, height, memory_class, percent = (int(kv(k.tags[s_in])[n]) for n in
                                            ("window_width", "window_height", "memory_class", "heap_percent"))
    two_windows = 2 * width * height * 4
    heap_share = memory_class * 1024 * 1024 * percent // 100
    k.table([[n, l["entries"], num(int(l['heap_delta']))] for n, l in (("không giới hạn", b), (f"LruCache {limit / 1e6:.1f} MB".replace(".", ","), a))],
            ["sau 300 mục", "số mục", "heap Java tăng (byte)"])
    k.internals([
        (f"Không giới hạn thì heap tăng đều theo số mục: {num(int(b['heap_delta']))} byte sau 300 mục, tức là rò rỉ có chủ "
         "đích. Đăng xuất không động tới cache nên B đọc được dữ liệu của A.", [t300, t_out, t_b]),
        (f"Giới hạn là số nhỏ hơn trong hai số. Số thứ nhất: hai cửa sổ ảnh (phần đang hiện và phần sắp cuộn tới), mỗi "
         f"điểm ảnh ARGB_8888 4 byte: 2 x {width} x {height} x 4 = {num(two_windows)} byte.", [s_in, s_pick, BITMAPS]),
        (f"Số thứ hai là mức trần, {percent}% heap của app: {memory_class} x 1.048.576 x {percent}% = {num(heap_share)} byte. "
         f"Số nhỏ hơn là {'hai cửa sổ ảnh' if two_windows <= heap_share else 'mức trần'}, nên giới hạn = {num(limit)} byte.",
         [s_in, s_pick, BITMAPS]),
        ("LruCache bọc một LinkedHashMap tạo với accessOrder = true: mỗi get() chuyển mục đó xuống cuối danh sách, nên "
         "đầu danh sách luôn là mục lâu chưa dùng nhất.", [s_get, LRU + "#88", LHM]),
        (f"LruCache giữ một biến đếm size: put() cộng sizeOf() của mục mới và trừ sizeOf() của mục bị thay, không cộng lại "
         f"cả cache. Sau đó trimToSize() lặp khi size còn lớn hơn giới hạn: lấy mục đầu danh sách (eldest), xóa nó và trừ "
         f"cỡ của nó. Với giới hạn {num(limit)} byte và mục {num(item)} byte thì giữ được {limit // item} mục.",
         [s300, s_e, LRU + "#167", LRU + "#197"]),
        ("Một mục 2 byte đẩy ra 2 mục cũ: giới hạn tính theo byte do sizeOf() báo, không theo số mục.", [s_f]),
        ("TTL không có sẵn trong LruCache: mỗi mục lưu thời điểm ghi, get() thấy quá hạn thì xóa và trả về null như "
         "chưa từng có.", [s_hit, s_miss]),
        ("evictAll() khi đăng xuất xóa hết mục, heap trở về gần mức ban đầu và B không thấy gì.", [s_out, s_b, LRU]),
    ])
    k.check("Không giới hạn: số mục tăng theo số lần put", int(b["entries"]) == int(b["inserts"]), f'{b["entries"]} mục sau {b["inserts"]} lần put')
    k.check("Giới hạn đúng bằng min(hai cửa sổ ảnh, phần heap) tính lại từ số máy báo", limit == min(two_windows, heap_share),
            f"min({num(two_windows)}, {num(heap_share)}) = {num(limit)}")
    k.check("LRU: số mục dừng ở giới hạn / cỡ mục", int(a["entries"]) == limit // item, a["entries"])
    k.check("LRU: heap không tăng theo số lần put", int(a["heap_delta"]) < limit * 1.5 < int(b["heap_delta"]))
    k.check("get(A) cứu A, B bị xóa thay", "evicted=[B]" in steps["put(E)"] and steps["get(A)"].split("oldest_first=")[1].startswith("[B, C, D, A]"))
    k.check("Hết TTL thì get() trả về miss", "hit" in k.tags[s_hit] and "miss" in k.tags[s_miss])
    k.check("Sau đăng xuất người B không đọc được dữ liệu của A", "=null" in k.tags[s_b] and "khách A" in k.tags[t_b])
    k.tradeoff("""
        Giới hạn quá thấp thì cache ít trúng, TTL ngắn thì phải tải lại nhiều. evictAll() chỉ xóa cache trong RAM: cache
        trên đĩa phải xóa riêng. Ở đây mục là mảng byte trên heap Java; với Bitmap thì sizeOf() nên trả về
        allocationByteCount, vì điểm ảnh nằm ở native heap (xem B1). Tài liệu Android còn nhân giới hạn với hệ số theo
        trạng thái app, về 0 khi mọi giao diện đã ẩn; demo không làm phần đó và chỉ tính giới hạn một lần, lúc tạo cache.""")
