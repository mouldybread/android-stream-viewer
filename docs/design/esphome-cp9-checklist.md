# ESPHome integration: CP9 manual checklist

Tracking issue: #42. Run this on a real device with a real Home Assistant on the same network, using a release build (encrypted only) unless a line says otherwise. Write the result next to each line. A line that fails gets an issue, and the final PR waits.

Fill in before you start:

- App build and version:
- Device and Android version:
- Home Assistant version:
- Date:

## 1. Discovery

- [ ] Turn the switch on. The device appears under discovered devices within a minute.
- [ ] The title is `Stream Viewer`.
- [ ] Home Assistant shows that a key is required.
- [ ] The device name Home Assistant shows after it connects is `stream-viewer-` and four characters (the mDNS host name is Android's own, see the Discovery section of `docs/design/esphome.md`).
- [ ] If discovery fails or the name is wrong: write down what Home Assistant shows. The fallback is a small mDNS responder of our own, as a separate checkpoint before the final PR.

## 2. Adding and the protocol version

- [ ] Add the device with the key from the control page. It connects.
- [ ] In the Home Assistant log, the ESPHome API version of the device is 1.19 and there is no version warning.
- [ ] The device info shows the model `Android app`, the manufacturer `Stream Viewer` and ESPHome version `2026.11.3`.

## 3. Entities

For each entity: the state is right at connect, a change on the device or on the page reaches Home Assistant within about 2 seconds, and a command from Home Assistant works.

- [ ] Stop playback (stops the tour and playback, back to the idle screen)
- [ ] Tour switch: on starts the tour with the Tour interval, on again does not restart it, off stops the tour and the camera keeps playing
- [ ] Burn-in protection
- [ ] Low-power mode
- [ ] Player
- [ ] Tour interval
- [ ] Playing now
- [ ] Playing
- [ ] Screen open (open and close the screen)
- [ ] Protocol
- [ ] Default stream
- [ ] Show camera
- [ ] Tour switch of each camera
- [ ] With the screen closed, Show camera and the Tour switch (on) are kept and run when the screen opens

## 4. Services

- [ ] `play_stream` with a saved camera plays it.
- [ ] `play_stream` with a name that is not a saved camera does nothing.
- [ ] `start_tour` with no duration uses the Tour interval.
- [ ] `start_tour` with 5 and with 3600 works; with 4 or 3601 does nothing.
- [ ] Home Assistant shows `protocol` and `duration` as optional, or asks for them (write which).

## 5. A camera added while connected

- [ ] Add a camera over the HTTP API or the page. Home Assistant disconnects and connects again by itself.
- [ ] The new camera has its Tour switch and is in the Show camera options.
- [ ] The entities that existed before keep their names and history.
- [ ] Rename and remove a camera: same result.
- [ ] Add many cameras at once with a scan: one reconnect, not many.

## 6. The key

- [ ] A wrong key in Home Assistant is refused and Home Assistant says the key is wrong.
- [ ] Regenerate key (two presses) disconnects Home Assistant. Write down what Home Assistant shows and how you give it the new key.
- [ ] With the new key Home Assistant connects again.
- [ ] The old key no longer works.
- [ ] Show key hides after about a minute. Copy key copies without showing.

## 7. Restarts and the network

- [ ] Restart the app (force stop, open again): Home Assistant reconnects and the device keeps its name, MAC and key.
- [ ] Restart the device: the feature comes back on by itself and Home Assistant reconnects.
- [ ] Restart Home Assistant: it reconnects without help.
- [ ] Change the network (turn Wi-Fi off and on, or move the device to another access point): the device is found again and Home Assistant reconnects.
- [ ] Turn the switch off: the device goes away from discovery and port 6053 is closed (`nc -z <DEVICE_IP> 6053` fails, or the port shown in the box if it was not 6053).

## 8. Release build behaviour

- [ ] A plaintext client (a debug tool or an old ESPHome client without a key) is refused.
- [ ] The control page and `GET /api/logs` never show the key.

## Result

- [ ] Every line passed, or each failure has an issue and a decision.
- [ ] Ready for the final PR from `feature/esphome-integration` into `main`.
