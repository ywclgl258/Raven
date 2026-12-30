"""Exercise the Android report parser with synthetic instrumentation output."""
import base64
import importlib.util
from pathlib import Path
import tempfile
import unittest

spec = importlib.util.spec_from_file_location("compare_plugins", Path(__file__).parents[1] / "compare-v2-plugins.py")
compare = importlib.util.module_from_spec(spec)
spec.loader.exec_module(compare)

PLUGIN = "bundledPluginsMatchLiveSiteIdsKindsAndDigests"
ROLLBACK = "rollbackInspectionPreservesBothLibraries"
ROW = ("sample", "示例", "NOVEL", "1", "ok")
PROBE = "ravenPlugin=" + ".".join(base64.b64encode(v.encode()).decode("ascii") for v in ROW)
SAMPLE = "rollbackSample=rows=10000 RollbackSample(prepareMs=1, inspectMs=2, sourceBytes=3, copyBytes=4)"


def method(name, *events, result=0):
    header = [f"INSTRUMENTATION_STATUS: test={name}", "INSTRUMENTATION_STATUS: class=ExampleTest"]
    lines = [*header, "INSTRUMENTATION_STATUS_CODE: 1"]
    for event in events:
        lines += [f"INSTRUMENTATION_STATUS: {event}", "INSTRUMENTATION_STATUS_CODE: 2"]
    return [*lines, *header, f"INSTRUMENTATION_STATUS_CODE: {result}"]


class ComparePluginsTest(unittest.TestCase):
    def setUp(self):
        temp = tempfile.TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        self.report = Path(temp.name) / "result.txt"

    def parse(self, *methods):
        lines = [line for block in methods for line in block]
        lines += ["OK (1 test)" if len(methods) == 1 else f"OK ({len(methods)} tests)", "INSTRUMENTATION_CODE: -1"]
        self.report.write_text("\n".join(lines), encoding="utf-8-sig")
        return compare.android_rows(self.report)

    def test_legacy_reports_do_not_require_a_rollback_sample(self):
        self.assertEqual([ROW], self.parse(method(PLUGIN, PROBE)))
        self.assertEqual([ROW], self.parse(method("otherTest"), method(PLUGIN, PROBE)))

    def test_rollback_sample_is_not_a_plugin_row(self):
        self.assertEqual([ROW], self.parse(method(PLUGIN, PROBE), method(ROLLBACK, SAMPLE)))
        self.assertEqual([ROW], self.parse(method(ROLLBACK, SAMPLE), method(PLUGIN, PROBE)))

    def test_each_sample_requires_its_own_test_and_status(self):
        for blocks in (
            [method(PLUGIN, SAMPLE), method(ROLLBACK, PROBE)],
            [method(PLUGIN, PROBE, SAMPLE), method(ROLLBACK)],
            [method(PLUGIN), method(ROLLBACK, PROBE, SAMPLE)],
            [method(PLUGIN, PROBE), method("otherTest", SAMPLE), method(ROLLBACK)],
            [method(PLUGIN, PROBE), method(ROLLBACK, SAMPLE), method(ROLLBACK, SAMPLE)],
        ):
            with self.subTest(blocks=blocks), self.assertRaises(ValueError):
                self.parse(*blocks)

    def test_missing_duplicate_and_malformed_samples_are_rejected(self):
        for events in ([], [SAMPLE, SAMPLE], [SAMPLE.replace("10000", "9999")],
                       [SAMPLE.replace("sourceBytes=3", "sourceBytes=0")], [SAMPLE + " trailing"]):
            with self.subTest(events=events), self.assertRaises(ValueError):
                self.parse(method(PLUGIN, PROBE), method(ROLLBACK, *events))

    def test_missing_plugin_rows_are_rejected_even_with_a_valid_sample(self):
        with self.assertRaises(ValueError):
            self.parse(method(PLUGIN), method(ROLLBACK, SAMPLE))

    def test_failure_skip_or_extra_status_overrides_success_summary(self):
        for code in (-1, -2, -3, -4):
            with self.subTest(code=code), self.assertRaises(ValueError):
                self.parse(method(PLUGIN, PROBE), method(ROLLBACK, SAMPLE, result=code))
        with self.assertRaises(ValueError):
            self.parse(method(PLUGIN, PROBE) + ["INSTRUMENTATION_STATUS_CODE: 2"], method(ROLLBACK, SAMPLE))


if __name__ == "__main__":
    unittest.main()
