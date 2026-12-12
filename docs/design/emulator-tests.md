# Emulator tests

The `emulator` job in `.github/workflows/pr.yml` installs the debug APK on an Android TV emulator (API 29 and API 34, `android-tv`, x86, KVM) and runs `scripts/ci/run-emulator-tests.sh`. That script runs two test scripts one after the other and fails if either one fails, so a red smoke test does not hide the playback tests. `PR gate` needs both API levels.

## Smoke test

`scripts/ci/smoke-test.sh` needs no go2rtc.

- The service starts, the server answers `GET /api/health`, and the access code exists.
- The request guard on a real Android: no code is 401, a forwarded address grants nothing, an unknown `Host` is 403, `PUT` is 405, a foreign `Origin` on a `POST` is 403, a declared body over 64 KiB is 413.
- Sign-in sets `sv_session` with `HttpOnly` and `SameSite=Strict`, the cookie alone works, and a signed-out cookie is refused.
- Routes: save and read cameras, a camera id with a quote is 400, an unknown id is 404, `POST /api/discover` and `POST /api/config` refuse a public address, `POST /api/stop` while idle is 200, `GET /api/settings` and `GET /api/burn-in/status`.
- Launching with `camera_name` (a saved camera and an unknown one) does not crash and is logged.
- Burn-in: a whole blank and its restore, using the debug timing extras below. When the system kills the app process during the wait (the emulator's Play services can restart and take the app with them), the launch is repeated up to three times.
- After five wrong codes the address is locked (429 with `Retry-After`). This runs last.
- No crash was logged for the app.

## Playback tests with a fake go2rtc

`scripts/ci/playback-test.sh` runs against a fake go2rtc on the runner (`scripts/ci/fake-go2rtc/`):

- **mediamtx** serves RTSP on port 8554, which is where the Media3 player reads. One ffmpeg per camera (`cam1`, `cam2`) publishes a generated H.264 picture (640x360, 15 fps, baseline profile).
- **`api.py`** answers `GET /api/streams` on port 1984 like go2rtc does. Every other path is a 404.
- **`hook.sh`** is run by mediamtx when a client starts or stops reading, and writes `<epoch seconds> open|close <camera>` to an event log. That is how the tests count RTSP sessions.
- The emulator reaches the runner as `10.0.2.2`. It is a private address, so the app accepts it as the go2rtc address.

The checks:

- `POST /api/discover` with the fake address answers 200, lists `cam1` and `cam2`, and returns no source URL.
- An unknown `player` value is 400 and names the field; `media3` is saved.
- Media3 plays `cam1`: `/api/status` reports `playback.codec` `h264`, the saved and the used player are `media3`, the fake server sees a reader, and after `POST /api/stop` the RTSP session closes and nothing is playing.
- A tour with a 5 second interval moves from one camera to the next and comes back. The event log never shows more than one open RTSP session, so the old stream is closed before the next one opens, and every session is closed after stop.
- With the camera unplugged (its publisher stopped) while Media3 plays, the app tries RTSP again after about 5 seconds and again 10 seconds later, then gives up. `/api/status` then reports the WebView as the player in use (`playback.player`) while the saved `player` stays `media3`, `/api/logs` has `Media3 failed for cam1`, and no more RTSP connections follow. The attempts are read from the mediamtx log.

Each scenario starts the app fresh. If the system killed the app process during a scenario, the scenario runs once more and the log says so.

## What they do not check

The emulator decodes in software and is not a TV. Latency, dropped frames, memory and the decoder problems of the 4K Chromecast with Google TV stay in the on-device release gate in #9. Nothing here covers Android 11 to 13. The WebView path is not checked against a real stream page: the fake go2rtc has no WebSocket, so the WebView only shows that it was asked.

The fake servers pin mediamtx `v1.22.1` and its SHA-256 in `pr.yml`. Dependabot does not see them; change both together.

## Debug timing extras for burn-in

Burn-in blanks the screen for 1 minute every 2 hours. A test cannot wait for that, so a **debug build** reads two launch extras (`launch/DebugExtras.kt`):

```powershell
adb shell am start -n com.tpn.streamviewer/.MainActivity --ei debug_burn_in_interval_s 15 --ei debug_burn_in_duration_s 5
```

- Both are whole seconds. The interval is 5 to 3600, the blank 1 to 600, and the blank must be shorter than the interval. Anything else is ignored.
- They are read only when `BuildConfig.DEBUG` is true, so a release build ignores them and keeps 2 hours and 1 minute. `GET /api/burn-in/status` still reports 120 and 60.
- They come only from a launch intent. There is no web route for them, so nothing on the network can change the timings.

## Running it by hand

With an emulator running and the debug APK built (`.\gradlew.bat :app:assembleDebug`), from Git Bash or WSL:

```bash
bash scripts/ci/smoke-test.sh app/build/outputs/apk/debug/app-debug.apk
```

The playback tests also need `mediamtx` (or `MEDIAMTX_BIN`), `ffmpeg` with libx264 and `python3` on the machine that runs the emulator, and ports 1984 and 8554 free:

```bash
bash scripts/ci/playback-test.sh app/build/outputs/apk/debug/app-debug.apk
```

## Candidates for later

The P2 and P3 items in #9 that these scripts do not cover yet: the reload requests with growing intervals while go2rtc is unplugged on the WebView path, a busy port 9090, and a reboot with the screen never opened. Not planned: a per-camera `player` override test (dropped from #9).
