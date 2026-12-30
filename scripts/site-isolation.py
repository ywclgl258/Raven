"""Build reproducible, test-only site update fixtures and audit AndroidJUnitRunner output."""
import argparse
import hashlib
import io
import json
import os
from pathlib import Path
import re
import shutil
import subprocess
import sys
import tempfile
from zipfile import ZipFile

ROOT = Path(__file__).resolve().parents[1]
OUTPUT = ROOT / "build/site-isolation"
# Last revision before f41d052e changed WorkFeatures. Build against its own SPI.
PREVIOUS = "f181e1aedec6cf50479a0a357092934bc40361d8"
sys.path.insert(0, str(ROOT / "deploy/update-server"))
import publish_sites

LEGACY = "com.raven.app.SiteIsolationTest#legacyHostReadsStatusWithoutDownloadingCode"
METHODS = (
    "com.raven.app.SiteIsolationTest#portableParserAndChannelIndexRunInTheIsolatedProcess",
    "com.raven.app.SiteIsolationTest#allPackagesLoadAndPublicPageParsesOutsideHost",
    "com.raven.app.WorkPluginIsolationTest#independentWorkerDeclaresLayoutAndLoadsTwoPages",
    "com.raven.app.WorkPluginIsolationTest#previousMangaDexUsesItsOriginalConstructor",
    "com.raven.app.WorkPluginIsolationTest#discussionWorkersReadOnlyTheirOwnPageAndExposeLocalLikes",
    "com.raven.app.WorkPluginIsolationTest#copyCommentsResolveParentIdsThroughTheWorkerWithoutFallback",
    "com.raven.app.SiteCatalogUpdateAndroidTest#signedGalleryRulesLoadThroughTheBundledBridgeAndRestoreAtomically",
    "com.raven.app.SiteCatalogUpdateAndroidTest#deviceSwitchesToTheUpdatedPackageAndRollsBack",
)


def check_report(report, methods):
    """A JUnit assumption failure counts towards 'OK (n tests)' but emits status -4."""
    events = {}
    fields = {}
    active = None
    lines = report.rstrip().splitlines()
    codes = [line for line in lines if line.startswith("INSTRUMENTATION_CODE:")]
    failures = ("INSTRUMENTATION_FAILED:", "INSTRUMENTATION_ABORTED:", "INSTRUMENTATION_RESULT: shortMsg=", "FAILURES!!!")
    if codes != ["INSTRUMENTATION_CODE: -1"] or lines[-1] != codes[0] or any(line.startswith(failures) for line in lines):
        raise ValueError("Expected one successful instrumentation run without runner errors")
    for line in lines:
        if line.startswith("INSTRUMENTATION_STATUS: "):
            name, _, value = line.removeprefix("INSTRUMENTATION_STATUS: ").partition("=")
            if name in fields:
                raise ValueError(f"Duplicate instrumentation field: {name}")
            fields[name] = value
        elif line.startswith("INSTRUMENTATION_STATUS_CODE: "):
            status = int(line.removeprefix("INSTRUMENTATION_STATUS_CODE: "))
            method = f"{fields.get('class')}#{fields.get('test')}"
            replay = {"ravenReplay", "ravenReplayBlocked"} & fields.keys()
            if status == 2:
                # AndroidJUnitRunner may repeat the current method on intermediate evidence.
                named = "class" in fields or "test" in fields
                if not active or len(replay) != 1 or (named and method != active):
                    raise ValueError("Unscoped or unexpected instrumentation progress")
            else:
                if replay or method not in methods or status not in (0, 1):
                    raise ValueError(f"Unexpected instrumentation result: {method} {status}")
                if (status == 1 and active is not None) or (status == 0 and active != method):
                    raise ValueError(f"Invalid instrumentation sequence: {method} {status}")
                active = method if status == 1 else None
                events.setdefault(method, []).append(status)
            fields = {}
    for method in methods:
        print(method, events.get(method, "MISSING"))
    bad = [method for method in methods if events.get(method) != [1, 0]]
    totals = [int(match[1]) for line in lines if (match := re.fullmatch(r"OK \((\d+) tests?\)", line))]
    if fields or bad or totals != [len(methods)]:
        raise ValueError(f"Incomplete or skipped isolation tests: {bad}, reported totals={totals}")


def check_replay(report, index, baseline):
    """Check a dedicated replay invocation. A blocked observation never counts as a success."""
    check_report(report, [METHODS[1]])
    active = {row["id"] for row in baseline["entries"] if row["status"] == "active"}
    hashes = {row["id"]: row["sha256"] for row in index["entries"] if row["status"] == "active"}
    if hashes.keys() != active | {"samplefeed"}:
        raise ValueError("Replay index does not cover the live sites and standalone sample")
    expected = {(site, capability, scenario, entry) for site in active for capability, scenario, entry in (
        ("链接解析", "正常", "linkResolver"), ("链接解析", "错误", "linkResolver"),
        ("限流", "错误", "feed-429"), ("错误", "错误", "feed-503"),
    )}
    blocked, passed = set(), set()
    for line in report.splitlines():
        if not line.startswith("INSTRUMENTATION_STATUS: ravenReplay"):
            continue
        name, _, body = line.partition("=")
        fields = body.split("|")
        key = tuple(fields[:4])
        if key not in expected or key in passed or key in blocked:
            raise ValueError(f"Unexpected or duplicate replay key {key}")
        if name.endswith("ravenReplayBlocked"):
            if key[3] == "linkResolver" or len(fields) != 9 or not all(n.isdigit() for n in fields[-3:]):
                raise ValueError(f"Invalid blocked probe {key}")
            blocked.add(key)
        else:
            if not name.endswith("ravenReplay") or len(fields) != 7 or fields[-1] != hashes[key[0]]:
                raise ValueError(f"Invalid digest or record for {key}")
            permitted = {("APK-host", "0")}
            if key[3] != "linkResolver":
                permitted.update({("kotlin-dex", "0"), ("kotlin-dex+APK", "1")})
            if tuple(fields[4:6]) not in permitted:
                raise ValueError(f"Invalid dispatch or fallback count for {key}")
            passed.add(key)
    missing = expected - passed - blocked
    if missing:
        raise ValueError(f"Missing replay records: {sorted(missing)}")
    print(f"verified={len(passed)} blocked={len(blocked)} expected={len(expected)}")
    return not blocked


def digest(data):
    return hashlib.sha256(data).hexdigest()


def build_previous(offline):
    OUTPUT.mkdir(parents=True, exist_ok=True)
    (OUTPUT / "previous.json").unlink(missing_ok=True)
    sources = ["build.gradle.kts", "settings.gradle.kts", "gradle.properties", "gradle/libs.versions.toml",
               "build-logic", "core/common", "core/model", "core/site-spi", "sites", "tools/site-canary"]
    try:
        archive = subprocess.check_output(["git", "archive", "--format=zip", PREVIOUS, *sources], cwd=ROOT)
    except subprocess.CalledProcessError as error:
        raise RuntimeError(f"Missing historical source {PREVIOUS}. A full local Git checkout is required.") from error
    with tempfile.TemporaryDirectory(dir=OUTPUT) as folder:
        project = Path(folder)
        with ZipFile(io.BytesIO(archive)) as files:
            files.extractall(project)
        # The historical settings include Android modules. Leave them empty, including :app.
        for module in ("app", "core/security", "core/network", "core/database", "core/designsystem",
                       "core/media", "feature/browse", "feature/library", "feature/player",
                       "feature/reader", "feature/settings", "feature/widget"):
            (project / module).mkdir(parents=True, exist_ok=True)
        wrapper = ROOT / ("gradlew.bat" if os.name == "nt" else "gradlew")
        command = [str(wrapper), "-p", str(project), ":tools:site-canary:bundleSites", "-Psite=mangacopy",
                   "--no-daemon", "--max-workers=3", "-Pkotlin.compiler.execution.strategy=in-process"]
        if offline:
            command.append("--offline")
        subprocess.run(command, cwd=ROOT, check=True)
        old = publish_sites.dex(project / "tools/site-canary/build/site-plugins", "mangacopy", 1 << 20)
    (OUTPUT / "previous-mangacopy.dex").write_bytes(old)
    stamp = {"commit": PREVIOUS, "sha256": digest(old)}
    (OUTPUT / "previous.json").write_text(json.dumps(stamp) + "\n", encoding="ascii")
    print("Historical mangacopy", stamp)


def prepare(source, base, output):
    old = publish_sites.dex(output, "previous-mangacopy", 1 << 20)
    stamp = json.loads((output / "previous.json").read_bytes())
    if stamp != {"commit": PREVIOUS, "sha256": digest(old)} or old == (source / "mangacopy.dex").read_bytes():
        raise ValueError("Historical mangacopy provenance mismatch or duplicate of current DEX")
    baseline = publish_sites.parse_index(base.read_bytes())
    draft = publish_sites.parse_index((source / "draft.json").read_bytes(), draft=True)
    active = {row["id"] for row in baseline["entries"] if row["status"] == "active"}
    retired = {row["id"] for row in baseline["entries"] if row["status"] == "retired"}
    sites = {row["id"] for row in draft["entries"]}
    if sites != active | {"samplefeed"} or any(row["status"] != "active" for row in draft["entries"]):
        raise ValueError("Expected a complete live draft plus the standalone samplefeed")
    if draft["schemaVersion"] != 3 or not any(row["id"] == "hohoj" and "descriptor" in row for row in draft["entries"]):
        raise ValueError("Build the draft with -PsignedSiteOrigins=hohoj")
    # Keep the original draft and any real manifests out of the staging directory.
    with tempfile.TemporaryDirectory(dir=output) as folder:
        stage = Path(folder)
        for filename in ["draft.json", "worker.dex", *[f"{site}.dex" for site in sites]]:
            shutil.copyfile(source / filename, stage / filename)
        prior = stage / "prior-v3.json"
        prior.write_text(json.dumps(dict(baseline, schemaVersion=3, revision=baseline["revision"] + 1)), encoding="ascii")
        publish_sites.prepare_pair(stage / "draft.json", base, prior, retired)
        for schema in (2, 3):
            index = stage / f"index-v{schema}.json"
            data = publish_sites.parse_index(index.read_bytes())
            target = output / f"v{schema}"
            target.mkdir(exist_ok=True)
            allowed = {"draft.json", "index.json", "worker.dex", "previous-mangacopy.dex", "previous.json"}
            allowed.update(f"{site}.dex" for site in sites)
            extras = {path.name for path in target.iterdir()} - allowed
            if extras:
                raise ValueError(f"Unexpected assets in {target}: {sorted(extras)}")
            for name in sorted(allowed):
                origin = index if name == "index.json" else (output if name.startswith("previous") else stage) / name
                shutil.copyfile(origin, target / name)
            print(f"{target}: schema={schema}, revision={data['revision']}, live={len(active)}, "
                  f"retired={len(retired)}, standalone=1, index SHA-256={digest(index.read_bytes())}")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    commands = parser.add_subparsers(dest="command", required=True)
    commands.add_parser("history").add_argument("--offline", action="store_true")
    commands.add_parser("prepare")
    selectors = commands.add_parser("selectors")
    selectors.add_argument("--legacy", action="store_true")
    check = commands.add_parser("check")
    check.add_argument("report", type=Path)
    check.add_argument("--legacy", action="store_true")
    replay = commands.add_parser("check-replay")
    replay.add_argument("report", type=Path)
    replay.add_argument("--index", type=Path, required=True)
    args = parser.parse_args()
    if args.command == "history":
        build_previous(args.offline)
    elif args.command == "prepare":
        prepare(ROOT / "tools/site-canary/build/external-sites", ROOT / "app/src/main/assets/site-base-index.json", OUTPUT)
    elif args.command == "selectors":
        print(LEGACY if args.legacy else ",".join(METHODS))
    elif args.command == "check":
        check_report(args.report.read_text(encoding="utf-8-sig"), [LEGACY] if args.legacy else METHODS)
    elif args.command == "check-replay":
        base = publish_sites.parse_index((ROOT / "app/src/main/assets/site-base-index.json").read_bytes())
        index = publish_sites.parse_index(args.index.read_bytes())
        if not check_replay(args.report.read_text(encoding="utf-8-sig"), index, base):
            raise SystemExit(2)
