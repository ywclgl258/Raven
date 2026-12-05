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

run_instrumentation() {
    local report="$1" package="$2"
    shift 2
    local output="$report_dir/$report.txt"
    adb shell am instrument -w -r -e timeout_msec 180000 "$@" "$package/androidx.test.runner.AndroidJUnitRunner" | tr -d '\r' | tee "$output"
    # AndroidJUnitRunner can exit adb successfully even after a test failure or a lost process.
    grep -Eq '^OK \([1-9][0-9]* tests?\)$' "$output"
    grep -Fxq 'INSTRUMENTATION_CODE: -1' "$output"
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
