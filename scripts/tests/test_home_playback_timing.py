"""Host-only checks for the offline Android timing protocol."""
from contextlib import redirect_stdout
import importlib.util
import io
import json
from pathlib import Path
import tempfile
from types import SimpleNamespace
import unittest
from unittest.mock import patch

spec = importlib.util.spec_from_file_location("home_timing", Path(__file__).parents[1] / "home-playback-timing.py")
timing = importlib.util.module_from_spec(spec)
spec.loader.exec_module(timing)


def batch(home=200, count=1):
    method = f"INSTRUMENTATION_STATUS: class={timing.TEST}\nINSTRUMENTATION_STATUS: test={timing.METHOD}"
    samples = [f"INSTRUMENTATION_STATUS: ravenHome={i+1}|ok|{home}000000|400000000|1|10|0|2|25|16666667\n"
               "INSTRUMENTATION_STATUS_CODE: 2" for i in range(count)]
    return "\n".join((method, "INSTRUMENTATION_STATUS_CODE: 1", *samples, method, "INSTRUMENTATION_STATUS_CODE: 0",
                      "OK (1 test)", "INSTRUMENTATION_CODE: -1"))


class HomeTimingTest(unittest.TestCase):
    def test_cooldown_limits_new_batches_without_truncating_the_plan(self):
        with tempfile.TemporaryDirectory() as folder, redirect_stdout(io.StringIO()):
            root = Path(folder)
            apk = root / "local.apk"
            apk.write_bytes(b"debug")
            args = SimpleNamespace(samples=1, batch=1, rounds=1, baseline=apk, candidate=apk, tests=apk,
                                   output=root / "output", serial="test", max_batches=0, resume=False)
            with self.assertRaises(ValueError):
                timing.compare(args)
            args.max_batches = 2
            metadata = dict(code=63, abis=["34"], sha256=timing.hashlib.sha256(apk.read_bytes()).hexdigest())
            with patch.object(timing, "inspect_apk", return_value=metadata), \
                    patch.object(timing, "sdk_tool", return_value="adb"), \
                    patch.object(timing, "run", side_effect=lambda *a: "Success" if "install" in a else "34"), \
                    patch.object(timing.subprocess, "run", side_effect=lambda *a, **kw: kw["stdout"].write(batch().encode())):
                timing.compare(args)
                summary = args.output / "summary.json"
                interim = json.loads(summary.read_text(encoding="utf-8"))
                self.assertFalse(interim["complete"])
                self.assertEqual(2, interim["unattempted"])
                args.resume = True
                timing.compare(args)
                self.assertTrue(json.loads(summary.read_text(encoding="utf-8"))["complete"])

    def test_starts_with_calibration_then_alternates_hosts_and_keeps_partial_batches(self):
        runs = list(timing.plan(5, 3, 2))
        self.assertEqual(["calibration1-baseline", "calibration2-baseline"], [runs[0][0], runs[2][0]])
        self.assertEqual([("round1-baseline", 1, 3), ("round1-candidate", 1, 3),
                          ("round1-baseline", 4, 2), ("round1-candidate", 4, 2)], runs[4:8])
        self.assertEqual(("round2-candidate", 1, 3), runs[8])
        self.assertEqual(("round2-baseline", 4, 2), runs[-1])

    def test_skip_failure_missing_and_duplicate_indices_are_not_successes(self):
        report = batch(count=2)
        self.assertTrue(timing.parse_batch(report, 2)[1])
        self.assertFalse(timing.parse_batch(report, 3)[1])
        for change in (report.replace("_CODE: 0", "_CODE: -4"), report.replace("|ok|", "|scroll|"),
                       report.replace(timing.METHOD, "anotherMethod"), report.replace("OK (1 test)", ""),
                       report + "\nINSTRUMENTATION_CODE: -2", "INSTRUMENTATION_FAILED: crash\n" + report,
                       report.replace("_CODE: 2\n", "_CODE: 2\nINSTRUMENTATION_STATUS: test=other\n")):
            self.assertFalse(timing.parse_batch(change, 2)[1])
        for change in (report.replace("ravenHome=2", "ravenHome=1"), report.replace("|1|10|", "|12|10|")):
            with self.assertRaises(ValueError):
                timing.parse_batch(change, 2)

    def test_resume_accepts_only_an_exact_plan_and_continuous_complete_prefix(self):
        runs = list(timing.plan(3, 2, 2))
        meta = dict(samples=3, batch=2, rounds=2, serial_sha256="same", device={"sdk": "34"},
                    apks={"baseline": {"sha256": "base"}}, density="280")
        with tempfile.TemporaryDirectory() as folder:
            output = Path(folder)
            with self.assertRaises(ValueError):
                timing.resume_batches(output, meta, runs)
            (output / "plan.json").write_text(json.dumps(meta), encoding="utf-8")
            for key in meta:
                with self.subTest(key=key), self.assertRaisesRegex(ValueError, "identical plan"):
                    timing.resume_batches(output, {**meta, key: "changed"}, runs)
            self.assertEqual(runs, timing.resume_batches(output, meta, runs))
            paths = [output / f"{group}-{start:04}.txt" for group, start, _ in runs]
            for i, (path, (_, _, count)) in enumerate(zip(paths, runs)):
                path.write_text(batch(count=count), encoding="utf-8")
                self.assertEqual(runs[i + 1:], timing.resume_batches(output, meta, runs))
            paths[1].rename(output / "unplanned.txt")
            with self.assertRaisesRegex(ValueError, "continuous prefix"):
                timing.resume_batches(output, meta, runs)
            (output / "unplanned.txt").rename(output / "archived.log")
            with self.assertRaisesRegex(ValueError, "continuous prefix"):
                timing.resume_batches(output, meta, runs)

    def test_resume_rejects_failed_partial_or_malformed_last_log_without_touching_it(self):
        runs = list(timing.plan(2, 2, 1))
        with tempfile.TemporaryDirectory() as folder:
            output = Path(folder)
            (output / "plan.json").write_text("{}", encoding="utf-8")
            (output / "calibration1-baseline-0001.txt").write_text(batch(count=2), encoding="utf-8")
            path = output / "calibration2-baseline-0001.txt"
            for report in ("", batch(), batch(count=2)[:-15], batch(count=2).replace("|ok|", "|play|"),
                           batch(count=2).replace("ravenHome=2", "ravenHome=1"), "INSTRUMENTATION_STATUS: ravenHome="):
                path.write_text(report, encoding="utf-8")
                before = {p: p.read_bytes() for p in output.iterdir()}
                with self.assertRaisesRegex(ValueError, "archive the partial log"):
                    timing.resume_batches(output, {}, runs)
                self.assertEqual(before, {p: p.read_bytes() for p in output.iterdir()})

    def test_missing_window_deadlines_are_not_reported_as_zero_jank(self):
        result = timing.stats(timing.parse_batch(batch().replace("|1|10|", "|0|0|"), 1)[0])
        self.assertIsNone(result["late_frame_pct"])
        self.assertEqual(8.0, result["vsync_gap_pct"]["p95"])
        self.assertEqual(200, result["home_ms"]["median"])
        self.assertEqual(400, result["first_frame_ms"]["median"])
        valid = batch().replace("|16666667", "|16666667|gfxinfo")
        rows, passed = timing.parse_batch(valid, 1)
        self.assertTrue(passed)
        self.assertEqual({"gfxinfo": 1}, timing.stats(rows)["frame_sources"])
        with self.assertRaises(ValueError):
            timing.parse_batch(valid.replace("gfxinfo", "missing"), 1)

    def test_saturated_baseline_cannot_rule_out_a_repeat_regression(self):
        rows, passed = timing.parse_batch(batch(200, 30), 30)
        self.assertTrue(passed)
        groups = {name: timing.stats(rows) for name, _, _ in timing.plan(30, 30, 3)}
        groups["round1-baseline"]["late_frame_pct"]["p95"] = 100
        checks = timing.evaluate(groups, 2, 30)
        self.assertEqual("ceiling_limited", checks["late_frame_pct"]["status"])
        self.assertEqual("no_repeat_signal", checks["home_ms"]["status"])
        self.assertEqual("no_repeat_signal", timing.evaluate(groups, 3, 30)["late_frame_pct"]["status"])
        groups["calibration2-baseline"]["late_frame_pct"]["p95"] = 100
        self.assertEqual("ceiling_limited", timing.evaluate(groups, 3, 30)["late_frame_pct"]["status"])

    def test_needs_two_consecutive_rounds_beyond_relative_and_measured_noise(self):
        def result(home):
            return timing.stats(timing.parse_batch(batch(home, 30), 30)[0])
        groups = {name: result(200) for name, _, _ in timing.plan(30, 30, 2)}
        groups["calibration2-baseline"] = result(240)
        groups["round1-candidate"] = result(245)
        groups["round2-candidate"] = result(230)
        self.assertEqual("no_repeat_signal", timing.evaluate(groups, 2, 30)["home_ms"]["status"])
        groups["round2-candidate"] = result(241)
        self.assertEqual("review", timing.evaluate(groups, 2, 30)["home_ms"]["status"])
        self.assertEqual("insufficient_samples", timing.evaluate(groups, 1, 30)["home_ms"]["status"])

    def test_summary_separates_process_initialization_and_reports_partial_failure(self):
        with tempfile.TemporaryDirectory() as folder, redirect_stdout(io.StringIO()):
            output = Path(folder)
            (output / "plan.json").write_text(json.dumps(dict(samples=2, batch=2, rounds=1)), encoding="utf-8")
            for name, _, _ in timing.plan(2, 2, 1):
                (output / f"{name}-0001.txt").write_text(batch(count=2), encoding="utf-8")
            self.assertTrue(timing.summarize(output))
            result = json.loads((output / "summary.json").read_text(encoding="utf-8"))
            self.assertEqual(1, result["first_in_process"]["round1-candidate"]["successful"])
            self.assertEqual(1, result["later_in_process"]["round1-candidate"]["successful"])
            failed = batch().replace("|ok|", "|play|")
            (output / "round1-candidate-0001.txt").write_text(failed, encoding="utf-8")
            self.assertFalse(timing.summarize(output))
            result = json.loads((output / "summary.json").read_text(encoding="utf-8"))
            self.assertEqual(1, result["unattempted"])
            self.assertEqual({"play": 1}, result["groups"]["round1-candidate"]["failed_at"])
            self.assertEqual({}, result["checks"])


if __name__ == "__main__":
    unittest.main()
