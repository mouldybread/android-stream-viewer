# ESPHome integration: design note

Tracking issue: #42. Integration branch: `feature/esphome-integration`.

## Goal

The app speaks the ESPHome native API and advertises itself over mDNS, so Home Assistant finds it as an ESPHome device and shows the controls the HTTP API has today. The app is not an ESP device and claims nothing beyond what the protocol needs. The HTTP API on port 9090 does not change.

## Decisions

- Minimum Android stays at API 29.
- X25519 is written in Kotlin (RFC 7748) and tested with the RFC vectors. ChaCha20-Poly1305, SHA-256 and HMAC come from the platform. No new dependency unless a checkpoint finds a reason.
- The key shown in the UI is the ESPHome Noise encryption key: 32 random bytes, base64.
- Release builds accept encrypted connections only. Plaintext is for debug builds and the CI client.
- The feature is off by default (`EsphomeSettings.enabled`). Turning it off closes the port and removes the mDNS record.
- The setting and, later, the key live in the same private preferences file as the access code (`PrefsSecretStore`, file `remote_access`, excluded from backup).

## What is supported

- One TCP server on port 6053, a few clients at most.
- Entities from the table below, pushed to every subscribed client when they change.
- Two user-defined services: `play_stream` and `start_tour`.
- Discovery through mDNS.

## What is not supported

- Password login. It was removed from the ESPHome API in 2026.1.0, so the key is the only login.
- ESP-only features: Bluetooth proxy, voice assistant, OTA, logs streaming, camera frames, and any entity kind not in the table.
- `add_stream`. Its source URL carries camera passwords and Home Assistant would store it.
- Acting as an ESPHome client (outgoing connections).

## Entities

Keys come from a fixed object id for each entity, so they do not change between runs.

| Object id | Name | Kind | HTTP API it matches |
|---|---|---|---|
| `stop` | Stop | button | `POST /api/stop` |
| `stop_tour` | Stop tour | button | `POST /api/tour/stop` |
| `start_tour` | Start tour | button (saved interval) | `POST /api/tour/start` |
| `burn_in` | Burn-in protection | switch | `/api/burn-in/*` |
| `low_power` | Low-power mode | switch | `/api/settings` `lowPower` |
| `player` | Player | select | `/api/settings` `player` |
| `tour_interval` | Tour interval | number, 5 to 3600 s | `/api/tour/start` `duration` |
| `playing_now` | Playing now | text sensor | `/api/status` `streamName` |
| `playing` | Playing | binary sensor | `/api/status` `playing` |
| `tour_active` | Tour active | binary sensor | `/api/tour/status` `active` |
| `screen_open` | Screen open | binary sensor | `/api/status` `displayAttached` |
| `protocol` | Protocol | text sensor | `/api/status` `protocol` |
| `default_stream` | Default stream | select | `/api/default` |

CP5 adds one switch per camera and a "Show camera" select.

Commands go through the same code the HTTP routes use. A command that needs the screen follows the 202 rule of the HTTP API: it is kept and runs when the screen opens.

## Protocol facts read from the ESPHome source

Read from `esphome/components/api/api.proto` (dev branch) and the ESPHome developer documentation:

- Plaintext frame: `0x00`, varint payload size, varint message type, payload. Noise frame: indicator `0x01`, 16-bit big-endian encrypted size, then the encrypted type, length and payload and a 16-byte MAC.
- Noise: `Noise_NNpsk0_25519_ChaChaPoly_SHA256`, ChaCha20-Poly1305.
- Message ids seen in `api.proto`: HelloRequest 1, HelloResponse 2, DeviceInfoRequest 9, DeviceInfoResponse 10, ListEntitiesRequest 11, ListEntitiesDoneResponse 19.
- HelloResponse carries `api_version_major` and `api_version_minor`. The client (Home Assistant) checks them: a major mismatch disconnects at once, a minor mismatch only warns.

## Still to pin (CP1 starts with this)

The version constants and the remaining message ids could not be read while writing CP0, so they are not written here from memory. CP1 must record, from the ESPHome release it targets:

- the ESPHome release and its `api.proto` commit,
- the `api_version_major` and `api_version_minor` the server reports,
- the id and field list of every message the server sends or reads,
- the `aioesphomeapi` version used by the CI client (CP2).

## Threat model

- Port 6053 is open to the local network. Anyone on it can open a connection, so the key is the only protection.
- A client that has not finished the handshake can do nothing, and times out.
- Every frame and field has a size limit. A wrong key, a bad handshake or an oversized frame closes the connection without a detailed reason.
- The key is never logged, never put in a message, and returned only by the routes meant to show it (CP8), which need the access code.
- No camera source URL and no go2rtc credential crosses this API.
- The mDNS record names the device and carries no secret.

## Checkpoints

See #42: CP0 design and switch, CP1 protocol core, CP2 server and identity, CP3 entities and state, CP4 services, CP5 cameras, CP6 encryption, CP7 discovery, CP8 page and API, CP9 end to end and docs.
