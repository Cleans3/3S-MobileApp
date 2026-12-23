"""Tạo và bật máy ảo "optdemo" (Android 14, 2 GB RAM, 720x1280, có quyền root). Chạy: python3 avd.py"""
import os
import subprocess
import sys
import time
from pathlib import Path

NAME, PORT = "optdemo", 5580
SERIAL = f"emulator-{PORT}"
IMAGE = "system-images/android-34/google_apis/x86_64/"
EXE = ".exe" if os.name == "nt" else ""


def sdk() -> Path:
    default = {"nt": "~/AppData/Local/Android/Sdk"}.get(os.name, "~/Android/Sdk")
    return Path(os.environ.get("ANDROID_HOME") or os.path.expanduser(default))


def adb(*args: str) -> str:
    return subprocess.run([str(sdk() / f"platform-tools/adb{EXE}"), "-s", SERIAL, *args],
                          capture_output=True, text=True, encoding="utf-8").stdout


def create() -> None:
    if not (sdk() / IMAGE).is_dir():
        sys.exit(f'Thiếu ảnh hệ thống. Cài bằng: sdkmanager "{IMAGE.strip("/").replace("/", ";")}"')
    home = Path(os.environ.get("ANDROID_AVD_HOME") or os.path.expanduser("~/.android/avd"))
    avd = home / f"{NAME}.avd"
    if avd.is_dir():
        return
    avd.mkdir(parents=True)
    (home / f"{NAME}.ini").write_text(f"avd.ini.encoding=UTF-8\npath={avd}\ntarget=android-34\n", encoding="utf-8")
    (avd / "config.ini").write_text(f"""AvdId={NAME}
PlayStore.enabled=false
abi.type=x86_64
avd.ini.encoding=UTF-8
avd.ini.displayname={NAME}
disk.dataPartition.size=2147483648
hw.battery=yes
hw.cpu.arch=x86_64
hw.cpu.ncore=4
hw.keyboard=no
hw.lcd.density=320
hw.lcd.height=1280
hw.lcd.width=720
hw.ramSize=2048
image.sysdir.1={IMAGE}
tag.id=google_apis
vm.heapSize=256
""", encoding="utf-8")


def boot(window: bool = False) -> None:
    if adb("shell", "getprop", "sys.boot_completed").strip() != "1":
        cmd = [str(sdk() / f"emulator/emulator{EXE}"), "-avd", NAME, "-port", str(PORT), "-no-audio",
               "-no-boot-anim", "-no-snapshot", "-gpu", "swiftshader_indirect"]
        subprocess.Popen(cmd if window else cmd + ["-no-window"], stdin=subprocess.DEVNULL,
                         stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL, start_new_session=True)
        deadline = time.time() + 240
        while adb("shell", "getprop", "sys.boot_completed").strip() != "1":
            if time.time() > deadline:
                sys.exit("Máy ảo không khởi động xong sau 240 giây")
            time.sleep(2)
    adb("root")
    adb("wait-for-device")
    adb("logcat", "-G", "4M")


if __name__ == "__main__":
    create()
    boot(window="--window" in sys.argv)
    print(SERIAL, adb("shell", "getprop", "ro.build.fingerprint").strip())
