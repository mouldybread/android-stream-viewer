#!/usr/bin/env bash
# Runs the emulator test scripts one after the other and fails if any of them fails, so a red
# smoke test does not hide the playback, performance and lifecycle tests (and the other way round).
#
#   run-emulator-tests.sh DEBUG_APK
set -uo pipefail

APK=${1:?usage: run-emulator-tests.sh DEBUG_APK}
HERE=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)
status=0

echo "======== smoke test ========"
bash "$HERE/smoke-test.sh" "$APK" || status=1

echo "======== playback tests ========"
bash "$HERE/playback-test.sh" "$APK" || status=1

echo "======== performance and memory tests ========"
bash "$HERE/performance-test.sh" "$APK" || status=1

echo "======== lifecycle tests ========"
bash "$HERE/lifecycle-test.sh" "$APK" || status=1

if [ "$status" -ne 0 ]; then
    echo "At least one emulator test script failed"
fi
exit "$status"
