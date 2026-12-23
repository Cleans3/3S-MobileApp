"""A2. Đọc state ở bước nào thì Compose chạy lại từ bước đó."""
import re
import statistics

import labkit

ID = "a2"
TITLE = "Đọc state ở bước vẽ cho hiệu ứng khi cuộn"
SLIDES = "15"
NEEDS = ("android",)

SRC = "android/app/src/main/kotlin/optdemo/ui/A2ReadPhase.kt"
UI = "https://dl.google.com/android/maven2/androidx/compose/ui/ui-android/1.12.1/ui-android-1.12.1-sources.jar"
PHASES = "https://developer.android.com/develop/ui/compose/phases"
RUNS = 5
FRAMES = ("PageBefore|PageLayout|PageAfter|RecomposeScopeImpl.compose|performRecompose|observeReads|updateLayerParameters|"
          "onCommitAffectingLayerParams|sendApplyNotifications|LayoutNode.remeasure|MeasureAndLayoutDelegate.measureAndLayout|Choreographer.doFrame")
NOISE = r"\$default|access\$|updateLayerParameters\$lambda"   # hàm phụ do trình biên dịch sinh ra


def cmd(variant, extras="", package="optdemo.app"):
    return (f"adb shell am start -W -S -n {package}/optdemo.MainActivity --es demo A2 --es variant {variant}"
            f"{extras}; adb logcat -s OPTDEMO:I")


def num(line, key):
    return int(re.search(rf"\b{key}=(-?\d+)", line)[1])


def run(k):
    k.problem("""
        Ảnh đầu trang mờ dần khi cuộn, tức là độ mờ (alpha) đổi ở mỗi khung hình. Compose dựng một khung qua ba bước: composition
        (chạy hàm @Composable), layout (đo và đặt vị trí), draw (vẽ). Cùng một hiệu ứng, demo đọc vị trí cuộn ở ba chỗ khác nhau
        và đếm mỗi bước chạy lại bao nhiêu lần trong 50 khung hình cuộn.

        page_body và header_body là số lần hàm @Composable chạy. measure, place, draw là số lần ảnh được đo, đặt vị trí, ghi lại lệnh vẽ.
        lambda_read là số lần lambda chứa phép đọc chạy.""")
    k.code((SRC, "a2-before"), (SRC, "a2-after"))
    k.code((SRC, "a2-before"), (SRC, "a2-layout"), "Phương án ở giữa: đọc trong bước layout.")

    runs = {"before": [], "layout": [], "after": []}
    for _ in range(RUNS):
        for v in runs:
            runs[v].append(k.android("A2", v))
    facts = {v: [l for l in r[0] if l.startswith(("frame", "total"))] for v, r in runs.items()}
    k.evidence("Đọc trong thân hàm (TRƯỚC) và trong lambda graphicsLayer (SAU)", facts["before"], facts["after"], cmd("before|after"))
    k.evidence("Phương án giữa: đọc trong bước layout", [], facts["layout"], cmd("layout"), extra=True)

    stacks = {}
    with labkit.device_lock():
        labkit.install("noR8")
        for v in runs:
            lines = k.launch_app("A2", v, {"stack": 1}, build="noR8")
            stacks[v] = [l for l in lines if l.startswith("stack=") and re.search(FRAMES, l) and not re.search(NOISE, l)]
    how = cmd("before|after|layout", " --es stack 1", "optdemo.app.nor8") + f" | grep -E '{FRAMES}' | grep -vE '{NOISE}'"
    k.evidence("Ai chạy đoạn mã đọc state ở khung 25? Hàm gần nhất ở trên (bản noR8 để đọc được tên)",
               stacks["before"], stacks["after"], how)
    k.evidence("Như trên, phương án layout", [], stacks["layout"], how, extra=True)

    total = {v: next(l for l in f if l.startswith("total")) for v, f in facts.items()}
    cost = {v: [num(r[-1], "ui_thread_us_median") for r in rs] for v, rs in runs.items()}
    names = {"before": "thân hàm", "layout": "bước layout", "after": "lambda graphicsLayer"}
    k.table([[names[v], *(num(total[v], c) for c in ("page_body", "header_body", "measure", "place", "draw", "lambda_read")),
              statistics.median(cost[v]), f"{min(cost[v])}-{max(cost[v])}"] for v in runs],
            ["đọc state ở", "page_body", "header_body", "measure", "place", "draw", "lambda_read", "µs/khung (trung vị)", "min-max"])
    k.print(f"  µs/khung: thời gian luồng giao diện theo FrameMetrics, {RUNS} lượt xen kẽ, máy ảo trên {labkit.machine()}.")

    b, l, a = total["before"], total["layout"], total["after"]
    k.internals([
        ("Khi một đoạn mã đọc state, Compose ghi lại đoạn nào đã đọc. State đổi thì chỉ đoạn đó bị đánh dấu phải chạy lại. "
         "Vì vậy chỗ đọc quyết định việc phải làm, không phải bản thân hiệu ứng.", [PHASES, k.tag("observeReads", "S", 0)]),
        (f"Đọc trong thân hàm: người đọc là hàm PageBefore, nên Recomposer chạy lại hàm này ở mỗi khung hình ({num(b, 'page_body')} lần), "
         f"tạo Modifier mới, và HeaderImage nhận tham số khác nên cũng chạy lại ({num(b, 'header_body')} lần).",
         [k.tag("PageBefore", "T"), k.tag("performRecompose", "T"), k.tag("total", "T")]),
        (f"Nhưng bước đo và bước vẽ không chạy theo: chỉ {num(b, 'measure')} lần đo trong 50 khung, ở khung đầu tiên. Lúc đó alpha rời khỏi 1. "
         "Modifier.alpha(1f) trả về chính Modifier cũ, còn alpha dưới 1 mới thêm một lớp vẽ (Alpha.kt), nên cấu trúc đổi đúng một lần. "
         "Từ đó Compose thấy chỉ alpha khác nên chỉ cập nhật lớp vẽ (GraphicsLayerModifier.kt).",
         [k.tag("frame=0", "T"), k.tag("frame=25", "T"), UI]),
        (f"Đọc trong graphicsLayer: người đọc là lớp vẽ. Có thay đổi thì Compose gọi thẳng updateLayerParameters để chạy lại đúng lambda đó "
         f"({num(a, 'lambda_read')} lần). Chuỗi gọi không có Recomposer, không có đo.",
         [k.tag("onCommitAffectingLayerParams", "S"), k.tag("sendApplyNotifications", "S"), k.tag("total", "S", 0)]),
        (f"draw={num(a, 'draw')} nghĩa là lệnh vẽ của ảnh cũng không ghi lại. Lớp vẽ là một RenderNode: danh sách lệnh vẽ đã ghi sẵn kèm vài thuộc tính "
         "như alpha. Đổi alpha chỉ là đổi thuộc tính, luồng vẽ của hệ thống dùng lại danh sách lệnh cũ.",
         [k.tag("total", "S", 0), "https://developer.android.com/reference/android/graphics/RenderNode"]),
        (f"Đọc trong bước layout: bỏ được composition nhưng ảnh bị đo và đặt lại ở mỗi khung ({num(l, 'measure')} lần đo).",
         [k.tag("LayoutNode.remeasure", "S", 0), k.tag("total", "S")]),
    ])
    k.check("TRƯỚC: hàm @Composable chạy lại ở mọi khung hình", num(b, "page_body") == num(b, "header_body") == 50)
    k.check("SAU: không composition, không đo, không đặt vị trí", num(a, "page_body") + num(a, "header_body") + num(a, "measure") + num(a, "place") == 0)
    k.check("SAU: lambda đọc state vẫn chạy ở mọi khung, hiệu ứng không mất", num(a, "lambda_read") == 50)
    k.check("Đọc ở layout: không composition nhưng đo lại mọi khung", num(l, "page_body") == 0 and num(l, "measure") == 50)
    k.check("Chuỗi gọi: TRƯỚC qua Recomposer, SAU thì không",
            any("performRecompose" in s for s in stacks["before"]) and not any("performRecompose" in s for s in stacks["after"]))
    k.tradeoff("""
        Khác với slide 15: slide nói đọc trong thân hàm làm chạy lại cả ba bước. Số đo ở đây cho thấy với alpha chỉ có composition chạy lại,
        còn đo và ghi lệnh vẽ thì không. Đọc trong graphicsLayer cũng nhẹ hơn slide nói: không ghi lại lệnh vẽ, chỉ đổi một thuộc tính.
        Hiệu ứng làm đổi kích thước (chiều cao, cỡ chữ) thì vẫn phải đo lại dù đọc ở đâu.

        graphicsLayer chỉ hợp với alpha, dịch chuyển, xoay, phóng to. Trang demo nhỏ nên chênh lệch thời gian nhỏ; trang càng nhiều
        thành phần trong hàm bị chạy lại thì chênh lệch càng lớn.""")
