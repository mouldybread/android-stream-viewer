# Service and supervision design (P3)

This note records why the web server runs the way it does. `API.md` is the reference for callers.

## Why a service

The server used to live and die with `MainActivity`: closing the app, a crash of the screen or a reboot stopped the API until someone opened the app. Home Assistant could not start a camera on a TV that had just booted. The server now belongs to `StreamViewerService`, a foreground service, and the Activity is only a screen.

## Who owns what

| Part | Owner |
|---|---|
| Web server, access code, rate limiter, `ServerSupervisor` | `StreamViewerService` |
| WebView, player, tour, burn-in, placeholder | `MainActivity` |
| The link between them | `DisplayBridge`, held in `ServerHolder` |
| Tour state | `TourController` only; the server reads it |

The server never touches a view. It calls `ServerHolder.display.play(...)`, `startTour(...)`, `stopTour()`, `stopPlayback()` and `setBurnIn(...)`. While the Activity is open it attaches an `ActivityDisplay` that runs each call on the main thread. When it is destroyed it detaches and clears the playback state, so `/api/status` no longer says something is playing.

## Commands while no screen is open

The service can run without the Activity (after boot, or after it was closed). A play or tour command then cannot show anything. `DisplayBridge` keeps the newest one and runs it when a screen attaches, and the API answers 202 with `queued: true` instead of 200. `POST /api/stop` and `POST /api/tour/stop` clear a kept command. The service also tries to open the screen, which Android 10 and later usually refuse from the background, so after a reboot the TV shows nothing until someone opens the app (or a launch intent opens it). `GET /api/status` has `displayAttached` to tell the two cases apart. Burn-in changes are saved and apply when the screen opens.

## Supervision

`ServerSupervisor` is plain Kotlin with no Android types, so it is tested on the JVM with a fake scheduler and a fake server. `reconcile()` is the only entry point. A service start, the 60 second check and every retry call it, always on the main thread.

1. If the supervisor was shut down, do nothing.
2. Cancel the pending retry, so at most one is ever pending.
3. Run `prepare()` (promote the service to the foreground). A failure is a failed attempt.
4. If the server is turned off, stop it and reset the count.
5. If the server is alive, leave it alone and reset the count.
6. Otherwise stop the stale server and start a new one. A failure is a failed attempt.

A failed attempt schedules one retry after 5, 10, 20, 40 and then 80 seconds, at most five retries (`Backoff`). A success resets the count. When the retries run out: if the foreground promotion failed, the supervisor shuts down and the service stops itself (`START_NOT_STICKY`; the Activity or the boot receiver starts it again later). If binding failed, the quick retries stop and the 60 second check keeps calling `reconcile()`. `shutdown()` cancels the retry and stops the server, so a retry that fires late finds the supervisor closed.

## The port

The server is always on 9090. The old fallback to 9999, 8000 and other ports is gone, because Home Assistant could not find a server that moved. A busy port is retried with the backoff above, and the notification says so. The ESPHome server is different: it tries 6053 first and then the next ports up to 6072, because it is a second, optional server that another app on the device may also want (see `docs/design/esphome.md`).

## Boot

`BootReceiver` starts the service on `BOOT_COMPLETED`. It does not open the screen. The service type is `specialUse` with a property that describes the local control server; the app is installed by sideloading, not through a store, so no store review applies to it.

## Notification

The foreground service shows an ongoing, low-importance notification with the address of the web interface, or the retry state. Android 13 and later need the notification permission. The Activity asks once; if it is refused the service still runs and only the notification is hidden.

## Other fixes in this change

- **Burn-in:** one schedule and one restore are tracked, so enabling twice no longer starts a second chain. Turning it off during a blank restores the picture at once. The stream watchdog no longer reloads the stream during a blank.
- **Tour:** `TourController` is the only holder of the tour state. A camera that fails to start no longer stalls the tour. The tour timer is cancelled with the Activity.
- **Camera list:** every read-modify-write (toggle, scan) holds one lock shared by the service and the Activity. The list is written with `commit()` and a failed write is an error, not a silent success. One damaged entry is skipped instead of hiding every camera.
- **Recovery backoff:** the stream watchdog reloads at most once per backoff step (5, 10, 20, 40, 80 seconds) and resets when the picture moves again. The page's own retry layers are P4.
- **Lifecycle:** the delayed tasks in `MainActivity` are on one handler that is cleared in `onDestroy`.

## Not in this change

- The stream page's four retry paths and its timers (P4).
- A wake lock. Nothing in the service needs the CPU awake while the device sleeps.
- Persisting the playing stream across a process death. After one the screen shows the placeholder until the next command.
