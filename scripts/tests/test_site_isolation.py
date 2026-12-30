"""Offline negative cases for the device gate. No builds, signing keys or network needed."""
from contextlib import redirect_stdout
import importlib.util
import io
import json
import os
from pathlib import Path
import subprocess
import tempfile
import unittest


spec = importlib.util.spec_from_file_location("site_isolation", Path(__file__).parents[1] / "site-isolation.py")
gate = importlib.util.module_from_spec(spec)
spec.loader.exec_module(gate)


class InstrumentationTest(unittest.TestCase):
    @staticmethod
    def report(methods, events=(1, 0)):
        parts = []
        for method in methods:
            name, test = method.split("#")
            for status in events:
                parts.extend((f"INSTRUMENTATION_STATUS: class={name}", f"INSTRUMENTATION_STATUS: test={test}",
                              f"INSTRUMENTATION_STATUS_CODE: {status}"))
        return "\r\n".join([*parts, f"OK ({len(methods)} tests)", "INSTRUMENTATION_CODE: -1"])

    def test_requires_each_named_method_even_if_runner_reports_ok(self):
        required = gate.METHODS
        with redirect_stdout(io.StringIO()):
            gate.check_report(self.report(required), required)
            gate.check_report(self.report([gate.LEGACY]), [gate.LEGACY])
            valid = self.report(required)
            for bad in (self.report(required, events=(1, -4)), self.report(required, events=(-3,)),
                        self.report(required, events=(0,)), self.report(required, events=(1, 0, 0)),
                        valid.replace(required[0].split("#")[1], "differentMethod"),
                        valid.replace("INSTRUMENTATION_CODE: -1", "")):
                with self.assertRaises(ValueError):
                    gate.check_report(bad, required)

    def test_rejects_other_failures_and_multiple_results_even_with_all_expected_methods(self):
        success = self.report(gate.METHODS)
        terminal = "INSTRUMENTATION_CODE: -1"
        unexpected = ("INSTRUMENTATION_STATUS: class=com.raven.app.OtherTest\n"
                      "INSTRUMENTATION_STATUS: test=other\nINSTRUMENTATION_STATUS_CODE: -1")
        with redirect_stdout(io.StringIO()):
            for extra in (unexpected, "INSTRUMENTATION_STATUS_CODE: -1", "INSTRUMENTATION_FAILED: runner died",
                          "INSTRUMENTATION_ABORTED: lost connection", "INSTRUMENTATION_RESULT: shortMsg=crash",
                          "INSTRUMENTATION_CODE: 0", terminal, "FAILURES!!!"):
                with self.subTest(extra=extra), self.assertRaises(ValueError):
                    gate.check_report(success.replace(terminal, extra + "\n" + terminal), gate.METHODS)
            with self.assertRaises(ValueError):
                gate.check_report(success + "\nINSTRUMENTATION_CODE: 0", gate.METHODS)

    def test_replay_progress_neither_fails_a_pass_nor_counts_as_a_pass(self):
        method = gate.METHODS[-1]
        name, test = method.split("#")
        progress = (f"INSTRUMENTATION_STATUS: class={name}\nINSTRUMENTATION_STATUS: test={test}\n"
                    "INSTRUMENTATION_STATUS: ravenReplay=sample\nINSTRUMENTATION_STATUS_CODE: 2")
        full = self.report(gate.METHODS)
        start = f"INSTRUMENTATION_STATUS: test={test}\r\nINSTRUMENTATION_STATUS_CODE: 1"
        report = full.replace(start, start + "\n" + progress)
        with redirect_stdout(io.StringIO()):
            gate.check_report(report, gate.METHODS)
            for bad in (report.replace("INSTRUMENTATION_STATUS_CODE: 0", ""),
                        report.replace("ravenReplay=", "other="), progress + "\n" + full,
                        report.replace(progress, progress.replace(test, "otherMethod"))):
                with self.assertRaises(ValueError):
                    gate.check_report(bad, gate.METHODS)

    def test_replay_requires_every_key_matching_digest_and_real_dispatch(self):
        digest = "c" * 64
        index = {"entries": [{"id": name, "status": "active", "sha256": digest} for name in ("site", "samplefeed")]}
        base = {"entries": [{"id": "site", "status": "active"}, {"id": "retired", "status": "retired"}]}
        records = ["链接解析|正常|linkResolver|APK-host|0", "链接解析|错误|linkResolver|APK-host|0",
                   "限流|错误|feed-429|kotlin-dex+APK|1", "错误|错误|feed-503|kotlin-dex|0"]
        report = self.report([gate.METHODS[1]])
        rows = [f"INSTRUMENTATION_STATUS: ravenReplay=site|{entry}|{digest}" for entry in records]
        def verify(lines):
            start = "INSTRUMENTATION_STATUS_CODE: 1"
            progress = "".join(f"\n{line}\nINSTRUMENTATION_STATUS_CODE: 2" for line in lines)
            with redirect_stdout(io.StringIO()):
                return gate.check_replay(report.replace(start, start + progress), index, base)
        self.assertTrue(verify(rows))
        for bad in (rows[:-1], rows + [rows[0]], rows[:-1] + [rows[-1].replace(digest, "a" * 64)],
                    rows[:-1] + [rows[-1].replace("kotlin-dex|0", "kotlin-dex|1")]):
            with self.assertRaises(ValueError):
                verify(bad)
        blocked = "INSTRUMENTATION_STATUS: ravenReplayBlocked=site|错误|错误|feed-503|Network|null|1|0|0"
        self.assertFalse(verify(rows[:-1] + [blocked]))

    def test_legacy_selection_fails_closed_when_sdk_lookup_fails(self):
        bash = Path(os.environ["ProgramFiles"]) / "Git/bin/bash.exe" if os.name == "nt" else "bash"
        if os.name == "nt" and not bash.is_file():
            self.skipTest("Git Bash unavailable")
        script = (gate.ROOT / "scripts/ci-device-suite.sh").read_text(encoding="utf-8")
        compatibility = script.split('elif [ "$suite" = "compatibility" ]; then', 1)[1]
        branch = compatibility.split("    run_instrumentation pinned-base", 1)[0]
        # Exercise only the selection branch with local shell functions, without a device.
        stub = """set -euo pipefail
adb() { printf '%s' "$sdk_output"; return "$sdk_result"; }
python3() { echo legacySelector; }
run_instrumentation() { echo "$1"; }
app_test_package=test
sdk_output=$1
sdk_result=$2
"""
        for value, result, expected in (("27\r", 0, "isolation-legacy"), ("29", 0, ""),
                                        ("", 0, None), ("invalid", 0, None), ("36", 1, None),
                                        ("0", 0, None), ("9" * 30, 0, None)):
            with self.subTest(value=value, result=result):
                proc = subprocess.run([bash, "-c", stub + branch, "test", value, str(result)],
                                      text=True, capture_output=True)
                self.assertEqual(expected is None, proc.returncode != 0)
                self.assertEqual(expected or "", proc.stdout.strip())


class FixtureTest(unittest.TestCase):
    def setUp(self):
        directory = tempfile.TemporaryDirectory()
        self.addCleanup(directory.cleanup)
        self.output = Path(directory.name)
        self.source = self.output / "source"
        self.source.mkdir()
        self.base = self.output / "baseline.json"
        self.base.write_text(json.dumps(dict(
            schemaVersion=2, revision=9, workerSha256="a" * 64,
            entries=[dict(id=site, status="active" if site == "hohoj" else "retired", version=2,
                          entry="com.raven.app.sites.video.ExampleSitePlugin", sha256="b" * 64)
                     for site in ("hohoj", "coserslove", "cospie")],
        )), encoding="ascii")
        draft = dict(schemaVersion=3, revision=1, entries=[
            dict(id=site, status="active", version=1, minHostVersion=61,
                 entry="com.raven.app.sites.video.ExampleSitePlugin",
                 descriptor=dict(id=site, displayName=site, defaultHost=f"{site}.example",
                                 primaryKind="VIDEO", capabilities=["FEED"]))
            for site in ("hohoj", "samplefeed")
        ])
        (self.source / "draft.json").write_text(json.dumps(draft), encoding="ascii")
        for site in ("hohoj", "samplefeed", "worker", "mangacopy"):
            (self.source / f"{site}.dex").write_bytes(b"dex\n039\x00" + site.encode())
        historical = b"dex\n039\x00historical"
        (self.output / "previous-mangacopy.dex").write_bytes(historical)
        (self.output / "previous.json").write_text(
            json.dumps(dict(commit=gate.PREVIOUS, sha256=gate.digest(historical))), encoding="ascii")

    def prepare(self):
        with redirect_stdout(io.StringIO()):
            gate.prepare(self.source, self.base, self.output)

    def test_channels_use_separate_current_indices_and_no_retired_packages(self):
        (self.source / "index.json").write_bytes(b"stale")
        self.prepare()
        for schema in (2, 3):
            target = self.output / f"v{schema}"
            index = json.loads((target / "index.json").read_bytes())
            self.assertEqual(index["schemaVersion"], schema)
            self.assertEqual(index["revision"], 9 + schema)
            self.assertEqual("descriptor" in index["entries"][0], schema == 3)
            self.assertEqual([row["status"] for row in index["entries"]], ["active", "active", "retired", "retired"])
            self.assertEqual({p.name for p in target.glob("*.dex")},
                             {"worker.dex", "hohoj.dex", "samplefeed.dex", "previous-mangacopy.dex"})
        self.assertEqual((self.source / "index.json").read_bytes(), b"stale")

    def test_missing_draft_blocks_preparation(self):
        (self.source / "draft.json").unlink()
        with self.assertRaises(FileNotFoundError):
            self.prepare()

    def test_current_package_cannot_be_substituted_for_history(self):
        current = (self.source / "mangacopy.dex").read_bytes()
        (self.output / "previous-mangacopy.dex").write_bytes(current)
        (self.output / "previous.json").write_text(
            json.dumps(dict(commit=gate.PREVIOUS, sha256=gate.digest(current))), encoding="ascii")
        with self.assertRaisesRegex(ValueError, "duplicate"):
            self.prepare()
