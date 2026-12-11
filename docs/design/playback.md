# Playback

How a camera gets onto the screen, which players exist, and how the app chooses between them.

## Players

| Player | What it does | When it is used |
|---|---|---|
| WebView | Loads the stream page (`assets/stream.html`). The page plays WebRTC or MSE from go2rtc's WebSocket in a `<video>` element. | Default. Also the fallback. |
| Media3 | ExoPlayer reads go2rtc's RTSP output (`rtsp://<go2rtc host>:8554/<stream>`) over TCP and draws on a `SurfaceView`. Audio is off. | When the saved `player` is `media3`. |

The saved `player` is set with `POST /api/settings` (or the settings screen when it exists). It is read at the start of every play request, so a change applies to the next camera that starts, not to the one on screen.

## Choosing a player

`NativePlayback.wants(streamName)` asks `PlayerSelector`:

1. The preferred player is the saved `player`. (A per-camera override is planned.)
2. If the preferred player is Media3 and it failed for this camera in the last 30 minutes, the camera uses the WebView.
3. The WebView is never skipped, so every camera always has a player.

One exhausted start sequence of Media3 counts as one failure. A start sequence is 3 failed tries in a row, 5 s and 10 s apart (the shared backoff). A stall of more than 15 s in buffering counts as a failure too. After a failure the controller plays the same stream again and the selector sends it to the WebView. After 30 minutes the next start of that camera tries Media3 again. A picture from Media3 clears its failures.

## Layers on the screen

`activity_main.xml` stacks the WebView, a `SurfaceView` for Media3, the status overlay and the text views. Exactly one of the WebView and the `SurfaceView` is visible.

- Starting Media3 loads an empty page into the WebView (this closes the stream page's WebSocket and cancels its timers), hides the WebView and shows the `SurfaceView`.
- Stopping Media3 hides the `SurfaceView` and shows the WebView. `PlaybackStopper`, the launch-intent path and the WebView play path all do this through `PlayerController.cancelPendingWork()` or `NativePlayback.stop()`.
- A burn-in blank is a blank page in the WebView. `BurnInController` stops Media3 first so the blank is what shows; the restore plays the stream again.
- `onPause` frees the decoder (`NativePlayback.suspend()`) and `onResume` starts the same stream again.

## Status

`GET /api/status` has `player` and `lowPower` (the saved settings) and `playback` (what the screen is doing):

- While Media3 plays, `playback` carries its values: `player` (`media3`), `droppedFrames`, `fps`, `width`, `height`, `codec`, `transport` (`rtp-tcp`), `liveEdgeLagMs` and `reconnects`. `totalFrames` is `null`.
- While the WebView plays, only `playback.player` (`webview`) is set. The rest is `null` until the stream page reports it.
- While nothing plays, every value is `null` and `reconnects` is 0.

The server thread reads a snapshot that the player refreshes every 2 seconds on the main thread. It never calls the player directly.

## What is not done

- A per-camera `player` setting.
- An RTSP port setting. The port is 8554, go2rtc's default.
- Sub-stream selection and the effect of `lowPower`.
- H.265 handling beyond what the device decoder supports, and any tuning of the Media3 buffers. The values in `Media3Player` (0.5 s minimum, 1.5 s maximum) come from reasoning, not measurement.
