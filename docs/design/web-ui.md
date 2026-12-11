# Web UI

The control page that the device serves on port 9090 (`app/src/main/assets/web/`). It is plain HTML, CSS and JavaScript with no build step, and it follows the Content-Security-Policy in `Responses.kt`: no inline script, no inline style, no event-handler attributes, nothing loaded from another origin.

## Files

| File | Role | Needs a session |
|---|---|---|
| `index.html` | The control page. | Yes (redirects to `/login.html`) |
| `login.html`, `login.js` | The sign-in page. | No |
| `theme.js` | Applies the saved theme and wires the theme button. Loaded in `<head>` before the stylesheet. | No |
| `style.css` | All styling. Every colour is a variable. | No |
| `util.js` | Pure helpers: validation, camera rows, the camera key, moving a camera, playback text. | Yes |
| `sync.js` | The polling loop and the status poller. | Yes |
| `actions.js` | Everything the page does to the device. | Yes |
| `app.js` | The glue to the page: drawing, events, focus. | Yes |

The public files are listed in `OPEN_GET_PATHS` in `RequestGuard.kt`. A test reads that list, so a new file the sign-in page needs has to be added there and in the test.

## Theme

Three choices, cycled by the button in the header: Auto (follow the system), Light, Dark. The choice is stored in `localStorage` under `sv-theme`. If storage is blocked, the page still works and Auto is used.

`style.css` has three blocks that define the same variables: `:root` (light, the default), `:root[data-theme="dark"]` and, for Auto, `@media (prefers-color-scheme: dark)` with `:root:not([data-theme="light"])`. Auto is no attribute at all, so an explicit Light is not overridden by a dark system setting. Rules use `var(--name)` only; a test fails if a colour is written anywhere else.

`theme.js` runs before the stylesheet is applied, so there is no flash of the wrong theme. The light values were chosen so that every text and button pair reaches 4.5:1; the dark values follow the on-device palette. The test computes the ratios from the stylesheet, so a later change that lowers one fails the build.

## Status bar

One bar at the top of the page (sticky). Left: the connection (`Connecting`, `Connected`, `Stale`, `Device unreachable`) and the time of the last refresh. Right: the result of the last action. A new message replaces the old one. There are no `alert()`, `confirm()` or `prompt()` calls; a test checks every script.

Destructive buttons use a two-press pattern. The first press turns the button red and says what the second press does; if nothing follows within 3 seconds it goes back. Deleting a camera uses the same pattern. A duplicate stream asks for a second press on Save ("Add anyway").

## Staying current

`sync.js` polls `/api/status`, `/api/cameras` and `/api/tour/status` together every 5 seconds.

- It runs only while the tab is visible. When the tab is hidden the timer is cleared; when it is shown again the page refreshes at once.
- A callback runs only when its data changed (compared as JSON), so a text field or a focused button is not disturbed. The camera list also compares a key (`SV.cameraKey`) before it redraws, and puts the focus back on the same button after a redraw.
- A failed poll keeps the last good data on screen and marks the connection stale. After 3 failures in a row it is shown as unreachable. The wait doubles after each failure (5, 10, 20, 40, 60 s at most) and goes back to 5 s after a success.
- A `401` goes to the sign-in page once and stops polling.
- The log view polls with the same loop, only while it is shown, not paused and the tab is visible.

## No lost updates

Enabling or disabling a camera uses `POST /api/camera/{id}/toggle`. Every other change to the list (move, delete, add, protocol, clear, discover) fetches the device's list first, changes that copy and saves it, so a change made elsewhere (a Home Assistant toggle, a second browser) is kept. There is still a short window between the fetch and the save; closing it needs per-camera endpoints, which belong to a P2 follow-up.

## Keyboard and remote

Every control is a button, link or form field, so Tab and the D-pad reach it. `:focus-visible` draws a 3 px outline in a colour chosen for each theme. Each camera has move-up and move-down buttons; drag and drop is kept as an extra. The add-camera dialog is a `role="dialog"`, closes on Escape and returns the focus to the button that opened it.

## Playback section

The page shows the saved player (`webview` or `media3`) and low-power setting, saves them with `POST /api/settings`, and shows the `playback` object of `/api/status` (player in use, transport, codec, size, frame rate, dropped frames, live-edge lag, reconnects). A value the player does not know is shown as a dash. A setting applies to the next camera that starts. Low-power mode is saved but changes nothing yet (see `playback.md`).

## Tests

`app/src/test/web/` runs with `node --test` and no packages:

- `ui.test.js`: safe rendering, CSP rules for every file, ids and actions the script uses exist, script order, no old bottom status line.
- `theme.test.js`: saved theme applied before ready, the button cycle, blocked storage, the three variable sets agree, no colour outside them, contrast, both pages load `theme.js` first, `/theme.js` is public.
- `sync.test.js`: timing and backoff on a fake clock, hidden tabs, stale and unreachable, unchanged data, `401`.
- `actions.test.js`: toggle endpoint, fetch before save, one message per action, no dialogs.

None of this runs a browser. `app.js` is checked only through the structural tests above.

## Not done

- Sub-stream choice per camera (the player has no sub-stream support yet).
- Per-camera create, update and delete endpoints.
- A screenshot in the README.
- The idle placeholder on the device screen keeps its own dark colours; the stream page overlay is already hidden while playing (P4c).
