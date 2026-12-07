#!/usr/bin/env bash
set -euo pipefail

# All APKs are built by Gradle before the emulator starts.
suite="$1"
module=''
case "$suite" in
    navigation)
        module=database
        runner_filter=class
        ;;
    runtime)
        module=media
        runner_filter=notClass
        ;;
    compatibility) ;;
    *) echo "Unknown device suite: $suite" >&2; exit 2 ;;
esac

if [ "$suite" != "runtime" ]; then
    adb shell svc wifi disable
    adb shell svc data disable
fi

# A foreground Pixel Launcher ANR dialog stole input from otherwise healthy Raven
# test windows. Keep the system error UI out of the test viewport. Check Raven's
# own crash and ANR events below, independently of the instrumentation result.
adb shell settings put global hide_error_dialogs 1
display_state=$(adb shell dumpsys window displays)
if grep -E 'mCurrentFocus=.*Application Not Responding: com\.google\.android\.apps\.nexuslauncher' <<< "$display_state" >/dev/null; then
    adb shell am force-stop com.google.android.apps.nexuslauncher
fi
adb install -r -t app/build/outputs/apk/debug/app-debug.apk
adb install -r -t app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
if [ -n "$module" ]; then
    adb install -r -t "core/$module/build/outputs/apk/androidTest/debug/$module-debug-androidTest.apk"
fi

instrumentation_passed() {
    # AndroidJUnitRunner can exit adb successfully even after a test failure or a lost process.
    grep -Eq '^OK \([1-9][0-9]* tests?\)$' "$1" && grep -Fxq 'INSTRUMENTATION_CODE: -1' "$1"
}

failed_test_classes() {
    sed -nE 's/^[[:space:]]*[0-9]+\)[[:space:]]+[^()]+\((com\.raven\.app[A-Za-z0-9_.]*)\)[[:space:]]*$/\1/p' "$1" | sort -u
}

dump_hang_diagnostics() {
    local report="$1"
    echo "=== Instrumentation timed out for $report; capturing device diagnostics ===" >&2
    adb shell dumpsys window displays | grep -E 'mCurrentFocus|mFocusedApp' | tee "$report_dir/$report-window.txt" || true
    local app_pid
    app_pid=$(adb shell pidof com.raven.app.debug 2>/dev/null | tr -d '\r\n' || true)
    echo "com.raven.app.debug pid=${app_pid:-none}" | tee -a "$report_dir/$report-window.txt"
    if [ -n "$app_pid" ]; then
        adb shell debuggerd -b "$app_pid" > "$report_dir/$report-traces.txt" 2>&1 || true
        head -n 120 "$report_dir/$report-traces.txt" || true
    fi
    adb logcat -d -t "$started" -v threadtime > "$report_dir/$report-logcat.txt" 2>&1 || true
    grep -Ei 'TestRunner|RAVEN_DIAG|Raven|raven|Compose|ANR|FATAL|AndroidRuntime|ActivityManager|WindowManager|SwiftShader|OpenGL|SQLite|Room' "$report_dir/$report-logcat.txt" | tail -n 120 || true
    adb shell am force-stop com.raven.app.debug || true
}

run_instrumentation() {
    local report="$1" package="$2"
    shift 2
    local output="$report_dir/$report.txt"
    local runner="$package/androidx.test.runner.AndroidJUnitRunner"
    local rc=0
    set +e
    timeout --signal=TERM --kill-after=15 420 adb shell am instrument -w -r -e timeout_msec 180000 "$@" "$runner" | tr -d '\r' | tee "$output"
    rc=${PIPESTATUS[0]}
    set -e
    if [ "$rc" -eq 124 ] || [ "$rc" -eq 137 ]; then
        dump_hang_diagnostics "$report"
        return 1
    fi
    if instrumentation_passed "$output"; then
        return 0
    fi
    # Software-rendered emulators occasionally drop a UI event or miss a frame-long wait. Re-run
    # only the failed classes once and log them as flaky; a repeat failure still fails the job.
    local retry_classes
    retry_classes=$(failed_test_classes "$output" | paste -sd, -)
    if [ -z "$retry_classes" ]; then
        return 1
    fi
    echo "Retrying failed device tests once: $retry_classes" | tee -a "$output"
    local retry_output="$report_dir/$report-retry.txt"
    rc=0
    set +e
    timeout --signal=TERM --kill-after=15 420 adb shell am instrument -w -r -e timeout_msec 180000 -e class "$retry_classes" "$runner" | tr -d '\r' | tee "$retry_output"
    rc=${PIPESTATUS[0]}
    set -e
    if [ "$rc" -eq 124 ] || [ "$rc" -eq 137 ]; then
        dump_hang_diagnostics "$report-retry"
        return 1
    fi
    if instrumentation_passed "$retry_output"; then
        echo "Flaky device tests passed on retry: $retry_classes" | tee -a "$output"
        return 0
    fi
    return 1
}

report_dir="$RUNNER_TEMP/device-instrumentation"
mkdir -p "$report_dir"
# Temporary diagnostics for the failing runtime suite: keep RAVEN_DIAG logcat even when the run aborts.
dump_raven_diagnostics() {
    adb logcat -d -s RAVEN_DIAG:I > "$report_dir/raven-diagnostics.txt" 2>&1 || true
}
trap dump_raven_diagnostics EXIT
started=$(adb shell date +%s.%3N | tr -d '\r')
app_test_package=com.raven.app.debug.test
if [ "$suite" = "compatibility" ]; then
    run_instrumentation apk-verification "$app_test_package" -e class com.raven.app.RavenApkVerificationAndroidTest
    run_instrumentation offline-gallery "$app_test_package" -e class com.raven.app.LanGalleryImportAndroidTest
else
    run_instrumentation "$suite" "$app_test_package" -e "$runner_filter" com.raven.app.RavenSmokeAndroidTest
    run_instrumentation "$module" "com.raven.app.core.$module.test"
fi

adb logcat -t "$started" -b events -s am_anr:I am_crash:I > "$report_dir/app-events.txt"
if grep -E 'am_(anr|crash)[[:space:]]*:[[:space:]]*\[[0-9]+,[0-9]+,com\.raven\.app([.,:])' "$report_dir/app-events.txt"; then
    echo "Raven process crashed or stopped responding during the device suite" >&2
    exit 1
fi
