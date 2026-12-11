# Playback

How a camera gets onto the screen, which players exist, and how the app chooses between them.

## Players

| Player | What it does | When it is used |
|---|---|---|
| WebView | Loads the stream page. The page plays WebRTC or MSE from go2rtc's WebSocket in a `<video>` element. | Default. Also the fallback. |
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

## The stream page

The page is three assets: `stream.html` (a shell with `{{STREAM_CSS}}`, `{{STREAM_JS}}` and `{{CONFIG_JSON}}`), `player/stream.css` and `player/stream.js`. `StreamPage` fills the shell in one pass. The stream address, name and protocol are a JSON block that the script parses (every `<` is escaped), not text pasted into code.

`stream.js` has no browser-only code at load time, so the Node tests (`app/src/test/web/stream.test.js`) run it with fakes for the video element, WebSocket, RTCPeerConnection, MediaSource and timers.

### One state machine

States: `idle`, `connecting`, `playing`, `backoff`, `stopped`. The page reports each change to the app (`onStreamState`).

- Every failure goes through one function. It tears the connection and the video element down, moves to `backoff`, and schedules one retry after 5, 10, 20, 40 and then 80 seconds. A picture resets the delay.
- Every timer is registered by name in one place. Starting clears the connection timers, and `window.stopStream()` clears all of them, so a stale timer cannot restart a stopped stream.
- Every callback checks a generation number, so events from a closed socket or an earlier attempt do nothing.
- A start waits 300 ms so the previous decoder is released first.
- No picture for 10 s while playing, or 30 s without a first picture, is a failure.

### WebRTC and MSE

The page tries WebRTC first unless the camera's protocol is `mse`. These end WebRTC and start MSE on the same WebSocket, with `srcObject` cleared before the MSE source is set: no connection in 10 s, ICE failed, ICE disconnected for 3 s, two decode errors with no picture between them, or more than 30 percent of frames dropped over 10 s. The camera then starts on MSE for 30 minutes. When the protocol is `webrtc` these go to the backoff instead.

The SDP offer keeps Constrained Baseline H.264 (`profile-level-id` starting `42e0`) and removes the other H.264 payloads, including their `rtcp-fb` and RTX lines, but only when the offer has a baseline payload. The MSE request lists the first supported H.264 profile and H.265 when the device decodes it. There is no audio codec in it.

### Watchdog

`StreamHealthMonitor` stays as the last resort. While the page says it is connecting or backing off, the watchdog waits, for up to 3 minutes, so the two do not tear down the same stream. After that, or when the page reports nothing, the watchdog reloads the page with its own backoff (5, 10, 20, 40, 80 s).

## Status

`GET /api/status` has `player` and `lowPower` (the saved settings) and `playback` (what the screen is doing):

- While Media3 plays, `playback` carries its values: `player` (`media3`), `droppedFrames`, `fps`, `width`, `height`, `codec`, `transport` (`rtp-tcp`), `liveEdgeLagMs` and `reconnects`. `totalFrames` is `null`.
- While the WebView plays, the page reports `droppedFrames`, `totalFrames`, `fps`, `width`, `height`, `codec`, `transport` (`webrtc` or `mse`), `liveEdgeLagMs` (MSE only) and `reconnects`, when they change and at least every few seconds. A value the page cannot measure is `null`. Until the first report after a start, only `player` is set.
- While nothing plays, every value is `null` and `reconnects` is 0.

The server thread reads a snapshot. Media3's snapshot is refreshed every 2 seconds on the main thread, and the page's numbers are stored when the page sends them. The server never calls a player directly.

## What is not done

- A per-camera `player` setting.
- An RTSP port setting. The port is 8554, go2rtc's default.
- Sub-stream selection and the effect of `lowPower`.
- Telling the stream page to retry instead of reloading it when the watchdog steps in, and a fallback from MSE back to WebRTC.
- Tuning of the Media3 buffers. The values in `Media3Player` (0.5 s minimum, 1.5 s maximum) come from reasoning, not measurement.
