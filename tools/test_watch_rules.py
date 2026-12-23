"""Compile the same pure Kotlin rules as the APK. No credentials or network."""
import os
from pathlib import Path
import shutil
import subprocess
import tempfile
import unittest

ROOT = Path(__file__).resolve().parents[1]


class WatchRules(unittest.TestCase):
    def test_native_rules(self):
        gradle = ROOT / ".lab/gradle-8.13"
        if not gradle.exists() and shutil.which("gradle"):
            gradle = Path(shutil.which("gradle")).resolve().parent.parent
        lib = gradle / "lib"
        std = next(lib.glob("kotlin-stdlib-[0-9]*.jar"), None)
        self.assertIsNotNone(std, "Gradle 8.13 required")
        home = ROOT / ".lab/jdk21"
        if not home.exists():
            home = Path(os.environ["JAVA_HOME"])
        java = home / "bin/java"
        with tempfile.TemporaryDirectory() as out:
            subprocess.run([java, "-cp", str(lib / "*"),
                            "org.jetbrains.kotlin.cli.jvm.K2JVMCompiler",
                            "-no-stdlib", "-no-reflect", "-classpath", std, "-d", out,
                            ROOT / "watch/WatchRules.kt", ROOT / "tests/WatchRulesTest.kt",
                            ROOT / "watch/WatchPairProtocol.kt", ROOT / "tests/WatchPairTest.kt"],
                           check=True)
            subprocess.run([java, "-cp", out + os.pathsep + str(std),
                            "do_.linux.lindo.WatchRulesTestKt"], check=True)
            certificate = Path(out) / "test.p12"
            subprocess.run([home / "bin/keytool", "-genkeypair", "-alias", "fixture",
                            "-storetype", "PKCS12", "-keystore", certificate, "-storepass", "mock-only",
                            "-keyalg", "EC", "-groupname", "secp256r1", "-validity", "1",
                            "-dname", "CN=Local Test"], check=True)
            subprocess.run([java, "-cp", out + os.pathsep + str(std),
                            "do_.linux.lindo.WatchPairTestKt", certificate], check=True, timeout=50)


if __name__ == "__main__":
    unittest.main()
