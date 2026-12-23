"""A3. Chọn mức hiệu ứng từ tín hiệu thật của máy, và chi phí của làm mờ."""
import re
import statistics
import threading
import time

import labkit

ID = "a3"
TITLE = "Chia mức hiệu ứng theo cấu hình máy"
SLIDES = "16"
NEEDS = ("android",)

SRC = "android/app/src/main/kotlin/optdemo/ui/A3EffectTier.kt"
RUNS = 5


def cmd(variant, step):
    return (f"adb shell am start -W -S -n optdemo.app/optdemo.MainActivity --es demo A3 --es variant {variant} --es step {step}")


def state(k):
    return {"power_save": k.adb("shell", "settings", "get", "global", "low_power").strip().replace("null", "0"),
            "animator_scale": k.adb("shell", "settings", "get", "global", "animator_duration_scale").strip()}


def restore(k, old):
    k.adb("shell", "cmd", "power", "set-mode", "1" if old["power_save"] == "1" else "0")
    k.adb("shell", "dumpsys", "battery", "reset")
    if old["animator_scale"] == "null":
        k.adb("shell", "settings", "delete", "global", "animator_duration_scale")
    else:
        k.adb("shell", "settings", "put", "global", "animator_duration_scale", old["animator_scale"])


def watch(k):
    """Mở app, bật tắt cài đặt hệ thống trong lúc app đang chạy, trả về (log của app, các lệnh đã chạy)."""
    steps = ["cmd power set-mode 1", "cmd power set-mode 0",
             "settings put global animator_duration_scale 0", "settings put global animator_duration_scale 1"]
    result = {}

    def app():
        try:
            result["log"] = k.android("A3", "after", {"step": "watch", "changes": len(steps)}, timeout=60)
        except BaseException as e:
            result["error"] = e

    # Trạng thái đầu phải là: rút sạc (có sạc thì Android không cho bật tiết kiệm pin), animation bình thường.
    k.adb("shell", "dumpsys", "battery", "unplug")
    k.adb("shell", "cmd", "power", "set-mode", "0")
    k.adb("shell", "settings", "put", "global", "animator_duration_scale", "1")
    k.adb("logcat", "-c")
    t = threading.Thread(target=app)
    t.start()
    for n, step in enumerate(steps, 1):
        while t.is_alive() and k.adb("logcat", "-d", "-v", "raw", "-s", "OPTDEMO:I").count("live ") < n:
            time.sleep(0.3)
        if t.is_alive():
            k.adb("shell", *step.split())
    t.join()
    if "error" in result:
        raise result["error"]
    return result["log"], steps


def frames(text):
    """Đọc bảng framestats: mỗi dòng là một khung hình, mỗi cột là một mốc thời gian tính bằng ns."""
    rows = text.split("---PROFILEDATA---")[1].strip().splitlines()
    names = rows[0].strip(",").split(",")
    out = [dict(zip(names, map(int, r.strip(",").split(",")))) for r in rows[1:]]
    return [f for f in out if f["Flags"] == 0]


def median_ms(fs, start, end):
    return statistics.median(f[end] - f[start] for f in fs) / 1e6


def run(k):
    k.problem("""
        Thanh menu nền kính mờ (blur) nằm trên danh sách đang cuộn. GPU phải làm mờ lại ở mỗi khung hình. Bản TRƯỚC bật cho mọi máy.
        Bản SAU chọn một trong ba mức: CAO (làm mờ cả khi cuộn), VUA (chỉ sau menu và hộp thoại), NHE (phẳng), dựa trên tín hiệu do Android cung cấp.""")
    k.code((SRC, "a3-before"), (SRC, "a3-after"),
           "Hàm đọc tín hiệu nằm ở vùng a3-signals, đoạn làm mờ ở vùng a3-blur của cùng tệp.")

    with labkit.device_lock():
        old = state(k)
        try:
            log, steps = watch(k)
        finally:
            restore(k, old)
        back = state(k)
        rules = [l for l in log if l.startswith("rule")]
        live = [l for l in log if l.startswith("live")]
        k.evidence("Bảng quyết định: đưa tín hiệu giả định vào đúng hàm pickTier của app", [], rules, cmd("after", "watch"), extra=True)
        shown = [live[0]]
        for step, l in zip(steps, live[1:]):
            shown += [f"(máy tính chạy: adb shell {step})", l]
        k.evidence("Tín hiệu thật của máy ảo, app đang mở và không khởi động lại", [], shown, cmd("after", "watch"))

        dumps = {"before": [], "after": []}
        for _ in range(RUNS):
            for v in dumps:
                k.android("A3", v, {"step": "cost"})
                dumps[v].append(k.adb("shell", "dumpsys", "gfxinfo", labkit.PACKAGE, "framestats"))
    pick = lambda text: [" ".join(l.split()) for l in re.findall(
        r".*Total frames.*|.*50th gpu.*|.*90th gpu.*|.*RenderTarget.*|.*Pipeline.*|Total GPU memory usage:\n.*", text)]
    med = {}
    for v, ds in dumps.items():
        fs = [frames(d) for d in ds]
        med[v] = {"ui": [median_ms(f, "HandleInputStart", "SyncQueued") for f in fs],
                  "render": [median_ms(f, "SyncStart", "CommandSubmissionCompleted") for f in fs],
                  "gpu": [median_ms(f, "CommandSubmissionCompleted", "GpuCompleted") for f in fs]}
    first = {v: [*dict.fromkeys(pick(d[0])),
                 "framestats, luồng vẽ, trung vị mỗi lượt (ms): " + " ".join(f"{x:.2f}" for x in med[v]["render"])]
             for v, d in dumps.items()}
    k.evidence("Cuộn 130 khung hình: thanh mờ (TRƯỚC) và thanh phẳng (SAU)", first["before"], first["after"],
               cmd("before|after", "cost") + "; adb shell dumpsys gfxinfo optdemo.app framestats | "
               "grep -E -A1 'Total frames|50th gpu|90th gpu|RenderTarget|Pipeline|Total GPU'")

    cell = lambda xs: f"{statistics.median(xs):.2f} ({min(xs):.2f}-{max(xs):.2f})"
    k.table([[n, *(cell(med[v][c]) for c in ("ui", "render", "gpu"))] for n, v in (("làm mờ (trước)", "before"), ("phẳng (sau)", "after"))],
            ["biến thể", "luồng giao diện ms", "luồng vẽ ms", "GPU ms"])
    k.print(f"  Trung vị mỗi khung, trong ngoặc là nhỏ nhất-lớn nhất của {RUNS} lượt xen kẽ. Tính từ các cột của framestats.")
    k.print(f"  GPU ở đây do CPU giả lập (SwiftShader) trên {labkit.machine()}. KHÔNG phải số của điện thoại.")

    apart = lambda c: min(med["before"][c]) > max(med["after"][c])
    if apart("gpu"):
        gpu_note = "Thời gian GPU của bản làm mờ cũng cao hơn ở mọi lượt."
    else:
        gpu_note = ("Cột GPU của hai bản chồng nhau giữa các lượt, nên trên máy ảo này không kết luận được gì về thời gian GPU.")
    tiers = [re.search(r"tier=(\w+)", l)[1] for l in live]
    targets = [l for l in first["before"] if "RenderTarget" in l]
    k.internals([
        ("Từ Android 12 có Media Performance Class, nhưng nó chỉ xác nhận máy đạt chuẩn của nhóm máy mạnh (video, camera, bộ nhớ, màn hình). "
         "Máy không khai báo thì giá trị là 0, nên nó không phân biệt được máy tầm trung với máy yếu, và cũng không đổi khi bật tiết kiệm pin. "
         "Vì vậy app đọc từng tín hiệu: phiên bản Android, tổng RAM, cờ isLowRamDevice, chế độ tiết kiệm pin, tỉ lệ thời gian animation.",
         [k.tag("live", nth=0), "https://developer.android.com/reference/android/app/ActivityManager",
          "https://developer.android.com/reference/android/os/Build.VERSION#MEDIA_PERFORMANCE_CLASS",
          "https://developer.android.com/topic/performance/performance-class"]),
        ("Khi người dùng bật tiết kiệm pin, hệ thống phát một thông báo (broadcast) ACTION_POWER_SAVE_MODE_CHANGED. App nghe thông báo này, "
         "đọc lại tín hiệu và ghi vào state, nên mức hiệu ứng đổi ngay khi app đang mở.",
         [k.tag("set-mode 1"), k.tag("power_save=true animator_scale=1.0", nth=-1),
          "https://developer.android.com/reference/android/os/PowerManager"]),
        ("Tỉ lệ animation nằm trong bảng cài đặt hệ thống, không có broadcast, nên app theo dõi bằng ContentObserver.",
         [k.tag("animator_duration_scale 0"), k.tag("live sdk", nth=3)]),
        ("RenderEffect gắn vào lớp vẽ của thanh menu: phần danh sách phía sau được vẽ ra một vùng ảnh tạm, rồi bộ lọc làm mờ chạy trên vùng đó. "
         "Các vùng ảnh tạm này là dòng RenderTarget trong bộ nhớ GPU, bản phẳng không có.",
         [k.tag("RenderTarget", "T") if targets else k.tag("Pipeline", "T"), k.tag("Total GPU", "S"),
          "https://developer.android.com/reference/android/graphics/RenderEffect"]),
        ("Danh sách cuộn nên nội dung sau thanh đổi ở mỗi khung hình, kết quả làm mờ không dùng lại được. "
         f"Luồng vẽ mất {statistics.median(med['before']['render']):.2f} ms mỗi khung thay vì {statistics.median(med['after']['render']):.2f} ms"
         + (", cao hơn ở mọi lượt. " if apart("render") else ", nhưng các lượt chồng nhau. ") + gpu_note,
         [k.tag("framestats", "T"), k.tag("framestats", "S"), k.tag("50th gpu", "T"), k.tag("50th gpu", "S")]),
    ])
    k.check("Đổi cài đặt hệ thống thì mức hiệu ứng đổi theo, app không khởi động lại", tiers == [tiers[0], "NHE", tiers[0], "NHE", tiers[0]] and tiers[0] != "NHE",
            " > ".join(tiers))
    k.check("Cả ba mức đều đạt được với tín hiệu phù hợp", {re.search(r"tier=(\w+)", l)[1] for l in rules} == {"CAO", "VUA", "NHE"})
    k.check("Chỉ bản làm mờ cần vùng ảnh tạm trên GPU", bool(targets) and not any("RenderTarget" in l for l in first["after"]),
            targets[0] if targets else "")
    k.check("Cài đặt máy đã trả về như cũ", back == old, str(back))
    k.tradeoff("""
        Số ms ở trên chỉ so hai bản trên cùng máy ảo. Muốn đặt ngưỡng thì phải đo trên điện thoại yếu thật.

        Ngưỡng 4096 MB là lựa chọn của nhóm, không phải của Android. RAM nhỏ không chắc GPU yếu, nên máy tốt có thể bị xếp mức thấp.
        Máy ảo này luôn dừng ở mức VUA, mức CAO chỉ được kiểm bằng tín hiệu giả định. Mỗi mức là một giao diện phải kiểm thử riêng.

        Bật tiết kiệm pin còn chuyển máy sang giao diện tối, và Android mặc định tạo lại Activity khi đó. Demo khai báo
        configChanges="uiMode" để chỉ quan sát riêng tín hiệu.""")
