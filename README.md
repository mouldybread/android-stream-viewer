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

> [!IMPORTANT]
> ⚠️ Burn-In Prevention: While this app includes a burn-in prevention feature that periodically blanks the screen to reduce the risk of screen burn-in, this feature may not be sufficient for all devices and usage scenarios. OLED and certain LCD displays are particularly susceptible to burn-in from static images displayed for extended periods. Users are responsible for implementing their own mitigation strategies appropriate to their specific device and usage patterns. Best practice: Regularly change the displayed content by using tour mode, setting reasonable display timeouts, or scheduling automatic camera rotations. Static camera views displayed 24/7, even with blanking enabled, can still result in permanent screen damage over time. I assume no responsibility for screen burn-in or damage resulting from use of this application.

## Features

<img src="screenshot.png" alt="Screenshot of GUI" align="right" width="500">

- Automatically indexes cameras from your go2rtc server, or add a stream from a source URL and go2rtc creates it for you
- WebRTC and MSE playback, with automatic fallback from WebRTC to MSE when a camera will not connect
- Optional native Media3 player over RTSP (experimental), with automatic fallback to the WebView
- Live playback numbers (dropped frames, frame rate, size, codec, transport) while a camera plays
- Camera tour mode (cycle through the enabled cameras) with a saved interval
- Burn-in protection (blanks the screen for 1 minute every 2 hours)
- Web control interface: light and dark themes, live refresh, drag to reorder cameras, device logs, protected by a 6-digit access code
- Runs as a background service: starts at boot and answers the API while the screen is closed (play and tour commands wait until the screen opens)
- HTTP API for Home Assistant and scripts, with every route documented in [API.md](API.md)
- **Home Assistant (ESPHome) device** - Optional, off by default: the app shows up in Home Assistant as an ESPHome device with entities and services, over an encrypted connection. See [docs/esphome.md](docs/esphome.md)
- **Intent-based camera launching** - Launch specific cameras directly via Android intents from Home Assistant or other apps
- Persistent go2rtc server configuration

<br clear="right">

## API Endpoints

Every route except `/api/health` and `/api/login` needs the access code in an `X-Access-Code` header (or the session cookie from `/api/login`). [API.md](API.md) lists every route with its fields, status codes and `curl.exe` examples.

### Camera Management
- `GET /api/cameras` - Get all cameras (full JSON)
- `GET /api/camera-names` - Get camera names as comma-separated list
- `POST /api/cameras` - Save cameras
- `POST /api/camera/{id}/toggle` - Toggle camera enabled/disabled

### Streaming
- `POST /api/config` - Configure stream
- `GET /api/status` - What is playing, the player in use, the saved settings and the playback numbers
- `POST /api/stop` - Stop playback and any tour, and return to the idle screen
- `GET /api/settings`, `POST /api/settings` - Player (WebView or Media3), low-power mode and tour interval

### Tour
- `POST /api/tour/start` - Start camera tour
- `POST /api/tour/stop` - Stop the tour only; the camera that is playing keeps playing
- `GET /api/tour/status` - Get tour status

### Configuration
- `POST /api/discover` - Discover cameras from go2rtc
- `POST /api/add-stream` - Create a stream on go2rtc from a source URL and add the camera
- `POST /api/scan-cameras` - Import every go2rtc stream that is not saved yet
- `POST /api/save-server-url` - Save go2rtc server URL
- `POST /api/default` - Set default camera
- `GET /api/default` - Get default camera

### Home Assistant (ESPHome)
- `GET /api/esphome/status` - Switch, device name, port and connected clients (never the key)
- `POST /api/esphome/settings` - Turn the ESPHome server on or off
- `GET /api/esphome/key` - Get the encryption key
- `POST /api/esphome/regenerate-key` - Make a new key and disconnect every client

### System
- `GET /api/health` - Health check (no code needed)
- `POST /api/login`, `POST /api/logout` - Browser sign-in
- `GET /api/logs` - Get server logs
- `GET /api/burn-in/status` - Get burn-in protection status
- `POST /api/burn-in/toggle` - Toggle burn-in protection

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

## Requirements

Android 10 (API 29) or later. **v1.1.6 is the last release for Android 7 to 9**; those devices stay on that version. See [docs/design/min-sdk-29.md](docs/design/min-sdk-29.md).

## Installation

1. Download the APK from Releases
2. Enable "Install from Unknown Sources" on your Android device
3. Install APK via ADB, file manager, or browser
4. Open the app on the device once. It shows the 6-digit access code and starts the background service (allow notifications on Android 13 and later, or the service notification stays hidden)
5. Open `http://<DEVICE_IP>:9090` in a browser, sign in with the code and set the go2rtc server URL

(Or build from source)

## Verifying the download

Each release has the APK and a `.sha256` file, and the APK is attested: GitHub records that this repository's release workflow built it from the tagged commit. To check a download (PowerShell):

```powershell
Get-FileHash .\StreamViewer-v1.2.0.apk -Algorithm SHA256
gh attestation verify .\StreamViewer-v1.2.0.apk --repo mouldybread/stream-viewer
```

The hash must match the `.sha256` file. See [docs/releasing.md](docs/releasing.md).

## Compatible Devices

Tested on Amazon Echo Show 5 & Chromecast with Google TV 4K

Some devices may struggle with WebRTC. In which case use a lower bitrate/framerate/resolution or switch to MSE. The optional Media3 player has so far been tested on emulators only.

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
