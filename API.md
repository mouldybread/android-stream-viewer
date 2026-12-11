# Stream Viewer API

The server listens on port 9090 of the device: `http://<DEVICE_IP>:9090`. Use the device's IP address, not a hostname; requests with another `Host` header are refused with 403.

## Access

Every route except `GET /api/health` and `POST /api/login` needs the 6-digit access code. Send it in the `X-Access-Code` header, or sign in once with `POST /api/login` and keep the `sv_session` cookie. The code is shown on the TV (hold the select button on the remote).

The examples use `curl.exe`, which is what Windows ships. In PowerShell, put JSON in single quotes and escape each inner double quote as `\"`.

## Requests and responses

- Bodies are JSON, at most 64 KiB, and need a `Content-Length` header. Chunked bodies get 411.
- Every JSON error is `{"success": false, "message": "..."}`. Success bodies are `{"success": true, "message": "..."}` plus the fields listed per route. The read routes (`/api/cameras`, `/api/status`, `/api/tour/status`, `/api/default`, `/api/burn-in/status`, `/api/discover`) return their data directly.
- Fields must have the right type. A missing field or a wrong type is a 400 that names the field.

| Status | Meaning |
|---|---|
| 200 | Done. |
| 400 | Bad JSON, a missing or wrong-typed field, a value that is not allowed, or a go2rtc address that is refused. |
| 401 | No code, or a wrong code. |
| 403 | Wrong `Host` or `Origin`. |
| 404 | Unknown path, or an unknown camera id. |
| 405 | The path exists but not for this method. The `Allow` header lists the methods that work. |
| 411 | A body without `Content-Length`. |
| 413 | A body over 64 KiB. |
| 429 | Too many wrong codes. `Retry-After` gives the seconds to wait. |
| 500 | A real failure, for example go2rtc cannot be reached. The message is generic. |

A browser that opens a page without signing in is sent to `/login.html` (302).

## Routes

### GET /api/health

Public. Returns `{"status": "ok"}`.

Required fields: none

```powershell
curl.exe http://<DEVICE_IP>:9090/api/health
```

### POST /api/login

Signs in and sets the `sv_session` cookie (HttpOnly, SameSite=Strict, 30 days). A wrong code is 401; five wrong codes lock the address (429).

Required fields: code

```powershell
curl.exe -X POST -H "Content-Type: application/json" -d '{\"code\": \"123456\"}' -c cookies.txt http://<DEVICE_IP>:9090/api/login
```

### POST /api/logout

Ends the session and clears the cookie.

Required fields: none

```powershell
curl.exe -X POST -b cookies.txt http://<DEVICE_IP>:9090/api/logout
```

### GET /api/cameras

Returns an array of `{id, name, streamName, enabled, protocol, order}`.

Required fields: none

```powershell
curl.exe -H "X-Access-Code: <CODE>" http://<DEVICE_IP>:9090/api/cameras
```

### GET /api/camera-names

Returns the camera names as plain text, separated by commas. A comma inside a name is replaced by a space; `GET /api/cameras` has the exact names.

Required fields: none

```powershell
curl.exe -H "X-Access-Code: <CODE>" http://<DEVICE_IP>:9090/api/camera-names
```

### POST /api/cameras

Replaces the whole camera list. The body is a JSON array of up to 200 objects. Each object needs `name` and `streamName` (strings, 1 to 128 characters). Optional: `id` (letters, digits, `_` and `-`, up to 64; a new one is made when left out), `protocol` (`mse`, `webrtc` or `auto`; default `mse`), `enabled` (default true), `order` (a whole number; default the position). A problem names the camera, for example `Camera 2: Invalid stream name`. Returns `count`.

Required fields: none

### POST /api/camera/{id}/toggle

Turns a camera on or off. 400 for an id with characters that are not allowed, 404 for an id that is not saved. Returns `cameraId`, `cameraName` and `enabled`.

Required fields: none

```powershell
curl.exe -X POST -H "X-Access-Code: <CODE>" http://<DEVICE_IP>:9090/api/camera/abc-123/toggle
```

### POST /api/config

Plays a stream. `go2rtcUrl` must be the go2rtc server saved in the app or another private network address; internet addresses are refused with 400. Optional: `protocol` (`mse`, `webrtc` or `auto`; default `mse`). Returns `streamName` and `protocol`.

Required fields: go2rtcUrl, streamName

```powershell
curl.exe -X POST -H "X-Access-Code: <CODE>" -H "Content-Type: application/json" -d '{\"go2rtcUrl\": \"http://192.168.1.10:1984\", \"streamName\": \"frontdoor\", \"protocol\": \"mse\"}' http://<DEVICE_IP>:9090/api/config
```

### POST /api/discover

Saves the go2rtc address and returns the stream names as an object whose keys are the names (the values are empty objects). Source URLs from go2rtc are never returned. 500 when go2rtc does not answer with 200.

Required fields: serverUrl

```powershell
curl.exe -X POST -H "X-Access-Code: <CODE>" -H "Content-Type: application/json" -d '{\"serverUrl\": \"http://192.168.1.10:1984\"}' http://<DEVICE_IP>:9090/api/discover
```

### POST /api/save-server-url

Saves the go2rtc address without contacting it.

Required fields: url

```powershell
curl.exe -X POST -H "X-Access-Code: <CODE>" -H "Content-Type: application/json" -d '{\"url\": \"http://192.168.1.10:1984\"}' http://<DEVICE_IP>:9090/api/save-server-url
```

### POST /api/scan-cameras

Adds a camera for every go2rtc stream that is not saved yet. 400 when no go2rtc server is saved, 500 when it cannot be read. Returns `count`.

Required fields: none

```powershell
curl.exe -X POST -H "X-Access-Code: <CODE>" http://<DEVICE_IP>:9090/api/scan-cameras
```

### GET /api/status

Returns `playing`, `streamName`, `protocol`, `tourActive`, `go2rtcUrl` (credentials removed) and `defaultStream`.

Required fields: none

```powershell
curl.exe -H "X-Access-Code: <CODE>" http://<DEVICE_IP>:9090/api/status
```

### POST /api/stop

Stops a running tour and playback, and returns the TV to the idle screen. It is a 200 when nothing was playing. Returns `playing: false` and `tourActive: false`.

Required fields: none

```powershell
curl.exe -X POST -H "X-Access-Code: <CODE>" http://<DEVICE_IP>:9090/api/stop
```

### POST /api/tour/start

Starts the tour over the enabled cameras; 400 when none is enabled. Optional: `duration`, a whole number of seconds from 1 to 3600 (default 10). A tour never switches faster than every 5 seconds. Returns `cameraCount` and `duration`. The body can be left out.

Required fields: none

```powershell
curl.exe -X POST -H "X-Access-Code: <CODE>" -H "Content-Type: application/json" -d '{\"duration\": 10}' http://<DEVICE_IP>:9090/api/tour/start
```

### POST /api/tour/stop

Stops the tour only. The camera that is playing keeps playing; use `POST /api/stop` to stop both.

Required fields: none

```powershell
curl.exe -X POST -H "X-Access-Code: <CODE>" http://<DEVICE_IP>:9090/api/tour/stop
```

### GET /api/tour/status

Returns `active`, `cameraCount` and `currentStream`.

Required fields: none

```powershell
curl.exe -H "X-Access-Code: <CODE>" http://<DEVICE_IP>:9090/api/tour/status
```

### GET /api/default

Returns `defaultStream` (a string or null).

Required fields: none

```powershell
curl.exe -H "X-Access-Code: <CODE>" http://<DEVICE_IP>:9090/api/default
```

### POST /api/default

Sets the default stream. The field must be present; `null` clears the default.

Required fields: streamName

```powershell
curl.exe -X POST -H "X-Access-Code: <CODE>" -H "Content-Type: application/json" -d '{\"streamName\": \"frontdoor\"}' http://<DEVICE_IP>:9090/api/default
```

### GET /api/logs

Returns the server log as plain text.

Required fields: none

```powershell
curl.exe -H "X-Access-Code: <CODE>" http://<DEVICE_IP>:9090/api/logs
```

### GET /api/burn-in/status

Returns `enabled`, `interval` and `duration`, plus `intervalMinutes` (120) and `durationSeconds` (60). `interval` is in minutes and `duration` in seconds; they keep their names so Home Assistant sensors keep working.

Required fields: none

```powershell
curl.exe -H "X-Access-Code: <CODE>" http://<DEVICE_IP>:9090/api/burn-in/status
```

### POST /api/burn-in/toggle

Turns burn-in protection on or off. `enabled` must be true or false.

Required fields: enabled

```powershell
curl.exe -X POST -H "X-Access-Code: <CODE>" -H "Content-Type: application/json" -d '{\"enabled\": true}' http://<DEVICE_IP>:9090/api/burn-in/toggle
```

## Launching a camera with an intent

`com.tpn.streamviewer/.MainActivity` accepts the string extra `camera_name`. A launcher that sends the value as a number or a boolean (a camera named `1` or `true`) works too. The value is matched against the camera name or stream name, ignoring case, and can only select a camera that is already saved. Other extras are ignored.

```powershell
adb shell am start -n com.tpn.streamviewer/.MainActivity --es camera_name "FRONTDOOR"
```

## Changes from 1.1.x

- Failures return 400, 404 or 405 with `{success: false, message}` instead of 200, or 500 with `{error: ...}`. Check the HTTP status, and read `message`.
- `POST /api/stop` is new. `POST /api/tour/stop` stops the tour only and no longer clears the playing stream from `/api/status`.
- Field types are checked. `POST /api/tour/start` rejects a `duration` outside 1 to 3600 instead of clamping it, and `POST /api/default` needs the `streamName` field.
- `protocol` accepts only `mse`, `webrtc` and `auto`.
- `GET /api/camera-names` replaces commas inside names with spaces.
