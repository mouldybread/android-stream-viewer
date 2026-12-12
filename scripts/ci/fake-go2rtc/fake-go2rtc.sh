#!/usr/bin/env bash
# A fake go2rtc for the emulator playback tests (P6, #9). See docs/design/emulator-tests.md.
#
#   fake-go2rtc.sh start | stop | plug CAMERA | unplug CAMERA | diagnostics
#
# It runs three things on the host:
#   - mediamtx, the RTSP server on port 8554 (what the Media3 player reads),
#   - one ffmpeg per camera (cam1, cam2) that publishes a generated H.264 picture to it,
#   - api.py on port 1984, which answers GET /api/streams like go2rtc does.
# mediamtx runs hook.sh when a client starts and stops reading, so $DIR/events.log has one line
# per RTSP reader event: "<epoch seconds> open|close <camera>". The tests count sessions with it.
# `unplug CAMERA` stops that camera's publisher, as if the camera had been disconnected.
#
# Needs mediamtx (MEDIAMTX_BIN or on PATH), ffmpeg with libx264 and python3.
set -uo pipefail

HERE=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)
DIR=${FAKE_GO2RTC_DIR:-${RUNNER_TEMP:-/tmp}/fake-go2rtc}
export FAKE_GO2RTC_DIR="$DIR"
MEDIAMTX=${MEDIAMTX_BIN:-mediamtx}
FFMPEG=${FFMPEG_BIN:-ffmpeg}
RTSP_PORT=8554
API_PORT=1984
CAMERAS=(cam1 cam2)

port_open() { ( exec 3<> "/dev/tcp/127.0.0.1/$1" ) 2> /dev/null; }

wait_port() { # port seconds
    local end=$((SECONDS + $2))
    while [ "$SECONDS" -lt "$end" ]; do
        if port_open "$1"; then return 0; fi
        sleep 0.5
    done
    return 1
}

publishing_count() { # camera
    local n
    n=$(grep -c "is publishing to path '$1'" "$DIR/mediamtx.log" 2> /dev/null)
    echo "${n:-0}"
}

wait_publishing() { # camera count seconds
    local end=$((SECONDS + $3))
    while [ "$SECONDS" -lt "$end" ]; do
        if [ "$(publishing_count "$1")" -ge "$2" ]; then return 0; fi
        sleep 0.5
    done
    return 1
}

is_running() { # pidfile
    local pid
    pid=$(cat "$1" 2> /dev/null) || return 1
    [ -n "$pid" ] && kill -0 "$pid" 2> /dev/null
}

kill_pidfile() { # pidfile
    local pid
    pid=$(cat "$1" 2> /dev/null) || return 0
    if [ -n "$pid" ] && kill -0 "$pid" 2> /dev/null; then
        kill "$pid" 2> /dev/null
        for _ in $(seq 1 20); do
            kill -0 "$pid" 2> /dev/null || break
            sleep 0.25
        done
        kill -9 "$pid" 2> /dev/null || true
    fi
    rm -f "$1"
}

publish() { # camera
    local pattern=testsrc2
    if [ "$1" = cam2 ]; then pattern=smptebars; fi
    local args=(-nostdin -loglevel warning -re -f lavfi -i "${pattern}=size=640x360:rate=15")
    args+=(-c:v libx264 -preset ultrafast -tune zerolatency -profile:v baseline -g 15 -pix_fmt yuv420p)
    args+=(-f rtsp -rtsp_transport tcp "rtsp://127.0.0.1:$RTSP_PORT/$1")
    nohup "$FFMPEG" "${args[@]}" >> "$DIR/ffmpeg-$1.log" 2>&1 &
    echo $! > "$DIR/ffmpeg-$1.pid"
}

plug() { # camera
    if is_running "$DIR/ffmpeg-$1.pid"; then return 0; fi
    local before
    before=$(publishing_count "$1")
    publish "$1"
    wait_publishing "$1" $((before + 1)) 30
}

unplug() { # camera
    kill_pidfile "$DIR/ffmpeg-$1.pid"
}

stop() {
    local cam
    for cam in "${CAMERAS[@]}"; do
        kill_pidfile "$DIR/ffmpeg-$cam.pid"
    done
    kill_pidfile "$DIR/api.pid"
    kill_pidfile "$DIR/mediamtx.pid"
}

start() {
    stop
    if ! command -v "$MEDIAMTX" > /dev/null; then
        echo "mediamtx was not found (set MEDIAMTX_BIN)"
        return 1
    fi
    if ! command -v "$FFMPEG" > /dev/null; then
        echo "ffmpeg was not found"
        return 1
    fi
    mkdir -p "$DIR"
    rm -f "$DIR"/*.log "$DIR"/*.pid
    : > "$DIR/events.log"
    cat > "$DIR/mediamtx.yml" <<EOF
rtmp: no
hls: no
webrtc: no
srt: no
pathDefaults:
  runOnRead: sh $HERE/hook.sh open
  runOnUnread: sh $HERE/hook.sh close
paths:
  cam1:
  cam2:
EOF
    nohup "$MEDIAMTX" "$DIR/mediamtx.yml" > "$DIR/mediamtx.log" 2>&1 &
    echo $! > "$DIR/mediamtx.pid"
    nohup python3 "$HERE/api.py" "$API_PORT" "$DIR/api-requests.log" "${CAMERAS[@]}" > "$DIR/api.log" 2>&1 &
    echo $! > "$DIR/api.pid"
    if ! wait_port "$RTSP_PORT" 30; then
        echo "mediamtx did not open port $RTSP_PORT"
        return 1
    fi
    if ! wait_port "$API_PORT" 15; then
        echo "api.py did not open port $API_PORT"
        return 1
    fi
    local cam
    for cam in "${CAMERAS[@]}"; do
        publish "$cam"
    done
    for cam in "${CAMERAS[@]}"; do
        if ! wait_publishing "$cam" 1 30; then
            echo "$cam did not start publishing"
            return 1
        fi
    done
    echo "fake go2rtc is up: RTSP $RTSP_PORT, API $API_PORT, streams ${CAMERAS[*]}"
}

diagnostics() {
    local f
    for f in mediamtx.log api-requests.log api.log events.log ffmpeg-cam1.log ffmpeg-cam2.log; do
        echo "---- fake go2rtc: $f ----"
        tail -n 40 "$DIR/$f" 2> /dev/null
    done
}

case "${1:-}" in
    start) start ;;
    stop) stop ;;
    plug) plug "${2:?camera}" ;;
    unplug) unplug "${2:?camera}" ;;
    diagnostics) diagnostics ;;
    *)
        echo "usage: fake-go2rtc.sh start|stop|plug CAMERA|unplug CAMERA|diagnostics" >&2
        exit 2
        ;;
esac
