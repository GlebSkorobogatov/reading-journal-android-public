#!/usr/bin/env bash
set -euo pipefail

mkdir -p "$DIAGNOSTICS"
api="$(adb shell getprop ro.build.version.sdk | tr -d '\r')"
printf '%s\n' "$api" | tee "$DIAGNOSTICS/api-level.txt"
test "$api" = 34

adb logcat -v threadtime -s CalendarEditProbe:V > "$DIAGNOSTICS/calendar-probe-live.log" 2>&1 &
probe_pid=$!
finish() {
  local status=$?
  trap - EXIT
  timeout 15s adb logcat -d -v threadtime -s CalendarEditProbe:V > "$DIAGNOSTICS/calendar-probe.log" 2>&1 || true
  timeout 20s adb logcat -b all -d -v threadtime > "$DIAGNOSTICS/logcat.txt" 2>&1 || true
  kill "$probe_pid" 2>/dev/null || true
  wait "$probe_pid" 2>/dev/null || true
  exit "$status"
}
trap finish EXIT

printf 'Running %s#%s once with the original Compose tap\n' "$TEST_CLASS" "$TEST_METHOD"
./gradlew :app:connectedDebugAndroidTest \
  -Pandroid.injected.androidTest.leaveApksInstalledAfterRun=true \
  "-Pandroid.testInstrumentationRunnerArguments.class=$TEST_CLASS#$TEST_METHOD" \
  |& tee "$DIAGNOSTICS/connected-debug.log"
