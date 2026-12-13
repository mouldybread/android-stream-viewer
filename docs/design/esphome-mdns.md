# ESPHome integration: mDNS (CP7)

Part of the design note `docs/design/esphome.md` (#42). It is a separate file because it was written on its own branch; fold it into the main note when the integration branch is merged (CP9).

## What is advertised

One service, `<device name>._esphomelib._tcp`, on the ESPHome port (6053), made by `EsphomeMdns` with Android's `NsdManager` once the ESPHome server is listening, and removed before it stops. The device name is the one in the hello (`stream-viewer-` and four hex digits).

| TXT key | Value | Why |
|---|---|---|
| `mac` | the MAC address, 12 lower-case hex digits, no colons | Home Assistant aborts discovery without it. Same text as the server hello. |
| `friendly_name` | `Stream Viewer` | Title in Home Assistant |
| `version` | `2026.11.3` | The ESPHome release the API follows |
| `network` | `wifi` | As ESPHome publishes it |
| `api_encryption` | `Noise_NNpsk0_25519_ChaChaPoly_SHA256` | Home Assistant treats a set value as "a key is required" |

Not sent: `platform`, `board` and `config_hash` (they describe an ESP firmware build), and `api_encryption_supported` and `api_provisioning` (the server always has a key and never accepts the all-zero provisioning key).

## Where this comes from

- The ESPHome TXT keys: `mdns_component.cpp` (`friendly_name`, `version`, `mac`, `config_hash`, `platform`, `board`, `network`).
- What Home Assistant reads: its ESPHome `config_flow.py`, `async_step_zeroconf`, on `dev`, read on 13 December 2026. It aborts without `mac`, takes the title from `friendly_name`, takes the device name from the SRV host name minus `.local.`, and sets "key required" from a set `api_encryption`.
- The `NsdManager` approach and the value of `api_encryption`: `EspHomeMdns` in GlassworksHQ/glassworks (MIT, see `THIRD_PARTY_NOTICES.md`).

## The host name

`NsdManager` cannot set the SRV target on Android 10, so it is Android's own host name, not `<name>.local`. Home Assistant takes the device name from that host name when it finds the device. Glassworks ships the same approach and says Home Assistant replaces the name with the one from the hello once it connects.

## Not verified

- That Home Assistant discovers this device, shows the right title, asks for the key and connects, with the host name above. The unit tests cover the record only. This needs a real network with Home Assistant (CP9). If discovery shows the wrong name or fails, the fallback is a small mDNS responder of our own that sets the host name.
- That `NsdManager.registerService` succeeds on the emulator images (API 29 and 34). The log line `mDNS: registered ...` shows it.
- A registration that fails is logged and not retried; the supervisor's check looks at the ESPHome server only. Restarting the ESPHome feature registers again.
- Multicast does not cross the emulator's NAT, so no CI job can see the record from outside.
