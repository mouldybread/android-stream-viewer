# HTTP API design (P2)

This note records why the API behaves as it does. `API.md` is the reference for callers.

## One error model

Handlers throw an `ApiError` (`BadRequest`, `NotFound`, `BodyTooLarge`) and `guarded()` turns it into `{success:false, message}` with the matching status. Any other exception is logged and becomes a 500 with the message `Internal error`, so no exception text, URL or path reaches a caller. The request guard from P1 uses the same body shape for 401, 403, 411, 413 and 429.

## Routing

`ApiRoutes.ROUTES` is the single list of `METHOD /path` entries. The router uses it to answer 404 for a path that does not exist and 405 with an `Allow` header for a path used with the wrong method, before any handler runs. HEAD is treated as GET. The same list is read by `scripts/ci/ha-contract.py`, which fails the build when `API.md` or the Home Assistant guide mentions a route that is not in it, or leaves one out.

## Typed parsing

`JsonBody` reads fields with their type: a string must be a string, a boolean may be `true`, `false` or the same word in quotes (Home Assistant templates often quote), and a whole number may be a number or a numeric string, inside an allowed range. A mistake is a 400 that names the field. Unknown fields are ignored.

## Stop

`POST /api/stop` clears the server's playback state and asks the Activity to stop the tour, cancel pending plays and reloads, stop the health monitor and load the idle placeholder. Loading the placeholder replaces the stream page, which closes its WebSocket and destroys every timer the page created, so no reconnect or retry timer can restart the stream. This is done from the native side because the stream page's retry timers are not all cancelled by its own `cleanup()` (P4 replaces them with one state machine). During a burn-in blank the screen stays blank and the restore shows the placeholder.

`POST /api/tour/stop` stops the tour only. Before this change it cleared the stream name from `/api/status` while the video kept playing, so the status was wrong.

## Intent extras

`camera_name` is read as any simple type and turned into text. A launcher that builds extras from `key:value` text may send `1` as an integer or `true` as a boolean, and `getStringExtra` would return null for those. Stream Viewer does not know which launcher sent the intent. The intent can only select a camera that is already saved. A launch intent is handled once, as soon as the server is up, and not again when the Activity is recreated; new intents arrive through `onNewIntent`.

## Logging

Read requests are not written to the log, so polling from Home Assistant (every 10 seconds for `/api/status`) no longer pushes useful lines out of the 2000-entry buffer. Changes are logged.

## Not in this change

- The server and the Activity still keep playback and tour state in two places. P3 gives them one owner.
- `stream.html` is unchanged. The stop does not need a `stopStream()` function in it, and P4 rewrites the page's timers.
- Camera updates are still read-modify-write on the whole list. P3 serialises them.
