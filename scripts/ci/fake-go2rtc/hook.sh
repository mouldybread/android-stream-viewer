#!/bin/sh
# Called by mediamtx when an RTSP client starts (open) or stops (close) reading a path.
# One line per event: <epoch seconds> <open|close> <path>.
echo "$(date +%s.%N) $1 ${MTX_PATH:-${RTSP_PATH:-unknown}}" >> "${FAKE_GO2RTC_DIR:?}/events.log"
