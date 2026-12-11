# minSdk 29 (Android 10)

Decision 5 of the overhaul (#2): the app needs Android 10 (API 29) or later. `app/build.gradle.kts` sets `minSdk = 29` (it was 25).

**v1.1.6 is the last release for Android 7 to 9.** Anyone on those versions stays on v1.1.6; the release notes for the next release say so, and so does the README.

## Why

- The foreground service, the boot receiver and the background-start rules (P3) are written for Android 10 behaviour: an app cannot open an Activity from the background, so the service only starts the web server after a reboot and keeps a command until the screen opens.
- Notification channels (API 26) and the foreground service permission (API 28) are always available, so the checks for them are dead code.
- The test matrix is smaller: the emulator job (P6) runs API 29 and API 34.

## Review of the version checks

Read for this change: `MainActivity`, `StreamViewerService`, `BootReceiver` and `LocalAddress`.

| Check | Where | Result |
|---|---|---|
| `SDK_INT < 26` (notification channel) | `StreamViewerService.createChannel` | Removed: always true on API 29. |
| `SDK_INT >= 34` (foreground service type) | `StreamViewerService.promoteToForeground` | Kept. The type argument exists from API 29, but only API 34 requires it. |
| `SDK_INT < 33` (`POST_NOTIFICATIONS`) | `MainActivity.requestNotificationPermission` | Kept. The permission exists from API 33. |
| `SDK_INT >= R` (window insets controller) | `MainActivity.hideSystemUI` | Kept. API 29 still uses the system UI flags. |

The other source files (`player`, `burnin`, `tour`, `ui`, `launch`, `security`, `server`, `data`) were not read line by line for this change. Lint's `ObsoleteSdkInt` check reports any remaining check that is always true on API 29, so a leftover shows up in the lint report.

## Other places that change

- The README has a requirements line.
- The emulator job (P6) runs API 29 and API 34 images.
- `tools:targetApi="31"` in the manifest is unchanged: it only silences lint for newer attributes.
