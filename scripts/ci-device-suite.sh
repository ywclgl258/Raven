#!/usr/bin/env bash
set -euo pipefail

# The device job has already assembled all three APKs before starting the AVD.
if [[ "$1" == "runtime" ]]; then
    gradle_args=(--no-daemon --no-parallel --max-workers=1 '-Dorg.gradle.jvmargs=-Xmx2g -XX:MaxMetaspaceSize=512m -Dfile.encoding=UTF-8')
    timeout_arg=-Pandroid.testInstrumentationRunnerArguments.timeout_msec=180000
    ./gradlew :app:connectedDebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.notClass=com.raven.app.RavenSmokeAndroidTest "$timeout_arg" "${gradle_args[@]}"
    ./gradlew :core:media:connectedDebugAndroidTest "$timeout_arg" "${gradle_args[@]}"
    exit 0
fi
[[ "$1" == "navigation" ]] || { echo "Unknown device suite: $1" >&2; exit 2; }

# Keep the real navigation and Room tests offline. Running the installed APKs directly
# keeps extra Gradle and Unified Test Platform JVMs off the host during rendering.
adb shell svc wifi disable
adb shell svc data disable
adb install -r -t app/build/outputs/apk/debug/app-debug.apk
adb install -r -t app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
adb install -r -t core/database/build/outputs/apk/androidTest/debug/database-debug-androidTest.apk

run_instrumentation() {
    local report="$1" package="$2"
    shift 2
    local output="$RUNNER_TEMP/navigation-instrumentation/$report.txt"
    adb shell am instrument -w -r -e timeout_msec 180000 "$@" "$package/androidx.test.runner.AndroidJUnitRunner" | tr -d '\r' | tee "$output"
    # AndroidJUnitRunner can exit adb successfully even after a test failure or a lost process.
    grep -Eq '^OK \([1-9][0-9]* tests?\)$' "$output"
    grep -Fxq 'INSTRUMENTATION_CODE: -1' "$output"
}

mkdir -p "$RUNNER_TEMP/navigation-instrumentation"
run_instrumentation navigation com.raven.app.debug.test -e class com.raven.app.RavenSmokeAndroidTest
run_instrumentation database com.raven.app.core.database.test
