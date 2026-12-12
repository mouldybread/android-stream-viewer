#!/usr/bin/env bash
# Smoke test for the debug APK on an Android emulator (P6, #9).
#
#   smoke-test.sh DEBUG_APK
#
# It installs the APK, starts the app and talks to its web server through `adb forward`. Requests
# arrive from loopback with Host 127.0.0.1:9090. The emulator has no go2rtc, so it does not test
# playback. The access code is read from the app's own preferences (debug build only) and is never
# printed. The lockout cases run last, because they lock the address for a minute.
set -uo pipefail

APK=${1:?usage: smoke-test.sh DEBUG_APK}
PKG=com.tpn.streamviewer
BASE=http://127.0.0.1:9090
WORK=$(mktemp -d)
trap 'rm -rf "$WORK"' EXIT
failures=0
CODE=""
AUTH=()

pass() { echo "ok   $1"; }
fail() { echo "FAIL $1"; failures=$((failures + 1)); }

expect() { # description wanted got
    if [ "$2" = "$3" ]; then pass "$1 ($3)"; else fail "$1: wanted $2, got $3"; fi
body_has() { :; }
}
