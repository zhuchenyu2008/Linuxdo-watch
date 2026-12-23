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


def replace_span(file, start, end, replacement):
    text = file.read_text(encoding="utf-8")
    if text.count(start) != 1:
        raise ValueError(f"Expected exactly one {start!r} in {file}")
    begin = text.index(start)
    finish = text.index(end, begin)
    replace(file, text[begin:finish], replacement)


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

    for source in (ROOT / "watch").glob("Watch*.kt"):
        shutil.copyfile(source, SRC / source.name)
    main = SRC / "MainActivity.kt"
    # Retain LinDo's platform/session bootstrap and replace only its phone UI.
    replace_span(main, "        setContent {\n", "        // Explicit debug-only, app-private import.",
                 "        setContent { WatchShell() }\n\n")
    # Keep the original WebView, cookies, origin checks, JS dialogs and completion callbacks.
    replace_span(main, "    VerificationModalScaffold(\n        purpose = purpose,",
                 "        topBarAction = if (login && imeVisible)", """    WatchWebScaffold(
        host = host,
        loading = isLoading,
        error = pageError,
        reloadEnabled = !noChallengePrompted && !settlingToComplete,
        onReload = effectiveErrorPrimaryAction ?: { triggerReload() },
        onDismiss = ::closePage,
""")
    replace(main, "hostContainer.fitLoginPage = login && fitLoginPage",
            "hostContainer.fitLoginPage = verifying || (login && !fitLoginPage)")
    # Scale the browser's real layout and touch coordinates together, preserving a
    # scrollable mobile viewport instead of squeezing a tall phone into a circle.
    web = SRC / "AndroidWebViewSafety.kt"
    replace_span(web, "        // 360 x 713 dp phones", "        val scale = minOf(1f, measuredWidth", """
        val width = maxOf(measuredWidth, kotlin.math.ceil(360f * density).toInt())
        val height = kotlin.math.ceil(measuredHeight.toDouble() * width / measuredWidth).toInt()
""")
    replace(main, 'if (fitLoginPage) "还原大小" else "适应屏幕"',
            'if (fitLoginPage) "适应屏幕" else "放大登录页"')
    # LinDo QR grants may contain slashes. The OTP is exactly one URL segment.
    network = APP / "composeApp/src/commonMain/kotlin/do_/linux/lindo/core/network/LinDoNetworkStack.kt"
    replace(network, 'url = "https://linux.do/session/otp/${otp.trim()}"',
            'url = "https://linux.do/session/otp/${encodeUrlSegment(otp)}"')
    gateway = SRC / "ech/EchGatewayManager.kt"
    # The X3 can have a Bluetooth default network even with Wi-Fi available.
    # A missing physical handle must fail closed for the direct route.
    replace(gateway, "val bypassVpn = routeDecision.bypassVpn",
            "val bypassVpn = routeDecision.bypassVpn || shouldRun")
    replace(gateway, "caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> 3",
            "caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) && !caps.hasTransport(NetworkCapabilities.TRANSPORT_BLUETOOTH) -> 3")


if __name__ == "__main__":
    stage()
