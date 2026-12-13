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
- The setting, the device name and MAC address, and later the key live in the same private preferences file as the access code (`PrefsSecretStore`, file `remote_access`, excluded from backup).
- The server follows ESPHome release 2026.11.3 and says so in its hello and device info, so it reports the API version of that release (1.19), not the newer one on `dev`.

## What is supported

- One TCP server on port 6053, a few clients at most.
- Entities from the table below, pushed to every subscribed client when they change.
- Two user-defined services: `play_stream` and `start_tour`.
- Discovery through mDNS.

## What is not supported

- Password login. It was removed from the ESPHome API in 2026.1.0, so the key is the only login. Message ids 3 and 4 (the old authentication messages) are reserved and are never used.
- ESP-only features: Bluetooth proxy, voice assistant, OTA, logs streaming, camera frames, crash reports, and any entity kind not in the table.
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

## Pinned protocol version

Read on 13 December 2026:

| Item | Value | Where it was read |
|---|---|---|
| ESPHome release followed | 2026.11.3 (latest release, 10 December 2026) | GitHub releases |
| Server API version in `HelloResponse` | **1.19** | See below |
| CI client | `aioesphomeapi` 46.34.0 (latest release, 7 December 2026) | GitHub releases |

**Why 1.19.** On `dev` the hello says 1.20. The bump from 19 to 20 is one commit, `3de1503` ("Let clients fetch the crash recorded on the previous boot", 5 November 2026 02:04 UTC), whose diff changes `resp.api_version_minor = 19` to `20` in `api_connection.cpp`. The 2026.11 beta (`2026.11.0b1`) was cut on 4 November 2026 09:32 UTC, before that commit. The two `api_connection.cpp` commits between the cut and the bump (`6d3239b` store_yaml and `92723c9` voice_assistant) do not touch the version. So 2026.11.x reports 1.19. This is inferred from the commit history: the file at the tag could not be read as far as the hello handler, and it would be wrong only if `3de1503` was copied to the release branch. CP9 checks it against a real Home Assistant. Version 1.20 adds the crash report messages (ids 163 and 164), which this server does not have, so reporting it would claim something false.

Home Assistant only disconnects on a different major version; a different minor version only logs a warning.

**Where the field numbers come from.** `api.proto` was read on `dev` (commit `103fa21b544a3d66eb04579c7f87e8328237e74a`), which is newer than the 2026.11.3 tag. Changes between the 2026.11 beta cut and `dev` that matter here:

- `HelloResponse.keepalive_interval` (field 5) was added on 25 November. This server does not send it, and the keepalive rule below is the one at the tag.
- The crash report messages and `DeviceCapabilitiesResponse.crash_report` arrived on 5 November (the 1.20 bump).
- Entity lists stop sending the unused `object_id` field (29 November).
- Entity keys are hashed "from the raw name again" (29 November, `#23400`). Clients treat a key as an opaque number, and this server makes its own keys.
- One `execute_service` entry point for user-defined actions (30 November).
- The platform of each wizard entity (12 November).

The fields this server uses (the base messages below) are older than the cut. CP3 and CP4 must read the entity and service messages at the 2026.11.3 tag, not on `dev`, and record any difference here.

## Framing

- Plaintext frame: `0x00`, varint payload size (the type is not part of it), varint message type, payload.
- Noise frame: indicator `0x01`, 16-bit big-endian encrypted size, then the encrypted type, length and payload, and a 16-byte MAC.
- Noise: `Noise_NNpsk0_25519_ChaChaPoly_SHA256`, ChaCha20-Poly1305.

## Messages the server sends or reads

Ids are from `aioesphomeapi` v46.34.0 `MESSAGE_TYPE_TO_PROTO`. Those marked * were also seen in `api.proto`.

| Id | Message | Direction | Used in |
|---|---|---|---|
| 1* | HelloRequest | client to server | CP2 |
| 2* | HelloResponse | server to client | CP2 |
| 5* | DisconnectRequest | both | CP2 |
| 6* | DisconnectResponse | both | CP2 |
| 7* | PingRequest | both | CP2 |
| 8* | PingResponse | both | CP2 |
| 9* | DeviceInfoRequest | client to server | CP2 |
| 10* | DeviceInfoResponse | server to client | CP2 |
| 11* | ListEntitiesRequest | client to server | CP3 |
| 12* | ListEntitiesBinarySensorResponse | server to client | CP3 |
| 16* | ListEntitiesSensorResponse (not used) | server to client | not used |
| 17* | ListEntitiesSwitchResponse | server to client | CP3 |
| 18 | ListEntitiesTextSensorResponse | server to client | CP3 |
| 19* | ListEntitiesDoneResponse | server to client | CP3 |
| 20* | SubscribeStatesRequest | client to server | CP3 |
| 21* | BinarySensorStateResponse | server to client | CP3 |
| 26* | SwitchStateResponse | server to client | CP3 |
| 27 | TextSensorStateResponse | server to client | CP3 |
| 33* | SwitchCommandRequest | client to server | CP3 |
| 41 | ListEntitiesServicesResponse | server to client | CP4 |
| 42 | ExecuteServiceRequest | client to server | CP4 |
| 131 | ExecuteServiceResponse | server to client | CP4 |
| 49 | ListEntitiesNumberResponse | server to client | CP3 |
| 50 | NumberStateResponse | server to client | CP3 |
| 51 | NumberCommandRequest | client to server | CP3 |
| 52 | ListEntitiesSelectResponse | server to client | CP3 |
| 53 | SelectStateResponse | server to client | CP3 |
| 54 | SelectCommandRequest | client to server | CP3 |
| 61 | ListEntitiesButtonResponse | server to client | CP3 |
| 62 | ButtonCommandRequest | client to server | CP3 |
| 149* | DeviceCapabilitiesRequest | client to server | CP2 |
| 150* | DeviceCapabilitiesResponse | server to client | CP2 |

The sensor row (16) is listed only because the plan has no numeric sensor; it is not built.

Not used: ids 3 and 4 (reserved, password login), 124 and 125 (the messages that set a Noise key from the client; the key is only set in the app), 163 and 164 (crash report, API 1.20), and every other id in the table.

## Base messages (built in CP1)

CP1 has the codecs for the messages below and nothing else; the entity, command and service messages are added in CP3 and CP4, when their fields are read. Field numbers and limits (in bytes) are from `api.proto` on `dev` (see above).

| Message | Fields |
|---|---|
| HelloRequest | 1 `client_info` string; 2 `api_version_major` uint32; 3 `api_version_minor` uint32; 4 `outgoing_connection_target` bool (read and ignored) |
| HelloResponse | 1 `api_version_major`; 2 `api_version_minor`; 3 `server_info` string, at most 32; 4 `name` string, at most 31; 5 `keepalive_interval` uint32 (newer than 2026.11.3; the codec has it, the server does not send it) |
| DisconnectRequest | 1 `reason` (0 unspecified, 1 provisioning closed) |
| DeviceInfoResponse, fields sent | 2 `name` (31); 3 `mac_address` (17); 4 `esphome_version` (32); 5 `compilation_time` (25); 6 `model` (127); 12 `manufacturer` (20); 13 `friendly_name` (120); 19 `api_encryption_supported` bool |
| DisconnectResponse, PingRequest, PingResponse, DeviceInfoRequest, ListEntitiesRequest, ListEntitiesDoneResponse, SubscribeStatesRequest, DeviceCapabilitiesRequest | no fields |
| DeviceCapabilitiesResponse | every field is optional and none is sent |

The codecs follow these rules: a zero number, a false flag and an empty string are not written (proto3); every string and byte field has a limit; text must be valid UTF-8; unknown fields are skipped; groups, a number over ten bytes, a 32-bit number that does not fit, and a field cut short are refused; a plaintext frame is limited to 64 KiB. `DeviceInfoResponse` refuses a MAC address that is not like `AA:BB:CC:DD:EE:FF`.

## Server behaviour (built in CP2)

`EsphomeServer` is a plain JVM class. The service runs it under a second `ServerSupervisor` (the one that runs the web server), so a busy port is retried with the same backoff.

- A client must open with a hello. It is answered with the API version, the release string and the device name. Until then nothing else is answered.
- After the hello: device info, an empty capabilities answer, ping, the entity list (empty until CP3), a state subscription (no answer needed until CP3), and disconnect. An id the server does not know is ignored, as ESPHome does.
- A client is closed without a reason when it sends anything but a hello first, a second hello, a frame that is not valid or over 64 KiB, a known message with a bad payload, or nothing for too long. At most 4 clients are served; a fifth is closed at once.
- Time limits: 30 s for each read until the hello has arrived, then 120 s of silence. Home Assistant's client pings every 20 s. The limits are per read, so a client that sends one byte at a time can hold a slot, which is accepted on a local network.
- The log holds events (a client was closed, and the kind of reason), never what a client sent.
- The device name is `stream-viewer-` and four hex digits. The MAC address is random, locally administered and not multicast. Both are made once and kept. The model is "Android app", the manufacturer "Stream Viewer", and `esphome_version` is the release followed.

## The CI client

`scripts/ci/esphome_client.py` runs `aioesphomeapi` 46.34.0 against the server. What it relies on, and where that was read:

- `APIClient(address, port, password=None, *, client_info, expected_name, expected_mac, noise_psk, ...)`: `client_base.py` at v46.34.0.
- `connect(login=True)`, `api_version`, `device_info()`, `list_entities_services()`: the README at v46.34.0. The script passes `login=True` only if the argument exists.
- `APIVersion` has `major` and `minor`; `DeviceInfo` has `name`, `mac_address`, `esphome_version`, `model`, `manufacturer`, `friendly_name`, `api_encryption_supported`: `model.py` at v46.34.0.
- `list_entities_services()` returns `tuple[list[EntityInfo], list[UserService]]`: `client.py` on the main branch (commit `102a754`), not at the tag.
- `expected_mac` is lower case without separators: the docstring in `client_base.py`.

The interop test only proves that the client and this server agree; it does not check them against Home Assistant.

## Facts that shape the code

Read from `api_connection.cpp` at the 2026.11.3 tag (the file is cut off before the hello handler) and from `api.proto`:

- Keepalive at the tag: the ESPHome device sends a ping after the idle time (`KEEPALIVE_TIMEOUT_MS`) and drops a client that has not answered within 2.5 times that. The `dev` proto describes a configurable interval and 1.5 times; that is newer than the tag.
- Handshake: ESPHome drops a client that has not finished the hello within 60 s. The time starts at the connection, and a ping before the hello does not restart it. This server uses 30 s per read.
- Entity keys at the tag are `get_object_id_hash()` of the entity, the hash of its object id. Clients treat a key as an opaque number.
- Entity messages carry `key` (a `fixed32`) and `name`. A key is unique only within its platform and device.
- A client at API 1.15 or newer asks `DeviceCapabilitiesRequest` and reads the feature flags from the answer instead of from `DeviceInfoResponse`. The server answers with an empty `DeviceCapabilitiesResponse`, meaning no optional feature.
- If anything fails in the first two steps (hello and its answer), both sides close the connection at once and no disconnect message is sent.
- When a device has no encryption key and the client opens with a Noise hello, ESPHome switches the connection to Noise with a key of 32 zero bytes, so a key can be set without being sent in plaintext. We are always provisioned, so we never accept that key. `aioesphomeapi` has the same constant (`ZERO_NOISE_PSK`). Home Assistant also uses a deliberately wrong key to make a device send its hello; CP6 must read the ESPHome Noise frame helper to see exactly what the server sends after a failed handshake before it writes this part.

## Still to read

- CP3: the field list of each entity message in the table (binary sensor, switch, text sensor, number, select, button) and of its state and command messages, at the 2026.11.3 tag.
- CP4: the field lists of `ListEntitiesServicesResponse`, `ExecuteServiceRequest` and `ExecuteServiceResponse`, at the same tag.
- CP6: what the server sends after a wrong Noise key.
- CP9: the API version a real 2026.11.x device reports, checked against a real Home Assistant.

Each checkpoint records what it read in this note.

## Threat model

- Port 6053 is open to the local network. Anyone on it can open a connection, so the key is the only protection.
- A client that has not finished the handshake can do nothing, and times out.
- Every frame and field has a size limit. A wrong key, a bad handshake or an oversized frame closes the connection without a detailed reason.
- The key is never logged, never put in a message, and returned only by the routes meant to show it (CP8), which need the access code.
- No camera source URL and no go2rtc credential crosses this API.
- The mDNS record names the device and carries no secret.

## Checkpoints

See #42: CP0 design and switch, CP1 protocol core, CP2 server and identity, CP3 entities and state, CP4 services, CP5 cameras, CP6 encryption, CP7 discovery, CP8 page and API, CP9 end to end and docs.
