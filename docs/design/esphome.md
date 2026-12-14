# ESPHome integration: design note

Tracking issue: #42. Integration branch: `feature/esphome-integration`.

## Goal

The app speaks the ESPHome native API and advertises itself over mDNS, so Home Assistant finds it as an ESPHome device and shows the controls the HTTP API has today. The app is not an ESP device and claims nothing beyond what the protocol needs. The HTTP API on port 9090 does not change.

## Decisions

- Minimum Android stays at API 29.
- X25519 is written in Kotlin (RFC 7748) and tested with the RFC vectors, because the platform has it only from Android 13. ChaCha20-Poly1305, SHA-256 and HMAC come from the platform. No new dependency.
- The key shown in the UI is the ESPHome Noise encryption key: 32 random bytes, base64.
- Release builds accept encrypted connections only. Plaintext is for debug builds and the CI client (`EsphomeServer.Limits.allowPlaintext`, set from `BuildConfig.DEBUG` in the service).
- The feature is off by default (`EsphomeSettings.enabled`). Turning it off closes the port and removes the mDNS record.
- The setting, the device name and MAC address, and the key live in the same private preferences file as the access code (`PrefsSecretStore`, file `remote_access`, excluded from backup).
- The server follows ESPHome release 2026.11.3 and says so in its hello and device info, so it reports the API version of that release (1.19), not the newer one on `dev`.

## What is supported

- One TCP server, a few clients at most. It listens on port 6053 (`EsphomeSettings.PORT`). When another program holds that port, a start tries the next ports in order, 6054 and so on up to 6072, and uses the first free one (`PortFallback`, 20 ports in all). Every start begins again at 6053 and nothing is remembered, so the port goes back to 6053 at the next restart once it is free. The port the server really bound is the one the page, `GET /api/esphome/status` and the mDNS record show. When all 20 ports are busy the start fails and the supervisor retries as it does for any failed start. A client that saved the old port is not told about a new one.
- Encrypted connections (Noise), and plaintext in debug builds.
- Entities from the table below, pushed to every subscribed client when they change.
- A Show camera select and a Tour switch for each saved camera.
- Two user-defined services: `play_stream` and `start_tour`.
- Discovery through mDNS.
- A box on the control page and four routes to turn the feature on or off and to show, copy or regenerate the key.

## What is not supported

- Password login. It was removed from the ESPHome API in 2026.1.0, so the key is the only login. Message ids 3 and 4 (the old authentication messages) are reserved and are never used.
- ESP-only features: Bluetooth proxy, voice assistant, OTA, logs streaming, camera frames, crash reports, and any entity kind not in the table.
- `add_stream`. Its source URL carries camera passwords and Home Assistant would store it.
- Acting as an ESPHome client (outgoing connections).
- Setting the key from a client (messages 124 and 125), and the all-zero provisioning key that ESPHome accepts on a device that has no key.

## Entities

Keys come from a fixed object id for each entity, so they do not change between runs.

| Object id | Name | Kind | Category | HTTP API it matches |
|---|---|---|---|---|
| `stop` | Stop playback | button | none | `POST /api/stop` |
| `tour` | Tour | switch | none | `POST /api/tour/start` and `POST /api/tour/stop` |
| `burn_in` | Burn-in protection | switch | config | `/api/burn-in/*` |
| `low_power` | Low-power mode | switch | config | `/api/settings` `lowPower` |
| `player` | Player | select | config | `/api/settings` `player` |
| `tour_interval` | Tour interval | number, 5 to 3600 s | config | `/api/settings` `tourInterval` |
| `playing_now` | Playing now | text sensor | none | `/api/status` `streamName` |
| `playing` | Playing | binary sensor | none | `/api/status` `playing` |
| `screen_open` | Screen open | binary sensor | diagnostic | `/api/status` `displayAttached` |
| `protocol` | Protocol | text sensor | diagnostic | `/api/status` `protocol` |
| `default_stream` | Default stream | select | config | `/api/default` |

When there is at least one saved camera, CP5 adds these after the eleven:

| Object id | Name | Kind | Category | HTTP API it matches |
|---|---|---|---|---|
| `show_camera` | Show camera | select | none | `POST /api/config` |
| `camera_` and the camera id | `Tour: ` and the camera name | switch, one per camera | none | `POST /api/camera/{id}/toggle` |

Commands act on the same state and callbacks as the HTTP routes. A command that needs the screen follows the 202 rule of the HTTP API: it is kept and runs when the screen opens.

## Pinned protocol version

Read on 13 December 2026:

| Item | Value | Where it was read |
|---|---|---|
| ESPHome release followed | 2026.11.3 (latest release, 10 December 2026) | GitHub releases |
| Server API version in `HelloResponse` | **1.19** | See below |
| CI client | `aioesphomeapi` 46.34.0 (latest release, 7 December 2026) | GitHub releases |

**Why 1.19.** On `dev` the hello says 1.20. The bump from 19 to 20 is one commit, `3de1503` ("Let clients fetch the crash recorded on the previous boot", 5 November 2026 02:04 UTC), whose diff changes `resp.api_version_minor = 19` to `20` in `api_connection.cpp`. The 2026.11 beta (`2026.11.0b1`) was cut on 4 November 2026 09:32 UTC, before that commit. The two `api_connection.cpp` commits between the cut and the bump (`6d3239b` store_yaml and `92723c9` voice_assistant) do not touch the version. So 2026.11.x reports 1.19.

Two more facts agree. The `api.proto` at the 2026.11.3 tag has no `crash_report` field (that commit added it) and no `store_yaml` field (`6d3239b` added it) in `DeviceCapabilitiesResponse`, which stops at field 6 (`sendspin`). So the tag predates both commits. What is still inferred is the number in the hello handler itself, which could not be read at the tag; it would be wrong only if `3de1503` was copied to the release branch, which the missing `crash_report` field rules out. CP9 checks it against a real Home Assistant.

Version 1.20 adds the crash report messages (ids 163 and 164), which this server does not have, so reporting it would claim something false. Home Assistant only disconnects on a different major version; a different minor version only logs a warning.

**Where the field numbers come from.** The base messages were read on `dev` (commit `103fa21b544a3d66eb04579c7f87e8328237e74a`), which is newer than the 2026.11.3 tag. The entity messages (CP3) and the service messages (CP4) were read from the file at the tag itself, downloaded and printed by message name on 13 December 2026. The Noise frame helper (CP6) was read at the tag too (see Encryption). Changes between the 2026.11 beta cut and `dev` that matter here:

- `HelloResponse.keepalive_interval` (field 5) was added on 25 November. This server does not send it, and the keepalive rule below is the one at the tag.
- The crash report messages and `DeviceCapabilitiesResponse.crash_report` arrived on 5 November (the 1.20 bump).
- Entity lists stop sending the unused `object_id` field (29 November). At the tag it is still sent, with a limit of 120 bytes, so this server sends it.
- Entity keys are hashed "from the raw name again" (29 November, `#23400`). Clients treat a key as an opaque number, and this server makes its own keys.
- One `execute_service` entry point for user-defined actions (30 November). The service messages at the tag are the ones in the Services section below; the CP4 code follows them, not the `dev` text.
- The platform of each wizard entity (12 November).

The fields this server uses are older than the cut.

## Framing

- Plaintext frame: `0x00`, varint payload size (the type is not part of it), varint message type, payload.
- Noise frame: indicator `0x01`, 16-bit big-endian size, then the payload. During the handshake the payload is a status byte and a Noise message; after it, the payload is the encrypted message (see Encryption).
- Noise: `Noise_NNpsk0_25519_ChaChaPoly_SHA256`, ChaCha20-Poly1305.

## Messages the server sends or reads

Ids are from `aioesphomeapi` v46.34.0 `MESSAGE_TYPE_TO_PROTO`. Those marked * were also seen in `api.proto`; the ones used in CP3 and CP4 were read from `api.proto` at the 2026.11.3 tag.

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
| 11* | ListEntitiesRequest | client to server | CP2, CP3 |
| 12* | ListEntitiesBinarySensorResponse | server to client | CP3 |
| 16* | ListEntitiesSensorResponse (not used) | server to client | not used |
| 17* | ListEntitiesSwitchResponse | server to client | CP3, CP5 |
| 18* | ListEntitiesTextSensorResponse | server to client | CP3 |
| 19* | ListEntitiesDoneResponse | server to client | CP2, CP3 |
| 20* | SubscribeStatesRequest | client to server | CP2, CP3 |
| 21* | BinarySensorStateResponse | server to client | CP3 |
| 26* | SwitchStateResponse | server to client | CP3, CP5 |
| 27* | TextSensorStateResponse | server to client | CP3 |
| 33* | SwitchCommandRequest | client to server | CP3, CP5 |
| 41* | ListEntitiesServicesResponse | server to client | CP4 |
| 42* | ExecuteServiceRequest | client to server | CP4 |
| 131* | ExecuteServiceResponse | server to client | not sent (see Services) |
| 49* | ListEntitiesNumberResponse | server to client | CP3 |
| 50* | NumberStateResponse | server to client | CP3 |
| 51* | NumberCommandRequest | client to server | CP3 |
| 52* | ListEntitiesSelectResponse | server to client | CP3, CP5 |
| 53* | SelectStateResponse | server to client | CP3, CP5 |
| 54* | SelectCommandRequest | client to server | CP3, CP5 |
| 61* | ListEntitiesButtonResponse | server to client | CP3 |
| 62* | ButtonCommandRequest | client to server | CP3 |
| 149* | DeviceCapabilitiesRequest | client to server | CP2 |
| 150* | DeviceCapabilitiesResponse | server to client | CP2 |

The sensor row (16) is listed only because the plan has no numeric sensor; it is not built.

Not used: ids 3 and 4 (reserved, password login), 124 and 125 (the messages that set a Noise key from the client; the key is only set in the app), 163 and 164 (crash report, API 1.20), and every other id in the table.

## Base messages (built in CP1)

CP1 has the codecs for the messages below. Field numbers and limits (in bytes) are from `api.proto` on `dev` (see above).

| Message | Fields |
|---|---|
| HelloRequest | 1 `client_info` string; 2 `api_version_major` uint32; 3 `api_version_minor` uint32; 4 `outgoing_connection_target` bool (read and ignored) |
| HelloResponse | 1 `api_version_major`; 2 `api_version_minor`; 3 `server_info` string, at most 32; 4 `name` string, at most 31; 5 `keepalive_interval` uint32 (newer than 2026.11.3; the codec has it, the server does not send it) |
| DisconnectRequest | 1 `reason` (0 unspecified, 1 provisioning closed) |
| DeviceInfoResponse, fields sent | 2 `name` (31); 3 `mac_address` (17); 4 `esphome_version` (32); 5 `compilation_time` (25); 6 `model` (127); 12 `manufacturer` (20); 13 `friendly_name` (120); 19 `api_encryption_supported` bool |
| DisconnectResponse, PingRequest, PingResponse, DeviceInfoRequest, ListEntitiesRequest, ListEntitiesDoneResponse, SubscribeStatesRequest, DeviceCapabilitiesRequest | no fields |
| DeviceCapabilitiesResponse | every field is optional and none is sent |

The codecs follow these rules: a zero number, a false flag and an empty string are not written (proto3); every string and byte field has a limit; text must be valid UTF-8; unknown fields are skipped; groups, a number over ten bytes, a 32-bit number that does not fit, and a field cut short are refused; a plaintext frame is limited to 64 KiB. `DeviceInfoResponse` refuses a MAC address that is not like `AA:BB:CC:DD:EE:FF`.

## Entity messages (built in CP3)

Read from `api.proto` at the 2026.11.3 tag. Every list message starts with `1 object_id` (string, at most 120), `2 key` (fixed32) and `3 name` (string, at most 120); field 4 is reserved. A `device_id` field exists in each message for sub-devices; this server never sends it and ignores it when it reads a command. Floats are fixed32. Numbers in the table are field numbers.

| Message | Fields after 1 to 3 |
|---|---|
| ListEntitiesBinarySensorResponse | 5 `device_class` (47); 6 `is_status_binary_sensor`; 7 `disabled_by_default`; 8 `icon` (63); 9 `entity_category` |
| ListEntitiesSwitchResponse | 5 `icon`; 6 `assumed_state`; 7 `disabled_by_default`; 8 `entity_category`; 9 `device_class` |
| ListEntitiesTextSensorResponse | 5 `icon`; 6 `disabled_by_default`; 7 `entity_category`; 8 `device_class` |
| ListEntitiesNumberResponse | 5 `icon`; 6 `min_value`; 7 `max_value`; 8 `step`; 9 `disabled_by_default`; 10 `entity_category`; 11 `unit_of_measurement` (63); 12 `mode` (0 auto, 1 box, 2 slider); 13 `device_class` |
| ListEntitiesSelectResponse | 5 `icon`; 6 `options` (repeated string); 7 `disabled_by_default`; 8 `entity_category` |
| ListEntitiesButtonResponse | 5 `icon`; 6 `disabled_by_default`; 7 `entity_category`; 8 `device_class` |
| BinarySensorStateResponse | 1 `key`; 2 `state`; 3 `missing_state` |
| SwitchStateResponse | 1 `key`; 2 `state`; 3 `device_id`; 4 `missing_state` |
| TextSensorStateResponse | 1 `key`; 2 `state` (string); 3 `missing_state` |
| NumberStateResponse | 1 `key`; 2 `state` (float); 3 `missing_state` |
| SelectStateResponse | 1 `key`; 2 `state` (string); 3 `missing_state` |
| SwitchCommandRequest | 1 `key`; 2 `state`; 3 `device_id` |
| NumberCommandRequest | 1 `key`; 2 `state` (float); 3 `device_id` |
| SelectCommandRequest | 1 `key`; 2 `state` (string); 3 `device_id` |
| ButtonCommandRequest | 1 `key`; 2 `device_id` |

The switch state has `missing_state` at 4, not 3: `device_id` comes before it.

The protocol sets no limit on the select and text state strings. This server writes and accepts at most 255 bytes, and closes a client that sends more in a command.

## How the entities work (built in CP3)

- **Keys.** An entity's key is the FNV-1 hash (32 bits) of its object id, so it is the same on every run and for every client. ESPHome documents FNV-1 for its own ids; a client treats a key as an opaque number, and a test checks that the 11 keys are different.
- **Listing.** Each `ListEntitiesRequest` builds the list again, so the select options (the cameras) are current. The client's list is remembered, and commands and states use it. A list that goes out of date while a client is subscribed is handled in CP5, below.
- **States.** After `SubscribeStatesRequest` the client gets the state of every entity that has one (10 of the 11; the button has none). After that it gets only the states that changed. The server checks every second (`Limits.pushIntervalMs`) and right after a command from that client, by comparing the encoded message with the last one sent. Polling was chosen instead of a hook in every place a setting can change, so a change made on the device or over HTTP reaches Home Assistant up to a second later.
- **Commands.** A command for a key that is not in the client's list is ignored, as is one the entity refuses. The tour interval accepts a finite number from 5 to 3600 and rounds it. A select accepts only a listed option. A command whose payload is not valid closes the connection.
- **Tour switch.** One switch replaces the Start tour and Stop tour buttons and the Tour active sensor. Its state is whether the tour is running. On starts the tour with the saved interval, unless a tour is already running, so a second command does not restart it. Off stops the tour only; the camera that is playing keeps playing (the Stop button stops both). The Start tour button restarted a running tour, and Home Assistant showed three unrelated controls.
- **No setting is stored by the entities themselves.** The backend stores them: burn-in, player and low-power use the same preferences as the HTTP routes. The tour interval is one value, saved in the app preferences as `esphome_tour_interval` (default 10 s), that the Tour interval entity, the page and the HTTP API share: `GET` and `POST /api/settings` (`tourInterval`), `GET /api/status`, and the default `duration` of `POST /api/tour/start`. The Tour switch uses it when it starts the tour.
- **Default stream.** The select offers `None` and the stream names of the saved cameras. `None` clears the default stream; a camera named `None` is not offered.
- **Categories.** The five settings (burn-in, low-power, player, tour interval, default stream) are config entities; Protocol and Screen open are diagnostic. Home Assistant shows these apart from the main controls.
- **One backend.** `HomeBackend` is what the entities read and do. `HomeControls` implements it inside the web server, on the same state and with the same screen callbacks as the routes (the 202 rule applies: a command the screen cannot take is kept, and the log says so). It repeats the few lines of each action instead of calling the route handlers, which take HTTP sessions and give HTTP responses; the repeated actions are stop, tour start and stop, burn-in, playing a camera, setting a camera's enabled flag, and the default stream. `LiveHomeBackend` finds the web server's controls each time, so the two servers restart separately; with no web server it reports defaults and ignores commands.

## Service messages (built in CP4)

Read from `api.proto` at the 2026.11.3 tag, printed by message name on 13 December 2026. The tag calls them "user-defined services"; the compile flag is `USE_API_USER_DEFINED_ACTIONS`.

| Message | Fields |
|---|---|
| ListEntitiesServicesResponse (41) | 1 `name`; 2 `key` (fixed32); 3 `args` (repeated ListEntitiesServicesArgument); 4 `supports_response`; 5 `description` |
| ListEntitiesServicesArgument | 1 `name`; 2 `type` (ServiceArgType); 3 `description`; 4 `example`; 5 `optional`; 6 `default_value` |
| ExecuteServiceRequest (42) | 1 `key` (fixed32); 2 `args` (repeated ExecuteServiceArgument); 3 `call_id`; 4 `return_response` |
| ExecuteServiceArgument | 1 `bool_`; 2 `legacy_int` (int32, replaced in API 1.3); 3 `float_`; 4 `string_`; 5 `int_` (sint32); 6 to 9 the four array types |
| ExecuteServiceResponse (131) | 1 `call_id`; 2 `success`; 3 `error_message`; 4 `response_data` |

ServiceArgType: 0 bool, 1 int, 2 float, 3 string, 4 to 7 the arrays. SupportsResponseType: 0 none, 1 optional, 2 only, 100 status. The proto says of `optional` that it is advisory and that `ExecuteServiceRequest` still requires every argument, and of `default_value` that it is always text (`true` or `false`, a number, or empty for none).

## Services (built in CP4)

- **Listing.** A `ListEntitiesRequest` is answered with the entities, then the two services (41), then done. The services are remembered in the client's session like the entities, and a call for a key that was not listed is ignored.
- **Keys.** A service key is the FNV-1 hash of its name, the same function as the entity keys. A test checks that the 11 entity keys are different from each other and that the 2 service keys are different from each other. A service and an entity could share a key, and none does now (the Start tour button, which shared one with the `start_tour` service, was replaced by the Tour switch). It would be harmless, because the protocol lists services apart from entities, the server looks a call up only in the client's service list and a command only in its entity list, and a key is unique only within its own kind (see the facts below). A test checks that no key is shared, so a new overlap is noticed.
- **Arguments.** A call carries one value per argument, in the order of the listing. Zero, false and empty text are not on the wire, so an argument whose value is zero is an empty element of the repeated field. The codec writes and reads that element (`ProtoWriter.element`); without it a call with `duration` 0 would lose its argument. A call with fewer values than arguments gets zero for the rest; a call with more is refused. At most 8 arguments, a text value at most 255 bytes, one argument message at most 1024 bytes: our limits, not ESPHome's. A payload that is not valid closes the connection, like a command.
- **Answers.** Both services have `supports_response` none, so a client never needs `ExecuteServiceResponse` and the server never sends it. `call_id` and `return_response` are read and ignored. A refused call gets no error back; it is logged by service name, never with the values.
- **`play_stream`** has `stream_name` (text) and `protocol` (text, optional, default `mse`). `HomeControls.playStream` plays it through the same screen callback as `POST /api/config`, with the go2rtc URL the app has saved, and the 202 rule applies. It is stricter than the route: the name must be one of the saved cameras, so a client cannot make the app open a stream the user did not add. It refuses when no go2rtc URL is saved. The protocol is checked with the same rule as the route.
- **`start_tour`** has `duration` (int, optional, default 0). 0 means the Tour interval setting; any other value must be from 5 to 3600, the range of the Tour interval entity. The HTTP route accepts 1 to 3600; the service uses the narrower range so that the entity and the service agree.
- **Not verified.** Whether Home Assistant uses the `optional` and `default_value` fields to make an argument optional in its UI is not known; if it does not, it asks for every value, and the server handles that.

## Camera entities (built in CP5)

No new message: the entities use the switch and select messages above. `SelectStateResponse.missing_state` (field 3) is used for the first time.

- **Only with a camera.** With no saved camera there are no camera entities, because a select with no options is of no use. The Home Assistant entities then do not exist until the first camera is saved.
- **Tour switch.** One switch for each saved camera. Its state is the camera's enabled flag, and a command sets it, under the same repository lock as `POST /api/camera/{id}/toggle` but to a value, not flipped. The tour uses the enabled cameras, so the switch is a camera's place in the tour. The name is `Tour: ` and the camera name (the stream name when the name is blank); a name over 120 bytes is cut at a character. The object id is `camera_` and the camera id, so the key does not change when the camera is renamed. A camera whose id would make the object id longer than 120 bytes, or whose id or stream name is empty, is left out; of two cameras with the same id only the first is listed.
- **Show camera.** One select. Its options are the stream names of the saved cameras (each once, like the Default stream select), and a choice plays that camera through `playStream` with the protocol saved for the camera. Choosing the camera that is already playing does nothing. Its state is the stream that is playing; when nothing is playing, or what is playing is not one of the options, the state is sent with `missing_state` set and no text, which a client shows as unknown. The names are stream names, not camera names, because two cameras can have the same name and each stream name is one option.
- **Entity list check.** The protocol has no message for a changed entity list; an ESP device that adds an entity restarts. So the server compares the list each subscribed client was given (a SHA-256 digest of every list message, entities and services) with the list the app would give now, every second and after a command or service call. If they differ (a camera was added, renamed or removed, a select has other options, a name changed) the client is closed and connects again, and lists the new one. A client that listed but has not subscribed is left alone, because it has not started to use the list. This also covers the Default stream select, whose options are the cameras.
- **Equal keys.** If two entities of the home and the cameras ever had the same key, the first is listed and the later one is dropped, so a client never sees two entities it cannot tell apart.
- **Not verified.** That Home Assistant connects again at once, and keeps the entities it already has, when the server closes the connection. Closing the connection is the only way the protocol lets this server say the list changed; it has not been tried with a real Home Assistant (CP9).

## Encryption (built in CP6)

Read on 13 December 2026 from the 2026.11.3 tag: `api_frame_helper_noise.h` and `.cpp` (the connection side), `noise_handshake.h` and `.cpp` (the handshake), `noise.h` (the constants and the wire format), and the limits in `api_frame_helper.h`. `noise.cpp` was not read, so the exact text of the reject for an error other than a bad MAC is not known (see below).

**What ESPHome does.**

- The first byte of a connection decides how it talks. A device built with encryption only reads Noise frames: a first byte other than `0x01` is a bad indicator, and the device sends a reject frame with the text "Bad indicator byte" and closes. (A device with plaintext also built in has a different path, which this server does not copy.)
- Handshake, in order: the client sends a hello frame (its contents are ignored, and may carry flags in the future); the server answers with a hello frame; the client sends the handshake message; the server answers with its own; both split into transport ciphers.
- Server hello payload: the byte `0x01` (the chosen protocol), the device name, a zero byte, the MAC address as text, a zero byte. The MAC is the output of `get_mac_address_into_buffer`, a buffer of 13 bytes, so 12 characters; this server sends 12 lower-case hex digits without colons, which is also the form the CI client's `expected_mac` takes. The client needs this hello to choose the key for the device.
- Prologue: the 12 bytes `NoiseAPIInit` (no zero byte), then for the client hello a 2-byte big-endian size and the hello's bytes. The server hello is not part of the prologue. For an empty client hello the prologue is `NoiseAPIInit` and two zero bytes (14 bytes).
- Pattern: `Noise_NNpsk0_25519_ChaChaPoly_SHA256`, responder side: read `psk, e`, write `e, ee`. This is what `noise_handshake.cpp` builds with noise-c (prefix standard, pattern NN, modifier PSK0, Curve25519, ChaChaPoly, SHA-256). The `noise-c` library follows Noise revision 34, which is what this server follows: for `psk` the first message starts with MixKeyAndHash of the key, and with a `psk` modifier an `e` token also does MixKey of the ephemeral public key. Both messages have an empty payload, so each is 32 bytes of key and a 16-byte tag (48 bytes); the server's reply buffer is 65 bytes with the status byte.
- Handshake frames: the payload is a status byte (`0x00` for ok) and the Noise message. A handshake frame is at most 128 bytes (`MAX_HANDSHAKE_SIZE`).
- Reject frame: status byte `0x01` and the reason as text, in an ordinary frame. The reasons in the file: "Bad indicator byte", "Bad handshake packet len", "Empty handshake message", "Bad handshake error byte", and, for a failed read of the handshake message, a reason chosen by `reject_reason_for`. The header says the MAC failure text is a wire contract that "clients match to report a wrong key", with size `sizeof("Handshake MAC failure")` (so the text is `Handshake MAC failure` after the status byte). This server sends those texts.
- Data frames: the payload is one encrypted message. Its plaintext is a 16-bit type, a 16-bit length (both big-endian) and the message payload; the length may be less than the rest of the plaintext, never more. A data frame is at most 32768 bytes on an ESP32 and 8192 on an ESP8266; this server uses 32768 for reading and writing.
- All-zero key: reserved. A device with that key (an unprovisioned one) accepts handshakes with it, for provisioning only. This server never accepts it: the key store replaces a stored all-zero key, and the responder refuses one.

**How this server follows it.**

- `EsphomeServer` reads the first byte. `0x00` is plaintext, served only when `Limits.allowPlaintext` is true (debug builds and tests); otherwise the server writes the "Bad indicator byte" reject and closes. `0x01` starts the handshake above. Any other byte closes the connection with no answer.
- A failure that ESPHome answers is answered with the same text: a client hello or handshake frame over 128 bytes ("Bad handshake packet len"), an empty handshake message ("Empty handshake message"), a status byte other than 0 ("Bad handshake error byte"), a frame with another indicator ("Bad indicator byte"), and a message that does not decrypt ("Handshake MAC failure"). For a handshake message that is too short, or a key agreement that gives the all-zero point, the text is "Bad handshake packet len" and "Handshake MAC failure", chosen by this server; ESPHome's text for those was not read.
- After a reject the server shuts down its side, reads what the client still sends for up to 200 ms, and closes, so that the reject is not lost to a reset (closing a socket with unread data makes TCP send a reset, which can discard data the client has not read yet).
- The server asks for the key (`noiseKey`) for each handshake and wipes its copy. A key changed by `EsphomeKeyStore.regenerate()` takes effect for the next connection; `EsphomeServer.disconnectClients()` closes the clients that are connected, so they must connect again with the new key. CP8 calls it when the user regenerates the key.
- The responder checks the order of its steps (read, write, split), wipes the pre-shared key after use and the ephemeral key after the split, refuses a key that is not 32 bytes or is all zeros, and refuses a key agreement that gives the all-zero point (a low-order point from the client).
- Each direction has its own key and a 64-bit counter, as the nonce (four zero bytes, then the counter little-endian). A frame that does not decrypt, replayed, reordered or altered, closes the connection.
- X25519 is the TweetNaCl routine in Kotlin with a masked swap, tested with the RFC 7748 vectors (both of section 5.2, the 1 and 1000 iterations, and the key agreement of section 6.1). Java gives no hard guarantee of constant time.
- The key is 32 random bytes from `SecureRandom`, base64 in the private preferences (`esphome_noise_key`). `keyBase64()` is what the key routes of CP8 return.

**Tests.**

- `X25519Test`: the RFC vectors.
- `NoiseHandshakeTest`: a known-answer vector made by an independent Python implementation of the same pattern (the `cryptography` package, fixed ephemeral keys). It shows that the two implementations agree; it does not show that ESPHome agrees, which only the real client does. Also: a wrong key, prologue or changed byte fails, a low-order point is refused, the steps must be in order, a transport frame cannot be replayed or reordered.
- `EsphomeServerNoiseTest`: over real sockets with a test initiator: hello contents, wrong key, plaintext refused or allowed, every reject text, a frame that does not decrypt, no key, `disconnectClients`, a key that changes, and the entity list over encryption.
- `EsphomeKeyStoreTest`: the key is made once, kept, replaced when it is not valid, and regenerated.
- The interop test (below) runs the real client.

**Not verified.**

- That the real client agrees with this handshake. The CI run of the interop test is the first check. If a handshake step differs from ESPHome's (the order of `psk` and `e`, the prologue, the nonce), it fails there and nowhere else.
- The names of the exceptions that `aioesphomeapi` raises for a wrong key and for a device that needs encryption. The interop script expects `InvalidEncryptionKeyAPIError` and `RequiresEncryptionAPIError` and reports the name it got.
- That `ChaCha20-Poly1305` with a `ChaCha20` key behaves the same in Android's Conscrypt as in the JDK. The unit tests run on the JDK; the emulator tests of the PR into `main` are the first run on Android.
- That Home Assistant treats the "Bad indicator byte" reject from a plaintext client as "this device needs encryption", and that its handshake matches the one tested.
- `api_encryption_supported` in `DeviceInfoResponse` is not set. Home Assistant may use it; CP9 checks.

## Server behaviour (built in CP2)

`EsphomeServer` is a plain JVM class. The service runs it under a second `ServerSupervisor` (the one that runs the web server), so a busy port is retried with the same backoff.

- A client must open with a hello. It is answered with the API version, the release string and the device name. Until then nothing else is answered.
- After the hello: device info, an empty capabilities answer, ping, the entity list, a state subscription, commands, service calls, and disconnect. An id the server does not know is ignored, as ESPHome does.
- A client is closed without a reason (except the rejects of the handshake) when it sends anything but a hello first, a second hello, a frame that is not valid or over the limit, a known message with a bad payload, a frame that does not decrypt, nothing for too long, or when its entity list is out of date (CP5). At most 4 clients are served; a fifth is closed at once.
- Time limits: 30 s for each read until the hello has arrived (this includes the Noise handshake), then 120 s of silence. Home Assistant's client pings every 20 s. The limits are per read, so a client that sends one byte at a time can hold a slot, which is accepted on a local network.
- The log holds events (a client was closed, and the kind of reason), never what a client sent and never a key.
- The device name is `stream-viewer-` and four hex digits. The MAC address is random, locally administered and not multicast. Both are made once and kept. The model is "Android app", the manufacturer "Stream Viewer", and `esphome_version` is the release followed.

## The CI client

`scripts/ci/esphome_client.py` runs `aioesphomeapi` 46.34.0 against the server. What it relies on, and where that was read:

- `APIClient(address, port, password=None, *, client_info, expected_name, expected_mac, noise_psk, ...)`: `client_base.py` at v46.34.0.
- `connect(login=True)`, `api_version`, `device_info()`, `list_entities_services()`: the README at v46.34.0. The script passes `login=True` only if the argument exists.
- `APIVersion` has `major` and `minor`; `DeviceInfo` has `name`, `mac_address`, `esphome_version`, `model`, `manufacturer`, `friendly_name`, `api_encryption_supported`: `model.py` at v46.34.0.
- `list_entities_services()` returns `tuple[list[EntityInfo], list[UserService]]`; `subscribe_states(on_state)` takes a callback; `switch_command(key, state, device_id=0)` and `button_command(key, device_id=0)` are plain functions: `client.py` on the main branch (commit `102a754`), not at the tag.
- `expected_mac` is lower case without separators: the docstring in `client_base.py`. The server hello of the Noise handshake carries the same form.
- The attributes `name` and `args` of a listed service, and `name` of each argument (CP4): not read in either place. They are the field names of the message, which the client model uses as attribute names; the script fails with the missing attribute named if that is wrong.
- `execute_service`: its signature was not read, so the script does not call a service. The service calls are tested over raw sockets (`EsphomeServerServicesTest`).
- The exception names for a wrong key and for a device that needs encryption (CP6): not read; see Encryption.

In its "home" mode the script lists the 13 entities and the 2 services, subscribes, waits for the 10 states, checks the values the client decodes (a float, selects, text sensors, binary sensors), sends a switch command and a button command, and waits for the new switch state. In its "cameras" mode (CP5) the backend also has two saved cameras: the script expects the Show camera select and the two Tour switches, 13 states, checks their values, and switches the second camera on. The interop test then checks the backend saw the commands.

The CP6 modes talk to a server that accepts encrypted clients only: "noise" (the key, device info, an empty list), "noise-cameras" (everything "cameras" does, over encryption), "wrongkey" (the client must say the key is wrong) and "plain-refused" (a client without a key must say the device needs encryption).

The script proves that the client and this server agree; it does not check them against Home Assistant. It does not check that a client is closed when the list changes: that is tested over raw sockets (`EsphomeServerCamerasTest`).

## Facts that shape the code

Read from `api_connection.cpp` at the 2026.11.3 tag (the file is cut off before the hello handler) and from `api.proto`:

- Keepalive at the tag: the ESPHome device sends a ping after the idle time (`KEEPALIVE_TIMEOUT_MS`) and drops a client that has not answered within 2.5 times that. The `dev` proto describes a configurable interval and 1.5 times; that is newer than the tag.
- Handshake: ESPHome drops a client that has not finished the hello within 60 s. The time starts at the connection, and a ping before the hello does not restart it. This server uses 30 s per read.
- Entity keys at the tag are `get_object_id_hash()` of the entity, the hash of its object id. Clients treat a key as an opaque number.
- A key is unique only within its platform and device.
- A client at API 1.15 or newer asks `DeviceCapabilitiesRequest` and reads the feature flags from the answer instead of from `DeviceInfoResponse`. The server answers with an empty `DeviceCapabilitiesResponse`, meaning no optional feature.
- If anything fails in the first two steps (hello and its answer), both sides close the connection at once and no disconnect message is sent.
- When a device has no encryption key and the client opens with a Noise hello, ESPHome switches the connection to Noise with a key of 32 zero bytes, so a key can be set without being sent in plaintext (`PROTOCOL_SWITCH_TO_NOISE` in `api_frame_helper.h`). We are always provisioned, so we never accept that key. `aioesphomeapi` has the same constant (`ZERO_NOISE_PSK`). Home Assistant also uses a deliberately wrong key to make a device send its hello; this server sends its hello before it reads the handshake message, as ESPHome does, so that works.

## Still to read

- `noise.cpp` at the tag: the reject text for an error that is not a bad MAC (see Encryption).
- CP9: the API version a real 2026.11.x device reports, checked against a real Home Assistant.

Each checkpoint records what it read in this note.

## Not tested yet

- `HomeControls` runs on Android types (`SharedPreferences`), and the unit tests have none. It is first exercised by the emulator tests in the pull request into `main`, and by Home Assistant in CP9. That includes `playStream`, `showCamera`, `setCameraEnabled` and the camera list, which has no unit test.
- The service wiring of the key (`StreamViewerService.startEsphomeServer`) has no unit test: it uses Android types. A release build that accepts encrypted clients only is first checked by hand or by the emulator tests.
- The state check every second has not been measured on a real device. The entity list check runs at the same pace and reads the saved cameras each time. The handshake does one X25519 with the Kotlin routine on the device; its time on a slow device has not been measured.
- No real client has called a service. The service calls are tested with this repository's own codec over raw sockets, so a wrong field number in both would pass. The field numbers were read from the file at the tag; Home Assistant in CP9 is the first real call.
- What Home Assistant does when the server closes the connection because the entity list changed (CP5), and what it does when the key is regenerated (CP8).

## Threat model

- The ESPHome port (6053, or the next free port up to 6072) is open to the local network. Anyone on it can open a connection, so the key is the only protection. A release build serves no plaintext client.
- A client that has not finished the handshake can do nothing, and times out. A wrong key gets a reject and is closed; there is no limit on tries, so the key must not be short (it is 32 random bytes).
- Every frame and field has a size limit. A wrong key, a bad handshake or an oversized frame closes the connection without a detailed reason beyond the reject texts above.
- The key is never logged, never put in a message, and returned only by the routes meant to show it (CP8), which need the access code. The server wipes its copy of the key after each handshake; the key store gives a new array each time.
- A low-order point from a client cannot make the shared secret zero without the handshake failing. The all-zero key is never accepted.
- The handshake is protected by the key only: a passive listener sees the ephemeral keys and cannot recover the traffic without it. A client that has the key can read and send everything, as in ESPHome.
- No camera source URL and no go2rtc credential crosses this API. The default stream select shows stream names only, and `play_stream` and the Show camera select take a saved camera's name and nothing else: they cannot add a stream or name a URL. The Tour switches can enable or disable a saved camera, as the HTTP API does, and cannot change anything else about it.
- The mDNS record names the device and carries no secret.

## Checkpoints

See #42: CP0 design and switch, CP1 protocol core, CP2 server and identity, CP3 entities and state, CP4 services, CP5 cameras, CP6 encryption, CP7 discovery, CP8 page and API, CP9 end to end and docs.

## Discovery (CP7)


### What is advertised

One service, `<device name>._esphomelib._tcp`, on the port the ESPHome server really uses (6053 unless it is in use), made by `EsphomeMdns` with Android's `NsdManager` once the ESPHome server is listening, and removed before it stops. The device name is the one in the hello (`stream-viewer-` and four hex digits).

| TXT key | Value | Why |
|---|---|---|
| `mac` | the MAC address, 12 lower-case hex digits, no colons | Home Assistant aborts discovery without it. Same text as the server hello. |
| `friendly_name` | `Stream Viewer` | Title in Home Assistant |
| `version` | `2026.11.3` | The ESPHome release the API follows |
| `network` | `wifi` | As ESPHome publishes it |
| `api_encryption` | `Noise_NNpsk0_25519_ChaChaPoly_SHA256` | Home Assistant treats a set value as "a key is required" |

Not sent: `platform`, `board` and `config_hash` (they describe an ESP firmware build), and `api_encryption_supported` and `api_provisioning` (the server always has a key and never accepts the all-zero provisioning key).

### Where this comes from

- The ESPHome TXT keys: `mdns_component.cpp` (`friendly_name`, `version`, `mac`, `config_hash`, `platform`, `board`, `network`).
- What Home Assistant reads: its ESPHome `config_flow.py`, `async_step_zeroconf`, on `dev`, read on 13 December 2026. It aborts without `mac`, takes the title from `friendly_name`, takes the device name from the SRV host name minus `.local.`, and sets "key required" from a set `api_encryption`.
- The `NsdManager` approach and the value of `api_encryption`: `EspHomeMdns` in GlassworksHQ/glassworks (MIT, see `THIRD_PARTY_NOTICES.md`).

### The host name

`NsdManager` cannot set the SRV target on Android 10, so it is Android's own host name, not `<name>.local`. Home Assistant takes the device name from that host name when it finds the device. Glassworks ships the same approach and says Home Assistant replaces the name with the one from the hello once it connects.

### Not verified

- That Home Assistant discovers this device, shows the right title, asks for the key and connects, with the host name above. The unit tests cover the record only. This needs a real network with Home Assistant (CP9). If discovery shows the wrong name or fails, the fallback is a small mDNS responder of our own that sets the host name.
- That `NsdManager.registerService` succeeds on the emulator images (API 29 and 34). The log line `mDNS: registered ...` shows it.
- A registration that fails is logged and not retried; the supervisor's check looks at the ESPHome server only. Restarting the ESPHome feature registers again.
- Multicast does not cross the emulator's NAT, so no CI job can see the record from outside.
## Page and routes (built in CP8)

Four routes under `/api/esphome/`. They need the access code like every route except health and login. `API.md` lists the fields and status codes.

- `GET /api/esphome/status`: whether the feature is on, the device name, the port and the number of connected clients. It never includes the key.
- `POST /api/esphome/settings`: turns the feature on or off. The service starts or stops the ESPHome server and the mDNS record at once, as it does for the stored setting.
- `GET /api/esphome/key`: returns the key. #42 did not list this route. It is there so that Show and Copy can fetch the key only when the user asks, and the status answer never has to carry it.
- `POST /api/esphome/regenerate-key`: calls `EsphomeKeyStore.regenerate()`, then `EsphomeServer.disconnectClients()`, so every connected client must connect again with the new key.

The key is not logged and is not put in an error message. The routes share one store lock with the rest of the backend, so a regenerate cannot overlap another change.

**The page.** A Home Assistant (ESPHome) box in `index.html` has the switch, the device name, the port, the client count, Show, Copy and Regenerate. The logic is in `esphome.js`.

- The key is fetched only when needed and held in memory. Hide, a hidden tab, `pagehide` and 60 seconds each clear it.
- Copy works without showing the key.
- Regenerate needs two presses within 3 seconds.
- Nothing goes into browser storage.

**Tests.** Kotlin tests cover the request, the admin object and the route table. `esphome.test.js` covers the controller (the switch, a status answer without a key, show and hide with the 60 second timer, copy without showing, two-press regenerate, secrets cleared on a hidden tab, sign-out, busy) and the page (the ids exist, no storage, the key field is hidden and empty). `ui.test.js` checks the order of the scripts.

**Not verified.**

- What Home Assistant shows after a regenerate, and how the user gives it the new key (CP9 checklist, section 6).
- The page on a real device. The JavaScript tests run in Node, and the routes are first exercised by the emulator tests of the PR into `main`.
- The key crosses the network over plain HTTP on port 9090, like the access code, and anyone who can read that traffic can read it. The page says so in the user guide (`docs/esphome.md`).
