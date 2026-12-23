"""Build the X3 variant from the pinned LinDo checkout, without touching a phone app."""
import argparse
import os
from pathlib import Path
import shutil
import struct
import subprocess
import sys
import zipfile
from prepare import APP, ROOT, UP, stage

LAB = ROOT / ".lab"
BUILD = ROOT / "build"
KEY = LAB / "reader-debug.keystore"
APK = BUILD / "LinuxDoWatch-armv7.apk"


def run(*args, cwd=ROOT):
    subprocess.run([str(x) for x in args], cwd=cwd, check=True)


def verify(src):
    sdk = Path(os.environ["ANDROID_HOME"])
    tools = sdk / "build-tools/36.0.0"
    os.environ["PATH"] = str(tools) + os.pathsep + os.environ["PATH"]
    run(tools / "apksigner.bat", "verify", "--verbose", src)
    with zipfile.ZipFile(src) as z:
        libs = [x for x in z.namelist() if x.startswith("lib/") and x.endswith(".so")]
        if {x.split("/")[1] for x in libs} != {"armeabi-v7a"}:
            raise ValueError("Unexpected ABI in APK")
        lib = z.read("lib/armeabi-v7a/liblindo_ech.so")
        if lib[:6] != b"\x7fELF\x01\x01" or struct.unpack_from("<H", lib, 18)[0] != 40:
            raise ValueError("Expected ARM ELF32")
        if lib != (BUILD / "armeabi-v7a/liblindo_ech.so").read_bytes():
            raise ValueError("Native library mismatch")
        if not any(b"Ldo_/linux/lindo/WatchShellKt;" in z.read(p)
                   for p in z.namelist() if p.endswith(".dex")):
            raise ValueError("Watch UI missing")
        print("ARMv7", libs)
    script = APP / "scripts/verify_android_bytecode.py"
    script.parent.mkdir(exist_ok=True)
    shutil.copyfile(UP / "scripts/verify_android_bytecode.py", script)
    run(sys.executable, "-X", "utf8", script, "--apk", src, "--require-apk", cwd=APP)
    shutil.copyfile(src, APK)
    print(APK, APK.stat().st_size)


def main():
    p = argparse.ArgumentParser()
    p.add_argument("--native", action="store_true", help="Build Rust/NDK and run native tests in Docker")
    p.add_argument("--verify-only", action="store_true")
    args = p.parse_args()
    LAB.mkdir(exist_ok=True)
    BUILD.mkdir(exist_ok=True)
    for name, local in [("JAVA_HOME", "jdk21"), ("ANDROID_HOME", "test-sdk")]:
        if (LAB / local).is_dir():
            os.environ[name] = str(LAB / local)
    os.environ["ANDROID_SDK_ROOT"] = os.environ["ANDROID_HOME"]
    os.environ["GRADLE_USER_HOME"] = str(LAB / "gradle-home")
    os.environ["LINDO_KEYSTORE_PATH"] = str(KEY)
    os.environ["ANDROID_USER_HOME"] = str(LAB / "android-user")
    os.environ["PATH"] = str(Path(os.environ["JAVA_HOME"]) / "bin") + os.pathsep + os.environ["PATH"]
    if args.native:
        run("docker", "build", "-f", "tools/Dockerfile", "--output",
            "type=local,dest=build/armeabi-v7a", ".")
    if not args.verify_only:
        if not KEY.exists():
            run("keytool", "-genkeypair", "-keystore", KEY, "-storepass", "android", "-keypass",
                "android", "-alias", "reader", "-keyalg", "RSA", "-keysize", "2048",
                "-validity", "3650", "-dname", "CN=Watch Reader Debug")
        stage()
        gradle = LAB / "gradle-8.13/bin/gradle.bat"
        run(gradle if gradle.exists() else "gradle.bat", "--console=plain", "--max-workers=6",
            "-PlindoVersionCode=232", "-PlindoVersionName=1.1.76-watch.2",
            ":composeApp:assembleRelease", cwd=APP)
    verify(APP / "composeApp/build/outputs/apk/release/composeApp-release.apk")


if __name__ == "__main__":
    main()
