"""Opt-in WUT17 release check. Stop at the public sign-in form. Never type or submit."""
from __future__ import annotations

import argparse
import re
import time
from xml.etree import ElementTree as ET

from test_device import Device, require, RUNNER


def verify(lab: Device, check_form: bool = False) -> None:
    lab.verify()
    require(lab.api == 37 and lab.shell("settings get global wifi_on") in ("0", "3"), "Offline WUT17 only")
    package = "cn.wutmate"

    def nodes():
        raw = lab.adb("exec-out", "uiautomator", "dump", "--compressed", "/dev/tty")
        if "</hierarchy>" not in raw:
            return []
        tree = ET.fromstring(raw[raw.index("<hierarchy"):raw.index("</hierarchy>") + len("</hierarchy>")])
        return [n for n in tree.iter("node") if n.get("package") == package]

    def click(label):
        require(label in {"我的", "学校账号", "登录学校账号", "继续登录"}, "Unexpected action")
        for _ in range(5):
            for n in nodes():
                if n.get("text") == label:
                    a, b, c, d = map(int, re.findall(r"-?\d+", n.get("bounds")))
                    require(a < c and b < d, "Button unavailable")
                    lab.shell(f"input tap {(a+c)//2} {(b+d)//2}")
                    time.sleep(0.7)
                    return
        raise RuntimeError("Missing app control: "+label)

    require("versionName=1.12.0" in lab.shell("dumpsys package "+package), "Install 1.12.0 first")
    lab.shell("am start -W -n cn.wutmate/cn.wutmate.MainActivity -a android.intent.action.MAIN -c android.intent.category.LAUNCHER")
    click("我的")
    click("学校账号")
    click("登录学校账号")
    lab.verify()
    try:
        lab.shell("cmd connectivity airplane-mode disable")
        for _ in range(35):
            if re.search(r"(?im)^\s*active default network:\s*\d+", lab.shell("dumpsys connectivity")):
                break
            time.sleep(1)
        else:
            raise RuntimeError("No test network")
        if check_form:
            out = lab.shell(f"am instrument -w -r -e isolated yes -e publicForm yes -e class cn.wutmate.SchoolPublicFormTest {RUNNER}", 65)
            require(re.search(r"(?m)^OK \(1 test\)", out) and "INSTRUMENTATION_CODE: -1" in out,
                    "Public pre-fill compatibility unavailable, no credentials provided.")
            print("PASS anonymous official form ready, stopped before filling anything.", flush=True)
        click("继续登录")
        print("PASS consent and navigation. No credential input.", flush=True)
        deadline = time.monotonic()+35
        while time.monotonic()<deadline:
            ui = nodes()
            texts = {n.get("text", "") for n in ui}
            if any(t.startswith(("校方页面暂时", "校方暂未", "该页面超出", "请先启用系统 WebView")) for t in texts):
                raise RuntimeError("WebView unavailable or sign-in page did not load")
            if {"zhlgd.whut.edu.cn", "密码管理器"} <= texts and any(n.get("class") == "android.webkit.WebView" for n in ui):
                if any(n.get("password") == "true" or n.get("class") == "android.widget.EditText" for n in ui):
                    print("PASS school HTTPS public sign-in form visible in the release WebView", flush=True)
                    break
            time.sleep(1)
        else:
            raise RuntimeError("Could not confirm public login fields. No further action taken.")
    finally:
        require("WUT17" in lab.adb("emu", "avd", "name").splitlines(), "Unexpected device")
        require(lab.shell("getprop ro.hardware") == "ranchu", "Lab changed")
        if "cn.wutmate/" in lab.shell("dumpsys window | grep mCurrentFocus"):
            lab.shell("input keyevent BACK")
        lab.shell("cmd connectivity airplane-mode enable")
        for _ in range(25):
            if re.search(r"(?im)^\s*active default network:\s*(none|null)\s*$", lab.shell("dumpsys connectivity")):
                break
            time.sleep(1)
        lab.verify()
        print("WUT17 restored to offline mode", flush=True)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--serial", required=True)
    parser.add_argument("--allow-public-login-page", required=True, action="store_true")
    parser.add_argument("--check-empty-form", action="store_true", help="Also check empty debug WebView before filling")
    args = parser.parse_args()
    verify(Device(args.serial), args.check_empty_form)
