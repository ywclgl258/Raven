"""Verify both Android SQLite engines on a fresh RavenVerify AVD without touching other devices."""
import argparse
from hashlib import sha256
import json
import os
from tempfile import TemporaryDirectory
from pathlib import Path
import re
import subprocess as sp
import sys
from zipfile import ZipFile

REPO = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(REPO / "tools/audio-qa"))
from verify import Device, SDK, OUT, APP, TEST, PACKAGE, require, wait_until

SUITE = "com.raven.app.v2.V2UpgradeCompatibilityAndroidTest"
COPY = "copiesCurrentV20LibraryAndPreferencesWithoutChangingTheSource"
GATE = "cutoverHoldsOffBothDefaultStoresUntilTheV21LeaseCloses"
TEST_PACKAGE = PACKAGE + ".test"
RUNNER = "androidx.test.runner.AndroidJUnitRunner"
STARTUP_RUNNER = "com.raven.app.v2.StartupLeaseRunner"
STARTUP = "com.raven.app.v2.StartupLeaseTest"
COLD_LOCK = "com.raven.app.RavenColdLockTest"
NO_DEFAULT = re.compile(r"Active default network:[ \t]*(?:none|null)\b", re.I)
ARCH = "lib/x86_64/"


def check_build(apk, package):
    sdk_tool = SDK / "build-tools/36.0.0/aapt2.exe"
    xml = sp.check_output([sdk_tool, "dump", "xmltree", "--file", "AndroidManifest.xml", apk]).decode()
    require(f'package="{package}"' in xml and "AudioFixtureRunner" not in xml, "Wrong Debug variant")
    with ZipFile(apk) as z:
        require(not any("raven_audio_qa" in n for n in z.namelist()), "Fixture APK")
        if apk == TEST:
            require(RUNNER in xml and STARTUP_RUNNER in xml and re.search(r'targetPackage\([^)]+\)="' + re.escape(PACKAGE) + '"', xml),
                    "Unexpected instrumentation target")
            require(all(any(name.encode() in z.read(n) for n in z.namelist() if n.endswith(".dex"))
                        for name in (COPY, GATE)),
                    "Missing upgrade test")
        else:
            libs = REPO / "app/build/intermediates/stripped_native_libs/debug/stripDebugDebugSymbols/out"
            require(not any(n.endswith("/libraven_parsers.so") for n in z.namelist()), "Unexpected second JNI library")
            lib = "libraven_core.so"
            data = z.read(ARCH + lib)
            require(data == (libs / ARCH / lib).read_bytes(), f"Stale {lib}")
            anchor = OUT / "loopback.pem"
            require(not anchor.exists() or anchor.read_bytes() not in data, "Fixture trust anchor")
    return sha256(apk.read_bytes()).hexdigest()


def install(device, apk, package, expected):
    device.check_offline()
    installed = device.run("shell", "pm", "list", "packages", package).splitlines()
    require(f"package:{package}" not in installed, f"AVD already has {package}")
    require("Success" in device.run("install", "-t", apk, timeout=180), "Install failed")
    path = device.run("shell", "pm", "path", package).removeprefix("package:")
    require(path.startswith("/data/app/") and path.endswith("/base.apk"), "Unexpected installed path")
    checksum = device.run("shell", "sha256sum", path, optional=True)
    if re.fullmatch(r"[0-9a-f]{64}\s+.+", checksum):
        require(checksum.split()[0] == expected, f"Installed APK mismatch for {package}")
        return
    # On API 24 the app can read its APK even when the shell cannot pull it.
    # Shell v2 with no PTY keeps diagnostics separate and propagates the exit code.
    device.check_offline()
    data = sp.check_output([*device.target, "shell", "-T", "run-as", package, "cat", path], timeout=120)
    require(len(data) == apk.stat().st_size,
            f"Installed APK size mismatch for {package} ({len(data)} of {apk.stat().st_size} bytes)")
    require(sha256(data).hexdigest() == expected, f"Installed APK mismatch for {package}")


def main(api, copy_only, startup):
    # Use an empty AVD home. Existing RavenVerify images can have old installations.
    with TemporaryDirectory(prefix="raven-upgrade-") as temp:
        home = Path(temp)
        device = Device(api)
        content = home / f"{device.name}.avd"
        content.mkdir()
        image = Path("system-images") / f"android-{api}" / "google_apis" / "x86_64"
        require((SDK / image / "system.img").is_file(), "Missing x86_64 system image")
        (home / f"{device.name}.ini").write_text(
            f"avd.ini.encoding=UTF-8\npath={content}\ntarget=android-{api}\n", encoding="utf-8")
        (content / "config.ini").write_text(
            f"AvdId={device.name}\nimage.sysdir.1={image}\n"
            "abi.type=x86_64\nhw.cpu.arch=x86_64\nhw.cpu.ncore=4\nhw.ramSize=1536M\n"
            "hw.lcd.width=1080\nhw.lcd.height=1920\nhw.lcd.density=420\n"
            "tag.id=google_apis\ndisk.dataPartition.size=4G\nhw.sdCard=no\n", encoding="utf-8")
        os.environ["ANDROID_AVD_HOME"] = temp
        verify(device, copy_only, startup)


def verify_network(device):
    device.check_offline()
    # Android uses policy routing. An empty main table does not prove the default
    # network disappeared after setup wizard has finished configuring the radios.
    status = device.run("shell", "dumpsys", "connectivity")
    require(NO_DEFAULT.search(status), "Android still has a default network")


def instrument(device, log, target, runner=RUNNER):
    verify_network(device)
    log.with_suffix(".frames").unlink(missing_ok=True)
    with log.open("wb") as output:
        sp.run([*device.target, "shell", "am", "instrument", "-w", "-r", "-e", "class", target,
                f"{TEST_PACKAGE}/{runner}"], stdout=output, check=True, timeout=600)
    text = log.read_text("utf-8")
    verify_network(device)
    if "INSTRUMENTATION_CODE: -1" not in text:
        crash = device.run("logcat", "-b", "crash", "-d", "-t", "120", optional=True)
        frames = [line for line in crash.splitlines() if re.search(
            r"at (?:com\.raven\.|androidx\.(?:test|work|media3)\.)|Caused by: [\w.]+(?:Error|Exception)", line)]
        log.with_suffix(".frames").write_text("\n".join(frames), encoding="utf-8")
    require("INSTRUMENTATION_CODE: -1" in text and not re.search(r"INSTRUMENTATION_STATUS_CODE: -\d+", text),
            f"Runner failed or skipped. See {log}")
    return text


def cold_start(device, dest):
    if device.api >= 33:
        device.run("shell", "pm", "grant", PACKAGE, "android.permission.POST_NOTIFICATIONS")
    startup = instrument(device, dest / "startup.txt", STARTUP, STARTUP_RUNNER)
    require("OK (1 test)" in startup and f"class={STARTUP}" in startup, "Cold start failed")
    stats = {key: int(value) for key, value in re.findall(
        r"INSTRUMENTATION_STATUS: (startupWaitMs|workerAttemptsWhileBlocked|workerRuns|servicesWhileBlocked|foregroundServices)=(\d+)", startup)}
    require(stats.get("startupWaitMs", 0) > 10_000 and stats.get("workerAttemptsWhileBlocked", 0) > 0
            and stats.get("workerRuns") == 1 and stats.get("servicesWhileBlocked") == 4
            and stats.get("foregroundServices") == (4 if device.api >= 26 else 0),
            "Unverified startup or worker recovery")
    privacy = instrument(device, dest / "privacy.txt", COLD_LOCK)
    require("OK (1 test)" in privacy and f"class={COLD_LOCK}" in privacy, "Cold lock failed")
    print(f"API {device.api} passed cold startup and privacy checks {stats}", flush=True)
    return stats


def verify(device, copy_only, startup):
    api = device.api
    OUT.mkdir(exist_ok=True, parents=True)
    dest = REPO / f"build/v2-upgrade/api{api}"
    dest.mkdir(exist_ok=True, parents=True)
    report = dest / "verified.json"
    report.unlink(missing_ok=True)
    builds = [(APP, PACKAGE), (TEST, TEST_PACKAGE)]
    hashes = {pkg: check_build(apk, pkg) for apk, pkg in builds}
    print("Verified ordinary Debug APKs for both SQLite engines", flush=True)
    device.start()
    try:
        device.isolate()
        if api >= 30:
            device.check_offline()
            device.run("shell", "cmd", "connectivity", "airplane-mode", "enable")
            device.run("shell", "svc", "wifi", "disable")
        wait_until(lambda: NO_DEFAULT.search(device.run("shell", "dumpsys", "connectivity")),
                   30, "Default network not cleared after disabling radios")
        verify_network(device)
        for apk, package in builds:
            install(device, apk, package, hashes[package])
        extra = cold_start(device, dest) if startup else None
        log = dest / "result.txt"
        target = f"{SUITE}#{COPY}" if copy_only else SUITE
        text = instrument(device, log, target)
        count = 1 if copy_only else 10
        methods = re.findall(r"INSTRUMENTATION_STATUS: test=([^\r\n]+)", text)
        require(re.search(rf"OK \({count} tests?\)", text) and "INSTRUMENTATION_CODE: -1" in text
                and len(set(methods)) == count and COPY in methods and (copy_only or GATE in methods),
                f"Upgrade verification failed. See {log}")
        results = dict(api=api, apk=hashes, count=count, tests=sorted(set(methods)), network="isolated")
        if extra:
            results.update(startup=extra, additionalTests=[STARTUP, COLD_LOCK])
        report.write_text(json.dumps(results, indent=2) + "\n", encoding="utf-8")
        print(f"API {api} passed {count} tests")
    finally:
        device.stop()


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("api", type=int, choices=[24, 34])
    mode = parser.add_mutually_exclusive_group()
    mode.add_argument("--startup", action="store_true", help="Verify cold startup and the PIN gate before upgrade tests")
    mode.add_argument("--copy-only", action="store_true", help="Run only the paired database copy test")
    args = parser.parse_args()
    main(args.api, args.copy_only, args.startup)
