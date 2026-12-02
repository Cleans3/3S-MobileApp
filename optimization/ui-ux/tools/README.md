# Công cụ quay video trước và sau

Quay mỗi chức năng của app thành một video 5 đến 7 giây, cho bản đầu (tag `ui-baseline`) và bản mới (`opt/ui-ux`), ở 8 cỡ màn của emulator, rồi dựng báo cáo `../report/README.md` và trang `../report/compare.html`. Kết quả và cách đọc ở [../report/README.md](../report/README.md).

| File | Làm gì |
|---|---|
| `record_steps.py` | `prepare` (đặt cỡ màn, cài và mở app, tự đăng nhập), `list`, `stats` (lượt đo không quay), `step` (quay một clip và kiểm nó ngay), `restore` (trả emulator về cỡ gốc) |
| `summarize.py` | bảng số đo từng cỡ màn và trung vị qua các cỡ (`--json` cho máy đọc) |
| `report_content.py` | chữ của báo cáo cho từng chức năng: bản đầu, bản mới, mã nguồn chính, thư viện, vì sao, hiệu năng; bảng thuật ngữ |
| `make_report.py` | dựng `../report/README.md` và `../report/compare.html` (`--artifact <file>` ghi thêm bản để đăng lên trang riêng tư) |
| `clip_sheet.html` | tờ ảnh 9 khung của mỗi clip để kiểm bằng mắt: `?src=/report/video/<cỡ>/<bản>/<clip>.mp4,...` |
| `serve_clips.py` | server tĩnh `127.0.0.1:8125` có hỗ trợ tua video, gốc là `optimization/ui-ux` |

## Bản quay

Hai APK kiểu `measure` dựng từ worktree tạm (không phải mã trong repo), mỗi bản đổi đúng những chỗ sau:

1. Comment dòng `window.setFlags(... FLAG_SECURE ...)` trong `MainActivity.kt`; đổi `SecureFlagPolicy.SecureOn` thành `Inherit` (cờ này làm video ra màn đen).
2. `src/measure/res/raw/dev_ca.crt` (chứng chỉ của server dev) và `src/measure/res/xml/network_security_config.xml` tin nó, để emulator gọi được `https://10.0.2.2:8443/`.
3. Chỉ bản đầu: thêm kiểu build `measure` (copy của bản mới) với `applicationIdSuffix = ".base"`.
4. Chỉ bản mới: `private const val ANDROID_17 = 36` trong `EffectTier.kt` để ép tầng Đầy đủ trên emulator Android 16.

Dựng: `gradlew :app:assembleMeasure -Pshelftap.apiBaseUrl=https://10.0.2.2:8443/`. Không cài các APK này lên máy thật của ai và không phát hành chúng.

## Quay một cỡ màn

Cần: emulator đang chạy (tỉ lệ hoạt ảnh 1), server dev và PostgreSQL chạy, mật khẩu của thành viên thử trong `server/.env` (công cụ đọc lúc chạy, không ghi ra đâu).

```
python record_steps.py prepare --serial emulator-5554 --window foldopen --build now --apk <apk>
python record_steps.py stats foldopen now                 # số đo, không quay
python record_steps.py step foldopen now book-open        # một clip; in PASS hoặc FAIL kèm lý do
python record_steps.py restore --serial emulator-5554
python make_report.py
```

`prepare` từ chối đổi cỡ màn trên máy không phải emulator. Mã thoát của `step`: 0 PASS, 1 FAIL, 2 lỗi, 3 bỏ qua (có lý do trong file `.json`).

# Tools to compare the app now with the app as first cloned

The "first clone" is the Android app as it was when the repository was cloned onto this machine (2026-11-22, `af2c9cf`). Its code is the tag `ui-baseline`: `git diff af2c9cf ui-baseline -- android/app/src/main` is empty. Everything below compares that with `HEAD`. The report that uses these tools is `../baseline-compare/README.md`.

| Tool | What it makes | Needs |
|---|---|---|
| `repo_numbers.py <audit dir>` | Markdown tables counted from git (files, lines, hard-coded strings, strings per language, tests) and from the audit tables (Accessibility Test Framework findings, before and now). Nothing typed in by hand | git, Python |
| `baseline_pairs.py <audit dir> <out dir>` | "before \| after" pictures per screen and theme. Before: the 2026-11-23 baseline pictures kept in git history (`audit/A/` at `c4280b8`); after: `run_audit.ps1 -Configs light,dark` on the same emulator size | Pillow |
| `frames_to_anim.py <dir> <prefix> <out>` | An animated WebP and GIF, and a contact sheet with the elapsed time under each frame, from frames named `<prefix>-<ms>-hw.png` (the frames `UiAuditTest` writes for the menu and for opening a book: the test advances the compose clock by hand, so each frame has an exact time) | Pillow |
| `mockup_frames.py <rendered dir> <board> <out dir>` | The same kind of frames for a mockup board: its CSS animations are paused at given times and screenshot by headless Chrome | Chrome, Pillow |
| `record_effects.ps1 -Serial <device> -Label <L> [-Repo <worktree>]` | A real video (`video/<L>/effects.mp4`) of a fixed sequence (scroll, menu, open a book and back, switch screens) at real speed, and the frame statistics of that pass (`gfxinfo.txt`) | device or emulator, Gradle |
| `record_phone.ps1 -Serial <phone> -Apk <apk> -Label <L> -Mode now\|base` | Video thật trên **điện thoại** (`video/phone-<L>/effects.mp4`, `gfxinfo.txt`, `meminfo.txt`) bằng `adb input` và `screenrecord`; cần một APK `measure` dựng từ bản sao tạm đã bỏ dòng `FLAG_SECURE` (xem dưới) | phone, server dev, APK |
| `record_effects.ps1 ... -Window tall\|land\|flipcover\|medium\|expanded` | Như dòng trên của nó nhưng ở một cỡ cửa sổ khác trên emulator | như trên |
| `video_compare.py ../video` | `compare.html`: the two videos side by side with play, pause, speed 0.25 and the frame-statistics table; `gfx-summary.md` | Python; a browser to play it |

## Why the video is made through a test

The app sets `FLAG_SECURE` (a security rule: no screenshots or recordings of loans and history), and that also blacks out `screenrecord`. `UiAuditTest#effectsVideo` clears the flag on the window of its own run only; the product code and every build keep it. A release build cannot be recorded this way without being changed: it needs a server to log in to, and R8 renames the classes the test uses. So both videos are of **debug builds**, after a **warm-up pass** (the first run through the code is the slow one in a debug build), on the same emulator and window size, with the test starting and stopping `screenrecord` for the second pass itself. The statistics are `dumpsys gfxinfo` for that pass only.

## Recording the app as first cloned

```powershell
git worktree add --detach C:\t\base ui-baseline
cd C:\t\base
git checkout c4280b8 -- android/app/build.gradle.kts android/gradle/libs.versions.toml android/app/src/androidTest   # the audit harness, which the tag does not have
copy <this repo>\android\local.properties android\
# add an effectsVideo test to the harness' UiAuditTest as on the current one, written for the five-tab bar (the file used is `baseline-effectsVideo.kt.txt`)
.\record_effects.ps1 -Serial emulator-5556 -Label BASE -Repo C:\t\base
.\record_effects.ps1 -Serial emulator-5556 -Label NOW
python video_compare.py ..\video
```

The baseline's `effectsVideo` is not in the repository (the baseline worktree is outside it): it is the same sequence as `UiAuditTest#effectsVideo` here, with the old screens (list, book, `Loans`, `Reserved`, `Catalog` tabs).

## Recording on a phone with a release-like build

`FLAG_SECURE` also blacks out `screenrecord` on a phone, and `record_effects.ps1` (an instrumented test) cannot run against a `measure` build (R8 renames the classes the test uses). For the phone, `record_phone.ps1` drives the app with `adb input` and needs an APK in which that one line is gone. That APK is made from a **throwaway copy** of the source, never from the repository:

```powershell
git worktree add --detach C:\t\now HEAD                       # a copy of the current code
# in C:\t\now\android\app\src\main\kotlin\shelftap\android\MainActivity.kt comment out the window.setFlags(... FLAG_SECURE ...) line
cd C:\t\now\android; .\gradlew.bat :app:assembleMeasure "-Pshelftap.apiBaseUrl=https://<dev server LAN IP>:8443/"   # the dev TLS certificate must list that IP (server/scripts/dev-tls.sh <ip>) and be a user CA on the phone
.\record_phone.ps1 -Serial <phone> -Apk C:\t\now\android\app\build\outputs\apk\measure\app-measure.apk -Label NOW -Mode now
# then install the normal measure build again on the phone and delete the copy:
git worktree remove --force C:\t\now
```

The app as first cloned needs a signed-in member (it has no guest browsing); sign in on the phone once, and the session stays across `adb install -r`.
