import json
from pathlib import Path
import sys
import tempfile
import unittest

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
import alerts


class AlertStateTests(unittest.TestCase):
    def setUp(self):
        directory = tempfile.TemporaryDirectory()
        self.addCleanup(directory.cleanup)
        self.path = Path(directory.name) / "state.json"
        self.failures = [("search", "ParseError", [200])]
        self.sent = []

    def submit(self, site, streak, failures):
        self.sent.append((site, streak, failures))

    def test_initial_failure_rerun_sustained_failure_and_recovery(self):
        def check(run_id, failures):
            return alerts.run({"missav": failures}, self.path, run_id, 2, self.submit)

        self.assertTrue(check(1, self.failures))
        self.assertTrue(check(1, self.failures))
        self.assertEqual([], self.sent)
        self.assertTrue(check(2, self.failures))
        self.assertTrue(check(3, self.failures))
        self.assertEqual([("missav", 2, self.failures)], self.sent)
        self.assertTrue(check(4, []))
        self.assertTrue(check(3, self.failures))
        self.assertTrue(check(5, self.failures))
        self.assertTrue(check(6, self.failures))
        self.assertEqual(2, len(self.sent))

    def test_failed_delivery_is_retried_without_increment_or_duplicate(self):
        report = {site: self.failures for site in ("missav", "jmcomic")}
        alerts.run(report, self.path, 1, 2)

        def broken(site, streak, failures):
            if site == "missav":
                raise OSError("ambiguous delivery")
            self.submit(site, streak, failures)

        self.assertFalse(alerts.run(report, self.path, 2, 2, broken))
        self.assertTrue(alerts.run(report, self.path, 2, 2, self.submit))
        self.assertEqual([("jmcomic", 2, self.failures), ("missav", 2, self.failures)], self.sent)

    def test_skips_leave_existing_failure_streak_unchanged(self):
        alerts.run({"jmcomic": self.failures}, self.path, 1, 2)
        alerts.run({"jmcomic": None}, self.path, 2, 2, self.submit)
        self.assertEqual([], self.sent)
        alerts.run({"jmcomic": self.failures}, self.path, 3, 2, self.submit)
        self.assertEqual([("jmcomic", 2, self.failures)], self.sent)

    def test_unconfigured_delivery_retains_streak_without_recording_ticket(self):
        report = {"missav": self.failures}
        alerts.run(report, self.path, 1, 2)
        alerts.run(report, self.path, 2, 2)
        self.assertFalse(alerts.read_state(self.path)["sites"]["missav"]["alerted"])
        alerts.run(report, self.path, 3, 2, self.submit)
        self.assertEqual([("missav", 3, self.failures)], self.sent)

    def test_budget_limited_detail_does_not_count_or_reset_a_failure(self):
        report_path = self.path.with_name("report.json")
        probes = [
            {"stage": "home", "outcome": "passed"},
            {"stage": "search", "outcome": "passed"},
            {"stage": "detail", "outcome": "skipped", "reason": "request-budget-exhausted"},
        ]
        rows = [{"siteId": f"site{index}", "probes": probes} for index in range(alerts.EXPECTED_SITE_COUNT)]
        report_path.write_text(json.dumps({"sites": rows}), encoding="utf-8")
        self.assertIsNone(alerts.read_report(report_path)["site0"])
        probes[1].update(outcome="failed", siteException="Network", http=[{"status": 503}])
        report_path.write_text(json.dumps({"sites": rows}), encoding="utf-8")
        self.assertEqual([("search", "Network", [503])], alerts.read_report(report_path)["site0"])

    def test_challenge_skip_preserves_failure_streak_and_real_failure_still_counts(self):
        report_path = self.path.with_name("report.json")
        probes = [
            {"stage": "home", "outcome": "passed"},
            {"stage": "search", "outcome": "skipped", "reason": "challenge-verification-required"},
            {"stage": "detail", "outcome": "passed"},
        ]
        rows = [{"siteId": f"site{index}", "probes": probes} for index in range(alerts.EXPECTED_SITE_COUNT)]

        def read_site():
            report_path.write_text(json.dumps({"sites": rows}), encoding="utf-8")
            return {"site0": alerts.read_report(report_path)["site0"]}

        alerts.run({"site0": self.failures}, self.path, 1, 2, self.submit)
        report = read_site()
        self.assertIsNone(report["site0"])
        self.assertTrue(alerts.run(report, self.path, 2, 2, self.submit))
        self.assertEqual(1, alerts.read_state(self.path)["sites"]["site0"]["streak"])
        self.assertEqual([], self.sent)

        probes[0].update(outcome="failed", siteException="Network", http=[{"status": 503}])
        self.assertTrue(alerts.run(read_site(), self.path, 3, 2, self.submit))
        self.assertEqual([("site0", 2, [("home", "Network", [503])])], self.sent)

    def test_report_rejects_duplicate_or_missing_sites(self):
        report = self.path.with_name("report.json")
        sample = {"siteId": "missav", "probes": [{"stage": stage, "outcome": "skipped"} for stage in alerts.STAGES]}
        for rows in ([sample], [sample] * alerts.EXPECTED_SITE_COUNT):
            with self.subTest(count=len(rows)), self.assertRaises(ValueError):
                report.write_text(json.dumps({"sites": rows}), encoding="utf-8")
                alerts.read_report(report)

    def test_feedback_endpoint_requires_https_without_embedded_identity(self):
        for url in ("http://operator.example/api/feedback", "https://user@operator.example/api/feedback",
                    "https://operator.example/api/feedback?token=x", "https://operator.example/admin"):
            with self.subTest(url=url), self.assertRaises(ValueError):
                alerts.feedback_submitter(url)
