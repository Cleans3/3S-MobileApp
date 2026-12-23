"""A1. Lazy list và key: hàng nào được tạo, lúc nào, và state của hàng đi đâu khi danh sách đổi."""
import re
import statistics

import labkit

ID = "a1"
TITLE = "Lazy list và key cho danh sách dài"
SLIDES = "14"
NEEDS = ("android",)

SRC = "android/app/src/main/kotlin/optdemo/ui/A1LazyList.kt"
FOUNDATION = "https://dl.google.com/android/maven2/androidx/compose/foundation/foundation-android/1.12.1/foundation-android-1.12.1-sources.jar"
UI = "https://dl.google.com/android/maven2/androidx/compose/ui/ui-android/1.12.1/ui-android-1.12.1-sources.jar"
DOC = "https://developer.android.com/develop/ui/compose/lists"
ROWS = 1000
RUNS = 5
FRAMES = ("ProductRow|CompositionImpl.setContent|SubcompositionsState.subcompose|LazyListMeasuredItemProvider.getAndMeasure|"
          "measureLazyList|AndroidComposeView.onMeasure|ViewRootImpl.performMeasure|PausedCompositionImpl.resume|"
          "HandleAndRequestImpl.executeRequest|AndroidPrefetchScheduler.runRequest|Handler.handleCallback|Choreographer.doFrame")


def cmd(variant, extras="", package="optdemo.app"):
    return (f"adb shell am start -W -S -n {package}/optdemo.MainActivity --es demo A1 --es variant {variant}"
            f"{extras}; adb logcat -s OPTDEMO:I")


def num(lines, key):
    return int(re.search(rf"\b{key}=(-?\d+)", "\n".join(lines))[1])


def stack(lines, tag):
    """Các hàm chính trong chuỗi gọi."""
    out = []
    for l in lines:
        if l.startswith(f"stack={tag} ") and re.search(FRAMES, l) and "$default" not in l:
            out.append(l)
    return out


def run(k):
    k.problem(f"""
        Danh mục rất dài nhưng màn hình chỉ hiện khoảng 10 hàng. Column tạo đủ mọi hàng ngay khi mở. LazyColumn chỉ tạo hàng
        cần hiện. Demo dùng cùng một hàng (ProductRow) cho mọi biến thể và ghi lại từng lần hàng được tạo, được bỏ, được dùng lại.

        Composition là bước chạy hàm @Composable để biết màn hình gồm những gì. "compose row=5" trong log nghĩa là hàm vẽ
        hàng số 5 vừa chạy. "node" là phần tử giao diện mà Compose giữ lại sau khi hàm chạy xong.""")
    k.code((SRC, "a1-before"), (SRC, "a1-after"))
    k.code((SRC, "a1-nokey"), (SRC, "a1-after"), "So riêng tác dụng của key: cùng là LazyColumn, chỉ khác tham số key.")

    opens = {"before": [], "after": []}
    for _ in range(RUNS):
        for v in opens:
            opens[v].append(k.android("A1", v, {"n": ROWS}))
    b, a = opens["before"][0], opens["after"][0]
    limit = k.adb("shell", "getprop", "dalvik.vm.heapgrowthlimit").strip()
    k.evidence(f"Mở màn hình với {ROWS} sản phẩm", [*b[:2], f"getprop dalvik.vm.heapgrowthlimit: {limit}"], a[:3], cmd("before|after", f" --es n {ROWS}"))

    big = 100_000
    try:
        big_before = k.launch_app("A1", "before", {"n": big}, timeout=25)
    except labkit.LabError as e:
        big_before = [l for l in k.launch if l.startswith(("Status", "WaitTime"))] + [str(e).splitlines()[0].rstrip(":")]
    k.adb("shell", "am", "force-stop", labkit.PACKAGE)
    big_after = k.android("A1", "after", {"n": big})
    k.evidence(f"Mở màn hình với {big} sản phẩm (chờ tối đa 25 s)", big_before, big_after[:3], cmd("before|after", f" --es n {big}"))

    scroll_b = k.android("A1", "before", {"n": ROWS, "step": "scroll"})
    scroll_a = k.android("A1", "after", {"n": ROWS, "step": "scroll"})
    moving = [l for l in scroll_a if l.startswith(("frame=", "scrolled")) and not l.startswith("frame=0 ")]
    k.evidence("Cuộn 30 khung hình, mỗi khung 40 px. Bỏ các dòng frame=0 là lúc mở màn hình",
               [l for l in scroll_b if l.startswith("scrolled")], moving,
               cmd("before|after", f" --es n {ROWS} --es step scroll") + " | grep -v 'frame=0 '", extra=True)

    nokey = k.android("A1", "nokey", {"step": "insert"})
    keyed = k.android("A1", "after", {"step": "insert"})
    cut = lambda lines: [l for l in lines if l.startswith(("frame=", "inserted", "scrolled", "position"))]
    k.evidence("Chèn một sản phẩm (mã -1) lên đầu. TRƯỚC là LazyColumn không key, SAU là có key", cut(nokey), cut(keyed),
               cmd("nokey|after", " --es step insert"))

    with labkit.device_lock():
        labkit.install("noR8")
        deep = k.launch_app("A1", "after", {"step": "scroll", "stack": 1}, build="noR8")
    in_measure, in_prefetch = stack(deep, "measure"), stack(deep, "prefetch")
    how = (cmd("after", " --es step scroll --es stack 1", "optdemo.app.nor8")
           + f" | grep -E '{FRAMES}' | grep -v 'default'")
    k.evidence("Ai gọi hàm vẽ hàng lúc mở màn hình? Chuỗi gọi hàm, hàm gần nhất ở trên (bản noR8 để đọc được tên)", [], in_measure, how)
    k.evidence("Ai gọi hàm vẽ hàng lúc cuộn?", [], [l for l in deep if "via=prefetch" in l][:1] + in_prefetch, how, extra=True)

    def spread(v, key):
        xs = [num(o, key) for o in opens[v]]
        return [statistics.median(xs), f"{min(xs)}-{max(xs)}"]

    k.table([["Column", ROWS, num(b, "composed"), *spread("before", "first_frame_ms"), *spread("before", "heap_kb")],
             ["LazyColumn", ROWS, num(a, "composed"), *spread("after", "first_frame_ms"), *spread("after", "heap_kb")],
             ["LazyColumn", big, num(big_after, "composed"), num(big_after, "first_frame_ms"), "1 lần", num(big_after, "heap_kb"), "1 lần"]],
            ["biến thể", "sản phẩm", "hàng được tạo", "khung đầu ms (trung vị)", "min-max", "heap KB (trung vị)", "min-max"], extra=True)
    k.print(f"  {RUNS} lượt xen kẽ, máy ảo Android 14 trên {labkit.machine()}. Không suy ra thời gian trên điện thoại.")

    per_row = num(b, "heap_kb") / ROWS
    total, nodes = num(scroll_a[-1:], "composed_total"), num(scroll_a[-1:], "nodes_total")
    reuse = next(l for l in moving if "reuse" in l)
    old_row, new_row = re.search(r"row=(-?\d+)->(-?\d+)", reuse).groups()
    first_visible = num(keyed, "first_visible_index")
    k.internals([
        (f"Column chạy vòng lặp trong composition, trước khi biết màn hình cao bao nhiêu, nên hàm vẽ hàng chạy đủ {ROWS} lần. "
         f"Mỗi hàng giữ khoảng {per_row:.0f} KB heap. Suy theo tỉ lệ thì {big} hàng cần khoảng {per_row * big / 1024:.0f} MB, "
         f"trong khi máy ảo này giới hạn heap thường của mỗi app ở {limit}. "
         f"Chạy thật với {big} hàng: {big_before[-1]}."
         + (" Log chỉ cho thấy app chưa vẽ xong khi hết giờ chờ, không cho biết là do hết bộ nhớ hay vẫn đang tạo hàng."
            if "hết giờ" in big_before[-1] else ""),
         [k.tag("Status", "T"), k.tag(big_before[-1], "T"), k.tag(f"composed={ROWS}", "T"), k.tag("heap_kb", "T"), k.tag("heapgrowthlimit")]),
        ("LazyColumn đảo thứ tự: hàm vẽ hàng được gọi từ bên trong bước đo (measure). Đọc từ dưới lên: hệ thống yêu cầu đo, "
         "measureLazyList lấy từng hàng, subcompose mới chạy hàm ProductRow. SubcomposeLayout là loại layout cho phép "
         "tạo nội dung ngay trong lúc đo.",
         [k.tag("performMeasure"), k.tag("measureLazyList"), k.tag("SubcompositionsState.subcompose", nth=0), k.tag("stack=measure", nth=0), UI]),
        (f"Đo tới khi các hàng lấp đầy chiều cao màn hình thì dừng, nên số hàng tạo ra là {num(big_after, 'composed')} "
         f"dù danh sách có {ROWS} hay {big} sản phẩm.",
         [k.tag("composed=", "S", 0), k.tag(f"rows={big}", "S"), k.tag("visible", "S", 0)]),
        ("Khi cuộn, hàng sắp hiện được chuẩn bị trước (prefetch) lúc luồng giao diện rảnh giữa hai khung hình: chuỗi gọi bắt đầu "
         "từ Handler, không đi qua bước đo. Chiến lược mặc định chỉ chuẩn bị hàng kế tiếp theo hướng cuộn "
         "(LazyListPrefetchStrategy.kt trong mã nguồn).",
         [k.tag("via=prefetch"), k.tag("executeRequest"), k.tag("Handler.handleCallback"), FOUNDATION]),
        (f"Hàng ra khỏi màn hình bị bỏ (dispose), nhưng node của nó được giữ lại để dùng cho hàng khác: node của hàng {old_row} "
         f"chuyển thành hàng {new_row}. Nhờ vậy {total} lần tạo hàng chỉ cần {nodes} node. Compose giữ tối đa 7 node chờ cho mỗi loại hàng "
         "(MaxItemsToRetainForReuse trong LazyLayout.kt).",
         [k.tag(f"dispose row={old_row}", "S", 0), k.tag(reuse, "S", 0), k.tag("scrolled px", "S"), FOUNDATION]),
        ("Không khai báo key thì key là vị trí. Chèn lên đầu làm mọi vị trí chứa sản phẩm khác, nên mọi hàng đang hiện chạy lại. "
         "Node không bị tạo mới mà được cập nhật. State nằm theo vị trí nên bị gán nhầm: sản phẩm mới nhận state của sản phẩm 0.",
         [k.tag("inserted", "T"), k.tag("reuse row=0->-1", "T"), k.tag("position=0", "T"), DOC]),
        (f"Có key theo mã sản phẩm thì hàng cũ được nhận ra, không hàng nào chạy lại và state đi theo sản phẩm. Danh sách còn giữ nguyên chỗ "
         f"đang xem: sau khi chèn, hàng trên cùng có vị trí {first_visible}, phải cuộn lên mới thấy hàng mới và lúc đó mới tạo nó.",
         [k.tag("inserted", "S"), k.tag("compose row=-1", "S"), k.tag("position=0", "S"), k.tag("position=1", "S")]),
    ])

    wrong = [l for l in nokey if l.startswith("position") and num([l], "product") != num([l], "state_born_with")]
    right = [l for l in keyed if l.startswith("position") and num([l], "product") == num([l], "state_born_with")]
    k.check("Column tạo đủ mọi hàng", num(b, "composed") == ROWS, f"{num(b, 'composed')}/{ROWS}")
    k.check("LazyColumn tạo số hàng như nhau với hai cỡ danh sách", num(a, "composed") == num(big_after, "composed") < 50,
            f"{num(a, 'composed')} và {num(big_after, 'composed')} hàng")
    k.check("Hàng được tạo bên trong bước đo", any("measureLazyList" in l for l in in_measure))
    k.check("Có hàng được chuẩn bị trước, ngoài bước đo", in_prefetch and not any("measureLazyList" in l for l in in_prefetch))
    k.check("Node được dùng lại khi cuộn", nodes < total, f"{nodes} node cho {total} hàng")
    k.check("Không key: mọi hàng đang hiện chạy lại, state sai chỗ", num(nokey, "rerun") == num(nokey, "composed") and len(wrong) == 4,
            f"{num(nokey, 'rerun')} hàng chạy lại")
    k.check("Có key: không hàng nào chạy lại, state đúng chỗ", num(keyed, "rerun") == 0 and len(right) == 4)
    k.tradeoff("""
        Khác với cách nói trên slide 14: thiếu key không làm hàng bị tạo lại từ đầu. Node vẫn được dùng lại, cái giá thật là mọi hàng
        đang hiện phải chạy lại và state bị gán nhầm hàng. Gán nhầm state là lỗi hiển thị, nặng hơn chuyện chậm.

        Key phải là duy nhất và lưu được vào Bundle; hai sản phẩm trùng key làm app dừng. Danh sách ngắn và cố định thì Column đơn giản hơn.
        LazyColumn phải tạo hàng trong lúc cuộn, nên hàng quá nặng vẫn gây giật.""")
