# Remote access: access code, request checks and web page

This note describes how the web server on port 9090 protects itself and why. It covers P1 (issue #4). The same ideas are used in DisplayLauncher and adb-auto-enable.

## What the server must resist

The server controls what a TV shows and can make the app fetch from a go2rtc address. Before P1 it had no authentication and trusted every request. The risks were:

- Anyone on the network could use it.
- A web page open in a browser on the same network could send requests to it (cross-site requests), or reach it through a hostname that points at the device (DNS rebinding).
- A saved or typed go2rtc address could point the app at any host (server-side request forgery).
- A camera name containing markup ran as script in the control page (stored XSS), which the page's inline script and style made impossible to forbid with a Content-Security-Policy.
- Logs and API replies exposed camera addresses.

## The order of checks

`RequestGuard` runs before any route and before any request body is read:

1. **Host.** The `Host` header must be `127.0.0.1`, `localhost` or one of the device's own addresses, with the port the server listens on. Anything else gets `403`. This stops DNS rebinding. Loopback stays allowed for `adb forward` and the on-device page.
2. **Method.** Only `GET`, `HEAD` and `POST`. Others get `405`.
3. **Body size (POST).** A request with `Transfer-Encoding` gets `411`. An invalid `Content-Length` gets `400`. More than 64 KiB gets `413`. A POST with no `Content-Length` counts as an empty body, so body-less calls from curl and Home Assistant keep working.
4. **Origin (POST).** If `Origin` (or `Referer` when there is no `Origin`) is present, it must name this server. Otherwise `403`. Requests with neither header, such as curl, are not affected and still need the code.
5. **Open routes.** `GET /api/health`, `GET /login.html`, `GET /login.js`, `GET /style.css` and `POST /api/login` need no code.
6. **Session cookie.** A valid cookie is accepted at once, before the rate limiter is looked at.
7. **Rate limit, then access code.** An address that is locked out gets `429` with `Retry-After`. Otherwise the `X-Access-Code` header is compared. A wrong code counts as a failure and gets `401`.
8. **Nothing valid.** A browser asking for `/` is redirected to `/login.html`. Everything else gets `401`.

Forwarding headers such as `X-Forwarded-For` are never read. The address used for lockouts is the socket's peer address.

## Access code and sessions

- The code is six digits from `SecureRandom`, created the first time it is needed. It is compared in constant time.
- It is kept in its own preferences file, `remote_access` (keys `access_code`, `session_hashes` and `code_acknowledged`), so it can be left out of backups. A debug build can read it with `run-as` for smoke tests.
- Logging in with `POST /api/login` returns a 256-bit random token in the `sv_session` cookie (`HttpOnly`, `SameSite=Strict`). Only the SHA-256 hash of each token is stored, at most 20 of them. The oldest is dropped first.
- Replacing the code removes every session.

### Why a valid cookie skips the rate limiter

The first version of the guard asked the rate limiter before it looked at the cookie. That let someone else's wrong codes lock out a signed-in browser: either from the same address, or from any address once the global limit was hit. A token has 256 bits, so there is nothing to guess and no reason to rate limit it. The guard now checks the cookie first. Access codes sent in a header are still limited. `RequestGuardSessionTest` covers both cases.

## Rate limits

- 5 wrong codes from one address lock that address for 60 seconds. Each further lockout doubles the wait, up to one hour.
- 20 wrong codes within 10 minutes, from any addresses together, lock everyone who has no valid session. This includes a request with the right code.
- Counters live in memory and reset when the app restarts.

An attacker can use the global limit to stop new sign-ins for a while. Sessions that already exist keep working, and so does the on-device screen, which does not use the network.

## Go2rtc addresses

The discover, scan and save-address routes, and `/api/config`, accept only `http` or `https` addresses whose host is a private (RFC 1918), link-local, loopback or shared (100.64.0.0/10, for example Tailscale) address, or the saved go2rtc host. Redirects are not followed, and replies are capped in size. An address is saved only after it passes. `/api/discover` returns the stream names and not the go2rtc reply.

A hostname is looked up once to check it and again when the app connects. The two answers could differ. This is a known limitation. It is not closed by pinning the address, because go2rtc is normally reached by an address that can change, and refusing names would break existing setups.

## The web page

The control page lives in `assets/web/` and uses no inline script, no inline style, no `style=` attributes and no `on...=` handlers, so the server can send `Content-Security-Policy: default-src 'self'` without exceptions. Camera rows are built with `textContent` and `data-*` attributes, never from strings of HTML. The server accepts camera ids made only of letters, digits, `_` and `-` (up to 64 characters), so an id cannot carry markup either.

The server serves only files from `assets/web/`. The on-device player page, `stream.html`, is loaded into the WebView by the app itself and is not served over HTTP. It keeps its inline script and style for now, because the server's policy does not apply to a page the WebView loads itself. Moving them is later work.

`ui.test.js` (run with `node --test`) checks this on every build: no `innerHTML` or similar calls in scripts, no inline script, style or handlers in pages, no external resources, and every element id and `data-action` the script uses exists.

Responses carry `Content-Security-Policy`, `X-Frame-Options: DENY`, `X-Content-Type-Options: nosniff`, `Cache-Control: no-store` and `Cross-Origin-Resource-Policy: same-origin`. No CORS headers are sent.

## Logs

`/api/logs` needs the code. Addresses are written without user info or query string, request lines show the method and path only, and refused requests are logged at most once a second so a flood cannot push real entries out.

## The access code on the TV

- The first time the app starts, the screen opens by itself. It counts as seen once it has been closed, so an interrupted first launch shows it again.
- Afterwards, hold the remote's select button for about a second.
- **New code** needs a second press within 5 seconds. It replaces the code and signs out every browser and script.
- Back closes it. It also closes by itself after 2 minutes without a key press.
- The code is never shown on the idle display, in a notification or in logs.

The screen is `AccessCodeOverlay`. Its rules are in `AccessCodeScreen`, which has no Android code and is covered by unit tests.

## Backup

`backup_rules.xml` (Android 11 and older) and `data_extraction_rules.xml` (Android 12 and newer, cloud backup and device transfer) leave out `remote_access.xml`. A restored or transferred install therefore makes a new code. `BackupRulesTest` reads the real files and fails if the exclusion is removed.

## The exported activity

`MainActivity` stays exported, because Home Assistant and Display Launcher start it. Its `camera_name` extra can only select a camera that is already saved, and it plays it from the saved go2rtc address. It cannot carry an address, change a setting or reveal the code. Any app on the device can send it, so an app on the TV can change which saved camera is showing. That is accepted.

## Differences from DisplayLauncher and adb-auto-enable

| Topic | DisplayLauncher / adb-auto-enable | Stream Viewer |
|---|---|---|
| Session cookie | `dl_session` / `adb_session` | `sv_session` |
| Body limit | 16 KiB (1 KiB in adb-auto-enable) | 64 KiB, because camera lists are larger |
| Shared address space (100.64.0.0/10) | not applicable | allowed for go2rtc addresses |
| Chunked request bodies | not handled specially | refused with `411` |
| Code screen | on the main screen | full-screen panel, opened by long press of select |

## Known limits

The server uses plain HTTP, and a 6-digit code behind a rate limit does not stop someone who can watch the network. The hostname lookup gap above remains. Both are listed in `SECURITY.md`.

## Tests

JVM unit tests cover the access code, the rate limiter, the guard (including the session-before-limiter order), the login service, the address policy, camera input rules, the on-device screen rules and the backup files. The Node tests cover the web page. CI runs both. Nothing here replaces trying it on a TV: sign in from a browser, send a command with the header from Home Assistant, trigger a lockout, replace the code on the TV, and check that playback still starts.
