"""Alternate two Debug hosts on a dedicated test device and summarize offline home/playback samples."""
import argparse
from collections import Counter
import hashlib
import json
from math import ceil
import os
from pathlib import Path
import re
import shutil
from statistics import median
import subprocess
from zipfile import ZipFile


APP = "com.raven.app.debug"
RUNNER = "androidx.test.runner.AndroidJUnitRunner"
TEST = "com.raven.app.HomePlaybackTimingAndroidTest"
METHOD = "offlineHomeAndFirstFrame"
METRICS = ("home_ms", "first_frame_ms", "late_frame_pct", "vsync_gap_pct")


def plan(samples, batch, rounds):
    if not (1 <= samples <= 1000 and 1 <= batch <= 100 and 1 <= rounds <= 10):
        raise ValueError("Expected 1..1000 samples per group, 1..100 per batch and 1..10 rounds")
    for turn in range(-1, rounds + 1):
        if turn <= 0:
            phase, order = f"calibration{turn + 2}", ["baseline"]
        else:
            phase, order = f"round{turn}", ["baseline", "candidate"]
            if turn % 2 == 0:
                order.reverse()
        for start in range(0, samples, batch):
            for host in order:
                yield f"{phase}-{host}", start + 1, min(batch, samples - start)


def parse_batch(report, count):
    lines = report.rstrip().splitlines()
    rows = []
    codes = []
    prefix = "INSTRUMENTATION_STATUS: ravenHome="
    for line in lines:
        if line.startswith("INSTRUMENTATION_STATUS_CODE: "):
            codes.append((int(line.split(": ")[1]), len(rows)))
        if not line.startswith(prefix):
            continue
        index, stage, *fields = line[len(prefix):].split("|")
        source = fields.pop() if len(fields) == 9 else None
        home, frame, late, frames, dropped, gaps, intervals, period = map(int, fields)
        if source is None:  # Early instrumented runs only provided window callbacks.
            source = "window" if frames else "missing"
        if source not in {"window", "gfxinfo", "missing"} or (source == "missing") != (frames == 0):
            raise ValueError(f"Inconsistent frame source: {line}")
        if int(index) != len(rows) + 1 or len(rows) >= count or stage not in {
            "setup", "home", "play", "return", "scroll", "ok",
        }:
            raise ValueError(f"Unexpected sample: {line}")
        if min(map(int, fields)) < 0 or late > frames or gaps > intervals or (
            stage == "ok" and min(home, frame, intervals, period) == 0
        ):
            raise ValueError(f"Invalid frame data: {line}")
        rows.append(dict(
            stage=stage, home_ms=home / 1e6, first_frame_ms=frame / 1e6,
            late_frame_pct=100 * late / frames if frames else None, late=late, frames=frames, dropped=dropped,
            vsync_gap_pct=100 * gaps / intervals if intervals else None, period_ns=period, frame_source=source,
        ))
    def status_values(name):
        marker = f"INSTRUMENTATION_STATUS: {name}="
        return [line[len(marker):] for line in lines if line.startswith(marker)]

    passed = (
        len(rows) == count and all(row["stage"] == "ok" for row in rows)
        and codes == [(1, 0)] + [(2, i + 1) for i in range(count)] + [(0, count)]
        and status_values("class") == [TEST, TEST] and status_values("test") == [METHOD, METHOD]
        and lines.count("OK (1 test)") == 1 and lines[-1] == "INSTRUMENTATION_CODE: -1"
        and sum(line.startswith("INSTRUMENTATION_CODE:") for line in lines) == 1
        and not any(line.startswith(("INSTRUMENTATION_FAILED:", "INSTRUMENTATION_ABORTED:", "FAILURES!!!"))
                    for line in lines)
    )
    return rows, passed


def resume_batches(output, meta, batches):
    path = output / "plan.json"
    if not path.is_file() or json.loads(path.read_text(encoding="utf-8")) != meta:
        raise ValueError(f"Cannot resume: expected an identical plan, APKs and device in {path}")
    names = [f"{group}-{start:04}.txt" for group, start, _ in batches]
    existing = {file.name for file in output.glob("*.txt")}
    if existing != set(names[:len(existing)]):
        raise ValueError("Cannot resume: batch logs must be a continuous prefix of the plan with no extra logs")
    for name, (_, _, count) in zip(names, batches[:len(existing)]):
        path = output / name
        message = (f"Cannot resume: failed or incomplete batch {path}. Preserve the original logs. "
                   "For an interruption, archive the partial log elsewhere and review it manually before retrying. "
                   "For a test failure, use a new output directory.")
        try:
            _, passed = parse_batch(path.read_text(encoding="utf-8"), count)
        except (OSError, ValueError) as error:
            raise ValueError(message) from error
        if not passed:
            raise ValueError(message)
    return batches[len(existing):]


def stats(rows):
    successful = [row for row in rows if row["stage"] == "ok"]
    result = dict(
        attempted=len(rows), successful=len(successful), failures=len(rows) - len(successful),
        failed_at=dict(Counter(row["stage"] for row in rows if row["stage"] != "ok")),
        frame_callbacks_dropped=sum(row["dropped"] for row in successful),
        frames=sum(row["frames"] for row in successful), late=sum(row["late"] for row in successful),
        frame_sources=dict(Counter(row["frame_source"] for row in successful)),
        display_periods_ns=sorted({row["period_ns"] for row in successful}),
    )
    for key in METRICS:
        values = sorted(row[key] for row in successful if row[key] is not None)
        result[key] = dict(n=len(values), median=median(values), p95=values[ceil(.95 * len(values)) - 1]) if values else None
    return result


def evaluate(groups, rounds, samples):
    pairs = [(groups[f"round{i}-baseline"], groups[f"round{i}-candidate"]) for i in range(1, rounds + 1)]
    checks = {}
    for metric in METRICS:
        if any(g[metric] is None or g[metric]["n"] != samples for g in groups.values()):
            checks[metric] = {"status": "unavailable"}
            continue
        baseline = [groups[f"calibration{i}-baseline"][metric]["p95"] for i in (1, 2)]
        noise = abs(baseline[1] - baseline[0])
        flags, measurable = [], []
        for a, b in pairs:
            reference = a[metric]["p95"]
            threshold = max(noise, .10 * reference)
            flags.append(b[metric]["p95"] - reference > threshold)
            # A bounded percentage can never cross a threshold at or above 100%.
            measurable.append(not metric.endswith("_pct") or 100 - reference > threshold)
        status = "review" if any(x and y for x, y in zip(flags, flags[1:])) else "no_repeat_signal"
        if not any(x and y for x, y in zip(measurable, measurable[1:])):
            status = "ceiling_limited"
        if samples < 30 or rounds < 2 or any(g["failures"] for g in groups.values()):
            status = "insufficient_samples"
        periods = {p for g in groups.values() for p in g["display_periods_ns"]}
        if len(periods) > 1:
            status = "display_rate_changed"
        if metric == "late_frame_pct" and any(g["frame_callbacks_dropped"] for g in groups.values()):
            status = "incomplete_callbacks"
        if metric == "late_frame_pct" and len({source for g in groups.values() for source in g["frame_sources"]}) != 1:
            status = "mixed_frame_sources"
        checks[metric] = dict(status=status, baseline_p95_spread=noise, rounds_above_threshold=flags)
    return checks


def summarize(output):
    meta = json.loads((output / "plan.json").read_text(encoding="utf-8"))
    groups, first, later, failures = {}, {}, {}, []
    for group, start, count in plan(meta["samples"], meta["batch"], meta["rounds"]):
        rows = groups.setdefault(group, [])
        path = output / f"{group}-{start:04}.txt"
        if path.exists():
            batch_rows, passed = parse_batch(path.read_text(encoding="utf-8", errors="replace"), count)
            rows.extend(batch_rows)
            first.setdefault(group, []).extend(batch_rows[:1])
            later.setdefault(group, []).extend(batch_rows[1:])
            if not passed:
                failures.append(path.name)
    summary = {group: stats(rows) for group, rows in groups.items()}
    missing = sum(meta["samples"] - len(rows) for rows in groups.values())
    complete = not missing and not failures
    checks = evaluate(summary, meta["rounds"], meta["samples"]) if complete else {}
    result = dict(complete=complete, unattempted=missing, failed_batches=failures, groups=summary, checks=checks)
    if meta["batch"] > 1:
        result["first_in_process"] = {group: stats(rows) for group, rows in first.items()}
        result["later_in_process"] = {group: stats(rows) for group, rows in later.items()}
    (output / "summary.json").write_text(json.dumps(result, indent=2) + "\n", encoding="utf-8")
    print(output / "summary.json", f"complete={complete} unattempted={missing} failed_batches={len(failures)}")
    for name, group in summary.items():
        values = {key: (round(group[key]["median"], 3), round(group[key]["p95"], 3)) if group[key] else None
                  for key in METRICS}
        print(name, f"n={group['successful']} failed={group['failures']} (median,p95)", values)
    print({name: check["status"] for name, check in checks.items()})
    return complete


def sdk_tool(name):
    found = shutil.which(name)
    if found:
        return found
    sdk = Path(os.environ.get("ANDROID_HOME") or os.environ.get("ANDROID_SDK_ROOT") or ".")
    folder = "platform-tools" if name == "adb" else "build-tools/*"
    available = sorted(sdk.glob(f"{folder}/{name}" + (".exe" if os.name == "nt" else "")))
    if not available:
        raise ValueError(f"Set ANDROID_HOME or put {name} on PATH")
    return str(available[-1])


def run(*args, timeout=90):
    return subprocess.run(args, check=True, timeout=timeout, stdout=subprocess.PIPE,
                          encoding="utf-8", errors="replace").stdout.strip()


def inspect_apk(path, role):
    package = APP + ".test" if role == "tests" else APP
    badging = run(sdk_tool("aapt"), "dump", "badging", path)
    match = re.search(r"^package: name='([^']+)' versionCode='([^']*)' versionName='([^']*)'", badging, re.M)
    if not match or match[1] != package or "application-debuggable" not in badging.splitlines():
        raise ValueError(f"Expected debuggable {package} in {path}")
    if role == "baseline" and (match[2], match[3]) != ("63", "1.2.6-debug"):
        raise ValueError("Baseline must be the 1.2.6 Debug build")
    if role == "tests":
        tree = run(sdk_tool("aapt"), "dump", "xmltree", path, "AndroidManifest.xml")
        if not re.search(r'android:targetPackage\([^)]*\)="' + re.escape(APP) + '"', tree) or RUNNER not in tree:
            raise ValueError("Test APK must target Raven Debug using AndroidJUnitRunner")
    with ZipFile(path) as archive:
        names = archive.namelist()
        abis = sorted(n.split("/")[1] for n in names if n.endswith("/libraven_core.so"))
        old_abis = sorted(n.split("/")[1] for n in names if n.endswith("/libraven_parsers.so"))
        if role == "baseline" and not abis:
            abis = old_abis
        if role == "candidate" and old_abis:
            raise ValueError("Candidate APK must use the unified Raven JNI library")
        if role != "tests" and not abis:
            raise ValueError(f"Missing Raven native library in {path}")
    return dict(sha256=hashlib.sha256(path.read_bytes()).hexdigest(), version=match[3], code=match[2], abis=abis)


def compare(args):
    if args.max_batches is not None and args.max_batches < 1:
        raise ValueError("--max-batches must be positive")
    paths = dict(baseline=args.baseline, candidate=args.candidate, tests=args.tests)
    apks = {role: inspect_apk(path, role) for role, path in paths.items()}
    if apks["baseline"]["code"] != apks["candidate"]["code"]:
        raise ValueError("Use matching Debug version codes for reversible installs")
    if apks["baseline"]["abis"] != apks["candidate"]["abis"]:
        raise ValueError("Build both hosts with matching Raven native ABIs")
    batches = list(plan(args.samples, args.batch, args.rounds))
    command = [sdk_tool("adb"), "-s", args.serial]

    def adb(*parts):
        return run(*command, *parts)

    props = {name: adb("shell", "getprop", name) for name in (
        "ro.build.version.sdk", "ro.product.model", "ro.product.cpu.abi", "ro.build.fingerprint",
    )}
    if int(props["ro.build.version.sdk"]) < 31 or props["ro.product.cpu.abi"] not in apks["baseline"]["abis"]:
        raise ValueError("Use an API 31+ device matching the native parser ABI")
    meta = dict(samples=args.samples, rounds=args.rounds, batch=args.batch, apks=apks, device=props,
                serial_sha256=hashlib.sha256(args.serial.encode()).hexdigest(),
                size=adb("shell", "wm", "size"), density=adb("shell", "wm", "density"),
                font_scale=adb("shell", "settings", "get", "system", "font_scale"),
                cache="new fixture and fresh feed/detail per sample; app process per batch")
    if args.resume:
        batches = resume_batches(args.output, meta, batches)
        if not batches:
            print("All planned batches are complete. Use summarize to regenerate the report.")
            return
    else:
        args.output.mkdir(parents=True, exist_ok=False)
        (args.output / "plan.json").write_text(json.dumps(meta, indent=2) + "\n", encoding="utf-8")

    def install(role):
        if hashlib.sha256(paths[role].read_bytes()).hexdigest() != apks[role]["sha256"]:
            raise ValueError(f"{role} APK changed during the run")
        if "Success" not in adb("install", "-r", "-t", paths[role]).splitlines():
            raise RuntimeError(f"Could not install {role}")

    install("tests")
    installed = None
    try:
        for group, start, count in batches[:args.max_batches]:
            role = group.split("-")[1]
            print(group, start, count, flush=True)
            install(role)
            installed = role
            path = args.output / f"{group}-{start:04}.txt"
            with path.open("xb") as log:
                subprocess.run([*command, "shell", "am", "instrument", "-w", "-r",
                                "-e", "ravenHomeSamples", str(count), "-e", "class", f"{TEST}#{METHOD}",
                                f"{APP}.test/{RUNNER}"], check=True, stdout=log, timeout=120 + 120 * count)
            if not parse_batch(path.read_text(encoding="utf-8"), count)[1]:
                raise RuntimeError(f"Aborted at {path}: failed, skipped or missing samples")
    finally:
        try:
            if installed == "baseline":
                install("candidate")
        finally:
            summarize(args.output)


if __name__ == "__main__":
    cli = argparse.ArgumentParser(description=__doc__)
    commands = cli.add_subparsers(dest="action", required=True)
    measure = commands.add_parser("compare", help="replace Debug APKs on a dedicated test device; leave candidate installed")
    for role in ("baseline", "candidate", "tests"):
        measure.add_argument("--" + role, type=Path, required=True)
    measure.add_argument("--serial", required=True)
    measure.add_argument("--samples", type=int, default=30, help="per group, including both baseline calibration groups")
    measure.add_argument("--batch", type=int, default=5)
    measure.add_argument("--rounds", type=int, default=2)
    measure.add_argument("--max-batches", type=int, help="pause after this many new batches for device cooldown")
    measure.add_argument("--output", type=Path, required=True)
    measure.add_argument("--resume", action="store_true",
                         help="append to an identical plan after checking every prior batch succeeded in order")
    commands.add_parser("summarize", help="re-read a local run directory").add_argument("output", type=Path)
    options = cli.parse_args()
    if options.action == "compare":
        compare(options)
    elif not summarize(options.output):
        raise SystemExit(1)
