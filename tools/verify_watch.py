"""Opt-in on-device smoke test for the connected OWW261. No general ADB targeting."""
import argparse
import json
import os
from pathlib import Path
import re
import subprocess
import time

ROOT = Path(__file__).resolve().parents[1]
SDK = Path(os.environ.get("ANDROID_HOME", Path.home() / "AppData/Local/Android/Sdk"))
ADB = SDK / "platform-tools/adb.exe"
PACKAGE = "dev.linuxdo.watch"
ACTIVITY = PACKAGE + "/do_.linux.lindo.MainActivity"


def verify_read(data):
    """Require the list and matching read on the same invocation, not just TLS success."""
    proof = {}
    for line in data.splitlines():
        if " stats=" not in line:
            continue
        header, payload = line.split(" stats=", 1)
        fields = dict(token.split("=", 1) for token in header.split() if "=" in token)
        if fields.get("op") not in {"list", "detail"}:
            continue
        stats = json.loads(payload)
        op = fields["op"]
        if (fields.get("bits") != "32" or any(fields.get(field) != "true" for field in ("wifi", "bound", "ech"))
                or not stats.get("resolver") or not stats.get("echName") or stats.get("challenge") is not False
                or stats.get(op) != 200 or int(fields.get("count", 0)) <= 0):
            return False
        if op == "detail" and ("list" not in proof or int(fields.get("chars", 0)) <= 0):
            return False
        proof[op] = fields
    return ("detail" in proof and re.search(r"op=layout items=[1-9]\d* viewport=466x466", data) is not None
            and re.search(r"op=floors replies=[1-9]\d*", data) is not None)


def watch():
    devices = subprocess.check_output([ADB, "devices", "-l"], text=True).splitlines()
    candidates = [r.split()[0] for r in devices if re.match(r"^\S+\s+device\s+", r)
                  and "model:OWW261" in r.split() and not r.startswith("emulator-")]
    if len(candidates) != 1:
        raise SystemExit("Exactly one authorized OPPO OWW261 is required")
    serial = candidates[0]

    def adb(*args, wait=30):
        response = subprocess.run([ADB, "-s", serial, *args], capture_output=True, timeout=wait)
        if response.returncode:
            raise SystemExit("Target command failed: " + (response.stdout + response.stderr)
                             .decode("utf-8", errors="replace").replace(serial, "[watch]")[:240])
        return response.stdout.decode("utf-8", errors="replace").strip()
    model = adb("shell", "getprop", "ro.product.model")
    sdk = int(adb("shell", "getprop", "ro.build.version.sdk"))
    abi = adb("shell", "getprop", "ro.product.cpu.abilist").split(",")
    if model != "OWW261" or sdk < 30 or "armeabi-v7a" not in abi:
        raise SystemExit("Watch model, API or ABI mismatch")
    print("OWW261", "API", sdk, "ARMv7", flush=True)
    return adb


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--install", action="store_true")
    parser.add_argument("--compile", action="store_true",
                        help="Precompile the watch app on this device for smoother first use")
    parser.add_argument("--launch", action="store_true")
    parser.add_argument("--read", action="store_true", help="Also open the first guest discussion with replies")
    args = parser.parse_args()
    adb = watch()
    if args.install:
        apk = ROOT / "build/LinuxDoWatch-armv7.apk"
        if not apk.exists():
            raise SystemExit("Build the signed watch APK first")
        print(adb("install", "-r", str(apk), wait=100), flush=True)
    if args.compile:
        result = adb("shell", "cmd", "package", "compile", "-m", "speed", "-f", PACKAGE, wait=300)
        if result != "Success":
            raise SystemExit(f"Watch app compilation failed: {result[:100]}")
        print("Watch app precompiled", flush=True)
    if (args.install or args.compile) and not (args.launch or args.read):
        return
    if args.launch or args.read:
        adb("shell", "input", "keyevent", "KEYCODE_WAKEUP")
        action = ["-a", "dev.linuxdo.watch.READ_LATEST"] if args.read else []
        print(adb("shell", "am", "start", "-S", "-W", *action, "-n", ACTIVITY), flush=True)
    end = time.monotonic() + (52 if args.launch or args.read else 0)
    prev = ""
    while True:
        pid = adb("shell", "pidof", PACKAGE)
        if not pid.isdigit():
            raise SystemExit("Reader is not running")
        data = adb("logcat", "-d", "--pid=" + pid, "-v", "raw", "-s", "WristRead:I")
        if data != prev:
            print(data.removeprefix(prev).strip(), flush=True)
            prev = data
        done = r"op=(layout|error-)" if args.read else r"op=(list|detail|error-)"
        if time.monotonic() >= end or re.search(done, data):
            break
        time.sleep(2)
    if args.read and not verify_read(data):
        raise SystemExit("Incomplete ARMv7 Wi-Fi + DoH + ECH list, thread, reply or layout evidence")


if __name__ == "__main__":
    main()
