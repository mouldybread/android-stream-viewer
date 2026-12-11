# Security Policy

## Supported versions

Only the latest release receives security fixes.

## Reporting a vulnerability

Please report vulnerabilities privately through GitHub:
**Security** tab > **Report a vulnerability**
(https://github.com/mouldybread/android-stream-viewer/security/advisories/new).

Do not open a public issue for security problems.

Include the app version, device and Android version, steps to reproduce, and the impact you expect.

I aim to acknowledge reports within 7 days and will credit reporters in the fix unless you prefer otherwise.

## Scope

In scope: the app, its web server on port 9090, how it stores the access code and settings, and the release build.
Out of scope: issues that need an already-compromised device, and weaknesses in go2rtc or the cameras themselves.

## Web interface and API

The web server needs a 6-digit access code. It opens on the TV the first time the app starts, and afterwards on a long press of the remote's select button. Scripts and Home Assistant send it in the `X-Access-Code` header. Browsers sign in once and then use a session cookie. [docs/design/remote-auth.md](docs/design/remote-auth.md) describes the checks, the lockouts and the reasons for them.

Reports about these are especially useful:

- Ways to use the web interface or API without the access code, or to get around the lockouts.
- Cross-site requests or DNS rebinding that get past the Host and Origin checks.
- Ways to make the app request an address it should not (the go2rtc address checks).
- Anything that reveals the access code, a session cookie or a camera address, including through `/api/logs`.
- Script injection through camera names, stream names or other saved values.

## Known limitations

These are documented and not treated as vulnerabilities:

- The server uses plain HTTP, so someone who can watch the local network can read the access code and the session cookie. Use it only on a network you trust.
- A 6-digit code behind a rate limit slows guessing but does not stop an attacker who can watch the traffic.
- When you save a go2rtc address by name, the name is looked up once to check it and again when the app connects. A name that changes its answer in between is not caught. Use an IP address if this matters to you.
- The app's main screen can be launched by any app on the device, and it accepts a `camera_name` extra. The extra can only choose a camera that is already saved. It cannot carry an address, change a setting or read the access code.
- Lockout counters are kept in memory and reset when the app restarts.
- On a debug build, `adb shell run-as` can read the access code, as with any app data.
- The access code and the session list are kept out of Android backups and device transfer. Camera settings and the saved go2rtc address follow Android's normal backup rules.
