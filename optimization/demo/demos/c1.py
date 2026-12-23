"""C1. R8 thu gọn mã, Baseline Profile biên dịch sẵn phần mã lúc mở app."""
import re
import statistics
import struct
import zipfile

import labkit

ID = "c1"
TITLE = "R8 và Baseline Profile"
SLIDES = "19"
NEEDS = ("android",)

APP = labkit.ROOT / "android/app"
MAPPING = APP / "build/outputs/mapping/release"
RUNS = 12
PKG = labkit.PACKAGE
FOLLOW = "optdemo.ui.A1LazyList"
R8_DOC = "https://developer.android.com/topic/performance/app-optimization/enable-app-optimization"
PROFILE_DOC = "https://developer.android.com/topic/performance/baselineprofiles/overview"
ART_DOC = "https://source.android.com/docs/core/runtime/configure"


def read_dex(path):
    """Đọc phần đầu mỗi tệp .dex trong APK: (số lớp, số hàm được nhắc tới, tập tên lớp)."""
    classes = methods = size = 0
    names = set()
    with zipfile.ZipFile(path) as z:
        for entry in z.namelist():
            if not re.fullmatch(r"classes\d*\.dex", entry):
                continue
            d = z.read(entry)
            size += len(d)
            string_off, _, type_off = struct.unpack_from("<III", d, 0x3C)
            methods += struct.unpack_from("<I", d, 0x58)[0]
            count, class_off = struct.unpack_from("<II", d, 0x60)
            classes += count
            for i in range(count):
                type_index, = struct.unpack_from("<I", d, class_off + i * 32)
                string_index, = struct.unpack_from("<I", d, type_off + type_index * 4)
                start, = struct.unpack_from("<I", d, string_off + string_index * 4)
                while d[start] & 0x80:      # bỏ qua độ dài chuỗi, mã hóa kiểu ULEB128
                    start += 1
                names.add(d[start + 1:d.index(b"\0", start + 1)].decode("utf-8", "replace")[1:-1].replace("/", "."))
    return {"dex": size, "classes": classes, "methods": methods, "names": names}


def dexopt(k):
    text = k.adb("shell", "dumpsys", "package", PKG)
    return next(l.strip() for l in text.splitlines() if "[status=" in l)


def compile_as(k, mode):
    out = k.adb("shell", "cmd", "package", "compile", "-m", mode, "-f", PKG)
    if "Success" not in out:
        raise labkit.LabError(f"Biên dịch {mode} thất bại: {out}")


def startup(k):
    k.launch_app("A2", "after")
    return int(next(l for l in k.launch if l.startswith("TotalTime")).split()[1])


def run(k):
    k.problem("""
        R8 là công cụ chạy lúc build: xóa mã không dùng, đổi tên lớp và hàm thành tên ngắn, gộp mã. Tệp .dex trong APK chứa mã máy ảo của Android.

        Khi vừa cài, phần lớn mã .dex được chạy bằng cách thông dịch hoặc biên dịch dần trong lúc chạy (JIT). Baseline Profile là danh sách hàm
        đi kèm APK để máy biên dịch sẵn chúng thành mã máy (AOT). Demo so hai trạng thái của cùng một APK.""")
    k.code(("android/app/build.gradle.kts", "r8-before"), ("android/app/build.gradle.kts", "r8-after"),
           "Hai bản build từ cùng mã nguồn. Baseline Profile không cần cờ: tệp app/src/main/baseline-prof.txt có mặt là Gradle tự gộp vào APK.")

    apks = {"noR8": labkit.apk("noR8"), "release": labkit.apk("release")}
    dex = {b: read_dex(p) for b, p in apks.items()}
    with zipfile.ZipFile(apks["release"]) as z:
        photo = z.getinfo("assets/onitsuka-4288.jpg").compress_size
    line = lambda b: [f"{apks[b].name}: {apks[b].stat().st_size} byte",
                      f"classes*.dex: {dex[b]['dex']} byte, {dex[b]['classes']} lớp, {dex[b]['methods']} hàm (method_ids)",
                      f"ảnh của demo B1 nằm trong APK: {photo} byte"]
    k.evidence("Kích thước APK và số đếm đọc từ phần đầu tệp .dex", line("noR8"), line("release"),
               "đọc class_defs_size và method_ids_size bằng struct, xem read_dex() trong demos/c1.py")

    mapping = (MAPPING / "mapping.txt").read_text(encoding="utf-8").splitlines()
    at = next(i for i, l in enumerate(mapping) if l.startswith(f"{FOLLOW} -> "))
    short = mapping[at].split(" -> ")[1].rstrip(":")
    k.evidence(f"Theo một lớp qua R8: {FOLLOW}",
               [f"trong app-noR8.apk có lớp {FOLLOW}: {FOLLOW in dex['noR8']['names']}"],
               [f"mapping.txt:{at + 1}: {mapping[at]}",
                f"trong app-release.apk có lớp {FOLLOW}: {FOLLOW in dex['release']['names']}",
                f"trong app-release.apk có lớp {short}: {short in dex['release']['names']}"],
               f"grep -n '^{FOLLOW} ->' app/build/outputs/mapping/release/mapping.txt", extra=True)

    usage = (MAPPING / "usage.txt").read_text(encoding="utf-8").splitlines()
    removed = [l for l in usage if l and l[0] != " " and not l.endswith(":")]
    gone = next(c for c in removed if c.startswith("androidx.compose.material3.") and "$" not in c and c in dex["noR8"]["names"])
    keep = next((APP / "build/intermediates/aapt_proguard_file/release").rglob("aapt_rules.txt"))
    rule = next(l for l in keep.read_text(encoding="utf-8").splitlines() if "MainActivity" in l)
    seeds = (MAPPING / "seeds.txt").read_text(encoding="utf-8").splitlines()
    k.evidence("Lớp bị xóa và lớp được giữ", [f"trong app-noR8.apk có lớp {gone}: {gone in dex['noR8']['names']}"],
               [f"usage.txt:{usage.index(gone) + 1}: {gone}",
                f"trong app-release.apk có lớp {gone}: {gone in dex['release']['names']}",
                f"usage.txt liệt kê {len(removed)} lớp bị xóa trọn vẹn",
                f"aapt_rules.txt (Gradle sinh từ AndroidManifest.xml): {rule}",
                f"seeds.txt:{seeds.index('optdemo.MainActivity') + 1}: optdemo.MainActivity"],
               "xem usage.txt, seeds.txt trong app/build/outputs/mapping/release")

    with labkit.device_lock():
        labkit.install("release")
        k.adb("shell", "am", "broadcast", "-a", "androidx.profileinstaller.action.INSTALL_PROFILE",
              f"{PKG}/androidx.profileinstaller.ProfileInstallReceiver")
        base = k.adb("shell", "pm", "path", PKG).split()[0].removeprefix("package:")
        oat = base.rsplit("/", 1)[0] + "/oat"
        files = lambda: [l.split("/")[-1] + ": " + l.split()[0] + " byte" for l in
                         k.adb("shell", f"find {oat} -type f -exec stat -c '%s %n' {{}} +").splitlines()]
        compile_as(k, "verify")
        state_b = [dexopt(k), *files()]
        compile_as(k, "speed-profile")
        state_a = [dexopt(k), *files()]
        k.evidence("Trạng thái biên dịch của cùng một APK", state_b, state_a,
                   f"adb shell cmd package compile -m verify|speed-profile -f {PKG}; adb shell dumpsys package {PKG}")

        prof = f"/data/misc/profiles/ref/{PKG}/primary.prof"
        dump = k.adb("shell", f"profman --profile-file={prof} --apk={base} --dex-location={base} --dump-classes-and-methods").splitlines()
        methods = [l for l in dump if "->" in l]
        own = [l for l in dump if "optdemo/" in l]
        text = (APP / "src/main/baseline-prof.txt").read_text(encoding="utf-8").splitlines()
        merged = next((APP / "build/intermediates/merged_art_profile/release").rglob("baseline-prof.txt")).read_text(encoding="utf-8").splitlines()
        mine = sum("optdemo" in l for l in merged)
        with zipfile.ZipFile(apks["release"]) as z:
            packed = z.getinfo("assets/dexopt/baseline.prof").file_size
        k.evidence("Nội dung profile", [], [f"baseline-prof.txt: {l}" for l in text if not l.startswith("#")]
                   + [f"sau khi Gradle gộp với profile của các thư viện: {len(merged)} dòng, trong đó {mine} dòng của app",
                      f"assets/dexopt/baseline.prof trong APK: {packed} byte",
                      f"profman đọc trên máy: {len(methods)} hàm, {len(dump) - len(methods)} lớp", *own[:4]],
                   f"adb shell profman --profile-file={prof} --apk=base.apk --dump-classes-and-methods", extra=True)

        times = {"verify": [], "speed-profile": []}
        for _ in range(RUNS):
            for mode in times:
                compile_as(k, mode)
                startup(k)      # lượt đầu sau khi biên dịch còn phải đọc tệp mới từ đĩa, không tính
                times[mode].append(startup(k))
    k.evidence(f"TotalTime của {RUNS} lần mở app nguội, xen kẽ hai trạng thái (ms)", [" ".join(map(str, times["verify"]))],
               [" ".join(map(str, times["speed-profile"]))], f"adb shell am start -W -S -n {PKG}/optdemo.MainActivity --es demo A2 --es variant after")

    q = {m: statistics.quantiles(t, n=4) for m, t in times.items()}
    k.table([[m, f"{q[m][1]:.0f}", f"{q[m][0]:.0f}-{q[m][2]:.0f}", f"{min(t)}-{max(t)}"] for m, t in times.items()],
            ["trạng thái", "trung vị ms", "nửa giữa", "min-max"], extra=True)
    k.print(f"  Máy ảo Android 14 trên {labkit.machine()}.")
    gain = q["verify"][1] - q["speed-profile"][1]
    clear = q["speed-profile"][2] < q["verify"][0]
    verdict = (f"Trung vị giảm {gain:.0f} ms ({gain / q['verify'][1]:.0%}), hai khoảng nửa giữa không chồng nhau." if clear else
               f"Chênh lệch trung vị {gain:.0f} ms nằm trong độ dao động của phép đo (hai khoảng nửa giữa chồng nhau), nên chưa kết luận được là nhanh hơn.")
    k.print(f"  {verdict}")

    ratio = apks["release"].stat().st_size / apks["noR8"].stat().st_size
    k.internals([
        ("R8 bắt đầu từ những chỗ chắc chắn được dùng. MainActivity do Android tạo theo tên ghi trong manifest, R8 không thấy ai gọi, "
         "nên Gradle sinh sẵn luật -keep cho nó.", [k.tag("aapt_rules"), k.tag("seeds.txt")]),
        (f"Từ đó R8 đi theo mọi lời gọi. Thứ không ai gọi tới thì bị xóa: thư viện Material có {gone.rsplit('.', 1)[1]} nhưng app không dùng.",
         [k.tag("usage.txt:"), k.tag(f"có lớp {gone}", "S"), k.tag(f"có lớp {gone}", "T")]),
        (f"Lớp còn lại được đổi tên ngắn, {FOLLOW} thành {short}. mapping.txt là bảng tra ngược, phải giữ lại để đọc được báo cáo lỗi của bản release.",
         [k.tag("mapping.txt:"), k.tag(f"có lớp {short}:"), R8_DOC]),
        (f"Kết quả: APK còn {ratio:.1%} so với bản không R8, từ {dex['noR8']['classes']} lớp còn {dex['release']['classes']} lớp. Riêng .dex còn {dex['release']['dex'] / dex['noR8']['dex']:.1%}. "
         "R8 không thu nhỏ ảnh, nên tệp ảnh nằm nguyên trong cả hai bản. App demo rất nhỏ "
         "mà thư viện lớn, nên mức giảm ở đây nhiều hơn ở app thật.", [k.tag("byte", "T", 0), k.tag("method_ids", "T"), k.tag("byte", "S", 0), k.tag("method_ids", "S"), k.tag("ảnh của demo", "S")]),
        ("Trạng thái verify: mã chỉ được kiểm tra hợp lệ, chưa có mã máy, khi chạy phải thông dịch rồi JIT. speed-profile: các hàm có trong profile "
         "được biên dịch sẵn, nên tệp .odex lớn hẳn lên.", [k.tag("status=verify"), k.tag("status=speed-profile"), k.tag("base.odex", "T"), k.tag("base.odex", "S"), ART_DOC]),
        ("Dòng trong profile là mẫu tên hàm: H là hay chạy, S là dùng lúc khởi động, P là ngay sau khởi động. Ta viết theo tên gốc, Gradle viết lại "
         "theo tên R8 đã đổi. Phần lớn nội dung đến từ profile mà các thư viện (Compose, Activity) tự kèm.",
         [k.tag("baseline-prof.txt: HSPL"), k.tag("sau khi Gradle gộp"), k.tag("profman đọc"), PROFILE_DOC]),
        (verdict, [k.tag(" ".join(map(str, times["verify"])), "T"), k.tag(" ".join(map(str, times["speed-profile"])), "S")]),
    ])
    k.check("R8 làm APK nhỏ hơn, ít lớp và ít hàm hơn", ratio < 1 and dex["release"]["classes"] < dex["noR8"]["classes"]
            and dex["release"]["methods"] < dex["noR8"]["methods"], f"APK còn {ratio:.1%}")
    k.check("Lớp theo dõi đã đổi tên đúng như mapping.txt", FOLLOW not in dex["release"]["names"] and short in dex["release"]["names"])
    k.check("Lớp trong usage.txt không còn trong APK", gone not in dex["release"]["names"])
    k.check("MainActivity giữ nguyên tên", "optdemo.MainActivity" in dex["release"]["names"])
    k.check("Trạng thái chuyển từ verify sang speed-profile", "status=verify" in state_b[0] and "status=speed-profile" in state_a[0])
    k.check("Profile có chứa mã của app", bool(own), f"{len(own)} dòng")
    k.tradeoff("""
        Lớp gọi theo tên lúc chạy (reflection) mà thiếu luật -keep thì bị xóa hoặc đổi tên, lỗi chỉ lộ ở bản release. Vì vậy phải kiểm thử bản release.

        Baseline Profile chỉ giúp những lần chạy đầu. Dùng lâu thì ART tự ghi profile từ thói quen dùng và biên dịch lúc máy rảnh, nên lợi thế giảm dần.
        Thời gian đo trên máy ảo x86, không thay cho điện thoại. Hãy tin trạng thái biên dịch và số đếm, coi thời gian là tham khảo.""")
