"""Run offline checks on disposable WUT17 or WUT9 emulators, never on a phone.

The emulator must have no personal data, be unlocked, use the default portrait
screen configuration, and have airplane mode on. Only Debug and its androidTest
APK are installed. No app data is cleared. Leave these grants on this lab only.
"""
from __future__ import annotations

import argparse
from hashlib import sha256
from pathlib import Path
import re
import secrets
import subprocess
import sys

ROOT = Path(__file__).resolve().parents[1]
APKS = ROOT / "app/build/outputs/apk"
PKG = "cn.wutmate.debug"
RUNNER = PKG + ".test/androidx.test.runner.AndroidJUnitRunner"
MODEL = "74a4da8c9fdbcd15bd1f6d01d621410d31c6fc00986f5eb687824e7b93d7a9db"


def require(condition: bool, reason: str) -> None:
    if not condition:
        raise RuntimeError(reason)


class Device:
    def __init__(self, serial: str, api: int = 37) -> None:
        require(re.fullmatch(r"emulator-\d+", serial) is not None, "Use a dedicated emulator")
        require(api in (28,37), "Unknown emulator")
        self.api = api
        self.serial = serial
        self.verify()

    def adb(self, *args: str, timeout: int = 25) -> str:
        result = subprocess.run(["adb", "-s", self.serial, *args], capture_output=True,
                                encoding="utf-8", errors="replace", timeout=timeout, check=True)
        return result.stdout.strip()

    def shell(self, command: str, timeout: int = 25) -> str:
        return self.adb("shell", command, timeout=timeout)

    def verify(self) -> None:
        name = {28: "WUT9", 37: "WUT17"}[self.api]
        require(name in self.adb("emu", "avd", "name").splitlines(), "Unexpected emulator name")
        require(self.shell("getprop ro.hardware") == "ranchu", "Emulator only")
        require(self.shell("getprop ro.build.version.sdk") == str(self.api), "Wrong API level")
        require(self.shell("getprop sys.boot_completed") == "1", "Android has not finished booting")
        require(self.shell("settings get global airplane_mode_on") == "1", "Enable airplane mode on "+name)
        require(re.search(r"(?im)^\s*active default network:\s*(none|null)\s*$", self.shell("dumpsys connectivity")),
                "A network may be active. Check the lab AVD settings.")

    def prepare(self) -> None:
        for relative in ["debug/app-debug.apk", "androidTest/debug/app-debug-androidTest.apk"]:
            apk = APKS / relative
            require(apk.is_file(), "Missing " + relative)
            result = self.adb("install", "-r", "-t", str(apk), timeout=120)
            require("Success" in result, "Could not install " + relative)
        self.shell("pm grant " + PKG + " android.permission.READ_CALENDAR")
        self.shell("pm grant " + PKG + ".test android.permission.READ_CALENDAR")
        self.shell("pm grant " + PKG + ".test android.permission.WRITE_CALENDAR")
        if self.api == 28:
            return
        for target in [PKG, PKG + ".test"]:
            self.shell("pm grant " + target + " android.permission.POST_NOTIFICATIONS")
        self.shell("pm grant " + PKG + " android.permission.ACCESS_LOCAL_NETWORK")
        self.shell("appops set " + PKG + " SCHEDULE_EXACT_ALARM allow")

    def run(self, names: list[str], options: str = "") -> None:
        spec = ",".join("cn.wutmate." + name for name in names)
        self.verify()
        print("Running", ", ".join(names), flush=True)
        output = self.shell(f"am instrument -w -r -e isolated yes -e class {spec} {options} {RUNNER}", 420)
        for line in output.splitlines():
            if re.match(r"(?:OK \(|Time: |INSTRUMENTATION_STATUS: (?:bulk|benchmark|analysisBench|extraction)=)", line):
                print(line, flush=True)
        if "INSTRUMENTATION_CODE: -1" not in output or not re.search(r"(?m)^OK \(\d+ tests?\)", output):
            # Restrict console output to test IDs and stacks. Never include arbitrary device logs.
            for line in output.splitlines():
                if line.startswith(("INSTRUMENTATION_STATUS: test=", "INSTRUMENTATION_STATUS: class=",
                                    "INSTRUMENTATION_STATUS_CODE:", "INSTRUMENTATION_CODE:", "FAILURES!!!")):
                    print(line, file=sys.stderr)
            raise RuntimeError("Check the indicated instrumentation test")

    def keyboard(self) -> None:
        """Exercise the real landscape system keyboard, restoring lab settings on exit."""
        self.verify()
        ime = self.shell("settings get secure show_ime_with_hard_keyboard")
        locked = self.shell("settings get system accelerometer_rotation")
        rotation = self.shell("settings get system user_rotation")
        require(ime in ("0", "1", "null") and locked in ("0", "1")
                and rotation in ("0", "1", "2", "3"), "Unknown lab rotation or input state")
        try:
            self.shell("settings put secure show_ime_with_hard_keyboard 1")
            if self.api == 28:
                self.shell("settings put system accelerometer_rotation 0; settings put system user_rotation 1")
            else:
                self.shell("wm user-rotation lock 1")
            self.run(["WideInputTest"])
        finally:
            self.verify()
            self.shell("settings delete secure show_ime_with_hard_keyboard" if ime == "null"
                       else "settings put secure show_ime_with_hard_keyboard " + ime)
            if self.api == 28:
                self.shell("settings put system user_rotation " + rotation)
                self.shell("settings put system accelerometer_rotation " + locked)
            else:
                self.shell("wm user-rotation lock " + rotation)
                if locked == "1":
                    self.shell("wm user-rotation free")

    def prepare_model(self, source: Path) -> None:
        """Install only the reviewed optional QA file in an otherwise unused test slot."""
        self.verify()
        digest = sha256()
        with source.open("rb") as stream:
            for block in iter(lambda: stream.read(1 << 20), b""):
                digest.update(block)
        require(digest.hexdigest() == MODEL, "Not the reviewed Q4_K_M file")
        path = "files/models/qa-small.gguf"
        current = self.shell(f"run-as {PKG} sh -c 'if test -f {path}; then sha256sum {path}; else echo fresh; fi'", 90)
        if current.startswith(MODEL + " "):
            return
        require(current == "fresh", "Existing test file differs. Nothing was overwritten.")
        self.verify()
        # A Windows adb shell reading redirected stdin may stop at 0x1a in
        # binary data. Use the binary sync protocol, then verify before rename.
        nonce = secrets.token_hex(12)
        remote = "/data/local/tmp/wut-qa-" + nonce
        target = "files/models/" + nonce + ".upload"
        try:
            self.adb("push", str(source), remote, timeout=200)
            # The shell opens its own temporary file. run-as only writes to Debug.
            self.shell(f"run-as {PKG} sh -c 'mkdir -p files/models && cat > {target}' < {remote}", 100)
            require(self.shell(f"run-as {PKG} sha256sum {target}", 90).startswith(MODEL + " "), "Model copy failed")
            self.verify()
            self.shell(f"run-as {PKG} sh -c 'test ! -e {path} && mv {target} {path}'")
        finally:
            self.verify()
            self.shell(f"rm -f {remote} && run-as {PKG} rm -f {target}")

    def suite(self, model: bool, model_file: Path | None = None) -> None:
        self.prepare()
        widget = "appwidget" if self.api == 28 else "cmd appwidget"
        try:
            self.shell(widget + " grantbind --package " + PKG)
            self.run(["DeviceSystemTest"])
        finally:
            self.verify()
            self.shell(widget + " revokebind --package " + PKG)
        if self.api == 28:
            print("WUT9 uses the stream reader for PDF and workbook fixtures (no MediaStore.Downloads).")
        self.run(["ModelSystemTest", "DeviceStorageTest", "DeviceIntegrationTest", "UserFlowsTest"],
                 "-e pictures yes" if self.api == 37 else "")
        if model_file is not None:
            self.prepare_model(model_file)
        if model or model_file is not None:
            digest = self.shell("run-as " + PKG + " sha256sum files/models/qa-small.gguf", 100)
            require(digest.startswith(MODEL + " "), "Missing or incorrect test model")
            self.run(["OfflineModelTest"])
        else:
            print("OfflineModelTest omitted. Use --model with the verified test file to include it.")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--serial", required=True)
    parser.add_argument("--model", action="store_true", help="Use the already installed QA model, without networking")
    parser.add_argument("--model-file", type=Path, help="Copy the verified test GGUF to the debug lab and run it")
    parser.add_argument("--keyboard", action="store_true", help="Also exercise the landscape system keyboard")
    parser.add_argument("--api", type=int, choices=[28, 37], default=37, help="WUT9 compatibility checks or WUT17")
    args = parser.parse_args()
    device = Device(args.serial, args.api)
    device.suite(args.model, args.model_file)
    if args.keyboard:
        device.keyboard()
