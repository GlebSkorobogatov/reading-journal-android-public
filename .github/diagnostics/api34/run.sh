#!/usr/bin/env bash
set -euo pipefail

diagnostics=app/build/android-diagnostics/api34
mkdir -p "$diagnostics"
adb logcat -b all -v threadtime > "$diagnostics/logcat.txt" 2>&1 &
logcat_pid=$!

finish() {
  local status=$?
  trap - EXIT
  timeout 15s adb logcat -b all -d -v threadtime > "$diagnostics/logcat-final.txt" 2>&1 || true
  kill "$logcat_pid" 2>/dev/null || true
  wait "$logcat_pid" 2>/dev/null || true
  exit "$status"
}
trap finish EXIT

api="$(adb shell getprop ro.build.version.sdk | tr -d '\r')"
printf '%s\n' "$api" > "$diagnostics/api-level.txt"
test "$api" = 34
python3 .github/scripts/run_android_instrumentation.py
