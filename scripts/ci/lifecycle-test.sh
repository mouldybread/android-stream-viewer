#!/usr/bin/env bash
# Lifecycle tests for the debug APK on an Android emulator (P6d, #9): the service on its own, without
# a screen. They need the fake go2rtc only to play a queued command.
#
#   lifecycle-test.sh DEBUG_APK
#
#   - notifications denied (Android 13 and later): the server still answers,
#   - port 9090 held by another program: the app does not take another port, and the server comes
#     back after the port is free (retries after 5, 10, 20, 40 and 80 seconds),
#   - force-stop: the server stays down until the app is started again,
#   - the process is killed: the sticky service restarts it without a screen, a play command is
#     queued (202) and runs when the screen opens,
#   - reboot with the screen never opened: the boot receiver starts the service, a play command is
#     queued the same way, and then a launch intent with a camera name opens the screen and plays
#     it, as any launcher or automation would send it. This runs last.
# Another app starting the activity from the background is limited by Android for that app, so
# these tests do not cover it.
set -uo pipefail

APK=${1:?usage: lifecycle-test.sh DEBUG_APK}
source "$(dirname "${BASH_SOURCE[0]}")/lib/common.sh"

lifecycle() { # name function
    echo "---- $1 ----"
    "$2"
}

# ---- notifications denied ----
lifecycle_notifications_denied() {
    local sdk
    sdk=$(adb shell getprop ro.build.version.sdk 2> /dev/null | tr -d '\r')
    if [ "${sdk:-0}" -lt 33 ]; then
        echo "note: API ${sdk:-unknown} has no notification permission, so this check is skipped"
        return
    fi
    adb shell am force-stop "$PKG"
    adb shell pm revoke "$PKG" android.permission.POST_NOTIFICATIONS
    if launch; then
        pass "the server answers with notifications denied"
        expect "the API works" 200 "$(http "${AUTH[@]}" "$BASE/api/status")"
        if adb shell dumpsys activity services "$PKG" 2> /dev/null | grep -q StreamViewerService; then
            pass "the service is running"
        else
            fail "the service is not running"
        fi
    else
        fail "the server did not answer with notifications denied"
    fi
    adb shell pm grant "$PKG" android.permission.POST_NOTIFICATIONS
}

# ---- port 9090 held by another program ----
port_in_use() {
    adb shell "cat /proc/net/tcp /proc/net/tcp6" 2> /dev/null | tr -d '\r' | grep -Eiq ':2382 [0-9A-F:]+ 0A '
}

nc_running() {
    [ -n "$(adb shell pidof nc 2> /dev/null | tr -d '\r')" ]
}

release_port() {
    adb shell 'kill $(pidof nc)' > /dev/null 2>&1 || true
    sleep 1
}

# toybox nc differs between Android versions, so a few forms are tried until port 9090 is held.
occupy_port() {
    local variant
    for variant in "nc -ll -p 9090 cat" "nc -L -p 9090 cat" "nc -l -p 9090"; do
        adb shell "setsid $variant > /dev/null 2>&1 < /dev/null &" > /dev/null 2>&1 || true
        sleep 2
        if port_in_use; then
            echo "port 9090 is held by: $variant"
            return 0
        fi
        release_port
    done
    return 1
}

lifecycle_busy_port() {
    adb shell am force-stop "$PKG"
    sleep 1
    if ! occupy_port; then
        fail "could not hold port 9090 on the emulator"
        return
    fi
    adb shell am start -n "$PKG/.MainActivity" > /dev/null
    local t0=$SECONDS
    sleep 15
    if health_ok && grep -q '"status"' "$WORK/body"; then
        fail "the app answered on port 9090 while another program held it"
    else
        pass "the app does not take over a busy port 9090"
    fi
    adb shell dumpsys notification --noredact 2> /dev/null | grep -m1 'Port 9090 is not available' || echo "note: the retry text was not found in the notification dump"
    release_port
    if nc_running; then
        fail "the test listener on port 9090 is still running"
    fi
    if wait_until 150 health_ok; then
        pass "the server came back on port 9090 about $((SECONDS - t0)) s after the app started"
    else
        fail "the server did not come back within 150 s after the port was free"
    fi
}

# ---- force-stop ----
lifecycle_force_stop() {
    if ! launch; then
        fail "the app did not start"
        return
    fi
    adb shell am force-stop "$PKG"
    sleep 20
    if health_ok; then
        fail "the server came back after a force-stop without anyone starting the app"
    else
        pass "the server stays down after a force-stop"
    fi
    if launch; then
        pass "starting the app brings the server back"
    else
        fail "the server did not come back after starting the app"
    fi
}

# What the system did with the service after a kill: printed when the server does not come back.
# The app's own service notification reads "Stopped" when its service was destroyed.
after_kill_diagnostics() {
    local pid
    pid=$(app_pid)
    echo "---- after the kill ----"
    echo "app pid: $pid"
    echo "standby bucket: $(adb shell am get-standby-bucket "$PKG" 2> /dev/null | tr -d '\r')"
    adb shell "dumpsys activity services $PKG" 2> /dev/null | head -n 60
    adb shell dumpsys notification --noredact 2> /dev/null | grep -m3 'android.text'
    echo "port 9090 in /proc/net/tcp:"
    adb shell "cat /proc/net/tcp /proc/net/tcp6" 2> /dev/null | tr -d '\r' | grep -i ':2382 ' || echo "none"
    echo "---- ActivityManager lines about the app ----"
    adb logcat -d -s ActivityManager:V 2> /dev/null | grep -F "$PKG" | tail -n 60
    echo "---- events about the app ----"
    adb logcat -d -b events 2> /dev/null | grep -E 'am_proc_start|am_create_service|am_destroy_service|am_proc_died|am_crash|am_kill|am_anr' | grep -F "$PKG" | tail -n 30
    if [ -n "$pid" ]; then
        echo "---- everything the new process logged (pid $pid) ----"
        adb logcat -d --pid="$pid" 2> /dev/null | tail -n 80
    fi
}

# Kills the app process and waits for the sticky service to come back without a screen. The shell
# cannot do it on every Android (run-as kill -9 fails on API 29: unknown pid), so the debug build
# kills its own process when it is started with --ez debug_kill_process true.
restart_without_screen() {
    local before after
    before=$(app_pid)
    adb shell am start -n "$PKG/.MainActivity" --ez debug_kill_process true > /dev/null 2>&1
    sleep 3
    if [ -n "$before" ] && [ "$(app_pid)" = "$before" ]; then
        fail "the app process did not die"
        return 1
    fi
    if wait_until 120 health_ok; then
        after=$(app_pid)
        pass "the service restarted by itself after the process was killed (pid $before to $after)"
    else
        fail "the server did not come back after the process was killed"
        after_kill_diagnostics
        return 1
    fi
    http "${AUTH[@]}" "$BASE/api/status" > /dev/null
    expect "no screen is open after the restart" false "$(json displayAttached)"
}

# A play command while no screen is open is kept (202), and runs when the screen opens.
queue_and_open_screen() {
    expect "play while the screen is closed is queued" 202 "$(play cam1)"
    body_has "the answer says queued" '"queued": *true'
    adb shell am start -n "$PKG/.MainActivity" > /dev/null
    if wait_until 60 status_is streamName cam1; then
        pass "the queued command ran when the screen opened (stream cam1)"
    else
        fail "the queued command did not run when the screen opened"
    fi
    if wait_until 60 status_is playback.codec h264; then
        pass "Media3 decodes the queued stream (codec h264)"
    else
        fail "Media3 did not report codec h264 within 60 s"
    fi
    expect "stop" 200 "$(http "${AUTH[@]}" -X POST "$BASE/api/stop")"
}

# A launch intent with a camera name from another program (a launcher, an automation, adb) opens
# the screen of a service that runs without one, and plays the camera.
intent_opens_screen() {
    adb shell am start -n "$PKG/.MainActivity" --es camera_name PlayTwo > /dev/null
    if wait_until 60 status_is streamName cam2; then
        pass "an intent with a camera name opened the screen and played PlayTwo (stream cam2)"
    else
        fail "the intent did not play the camera"
        prefs_dump
    fi
    if wait_until 60 status_is playback.codec h264; then
        pass "Media3 decodes it (codec h264)"
    else
        fail "Media3 did not report codec h264 within 60 s"
    fi
    expect "stop" 200 "$(http "${AUTH[@]}" -X POST "$BASE/api/stop")"
}

# ---- the process is killed ----
lifecycle_process_death_and_queue() {
    if ! launch; then
        fail "the app did not start"
        return
    fi
    wait_until 40 status_is displayAttached true || echo "note: the screen did not attach"
    restart_without_screen || return
    queue_and_open_screen
}

# True when the app reaches the fake go2rtc: the same path a play command takes. Right after a
# boot the emulator's network can need half a minute before it does (connect failed: ENETUNREACH).
go2rtc_reachable() {
    [ "$(post_json /api/discover "{\"serverUrl\": \"$GO2RTC\"}")" = "200" ]
}

# ---- reboot with the screen never opened ----
lifecycle_reboot() {
    if ! launch; then
        fail "the app did not start before the reboot"
        return
    fi
    local boot_before boot_after booted t0=$SECONDS end t_net
    boot_before=$(adb shell cat /proc/sys/kernel/random/boot_id 2> /dev/null | tr -d '\r')
    adb reboot
    end=$((SECONDS + 420))
    booted=0
    while [ "$SECONDS" -lt "$end" ]; do
        sleep 5
        boot_after=$(adb shell cat /proc/sys/kernel/random/boot_id 2> /dev/null | tr -d '\r')
        if [ -n "$boot_after" ] && [ "$boot_after" != "$boot_before" ] \
            && [ "$(adb shell getprop sys.boot_completed 2> /dev/null | tr -d '\r')" = "1" ]; then
            booted=1
            break
        fi
    done
    if [ "$booted" -ne 1 ]; then
        fail "the device did not finish booting within 420 s"
        return
    fi
    pass "the device rebooted in $((SECONDS - t0)) s"
    adb forward tcp:9090 tcp:9090
    keep_awake
    if wait_until 180 health_ok; then
        pass "the server answered after the reboot with the screen never opened"
    else
        fail "the server did not answer within 180 s after the reboot"
        return
    fi
    http "${AUTH[@]}" "$BASE/api/status" > /dev/null
    expect "no screen is open after the reboot" false "$(json displayAttached)"
    t_net=$SECONDS
    if wait_until 120 go2rtc_reachable; then
        pass "the emulator reaches the fake go2rtc again ($((SECONDS - t_net)) s after the server answered)"
    else
        fail "the emulator did not reach the fake go2rtc within 120 s after the reboot"
        return
    fi
    queue_and_open_screen
    restart_without_screen || return
    intent_opens_screen
}

prepare_app "$APK"

lifecycle "notifications denied" lifecycle_notifications_denied
lifecycle "port 9090 held by another program" lifecycle_busy_port
lifecycle "force-stop" lifecycle_force_stop
lifecycle "process killed, then a queued command" lifecycle_process_death_and_queue
lifecycle "reboot with the screen never opened" lifecycle_reboot

finish lifecycle
