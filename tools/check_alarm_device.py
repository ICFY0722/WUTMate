"""Run one real scheduling scenario on the disposable, empty WUT17 emulator.

Run test_device.py first. This deliberately changes permissions and reminder
settings of the isolated Debug app. The 'reboot' case restarts the *emulator*.
Do not use on an AVD with real data. No file or device log is exported.
"""
from __future__ import annotations

import argparse
import re
import subprocess
import time

from test_device import APKS, PKG, RUNNER, Device, require


def stamp(message: str) -> None:
    print(time.strftime("%H:%M:%S"), message, flush=True)


def stage(device: Device, name: str, seconds: int = 50) -> str:
    device.verify()
    out = device.shell("am instrument -w -r -e isolated yes -e class cn.wutmate.AlarmSoakTest "
                       f"-e stage {name} -e seconds {seconds} {RUNNER}", 85)
    require("OK (1 test)" in out and "INSTRUMENTATION_CODE: -1" in out, "Failed "+name)
    for line in out.splitlines():
        if re.match(r"INSTRUMENTATION_STATUS: (armed|delivery)=", line):
            stamp(line)
    return out


def scheduled(device: Device) -> bool:
    output = device.shell("dumpsys alarm")
    return bool(re.search(r"RTC_WAKEUP #\d+: Alarm\{[^\r\n]*cn\.wutmate\.debug\}\s+"
                          r"tag=\*walarm\*:cn\.wutmate\.ALARM", output))


def posted(device: Device, ident: int) -> bool:
    output = device.shell("dumpsys notification")
    return any(PKG in line and "NotificationRecord(" in line and
               (f"id={ident} " in line or f"|{ident}|" in line) for line in output.splitlines())


def reboot(device: Device) -> None:
    device.verify()
    command = "cat /proc/sys/kernel/random/boot_id"
    old = device.shell(command)
    require(len(old) == 36, "Cannot identify test boot")
    started = time.monotonic()
    device.adb("reboot")
    while time.monotonic()-started < 160:
        time.sleep(1.5)
        try:
            if device.shell("getprop sys.boot_completed", 5) == "1" and device.shell(command) != old:
                break
        except (subprocess.CalledProcessError, subprocess.TimeoutExpired):
            continue
    else:
        raise RuntimeError("The lab AVD did not finish rebooting")
    device.verify()
    stamp(f"Boot ID changed after {time.monotonic()-started:.1f} seconds")
    device.shell("input keyevent KEYCODE_WAKEUP; wm dismiss-keyguard")


def run(device: Device, case: str) -> None:
    device.verify()
    require("package:" in device.shell("pm path "+PKG+".test"), "Install debug instrumentation first")
    seconds = {"cold": 25, "reboot": 100, "upgrade": 55}.get(case, 60)
    armed = False
    try:
        if case in ("denied", "fallback"):
            if case == "denied":
                device.shell("pm revoke "+PKG+" android.permission.POST_NOTIFICATIONS")
            else:
                device.shell("appops set "+PKG+" SCHEDULE_EXACT_ALARM deny")
            stage(device, case)
            armed = True
            require(scheduled(device), "No alarm scheduled for "+case)
        else:
            result = stage(device, "arm", seconds)
            armed = True
            match = re.search(r"armed=due=(\d+) now=(\d+) id=(-?\d+)", result)
            require(bool(match), "Missing schedule status")
            due, _, ident = map(int, match.groups())
            require(scheduled(device), "Android did not retain the alarm")
            device.shell("input keyevent KEYCODE_HOME")
            if case == "reboot":
                reboot(device)
            elif case == "upgrade":
                device.verify()
                require("Success" in device.adb("install", "-r", "-t",
                                               str(APKS/"debug/app-debug.apk"), timeout=90), "Reinstall failed")
            for _ in range(14):
                if scheduled(device):
                    break
                time.sleep(.7)
            require(scheduled(device), "Alarm missing after "+case)
            # Package replacement and boot start receivers asynchronously. Android
            # may ignore am kill while a receiver is still executing. Wait for the
            # package to go idle, then verify two separate process-free readings.
            until = time.monotonic()+12
            while True:
                device.shell("am kill "+PKG)
                time.sleep(.7)
                if not device.shell("pidof "+PKG+" || true"):
                    time.sleep(.6)
                    if not device.shell("pidof "+PKG+" || true"):
                        break
                require(time.monotonic()<until, "App did not reach a stopped state")
            now = int(device.shell("date +%s"))*1000
            require(now<due, "Application was not stopped before the alarm deadline")
            require(scheduled(device), "No alarm retained with the application stopped")
            require(not posted(device, ident), "Unexpected old notification")
            stamp(f"Alarm visible in Android, app stopped, approximately {(due-now)/1000:.1f} seconds left")
            time.sleep(max(0, min(seconds, (due-now)/1000-.8)))
            limit = time.monotonic()+26
            while not posted(device, ident):
                require(time.monotonic()<limit, "Android did not report an active notification")
                time.sleep(.45)
            stamp("System notification visible before test process restart")
            stage(device, "check")
    finally:
        device.verify()
        if case == "denied":
            device.shell("pm grant "+PKG+" android.permission.POST_NOTIFICATIONS")
        if case == "fallback":
            device.shell("appops set "+PKG+" SCHEDULE_EXACT_ALARM allow")
        if armed:
            stage(device, "reset")
    stamp("PASS "+case+" and fixture cleanup")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--serial", required=True)
    parser.add_argument("case", choices=["cold", "reboot", "upgrade", "denied", "fallback"])
    args = parser.parse_args()
    run(Device(args.serial), args.case)
