#!/usr/bin/env bash
# Playback tests for the debug APK on an Android emulator, against a fake go2rtc (P6c, #9).
#
#   playback-test.sh DEBUG_APK
#
# The fake go2rtc (scripts/ci/fake-go2rtc/) runs on the host: mediamtx serves generated H.264 over
# RTSP on port 8554 and a small HTTP server answers /api/streams on port 1984. The emulator
# reaches the host as 10.0.2.2, a private address, so the app accepts it. The tests use the Media3
# player, which reads RTSP, and check:
#   - the emulator reaches the fake go2rtc, and the app lists its streams without the source URLs,
#   - Media3 plays a camera, reports h264, stops, and the RTSP session closes,
#   - a tour switches cameras and never holds more than one RTSP session at a time,
#   - when the camera is unplugged, Media3 retries with the 5 and 10 second backoff, gives up, the
#     WebView takes over, and the switch is in the log.
# The access code is read from the app's own preferences (debug build only).
set -uo pipefail

APK=${1:?usage: playback-test.sh DEBUG_APK}
PKG=com.tpn.streamviewer
BASE=http://127.0.0.1:9090
GO2RTC=http://10.0.2.2:1984
HERE=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)
export FAKE_GO2RTC_DIR=${FAKE_GO2RTC_DIR:-${RUNNER_TEMP:-/tmp}/fake-go2rtc}
EVENTS="$FAKE_GO2RTC_DIR/events.log"
WORK=$(mktemp -d)
failures=0
CODE=""
AUTH=()
JSON=(-H 'Content-Type: application/json')

fake() { bash "$HERE/fake-go2rtc/fake-go2rtc.sh" "$@"; }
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

wait_health() {
    for _ in $(seq 1 90); do
        if [ "$(http "$BASE/api/health")" = "200" ]; then return 0; fi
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

device_state() {
    echo "---- device state ----"
    adb shell dumpsys power 2> /dev/null | grep -E 'mWakefulness=|Display Power' | head -n 4
    adb shell dumpsys activity activities 2> /dev/null | grep -E 'topResumedActivity|mResumedActivity' | head -n 3
    echo "app pid: $(app_pid)"
    adb logcat -d -b events 2> /dev/null | grep -E 'am_anr|am_proc_died|am_kill|am_destroy_activity' | tail -n 12
}

diagnostics() {
    echo "---- logcat (StreamViewer, Media3Player) ----"
    adb logcat -d -s StreamViewer:V Media3Player:V 2> /dev/null | tail -n 150
    echo "---- crashes ----"
    adb logcat -d -b crash 2> /dev/null | tail -n 60
    device_state
    fake diagnostics
}

# Runs one scenario on a fresh start of the app. When the system killed the app process during it
# (the emulator's Play services can restart and take the app with them), it runs once more.
scenario() { # name function
    local name=$1 fn=$2 attempt before pid_before pid_after
    for attempt in 1 2; do
        before=$failures
        echo "---- $name (attempt $attempt) ----"
        if ! launch; then
            fail "$name: the app did not start"
            return 1
        fi
        wait_until 40 status_is displayAttached true || echo "note: the screen did not attach"
        pid_before=$(app_pid)
        "$fn"
        fake plug cam1 > /dev/null 2>&1
        fake plug cam2 > /dev/null 2>&1
        if [ "$failures" -eq "$before" ]; then
            return 0
        fi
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

# ---- scenario: play one camera with Media3, then stop ----
scenario_play_stop() {
    : > "$EVENTS"
    expect "play cam1" 200 "$(play cam1)"
    if wait_until 60 status_is playback.codec h264; then
        pass "Media3 decodes the fake stream (codec h264)"
    else
        fail "Media3 did not report codec h264 within 60 s"
    fi
    http "${AUTH[@]}" "$BASE/api/status" > /dev/null
    expect "the saved player is media3" media3 "$(json player)"
    expect "the player in use is media3" media3 "$(json playback.player)"
    expect "a stream is playing" true "$(json playing)"
    if wait_until 20 events_have "open cam1"; then
        pass "the fake go2rtc has an RTSP reader on cam1"
    else
        fail "the fake go2rtc never saw a reader on cam1"
    fi
    expect "stop" 200 "$(http "${AUTH[@]}" -X POST "$BASE/api/stop")"
    if wait_until 20 events_have "close cam1"; then
        pass "the RTSP session closed after stop"
    else
        fail "the RTSP session on cam1 stayed open after stop"
    fi
    http "${AUTH[@]}" "$BASE/api/status" > /dev/null
    expect "nothing is playing after stop" false "$(json playing)"
}

# ---- scenario: a tour over two cameras, one RTSP session at a time ----
scenario_tour() {
    : > "$EVENTS"
    expect "tour start" 200 "$(post_json /api/tour/start '{"duration": 5}')"
    local seen="" cur n=0 end=$((SECONDS + 60))
    while [ "$SECONDS" -lt "$end" ]; do
        http "${AUTH[@]}" "$BASE/api/tour/status" > /dev/null
        cur=$(json currentStream)
        if [ -n "$cur" ] && [ "$cur" != "null" ] && [[ " $seen " != *" $cur "* ]]; then
            seen="$seen $cur"
            n=$((n + 1))
        fi
        if [ "$n" -ge 2 ] && opens_at_least 3; then break; fi
        sleep 1
    done
    http "${AUTH[@]}" "$BASE/api/tour/status" > /dev/null
    expect "the tour is active" true "$(json active)"
    if [ "$n" -ge 2 ]; then
        pass "the tour moved between cameras (current stream:$seen)"
    else
        fail "the tour did not move to a second camera (current stream:$seen)"
    fi
    if opens_at_least 3; then
        pass "three RTSP sessions were opened (cam1, cam2, cam1 again)"
    else
        fail "fewer than three RTSP sessions were opened: $(count_events open)"
    fi
    expect "stop" 200 "$(http "${AUTH[@]}" -X POST "$BASE/api/stop")"
    if wait_until 20 sessions_balanced; then
        pass "every RTSP session was closed after stop"
    else
        fail "RTSP sessions left open after stop: opened $(count_events open), closed $(count_events close)"
    fi
    echo "RTSP events (epoch seconds, event, camera):"
    sort -n "$EVENTS"
    expect "the most RTSP sessions open at once" 1 "$(max_open)"
    if events_have "open cam1" && events_have "open cam2"; then
        pass "both cameras were read"
    else
        fail "not both cameras were read"
    fi
}

# ---- scenario: the camera is unplugged while Media3 plays ----
scenario_unplugged() {
    : > "$EVENTS"
    expect "play cam1" 200 "$(play cam1)"
    if ! wait_until 60 status_is playback.codec h264; then
        fail "Media3 did not start before the unplug"
        return
    fi
    local t0 t1 waited attempts
    t0=$(date +%s)
    fake unplug cam1
    if wait_until 120 status_is playback.player webview; then
        waited=$(($(date +%s) - t0))
        pass "Media3 gave up and the WebView took over ($waited s after the unplug)"
    else
        fail "the player did not fall back to the WebView within 120 s"
        return
    fi
    t1=$(date +%s)
    http "${AUTH[@]}" "$BASE/api/status" > /dev/null
    expect "the saved player is still media3" media3 "$(json player)"
    http "${AUTH[@]}" "$BASE/api/logs" > /dev/null
    body_has "the switch is in the log" 'Media3 failed for cam1'

    attempts=$(rtsp_attempts "$t0")
    echo "RTSP connection attempts, seconds after the unplug: ${attempts:-none}"
    set -- $attempts
    if [ "$#" -ge 2 ] && [ "$1" -ge 4 ] && [ "$1" -le 30 ] && [ $(($2 - $1)) -ge 9 ]; then
        pass "the retries slowed down (first after $1 s, the next $(($2 - $1)) s later)"
    else
        fail "the retries did not follow the 5 and 10 second backoff: ${attempts:-none}"
    fi

    sleep 20
    if [ -z "$(rtsp_attempts "$((t1 + 2))")" ]; then
        pass "no more RTSP attempts while the WebView plays"
    else
        fail "RTSP attempts went on after the fallback: $(rtsp_attempts "$((t1 + 2))")"
    fi
    expect "stop" 200 "$(http "${AUTH[@]}" -X POST "$BASE/api/stop")"
}

# ---- install and start ----
adb wait-for-device
adb forward tcp:9090 tcp:9090
adb shell input keyevent KEYCODE_WAKEUP || true
adb shell svc power stayon true || true
adb shell settings put system screen_off_timeout 2147483647 || true
adb shell wm dismiss-keyguard || true
if ! adb install -r -g "$APK" > /dev/null; then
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

# ---- setup: the fake go2rtc, two cameras, the Media3 player ----
echo "---- setup ----"
wait_until 40 status_is displayAttached true || echo "note: the screen did not attach"
expect "the emulator reaches the fake go2rtc" 200 "$(post_json /api/discover "{\"serverUrl\": \"$GO2RTC\"}")"
body_has "discover lists cam1" 'cam1'
body_has "discover lists cam2" 'cam2'
body_lacks "discover returns no source URL" 'rtsp://'
CAMERAS='[{"name":"PlayOne","streamName":"cam1"},{"name":"PlayTwo","streamName":"cam2"}]'
expect "save the cameras" 200 "$(post_json /api/cameras "$CAMERAS")"
expect "an unknown player is refused" 400 "$(post_json /api/settings '{"player": "vlc"}')"
body_has "the error names the player field" 'player'
expect "choose the Media3 player" 200 "$(post_json /api/settings '{"player": "media3"}')"
expect "read the settings" 200 "$(http "${AUTH[@]}" "$BASE/api/settings")"
body_has "the player is media3" '"player": *"media3"'

scenario "play and stop" scenario_play_stop
scenario "tour" scenario_tour
scenario "unplugged camera" scenario_unplugged

# ---- crashes ----
if adb logcat -d -b crash | grep -q "Process: $PKG"; then
    fail "the app crashed during the test"
else
    pass "no crash"
fi

if [ "$failures" -ne 0 ]; then
    echo "$failures playback check(s) failed"
    diagnostics
    exit 1
fi
echo "All playback checks passed"
