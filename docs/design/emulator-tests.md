# Emulator tests

The `emulator` job in `.github/workflows/pr.yml` installs the debug APK on an Android TV emulator (API 29 and API 34, `android-tv`, x86, KVM) and runs `scripts/ci/run-emulator-tests.sh`. That script runs four test scripts one after the other and fails if any of them fails, so one red script does not hide the others. `PR gate` needs both API levels.

| Script | Needs | Covers |
|---|---|---|
| `smoke-test.sh` | the emulator | the service, the request guard, routes, launch intents, a burn-in blank, the lockout |
| `playback-test.sh` | the emulator and the fake go2rtc | Media3, tours, an unplugged camera, launch intents, stop during a tour or a blank, the WebView retries |
| `performance-test.sh` | the emulator and the fake go2rtc | time to the first picture, steady playback, memory over many camera switches |
| `lifecycle-test.sh` | the emulator and the fake go2rtc | notifications denied, a busy port 9090, force-stop, a killed process, a queued command, a reboot |

`playback-test.sh`, `performance-test.sh` and `lifecycle-test.sh` share `scripts/ci/lib/common.sh`. `smoke-test.sh` keeps its own copy of the small helpers because it needs no fake go2rtc.

## Smoke test

- The service starts, the server answers `GET /api/health`, and the access code exists.
- The request guard on a real Android: no code is 401, a forwarded address grants nothing, an unknown `Host` is 403, `PUT` is 405, a foreign `Origin` on a `POST` is 403, a declared body over 64 KiB is 413.
- Sign-in sets `sv_session` with `HttpOnly` and `SameSite=Strict`, the cookie alone works, and a signed-out cookie is refused.
- Routes: save and read cameras, a camera id with a quote is 400, an unknown id is 404, `POST /api/discover` and `POST /api/config` refuse a public address, `POST /api/stop` while idle is 200, `GET /api/settings` and `GET /api/burn-in/status`.
- Launching with `camera_name` (a saved camera and an unknown one) does not crash and is logged. When the system kills the app process during one of these checks (see "Emulator quirks"), the check runs again, up to three times.
- Burn-in: a whole blank and its restore, using the debug timing extras below. When the system kills the app process during the wait, the launch is repeated up to three times.
- After five wrong codes the address is locked (429 with `Retry-After`). This runs last.
- No crash was logged for the app.

## The fake go2rtc

`scripts/ci/fake-go2rtc/` runs on the runner:

- **mediamtx** serves RTSP on port 8554, which is where the Media3 player reads. One ffmpeg per camera (`cam1`, `cam2`) publishes a generated H.264 picture (640x360, 15 fps, baseline profile).
- **`api.py`** answers `GET /api/streams` on port 1984 like go2rtc does and logs every request with a timestamp. Every other path is a 404, so the WebView stream page finds no stream and retries.
- **`hook.sh`** is run by mediamtx when a client starts or stops reading, and writes `<epoch seconds> open|close <camera>` to an event log. That is how the tests count RTSP sessions.
- The emulator reaches the runner as `10.0.2.2`. It is a private address, so the app accepts it as the go2rtc address.

## Playback tests

Each scenario starts the app fresh. If the system killed the app process during a scenario, the scenario runs once more and the log says so.

- `POST /api/discover` with the fake address answers 200, lists `cam1` and `cam2`, and returns no source URL. The test then waits until the address is in the app's preferences file. An unknown `player` value is 400 and names the field; `media3` is saved.
- **Play and stop:** `/api/status` reports `playback.codec` `h264`, the saved and the used player are `media3`, the fake server sees a reader, and after `POST /api/stop` the RTSP session closes and nothing is playing.
- **Tour:** a tour with a 5 second interval moves from one camera to the next and comes back. The event log never shows more than one open RTSP session, so the old stream is closed before the next one opens, and every session is closed after stop.
- **Unplugged camera:** with the publisher stopped while Media3 plays, the app tries RTSP again after about 5 seconds and again 10 seconds later, then gives up. `/api/status` then reports the WebView as the player in use (`playback.player`) while the saved `player` stays `media3`, `/api/logs` has `Media3 failed for cam1`, and no more RTSP connections follow. The mediamtx log has whole seconds, so a connection opened just before the unplug can show up next to it; connections less than 3 seconds after the unplug are not counted as retries.
- **Launch intents:** a cold start with `--ei camera_name 1` plays the camera named `1`. An intent with `--es camera_name PlayTwo` while `cam1` plays switches to it, and never more than one RTSP session is open.
- **Stop during a tour:** `POST /api/stop` ends the tour, closes the session, and the tour does not resume.
- **Stop during a burn-in blank:** the stream does not come back after the blank, and no camera opens.
- **Burn-in turned off during a blank:** the display comes back within seconds, not after the 40 second blank, and the stream plays again.
- **WebView retries:** with the player set to `webview` and go2rtc refusing the stream socket, the page asks again after 5, 10 and 20 seconds (the gaps grow), and stops asking after `POST /api/stop`.

## Performance and memory tests

`performance-test.sh` measures what an emulator can measure about the Media3 player. The emulator decodes in software on a shared CI machine, so the numbers say nothing about a Chromecast with Google TV. The checks catch regressions and leaks. The bounds are loose on purpose, and every figure is printed in the log so they can be tightened from real runs.

- **Time to first picture:** three starts of `cam1`, each timed from `POST /api/config` to `playback.codec` `h264` in `/api/status`. The slowest must be under 20 seconds. The polling adds a few hundred milliseconds.
- **Steady playback:** after 5 seconds to settle, 60 seconds of the 15 fps stream. `playback.reconnects` must not change, and `playback.droppedFrames` must grow by less than 25 percent of the 900 frames the stream sends. When the player reports them, the picture must be 640x360 and the frame rate within 2 of 15. A live-edge lag must be under 3 seconds. Media3 over RTSP is expected to report no live-edge lag (`null`); the log says so and nothing fails.
- **Memory over many switches:** 6 switches between `cam1` and `cam2` settle the player, then a reading from `dumpsys meminfo` (total PSS, Java heap and native heap). Then 40 switches, two seconds apart, with a reading every 10. Total memory may grow by at most 80 MB and the Java heap by at most 32 MB. The app process must be the same at the end, at least 30 RTSP sessions must have been opened, never more than one at a time, and all must be closed after stop. Both readings are taken while a stream plays, so stopping does not hide a leak.

## Lifecycle tests

These run the service without a screen.

- **Notifications denied** (API 33 and later, so only the API 34 run): after `pm revoke POST_NOTIFICATIONS` the server answers and the service runs. API 29 has no such permission and skips the check.
- **Port 9090 held by another program** (`nc` on the emulator): the app does not answer while the port is held, and once the port is free the server comes back through its retries (5, 10, 20, 40 and 80 seconds).
- **Force-stop:** the server stays down until the app is started again.
- **The process is killed** (a debug launch extra, see below; `run-as kill -9` does not work on API 29): the service is `START_STICKY`, so Android restarts it without a screen. This is the current behaviour; the first notes in #9 assumed the service would not return. `displayAttached` is false, a play command answers 202 with `queued: true`, and it runs when the screen opens. On Android 8 to 10 the system can stop the restarted service again at once (`Stopping service due to app idle`, seen on API 29 after a reboot), so `ServiceWatchdog` also sets an alarm that starts the service again within 30 seconds. When the server does not come back, the test prints the ActivityManager lines about the app, the new process's log and the app's standby bucket.
- **Reboot with the screen never opened:** after `adb reboot` the boot receiver starts the service and the server answers. The test then waits until the app reaches the fake go2rtc, because the emulator's network can take half a minute after a boot (`ENETUNREACH`). A play command is queued and runs when the screen opens. Then the process is killed again, and a launch intent with `--es camera_name PlayTwo` opens the screen of the screenless service and plays the camera, as a launcher or an automation would send it. This runs last because it is the slowest.

## Emulator quirks the scripts handle

- **Play services restart early in a run.** The system then kills the app process, because the app holds a provider connection to them (`am_kill ... FontsProvider`). The smoke test repeats a launch-intent check or the burn-in launch, and the playback `scenario` runs again, when the process id changed.
- **No network right after a reboot.** See the reboot test above.
- **Software decoding.** `no frame!` lines from the h264 decoder and `Failed to find ColorBuffer` lines from the emulator are noise.

## What they do not check

The emulator decodes in software and is not a TV. Latency to a picture on a real display, the frame rate and memory on a real chipset, and the decoder problems of the 4K Chromecast with Google TV stay in the on-device release gate in #9. Another app that starts the activity from the background is limited by Android for that app; that is not this app's behaviour, so nothing here checks it. Nothing here covers Android 11 to 13. The WebView path is not checked against a real stream page: the fake go2rtc has no WebSocket, so the WebView shows that it was asked and how it backs off.

The fake servers pin mediamtx `v1.22.1` and its SHA-256 in `pr.yml`. Dependabot does not see them; change both together.

## Debug launch extras

A **debug build** reads these extras from a launch intent (`launch/DebugExtras.kt`). A release build ignores all of them, and there is no web route for any of them, so nothing on the network can set them.

Burn-in blanks the screen for 1 minute every 2 hours. A test cannot wait for that, so two extras change the timings:

```powershell
adb shell am start -n com.tpn.streamviewer/.MainActivity --ei debug_burn_in_interval_s 15 --ei debug_burn_in_duration_s 5
```

- Both are whole seconds. The interval is 5 to 3600, the blank 1 to 600, and the blank must be shorter than the interval. Anything else is ignored.
- A release build keeps 2 hours and 1 minute. `GET /api/burn-in/status` still reports 120 and 60.

The lifecycle test kills the app process with:

```powershell
adb shell am start -n com.tpn.streamviewer/.MainActivity --ez debug_kill_process true
```

- Only `true` counts. The debug build kills its own process, because `run-as <pkg> kill -9 <pid>` fails on API 29 (`unknown pid`).

## Running it by hand

With an emulator running and the debug APK built (`.\gradlew.bat :app:assembleDebug`), from Git Bash or WSL:

```bash
bash scripts/ci/smoke-test.sh app/build/outputs/apk/debug/app-debug.apk
```

The playback, performance and lifecycle tests also need `mediamtx` (or `MEDIAMTX_BIN`), `ffmpeg` with libx264 and `python3` on the machine that runs the emulator, and ports 1984 and 8554 free. The lifecycle tests reboot the emulator:

```bash
bash scripts/ci/playback-test.sh app/build/outputs/apk/debug/app-debug.apk
bash scripts/ci/performance-test.sh app/build/outputs/apk/debug/app-debug.apk
bash scripts/ci/lifecycle-test.sh app/build/outputs/apk/debug/app-debug.apk
```

## Candidates for later

Android 11 to 13 in the matrix, and a per-camera `player` override test (dropped from #9, not planned).
