"""Check a signed APK on the isolated WUT17 or WUT9 AVD. No reset, data dump or permission grant."""
from __future__ import annotations

import argparse
from pathlib import Path
import re
import subprocess
import time
from xml.etree import ElementTree as ET


def require(value: bool, message: str) -> None:
    if not value:
        raise RuntimeError(message)


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("apk", type=Path)
    parser.add_argument("--serial", required=True, help="Serial of the disposable WUT17 or WUT9 AVD")
    parser.add_argument("--api", type=int, choices=[28, 37], default=37, help="API 28 on WUT9, or 37 on WUT17")
    parser.add_argument("--check-empty", action="store_true", help="Require the initial no-course state")
    parser.add_argument("--picker", action="store_true", help="Open and cancel the Android image picker")
    args = parser.parse_args()
    require(args.apk.is_file(), "Expected a release APK")
    require(re.fullmatch("emulator-[0-9]+", args.serial) is not None, "Emulators only")

    def adb(*command: str, timeout: int = 25) -> str:
        result = subprocess.run(["adb", "-s", args.serial, *command], check=True, capture_output=True,
                                timeout=timeout, encoding="utf-8", errors="replace")
        return result.stdout.strip()

    name = {28:"WUT9", 37:"WUT17"}[args.api]
    require(name in adb("emu", "avd", "name").splitlines(), "Wrong AVD")
    require(adb("shell", "getprop ro.build.version.sdk") == str(args.api), "Wrong platform")
    require(adb("shell", "getprop ro.hardware") == "ranchu", "Android emulator required")
    require(adb("shell", "getprop sys.boot_completed") == "1", "Boot is incomplete")
    require(adb("shell", "settings get global airplane_mode_on") == "1", "Enable offline mode in "+name)
    status = adb("shell", "dumpsys connectivity")
    require(re.search(r"(?im)^\s*active default network:\s*(none|null)\s*$", status) is not None,
            "No evidence the default network is disconnected. Use Android Settings to turn off radios.")
    result = adb("install", "-r", str(args.apk.resolve()), timeout=120)
    require("Success" in result, "Release APK was not installed")
    require("package:" in adb("shell", "pm path cn.wutmate"), "Missing release package")
    start = time.monotonic()
    result = adb("shell", "am start -W -n cn.wutmate/.MainActivity -a android.intent.action.MAIN "
                          "-c android.intent.category.LAUNCHER")
    require("Status: ok" in result, "Launch request failed")
    expected = {"首页", "课表", "消息", "待办", "我的"}
    if args.check_empty:
        expected.add("还没有课程")
    def wait_for(labels: set[str], deadline: float) -> dict[str, str]:
        while time.monotonic() < deadline:
            raw = adb("exec-out", "uiautomator", "dump", "--compressed", "/dev/tty")
            if "<hierarchy" in raw and "</hierarchy>" in raw:
                xml = ET.fromstring(raw[raw.index("<hierarchy"):raw.index("</hierarchy>") + len("</hierarchy>")])
                bounds = {n.get("text") or n.get("content-desc"): n.get("bounds") for n in xml.iter("node")
                          if n.get("package") == "cn.wutmate"}
                if bounds.keys() >= labels:
                    return bounds
            time.sleep(0.3)
        raise RuntimeError("Release content missing. Inspect the test emulator crash buffer and UI.")

    def tap(bounds: str) -> None:
        left, top, right, bottom = map(int, re.findall(r"-?\d+", bounds))
        require(left < right and top < bottom, "Expected an on-screen label")
        adb("shell", f"input tap {(left + right) // 2} {(top + bottom) // 2}")
        time.sleep(0.5)

    home = wait_for(expected | ({"导消息"} if args.picker else set()), start + 24)
    pid = adb("shell", "pidof cn.wutmate")
    require(pid.isdigit(), "App exited after rendering")
    focus = adb("shell", "dumpsys window | grep mCurrentFocus")
    require("cn.wutmate/" in focus, "Release UI lost focus")
    require(adb("shell", "pidof cn.wutmate") == pid, "Process changed during verification")
    print("PASS signed release install, offline launcher, five native tabs and foreground process")
    if args.check_empty:
        print("PASS empty timetable visible")
    if args.picker:
        tap(home["导消息"])
        editor = wait_for({"图片识别", "文件导入"}, time.monotonic() + 12)
        tap(editor["图片识别"])
        end = time.monotonic() + 12
        while time.monotonic() < end:
            if "documentsui/" in adb("shell", "dumpsys window | grep mCurrentFocus"):
                break
            time.sleep(0.3)
        else:
            raise RuntimeError("System document picker was not opened")
        adb("shell", "input keyevent BACK")
        wait_for({"图片识别", "文件导入"}, time.monotonic() + 12)
        require(adb("shell", "pidof cn.wutmate") == pid, "Release crashed during document picker round trip")
        adb("shell", "input keyevent BACK")
        wait_for(expected, time.monotonic() + 12)
        print("PASS Android document picker and cancel, same foreground process")


if __name__ == "__main__":
    main()
