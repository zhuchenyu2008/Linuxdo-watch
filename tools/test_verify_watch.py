"""The verifier must reject incomplete Android test results."""
import unittest
from pathlib import Path
from unittest.mock import patch
from verify_watch import main, verify_read

RECORD = (Path(__file__).resolve().parents[1] / "docs/verification.md").read_text("utf-8").split(
    "```text\n", 1)[1].split("```", 1)[0]


class ReadVerification(unittest.TestCase):
    @patch("sys.argv", ["verify_watch.py", "--compile"])
    @patch("verify_watch.watch")
    def test_compile_only_does_not_open_the_reader(self, watch):
        adb = watch.return_value
        adb.return_value = "Success"
        main()
        adb.assert_called_once_with("shell", "cmd", "package", "compile", "-m", "speed",
                                    "-f", "dev.linuxdo.watch", wait=300)
        adb.return_value = "Failure"
        with self.assertRaises(SystemExit):
            main()

    def test_device_record(self):
        self.assertTrue(verify_read(RECORD))
        self.assertTrue(verify_read(
            (Path(__file__).resolve().parents[1] / "docs/round-ui.md").read_text("utf-8")))

    def test_fail_closed(self):
        for before, after in [
            ("wifi=true", "wifi=false"), ("bound=true", "bound=false"), ("bits=32", "bits=64"),
            ("ech=true", "ech=false"), ("dns.alidns.com", ""), ('"challenge":false', '"challenge":true'),
            ('"detail":200', '"detail":403'), ("chars=142", "chars=0"), ("replies=19", "replies=0"),
            ("op=list", "op=wait"), ("op=layout", "op=wait"), ("466x466", "1080x1920"),
        ]:
            with self.subTest(condition=before):
                self.assertFalse(verify_read(RECORD.replace(before, after)))


if __name__ == "__main__":
    unittest.main()
