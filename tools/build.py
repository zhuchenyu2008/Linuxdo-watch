"""Build the X3 reader or the optional arm64 pairing companion."""
import argparse
import os
from pathlib import Path
import shutil
import struct
import subprocess
import sys
import zipfile
from prepare import APP, PHONE, ROOT, UP, stage

LAB = ROOT / ".lab"
BUILD = ROOT / "build"
KEY = LAB / "reader-debug.keystore"
APK = BUILD / "LinuxDoWatch-armv7.apk"


def run(*args, cwd=ROOT):
    subprocess.run([str(x) for x in args], cwd=cwd, check=True)


def verify(src, phone=False):
    project = PHONE if phone else APP
    output = BUILD / "LinuxDoPair-arm64.apk" if phone else APK
    abi = "arm64-v8a" if phone else "armeabi-v7a"
    sdk = Path(os.environ["ANDROID_HOME"])
    tools = sdk / "build-tools/36.0.0"
    os.environ["PATH"] = str(tools) + os.pathsep + os.environ["PATH"]
    run(tools / "apksigner.bat", "verify", "--verbose", src)
    with zipfile.ZipFile(src) as z:
        libs = [x for x in z.namelist() if x.startswith("lib/") and x.endswith(".so")]
        if {x.split("/")[1] for x in libs} != {abi}:
            raise ValueError("Unexpected ABI in APK")
        lib = z.read(f"lib/{abi}/liblindo_ech.so")
        header, machine = (b"\x7fELF\x02\x01", 183) if phone else (b"\x7fELF\x01\x01", 40)
        if lib[:6] != header or struct.unpack_from("<H", lib, 18)[0] != machine:
            raise ValueError(f"Unexpected ELF type for {abi}")
        lib_dir = (UP / "composeApp/src/androidMain/jniLibs" if phone else BUILD) / abi
        if lib != (lib_dir / "liblindo_ech.so").read_bytes():
            raise ValueError("Native library mismatch")
        entry = b"PhoneShellKt;" if phone else b"WatchShellKt;"
        if not any(b"Ldo_/linux/lindo/" + entry in z.read(p)
                   for p in z.namelist() if p.endswith(".dex")):
            raise ValueError("UI missing")
        print(abi, libs)
    script = project / "scripts/verify_android_bytecode.py"
    script.parent.mkdir(exist_ok=True)
    shutil.copyfile(UP / "scripts/verify_android_bytecode.py", script)
    run(sys.executable, "-X", "utf8", script, "--apk", src, "--require-apk", cwd=project)
    shutil.copyfile(src, output)
    print(output, output.stat().st_size)


def main():
    p = argparse.ArgumentParser()
    p.add_argument("--native", action="store_true", help="Build Rust/NDK and run native tests in Docker")
    p.add_argument("--verify-only", action="store_true")
    p.add_argument("--test-reading", action="store_true", help="Run the watch reading tests with a fake forum transport")
    p.add_argument("--phone", action="store_true", help="Build Android arm64 pairing companion")
    args = p.parse_args()
    if args.test_reading and (args.phone or args.verify_only):
        p.error("--test-reading requires a watch build")
    project = PHONE if args.phone else APP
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
        stage(args.phone)
        gradle = LAB / "gradle-8.13/bin/gradle.bat"
        version = (235, "1.1.76-pair.5") if args.phone else (240, "1.1.76-watch.10")
        tests = [":composeApp:testReleaseUnitTest", "--tests", "do_.linux.lindo.WatchReadingTest"] if args.test_reading else []
        run(gradle if gradle.exists() else "gradle.bat", "--console=plain", "--max-workers=6",
            f"-PlindoVersionCode={version[0]}", f"-PlindoVersionName={version[1]}",
            *tests, ":composeApp:assembleRelease", cwd=project)
    verify(project / "composeApp/build/outputs/apk/release/composeApp-release.apk", args.phone)


if __name__ == "__main__":
    main()
