"""Run the isolated WUT17 visual walk and save only the named test captures.

Build and run test_device.py first to install both debug packages and generate
the widget gallery. Requires Python 3.10+ and the same mistune as delivery.py.
"""
from __future__ import annotations

import argparse
from io import BytesIO
import re
import subprocess
import tarfile
import time

from delivery import PAGES, SHOTS
from test_device import Device, PKG, require

PROFILES = {
    "day": (1, "1.0", "reset", "reset", 0),
    "night": (2, "1.0", "reset", "reset", 0),
    "small": (1, "1.6", "640x1300", "320", 0),
    "huge": (2, "2.0", "640x1320", "320", 0),
    "wide": (2, "1.0", "reset", "reset", 1),
}


def pull(device: Device, group: str, expected: set[str]) -> None:
    device.verify()
    path = "files/qa" + ("" if group == "widgets" else "/"+group)
    command = ["adb", "-s", device.serial, "exec-out", "run-as", PKG, "tar", "cf", "-", "-C", path, "."]
    # Forward only screened filenames. Widget images live at the top of qa/.
    if group == "widgets":
        command = command[:-1] + sorted(expected)
    capture = subprocess.run(command, timeout=120, check=True, capture_output=True)
    folder = SHOTS/group
    folder.mkdir(parents=True, exist_ok=True)
    require(not folder.is_symlink() and folder.resolve() == folder, "Unexpected screenshot destination")
    found = set()
    with tarfile.open(fileobj=BytesIO(capture.stdout), mode="r:") as archive:
        for entry in archive:
            name = entry.name.removeprefix("./")
            if not entry.isfile() or name not in expected:
                continue
            require(name not in found and 1024 < entry.size <= 12 << 20, "Unexpected PNG")
            data = archive.extractfile(entry).read()
            require(data.startswith(b"\x89PNG\r\n\x1a\n") and data.endswith(b"IEND\xaeB\x60\x82"), "Invalid PNG")
            path = folder/name
            require(not path.is_symlink(), "Unexpected output link")
            path.write_bytes(data)
            found.add(name)
    require(found == expected, "Incomplete capture set for "+group)
    print(group, len(found), "PNG files", flush=True)


def capture(device: Device, run: str, profiles: list[str]) -> None:
    device.verify()
    shell = device.shell
    font = shell("settings get system font_scale")
    lock = shell("settings get system accelerometer_rotation")
    rotation = shell("settings get system user_rotation")
    size = shell("wm size")
    density = shell("wm density")
    require(re.fullmatch(r"[0-9](\.[0-9]+)?", font), "Unknown font setting")
    require(lock in ("0","1") and rotation in ("0","1","2","3"), "Unknown rotation")
    require("Override" not in size+density, "Restore the default WUT17 screen first")
    require("720x1600" in size and "300" in density, "Unexpected display profile")
    try:
        for label in profiles:
            theme, scale, resolution, dpi, orientation = PROFILES[label]
            group = label+run
            require(not (SHOTS/group).exists(), "Choose a new run number to preserve " + group)
            require(shell(f"run-as {PKG} sh -c 'test -d files/qa/{group} && echo used || echo fresh'") == "fresh",
                    "Choose a fresh device capture id")
            shell(f"settings put system font_scale {scale};wm size {resolution};wm density {dpi};"
                  f"wm user-rotation lock {orientation};wm dismiss-keyguard")
            time.sleep(.65)
            device.run(["ScreenWalkTest"], f"-e set {group} -e theme {theme}")
            pull(device, group, {name+".png" for name in PAGES})
        pull(device, "widgets", {f"widgets-{theme}-{i}.png" for theme in (1,2) for i in range(3)})
    finally:
        device.verify()
        shell(f"settings put system font_scale {font};wm size reset;wm density reset;wm user-rotation lock {rotation}")
        if lock == "1":
            shell("wm user-rotation free")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--serial", required=True)
    parser.add_argument("--run", required=True, help="A new numeric suffix for the test output")
    parser.add_argument("--profiles", nargs="+", choices=list(PROFILES), default=list(PROFILES))
    args = parser.parse_args()
    require(re.fullmatch("[0-9]{1,5}", args.run), "Invalid run number")
    capture(Device(args.serial), args.run, args.profiles)
