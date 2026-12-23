"""Prepare an isolated LinDo Android source tree, pinned to the network library."""
from pathlib import Path
import shutil
import subprocess

ROOT = Path(__file__).resolve().parents[1]
REF = "7843543339b8be9c06046e0a9d30aebd9d63554e"
UP = ROOT / ".lab/upstream"
APP = ROOT / ".lab/watch-client"
SRC = APP / "composeApp/src/androidMain/kotlin/do_/linux/lindo"


def git(*args, cwd=UP):
    return subprocess.check_output(["git", *args], cwd=cwd, text=True).strip()


def replace(file, before, after):
    text = file.read_text(encoding="utf-8")
    if text.count(before) != 1:
        raise ValueError(f"Unexpected LinDo source in {file}: {before}")
    file.write_text(text.replace(before, after), encoding="utf-8", newline="\n")


def stage():
    UP.parent.mkdir(exist_ok=True)
    if not UP.exists():
        git("clone", "--filter=blob:none", "--no-checkout", "--depth=1", "--branch", "v1.1.76",
            "https://github.com/lucaslus/LinDo.git", str(UP), cwd=ROOT)
        git("sparse-checkout", "set", "native-ech", "composeApp", "buildSrc", "gradle", "scripts")
        git("checkout")
    if git("rev-parse", "HEAD") != REF or git("status", "--porcelain", "--untracked-files=no"):
        raise ValueError("Expected a clean LinDo v1.1.76 checkout")
    # Only tracked Android sources enter the staging tree. Never run the upstream wrapper.
    for rel in git("ls-files", "-z", "composeApp", "gradle", "buildSrc",
                   "settings.gradle.kts", "gradle.properties", "build.gradle.kts").split("\0"):
        if not rel or rel.startswith(("gradle/wrapper/", "composeApp/src/androidMain/jniLibs/", "composeApp/src/desktop")):
            continue
        dst = APP / rel
        dst.parent.mkdir(exist_ok=True, parents=True)
        if not dst.exists() or dst.read_bytes() != (UP / rel).read_bytes():
            shutil.copyfile(UP / rel, dst)
    config = APP / "composeApp/build.gradle.kts"
    replace(config, 'abiFilters += "arm64-v8a"', 'abiFilters += "armeabi-v7a"')
    replace(config, "    compileSdkMinor = 0\n", "")
    replace(config, 'applicationId = "do_.linux.lindo"', 'applicationId = "dev.linuxdo.watch"')
    replace(config, 'keyAlias = "androiddebugkey"', 'keyAlias = "reader"')
    replace(config, 'minSdk = 24', 'minSdk = 30')
    replace(config, '?: "Lindo"', '?: "Linux.do 腕读"')
    out = APP / "composeApp/src/androidMain/jniLibs/armeabi-v7a"
    out.mkdir(parents=True, exist_ok=True)
    shutil.copyfile(ROOT / "build/armeabi-v7a/liblindo_ech.so", out / "liblindo_ech.so")
    shared = ROOT / "build/armeabi-v7a/libc++_shared.so"
    if shared.exists():
        shutil.copyfile(shared, out / shared.name)

    shutil.copyfile(ROOT / "watch/WatchShell.kt", SRC / "WatchShell.kt")
    main = SRC / "MainActivity.kt"
    replace(main, "        setContent {\n", "        setContent {\n            WatchShell {\n")
    replace(main, "        }\n\n        // Explicit debug-only, app-private import.",
            "            }\n        }\n\n        // Explicit debug-only, app-private import.")
    gateway = SRC / "ech/EchGatewayManager.kt"
    # The X3 can have a Bluetooth default network even with Wi-Fi available.
    # A missing physical handle must fail closed for the direct route.
    replace(gateway, "val bypassVpn = routeDecision.bypassVpn",
            "val bypassVpn = routeDecision.bypassVpn || shouldRun")
    replace(gateway, "caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> 3",
            "caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) && !caps.hasTransport(NetworkCapabilities.TRANSPORT_BLUETOOTH) -> 3")


if __name__ == "__main__":
    stage()
