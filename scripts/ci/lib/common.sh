#!/usr/bin/env bash
# Shared helpers for the emulator scripts that run against the fake go2rtc (P6, #9). It is sourced,
# not run:
#
#   set -uo pipefail
#   source "$(dirname "${BASH_SOURCE[0]}")/lib/common.sh"
#
# smoke-test.sh keeps its own small copy of the helpers on purpose: it needs no fake go2rtc.

PKG=com.tpn.streamviewer
BASE=http://127.0.0.1:9090
GO2RTC=http://10.0.2.2:1984
CI_DIR=$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)
export FAKE_GO2RTC_DIR=${FAKE_GO2RTC_DIR:-${RUNNER_TEMP:-/tmp}/fake-go2rtc}
EVENTS="$FAKE_GO2RTC_DIR/events.log"
REQUESTS="$FAKE_GO2RTC_DIR/api-requests.log"
WORK=$(mktemp -d)
failures=0
CODE=""
AUTH=()
JSON=(-H 'Content-Type: application/json')
CAMERAS='[{"name":"PlayOne","streamName":"cam1"},{"name":"PlayTwo","streamName":"cam2"}]'

fake() { bash "$CI_DIR/fake-go2rtc/fake-go2rtc.sh" "$@"; }
trap 'fake stop > /dev/null 2>&1; rm -rf "$WORK"' EXIT

pass() { echo "ok   $1"; }
fail() { echo "FAIL $1"; failures=$((failures + 1)); }

expect() { # description wanted got
    if [ "$2" = "$3" ]; then pass "$1 ($3)"; else fail "$1: wanted $2, got $3"; fi
}

body_has() { # description extended-regex
    if grep -Eiq -- "$2" "$WORK/body"; then pass "$1"; else fail "$1: no match for $2"; fi
}

body_lacks() { # description extended-regex
    if grep -Eiq -- "$2" "$WORK/body"; then fail "$1: found $2"; else pass "$1"; fi
}

# Prints the HTTP status. The body goes to $WORK/body.
http() {
    curl -s -o "$WORK/body" -w '%{http_code}' --max-time 20 "$@" || true
}

post_json() { # path body
    http "${AUTH[@]}" -X POST "${JSON[@]}" -d "$2" "$BASE$1"
}

# A value from the JSON body of the last request, for example playback.player. Booleans are
# printed as true and false, null as null, and a missing value as nothing.
json() {
    python3 - "$1" "$WORK/body" <<'PY'
import json
import sys

try:
    value = json.load(open(sys.argv[2], encoding="utf-8"))
    for part in sys.argv[1].split("."):
        value = value[part]
    if isinstance(value, bool):
        print("true" if value else "false")
    elif value is None:
        print("null")
    else:
        print(value)
except Exception:
    print("")
PY
}

wait_until() { # seconds command...
    local end=$((SECONDS + $1))
    shift
    while [ "$SECONDS" -lt "$end" ]; do
        if "$@"; then return 0; fi
        sleep 2
    done
    return 1
}

status_is() { # json-path wanted
    http "${AUTH[@]}" "$BASE/api/status" > /dev/null
    [ "$(json "$1")" = "$2" ]
}

health_ok() {
    [ "$(http "$BASE/api/health")" = "200" ]
}

wait_health() {
    for _ in $(seq 1 90); do
        if health_ok; then return 0; fi
        sleep 2
    done
    return 1
}

wait_log() { # text seconds
    local end=$((SECONDS + $2))
    while [ "$SECONDS" -lt "$end" ]; do
        http "${AUTH[@]}" "$BASE/api/logs" > /dev/null
        if grep -q -- "$1" "$WORK/body"; then return 0; fi
        sleep 2
    done
    return 1
}

launch() { # extra `am start` arguments
    adb shell am force-stop "$PKG"
    sleep 1
    adb shell am start -n "$PKG/.MainActivity" "$@" > /dev/null
    wait_health
}

app_pid() {
    adb shell pidof "$PKG" 2> /dev/null | tr -d '\r'
}

read_code() {
    local xml found
    for _ in $(seq 1 30); do
        xml=$(adb shell "run-as $PKG cat shared_prefs/remote_access.xml" 2> /dev/null | tr -d '\r')
        found=$(sed -n 's/.*name="access_code">\([0-9]\{6\}\)<.*/\1/p' <<< "$xml" | head -n 1)
        if [ -n "$found" ]; then
            echo "$found"
            return 0
        fi
        sleep 2
    done
    return 1
}

# Burn-in runs on timers and a device that went to sleep would not run them.
keep_awake() {
    adb shell input keyevent KEYCODE_WAKEUP || true
    adb shell svc power stayon true || true
    adb shell settings put system screen_off_timeout 2147483647 || true
    adb shell wm dismiss-keyguard || true
}

# ---- the fake go2rtc's event log: one line per RTSP reader event ----
count_events() { # open|close
    local n
    n=$(grep -c " $1 " "$EVENTS" 2> /dev/null)
    echo "${n:-0}"
}

events_have() { # text
    grep -q -- "$1" "$EVENTS" 2> /dev/null
}

opens_at_least() { # count
    [ "$(count_events open)" -ge "$1" ]
}

sessions_balanced() {
    [ "$(count_events open)" = "$(count_events close)" ]
}

# The most RTSP sessions that were open at the same time.
max_open() {
    sort -n "$EVENTS" 2> /dev/null | awk '$2 == "open" { c++; if (c > m) m = c } $2 == "close" { c-- } END { print m + 0 }'
}

# Seconds after EPOCH at which the app opened an RTSP connection, one number per attempt
# (connections less than 3 seconds apart count as one attempt). Read from the mediamtx log.
rtsp_attempts() { # epoch seconds
    python3 - "$FAKE_GO2RTC_DIR/mediamtx.log" "$1" <<'PY'
import sys
import time

log_path = sys.argv[1]
start = float(sys.argv[2])
attempts = []
for line in open(log_path, encoding="utf-8", errors="replace"):
    text = line.rstrip()
    if "[RTSP]" not in text or "[conn " not in text or not text.endswith("opened"):
        continue
    try:
        when = time.mktime(time.strptime(text[:19], "%Y/%m/%d %H:%M:%S"))
    except ValueError:
        continue
    if when < start - 1:
        continue
    if attempts and when - attempts[-1] < 3:
        continue
    attempts.append(when)
print(" ".join(str(int(a - start)) for a in attempts))
PY
}

# The times (epoch seconds, one per line) of the stream page's WebSocket requests to the fake
# go2rtc since EPOCH.
ws_requests() { # epoch
    python3 - "$REQUESTS" "$1" <<'PY'
import sys

path, start = sys.argv[1], float(sys.argv[2])
try:
    lines = open(path, encoding="utf-8", errors="replace").read().splitlines()
except OSError:
    lines = []
for line in lines:
    parts = line.split(" ", 2)
    if len(parts) != 3 or not parts[2].startswith("/api/ws"):
        continue
    try:
        when = float(parts[0])
    except ValueError:
        continue
    if when >= start:
        print("%.1f" % when)
PY
}

ws_count_at_least() { # epoch count
    [ "$(ws_requests "$1" | wc -l)" -ge "$2" ]
}

device_state() {
    echo "---- device state ----"
    adb shell dumpsys power 2> /dev/null | grep -E 'mWakefulness=|Display Power' | head -n 4
    adb shell dumpsys activity activities 2> /dev/null | grep -E 'topResumedActivity|mResumedActivity' | head -n 3
    echo "app pid: $(app_pid)"
    adb logcat -d -b events 2> /dev/null | grep -E 'am_anr|am_proc_died|am_kill|am_destroy_activity' | tail -n 12
}

# The whole Media3 log, not a tail: the first attempt of a scenario is the one that matters.
# ExoPlayerImplInternal and the RTSP tags carry the cause behind an ERROR_CODE.
media3_log() {
    echo "---- Media3 logcat (full) ----"
    adb logcat -d -s Media3Player:V ExoPlayerImplInternal:V RtspClient:V RtspMediaPeriod:V 2> /dev/null
}

# True when the app has written the go2rtc address to its preferences file.
prefs_has_url() {
    adb shell "run-as $PKG cat shared_prefs/app_prefs.xml" 2> /dev/null | grep -q go2rtc_server_url
}

# What the app saved: the files in shared_prefs, the whole app_prefs.xml (the go2rtc address is
# one key in it), and what the server log says about the saved address.
prefs_dump() {
    echo "---- saved preferences and server log ----"
    adb shell "run-as $PKG ls -l shared_prefs" 2> /dev/null | tr -d '\r'
    adb shell "run-as $PKG cat shared_prefs/app_prefs.xml" 2> /dev/null | tr -d '\r' || true
    http "${AUTH[@]}" "$BASE/api/logs" > /dev/null
    grep -E "Loaded go2rtc URL|go2rtc server URL saved|Intent:|Queued|Playing|Tour stopped" "$WORK/body" | tail -n 20
}

diagnostics() {
    echo "---- logcat (StreamViewer, StreamViewerService, BootReceiver) ----"
    adb logcat -d -s StreamViewer:V StreamViewerService:V BootReceiver:V 2> /dev/null | tail -n 200
    media3_log
    echo "---- crashes ----"
    adb logcat -d -b crash 2> /dev/null | tail -n 60
    device_state
    fake diagnostics
}

# Runs one scenario on a fresh start of the app (extra arguments go to `am start`). The Media3
# player is selected again first, so an earlier scenario that fell back to the WebView cannot
# change this one. When the system killed the app process during it (the emulator's Play services
# can restart and take the app with them), it runs once more.
scenario() { # name function [am start arguments...]
    local name=$1 fn=$2 attempt before pid_before pid_after
    shift 2
    for attempt in 1 2; do
        before=$failures
        echo "---- $name (attempt $attempt) ----"
        if ! launch "$@"; then
            fail "$name: the app did not start"
            return 1
        fi
        wait_until 40 status_is displayAttached true || echo "note: the screen did not attach"
        post_json /api/settings '{"player": "media3"}' > /dev/null
        pid_before=$(app_pid)
        "$fn"
        fake plug cam1 > /dev/null 2>&1
        fake plug cam2 > /dev/null 2>&1
        if [ "$failures" -eq "$before" ]; then
            return 0
        fi
        media3_log
        prefs_dump
        pid_after=$(app_pid)
        if [ "$attempt" -eq 1 ] && [ "$pid_before" != "$pid_after" ]; then
            echo "note: the app process changed ($pid_before to $pid_after) during $name, so the system killed it; running it again"
            device_state
            failures=$before
            continue
        fi
        return 1
    done
}

play() { # camera
    post_json /api/config "{\"go2rtcUrl\": \"$GO2RTC\", \"streamName\": \"$1\"}"
}

# Installs the APK, starts the fake go2rtc and the app, reads the access code, and sets up the
# two cameras and the Media3 player. Exits when a step the tests cannot do without fails.
prepare_app() { # apk
    adb wait-for-device
    adb forward tcp:9090 tcp:9090
    keep_awake
    if ! adb install -r -g "$1" > /dev/null; then
        echo "FAIL the APK did not install"
        exit 1
    fi
    adb logcat -c
    if ! fake start; then
        echo "FAIL the fake go2rtc did not start"
        fake diagnostics
        exit 1
    fi
    if ! launch; then
        echo "FAIL the web server did not answer /api/health"
        diagnostics
        exit 1
    fi
    if ! CODE=$(read_code); then
        echo "FAIL the access code was not found"
        diagnostics
        exit 1
    fi
    echo "::add-mask::$CODE"
    AUTH=(-H "X-Access-Code: $CODE")

    echo "---- setup ----"
    wait_until 40 status_is displayAttached true || echo "note: the screen did not attach"
    expect "the emulator reaches the fake go2rtc" 200 "$(post_json /api/discover "{\"serverUrl\": \"$GO2RTC\"}")"
    body_has "discover lists cam1" 'cam1'
    body_has "discover lists cam2" 'cam2'
    body_lacks "discover returns no source URL" 'rtsp://'
    if wait_until 20 prefs_has_url; then
        pass "the go2rtc address is saved on the device"
    else
        fail "the go2rtc address was not saved on the device"
    fi
    expect "save the cameras" 200 "$(post_json /api/cameras "$CAMERAS")"
    expect "an unknown player is refused" 400 "$(post_json /api/settings '{"player": "vlc"}')"
    body_has "the error names the player field" 'player'
    expect "choose the Media3 player" 200 "$(post_json /api/settings '{"player": "media3"}')"
    expect "read the settings" 200 "$(http "${AUTH[@]}" "$BASE/api/settings")"
    body_has "the player is media3" '"player": *"media3"'
    prefs_dump
}

# The end of a script: the crash check and the verdict. $1 names the script in the summary.
finish() { # name
    if adb logcat -d -b crash | grep -q "Process: $PKG"; then
        fail "the app crashed during the test"
    else
        pass "no crash"
    fi
    if [ "$failures" -ne 0 ]; then
        echo "$failures $1 check(s) failed"
        diagnostics
        exit 1
    fi
    echo "All $1 checks passed"
}
