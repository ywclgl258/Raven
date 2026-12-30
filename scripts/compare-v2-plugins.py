"""Compare offline v2 WASM probes captured by JUnit and AndroidJUnitRunner."""
import argparse
import base64
import csv
import hashlib
import re
import xml.etree.ElementTree as ET
from collections import Counter
from pathlib import Path

BUILD = Path(__file__).resolve().parents[1] / "shared/core-bridge/build"
SUITE = "com.raven.app.shared.bridge.RavenCoreBridgeTest"
PLUGIN_TEST = "bundledPluginsMatchLiveSiteIdsKindsAndDigests"
ROLLBACK_TEST = "rollbackInspectionPreservesBothLibraries"
ROLLBACK_SAMPLE = re.compile(
    r"rows=10000 RollbackSample\(prepareMs=\d+, inspectMs=\d+, "
    r"sourceBytes=[1-9]\d*, copyBytes=[1-9]\d*\)"
)
FIELDS = ("id", "name", "kind", "version", "reply")


def decode_row(value):
    fields = tuple(base64.b64decode(part, validate=True).decode("utf-8") for part in value.split("."))
    if len(fields) != len(FIELDS) or not all(v.strip() for v in fields):
        raise ValueError("missing plugin fields")
    return fields


def desktop_rows(results):
    suite = ET.parse(results / f"TEST-{SUITE}.xml").getroot()
    cases = suite.findall("testcase")
    if (any(suite.get(key) != "0" for key in ("failures", "errors", "skipped"))
            or int(suite.get("tests")) != len(cases)
            or not any(case.get("name") == "bundledPluginsExecuteInManifestOrder[desktop]"
                       and case.get("classname") == SUITE for case in cases)):
        raise ValueError("desktop plugin test missing, skipped or failed")
    return [decode_row(line.removeprefix("ravenPlugin="))
            for line in suite.findtext("system-out", "").splitlines() if line.startswith("ravenPlugin=")]


def android_rows(path):
    lines = path.read_text(encoding="utf-8-sig").splitlines()
    tests = []
    active = None
    event = None
    samples = 0
    rows = []
    for line in lines:
        if line.startswith("INSTRUMENTATION_STATUS_CODE:"):
            code = line.partition(":")[2].strip()
            if code == "1" and active is None and event and event[0] == "test":
                active = event[1]
                if not active or active in tests:
                    raise ValueError(f"{path}: missing or duplicate test")
                tests.append(active)
            elif code == "0" and active and event == ("test", active):
                active = None
            elif code == "2" and event and active == PLUGIN_TEST and event[0] == "ravenPlugin":
                rows.append(decode_row(event[1]))
            elif code == "2" and event and active == ROLLBACK_TEST and event[0] == "rollbackSample":
                if not ROLLBACK_SAMPLE.fullmatch(event[1]):
                    raise ValueError(f"{path}: malformed rollback sample")
                samples += 1
            else:
                raise ValueError(f"{path}: failed test or unexpected instrumentation event")
            event = None
        elif line.startswith("INSTRUMENTATION_STATUS: "):
            name, _, value = line.removeprefix("INSTRUMENTATION_STATUS: ").partition("=")
            if name in ("test", "ravenPlugin", "rollbackSample"):
                if event:
                    raise ValueError(f"{path}: ambiguous instrumentation event")
                event = (name, value)
    if (active or event or not rows or samples != tests.count(ROLLBACK_TEST)
            or f"OK ({len(tests)} {'test' if len(tests) == 1 else 'tests'})" not in lines
            or [line for line in lines if line.startswith("INSTRUMENTATION_CODE:")] != ["INSTRUMENTATION_CODE: -1"]):
        raise ValueError(f"{path}: incomplete or failed instrumentation")
    return rows


def compare(manifest, desktop, logs):
    catalog = [line.split("  ") for line in manifest.read_text(encoding="utf-8").splitlines()]
    if len(catalog) != len(desktop) or not catalog:
        raise ValueError(f"manifest has {len(catalog)} entries, desktop returned {len(desktop)}")
    ids = set()
    for (digest, filename, size, kind), row in zip(catalog, desktop):
        if (not re.fullmatch(r"[a-z0-9_]+\.wasm", filename) or filename != f"{row[0]}.wasm"
                or row[0] in ids or row[2] != kind):
            raise ValueError(f"unexpected identity, order or kind for {filename}")
        ids.add(row[0])
        data = (manifest.parent / filename).read_bytes()
        if len(data) != int(size) or hashlib.sha256(data).hexdigest() != digest:
            raise ValueError(f"{filename} differs from manifest")
    for path in logs:
        android = android_rows(path)
        if len(android) != len(desktop):
            raise ValueError(f"{path}: expected {len(desktop)} plugins, got {len(android)}")
        for expected, actual in zip(desktop, android):
            for field, a, b in zip(FIELDS, expected, actual):
                if a != b:
                    raise ValueError(f"{path}: {expected[0]} differs in {field}")
    return [(*row, entry[0]) for entry, row in zip(catalog, desktop)]


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--desktop-results", type=Path, default=BUILD / "test-results/desktopTest")
    parser.add_argument("--manifest", type=Path, default=BUILD / "generated/wasm-plugins/v2-plugins/manifest.sha256")
    parser.add_argument("--android-log", type=Path, action="append", required=True)
    parser.add_argument("--output", type=Path)
    args = parser.parse_args()
    try:
        rows = compare(args.manifest, desktop_rows(args.desktop_results), args.android_log)
    except (OSError, ValueError, ET.ParseError) as error:
        parser.error(str(error))
    if args.output:
        with args.output.open("w", newline="", encoding="utf-8") as dest:
            writer = csv.writer(dest, lineterminator="\n")
            writer.writerow((*FIELDS, "wasm_sha256"))
            writer.writerows(rows)
    print(f"Matched {len(rows)} plugins on desktop and {len(args.android_log)} Android run(s)")
    print(dict(Counter(row[2] for row in rows)))


if __name__ == "__main__":
    main()
