"""Phần dùng chung của các demo: in từng mục, gắn nhãn bằng chứng, gọi adb, Docker, psql."""
import contextlib, difflib, os, platform, queue, re, shlex, signal
import subprocess, sys, textwrap, threading, time
from pathlib import Path

ROOT = Path(__file__).resolve().parent
WINDOWS = os.name == "nt"
WIDTH = 100
PG = "optdemo-pg"
PG_IMAGE = "postgres:17-alpine"
AVD = "optdemo"
SERIAL = os.environ.get("OPTDEMO_SERIAL", "emulator-5580")
PACKAGE = "optdemo.app"        # Android bắt buộc tên gói có dấu chấm; mã Kotlin nằm trong package optdemo


class LabError(Exception):
    """Lỗi có lời giải thích cho người chạy, không cần in stack trace."""


# ---------- chạy lệnh ngoài ----------

def sh(argv, timeout=60, stdin=None, cwd=None, env=None):
    """Chạy một lệnh, trả về stdout. Lệnh lỗi thì dừng demo và in nguyên văn thông báo lỗi."""
    argv = [str(a) for a in argv]
    try:
        r = subprocess.run(argv, input=stdin, capture_output=True, timeout=timeout, cwd=cwd, env=env,
                           text=True, encoding="utf-8", errors="replace",
                           **({} if stdin is not None else {"stdin": subprocess.DEVNULL}))
    except FileNotFoundError:
        raise LabError(f"Không tìm thấy lệnh: {argv[0]}")
    except subprocess.TimeoutExpired:
        raise LabError(f"Lệnh chạy quá {timeout} s: {shlex.join(argv)}")
    if r.returncode:
        raise LabError(f"Lệnh thoát với mã {r.returncode}: {shlex.join(argv)}\n{r.stdout}{r.stderr}".rstrip())
    return r.stdout


def machine():
    """Tên CPU và hệ điều hành. Không ghi tên máy hay tên người dùng vào bằng chứng."""
    cpu = platform.processor()
    with contextlib.suppress(OSError):
        cpu = re.search(r"model name\s*:\s*(.+)", Path("/proc/cpuinfo").read_text())[1]
    return f"{cpu} · {platform.system()} {platform.release()} · Python {platform.python_version()}"


# ---------- cắt mã nguồn đang chạy ----------

def region(path, name):
    """Trả về (số dòng đầu, các dòng) nằm giữa chú thích region:<name> và endregion:<name>."""
    lines = (ROOT / path).read_text(encoding="utf-8").splitlines()

    def find(word):
        hits = [i for i, l in enumerate(lines) if re.fullmatch(rf"\s*(//|#|--)\s*{word}:{re.escape(name)}\s*", l)]
        if len(hits) != 1:
            raise LabError(f"{path}: cần đúng một dòng chú thích '{word}:{name}', tìm thấy {len(hits)}")
        return hits[0]

    start, end = find("region"), find("endregion")
    body = textwrap.dedent("\n".join(lines[start + 1:end])).splitlines()
    if not body:
        raise LabError(f"{path}: vùng '{name}' rỗng hoặc bị đảo thứ tự")
    return start + 2, body


# ---------- Android ----------

def sdk_dir():
    home = Path.home()
    for d in (os.environ.get("ANDROID_HOME"), os.environ.get("ANDROID_SDK_ROOT"), home / "Android/Sdk",
              Path(os.environ.get("LOCALAPPDATA", home)) / "Android/Sdk", home / "Library/Android/sdk"):
        if d and (Path(d) / "platform-tools").is_dir():
            return Path(d)
    raise LabError("Không tìm thấy Android SDK. Cài Android Studio hoặc đặt biến ANDROID_HOME.")


def sdk_tool(relative):
    """Đường dẫn công cụ trong SDK, thử thêm đuôi .exe và .bat trên Windows."""
    for suffix in (".exe", ".bat") if WINDOWS else ("",):
        p = sdk_dir() / (relative + suffix)
        if p.exists():
            return p
    raise LabError(f"SDK thiếu {relative}")


def adb(*args, timeout=120):
    return sh([sdk_tool("platform-tools/adb"), "-s", SERIAL, *args], timeout)


def device_online():
    try:
        return adb("shell", "getprop", "sys.boot_completed", timeout=15).strip() == "1"
    except LabError:
        return False


_lock_depth = 0


@contextlib.contextmanager
def device_lock():
    """Mỗi lúc chỉ một demo dùng máy ảo. Gọi lồng nhau được. Windows không khóa."""
    global _lock_depth
    if WINDOWS or _lock_depth:
        _lock_depth += 1
        try:
            yield
        finally:
            _lock_depth -= 1
        return
    import fcntl
    with open("/tmp/optdemo-emu.lock", "a") as f:      # đường dẫn cố định, TMPDIR của mỗi cửa sổ có thể khác nhau
        try:
            fcntl.flock(f, fcntl.LOCK_EX | fcntl.LOCK_NB)
        except BlockingIOError:
            print("(đang chờ demo khác dùng xong máy ảo)", file=sys.stderr)
            fcntl.flock(f, fcntl.LOCK_EX)
        _lock_depth = 1
        try:
            yield
        finally:
            _lock_depth = 0


def gradle(*args, timeout=1500):
    d = ROOT / "android"
    return sh([d / ("gradlew.bat" if WINDOWS else "gradlew"), "-q", *args], timeout, cwd=d,
              env={**os.environ, "ANDROID_HOME": str(sdk_dir())})


def apk(build="release"):
    """Đường dẫn APK. Build lại khi chưa có hoặc khi mã nguồn mới hơn."""
    d = ROOT / "android"
    if not d.is_dir():
        raise LabError("Chưa có project optimization/demo/android")
    out = d / f"app/build/outputs/apk/{build}/app-{build}.apk"
    sources = [p for p in (d / "app/src").rglob("*") if p.is_file()]
    sources += [*d.glob("*.kts"), *d.glob("app/*.kts"), *d.glob("app/*.pro"), *d.glob("gradle/*.toml")]
    if not out.exists() or max(p.stat().st_mtime for p in sources) > out.stat().st_mtime:
        print(f"(đang build APK {build})", file=sys.stderr)
        gradle(f":app:assemble{build[0].upper()}{build[1:]}")
        out.touch()     # Gradle giữ nguyên APK nếu nội dung không đổi
    return out


def package(build="release"):
    """Bản noR8 có tên gói riêng nên cài được song song với bản release."""
    return PACKAGE + (".nor8" if build == "noR8" else "")


def install(build="release"):
    """Cài APK nếu bản trên máy ảo khác bản vừa build (so SHA-256 của hai tệp)."""
    import hashlib
    path = apk(build)
    try:
        base = next(l[8:] for l in adb("shell", "pm", "path", package(build)).split() if l.endswith("base.apk"))
        same = adb("shell", "sha256sum", base).split()[0] == hashlib.sha256(path.read_bytes()).hexdigest()
    except (LabError, StopIteration):
        same = False
    if not same:
        adb("install", "-r", "-d", path, timeout=300)


def boot(window=False):
    """Tạo và bật máy ảo "optdemo" bằng android/avd.py. Dùng thiết bị khác qua OPTDEMO_SERIAL thì bỏ qua."""
    if SERIAL != "emulator-5580":
        return
    argv = [sys.executable, str(ROOT / "android/avd.py")] + (["--window"] if window else [])
    if subprocess.run(argv).returncode:
        raise LabError("Không bật được máy ảo, xem thông báo ở trên")


# ---------- PostgreSQL trong Docker ----------

class Session:
    """Một phiên psql thật, giữ mở qua ống dẫn stdin/stdout, tức là một kết nối riêng tới PostgreSQL."""

    def __init__(self, name):
        self.name = name
        self.proc = subprocess.Popen(
            ["docker", "exec", "-i", PG, "psql", "-U", "postgres", "-X", "-q", "-A", "-t", "-F", " | "],
            stdin=subprocess.PIPE, stdout=subprocess.PIPE, stderr=subprocess.STDOUT,
            text=True, encoding="utf-8", bufsize=1)
        self.lines = queue.Queue()
        threading.Thread(target=self._pump, daemon=True).start()
        self.count = 0
        self.pid = int(self.query("SELECT pg_backend_pid()")[0])

    def _pump(self):
        for line in self.proc.stdout:
            self.lines.put(line.rstrip("\r\n"))
        self.lines.put(None)

    def query(self, sql, *params, timeout=60):
        """Gửi một câu SQL ($1, $2 là tham số), chờ chạy xong, trả về các dòng kết quả."""
        self.count += 1
        mark = f"--xong-{self.count}--"
        bind = " \\bind " + " ".join("'" + str(p).replace("\\", "\\\\").replace("'", "\\'") + "'" for p in params) \
            if params else ""
        self.proc.stdin.write(f"{sql}{bind} \\g\n\\echo {mark}\n")
        self.proc.stdin.flush()
        out = []
        while True:
            try:
                line = self.lines.get(timeout=timeout)
            except queue.Empty:
                raise LabError(f"Phiên {self.name}: quá {timeout} s chưa xong: {sql}")
            if line is None:
                raise LabError(f"Phiên {self.name}: psql đã thoát. {' '.join(out)}")
            if line == mark:
                break
            out.append(line)
        if any(l.startswith("ERROR:") for l in out):
            raise LabError(f"Phiên {self.name}: {sql}\n" + "\n".join(out))
        return out

    def close(self):
        self.proc.kill()
        self.proc.wait()


@contextlib.contextmanager
def postgres():
    """Dựng container optdemo-pg không có mạng, luôn xóa khi xong, kể cả khi bấm Ctrl+C."""
    def remove():
        subprocess.run(["docker", "rm", "-f", "-v", PG], capture_output=True, stdin=subprocess.DEVNULL)

    sessions = []

    def session(name):
        sessions.append(Session(name))
        return sessions[-1]

    remove()
    try:
        # Không mở cổng và không có mạng, nên cho vào không cần mật khẩu.
        sh(["docker", "run", "-d", "--rm", "--name", PG, "--network", "none",
            "-e", "POSTGRES_HOST_AUTH_METHOD=trust", PG_IMAGE], timeout=600)
        end = time.monotonic() + 60
        while True:     # server tạm lúc khởi tạo không nghe TCP, nên hỏi qua 127.0.0.1 để chờ server thật
            try:
                sh(["docker", "exec", PG, "pg_isready", "-q", "-h", "127.0.0.1", "-U", "postgres"])
                break
            except LabError:
                if time.monotonic() > end:
                    raise
                time.sleep(0.2)
        yield session
    finally:
        old = signal.signal(signal.SIGINT, signal.SIG_IGN)     # Ctrl+C lần hai không được cắt ngang việc dọn dẹp
        try:
            for s in sessions:
                s.close()
            remove()
        finally:
            signal.signal(signal.SIGINT, old)


# ---------- Kit: thứ mỗi demo nhận được ----------

class Kit:
    SECTIONS = {1: "BÀI TOÁN", 2: "MÃ ĐÃ ĐỔI", 3: "BẰNG CHỨNG", 4: "BÊN TRONG", 5: "KIỂM TRA",
                6: "ĐÁNH ĐỔI VÀ GIỚI HẠN"}

    def __init__(self, step=False, short=False, color=False):
        self.step, self.short, self.color = step, short, color
        self.out, self.tags, self.checks = [], {}, []
        self.section = 0
        self.groups = []        # --short: bằng chứng chờ tới internals() mới in, để chỉ in dòng được dẫn
        self.extra_tags = set() # nhãn nằm trong nhóm phụ
        self.skipped = 0
        self.launch = []        # đầu ra của "am start -W" ở lần chạy app gần nhất

    def print(self, text="", style=""):
        if self.groups:         # --short: dòng ghi chú đi theo nhóm đứng trước nó
            self.groups[-1]["notes"].append((text, style))
            return
        for line in str(text).split("\n"):
            self.out.append(line)
            print(f"\033[{style}m{line}\033[0m" if self.color and style else line, flush=True)

    def _wrap(self, text, indent="", first=None):
        """Dòng trống tách đoạn, xuống dòng đơn trong mã nguồn được nối lại thành một đoạn."""
        for i, para in enumerate(re.split(r"\n\s*\n", text.strip())):
            if i:
                self.print()
            self.print(textwrap.fill(" ".join(para.split()), WIDTH, initial_indent=first if first and not i else indent,
                                     subsequent_indent=indent, break_on_hyphens=False, break_long_words=False))

    def _pause(self):
        if self.step:
            with contextlib.suppress(EOFError):
                input("\n[Enter để xem tiếp] ")

    def _enter(self, n):
        if self.section == n:
            return
        if self.section:
            self._pause()
        self.section = n
        self.print()
        self.print(f"{n}. {self.SECTIONS[n]}", "1;36")
        self.print("-" * WIDTH, "36")

    def problem(self, text):
        self._enter(1)
        self._wrap(text)

    def code(self, before, after, note=""):
        self._enter(2)
        cut = {}
        for label, (path, name) in (("TRƯỚC", before), ("SAU", after)):
            line, body = cut[label] = region(path, name)
            if self.short:
                self.print(f"{label}  {path}:{line}", "1")
            else:
                self.print(f"{label}  {path}:{line}", "1")
                for i, text in enumerate(body, line):
                    self.print(f"{i:5} | {text}")
                self.print()
        self.print("KHÁC NHAU (dấu - là dòng bỏ đi, dấu + là dòng thêm vào)", "1")
        for l in list(difflib.unified_diff(cut["TRƯỚC"][1], cut["SAU"][1], lineterm="", n=2))[2:]:
            self.print("  " + l, {"-": "31", "+": "32", "@": "36"}.get(l[0], ""))
        if note and not self.short:
            self.print()
            self._wrap(note)

    def evidence(self, title, before_lines, after_lines, cmd="", extra=False):
        """extra=True: nhóm phụ, --short không in. Dòng bắt đầu bằng "--- " là tiêu đề con của các dòng sau nó."""
        sides = []
        for label, letter, lines in (("TRƯỚC", "T", before_lines), ("SAU", "S", after_lines)):
            tagged = []
            for part in (p for l in lines for p in str(l).rstrip().split("\n")):
                tag = f"{letter}{sum(t[0] == letter for t in self.tags) + 1}"
                self.tags[tag] = part
                tagged.append((tag, part))
            sides.append((label, tagged))
            if extra:
                self.extra_tags.update(t for t, _ in tagged)
        group = {"title": title, "cmd": cmd, "sides": sides, "extra": extra, "notes": []}
        if self.short:
            self.groups.append(group)
        else:
            self._show_evidence(group)

    def _show_evidence(self, group, cited=None):
        """cited là tập nhãn cần in, None là in hết."""
        if self.section == 3:
            self._pause()
        self._enter(3)
        self.print()
        self.print(group["title"], "1")
        if group["cmd"]:
            self.print(f"$ {group['cmd']}", "2")
        for label, tagged in group["sides"]:
            shown, heading = [], None
            for tag, part in tagged:
                if cited is None or tag in cited:
                    shown += [heading] * bool(heading) + [(tag, part)]
                    heading = None
                elif part.startswith("--- "):
                    heading = (tag, part)
            if not shown:
                continue
            self.print(f"  {label}:" + (f"  (in {len(shown)} trong {len(tagged)} dòng)" if len(shown) < len(tagged) else ""), "1")
            for tag, part in shown:
                self.print(f"  {'[' + tag + ']':>6} {part}", "31" if tag[0] == "T" else "32")

    def flush(self, cited=()):
        """--short: in các nhóm chính đang chờ, chỉ gồm dòng được dẫn (không dòng nào được dẫn thì in cả nhóm)."""
        groups, self.groups = self.groups, []
        for g in groups:
            if g["extra"]:
                self.skipped += 1
                continue
            if "rows" in g:
                self._show_table(g["rows"])
            else:
                mine = {t for _, tagged in g["sides"] for t, _ in tagged} & set(cited)
                self._show_evidence(g, mine or None)
            for note in g["notes"]:
                self.print(*note)

    def tag(self, text, side="", nth=-1):
        """Nhãn của dòng bằng chứng có chứa text, mặc định là dòng gần nhất, nth=0 là dòng đầu tiên.
        side là "T" (trước) hoặc "S" (sau)."""
        hits = [t for t, line in self.tags.items() if text in line and t.startswith(side)]
        try:
            return hits[nth]
        except IndexError:
            raise LabError(f"Tìm {text!r} trong bằng chứng chỉ thấy {len(hits)} dòng")

    def table(self, rows, headers, extra=False):
        rows = [[str(c) for c in r] for r in (headers, *rows)]
        if self.short:
            self.groups.append({"rows": rows, "extra": extra, "notes": []})
        else:
            self._show_table(rows)

    def _show_table(self, rows):
        width = [max(len(r[i]) for r in rows) for i in range(len(rows[0]))]
        self.print()
        for n, r in enumerate(rows):
            self.print("  " + "  ".join(c.ljust(w) if i == 0 else c.rjust(w)
                                         for i, (c, w) in enumerate(zip(r, width))).rstrip())
            if n == 0:
                self.print("  " + "  ".join("-" * w for w in width))

    def internals(self, claims):
        """--short bỏ những bước có dẫn nhãn nằm trong nhóm phụ, số thứ tự giữ như bản đầy đủ."""
        steps = []
        for n, (claim, ref) in enumerate(claims, 1):
            names = [r for part in ([ref] if isinstance(ref, str) else ref) for r in re.split(r"[,\s]+", part) if r]
            bad = [r for r in names if r not in self.tags and not r.startswith("https://")]
            if bad or not names:
                raise LabError(f"Bước {n} của phần BÊN TRONG dẫn nguồn không tồn tại: {bad or 'trống'}")
            if not (self.short and self.extra_tags & set(names)):
                steps.append((n, claim, names))
        self.flush({r for _, _, names in steps for r in names})
        self._enter(4)
        for n, claim, names in steps:
            self._wrap(claim, "   ", f"{n}. ")
            self.print("   <- " + " ".join(r if r.startswith("https://") else f"[{r}]" for r in names), "33")

    def check(self, name, ok, detail=""):
        """--short chỉ in kiểm tra bị hỏng, số lượng đạt nằm ở dòng KẾT QUẢ cuối cùng."""
        self.checks.append(bool(ok))
        if self.short and ok:
            return
        self.flush()
        self._enter(5)
        self.print(f"{'ĐẠT ' if ok else 'HỎNG'}  {name}" + (f"  ({detail})" if detail else ""), "32" if ok else "1;31")

    def tradeoff(self, text):
        self.flush()
        self._enter(6)
        self._wrap(re.split(r"\n\s*\n", text.strip())[0] if self.short else text)

    def sh(self, argv, timeout=60):
        return sh(argv, timeout)

    def adb(self, *args):
        return adb(*args)

    def android(self, demo_id, variant, extras={}, timeout=120):
        """Mở app ở đúng demo và biến thể, trả về các dòng log OPTDEMO đứng trước dòng DONE."""
        return self.launch_app(demo_id, variant, extras, timeout)

    def launch_app(self, demo_id, variant, extras={}, timeout=120, build="release"):
        """Như android() nhưng chọn được bản build: "release" hoặc "noR8"."""
        with device_lock():
            if not device_online():
                raise LabError(f"Máy ảo {SERIAL} chưa chạy. Chạy: python3 lab.py setup")
            install(build)  # hỏi lại mỗi lần: demo ở cây mã khác có thể vừa cài đè bản của nó
            adb("logcat", "-c")
            log = subprocess.Popen([str(sdk_tool("platform-tools/adb")), "-s", SERIAL, "logcat", "-v", "tag",
                                    "-s", "OPTDEMO:I", "AndroidRuntime:E"], stdin=subprocess.DEVNULL,
                                   stdout=subprocess.PIPE, text=True, encoding="utf-8", errors="replace")
            lines = queue.Queue()

            def pump():
                for l in log.stdout:
                    lines.put(l.rstrip("\r\n"))

            threading.Thread(target=pump, daemon=True).start()
            try:
                args = ["am", "start", "-W", "-S", "-n", f"{package(build)}/optdemo.MainActivity",
                        "--es", "demo", demo_id, "--es", "variant", variant]
                for key, value in extras.items():
                    args += ["--es", key, str(value)]
                self.launch = adb("shell", shlex.join(args), timeout=timeout).splitlines()
                if any(l.startswith("Error") for l in self.launch):
                    raise LabError("\n".join(self.launch))
                return self._collect(lines, f"{demo_id}/{variant}", time.monotonic() + timeout)
            finally:
                log.kill()
                log.wait()

    @staticmethod
    def _collect(lines, what, end):
        got, crash = [], []
        while True:
            # App chết thì chỉ chờ thêm 1 s để lấy nốt stack trace.
            try:
                l = lines.get(timeout=1 if crash else max(0.01, end - time.monotonic()))
            except queue.Empty:
                raise LabError(f"App bị dừng khi chạy {what}:\n" + "\n".join(crash) if crash else
                               f"{what}: hết giờ mà chưa thấy DONE. Đã nhận {len(got)} dòng:\n" + "\n".join(got[-20:]))
            tag, _, text = l.partition(": ")
            if tag.startswith("E/AndroidRuntime"):
                if crash or f"Process: {PACKAGE}" in text:
                    crash.append(text)
            elif tag.startswith("I/OPTDEMO"):
                if text == "DONE":
                    return got
                if text.startswith("FAIL"):
                    raise LabError(f"{what}: {text}\n" + "\n".join(got[-20:]))
                got.append(text)
