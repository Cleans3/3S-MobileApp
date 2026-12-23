"""Phòng thí nghiệm tối ưu Android: mỗi demo in mã đã đổi, bằng chứng trước/sau và cơ chế bên trong.

    python3 lab.py list                 các demo hiện có
    python3 lab.py doctor               kiểm tra máy đã đủ công cụ chưa
    python3 lab.py setup [--window]     tạo và khởi động máy ảo, build app, tải ảnh Docker
    python3 lab.py d1 [--step] [--save] [--short]
    python3 lab.py all

    --step   dừng chờ Enter giữa các mục (khi thuyết trình)
    --save   ghi bản đầy đủ vào evidence/<id>.txt (bỏ qua --short)
    --short  bản trình bày 2-3 phút: chỗ mã khác nhau, bằng chứng chính, các bước chính
"""
import argparse, datetime, importlib, os, re, signal, sqlite3, subprocess, sys, traceback

sys.dont_write_bytecode = True
import labkit
from labkit import LabError, sh


def demos():
    return {p.stem: importlib.import_module(f"demos.{p.stem}") for p in sorted((labkit.ROOT / "demos").glob("[a-e][0-9].py"))}


def java_version():
    java = os.path.join(os.environ["JAVA_HOME"], "bin", "java") if os.environ.get("JAVA_HOME") else "java"
    try:
        r = subprocess.run([java, "-version"], capture_output=True, text=True)
    except FileNotFoundError:
        raise LabError("Không tìm thấy java. Cài JDK 21 hoặc đặt JAVA_HOME")
    first = (r.stderr or r.stdout).splitlines()[0]
    if not re.search(r'"21[."]', first):
        raise LabError(f"Cần JDK 21, đang có: {first}")
    return first


def fts4():
    db = sqlite3.connect(":memory:")
    try:
        db.execute("CREATE VIRTUAL TABLE t USING fts4(x, tokenize=unicode61)")
        db.execute("CREATE VIRTUAL TABLE v USING fts4aux(t)")
    except sqlite3.OperationalError as e:
        raise LabError(f"SQLite của Python này không có FTS4: {e}")
    return f"SQLite {sqlite3.sqlite_version}, có FTS4"


def docker():
    return "Docker " + sh(["docker", "info", "--format", "{{.ServerVersion}}"], 20).strip()


def image():
    if not sh(["docker", "images", "-q", labkit.PG_IMAGE], 20).strip():
        raise LabError(f"Chưa có ảnh {labkit.PG_IMAGE}, chạy: python3 lab.py setup")
    return labkit.PG_IMAGE


def avd():
    if labkit.AVD not in sh([labkit.sdk_tool("emulator/emulator"), "-list-avds"]).split():
        raise LabError(f"Chưa có máy ảo {labkit.AVD}, chạy: python3 lab.py setup")
    return labkit.AVD


def device():
    if not labkit.device_online():
        raise LabError(f"{labkit.SERIAL} chưa chạy, chạy: python3 lab.py setup")
    return labkit.SERIAL


DOCKER = [("Docker", docker), ("Ảnh PostgreSQL", image)]
ANDROID = [("Android SDK", lambda: labkit.sdk_dir() and "có"), ("JDK 21", java_version), ("Máy ảo (AVD)", avd),
           ("Máy ảo đang chạy", device)]


def python():
    if sys.version_info < (3, 10):
        raise LabError(f"Cần Python 3.10 trở lên, đang có {sys.version.split()[0]}")
    return sys.version.split()[0]


def doctor():
    ok = True
    for name, probe in [("Python", python), ("SQLite", fts4), *DOCKER, *ANDROID]:
        try:
            print(f"ĐẠT   {name}: {probe()}")
        except LabError as e:
            ok = False
            print(f"THIẾU {name}: {e}")
    print("D3 chỉ cần Python. D1, E3 cần thêm Docker. Các demo còn lại cần phần Android.")
    return 0 if ok else 1


def setup(window):
    java_version()
    docker()
    if not sh(["docker", "images", "-q", labkit.PG_IMAGE], 20).strip():
        subprocess.run(["docker", "pull", labkit.PG_IMAGE], check=True)
    labkit.boot(window)
    with labkit.device_lock():
        labkit.install()
    return doctor()


def ready(demo):
    """Báo sớm nếu thiếu Docker hoặc máy ảo, thay vì hỏng giữa chừng."""
    for need in demo.NEEDS:
        for name, probe in {"docker": DOCKER, "android": ANDROID}[need]:
            probe()


def run(id, demo, args):
    k = labkit.Kit(args.step, args.short and not args.save, sys.stdout.isatty() and not args.save and "NO_COLOR" not in os.environ)
    k.print("=" * labkit.WIDTH, "1")
    k.print(f"{demo.ID.upper()}. {demo.TITLE}   (slide {demo.SLIDES})", "1")
    k.print("=" * labkit.WIDTH, "1")
    k.print(f"Lệnh: python3 lab.py {id}   Lúc: {datetime.datetime.now():%Y-%m-%d %H:%M:%S}")
    k.print(f"Máy: {labkit.machine()}")
    saved = labkit.ROOT / "evidence" / f"{id}.txt"
    try:
        ready(demo)
        demo.run(k)
    except Exception as e:
        k.flush()
        k.print()
        k.print(f"DEMO DỪNG: {e if isinstance(e, LabError) else traceback.format_exc()}", "1;31")
        if saved.exists():
            k.print(f"Bản ghi một lần chạy thật trước đây: evidence/{id}.txt")
        return False
    k.flush()
    k.print()
    if k.skipped:
        k.print(f"Bản rút gọn: đã lược {k.skipped} nhóm bằng chứng phụ. Bản đầy đủ: python3 lab.py {id}, "
                f"hoặc đọc evidence/{id}.txt")
    ok = bool(k.checks) and all(k.checks)
    k.print(f"KẾT QUẢ {demo.ID.upper()}: {sum(k.checks)}/{len(k.checks)} kiểm tra đạt", "1;32" if ok else "1;31")
    if args.save and ok:
        saved.parent.mkdir(exist_ok=True)
        saved.write_text("\n".join(k.out) + "\n", encoding="utf-8", newline="\n")
        print(f"Đã ghi evidence/{id}.txt")
    elif args.save:
        print("Có kiểm tra không đạt nên không ghi đè bản ghi cũ.")
    return ok


def main():
    for stream in (sys.stdout, sys.stderr):
        stream.reconfigure(encoding="utf-8", errors="replace")
    if labkit.WINDOWS:
        os.system("")       # bật mã màu ANSI trên cửa sổ lệnh Windows

    def stop(*_):
        raise KeyboardInterrupt
    signal.signal(signal.SIGTERM, stop)     # bị tắt từ ngoài cũng dọn dẹp như khi bấm Ctrl+C
    if hasattr(signal, "SIGHUP"):
        signal.signal(signal.SIGHUP, stop)

    p = argparse.ArgumentParser(usage=__doc__, add_help=False)
    p.add_argument("command", type=str.lower)
    for flag in ("--step", "--save", "--short", "--window"):
        p.add_argument(flag, action="store_true")
    args = p.parse_args()
    try:
        if args.command == "doctor":
            return doctor()
        if args.command == "setup":
            return setup(args.window)
        found = demos()
        if args.command == "list":
            for id, d in found.items():
                print(f"{id}  slide {d.SLIDES:<8} {d.TITLE}" + (f"   cần: {', '.join(d.NEEDS)}" if d.NEEDS else ""))
            return 0
        if args.command != "all" and args.command not in found:
            p.error(f"không có demo {args.command}, đang có: {' '.join(found)}")
        chosen = found if args.command == "all" else {args.command: found[args.command]}
        results = {id: run(id, d, args) for id, d in chosen.items()}
        if len(results) > 1:
            print("\n" + "\n".join(f"{'ĐẠT ' if ok else 'HỎNG'}  {id}" for id, ok in results.items()))
        return 0 if all(results.values()) else 1
    except LabError as e:
        print(f"LỖI: {e}", file=sys.stderr)
        return 1
    except KeyboardInterrupt:
        print("\nĐã dừng và dọn dẹp.", file=sys.stderr)
        return 130


if __name__ == "__main__":
    sys.exit(main())
