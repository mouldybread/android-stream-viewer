#!/usr/bin/env bash
# Playback tests for the debug APK on an Android emulator, against a fake go2rtc (P6c and P6d, #9).
#
#   playback-test.sh DEBUG_APK
#
# The fake go2rtc (scripts/ci/fake-go2rtc/) runs on the host: mediamtx serves generated H.264 over
# RTSP on port 8554 and a small HTTP server answers /api/streams on port 1984. The emulator
# reaches the host as 10.0.2.2, a private address, so the app accepts it. The Media3 player reads
# RTSP; the WebView player reads a WebSocket that the fake go2rtc refuses. Scenarios:
#   - Media3 plays a camera, reports h264, stops, and the RTSP session closes,
#   - a tour switches cameras and never holds more than one RTSP session at a time,
#   - an unplugged camera: Media3 retries with the 5 and 10 second backoff, gives up, the WebView
#     takes over, and the switch is in the log,
#   - a launch intent with a camera named 1, and a launch intent while a stream plays,
#   - POST /api/stop during a tour and during a burn-in blank, burn-in turned off during a blank,
#   - the WebView page retries with growing delays when go2rtc refuses the stream.
# The access code is read from the app's own preferences (debug build only).
set -uo pipefail

APK=${1:?usage: playback-test.sh DEBUG_APK}
source "$(dirname "${BASH_SOURCE[0]}")/lib/common.sh"

BLANK_ARGS=(--ei debug_burn_in_interval_s 60 --ei debug_burn_in_duration_s 40)
CAMERAS_WITH_ONE='[{"name":"PlayOne","streamName":"cam1"},{"name":"PlayTwo","streamName":"cam2"},{"name":"1","streamName":"cam2"}]'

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
    local t0 t1 waited attempts all_attempts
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

    # The mediamtx log has whole seconds, so a connection that was opened just before the unplug
    # (a second one from the player's own start) shows up as -1 or 0. A retry is never earlier than
    # about 5 s after the unplug, so anything under 3 s is not a retry.
    all_attempts=$(rtsp_attempts "$t0")
    attempts=$(tr ' ' '\n' <<< "$all_attempts" | awk '$1 != "" && $1 >= 3 { printf "%s ", $1 }' | sed 's/ $//')
    echo "RTSP connection attempts, seconds after the unplug: ${attempts:-none} (all, including any from before the unplug: ${all_attempts:-none})"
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

# ---- scenario: a cold start with a camera named 1 (a launcher sends the number as an int) ----
scenario_intent_numeric() {
    if wait_until 40 status_is streamName cam2; then
        pass "the camera named 1 started from the intent (stream cam2)"
    else
        fail "the camera named 1 did not start from the intent"
    fi
    http "${AUTH[@]}" "$BASE/api/status" > /dev/null
    expect "a stream is playing" true "$(json playing)"
    if wait_until 60 status_is playback.codec h264; then
        pass "Media3 decodes it (codec h264)"
    else
        fail "Media3 did not report codec h264 within 60 s"
    fi
    if adb logcat -d -s StreamViewer:D | grep -q "Intent received with camera_name: 1"; then
        pass "the numeric extra was read"
    else
        fail "the numeric extra was not read"
    fi
    expect "stop" 200 "$(http "${AUTH[@]}" -X POST "$BASE/api/stop")"
}

# ---- scenario: a launch intent while a stream plays (the activity is singleTask) ----
scenario_intent_while_playing() {
    : > "$EVENTS"
    expect "play cam1" 200 "$(play cam1)"
    if ! wait_until 60 status_is playback.codec h264; then
        fail "Media3 did not start before the intent"
        return
    fi
    adb shell am start -n "$PKG/.MainActivity" --es camera_name PlayTwo > /dev/null
    if wait_until 40 status_is streamName cam2; then
        pass "an intent while a stream played switched to PlayTwo (stream cam2)"
    else
        fail "the intent did not switch the camera"
    fi
    if wait_until 40 opens_at_least 2; then
        pass "the new camera opened an RTSP session"
    else
        fail "the new camera never opened an RTSP session"
    fi
    expect "the server answers" 200 "$(http "$BASE/api/health")"
    expect "stop" 200 "$(http "${AUTH[@]}" -X POST "$BASE/api/stop")"
    if wait_until 20 sessions_balanced; then
        pass "every RTSP session was closed after stop"
    else
        fail "RTSP sessions left open after stop: opened $(count_events open), closed $(count_events close)"
    fi
    expect "the most RTSP sessions open at once" 1 "$(max_open)"
}

# ---- scenario: POST /api/stop during a tour ----
scenario_stop_during_tour() {
    : > "$EVENTS"
    expect "tour start" 200 "$(post_json /api/tour/start '{"duration": 5}')"
    if wait_until 40 opens_at_least 1; then
        pass "the tour opened its first camera"
    else
        fail "the tour opened no camera"
    fi
    expect "stop during the tour" 200 "$(http "${AUTH[@]}" -X POST "$BASE/api/stop")"
    if wait_until 20 status_is tourActive false; then
        pass "the tour is over in /api/status"
    else
        fail "/api/status still says a tour is active"
    fi
    http "${AUTH[@]}" "$BASE/api/tour/status" > /dev/null
    expect "the tour is not active" false "$(json active)"
    if wait_until 20 sessions_balanced; then
        pass "every RTSP session was closed"
    else
        fail "RTSP sessions left open: opened $(count_events open), closed $(count_events close)"
    fi
    local opened
    opened=$(count_events open)
    sleep 12
    expect "no camera opened after the stop, so the tour did not resume" "$opened" "$(count_events open)"
    http "${AUTH[@]}" "$BASE/api/status" > /dev/null
    expect "nothing is playing" false "$(json playing)"
}

# ---- scenario: POST /api/stop during a burn-in blank ----
scenario_stop_during_blank() {
    : > "$EVENTS"
    expect "burn-in is on" 200 "$(post_json /api/burn-in/toggle '{"enabled": true}')"
    expect "play cam1" 200 "$(play cam1)"
    if ! wait_until 40 status_is playback.codec h264; then
        fail "Media3 did not start before the blank"
        return
    fi
    if ! wait_log "Burn-in protection: Screen blanked" 90; then
        fail "the screen did not blank within 90 s"
        return
    fi
    pass "the screen blanked while a stream played"
    expect "stop during the blank" 200 "$(http "${AUTH[@]}" -X POST "$BASE/api/stop")"
    http "${AUTH[@]}" "$BASE/api/status" > /dev/null
    expect "nothing is playing" false "$(json playing)"
    if wait_log "Burn-in protection: Display restored" 60; then
        pass "the blank ended"
    else
        fail "the blank did not end within 60 s"
    fi
    local opened
    opened=$(count_events open)
    sleep 6
    http "${AUTH[@]}" "$BASE/api/status" > /dev/null
    expect "the stream did not come back after the blank" false "$(json playing)"
    expect "no camera opened after the blank" "$opened" "$(count_events open)"
    expect "the server answers" 200 "$(http "$BASE/api/health")"
}

# ---- scenario: burn-in turned off during a blank brings the picture back at once ----
scenario_toggle_during_blank() {
    : > "$EVENTS"
    expect "burn-in is on" 200 "$(post_json /api/burn-in/toggle '{"enabled": true}')"
    expect "play cam1" 200 "$(play cam1)"
    if ! wait_until 40 status_is playback.codec h264; then
        fail "Media3 did not start before the blank"
        return
    fi
    if ! wait_log "Burn-in protection: Screen blanked" 90; then
        fail "the screen did not blank within 90 s"
        return
    fi
    pass "the screen blanked while a stream played"
    local t0=$SECONDS
    expect "turn burn-in off during the blank" 200 "$(post_json /api/burn-in/toggle '{"enabled": false}')"
    if wait_log "Burn-in protection: Display restored" 20; then
        pass "the display came back $((SECONDS - t0)) s after burn-in was turned off (the blank lasts 40 s)"
    else
        fail "the display did not come back within 20 s of turning burn-in off"
    fi
    http "${AUTH[@]}" "$BASE/api/burn-in/status" > /dev/null
    body_has "burn-in is reported as off" '"enabled": *false'
    if wait_until 60 status_is playback.codec h264; then
        pass "the stream came back after the blank"
    else
        fail "the stream did not come back within 60 s"
    fi
    expect "stop" 200 "$(http "${AUTH[@]}" -X POST "$BASE/api/stop")"
    expect "burn-in is on again" 200 "$(post_json /api/burn-in/toggle '{"enabled": true}')"
}

# ---- scenario: the WebView page backs off when go2rtc refuses the stream ----
webview_backoff_checks() {
    local t0 t1 times gaps
    t0=$(date +%s)
    expect "play cam1 with the WebView" 200 "$(play cam1)"
    if ! wait_until 120 ws_count_at_least "$t0" 4; then
        fail "fewer than 4 stream socket requests in 120 s: $(ws_requests "$t0" | tr '\n' ' ')"
        return
    fi
    times=$(ws_requests "$t0")
    gaps=$(awk 'NR > 1 { printf "%d ", $1 - p + 0.5 } { p = $1 }' <<< "$times")
    echo "stream socket requests (epoch seconds): $(tr '\n' ' ' <<< "$times")"
    echo "gaps between them (seconds): $gaps"
    set -- $gaps
    if [ "$#" -ge 3 ] && [ "$1" -ge 4 ] && [ $(($2 - $1)) -ge 3 ] && [ $(($3 - $2)) -ge 6 ]; then
        pass "the page's retries slowed down (gaps $1, $2 and $3 s)"
    else
        fail "the page's retries did not slow down: $gaps"
    fi
    expect "stop" 200 "$(http "${AUTH[@]}" -X POST "$BASE/api/stop")"
    t1=$(date +%s)
    sleep 12
    if [ -z "$(ws_requests "$((t1 + 2))")" ]; then
        pass "the page made no more requests after the stop"
    else
        fail "the page kept asking go2rtc after the stop: $(ws_requests "$((t1 + 2))" | tr '\n' ' ')"
    fi
}

scenario_webview_backoff() {
    expect "choose the WebView player" 200 "$(post_json /api/settings '{"player": "webview"}')"
    webview_backoff_checks
    expect "choose the Media3 player again" 200 "$(post_json /api/settings '{"player": "media3"}')"
}

prepare_app "$APK"

scenario "play and stop" scenario_play_stop
scenario "tour" scenario_tour
scenario "unplugged camera" scenario_unplugged

expect "save the cameras with one named 1" 200 "$(post_json /api/cameras "$CAMERAS_WITH_ONE")"
scenario "launch intent with a numeric camera name" scenario_intent_numeric --ei camera_name 1
expect "save the two cameras again" 200 "$(post_json /api/cameras "$CAMERAS")"

scenario "launch intent while a stream plays" scenario_intent_while_playing
scenario "stop during a tour" scenario_stop_during_tour
scenario "stop during a burn-in blank" scenario_stop_during_blank "${BLANK_ARGS[@]}"
scenario "burn-in turned off during a blank" scenario_toggle_during_blank "${BLANK_ARGS[@]}"
scenario "WebView retries with growing delays" scenario_webview_backoff

finish playback
