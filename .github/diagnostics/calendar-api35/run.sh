#!/usr/bin/env bash
set -euo pipefail

mkdir -p "$DIAGNOSTICS"
test "$(adb devices | awk 'NR > 1 && $2 == "device" { count++ } END { print count+0 }')" = 1
api="$(adb shell getprop ro.build.version.sdk | tr -d '\r')"
printf '%s\n' "$api" | tee "$DIAGNOSTICS/api-level.txt"
test "$api" = 35

adb logcat -v threadtime -s CalendarEditProbe:I > "$DIAGNOSTICS/live-probe.log" &
probe_pid=$!
finish() {
  local status=$?
  kill "$probe_pid" 2>/dev/null || true
  wait "$probe_pid" 2>/dev/null || true
  awk '/CalendarEditProbe: scenario=(fixture|room) phase=/' \
    "$DIAGNOSTICS/live-probe.log" > "$DIAGNOSTICS/calendar-probe.log"
  exit "$status"
}
trap finish EXIT

./gradlew :app:connectedDebugAndroidTest --console=plain \
  "-Pandroid.testInstrumentationRunnerArguments.class=$TEST_CASES"
