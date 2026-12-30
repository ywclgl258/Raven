"""Exercise the install check without an Android device."""
from hashlib import sha256
import importlib.util
from pathlib import Path
import tempfile
import unittest
from unittest.mock import Mock, patch

spec = importlib.util.spec_from_file_location("upgrade", Path(__file__).parents[1] / "verify-v2-upgrade.py")
upgrade = importlib.util.module_from_spec(spec)
spec.loader.exec_module(upgrade)


class InstalledPackageTest(unittest.TestCase):
    def setUp(self):
        temp = tempfile.TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        self.apk = Path(temp.name) / "app.apk"
        self.apk.write_bytes(b"fixture")
        self.digest = sha256(self.apk.read_bytes()).hexdigest()

    def install(self, checksum, payload=None):
        device = Mock()
        path = "/data/app/test/base.apk"

        def run(*args, **kwargs):
            return {
                ("shell", "pm", "list", "packages", "test"): "",
                ("install", "-t", self.apk): "Success",
                ("shell", "pm", "path", "test"): "package:" + path,
                ("shell", "sha256sum", path): checksum,
            }[args]

        device.target = ["adb", "-s", "emulator-5564"]
        device.run.side_effect = run
        with patch.object(upgrade.sp, "check_output", return_value=payload) as readback:
            try:
                upgrade.install(device, self.apk, "test", self.digest)
            finally:
                if payload is None:
                    readback.assert_not_called()
                else:
                    readback.assert_called_once_with(
                        [*device.target, "shell", "-T", "run-as", "test", "cat", path], timeout=120)
        device.check_offline.assert_called()

    def test_device_digest_is_authoritative(self):
        self.install(self.digest + "  /data/app/test/base.apk")
        with self.assertRaisesRegex(RuntimeError, "APK mismatch"):
            self.install("0" * 64 + "  /data/app/test/base.apk")

    def test_no_digest_requires_exact_complete_transfer(self):
        self.install("", b"fixture")
        with self.assertRaisesRegex(RuntimeError, "size mismatch"):
            self.install("", b"fix")
        with self.assertRaisesRegex(RuntimeError, "APK mismatch"):
            self.install("", b"changed")


if __name__ == "__main__":
    unittest.main()
