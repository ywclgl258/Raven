"""All reports and ledger writes in these tests are confined to temporary files."""
from contextlib import redirect_stdout
import csv
import importlib.util
import io
import json
from pathlib import Path
import tempfile
import unittest

spec = importlib.util.spec_from_file_location("record_replay", Path(__file__).parents[1] / "record-site-replay.py")
record = importlib.util.module_from_spec(spec)
spec.loader.exec_module(record)


def report(method, entries):
    name, test = method.split("#")
    header = [f"INSTRUMENTATION_STATUS: class={name}", f"INSTRUMENTATION_STATUS: test={test}"]
    lines = [*header, "INSTRUMENTATION_STATUS_CODE: 1", "INSTRUMENTATION_STATUS: stream=private-marker"]
    for entry in entries:
        lines += ["INSTRUMENTATION_STATUS: ravenReplay" + entry, "INSTRUMENTATION_STATUS_CODE: 2"]
    return "\n".join([*lines, *header, "INSTRUMENTATION_STATUS_CODE: 0", "OK (1 test)", "INSTRUMENTATION_CODE: -1"])


class RecordReplayTest(unittest.TestCase):
    def setUp(self):
        temp = tempfile.TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        folder = Path(temp.name)
        self.output = folder / "batch"
        self.pilot, self.full = folder / "pilot.txt", folder / "all.txt"
        self.index = folder / "index.json"
        self.ledger = folder / "ledger.csv"
        self.original = record.LEDGER.read_text(encoding="utf-8-sig").replace("\n", "\r\n").encode("utf-8-sig")
        self.ledger.write_bytes(self.original)
        index = json.loads(record.BASE.read_bytes())
        index["schemaVersion"] = 3
        sites = {r["id"]: r["sha256"] for r in index["entries"] if r["status"] == "active"}
        index["entries"].append(dict(index["entries"][0], id="samplefeed"))
        self.index.write_text(json.dumps(index), encoding="utf-8")
        self.pilot_rows = [f"={site}|{cap}|{scenario}|{entry}|kotlin-dex|0|{sites[site]}"
                           for (site, cap, scenario), entry in record.PILOT.items()]
        self.pilot.write_text(report(record.gate.METHODS[-1], self.pilot_rows), encoding="utf-8")
        rows = []
        for site, digest in sites.items():
            for scenario in ("正常", "错误"):
                rows.append(f"={site}|链接解析|{scenario}|linkResolver|APK-host|0|{digest}")
            for cap, status in (("限流", 429), ("错误", 503)):
                key = f"{site}|{cap}|错误|feed-{status}"
                if site == "exhentai":
                    rows.append(f"Blocked={key}|AuthRequired|AuthRequired|0|0|0")
                else:
                    rows.append(f"={key}|kotlin-dex+APK|1|{digest}")
        self.full.write_text(report(record.gate.METHODS[1], rows), encoding="utf-8")

    def export(self, update=True):
        with redirect_stdout(io.StringIO()):
            return record.export(self.pilot, self.full, self.index, self.output, update, self.ledger)

    def test_redacted_report_blocked_cases_and_idempotent_incremental_update(self):
        summary = self.export(update=False)
        self.assertEqual(self.original, self.ledger.read_bytes())
        before = list(csv.DictReader(io.StringIO(self.original.decode("utf-8-sig"))))
        total = sum(row["插件来源"] == "update" for row in before)
        self.assertEqual({"已核验": 168, "受阻": 2, "未覆盖": total - 170}, summary["counts"])
        for path in self.output.iterdir():
            body = path.read_text(encoding="utf-8")
            self.assertNotIn("private-marker", body)
            self.assertNotIn("https://", body)
        self.export()
        changed = self.ledger.read_bytes()
        self.assertTrue(changed.startswith(b"\xef\xbb\xbf"))
        self.assertEqual(changed.count(b"\r\n"), self.original.count(b"\r\n"))
        after = list(csv.DictReader(io.StringIO(changed.decode("utf-8-sig"))))
        self.assertEqual(len(before), len(after))
        self.assertEqual(170, sum(old != new for old, new in zip(before, after)))
        for old, new in zip(before, after):
            self.assertEqual(list(old.values())[:5], list(new.values())[:5])
            if old["插件来源"] == "base":
                self.assertEqual(old, new)
            if old["证据"] != "待提供":
                self.assertIn(old["证据"], new["证据"])
            if new["siteId"] == "exhentai" and old != new and new["能力"] != "链接解析":
                self.assertEqual("未测", new["执行引擎"])
                self.assertIn("受阻", new["实际"])
        self.export()
        self.assertEqual(changed, self.ledger.read_bytes())

    def test_skipped_duplicate_tampered_and_unscoped_pilot_records_never_write(self):
        valid = self.pilot.read_text(encoding="utf-8")
        for bad in (valid.replace("_CODE: 0", "_CODE: -4"),
                    report(record.gate.METHODS[-1], self.pilot_rows[1:]),
                    report(record.gate.METHODS[-1], self.pilot_rows + self.pilot_rows[:1]),
                    valid.replace(self.pilot_rows[0].split("|")[-1], "0" * 64),
                    valid.replace("kotlin-dex|0", "kotlin-dex+APK|1"),
                    valid.replace("INSTRUMENTATION_STATUS_CODE: 2", "", 1)):
            self.pilot.write_text(bad, encoding="utf-8")
            with self.assertRaises(ValueError):
                self.export()
            self.assertFalse(self.output.exists())
            self.assertEqual(self.original, self.ledger.read_bytes())
