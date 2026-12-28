"""Check the Wi-Fi callback and cancellation with no live campus access on WUT17."""
from __future__ import annotations

import argparse
import re
import time

from test_device import Device, require


def verify(lab: Device) -> None:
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
        lab.run(["CampusArrivalTest"], "-e wifiLab WUT17")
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
    verify(Device(parser.parse_args().serial))
