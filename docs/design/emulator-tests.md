# Emulator tests

The `emulator` job in `.github/workflows/pr.yml` installs the debug APK on an Android TV emulator (API 29 and API 34, `android-tv`, x86, KVM) and runs `scripts/ci/smoke-test.sh`. `PR gate` needs both runs.

## What it checks

- The service starts, the server answers `GET /api/health`, and the access code exists.
- The request guard on a real Android: no code is 401, a forwarded address grants nothing, an unknown `Host` is 403, `PUT` is 405, a foreign `Origin` on a `POST` is 403, a declared body over 64 KiB is 413.
- Sign-in sets `sv_session` with `HttpOnly` and `SameSite=Strict`, the cookie alone works, and a signed-out cookie is refused.
- Routes: save and read cameras, a camera id with a quote is 400, an unknown id is 404, `POST /api/discover` and `POST /api/config` refuse a public address, `POST /api/stop` while idle is 200, `GET /api/settings` and `GET /api/burn-in/status`.
- Launching with `camera_name` (a saved camera and an unknown one) does not crash and is logged.
- Burn-in: a whole blank and its restore, using the debug timing extras below.
- After five wrong codes the address is locked (429 with `Retry-After`). This runs last.
- No crash was logged for the app.

## What it does not check

The emulator has no go2rtc, decodes in software and is not a TV. Playback, switching cameras, the tour and the decoder problems of the 4K Chromecast with Google TV stay in the on-device release gate in #9. Nothing here covers Android 11 to 13 either.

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

## Candidates for later

The fake go2rtc (mediamtx and a generated stream) for tour order and fallback tests comes in a second pull request. Not planned: a per-camera `player` override test (dropped from #9).
