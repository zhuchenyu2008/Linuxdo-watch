"""Prepare an isolated LinDo Android source tree, pinned to the network library."""
from pathlib import Path
import shutil
import subprocess

ROOT = Path(__file__).resolve().parents[1]
REF = "7843543339b8be9c06046e0a9d30aebd9d63554e"
UP = ROOT / ".lab/upstream"
APP = ROOT / ".lab/watch-client"
PHONE = ROOT / ".lab/phone-client"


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


def stage(phone=False):
    build_dir = PHONE if phone else APP
    src = build_dir / "composeApp/src/androidMain/kotlin/do_/linux/lindo"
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
        dst = build_dir / rel
        dst.parent.mkdir(exist_ok=True, parents=True)
        if not dst.exists() or dst.read_bytes() != (UP / rel).read_bytes():
            shutil.copyfile(UP / rel, dst)
    config = build_dir / "composeApp/build.gradle.kts"
    replace(config, "    compileSdkMinor = 0\n", "")
    replace(config, 'keyAlias = "androiddebugkey"', 'keyAlias = "reader"')
    replace(config, 'minSdk = 24', 'minSdk = 30')
    # Keep the installed launcher component names so pinned shortcuts and
    # Android's enabled-alias state survive updates. Change only the artwork.
    manifest = build_dir / "composeApp/src/androidMain/AndroidManifest.xml"
    xml = manifest.read_text(encoding="utf-8")
    if xml.count("@mipmap/ic_lindo_happy_system") != 3:
        raise ValueError("Unexpected LinDo application, round or launcher icon")
    manifest.write_text(xml.replace("@mipmap/ic_lindo_happy_", "@mipmap/ic_lindo_official_"),
                        encoding="utf-8", newline="\n")
    main = src / "MainActivity.kt"
    for name in ["WatchPairProtocol.kt", "WatchPairing.kt", "WatchFailure.kt"]:
        shutil.copyfile(ROOT / "watch" / name, src / name)
    if phone:
        replace(config, 'applicationId = "do_.linux.lindo"', 'applicationId = "dev.linuxdo.watch.pair"')
        replace(config, '?: "Lindo"', '?: "腕读配对"')
        # Accept only the authenticated browser callback. Leave all post URLs,
        # shares and standard LinDo QR grants to the user's existing forum app.
        replace_span(manifest, '    <uses-permission android:name="android.permission.REQUEST_INSTALL_PACKAGES"',
                     '    <uses-permission android:name="android.permission.CAMERA"', '')
        replace_span(manifest, '                <data android:scheme="lindo" android:host="auth_redirect"',
                     '                <data android:scheme="discourse" android:host="auth_redirect"', '')
        replace_span(manifest, '            <!-- LD-027: lindo://go', '        </activity>', '')
        # Explicit intents bypass manifest filters. Only a browser callback
        # checked by LinDo against a pending authorization may introduce an OTP.
        replace_span(main, "    private fun handleIncomingAuthIntent(intent: Intent?) {",
                     "            val handled = UserApiKeyAuthManager.handleAuthRedirectUri(dataUri)", """
    private fun handleIncomingAuthIntent(intent: Intent?) {
        if (intent == null || intent.action != Intent.ACTION_VIEW) return
        val uri = intent.data ?: return
        if (uri.scheme == "discourse" && uri.encodedAuthority == "auth_redirect") {
            val dataUri = uri.toString()
""")
        replace_span(main, "        } else if (QrLoginManager.isQrLoginUri(dataUri)) {",
                     "    private suspend fun replaceAccountCookies(raw: String)", "        }\n    }\n\n")
        for lib in ("liblindo_ech.so", "libc++_shared.so"):
            rel = Path("composeApp/src/androidMain/jniLibs/arm64-v8a") / lib
            (build_dir / rel).parent.mkdir(parents=True, exist_ok=True)
            shutil.copyfile(UP / rel, build_dir / rel)
        shutil.copyfile(ROOT / "phone/PhoneShell.kt", src / "PhoneShell.kt")
        replace_span(main, "        setContent {\n", "        // Explicit debug-only, app-private import.",
                     "        setContent { PhoneShell() }\n\n")
        return
    replace(config, 'abiFilters += "arm64-v8a"', 'abiFilters += "armeabi-v7a"')
    replace(config, 'applicationId = "do_.linux.lindo"', 'applicationId = "dev.linuxdo.watch"')
    replace(config, '?: "Lindo"', '?: "Linux.do 腕读"')
    out = build_dir / "composeApp/src/androidMain/jniLibs/armeabi-v7a"
    out.mkdir(parents=True, exist_ok=True)
    shutil.copyfile(ROOT / "build/armeabi-v7a/liblindo_ech.so", out / "liblindo_ech.so")
    shared = ROOT / "build/armeabi-v7a/libc++_shared.so"
    if shared.exists():
        shutil.copyfile(shared, out / shared.name)

    for source in (ROOT / "watch").glob("Watch*.kt"):
        shutil.copyfile(source, src / source.name)
    unit_tests = build_dir / "composeApp/src/androidUnitTest/kotlin/do_/linux/lindo"
    unit_tests.mkdir(parents=True, exist_ok=True)
    shutil.copyfile(ROOT / "tests/WatchReadingTest.kt", unit_tests / "WatchReadingTest.kt")
    # Retain LinDo's platform/session bootstrap and replace only its phone UI.
    replace_span(main, "        setContent {\n", "        // Explicit debug-only, app-private import.",
                 "        setContent { WatchShell() }\n\n")
    # The HTTP, binary and upload bridges already initialize their WebView on
    # the main thread on first use. Avoid building it before the first frame.
    replace(main, "            dispatchNetworkRestoreRecycle(coalesceDelayMs = 800L)\n"
            "        }\n        initPersistentApiWebView()\n",
            "            dispatchNetworkRestoreRecycle(coalesceDelayMs = 800L)\n        }\n")
    replace(src / "LinDoApplication.kt", "        recordPreviousProcessExitInfo()\n",
            '        kotlin.concurrent.thread(name = "ExitInfo") { recordPreviousProcessExitInfo() }\n')
    # Bound inline image decoding to the watch viewport. The lightbox still
    # requests the original image.
    rich = build_dir / "composeApp/src/commonMain/kotlin/do_/linux/lindo/ui/PostRichContent.kt"
    replace(rich, "(560 * imageDensity).toInt()", "(200 * imageDensity).toInt()")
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
    web = src / "AndroidWebViewSafety.kt"
    replace_span(web, "        // 360 x 713 dp phones", "        val scale = minOf(1f, measuredWidth", """
        val width = maxOf(measuredWidth, kotlin.math.ceil(360f * density).toInt())
        val height = kotlin.math.ceil(measuredHeight.toDouble() * width / measuredWidth).toInt()
""")
    replace(main, 'if (fitLoginPage) "还原大小" else "适应屏幕"',
            'if (fitLoginPage) "适应屏幕" else "放大登录页"')
    # LinDo QR grants may contain slashes. The OTP is exactly one URL segment.
    network = build_dir / "composeApp/src/commonMain/kotlin/do_/linux/lindo/core/network/LinDoNetworkStack.kt"
    replace(network, 'url = "https://linux.do/session/otp/${otp.trim()}"',
            'url = "https://linux.do/session/otp/${encodeUrlSegment(otp)}"')
    gateway = src / "ech/EchGatewayManager.kt"
    # The X3 can have a Bluetooth default network even with Wi-Fi available.
    # A missing physical handle must fail closed for the direct route.
    replace(gateway, "val bypassVpn = routeDecision.bypassVpn",
            "val bypassVpn = routeDecision.bypassVpn || shouldRun")
    replace(gateway, "caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> 3",
            "caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) && !caps.hasTransport(NetworkCapabilities.TRANSPORT_BLUETOOTH) -> 3")


if __name__ == "__main__":
    stage()
