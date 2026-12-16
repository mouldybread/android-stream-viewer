<div align="center">

[![GitHub stars](https://img.shields.io/github/stars/mouldybread/stream-viewer?style=for-the-badge)](https://github.com/mouldybread/stream-viewer)
[![GitHub release](https://img.shields.io/github/v/release/mouldybread/stream-viewer?style=for-the-badge)](https://github.com/mouldybread/stream-viewer/releases)
[![GitHub All Releases](https://img.shields.io/github/downloads/mouldybread/stream-viewer/total?style=for-the-badge)](https://github.com/mouldybread/stream-viewer/releases)
[![GitHub license](https://img.shields.io/github/license/mouldybread/stream-viewer?style=for-the-badge)](https://github.com/mouldybread/stream-viewer/blob/main/LICENSE)
[![GitHub issues](https://img.shields.io/github/issues/mouldybread/stream-viewer?style=for-the-badge)](https://github.com/mouldybread/stream-viewer/issues)

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="docs/images/logo-dark.svg">
  <img src="docs/images/logo-light.svg" alt="Stream Viewer logo" height="200">
</picture>

# Stream Viewer
</div>



Use your android device to watch video streams from go2rtc. Control it from Home Assistant as a native ESPHome device, or through the web interface and the HTTP API. The APK in Releases is built by GitHub from the source code in this repository, signed and attested (see "Verifying the download").

> [!CAUTION]
> Every request to the web server needs a 6-digit access code, shown on the TV the first time the app starts (hold the select button on the remote to show it again). The server uses **plain HTTP**: the code and the sign-in cookie are not encrypted, so anyone who can watch your network can read them.
>
> ❌ **DO NOT** expose this app directly to the internet  
> ❌ **DO NOT** port forward 9090 (or 6053 to 6072, the Home Assistant ports) to the internet  
> ❌ **DO NOT** use on untrusted networks (public WiFi, etc.)
>
> See [SECURITY.md](SECURITY.md).


## Features

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="docs/images/web-interface-dark.png">
  <img src="docs/images/web-interface-light.png" alt="The Stream Viewer web interface: the camera list, the playback settings and the Home Assistant (ESPHome) box" align="right" width="500">
</picture>

- Automatically indexes cameras from your go2rtc server
- WebRTC and MSE playback, with automatic fallback
- Media3 player over RTSP with automatic fallback
- Live playback numbers
- Camera tour mode
- Burn-in mitigation
- Web control interface
- HTTP API for Home Assistant and scripts, with every route documented in [API.md](API.md)
- ESPHome Impersonation - See [docs/esphome.md](docs/esphome.md)
- Intent-based camera launching

<br clear="right">

## Installation
Requires Android 10 or later.
1. Download the APK from Releases
2. Enable "Install from Unknown Sources" on your Android device
3. Install APK via ADB, file manager, or browser
4. Open the app on the device once. It shows the 6-digit access code and starts the background service (allow notifications on Android 13 and later, or the service notification stays hidden)
5. Open `http://<DEVICE_IP>:9090` in a browser, sign in with the code and set the go2rtc server URL

(Or build from source)

> [!IMPORTANT]
> ⚠️ Burn-In Prevention: This app includes a burn-in prevention feature that periodically blanks the screen to reduce the risk of screen burn-in. This feature may not be sufficient for all devices and usage scenarios. OLED and certain LCD displays are particularly susceptible to burn-in. Users are responsible for implementing their own mitigation appropriate to their specific device and usage patterns. Static camera views displayed 24/7, even with blanking enabled, can still result in permanent screen damage over time. I assume no responsibility for screen burn-in or damage resulting from use of this application.


## Verifying the download

Each release has the APK and a `.sha256` file, and the APK is attested: GitHub records that this repository's release workflow built it from the tagged commit. To check a download (PowerShell):

```powershell
Get-FileHash .\StreamViewer-v1.2.0.apk -Algorithm SHA256
gh attestation verify .\StreamViewer-v1.2.0.apk --repo mouldybread/stream-viewer
```

The hash must match the `.sha256` file. See [docs/releasing.md](docs/releasing.md).


## API Endpoints

Every route except `/api/health` and `/api/login` needs the access code in an `X-Access-Code` header (or the session cookie from `/api/login`). [API.md](API.md) lists every route with its fields, status codes and `curl.exe` examples.


## Intent Support

The app supports launching with specific cameras via Android intents. This enables direct camera selection from Home Assistant, automation tools, or other Android apps.

### Intent Format
```
Action: android.intent.action.MAIN
Package: com.tpn.streamviewer
Extra: camera_name - The camera name to load (text; a number or boolean sent by a launcher tool is converted to text)
```

### Example ADB Command

```bash
adb shell am start -n com.tpn.streamviewer/.MainActivity --es camera_name "FRONTDOOR"
```

See the Home Assistant integration guide for automation examples.

## Home Assistant Integration

There are two ways to connect to Home Assistant. They can be used together.

- **HTTP API and intents:** see `home-assistant/README.md` for complete setup instructions including intent-based automation examples.
- **ESPHome device:** turn on **Home Assistant (ESPHome)** in the web interface, then add the device in Home Assistant with the encryption key shown there. It gives you buttons, switches, selects and sensors for the app, one tour switch per camera, and the `play_stream` and `start_tour` services. The connection uses port 6053, or the next free port up to 6072 if another program holds it (the web interface shows the port in use), and release builds accept encrypted connections only. See [docs/esphome.md](docs/esphome.md).


## Building from Source

```bash
./gradlew assembleRelease
```

Without the signing variables (`KEYSTORE_PASSWORD`, `KEY_ALIAS`, `KEY_PASSWORD` and a keystore file) the release build is unsigned. The version comes from the git tag; `./gradlew printVersion` shows it. Releases are described in [docs/releasing.md](docs/releasing.md).

Run the unit tests with `./gradlew :app:testDebugUnitTest`. Pull requests also run the web tests, the API contract check, CodeQL and emulator tests on Android TV images (see [docs/design/emulator-tests.md](docs/design/emulator-tests.md)).

## Documentation

- [API.md](API.md): every HTTP route, with fields, status codes and examples
- [docs/esphome.md](docs/esphome.md): setting up the Home Assistant (ESPHome) device
- [home-assistant/README.md](home-assistant/README.md): the HTTP API and intent setup for Home Assistant
- [SECURITY.md](SECURITY.md): the threat model and what is protected
- [docs/releasing.md](docs/releasing.md): how releases are built and verified
- [docs/design/](docs/design/): design notes for each part of the app

## Credits

Developed with AI assistance. Uses go2rtc for stream handling, NanoHTTPD for the embedded web server and AndroidX Media3 for the optional native player. The mDNS discovery code is adapted from [Glassworks](https://github.com/GlassworksHQ/glassworks) (MIT), see [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md). The ESPHome connection is tested against [aioesphomeapi](https://github.com/esphome/aioesphomeapi).
