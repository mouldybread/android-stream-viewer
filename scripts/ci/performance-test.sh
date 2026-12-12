#!/usr/bin/env bash
# Performance and memory checks for the debug APK on an Android emulator, against the fake go2rtc
# (P6e, #9).
#
#   performance-test.sh DEBUG_APK
#
# The emulator decodes in software on a shared CI machine, so these numbers say nothing about a
# Chromecast with Google TV. They catch regressions and leaks, and the bounds are loose on purpose.
# Every number is printed, so the bounds can be tightened from real runs. Scenarios:
#   - time to first picture: from POST /api/config to the codec showing in /api/status, three times,
#   - steady playback: 60 seconds of the 15 fps test stream with no reconnect and few dropped
#     frames, and the picture size, frame rate and live-edge lag when the player reports them,
#   - memory: many camera switches, then the app's memory compared with the start. A player that is
#     not released on a switch shows up as growth.
set -uo pipefail

APK=${1:?usage: performance-test.sh DEBUG_APK}
source "$(dirname "${BASH_SOURCE[0]}")/lib/common.sh"

# Bounds. The stream is 640x360 at 15 fps (scripts/ci/fake-go2rtc).
FIRST_PICTURE_MAX_MS=20000
STEADY_SECONDS=60
STREAM_FPS=15
DROPPED_MAX_PERCENT=25
LIVE_LAG_MAX_MS=3000
SWITCHES=40
SWITCH_PAUSE_S=2
OPENS_MIN=30
PSS_GROWTH_MAX_KB=81920
JAVA_GROWTH_MAX_KB=32768

now_ms() {
    date +%s%N | cut -b1-13
}

# The most RTSP sessions that were open at the same time. The event log is emptied while a stream
# plays, so the close of that session can be the first line; a close with nothing open is ignored.
max_open_sessions() {
    sort -n "$EVENTS" 2> /dev/null | awk '$2 == "open" { c++; if (c > m) m = c } $2 == "close" && c > 0 { c-- } END { print m + 0 }'
}

# A number from `dumpsys meminfo` of the app, in kB. KEY is pss, java or native.
mem_kb() { # key
    adb shell dumpsys meminfo "$PKG" 2> /dev/null | tr -d '\r' | python3 -c '
import re
import sys

text = sys.stdin.read()
patterns = {
    "pss": [r"TOTAL PSS:\s+(\d+)", r"^\s*TOTAL\s+(\d+)"],
    "java": [r"Java Heap:\s+(\d+)"],
    "native": [r"Native Heap:\s+(\d+)"],
}[sys.argv[1]]
for pattern in patterns:
    match = re.search(pattern, text, re.M)
    if match:
        print(match.group(1))
        break
' "$1"
}

# Sets PSS_KB, JAVA_KB and NATIVE_KB and prints them.
mem_snapshot() { # label
    PSS_KB=$(mem_kb pss)
    JAVA_KB=$(mem_kb java)
    NATIVE_KB=$(mem_kb native)
    echo "memory $1: pss ${PSS_KB:-?} kB, java heap ${JAVA_KB:-?} kB, native heap ${NATIVE_KB:-?} kB, pid $(app_pid)"
}

# Prints the milliseconds from the play request to the codec showing in /api/status. The poll
# interval and the HTTP calls add a few hundred milliseconds.
time_to_picture() { # camera
    local t0 end code
    t0=$(now_ms)
    code=$(play "$1")
    if [ "$code" != "200" ]; then
        echo "play $1 answered $code" >&2
        return 1
    fi
    end=$((SECONDS + 40))
    while [ "$SECONDS" -lt "$end" ]; do
        http "${AUTH[@]}" "$BASE/api/status" > /dev/null
        if [ "$(json playback.codec)" = "h264" ]; then
            echo $(($(now_ms) - t0))
            return 0
        fi
        sleep 0.3
    done
    return 1
}

# ---- scenario: time to first picture ----
scenario_first_picture() {
    local times="" ms i
    for i in 1 2 3; do
        if ! ms=$(time_to_picture cam1); then
            fail "no picture within 40 s (try $i)"
            return
        fi
        times="$times $ms"
        expect "stop" 200 "$(http "${AUTH[@]}" -X POST "$BASE/api/stop")"
        sleep 3
    done
    echo "time to first picture (ms):$times"
    local max=0 t
    for t in $times; do
        if [ "$t" -gt "$max" ]; then max=$t; fi
    done
    if [ "$max" -le "$FIRST_PICTURE_MAX_MS" ]; then
        pass "every start showed a picture within $FIRST_PICTURE_MAX_MS ms (slowest $max ms)"
    else
        fail "the slowest start took $max ms, above $FIRST_PICTURE_MAX_MS ms"
    fi
}

# ---- scenario: steady playback ----
scenario_steady() {
    expect "play cam1" 200 "$(play cam1)"
    if ! wait_until 60 status_is playback.codec h264; then
        fail "Media3 did not start"
        return
    fi
    sleep 5
    http "${AUTH[@]}" "$BASE/api/status" > /dev/null
    local dropped0 reconnects0 dropped1 reconnects1
    dropped0=$(json playback.droppedFrames)
    reconnects0=$(json playback.reconnects)
    echo "after the first 5 s: dropped ${dropped0:-?}, reconnects ${reconnects0:-?}"
    sleep "$STEADY_SECONDS"
    http "${AUTH[@]}" "$BASE/api/status" > /dev/null
    dropped1=$(json playback.droppedFrames)
    reconnects1=$(json playback.reconnects)
    local fps width height lag
    fps=$(json playback.fps)
    width=$(json playback.width)
    height=$(json playback.height)
    lag=$(json playback.liveEdgeLagMs)
    echo "playback after $STEADY_SECONDS s more: dropped ${dropped1:-?}, reconnects ${reconnects1:-?}, fps ${fps:-?}, ${width:-?}x${height:-?}, live-edge lag ${lag:-?} ms"
    expect "still playing" true "$(json playing)"
    expect "no reconnect during steady playback" "${reconnects0:-0}" "${reconnects1:-0}"

    if [[ "$dropped0" =~ ^[0-9]+$ && "$dropped1" =~ ^[0-9]+$ ]]; then
        local delta=$((dropped1 - dropped0)) expected=$((STREAM_FPS * STEADY_SECONDS))
        local limit=$((expected * DROPPED_MAX_PERCENT / 100))
        if [ "$delta" -le "$limit" ]; then
            pass "$delta of about $expected frames dropped (the limit is $limit)"
        else
            fail "$delta of about $expected frames dropped, above $limit"
        fi
    else
        fail "the dropped frame count is missing from /api/status"
    fi

    if [ -n "$width" ] && [ "$width" != "null" ]; then
        expect "the picture size" 640x360 "${width}x${height}"
    else
        echo "note: the player reports no picture size"
    fi
    if [ -n "$fps" ] && [ "$fps" != "null" ]; then
        if awk -v f="$fps" -v n="$STREAM_FPS" 'BEGIN { exit !(f >= n - 2 && f <= n + 2) }'; then
            pass "the reported frame rate is $fps"
        else
            fail "the reported frame rate is $fps, not near $STREAM_FPS"
        fi
    else
        echo "note: the player reports no frame rate"
    fi
    if [ -n "$lag" ] && [ "$lag" != "null" ]; then
        if [ "$lag" -le "$LIVE_LAG_MAX_MS" ]; then
            pass "the live-edge lag is $lag ms"
        else
            fail "the live-edge lag is $lag ms, above $LIVE_LAG_MAX_MS ms"
        fi
    else
        echo "note: Media3 over RTSP reports no live-edge lag (null), so there is nothing to check"
    fi
    expect "stop" 200 "$(http "${AUTH[@]}" -X POST "$BASE/api/stop")"
}

# ---- scenario: memory after many camera switches ----
scenario_memory() {
    : > "$EVENTS"
    expect "play cam1" 200 "$(play cam1)"
    if ! wait_until 60 status_is playback.codec h264; then
        fail "Media3 did not start"
        return
    fi
    local i cam pid0 pid1
    for i in 1 2 3 4 5 6; do
        cam=cam$((i % 2 + 1))
        play "$cam" > /dev/null
        sleep "$SWITCH_PAUSE_S"
    done
    sleep 5
    pid0=$(app_pid)
    mem_snapshot "at the start"
    local start_pss=$PSS_KB start_java=$JAVA_KB
    if [ -z "$start_pss" ]; then
        fail "dumpsys meminfo gave no total for the app"
        return
    fi
    : > "$EVENTS"
    for i in $(seq 1 "$SWITCHES"); do
        cam=cam$((i % 2 + 1))
        play "$cam" > /dev/null
        sleep "$SWITCH_PAUSE_S"
        if [ $((i % 10)) -eq 0 ]; then mem_snapshot "after $i switches"; fi
    done
    if wait_until 60 status_is playback.codec h264; then
        pass "the stream still plays after $SWITCHES switches"
    else
        fail "the stream did not play after $SWITCHES switches"
    fi
    sleep 5
    pid1=$(app_pid)
    mem_snapshot "at the end"
    expect "the app process lived through the switches" "$pid0" "$pid1"
    local opens peak
    opens=$(count_events open)
    if [ "$opens" -ge "$OPENS_MIN" ]; then
        pass "$opens RTSP sessions were opened by $SWITCHES switches"
    else
        fail "only $opens RTSP sessions were opened by $SWITCHES switches (at least $OPENS_MIN)"
    fi
    peak=$(max_open_sessions)
    expect "the most RTSP sessions open at once" 1 "$peak"
    if [ "$peak" != "1" ]; then
        echo "---- RTSP events: $(wc -l < "$EVENTS") lines, the first 12 (cat -A shows hidden characters) ----"
        head -n 12 "$EVENTS" | cat -A
    fi

    if [ -n "$PSS_KB" ] && [ -n "$start_pss" ]; then
        local grown=$((PSS_KB - start_pss))
        if [ "$grown" -le "$PSS_GROWTH_MAX_KB" ]; then
            pass "total memory changed by $grown kB over $SWITCHES switches (the limit is $PSS_GROWTH_MAX_KB kB)"
        else
            fail "total memory grew by $grown kB over $SWITCHES switches, above $PSS_GROWTH_MAX_KB kB"
        fi
    fi
    if [ -n "$JAVA_KB" ] && [ -n "$start_java" ]; then
        local java_grown=$((JAVA_KB - start_java))
        if [ "$java_grown" -le "$JAVA_GROWTH_MAX_KB" ]; then
            pass "the Java heap changed by $java_grown kB (the limit is $JAVA_GROWTH_MAX_KB kB)"
        else
            fail "the Java heap grew by $java_grown kB, above $JAVA_GROWTH_MAX_KB kB"
        fi
    else
        echo "note: dumpsys meminfo gave no Java heap figure"
    fi
    expect "stop" 200 "$(http "${AUTH[@]}" -X POST "$BASE/api/stop")"
    if wait_until 20 sessions_balanced; then
        pass "every RTSP session was closed after stop"
    else
        fail "RTSP sessions left open after stop: opened $(count_events open), closed $(count_events close)"
    fi
}

prepare_app "$APK"

scenario "time to first picture" scenario_first_picture
scenario "steady playback" scenario_steady
scenario "memory over many switches" scenario_memory

finish performance
