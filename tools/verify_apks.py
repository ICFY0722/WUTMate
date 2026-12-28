"""Offline verification for both personal builds. Python 3.10+, Android Build Tools, Java."""
from __future__ import annotations

import hashlib
import os
from pathlib import Path
import re
import struct
import subprocess
import sys
import tempfile
import zipfile


ROOT = Path(__file__).resolve().parents[1]
SDK = Path(os.environ.get("ANDROID_HOME", os.environ.get("ANDROID_SDK_ROOT", "")))
TOOLS = SDK / "build-tools" / os.environ.get("MATE_BUILD_TOOLS", "36.0.0")
SUFFIX = ".exe" if os.name == "nt" else ""
OCR = ROOT / "app/src/main/assets/ocr"


def require(ok: bool, message: str) -> None:
    if not ok:
        raise RuntimeError(message)


def execute(*command: str | Path) -> str:
    return subprocess.run(list(map(str, command)), check=True, encoding="utf-8", errors="replace",
                          stdout=subprocess.PIPE).stdout


def check_elf(payload: bytes, abi: str) -> None:
    require(payload[:6] == b"\x7fELF\x02\x01", "Expected 64-bit little endian ELF")
    machine = struct.unpack_from("<H", payload, 18)[0]
    require(machine == {"arm64-v8a": 183, "x86_64": 62}[abi], "Unexpected ABI")
    start = struct.unpack_from("<Q", payload, 32)[0]
    size, count = struct.unpack_from("<HH", payload, 54)
    alignments = []
    for index in range(count):
        entry = start + size * index
        if struct.unpack_from("<I", payload, entry)[0] == 1:  # PT_LOAD
            alignments.append(struct.unpack_from("<Q", payload, entry + 48)[0])
    require(bool(alignments) and min(alignments) >= 16384, f"Incompatible page size: {alignments}")


def check_entry_points(apk: zipfile.ZipFile, dex_files: list[str]) -> None:
    """Test the actual DEX definitions, not the R8 configuration or class-name strings."""
    expected = {f"Lcn/wutmate/{name};": "()V" for name in (
        "MateApp", "MainActivity", "sources/Listener", "sources/SchoolNetworkReceiver", "notify/AlertReceiver",
        "widgets/TodayWidget", "widgets/NextWidget", "widgets/TasksWidget",
        "widgets/ExamWidget", "widgets/BriefWidget",
    )}
    expected["Landroidx/work/impl/WorkDatabase_Impl;"] = "()V"
    for worker in ("ai/ModelWorker", "sources/AcademicWorker", "sources/SyncWorker", "sources/IwutWorker", "sources/ReviewWorker", "sources/Maintenance"):
        expected[f"Lcn/wutmate/{worker};"] = "(Landroid/content/Context;Landroidx/work/WorkerParameters;)V"
    missing = set(expected)
    with tempfile.TemporaryDirectory(prefix="wutmate-dex-") as tmp:
        for index, name in enumerate(dex_files):
            # dexdump on Windows cannot memory-map a compressed dex in an APK directly.
            file = Path(tmp) / f"entry{index}.dex"
            file.write_bytes(apk.read(name))
            with subprocess.Popen([TOOLS / ("dexdump" + SUFFIX), "-n", "-e", file],
                                  stdout=subprocess.PIPE) as proc:
                entry = ""
                constructor = False
                descriptor = ""
                for raw in proc.stdout:
                    if b"Class descriptor" in raw:
                        entry = raw.split(b"'")[1].decode("ascii", "replace")
                        constructor = False
                        descriptor = ""
                    elif entry in missing:
                        if raw.lstrip().startswith(b"name "):
                            constructor = b"'<init>'" in raw
                            descriptor = ""
                        elif constructor and raw.lstrip().startswith(b"type "):
                            descriptor = raw.split(b"'")[1].decode("ascii", "replace")
                        elif constructor and raw.lstrip().startswith(b"access "):
                            if b"PUBLIC" in raw and descriptor == expected[entry]:
                                missing.remove(entry)
                            constructor = False
                require(proc.wait() == 0, f"Invalid DEX: {name}")
            file.unlink()
            if not missing:
                break
    require(not missing, "Missing runtime constructors: " + ", ".join(sorted(missing)))
    print(len(expected), "Android components, workers and database constructors verified")


def verify(path: Path, debug: bool) -> str:
    require(path.is_file(), f"Installable file missing: {path.name}")
    print("\n", path.name, path.stat().st_size, "bytes", flush=True)
    print("sha256", hashlib.sha256(path.read_bytes()).hexdigest())
    app_id = "cn.wutmate.debug" if debug else "cn.wutmate"
    meta = execute(TOOLS / ("aapt" + SUFFIX), "dump", "badging", path)
    for line in meta.splitlines():
        if line.startswith(("package: ", "sdkVersion:", "targetSdkVersion:", "native-code:",
                            "launchable-activity:", "application-debuggable", "application-label:")):
            print(line)
    require(f"package: name='{app_id}'" in meta, "Wrong application id")
    version = "1.13.0-debug" if debug else "1.13.0"
    require(f"versionCode='15' versionName='{version}'" in meta, "Wrong application version")
    require("android.permission.READ_CALENDAR" in meta and "android.permission.WRITE_CALENDAR" not in meta,
            "Calendar permission must be read-only")
    require(("application-debuggable" in meta) == debug, "Wrong debuggable flag")
    require("launchable-activity: name='cn.wutmate.MainActivity'" in meta, "Wrong launcher")
    require("sdkVersion:'28'" in meta and "targetSdkVersion:'37'" in meta, "Wrong SDK requirements")
    sig = execute("java", "-Xmx128m", "-XX:+UseSerialGC", "-jar", TOOLS / "lib/apksigner.jar",
                  "verify", "--verbose", "--print-certs", path)
    for line in sig.splitlines():
        if "Verified using v" in line or "certificate SHA-256 digest" in line:
            print(line)
    require(re.search(r"Verified using v[23].*true", sig) is not None, "APK signature verification failed")
    signers = re.findall(r"(?m)^Signer #\d+ certificate SHA-256 digest: ([\da-fA-F]{64})\s*$", sig)
    require(len(signers) == 1, "Expected one signer")
    execute(TOOLS / ("zipalign" + SUFFIX), "-c", "-P", "16", "4", path)
    with zipfile.ZipFile(path) as apk:
        require(apk.testzip() is None, "Corrupted ZIP entry")
        paths = apk.namelist()
        require(len(paths) == len(set(paths)), "Duplicated ZIP entry")
        prohibited = re.compile(r"(\.gguf|\.p12|\.keyref|\.jks|\.keystore|\.wmb|\.db|\.pem|signing\.properties|local\.properties)$", re.I)
        require(not any(prohibited.search(n) for n in paths), "Private or unexpected file packaged")
        require(not any(n.lower().startswith(("assets/qa/", "assets/test/")) for n in paths),
                "Test-only assets packaged")
        for entry in OCR.iterdir():
            if entry.is_file():
                require(apk.read("assets/ocr/" + entry.name) == entry.read_bytes(), "Mismatched " + entry.name)
        for entry in (OCR.parent / "licenses").iterdir():
            if entry.is_file():
                require(apk.read("assets/licenses/" + entry.name) == entry.read_bytes(), "Missing notice " + entry.name)
        for abi in ["x86_64", "arm64-v8a"]:
            binaries = [n for n in paths if n.startswith(f"lib/{abi}/") and n.endswith(".so")]
            require(any(n.endswith("/libmate.so") for n in binaries), "Missing GGUF runtime")
            require(any(n.endswith("/libonnxruntime.so") for n in binaries), "Missing OCR runtime")
            for binary in binaries:
                check_elf(apk.read(binary), abi)
            print(abi, len(binaries), "64-bit ELF libraries aligned for 16 KiB pages")
        dex = [n for n in paths if re.fullmatch(r"classes\d*\.dex", n)]
        require(bool(dex), "Missing classes")
        check_entry_points(apk, dex)
        for n in dex:
            raw = apk.read(n)
            for needle in (b"cn/wutmate/CalendarFixture", b"cn/wutmate/NotificationFixture", b"cn/wutmate/DeviceStorageTest",
                           b"cn/wutmate/WideInputTest", b"cn/wutmate/UserFlowsTest", b"cn/wutmate/DeviceSystemTest",
                           b"cn/wutmate/SchoolPublicFormTest", b"cn/wutmate/PublicFeedsTest", b"cn/wutmate/ScreenWalkTest", b"cn/wutmate/AlarmSoakTest",
                           b"isolated-reminder", b"qa-small.gguf", b"WUT_MATE_STOREPASS"):
                require(needle not in raw, "Test fixture or signer data in " + n)
    print("PASS signature, manifest, zipalign, assets, libraries, and test-isolation checks")
    return signers[0].lower()


def verify_pair(release: Path, debug: Path) -> None:
    first = verify(release, False)
    second = verify(debug, True)
    require(first != second, "Personal release and debug must use different signing identities")
    print("PASS application and signing identities are separate")


if __name__ == "__main__":
    if len(sys.argv) == 3:
        verify_pair(Path(sys.argv[1]), Path(sys.argv[2]))
    elif len(sys.argv) == 1:
        apks = ROOT / "app/build/outputs/apk"
        verify_pair(apks / "release/app-release.apk", apks / "debug/app-debug.apk")
    else:
        raise SystemExit("verify_apks.py [release.apk debug.apk]")
