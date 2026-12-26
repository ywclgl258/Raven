import json
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path

SCRIPT = Path(__file__).resolve().parent.parent / "publish_windows.py"


def run_publish(artifact: Path, web_root: Path, state_dir: Path, version_name: str, version_code: int, base_url: str = "https://updates.example", notes: str = "", keep_previous: int = 1):
    cmd = [
        sys.executable,
        str(SCRIPT),
        "--artifact", str(artifact),
        "--version-name", version_name,
        "--version-code", str(version_code),
        "--web-root", str(web_root),
        "--state-dir", str(state_dir),
        "--base-url", base_url,
        "--release-notes", notes,
        "--keep-previous", str(keep_previous),
    ]
    return subprocess.run(cmd, capture_output=True, text=True, check=False)


class PublishWindowsTests(unittest.TestCase):
    def test_publish_upgrade_idempotency_and_pruning(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            web_root = root / "web"
            state_dir = root / "state"

            v1 = root / "Raven-2.0.0.msi"
            v1.write_bytes(b"msi-payload-v1")
            res1 = run_publish(v1, web_root, state_dir, "2.0.0", 200, notes="Initial v2")
            self.assertEqual(res1.returncode, 0, res1.stderr)
            s1 = json.loads(res1.stdout)
            self.assertFalse(s1["idempotent"])
            self.assertEqual(s1["platform"], "windows-x64")

            # Idempotent retry succeeds without duplicating history
            res1_retry = run_publish(v1, web_root, state_dir, "2.0.0", 200, notes="Initial v2")
            self.assertEqual(res1_retry.returncode, 0, res1_retry.stderr)
            self.assertTrue(json.loads(res1_retry.stdout)["idempotent"])

            # Upgrade v2 and v3 -> keep_previous=1 prunes v1
            v2 = root / "Raven-2.0.1.zip"
            v2.write_bytes(b"zip-payload-v2")
            res2 = run_publish(v2, web_root, state_dir, "2.0.1", 201, notes="Bug fixes")
            self.assertEqual(res2.returncode, 0, res2.stderr)

            v3 = root / "Raven-2.1.0.msi"
            v3.write_bytes(b"msi-payload-v3")
            res3 = run_publish(v3, web_root, state_dir, "2.1.0", 210, notes="Minor release")
            self.assertEqual(res3.returncode, 0, res3.stderr)
            s3 = json.loads(res3.stdout)
            self.assertEqual(len(s3["prunedAssets"]), 1)
            self.assertIn("9000200-Raven-2.0.0.msi", s3["prunedAssets"][0])

            manifest = json.loads((web_root / "raven/releases/windows/latest.json").read_text(encoding="utf-8"))
            self.assertEqual(manifest["versionName"], "2.1.0")
            self.assertEqual([h["versionName"] for h in manifest["history"]], ["2.0.1", "2.0.0"])

    def test_rejects_downgrade_tamper_extension_and_http(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            web_root = root / "web"
            state_dir = root / "state"

            good = root / "Raven-2.0.0.msi"
            good.write_bytes(b"original-bytes")
            self.assertEqual(run_publish(good, web_root, state_dir, "2.0.0", 200).returncode, 0)

            # Same version, different bytes
            tampered = root / "Raven-2.0.0.msi"
            tampered.write_bytes(b"tampered-bytes")
            self.assertEqual(run_publish(tampered, web_root, state_dir, "2.0.0", 200).returncode, 2)

            # Downgrade
            self.assertEqual(run_publish(good, web_root, state_dir, "1.9.9", 199).returncode, 2)

            # Invalid extension
            bad_ext = root / "Raven-2.0.1.exe"
            bad_ext.write_bytes(b"not-allowed")
            self.assertEqual(run_publish(bad_ext, web_root, state_dir, "2.0.1", 201).returncode, 2)

            # Non-HTTPS base_url
            ok_zip = root / "Raven-2.0.1.zip"
            ok_zip.write_bytes(b"zip-bytes")
            self.assertEqual(
                run_publish(ok_zip, web_root, state_dir, "2.0.1", 201, base_url="http://updates.example").returncode,
                2,
            )


if __name__ == "__main__":
    unittest.main()
