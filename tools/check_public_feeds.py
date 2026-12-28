"""Opt-in live, read-only public feed test for a dedicated, offline WUT17 AVD.

No account, campus-only site, personal fixture, model or API permission is needed.
This check temporarily connects the disposable AVD to the network, then restores
airplane mode. It must not be run on a device containing any real data.
"""
from __future__ import annotations

import argparse
import re
import time

from test_device import Device, RUNNER, require


def verify(device: Device) -> None:
    device.verify()
    require(device.api == 37, "Use WUT17")
    shell = device.shell
    wifi = shell("settings get global wifi_on")
    require(wifi in ("0", "3"), "Expected Wi-Fi off in the offline lab")
    device.prepare()
    try:
        device.verify()
        shell("cmd connectivity airplane-mode disable")
        for _ in range(40):
            if re.search(r"(?im)^\s*active default network:\s*\d+", shell("dumpsys connectivity")):
                break
            time.sleep(1)
        else:
            raise RuntimeError("No active Android test network")
        print("Checking automatic delivery on WUT17. Only public feeds enabled.", flush=True)
        output = shell("am instrument -w -r -e isolated yes -e publicFeeds WUT17 "
                       "-e class cn.wutmate.PublicFeedsTest " + RUNNER, 370)
        for line in output.splitlines():
            if line.startswith(("INSTRUMENTATION_STATUS: publicCheck=", "Time: ", "OK (", "FAILURES!!!")):
                print(line, flush=True)
        require("INSTRUMENTATION_CODE: -1" in output and "OK (1 test)" in output and "publicCheck=ok=" in output,
                "No successful automatic network check")
    finally:
        require("WUT17" in device.adb("emu", "avd", "name").splitlines(), "Lab disconnected")
        require(shell("getprop ro.hardware") == "ranchu", "Lab changed")
        shell("cmd connectivity airplane-mode enable")
        for _ in range(25):
            if re.search(r"(?im)^\s*active default network:\s*(none|null)\s*$", shell("dumpsys connectivity")):
                break
            time.sleep(1)
        device.verify()
        require(shell("settings get global wifi_on") == wifi, "Check lab Wi-Fi state")
        print("Restored the WUT17 offline lab", flush=True)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--serial", required=True)
    parser.add_argument("--allow-public-network", required=True, action="store_true")
    verify(Device(parser.parse_args().serial))
