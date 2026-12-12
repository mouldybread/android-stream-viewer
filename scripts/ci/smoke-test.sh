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
}

body_has() { # description extended-regex
    if grep -Eiq -- "$2" "$WORK/body"; then pass "$1"; else fail "$1: no match for $2"; fi
}

# Prints the HTTP status. The body goes to $WORK/body.
http() {
    curl -s -o "$WORK/body" -w '%{http_code}' --max-time 20 "$@" || true
}

wait_health() {
    for _ in $(seq 1 90); do
        if [ "$(http "$BASE/api/health")" = "200" ]; then return 0; fi
        sleep 2
    done
    return 1
}

# A fresh start, so the in-memory lockout and the debug timings are reset.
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

wait_log() { # text seconds
    local end=$((SECONDS + $2))
    while [ "$SECONDS" -lt "$end" ]; do
        http "${AUTH[@]}" "$BASE/api/logs" > /dev/null
        if grep -q -- "$1" "$WORK/body"; then return 0; fi
        sleep 2
    done
    return 1
}

# What the device was doing: asleep, which screen was on top, whether the app was killed or hung.
device_state() {
    echo "---- device state ----"
    adb shell dumpsys power 2> /dev/null | grep -E 'mWakefulness=|Display Power' | head -n 4
    adb shell dumpsys activity activities 2> /dev/null | grep -E 'topResumedActivity|mResumedActivity' | head -n 3
    echo "app pid: $(app_pid)"
    adb logcat -d -b events 2> /dev/null | grep -E 'am_anr|am_proc_died|am_kill|am_destroy_activity' | tail -n 12
}

diagnostics() {
    echo "---- logcat (StreamViewer) ----"
    adb logcat -d -s StreamViewer:V 2> /dev/null | tail -n 120
    echo "---- crashes ----"
    adb logcat -d -b crash 2> /dev/null | tail -n 60
    device_state
}

# A launch with a camera_name extra and its two checks. The emulator's Play services can restart in
# the first minutes, and the system then kills the app process because it holds a provider
# connection to them. When the process changed during the checks, they run again (up to 3 times).
intent_launch_checks() { # camera log-level log-text server-description report-description
    local camera=$1 level=$2 text=$3 server_desc=$4 report_desc=$5 attempt before after start
    for attempt in 1 2 3; do
        start=$failures
        adb logcat -c
        if ! launch --es camera_name "$camera"; then
            fail "the app did not start with the camera_name $camera"
            return
        fi
        before=$(app_pid)
        sleep 3
        expect "$server_desc" 200 "$(http "$BASE/api/health")"
        if adb logcat -d -s "StreamViewer:$level" | grep -q "$text"; then
            pass "$report_desc"
        else
            fail "$report_desc: not in the log"
        fi
        after=$(app_pid)
        if [ "$failures" -eq "$start" ]; then
            return
        fi
        if [ "$attempt" -lt 3 ] && [ "$before" != "$after" ]; then
            echo "note: the app process changed ($before to $after) in attempt $attempt, so the system killed it; running it again"
            device_state
            failures=$start
            continue
        fi
        return
    done
}

# ---- install and start ----
adb wait-for-device
adb forward tcp:9090 tcp:9090
# Keep the device awake: burn-in protection runs on timers, and a device that went to sleep
# would not run them. A screen that turns off is not what this test is about.
adb shell input keyevent KEYCODE_WAKEUP || true
adb shell svc power stayon true || true
adb shell settings put system screen_off_timeout 2147483647 || true
adb shell wm dismiss-keyguard || true
if ! adb install -r -g "$APK" > /dev/null; then
    echo "FAIL the APK did not install"
    exit 1
fi
adb logcat -c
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
JSON=(-H 'Content-Type: application/json')

# ---- public and unauthenticated ----
expect "health is public" 200 "$(http "$BASE/api/health")"
body_has "health body" '"status"'
expect "cameras without a code" 401 "$(http "$BASE/api/cameras")"
expect "cameras with the code" 200 "$(http "${AUTH[@]}" "$BASE/api/cameras")"
expect "the page without a code redirects to the sign-in" 302 "$(http "$BASE/")"
expect "X-Forwarded-For grants nothing" 401 "$(http -H 'X-Forwarded-For: 192.168.1.50' -H 'X-Real-IP: 192.168.1.50' "$BASE/api/cameras")"
expect "an unknown Host is refused" 403 "$(http "${AUTH[@]}" -H 'Host: evil.example:9090' "$BASE/api/cameras")"
expect "PUT is not allowed" 405 "$(http "${AUTH[@]}" -X PUT "$BASE/api/cameras")"
expect "a foreign Origin is refused" 403 "$(http "${AUTH[@]}" -X POST -H 'Origin: http://evil.example' "$BASE/api/stop")"
expect "a declared body over the cap" 413 "$(http "${AUTH[@]}" -X POST "${JSON[@]}" -H 'Content-Length: 70000' --data 'x' "$BASE/api/cameras")"

# ---- sign-in and sessions ----
status=$(http -D "$WORK/headers" -c "$WORK/jar" -X POST "${JSON[@]}" -d "{\"code\": \"$CODE\"}" "$BASE/api/login")
expect "sign-in with the code" 200 "$status"
cookie=$(grep -i '^set-cookie:' "$WORK/headers" | grep 'sv_session' || true)
if grep -qi 'HttpOnly' <<< "$cookie" && grep -qi 'SameSite=Strict' <<< "$cookie"; then
    pass "the session cookie is HttpOnly and SameSite=Strict"
else
    fail "the session cookie lacks HttpOnly or SameSite=Strict"
fi
expect "the cookie alone works" 200 "$(http -b "$WORK/jar" "$BASE/api/cameras")"
cp "$WORK/jar" "$WORK/jar.old"
expect "sign-out" 200 "$(http -b "$WORK/jar" -c "$WORK/jar" -X POST "$BASE/api/logout")"
expect "a signed-out cookie is refused" 401 "$(http -b "$WORK/jar.old" "$BASE/api/cameras")"

# ---- routes ----
CAMERAS='[{"name":"SmokeOne","streamName":"smoke1"},{"name":"SmokeTwo","streamName":"smoke2"}]'
expect "save two cameras" 200 "$(http "${AUTH[@]}" -X POST "${JSON[@]}" -d "$CAMERAS" "$BASE/api/cameras")"
expect "read the cameras" 200 "$(http "${AUTH[@]}" "$BASE/api/cameras")"
body_has "both cameras are listed" 'SmokeOne.*SmokeTwo|SmokeTwo.*SmokeOne'
expect "camera names" 200 "$(http "${AUTH[@]}" "$BASE/api/camera-names")"
body_has "camera names are listed" 'SmokeOne'
expect "a camera id with a quote is refused" 400 "$(http "${AUTH[@]}" -X POST "$BASE/api/camera/a%22b/toggle")"
expect "an unknown camera id" 404 "$(http "${AUTH[@]}" -X POST "$BASE/api/camera/nope/toggle")"
expect "discover refuses a public address" 400 "$(http "${AUTH[@]}" -X POST "${JSON[@]}" -d '{"serverUrl": "http://8.8.8.8:1984"}' "$BASE/api/discover")"
expect "config refuses a public go2rtc address" 400 "$(http "${AUTH[@]}" -X POST "${JSON[@]}" -d '{"go2rtcUrl": "http://8.8.8.8:1984", "streamName": "smoke1"}' "$BASE/api/config")"
expect "status" 200 "$(http "${AUTH[@]}" "$BASE/api/status")"
body_has "nothing is playing" '"playing": *false'
expect "stop while idle" 200 "$(http "${AUTH[@]}" -X POST "$BASE/api/stop")"
expect "settings" 200 "$(http "${AUTH[@]}" "$BASE/api/settings")"
body_has "the player is the WebView by default" '"player": *"webview"'
expect "burn-in status" 200 "$(http "${AUTH[@]}" "$BASE/api/burn-in/status")"
body_has "burn-in is every 120 minutes in the API" '"intervalMinutes": *120'

# ---- launch intents ----
intent_launch_checks smokeone D "Intent received with camera_name: smokeone" \
    "the server answers after a camera_name launch" "the camera_name extra was read"
intent_launch_checks nosuchcamera W "Camera not found: nosuchcamera" \
    "the server answers after an unknown camera_name" "an unknown camera is reported, not played"

# ---- burn-in with the debug timing extras ----
# The emulator's Play services can restart in the first minutes, and the system then kills the
# app process because it holds a provider connection to them. The burn-in timers live in the
# activity, so a killed process cannot blank. When the process changed, launch again (up to 3 times).
blanked=0
for attempt in 1 2 3; do
    if ! launch --ei debug_burn_in_interval_s 15 --ei debug_burn_in_duration_s 5; then
        fail "the app did not start with the burn-in extras"
        break
    fi
    before=$(app_pid)
    if wait_log "Burn-in protection: Screen blanked" 40; then
        blanked=1
        break
    fi
    after=$(app_pid)
    if [ "$before" = "$after" ]; then
        break
    fi
    echo "note: the app process changed ($before to $after) in attempt $attempt, so the system killed it"
    device_state
done
if [ "$blanked" -eq 1 ]; then
    pass "the screen blanked"
    if wait_log "Burn-in protection: Display restored" 30; then
        pass "the display was restored"
    else
        fail "the display was not restored"
        device_state
    fi
    expect "the server answers after a blank" 200 "$(http "$BASE/api/health")"
else
    fail "the screen did not blank"
    device_state
fi

# ---- lockout (last: it locks the address for a minute) ----
WRONG=999999
if [ "$CODE" = "$WRONG" ]; then WRONG=999998; fi
for _ in 1 2 3 4 5; do
    http -H "X-Access-Code: $WRONG" "$BASE/api/cameras" > /dev/null
done
expect "locked after five wrong codes" 429 "$(http -D "$WORK/lock" "${AUTH[@]}" "$BASE/api/cameras")"
if grep -qi '^retry-after:' "$WORK/lock"; then
    pass "the lockout names the seconds to wait"
else
    fail "the lockout has no Retry-After header"
fi

# ---- crashes ----
if adb logcat -d -b crash | grep -q "Process: $PKG"; then
    fail "the app crashed during the test"
else
    pass "no crash"
fi

if [ "$failures" -ne 0 ]; then
    echo "$failures smoke test check(s) failed"
    diagnostics
    exit 1
fi
echo "All smoke test checks passed"
