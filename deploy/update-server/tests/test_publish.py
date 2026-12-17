#!/usr/bin/env python3
"""Publication gate tests for ``publish.py``.

Run from the repository root::

    python -m unittest discover -s deploy/update-server/tests -v

Offline checks cover release inputs, website fields, the publication sequence, retry,
immutability and retention without an Android SDK.

* :class:`RealApkValidationTests` — runs the *official* ``aapt2`` / ``apksigner`` validators against
  the APKs Gradle already produced, proving a plain ZIP, a debug build, a version mismatch and a
  foreign certificate are all rejected while the genuine release APK is accepted.

Nothing here touches a deployed web root: every test works under ``tempfile.mkdtemp()``.
"""

from __future__ import annotations

import argparse
import base64
import hashlib
from http.server import BaseHTTPRequestHandler, HTTPServer
import json
import os
from pathlib import Path
import re
import shutil
import subprocess
import sys
import zipfile
import tempfile
from threading import Thread
import unittest

import support

REPO_ROOT = Path(__file__).resolve().parents[3]
RELEASE_PROPERTIES = REPO_ROOT / "release.properties"
RELEASE_APK = REPO_ROOT / "app" / "build" / "outputs" / "apk" / "release" / "app-release.apk"
DEBUG_APK = REPO_ROOT / "app" / "build" / "outputs" / "apk" / "debug" / "app-debug.apk"
BUILD_TOOLS = Path(os.environ.get("RAVEN_TEST_BUILD_TOOLS", r"D:\Android\Sdk\build-tools\36.0.0"))
POWERSHELL = shutil.which("pwsh") or shutil.which("powershell")


def make_args(apk: Path, web_root: Path, properties: Path, **overrides) -> argparse.Namespace:
    values = {
        "apk": apk,
        "release_properties": properties,
        "web_root": web_root,
        "base_url": "https://update.example.invalid/raven/releases",
        "release_notes": "",
        "expected_package": support.DEFAULT_PACKAGE_NAME,
        "state_dir": None,
        "keep_previous": support.DEFAULT_KEEP_PREVIOUS,
        "apksigner": None,
        "aapt2": None,
    }
    values.update(overrides)
    return argparse.Namespace(**values)


class Workspace:
    """Temporary web root plus a matching external state dir, removed on teardown."""

    def __init__(self) -> None:
        self._root = tempfile.TemporaryDirectory(prefix="raven-publish-")
        base = Path(self._root.name)
        self.web_root = base / "public"
        self.staging = base / "staging"
        self.staging.mkdir(parents=True)
        self.web_root.mkdir(parents=True)

    def apk(self, *, seed: int = 1, size: int = 4096) -> Path:
        path = self.staging / f"apk-{seed}-{size}.apk"
        support.make_zip_apk(path, seed=seed, size=size)
        return path

    def properties(self, *, version_name: str, version_code: int) -> Path:
        return support.write_properties(
            self.staging, version_name=version_name, version_code=version_code
        )

    def manifest(self) -> dict:
        return support.read_manifest(self.web_root)

    def assets(self) -> list[str]:
        return support.asset_names(self.web_root)

    def cleanup(self) -> None:
        self._root.cleanup()


class ToolOutputTests(unittest.TestCase):
    def test_android_tool_output_uses_utf8(self):
        command = [sys.executable, "-c", "import sys;sys.stdout.buffer.write(bytes.fromhex('e6b8a1e9b8a6'))"]
        self.assertEqual("渡鸦", support.publisher._run_checked(command, what="test"))

    def test_malformed_tool_output_is_a_controlled_failure(self):
        command = [sys.executable, "-c", "import sys;sys.stderr.buffer.write(bytes([255]))"]
        with self.assertRaises(support.publisher.SignatureError):
            support.publisher._run_checked(command, what="test")


class StructureTests(unittest.TestCase):
    """Ordering, retention, locking and version rules — no SDK dependency."""

    def setUp(self) -> None:
        self.ws = Workspace()
        self.checker = support.stub_checker()

    def tearDown(self) -> None:
        self.ws.cleanup()

    def publish(self, apk: Path, properties: Path, **overrides) -> dict:
        args = make_args(apk, self.ws.web_root, properties, **overrides)
        return support.publisher.publish(args, apk_checker=self.checker, toolchain=None)

    def test_first_publish_writes_asset_then_manifest(self) -> None:
        apk = self.ws.apk(seed=1)
        result = self.publish(apk, self.ws.properties(version_name="0.9.1", version_code=14))

        manifest = self.ws.manifest()
        self.assertEqual(9000014, manifest["id"])
        self.assertEqual("v0.9.1", manifest["tag_name"])
        self.assertEqual(["9000014"], self.ws.assets())
        asset = manifest["assets"][0]
        self.assertEqual("sha256:" + result["sha256"], asset["digest"])
        self.assertEqual(result["size"], asset["size"])
        self.assertEqual("https://update.example.invalid/raven/releases/assets/9000014", asset["browser_download_url"])
        # Manifest must be written only after the asset exists.
        self.assertTrue((self.ws.web_root / "raven/releases/assets/9000014").is_file())

    def test_manifest_keeps_public_notes_across_retries_and_asset_pruning(self) -> None:
        for version in (1, 2, 2, 3, 4):
            self.publish(
                self.ws.apk(seed=version), self.ws.properties(version_name=f"1.0.{version}", version_code=version),
                release_notes=f"优化 {version}", keep_previous=0,
            )
        self.assertEqual(
            [{"tag_name": f"v1.0.{version}", "body": f"优化 {version}"} for version in (3, 2, 1)],
            self.ws.manifest()["history"],
        )
        self.assertNotIn("9000001", self.ws.assets())

    def test_notes_budget_keeps_newest_versions_without_oversizing_next_manifest(self) -> None:
        previous = {"tag_name": "v1.1.0", "body": "最新",
                    "history": [{"tag_name": f"v1.0.{v}", "body": "字" * 8000} for v in range(40, 0, -1)]}
        manifest = {"tag_name": "v1.2.0", "body": "更" * 8000}
        manifest["history"] = support.publisher._release_notes_history(manifest, previous)
        self.assertEqual("v1.1.0", manifest["history"][0]["tag_name"])
        self.assertLess(len(manifest["history"]), 41)
        encoded = json.dumps(manifest, ensure_ascii=False, indent=2).encode("utf-8") + b"\n"
        self.assertLessEqual(len(encoded), support.publisher.MAX_MANIFEST_BYTES)

    def test_manifest_write_failure_leaves_previous_release_servable(self) -> None:
        first = self.ws.apk(seed=1)
        self.publish(first, self.ws.properties(version_name="1.0.0", version_code=10))
        previous_manifest = self.ws.manifest()
        previous_asset = self.ws.assets()

        second = self.ws.apk(seed=2)
        properties = self.ws.properties(version_name="1.0.1", version_code=11)

        def failing_writer(path: Path, value: object) -> None:
            raise OSError("injected manifest write failure")

        args = make_args(second, self.ws.web_root, properties)
        with self.assertRaises(OSError):
            support.publisher.publish(args, apk_checker=self.checker, write_manifest=failing_writer)

        # Old manifest still points at the old asset, and that asset is still on disk.
        self.assertEqual(previous_manifest, self.ws.manifest())
        for name in previous_asset:
            self.assertTrue((self.ws.web_root / "raven/releases/assets" / name).is_file())
        self.assertTrue(set(previous_asset).issubset(set(self.ws.assets())))
        # The half-published asset is an inert orphan: never referenced by the live manifest.
        referenced = str(self.ws.manifest()["assets"][0]["id"])
        self.assertNotEqual("9000011", referenced)

    def test_failed_publish_does_not_consume_retention_window(self) -> None:
        self.publish(self.ws.apk(seed=1), self.ws.properties(version_name="8.1.0", version_code=510))
        failed = self.ws.apk(seed=2)

        def failing_writer(path: Path, value: object) -> None:
            raise OSError("injected manifest write failure")

        failed_args = make_args(
            failed, self.ws.web_root, self.ws.properties(version_name="8.1.1", version_code=511)
        )
        with self.assertRaises(OSError):
            support.publisher.publish(
                failed_args, apk_checker=self.checker, write_manifest=failing_writer
            )

        # keep_previous=1: the live manifest's asset must survive, and the failed publication
        # must neither claim that slot nor keep its own orphan asset alive.
        self.publish(
            self.ws.apk(seed=3),
            self.ws.properties(version_name="8.1.2", version_code=512),
            keep_previous=1,
        )
        assets = self.ws.assets()
        self.assertIn("9000510", assets, "asset referenced by the live previous manifest")
        self.assertIn("9000512", assets)
        self.assertNotIn("9000511", assets, "failed publication is an inert orphan")

    def test_previous_asset_retained_after_successful_swap(self) -> None:
        first = self.ws.apk(seed=1)
        self.publish(first, self.ws.properties(version_name="1.0.0", version_code=10))
        second = self.ws.apk(seed=2)
        self.publish(second, self.ws.properties(version_name="1.0.1", version_code=11))

        manifest = self.ws.manifest()
        self.assertEqual(9000011, manifest["id"])
        # A client holding the older manifest can still download its asset.
        self.assertIn("9000010", self.ws.assets())
        self.assertIn("9000011", self.ws.assets())

    def test_stale_asset_pruned_beyond_grace_window(self) -> None:
        for code, seed in ((11, 11), (12, 12), (13, 13), (14, 14)):
            self.publish(
                self.ws.apk(seed=seed),
                self.ws.properties(version_name=f"1.0.{code - 10}", version_code=code),
            )
        assets = self.ws.assets()
        self.assertIn("9000014", assets)
        self.assertIn("9000013", assets, "previous release must survive for clients on the old manifest")
        self.assertIn("9000012", assets, "release inside the grace window must survive")
        self.assertNotIn("9000011", assets, "release older than the retention window must be pruned")

    def test_republish_same_version_with_different_bytes_is_rejected(self) -> None:
        original = self.ws.apk(seed=1)
        self.publish(original, self.ws.properties(version_name="1.2.0", version_code=20))
        tampered = self.ws.apk(seed=99)
        properties = self.ws.properties(version_name="1.2.0", version_code=20)

        with self.assertRaises(support.PublishError) as caught:
            self.publish(tampered, properties)
        self.assertIn("已存在且内容不同", str(caught.exception))
        # Channel untouched.
        self.assertEqual(9000020, self.ws.manifest()["id"])
        self.assertEqual(
            support.file_sha256(self.ws.web_root / "raven/releases/assets/9000020"),
            support.file_sha256(original),
        )

    def test_republish_identical_same_version_is_idempotent(self) -> None:
        apk = self.ws.apk(seed=1)
        properties = self.ws.properties(version_name="1.3.0", version_code=30)
        self.publish(apk, properties)
        digest_before = support.file_sha256(self.ws.web_root / "raven/releases/assets/9000030")
        stat_before = (self.ws.web_root / "raven/releases/assets/9000030").stat().st_mtime_ns

        again = self.publish(apk, properties)
        self.assertTrue(again["idempotent"])
        self.assertEqual(digest_before, support.file_sha256(self.ws.web_root / "raven/releases/assets/9000030"))
        self.assertEqual(stat_before, (self.ws.web_root / "raven/releases/assets/9000030").stat().st_mtime_ns)

    def test_version_code_must_strictly_increase(self) -> None:
        self.publish(self.ws.apk(seed=1), self.ws.properties(version_name="2.0.0", version_code=40))
        with self.assertRaises(support.PublishError) as caught:
            self.publish(self.ws.apk(seed=2), self.ws.properties(version_name="2.0.1", version_code=39))
        self.assertIn("严格递增", str(caught.exception))

    def test_version_name_cannot_regress(self) -> None:
        self.publish(self.ws.apk(seed=1), self.ws.properties(version_name="2.5.0", version_code=50))
        with self.assertRaises(support.PublishError) as caught:
            self.publish(self.ws.apk(seed=2), self.ws.properties(version_name="2.4.9", version_code=51))
        self.assertIn("不得回退", str(caught.exception))

    def test_same_version_code_cannot_be_renamed(self) -> None:
        self.publish(self.ws.apk(seed=1), self.ws.properties(version_name="3.0.0", version_code=60))
        with self.assertRaises(support.PublishError) as caught:
            self.publish(self.ws.apk(seed=1), self.ws.properties(version_name="3.0.1", version_code=60))
        self.assertIn("不能改名", str(caught.exception))

    def test_official_certificate_is_enforced_even_with_stub(self) -> None:
        apk = self.ws.apk(seed=1)
        properties = support.write_properties(
            self.ws.staging, version_name="4.0.0", version_code=70, certificate="B" * 64
        )
        with self.assertRaises(support.SignatureError):
            self.publish(apk, properties)

    def test_concurrent_publish_is_refused(self) -> None:
        lock = support.publisher.PublishLock(self.ws.web_root.parent / ".raven-update-state" / "publish.lock")
        with lock:
            with self.assertRaises(support.PublishError) as caught:
                self.publish(self.ws.apk(seed=1), self.ws.properties(version_name="5.0.0", version_code=80))
        self.assertIn("发布锁", str(caught.exception))

    def test_oversized_published_manifest_is_refused(self) -> None:
        latest = self.ws.web_root / "raven" / "releases" / "latest"
        latest.parent.mkdir(parents=True, exist_ok=True)
        latest.write_text("x" * (support.publisher.MAX_MANIFEST_BYTES + 1), encoding="utf-8")
        with self.assertRaises(support.PublishError) as caught:
            self.publish(self.ws.apk(seed=1), self.ws.properties(version_name="6.0.0", version_code=90))
        self.assertIn("体积异常", str(caught.exception))

    def test_symlinked_asset_is_refused(self) -> None:
        assets = self.ws.web_root / "raven" / "releases" / "assets"
        assets.mkdir(parents=True, exist_ok=True)
        target = self.ws.staging / "elsewhere.bin"
        target.write_bytes(b"x")
        link = assets / "9000100"
        os.symlink(target, link)
        with self.assertRaises(support.PublishError) as caught:
            self.publish(self.ws.apk(seed=1), self.ws.properties(version_name="7.0.0", version_code=100))
        self.assertIn("不是普通文件", str(caught.exception))

    def test_legacy_state_without_history_still_retains_previous_asset(self) -> None:
        """A manifest published before the history ledger existed must not lose its asset."""
        first = self.ws.apk(seed=1)
        self.publish(first, self.ws.properties(version_name="9.0.0", version_code=300))
        # Simulate an operator/older publisher who left no history ledger behind.
        for entry in (self.ws.web_root.parent / ".raven-update-state").glob("publish-history.json"):
            entry.unlink()

        self.publish(self.ws.apk(seed=2), self.ws.properties(version_name="9.0.1", version_code=301))
        self.assertEqual(9000301, self.ws.manifest()["id"])
        self.assertIn("9000300", self.ws.assets(), "package referenced by the previously fetched manifest")
        self.assertIn("9000301", self.ws.assets())

    def test_release_notes_change_rewrites_manifest_but_not_asset(self) -> None:
        apk = self.ws.apk(seed=1)
        properties = self.ws.properties(version_name="9.1.0", version_code=310)
        self.publish(apk, properties, release_notes="第一次说明")
        asset = self.ws.web_root / "raven/releases/assets/9000310"
        digest_before = support.file_sha256(asset)

        self.publish(apk, properties, release_notes="更新后的说明")
        self.assertEqual("更新后的说明", self.ws.manifest()["body"])
        self.assertEqual(digest_before, support.file_sha256(asset))

    def test_keep_previous_one_prunes_older_releases(self) -> None:
        for code in (401, 402, 403):
            self.publish(
                self.ws.apk(seed=code),
                self.ws.properties(version_name=f"9.4.{code - 400}", version_code=code),
                keep_previous=1,
            )
        assets = self.ws.assets()
        self.assertIn("9000403", assets)
        self.assertIn("9000402", assets)
        self.assertNotIn("9000401", assets)

    def test_manifest_with_unparseable_tag_is_refused(self) -> None:
        latest = self.ws.web_root / "raven" / "releases" / "latest"
        latest.parent.mkdir(parents=True, exist_ok=True)
        latest.write_text(json.dumps({"id": 9000001, "tag_name": "nightly", "assets": []}), encoding="utf-8")
        with self.assertRaises(support.PublishError) as caught:
            self.publish(self.ws.apk(seed=1), self.ws.properties(version_name="9.5.0", version_code=410))
        self.assertIn("无法解析", str(caught.exception))

    def test_same_version_name_with_higher_code_is_refused(self) -> None:
        self.publish(self.ws.apk(seed=1), self.ws.properties(version_name="9.6.0", version_code=420))
        with self.assertRaises(support.PublishError) as caught:
            self.publish(self.ws.apk(seed=2), self.ws.properties(version_name="9.6.0", version_code=421))
        self.assertIn("同步递增 versionName", str(caught.exception))

    def test_legacy_two_component_manifest_still_compares_as_equal(self) -> None:
        self.publish(self.ws.apk(seed=1), self.ws.properties(version_name="9.7.0", version_code=430))
        latest = self.ws.web_root / "raven/releases/latest"
        support.publisher.atomic_json(latest, dict(self.ws.manifest(), tag_name="v9.7"))
        with self.assertRaises(support.PublishError):
            self.publish(self.ws.apk(seed=2), self.ws.properties(version_name="9.7.0", version_code=431))
        # 9.7.1 is a genuine increase, accepted.
        self.publish(self.ws.apk(seed=2), self.ws.properties(version_name="9.7.1", version_code=431))
        self.assertEqual("v9.7.1", self.ws.manifest()["tag_name"])

    def test_crash_leftover_part_files_are_cleaned(self) -> None:
        assets = self.ws.web_root / "raven" / "releases" / "assets"
        assets.mkdir(parents=True, exist_ok=True)
        (assets / ".9000200.deadbeef.part").write_bytes(b"partial")
        self.publish(self.ws.apk(seed=1), self.ws.properties(version_name="8.0.0", version_code=200))
        self.assertEqual(["9000200"], self.ws.assets())

    def test_new_release_requires_canonical_android_version(self) -> None:
        apk = self.ws.apk()
        properties = self.ws.properties(version_name="0.9.13", version_code=26)
        for field, values in {
            "versionName": ["0.9", "v0.9.13", "0.09.13", "0.9.13-rc.1", "0.9.13+build", "2147483648.0.0"],
            "versionCode": ["0", "+26", "026", "2_6", "2147483648"],
        }.items():
            original = properties.read_text(encoding="utf-8")
            for invalid in values:
                with self.subTest(field=field, invalid=invalid):
                    properties.write_text(re.sub(rf"(?m)^{field}=.*$", f"{field}={invalid}", original), encoding="utf-8")
                    with self.assertRaisesRegex(support.PublishError, field):
                        self.publish(apk, properties)
            properties.write_text(original, encoding="utf-8")
        with properties.open("a", encoding="utf-8") as output:
            output.write("versionName=0.9.14\n")
        with self.assertRaisesRegex(support.PublishError, "versionName"):
            self.publish(apk, properties)
        self.assertFalse((self.ws.web_root / "raven").exists())

    def test_failed_validation_does_not_create_state_dir_or_lock_under_root(self) -> None:
        apk = self.ws.apk(seed=1)
        properties = self.ws.properties(version_name="0.9.13", version_code=26)
        with tempfile.TemporaryDirectory(prefix="raven-empty-") as empty_root:
            web_root = Path(empty_root) / "public"
            web_root.mkdir()
            args = make_args(
                apk,
                web_root,
                properties,
                apksigner=str(Path(empty_root) / "missing-apksigner"),
                aapt2=str(Path(empty_root) / "missing-aapt2"),
            )
            with self.assertRaises(support.PublishError):
                support.publisher.publish(args)
            written_files = [path for path in Path(empty_root).rglob("*") if path.is_file()]
            self.assertEqual([], written_files)


class WebsitePublishTests(unittest.TestCase):
    def setUp(self) -> None:
        self.ws = Workspace()
        self.addCleanup(self.ws.cleanup)
        self.site = self.ws.staging.parent / "site"
        self.checker = support.stub_checker()
        self.script = "console.log('Raven')"
        self.asset = b"fixture webp bytes"
        self.asset_responses = {"/assets/hero.webp": (200, "image/webp", self.asset)}
        self.policy = self.csp(self.script)

        class SiteHandler(BaseHTTPRequestHandler):
            def do_HEAD(handler):
                handler.send_response(200 if handler.path == "/" else 404)
                handler.send_header("Content-Type", "text/html")
                handler.send_header("Content-Security-Policy", self.policy)
                handler.end_headers()

            def do_GET(handler):
                code, mime, body = self.asset_responses.get(handler.path, (404, "", b""))
                handler.send_response(code)
                handler.send_header("Content-Type", mime)
                handler.end_headers()
                handler.wfile.write(body)

            def log_message(handler, *args):
                pass

        server = HTTPServer(("127.0.0.1", 0), SiteHandler)
        thread = Thread(target=server.serve_forever, kwargs={"poll_interval": 0.01}, daemon=True)
        self.addCleanup(server.server_close)
        self.addCleanup(thread.join)
        self.addCleanup(server.shutdown)
        thread.start()
        self.origin = f"http://127.0.0.1:{server.server_port}"

    @staticmethod
    def csp(*scripts: str) -> str:
        hashes = " ".join(
            f"'sha256-{base64.b64encode(hashlib.sha256(script.encode()).digest()).decode()}'"
            for script in scripts
        )
        return f"default-src 'none'; style-src 'unsafe-inline'; img-src 'self'; connect-src 'self'; script-src {hashes}"

    def release(self, version_name: str, version_code: int) -> argparse.Namespace:
        apk = self.ws.apk(seed=version_code)
        inputs = self.ws.staging / version_name
        inputs.mkdir()
        properties = support.write_properties(inputs, version_name=version_name, version_code=version_code)
        page = inputs / "index.html"
        page.write_text(
            f'<html>Raven v{version_name}<img src="./assets/hero.webp"><script>{self.script}</script></html>\n',
            encoding="utf-8",
        )
        assets = inputs / "website-assets.json"
        assets.write_text(
            json.dumps({"hero.webp": {"size": len(self.asset), "sha256": hashlib.sha256(self.asset).hexdigest()}}),
            encoding="utf-8",
        )
        return make_args(
            apk, self.ws.web_root, properties, site_root=self.site, site_page=page,
            site_origin=self.origin, site_assets=assets,
            expected_sha256=support.file_sha256(apk), keep_previous=1,
        )

    def publish(self, args: argparse.Namespace, **overrides) -> dict:
        return support.publisher.publish(args, **{"apk_checker": self.checker, **overrides})

    def test_publishes_verified_snapshot_after_original_input_changes(self) -> None:
        args = self.release("1.0.0", 10)
        verified_bytes = args.apk.read_bytes()

        def verify_then_replace_source(snapshot: Path, **options) -> support.ApkIdentity:
            self.assertNotEqual(args.apk, snapshot)
            if os.name == "posix":
                self.assertEqual(0, snapshot.parent.stat().st_mode & 0o077)
            identity = self.checker(snapshot, **options)
            args.apk.write_bytes(b"a different input after verification")
            return identity

        self.publish(args, apk_checker=verify_then_replace_source)
        self.assertEqual(verified_bytes, (self.site / "download/Raven-v1.0.0-release.apk").read_bytes())
        self.assertEqual(verified_bytes, (self.ws.web_root / "raven/releases/assets/9000010").read_bytes())
        self.assertEqual(f"sha256:{args.expected_sha256}", self.ws.manifest()["assets"][0]["digest"])

    def test_oversized_input_is_refused_before_any_publication(self) -> None:
        args = self.release("1.0.0", 10)
        oversized = args.apk.with_name("oversized.apk")
        with zipfile.ZipFile(oversized, "w", compression=zipfile.ZIP_STORED) as archive:
            archive.writestr("assets/payload.bin", bytes(support.publisher.MAX_APK_BYTES + 1))
        args.apk = oversized
        args.expected_sha256 = "0" * 64
        with self.assertRaisesRegex(support.PublishError, "大小须介于"):
            self.publish(args)
        self.assertFalse((self.site / "download").exists())
        self.assertFalse((self.ws.web_root / "raven").exists())
        oversized.unlink()

    def test_upload_digest_mismatch_never_advances_either_channel(self) -> None:
        args = self.release("1.0.0", 10)
        args.expected_sha256 = "0" * 64
        with self.assertRaisesRegex(support.PublishError, "本地验签"):
            self.publish(args)
        self.assertFalse(self.site.exists())
        self.assertFalse((self.ws.web_root / "raven").exists())

    def test_live_website_preflight_keeps_old_page_and_latest_on_mismatch(self) -> None:
        old_script = self.script
        self.publish(self.release("1.0.0", 10))
        latest = self.ws.web_root / "raven/releases/latest"
        index = self.site / "index.html"
        previous = (latest.read_bytes(), index.read_bytes())

        self.script = "console.log('Raven 1.0.1')"
        new = self.release("1.0.1", 11)
        allowed = self.csp(old_script, self.script)
        asset_path = "/assets/hero.webp"
        valid_asset = self.asset_responses[asset_path]
        for policy, asset, error in (
            (self.csp(old_script), valid_asset, "CSP"),
            (allowed + "; script-src-elem 'none'", valid_asset, "CSP"),
            (allowed + ", script-src 'none'", valid_asset, "CSP"),
            (allowed, (404, "image/webp", b""), "hero.webp"),
            (allowed, (200, "text/html", self.asset), "hero.webp"),
            (allowed, (200, "image/webp", b"stale asset"), "hero.webp"),
        ):
            with self.subTest(policy=policy, asset=asset):
                self.policy = policy
                self.asset_responses[asset_path] = asset
                with self.assertRaisesRegex(support.PublishError, error):
                    self.publish(new)
                self.assertEqual(previous, (latest.read_bytes(), index.read_bytes()))
                self.assertEqual(["9000010"], self.ws.assets())
                self.assertFalse((self.site / "download/Raven-v1.0.1-release.apk").exists())
                self.assertFalse((self.ws.web_root.parent / ".raven-update-state/pending-site-release.json").exists())

        self.policy = allowed
        self.asset_responses[asset_path] = valid_asset
        self.publish(new)
        self.assertEqual("v1.0.1", self.ws.manifest()["tag_name"])
        self.assertEqual(new.site_page.read_text(encoding="utf-8"), index.read_text(encoding="utf-8"))

    def test_repository_website_matches_the_preflight_contract(self) -> None:
        website = REPO_ROOT / "deploy/website"
        self.policy = re.search(
            r'add_header Content-Security-Policy "([^"]+)"',
            (website / "nginx-raven-website.conf").read_text(encoding="utf-8"),
        ).group(1)
        assets = {}
        for path in (website / "assets").iterdir():
            body = path.read_bytes()
            self.asset_responses[f"/assets/{path.name}"] = (200, f"image/{path.suffix[1:]}", body)
            assets[path.name] = {"size": len(body), "sha256": hashlib.sha256(body).hexdigest()}
        manifest = self.ws.staging / "website-assets.json"
        manifest.write_text(json.dumps(assets), encoding="utf-8")
        support.publisher._verify_website((website / "index.html").read_text(encoding="utf-8"), self.origin, manifest)

    def test_retry_after_interruption_before_and_after_manifest_swap(self) -> None:
        self.publish(self.release("1.0.0", 10))
        history = self.ws.web_root.parent / ".raven-update-state/publish-history.json"
        history.unlink()  # Older publishers may have left only latest and its asset.
        old_site_asset = self.site / "download/Raven-v1.0.0-release.apk"
        old_bytes = old_site_asset.read_bytes()
        new = self.release("1.0.1", 11)
        new_site_asset = self.site / "download/Raven-v1.0.1-release.apk"
        new_update_asset = self.ws.web_root / "raven/releases/assets/9000011"
        site_index = self.site / "index.html"

        def interrupt_before_swap(path: Path, manifest: dict) -> None:
            self.assertEqual(new.site_page.read_text(encoding="utf-8"), site_index.read_text(encoding="utf-8"))
            for asset in (new_site_asset, new_update_asset):
                self.assertEqual(new.expected_sha256, support.file_sha256(asset))
            raise OSError("interrupted before manifest swap")

        with self.assertRaisesRegex(OSError, "before manifest swap"):
            self.publish(new, write_manifest=interrupt_before_swap)
        self.assertEqual("v1.0.0", self.ws.manifest()["tag_name"])
        self.assertEqual(old_bytes, old_site_asset.read_bytes())
        self.assertIn("9000010", self.ws.assets())
        times = {path: path.stat().st_mtime_ns for path in (new_site_asset, new_update_asset, site_index)}
        with self.assertRaisesRegex(support.PublishError, "尚未完成"):
            self.publish(self.release("1.0.2", 12))

        def interrupt_after_swap(path: Path, manifest: dict) -> None:
            support.publisher.atomic_json(path, manifest)
            raise OSError("interrupted after manifest swap")

        with self.assertRaisesRegex(OSError, "after manifest swap"):
            self.publish(new, write_manifest=interrupt_after_swap)
        self.assertEqual("v1.0.1", self.ws.manifest()["tag_name"])
        self.publish(new)
        self.assertEqual(times, {path: path.stat().st_mtime_ns for path in times})
        self.assertEqual(["9000010", "9000011"], self.ws.assets())
        self.assertEqual(old_bytes, old_site_asset.read_bytes())

    def test_published_site_apk_cannot_be_replaced_with_different_bytes(self) -> None:
        args = self.release("1.0.0", 10)
        apk = self.site / "download/Raven-v1.0.0-release.apk"
        apk.parent.mkdir(parents=True)
        apk.write_bytes(b"already served bytes")
        with self.assertRaisesRegex(support.PublishError, "已存在且内容不同"):
            self.publish(args)
        self.assertEqual(b"already served bytes", apk.read_bytes())
        self.assertFalse((self.site / "index.html").exists())
        self.assertFalse((self.ws.web_root / "raven").exists())


@unittest.skipUnless(POWERSHELL, "PowerShell is required for script validation")
class PowerShellValidationTests(unittest.TestCase):
    def run_cases(self, cases: list[dict], invoke: str) -> None:
        command = r"""
            $ErrorActionPreference = 'Stop'
            $parseErrors = $null
            $ast = [System.Management.Automation.Language.Parser]::ParseFile(
                'deploy/release-to-vps.ps1', [ref]$null, [ref]$parseErrors
            )
            if ($parseErrors) { throw ($parseErrors | Out-String) }
            foreach ($definition in $ast.FindAll({
                param($node) $node -is [System.Management.Automation.Language.FunctionDefinitionAst]
            }, $false)) {
                . ([scriptblock]::Create($definition.Extent.Text))
            }
            foreach ($case in (Get-Content -LiteralPath $env:RAVEN_TEST_RELEASE_CASES -Raw -Encoding UTF8 | ConvertFrom-Json)) {
                $failure = ''
                try { __INVOKE__ } catch { $failure = $_.Exception.Message }
                if (($case.error -and -not $failure.Contains($case.error)) -or (-not $case.error -and $failure)) {
                    throw "Case '$($case.name)' expected '$($case.error)', got '$failure'"
                }
            }
        """.replace("__INVOKE__", invoke)
        with tempfile.TemporaryDirectory() as work:
            inputs = Path(work) / "cases.json"
            inputs.write_text(json.dumps(cases), encoding="utf-8")
            result = subprocess.run(
                [POWERSHELL, "-NoProfile", "-NonInteractive", "-Command", command], cwd=REPO_ROOT,
                env={**os.environ, "RAVEN_TEST_RELEASE_CASES": str(inputs)}, capture_output=True, timeout=10,
            )
        self.assertEqual(0, result.returncode, (result.stdout + result.stderr).decode("utf-8", errors="replace"))

    def test_website_checks_each_current_release_field(self) -> None:
        version = support.publisher.release_properties(RELEASE_PROPERTIES)["versionName"]
        tag = f"v{version}"
        stale = "v0.0.1"
        hash_value = hashlib.sha256(b"offline APK fixture").hexdigest()
        site = (REPO_ROOT / "deploy/website/index.html").read_text(encoding="utf-8")
        site, replacements = re.subn(r'(<code\b[^>]*\bclass="hash"[^>]*>)[0-9a-fA-F]{64}', rf"\g<1>{hash_value}", site)
        self.assertEqual(1, replacements)
        cases = [{"name": "current page", "html": site, "error": ""}]
        for old, new, error in (
            (f"ANDROID&nbsp; / &nbsp;{tag}", f"ANDROID&nbsp; / &nbsp;{stale}", "hero must display"),
            (f'{tag} ·', f'{stale} ·', "download section must display"),
            (f'release-version">{tag}<', f'release-version">{stale}<', "current changelog must display"),
            (f"/releases/tag/{tag}", f"/releases/tag/{stale}", "current changelog must link"),
            (f"/download/{tag}/Raven-{tag}", f"/download/{stale}/Raven-{stale}", "APK downloads must link"),
            (f"ywclgl258.us.ci/download/Raven-{tag}", f"ywclgl258.us.ci/download/Raven-{stale}", "APK downloads must link"),
            (f"/download/{tag}/SHA256SUMS.txt", f"/download/{stale}/SHA256SUMS.txt", "checksum download must link"),
            (hash_value, "0" * 64, "displays SHA-256"),
        ):
            self.assertIn(old, site)
            cases.append({"name": old, "html": site.replace(old, new, 1), "error": error})
        for case in cases:
            case.update(version=version, sha256=hash_value)
        self.run_cases(cases, "Assert-WebPage $case.html 'fixture' $case.version $case.sha256")

    def test_website_script_policy_can_keep_the_previous_hash_during_rollout(self) -> None:
        previous = "sha256-previous"
        current = "sha256-current"
        allowed = f"script-src '{previous}' '{current}'"
        self.run_cases([
            {"name": name, "policy": policy, "hash": current, "error": error}
            for name, policy, error in (
                ("both hashes", allowed, ""),
                ("old hash only", f"script-src '{previous}'", "CSP"),
                ("blocked by script-src-elem", f"{allowed}; script-src-elem 'none'", "CSP"),
                ("blocked by a second policy", f"{allowed}, script-src 'none'", "CSP"),
            )
        ], "Assert-WebsiteScriptPolicy $case.policy $case.hash 'fixture'")

    def test_version_and_manifest_validation_fail_closed(self) -> None:
        versions = [("0.9.13", "26", ""), ("0.9.13-rc.1", "26", "versionName"), ("0.9.13", "+26", "versionCode")]
        self.run_cases([
            {"name": version + "/" + code, "version": version, "code": code, "error": error}
            for version, code, error in versions
        ], "Assert-ReleaseVersion $case.version $case.code")

        digest = "a" * 64
        base = "https://example.invalid/releases"
        asset = {"id": 9000026, "name": "Raven-0.9.13-universal-release.apk", "size": 11,
                 "browser_download_url": f"{base}/assets/9000026", "digest": f"sha256:{digest}"}
        manifest = {"tag_name": "v0.9.13", "id": 9000026, "draft": False, "prerelease": False,
                    "html_url": f"{base}/latest", "body": f"Expected digest: sha256:{digest}", "assets": [asset]}
        cases = [{"name": "current manifest", "content": json.dumps(manifest), "error": ""}]
        for field, stale in (("digest", "sha256:" + "b" * 64), ("size", 12), ("browser_download_url", f"{base}/assets/9000025")):
            wrong = dict(manifest, assets=[dict(asset, **{field: stale})])
            cases.append({"name": field, "content": json.dumps(wrong), "error": "manifest asset does not match"})
        self.run_cases(cases, f"Assert-UpdateManifest $case.content '0.9.13' 9000026 11 '{digest}' '{base}'")


class RealApkValidationTests(unittest.TestCase):
    """Runs the official SDK validators against the APKs Gradle produced."""

    @classmethod
    def setUpClass(cls) -> None:
        cls.apksigner = BUILD_TOOLS / ("apksigner.bat" if os.name == "nt" else "apksigner")
        cls.aapt2 = BUILD_TOOLS / ("aapt2.exe" if os.name == "nt" else "aapt2")
        # Real-APK tests are opt-in by artifact presence: a fresh checkout without Gradle output
        # skips them instead of failing.
        if not RELEASE_PROPERTIES.is_file():
            raise unittest.SkipTest("release.properties is missing")
        if not RELEASE_APK.is_file():
            raise unittest.SkipTest("Gradle release APK missing; run :app:assembleRelease first")
        properties = support.publisher.release_properties(RELEASE_PROPERTIES)
        try:
            cls.version_code = int(properties["versionCode"])
        except (KeyError, ValueError):
            raise unittest.SkipTest("release.properties has no usable versionCode")
        cls.version_name = properties.get("versionName", "").strip()
        cls.cert_sha256 = properties.get("releaseCertificate", "").strip().replace(":", "").upper()
        if not cls.version_name or len(cls.cert_sha256) != 64:
            raise unittest.SkipTest("release.properties versionName/releaseCertificate is incomplete")
        try:
            cls.toolchain = support.publisher.resolve_toolchain(
                apksigner=str(cls.apksigner) if cls.apksigner.is_file() else None,
                aapt2=str(cls.aapt2) if cls.aapt2.is_file() else None,
            )
        except support.PublishError as error:
            raise unittest.SkipTest(f"Android SDK tools unavailable: {error}")

    def verify(self, apk: Path, **overrides):
        return support.publisher.verify_release_apk(apk, toolchain=self.toolchain, **overrides)

    def test_genuine_release_apk_is_accepted_with_all_three_schemes(self) -> None:
        identity = self.verify(
            RELEASE_APK,
            expected_version_code=self.version_code,
            expected_version_name=self.version_name,
            expected_cert_sha256=self.cert_sha256,
        )
        self.assertEqual("com.raven.app", identity.package_name)
        self.assertEqual(24, identity.min_sdk)
        self.assertEqual(("v1", "v2", "v3"), identity.schemes)
        self.assertEqual(self.cert_sha256, identity.cert_sha256)

    @unittest.skipUnless(os.name == "nt" and shutil.which("pwsh"), "Windows release dry-run")
    def test_dry_run_rejects_a_different_api23_certificate(self) -> None:
        with tempfile.TemporaryDirectory() as scratch:
            sdk = Path(scratch)
            build_tools = sdk / "build-tools" / "36.0.0"
            build_tools.mkdir(parents=True)
            shutil.copy2(self.toolchain.aapt2, build_tools / "aapt2.exe")
            (build_tools / "apksigner.bat").write_text(
                "@echo off\n"
                'if "%4"=="--min-sdk-version" goto v1\n'
                "echo Verified using v2 scheme: true\n"
                "echo Verified using v3 scheme: true\n"
                f"echo Signer #1 certificate SHA-256 digest: {self.cert_sha256}\n"
                "exit /b 0\n:v1\n"
                "echo Verified using v1 scheme: true\n"
                f"echo Signer #1 certificate SHA-256 digest: {'0' * 64}\n",
                encoding="ascii",
            )
            result = subprocess.run(
                ["pwsh", "-NoProfile", "-File", str(REPO_ROOT / "deploy/release-to-vps.ps1"),
                 "-Apk", str(RELEASE_APK), "-DryRun"],
                capture_output=True, env={**os.environ, "ANDROID_HOME": str(sdk)}, timeout=60,
            )
            self.assertNotEqual(0, result.returncode)
            self.assertIn(b"v1 certificate does not match releaseCertificate", result.stdout + result.stderr)

    def test_plain_zip_is_rejected(self) -> None:
        with tempfile.TemporaryDirectory() as directory:
            fake = Path(directory) / "not-an-apk.apk"
            support.make_zip_apk(fake, seed=7, size=512)
            with self.assertRaises(support.SignatureError):
                self.verify(
                    fake,
                    expected_version_code=self.version_code,
                    expected_version_name=self.version_name,
                )

    def test_debug_build_is_rejected(self) -> None:
        if not DEBUG_APK.is_file():
            self.skipTest("Gradle debug APK missing; run :app:assembleDebug first")
        with self.assertRaises(support.SignatureError) as caught:
            self.verify(
                DEBUG_APK,
                expected_version_code=self.version_code,
                expected_version_name=self.version_name,
                expected_cert_sha256=self.cert_sha256,
            )
        message = str(caught.exception)
        self.assertTrue("包名不符" in message or "证书指纹不符" in message, message)

    def test_version_mismatch_is_rejected(self) -> None:
        with self.assertRaises(support.SignatureError) as caught:
            self.verify(
                RELEASE_APK,
                expected_version_code=self.version_code - 1,
                expected_version_name=self.version_name,
            )
        self.assertIn("versionCode", str(caught.exception))

    def test_version_name_mismatch_is_rejected(self) -> None:
        with self.assertRaises(support.SignatureError) as caught:
            self.verify(
                RELEASE_APK,
                expected_version_code=self.version_code,
                expected_version_name=f"{self.version_name}-mismatch",
            )
        self.assertIn("versionName", str(caught.exception))

    def test_foreign_certificate_pin_is_rejected(self) -> None:
        with self.assertRaises(support.SignatureError) as caught:
            self.verify(
                RELEASE_APK,
                expected_version_code=self.version_code,
                expected_version_name=self.version_name,
                expected_cert_sha256="B" * 64,
            )
        self.assertIn("证书指纹不符", str(caught.exception))

    def test_tampered_apk_is_rejected(self) -> None:
        with tempfile.TemporaryDirectory() as directory:
            tampered = Path(directory) / "tampered.apk"
            tampered.write_bytes(RELEASE_APK.read_bytes())
            blob = bytearray(tampered.read_bytes())
            # Flip one byte inside the first stored entry, which breaks every scheme's digest.
            blob[200] ^= 0xFF
            tampered.write_bytes(bytes(blob))
            with self.assertRaises(support.SignatureError):
                self.verify(tampered)

    def test_missing_required_scheme_is_rejected(self) -> None:
        # The shipped APK has v1+v2+v3 but no v3.1 block; demanding it must fail closed.
        with self.assertRaises(support.SignatureError) as caught:
            self.verify(RELEASE_APK, required_schemes=("v1", "v2", "v3", "v3.1"))
        self.assertIn("签名方案", str(caught.exception))

    def test_min_sdk_above_supported_window_is_rejected(self) -> None:
        # Re-use the real package to prove the gate: a minSdk 24 package cannot claim support for an
        # install range that only goes down to 23.
        with self.assertRaises(support.SignatureError) as caught:
            self.verify(RELEASE_APK, supported_min_sdk=23)
        self.assertIn("minSdkVersion", str(caught.exception))

    def test_missing_toolchain_fails_closed(self) -> None:
        with tempfile.TemporaryDirectory() as directory:
            fake_aapt2 = Path(directory) / "aapt2-missing"
            if os.name == "nt":
                fake_aapt2 = Path(directory) / "aapt2.exe"
            with self.assertRaises(support.PublishError) as caught:
                support.publisher.resolve_toolchain(aapt2=str(fake_aapt2))
            self.assertIn("不存在", str(caught.exception))

    def test_end_to_end_publish_with_real_validator(self) -> None:
        with tempfile.TemporaryDirectory(prefix="raven-publish-e2e-") as directory:
            web_root = Path(directory) / "public"
            web_root.mkdir()
            args = make_args(RELEASE_APK, web_root, RELEASE_PROPERTIES)
            result = support.publisher.publish(args, toolchain=self.toolchain)
            manifest = support.read_manifest(web_root)
            release_id = support.publisher.MIRROR_RELEASE_ID_BASE + self.version_code
            self.assertEqual(release_id, manifest["id"])
            self.assertEqual(f"v{self.version_name}", manifest["tag_name"])
            asset = manifest["assets"][0]
            self.assertEqual("sha256:" + result["sha256"], asset["digest"])
            self.assertTrue((web_root / "raven/releases/assets" / str(release_id)).is_file())


if __name__ == "__main__":
    unittest.main(verbosity=2)
