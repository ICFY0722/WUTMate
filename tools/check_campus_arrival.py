"""Check the Wi-Fi callback and cancellation with no live campus access on WUT17."""
from __future__ import annotations

import argparse
import re
import subprocess
import time

from test_device import Device, require


def offline(lab: Device) -> None:
    for _ in range(25):
        if "Wifi is disabled" in lab.shell("cmd wifi status") and re.search(
                r"(?im)^\s*active default network:\s*(none|null)\s*$", lab.shell("dumpsys connectivity")):
            lab.verify()
            return
        time.sleep(1)
    raise RuntimeError("Wait for offline lab")


def cold_arrival(lab: Device) -> None:
    offline(lab)
    lab.run(["ColdArrivalTest#arm"], "-e wifiLab WUT17")
    try:
        # Instrumentation tears down its target. Start the normal app once while
        # offline, then evict its background process without force-stopping it.
        lab.shell("am start -W -n cn.wutmate.debug/cn.wutmate.MainActivity")
        time.sleep(3)
        lab.shell("input keyevent KEYCODE_HOME")
        pid = "pidof cn.wutmate.debug || true"
        for cycle in (1, 2):
            # Let Android retire the previous broadcast before verifying re-arm.
            time.sleep(9)
            require(bool(lab.shell(pid)), "Expected live debug process")
            for _ in range(12):
                lab.shell("am kill --user current cn.wutmate.debug")
                time.sleep(1)
                if not lab.shell(pid):
                    break
            time.sleep(2)
            lab.verify()
            require(not lab.shell(pid), "Lab process still active before Wi-Fi")
            print("Confirmed process absent before Wi-Fi", cycle, flush=True)
            lab.shell("svc wifi enable")
            for attempt in range(35):
                connected = 'Wifi is connected to "AndroidWifi"' in lab.shell("cmd wifi status")
                if connected and lab.shell(pid):
                    break
                # Android may suppress auto-join after several short connections.
                # Connect the emulator network only, with no app command.
                if not connected and attempt in (4, 15):
                    lab.shell("cmd wifi connect-network AndroidWifi open")
                time.sleep(1)
            else:
                require(connected, "Virtual Wi-Fi did not connect")
                raise RuntimeError("Expected a process wake on virtual Wi-Fi")
            print("Confirmed background wake", cycle, flush=True)
            time.sleep(7)
            lab.shell("svc wifi disable")
            offline(lab)
    finally:
        lab.shell("svc wifi disable")
        offline(lab)
        lab.run(["ColdArrivalTest#verifyAndClear"], "-e wifiLab WUT17")
    print("PASS background process wake and persisted unique academic work", flush=True)


def reboot_arrival(lab: Device) -> None:
    """Only disposable WUT17. Do not invoke any app component between boot and disconnect."""
    offline(lab)
    require(lab.api == 37, "WUT17 only")
    old = int(lab.shell("settings get global boot_count"))
    start = time.monotonic()
    before = int(lab.shell("date +%s"))
    lab.run(["RebootArrivalTest#armOffline"], "-e bootLab WUT17")
    try:
        # Clear the instrumentation stop state before reboot, while still offline.
        lab.shell("am start -W -n cn.wutmate.debug/cn.wutmate.MainActivity")
        lab.shell("input keyevent KEYCODE_HOME")
        time.sleep(3)
        lab.verify()
        lab.adb("reboot")
        for _ in range(90):
            time.sleep(1)
            try:
                if lab.shell("getprop sys.boot_completed", 4) == "1" and int(
                        lab.shell("settings get global boot_count", 4)) > old:
                    break
            except (subprocess.SubprocessError, ValueError):
                continue
        else:
            raise RuntimeError("WUT17 did not complete a new boot")
        lab.verify()
        lab.shell("input keyevent KEYCODE_WAKEUP; wm dismiss-keyguard")
        for _ in range(25):
            requests = lab.shell("dumpsys connectivity")
            live = [line for line in requests.splitlines() if line.strip().startswith("uid/pid:")
                    and "PendingIntent" in line and "cn.wutmate.debug broadcastIntent" in line]
            if len(live) >= 2:
                break
            time.sleep(1)
        else:
            raise RuntimeError("Both network listeners must be restored before Wi-Fi")
        print("PASS new boot and independent listeners without opening the app", flush=True)
        require(time.monotonic() - start < 80 and 0 <= int(lab.shell("date +%s")) - before < 80,
                "Out of time for a safe offline fixture")
        lab.shell("svc wifi enable")
        for attempt in range(17):
            if 'Wifi is connected to "AndroidWifi"' in lab.shell("cmd wifi status"):
                break
            if attempt in (3, 9):
                lab.shell("cmd wifi connect-network AndroidWifi open")
            time.sleep(1)
        else:
            raise RuntimeError("Virtual Wi-Fi did not connect after boot")
        time.sleep(6)
        require("cn.wutmate.debug/cn.wutmate.MainActivity" not in lab.shell("dumpsys activity activities"),
                "Unexpected app UI after reboot")
    finally:
        lab.shell("svc wifi disable")
        offline(lab)
        lab.run(["RebootArrivalTest#verifyAndClear"], "-e bootLab WUT17")
    print("PASS completed boot work, both arrival queues and independent cancellation", flush=True)


def verify(lab: Device, reboot: bool = False) -> None:
    lab.verify()
    require(lab.api == 37, "Use WUT17")
    wifi = lab.shell("settings get global wifi_on")
    require(wifi in ("0", "3"), "Expected Wi-Fi off")
    initial = lab.shell("cmd wifi list-networks")
    empty = initial == "No networks"
    saved = r"(?m)^(\d+)\s+AndroidWifi\s+open\s*$"
    require(empty or re.search(saved, initial), "Use an empty WUT17 or its virtual AndroidWifi")
    lab.prepare()
    try:
        if empty:
            lab.shell("svc wifi enable")
            for _ in range(20):
                if re.search(r"\sAndroidWifi\s+\[ESS\]", lab.shell("cmd wifi list-scan-results")):
                    break
                time.sleep(1)
            else:
                raise RuntimeError("Emulator AndroidWifi unavailable")
            lab.shell("cmd wifi connect-network AndroidWifi open")
            for _ in range(20):
                if re.search(saved, lab.shell("cmd wifi list-networks")):
                    break
                time.sleep(1)
            else:
                raise RuntimeError("Could not prepare virtual Wi-Fi")
            lab.shell("svc wifi disable")
            for _ in range(20):
                if lab.shell("settings get global wifi_on") == wifi and "Wifi is disabled" in lab.shell("cmd wifi status"):
                    break
                time.sleep(1)
            lab.verify()
        if reboot:
            reboot_arrival(lab)
        else:
            lab.run(["CampusArrivalTest"], "-e wifiLab WUT17")
            cold_arrival(lab)
    finally:
        require("WUT17" in lab.adb("emu", "avd", "name").splitlines(), "Wrong lab")
        require(lab.shell("getprop ro.hardware") == "ranchu", "Unexpected hardware")
        if lab.shell("settings get global wifi_on") not in ("0", "3"):
            lab.shell("svc wifi disable")
        for _ in range(25):
            if (lab.shell("settings get global wifi_on") == wifi and
                    re.search(r"(?im)^\s*active default network:\s*(none|null)\s*$", lab.shell("dumpsys connectivity"))):
                break
            time.sleep(1)
        lab.verify()
        if empty:
            temporary = re.search(saved, lab.shell("cmd wifi list-networks"))
            if temporary:
                lab.shell("cmd wifi forget-network " + temporary.group(1))
            require(lab.shell("cmd wifi list-networks") == initial, "Verify temporary lab network cleanup")
        require(lab.shell("settings get global wifi_on") == wifi, "Check lab Wi-Fi state")
    print("PASS actual Wi-Fi transition, deferred work and cancellation. WUT17 offline.")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--serial", required=True)
    parser.add_argument("--allow-lab-wifi", required=True, action="store_true")
    parser.add_argument("--allow-lab-reboot", action="store_true", help="Run the WUT17 reboot case instead")
    args = parser.parse_args()
    verify(Device(args.serial), args.allow_lab_reboot)
