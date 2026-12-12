#!/usr/bin/env python3
"""A tiny stand-in for the go2rtc HTTP API, for the emulator playback tests (P6, #9).

    api.py PORT REQUEST_LOG [STREAM_NAME ...]

GET /api/streams answers like go2rtc: an object whose keys are the stream names. Every request
line is appended to REQUEST_LOG. Every other path is a 404, so the WebView stream page finds no
stream, which is fine: the tests only need the app to ask.
"""
import json
import sys
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

PORT = int(sys.argv[1])
REQUEST_LOG = sys.argv[2]
NAMES = sys.argv[3:] or ["cam1", "cam2"]


class Handler(BaseHTTPRequestHandler):
    protocol_version = "HTTP/1.1"
    server_version = "fake-go2rtc"

    def log_message(self, fmt, *args):
        with open(REQUEST_LOG, "a", encoding="utf-8") as out:
            out.write("%s %s\n" % (self.command, self.path))

    def _send(self, status, body, content_type):
        data = body.encode("utf-8")
        self.send_response(status)
        self.send_header("Content-Type", content_type)
        self.send_header("Content-Length", str(len(data)))
        self.end_headers()
        self.wfile.write(data)

    def do_GET(self):
        path = self.path.split("?", 1)[0]
        if path == "/api/streams":
            streams = {
                name: {"producers": [{"url": "rtsp://127.0.0.1:8554/%s" % name}], "consumers": None}
                for name in NAMES
            }
            self._send(200, json.dumps(streams), "application/json")
        else:
            self._send(404, "not found", "text/plain")


if __name__ == "__main__":
    ThreadingHTTPServer(("", PORT), Handler).serve_forever()
