#!/usr/bin/env bash
set -euo pipefail

# All APKs are built by Gradle before the emulator starts.
#
# Suite map:
#   navigation    -> :app smoke class + :core:database instrumentation
#   runtime       -> every :app instrumentation class (batched) + :core:media instrumentation
#   isolation-v2, isolation-v3 -> full offline site update fixtures, every method required
#   security      -> :core:security instrumentation
#   media         -> :core:media instrumentation
#   compatibility -> the :app classes that must stay green on old/new API levels
suite="${1:-}"
module=''
app_mode='none'
case "$suite" in
    navigation)
        module=database
        app_mode='smoke'
        ;;
    runtime)
        module=media
        app_mode='batched'
        ;;
    security)
        module=security
        ;;
    media)
        module=media
        ;;
    compatibility) ;;
    isolation-v2|isolation-v3) ;;
    *) echo "Unknown device suite: $suite" >&2; exit 2 ;;
esac

# One instrumentation process covering the whole :app suite crashes the emulator around the
# 56th test on software-rendered images. Chunk the :app classes into small batches instead.
APP_BATCH_SIZE="${APP_BATCH_SIZE:-11}"

# The emulator can drop to "device offline" for a few seconds right after the runner's boot
# detection; every bare adb call would then block or fail. Wait until the device is online.
timeout 300 adb wait-for-device

if [[ "$suite" != runtime && "$suite" != isolation-* ]]; then
    adb shell svc wifi disable
    adb shell svc data disable
fi

# A foreground Pixel Launcher ANR dialog stole input from otherwise healthy Raven
# test windows. Keep the system error UI out of the test viewport. Check Raven's
# own crash and ANR events below, independently of the instrumentation result.
adb shell settings put global hide_error_dialogs 1
# 清空事件缓冲区，保证下面的崩溃/ANR 判定只覆盖本次运行。
adb logcat -b events -c || true
display_state=$(adb shell dumpsys window displays)
if grep -E 'mCurrentFocus=.*Application Not Responding: com\.google\.android\.apps\.nexuslauncher' <<< "$display_state" >/dev/null; then
    adb shell am force-stop com.google.android.apps.nexuslauncher
fi
adb start-server >/dev/null 2>&1 || true
adb install -r -t app/build/outputs/apk/debug/app-debug.apk
test_apk=app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
if [[ "$suite" == isolation-v* ]]; then test_apk=${2:-$test_apk}; fi
adb install -r -t "$test_apk"
# Debug verifies its own bundled DEX offline. Exercise the release pin independently.
if [ "$suite" = compatibility ]; then
    base=$(python3 scripts/verify-device-sites.py --compatibility)
    pin=$(basename "$base" .dex)
    stage="/data/local/tmp/raven-$pin.dex"
    adb push "$base" "$stage"
    trap 'adb shell rm -f "$stage"' EXIT
    adb shell "run-as com.raven.app.debug sh -c 'mkdir -p no_backup/site-base && cd no_backup/site-base && cat > seed.tmp && chmod 400 seed.tmp && mv -f seed.tmp $pin.dex' < $stage"
    adb shell rm -f "$stage"
    trap - EXIT
else
    python3 scripts/verify-device-sites.py
fi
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

# A crashed emulator makes every bare adb call block on "waiting for device". Bound each call.
device_alive() {
    [ "$(timeout 10 adb get-state 2>/dev/null | tr -d '\r\n')" = "device" ]
}

dump_hang_diagnostics() {
    local report="$1"
    echo "=== Instrumentation timed out for $report; capturing device diagnostics ===" >&2
    if ! device_alive; then
        echo "DEVICE_OFFLINE: emulator is gone, no device diagnostics available" | tee "$report_dir/$report-window.txt" >&2
        return 0
    fi
    timeout 20 adb shell dumpsys window displays | grep -E 'mCurrentFocus|mFocusedApp' | tee "$report_dir/$report-window.txt" || true
    local app_pid
    app_pid=$(timeout 10 adb shell pidof com.raven.app.debug 2>/dev/null | tr -d '\r\n' || true)
    echo "com.raven.app.debug pid=${app_pid:-none}" | tee -a "$report_dir/$report-window.txt"
    if [ -n "$app_pid" ]; then
        timeout 30 adb shell debuggerd -b "$app_pid" > "$report_dir/$report-traces.txt" 2>&1 || true
        head -n 120 "$report_dir/$report-traces.txt" || true
    fi
    if [ -n "$started" ]; then
        timeout 30 adb logcat -d -t "$started" -v threadtime > "$report_dir/$report-logcat.txt" 2>&1 || true
    else
        timeout 30 adb logcat -d -v threadtime > "$report_dir/$report-logcat.txt" 2>&1 || true
    fi
    grep -Ei 'TestRunner|RAVEN_DIAG|Raven|raven|Compose|ANR|FATAL|AndroidRuntime|ActivityManager|WindowManager|SwiftShader|OpenGL|SQLite|Room' "$report_dir/$report-logcat.txt" | tail -n 120 || true
    timeout 10 adb shell am force-stop com.raven.app.debug || true
}

run_instrumentation() {
    local report="$1" package="$2"
    shift 2
    local output="$report_dir/$report.txt"
    local raw="$report_dir/$report.raw"
    local runner="$package/androidx.test.runner.AndroidJUnitRunner"
    local rc=0
    set +e
    timeout --signal=TERM --kill-after=15 420 adb shell am instrument -w -r -e timeout_msec 180000 "$@" "$runner" < /dev/null > "$raw" 2>&1
    rc=$?
    set -e
    tr -d '\r' < "$raw" | tee "$output"
    rm -f "$raw"
    if [ "$rc" -eq 124 ] || [ "$rc" -eq 137 ]; then
        dump_hang_diagnostics "$report"
        return 1
    fi
    # A skipped isolation test can be reported as OK. Require each start and success
    # in this exact invocation, without a class-level retry masking a missing asset.
    if [[ "$report" == isolation-* ]]; then
        local check_args=()
        if [ "$report" = isolation-legacy ]; then check_args+=(--legacy); fi
        [ "$rc" -eq 0 ] && python3 -B scripts/site-isolation.py check "$output" "${check_args[@]}"
        return $?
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
    local retry_raw="$report_dir/$report-retry.raw"
    local retry_args=(-e class "$retry_classes")
    # Retain method selectors and their required instrumentation flags, including ravenRequirePin.
    if [[ "$*" == *"#"* ]]; then retry_args=("$@"); fi
    rc=0
    set +e
    timeout --signal=TERM --kill-after=15 420 adb shell am instrument -w -r -e timeout_msec 180000 "${retry_args[@]}" "$runner" < /dev/null > "$retry_raw" 2>&1
    rc=$?
    set -e
    tr -d '\r' < "$retry_raw" | tee "$retry_output"
    rm -f "$retry_raw"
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

# A file can declare several tests or just helpers. Only emit top-level test classes.
app_test_classes() {
    find app/src/androidTest/kotlin -type f -name '*.kt' -exec awk '
        FNR == 1 { pkg = "" }
        /^package[[:space:]]+/ { pkg = $2; sub(/\r$/, "", pkg) }
        /^(internal |public |open |final )*class[[:space:]]+/ {
            name = $0
            sub(/^(internal |public |open |final )*class[[:space:]]+/, "", name)
            sub(/[^A-Za-z0-9_].*$/, "", name)
            if (name ~ /Test$/) {
                if (!pkg) exit 1
                print pkg "." name
            }
        }
    ' {} + | sort -u
}

run_app_batches() {
    local package="$1"
    local batch=()
    local index=0
    local cls classes
    classes=$(app_test_classes) || return 1
    if [ -z "$classes" ]; then
        echo "No app instrumentation tests found" >&2
        return 1
    fi
    while IFS= read -r cls; do
        [ -z "$cls" ] && continue
        batch+=("$cls")
        if [ "${#batch[@]}" -ge "$APP_BATCH_SIZE" ]; then
            index=$((index + 1))
            run_instrumentation "app-batch-$index" "$package" -e class "$(IFS=,; echo "${batch[*]}")" || return 1
            batch=()
        fi
    done <<< "$classes"
    if [ "${#batch[@]}" -gt 0 ]; then
        index=$((index + 1))
        run_instrumentation "app-batch-$index" "$package" -e class "$(IFS=,; echo "${batch[*]}")" || return 1
    fi
    echo "Executed $index :app instrumentation batches (max $APP_BATCH_SIZE classes each)"
}

report_dir="$RUNNER_TEMP/device-instrumentation"
mkdir -p "$report_dir"
# Temporary diagnostics for the failing runtime suite: keep RAVEN_DIAG logcat even when the run aborts.
dump_raven_diagnostics() {
    if device_alive; then
        timeout 30 adb logcat -d -s RAVEN_DIAG:I > "$report_dir/raven-diagnostics.txt" 2>&1 || true
    else
        echo "DEVICE_OFFLINE" > "$report_dir/raven-diagnostics.txt"
    fi
}
trap dump_raven_diagnostics EXIT
started=$(timeout 10 adb shell date +%s.%3N 2>/dev/null | tr -d '\r' || true)
app_test_package=com.raven.app.debug.test
if [[ "$suite" == isolation-v* ]]; then
    selectors=$(python3 -B scripts/site-isolation.py selectors)
    run_instrumentation "$suite" "$app_test_package" -e ravenIsolationSchema "${suite#isolation-v}" -e class "$selectors"
elif [ "$suite" = "compatibility" ]; then
    sdk=$(adb shell getprop ro.build.version.sdk | tr -d '\r')
    if ! [[ "$sdk" =~ ^[1-9][0-9]*$ ]] || ! [ "$sdk" -gt 0 ]; then
        echo "Cannot determine device SDK for the compatibility suite" >&2
        exit 1
    fi
    if [ "$sdk" -lt 29 ]; then
        selectors=$(python3 -B scripts/site-isolation.py selectors --legacy)
        run_instrumentation isolation-legacy "$app_test_package" -e class "$selectors"
    fi
    run_instrumentation pinned-base "$app_test_package" -e ravenRequirePin true -e class com.raven.app.RustTransportAndroidTest#pinnedBasePreservesFrozenVideoRecords,com.raven.app.RustTransportAndroidTest#pinnedAccountReadsUseHostSession
    run_instrumentation apk-verification "$app_test_package" -e class com.raven.app.RavenApkVerificationAndroidTest
    run_instrumentation offline-gallery "$app_test_package" -e class com.raven.app.LanGalleryImportAndroidTest
else
    if [ "$app_mode" = "smoke" ]; then
        run_instrumentation "$suite-smoke" "$app_test_package" -e class com.raven.app.RavenSmokeAndroidTest
    elif [ "$app_mode" = "batched" ]; then
        run_app_batches "$app_test_package"
    fi
    if [ -n "$module" ]; then
        run_instrumentation "$module" "com.raven.app.core.$module.test"
    fi
fi

events="$report_dir/app-events.txt"
if [[ "$suite" == isolation-v* ]]; then events="$report_dir/$suite-events.txt"; fi
timeout 30 adb logcat -b events -d -s am_anr:I am_crash:I > "$events"
if grep -E 'am_(anr|crash)[[:space:]]*:[[:space:]]*\[[0-9]+,[0-9]+,com\.raven\.app([.,:])' "$events"; then
    echo "Raven process crashed or stopped responding during the device suite" >&2
    exit 1
fi
