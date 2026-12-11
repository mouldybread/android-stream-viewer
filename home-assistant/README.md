# Home Assistant Integration

Home Assistant integration for Android Stream Viewer with support for intent-based camera launching.

<p align="center">
  <img src="ha.png" alt="Home Assistant Integration Example" />
</p>

## Table of Contents
- [Setup](#setup)
- [Access Code](#access-code)
- [Intent-Based Camera Launch](#intent-based-camera-launch)
- [Features](#features)
- [Sensors](#sensors)
- [Scripts](#scripts)
- [Automations](#automations)
- [Dashboard Examples](#dashboard-examples)
- [Troubleshooting](#troubleshooting)

Every route, field and status code is listed in [API.md](../API.md).

## Setup

### Prerequisites
- Android Stream Viewer app installed and running
- go2rtc server configured
- Home Assistant with REST integration enabled
- The 6-digit access code of Stream Viewer (see [Access Code](#access-code))
- (Optional) Display Launcher app for intent-based launching

### Background service

Stream Viewer runs its web server in a background service with a notification, so the API answers when the Stream Viewer screen is closed and after the device restarts. A play or tour command needs the screen: when it is closed the command is kept and the reply is `202` with `queued: true`. It runs as soon as the screen is opened. The `displayAttached` attribute of the status sensor shows whether the screen is open. After a restart Android does not let the app open its own screen, so open Stream Viewer once (or launch it with an intent).

### Access Code

Every request to Stream Viewer needs its 6-digit access code in the `X-Access-Code` header. The code opens on the TV the first time the app starts. Later, hold the select button on the remote for about a second to show it again. **New code** on that screen replaces it, and then you must update the secret below.

Put the code in `secrets.yaml` so it is not written into every example:

```yaml
stream_viewer_access_code: "123456"
# Only if you use intent launching through Display Launcher (it has its own code)
display_launcher_access_code: "654321"
```

Use the device's **IP address** in every URL below, not a hostname. Requests with another `Host` header are refused.

> A wrong code counts as a failed attempt. Five wrong codes lock that address for a minute, and Home Assistant polls often, so a mistyped secret locks it out quickly. If the sensors turn `unavailable` after you change the code, check the secret first.

### 1. Add REST Commands (configuration.yaml)

Replace `<DEVICE_IP>` with your Android device's IP address and `<GO2RTC_IP>` with your go2rtc server IP.

```yaml
rest_command:
# Play specific camera via API
  stream_viewer_play:
    url: "http://<DEVICE_IP>:9090/api/config"
    method: POST
    content_type: "application/json"
    headers:
      X-Access-Code: !secret stream_viewer_access_code
    payload: >
      {"go2rtcUrl": "http://<GO2RTC_IP>:1984", "streamName": "{{ camera }}", "protocol": "{{ protocol | default('mse') }}"}
# Launch app with intent (requires display launcher app, which has its own access code)
# The device address comes from the device_ip field, so each call can target another device
  launch_app_with_intent:
    url: "http://{{ device_ip }}:9091/api/launch-intent"
    method: POST
    content_type: "application/json"
    headers:
      X-Access-Code: !secret display_launcher_access_code
    payload: '{"packageName": "{{ package_name }}", "action": "{{ action }}", "data": "{{ data }}", "extra_string": "{{ extra_string | default("") }}"}'
    timeout: 10
# Play default camera
  stream_viewer_play_default:
    url: "http://<DEVICE_IP>:9090/api/config"
    method: POST
    content_type: "application/json"
    headers:
      X-Access-Code: !secret stream_viewer_access_code
    payload: >
      {"go2rtcUrl": "http://<GO2RTC_IP>:1984", "streamName": "{{ state_attr('sensor.stream_viewer_status', 'defaultStream') }}", "protocol": "mse"}
# Stop the stream: ends a tour and playback, and the TV returns to the idle screen
  stream_viewer_stop:
    url: "http://<DEVICE_IP>:9090/api/stop"
    method: POST
    headers:
      X-Access-Code: !secret stream_viewer_access_code
# Start tour
  stream_viewer_tour_start:
    url: "http://<DEVICE_IP>:9090/api/tour/start"
    method: POST
    content_type: "application/json"
    headers:
      X-Access-Code: !secret stream_viewer_access_code
    payload: >
      {"duration": {{ duration | default(10) }}}
# Stop tour (the camera that is playing keeps playing)
  stream_viewer_tour_stop:
    url: "http://<DEVICE_IP>:9090/api/tour/stop"
    method: POST
    headers:
      X-Access-Code: !secret stream_viewer_access_code
# Toggle camera enabled/disabled
  stream_viewer_toggle_camera:
    url: "http://<DEVICE_IP>:9090/api/camera/{{ camera_id }}/toggle"
    method: POST
    headers:
      X-Access-Code: !secret stream_viewer_access_code
# Set default camera
  stream_viewer_set_default:
    url: "http://<DEVICE_IP>:9090/api/default"
    method: POST
    content_type: "application/json"
    headers:
      X-Access-Code: !secret stream_viewer_access_code
    payload: >
      {"streamName": "{{ camera }}"}
# Toggle burn-in protection
  stream_viewer_burn_in_toggle:
    url: "http://<DEVICE_IP>:9090/api/burn-in/toggle"
    method: POST
    content_type: "application/json"
    headers:
      X-Access-Code: !secret stream_viewer_access_code
    payload: >
      {"enabled": {{ enabled | lower }}}
```

`go2rtcUrl` must be the go2rtc server saved in Stream Viewer, or another private network address. Addresses on the internet are refused.

### 2. Add REST Sensors (rest.yaml)

Replace `<DEVICE_IP>` with your Android device's IP address. Each sensor sends the access code in the `headers` block.

#### Camera names (dynamic list)
```yaml
  - resource: http://<DEVICE_IP>:9090/api/camera-names
    headers:
      X-Access-Code: !secret stream_viewer_access_code
    scan_interval: 60
    sensor:
      name: "Stream Viewer Camera Names"
      unique_id: stream_viewer_camera_names
      value_template: "{{ value }}"
```
A comma inside a camera name is shown as a space, because the list is separated by commas.
#### Full camera data (JSON with IDs, protocols, order, etc.)
```yaml
  - resource: http://<DEVICE_IP>:9090/api/cameras
    headers:
      X-Access-Code: !secret stream_viewer_access_code
    scan_interval: 120
    sensor:
      name: "Stream Viewer Camera List"
      unique_id: stream_viewer_camera_list
      value_template: "{{ value_json | length }}"
      json_attributes_path: "$"
```
#### Current playback status
```yaml
  - resource: http://<DEVICE_IP>:9090/api/status
    headers:
      X-Access-Code: !secret stream_viewer_access_code
    scan_interval: 10
    sensor:
      name: "Stream Viewer Status"
      unique_id: stream_viewer_status
      value_template: >
        {{ 'Playing' if value_json.playing else 'Idle' }}
      json_attributes:
        - playing
        - streamName
        - protocol
        - tourActive
        - go2rtcUrl
        - defaultStream
        - displayAttached
```
`displayAttached` is `false` while the Stream Viewer screen is closed. Nothing plays then, and a play command is kept until the screen opens.
#### Tour status
```yaml
  - resource: http://<DEVICE_IP>:9090/api/tour/status
    headers:
      X-Access-Code: !secret stream_viewer_access_code
    scan_interval: 30
    sensor:
      name: "Stream Viewer Tour Status"
      unique_id: stream_viewer_tour_status
      value_template: >
        {{ 'Active' if value_json.active else 'Stopped' }}
      json_attributes:
        - active
        - cameraCount
        - currentStream
```
#### Burn-in protection status
```yaml
  - resource: http://<DEVICE_IP>:9090/api/burn-in/status
    headers:
      X-Access-Code: !secret stream_viewer_access_code
    scan_interval: 300
    sensor:
      name: "Stream Viewer Burn-In Protection"
      unique_id: stream_viewer_burn_in
      value_template: >
        {{ 'Enabled' if value_json.enabled else 'Disabled' }}
      json_attributes:
        - enabled
        - interval
        - duration
        - intervalMinutes
        - durationSeconds
```
`interval` is in minutes and `duration` in seconds. `intervalMinutes` and `durationSeconds` carry the same numbers with the unit in the name.
#### Server logs (optional - for debugging)
```yaml
  - resource: http://<DEVICE_IP>:9090/api/logs
    headers:
      X-Access-Code: !secret stream_viewer_access_code
    scan_interval: 60
    sensor:
      name: "Stream Viewer Logs"
      unique_id: stream_viewer_logs
      value_template: '{{ value.split("\n") | length }} lines'
```

### 3. Add Input Select (input_select.yaml)
```yaml
stream_viewer_camera:
  name: Camera Viewer
  options:
    - "Loading..."
  initial: "Loading..."
  icon: mdi:cctv
```

### 4. Add Scripts (scripts.yaml)
```yaml
# Play specific camera by name (via API)
stream_viewer_play_camera:
  alias: "Stream Viewer: Play Camera"
  description: "Play a specific camera stream via API"
  fields:
    camera_name:
      description: "Camera name to play"
      example: "FRONTDOOR"
    protocol:
      description: "Protocol (mse, webrtc, auto)"
      example: "mse"
      default: "mse"
  sequence:
    - service: rest_command.stream_viewer_play
      data:
        camera: "{{ camera_name }}"
        protocol: "{{ protocol }}"
# Play specific camera via intent (requires display launcher)
stream_viewer_play_camera_intent:
  alias: "Stream Viewer: Play Camera (Intent)"
  description: "Play a specific camera stream via Android intent"
  fields:
    device_ip:
      description: "Device IP address"
      example: "192.168.1.100"
    camera_name:
      description: "Camera name to play"
      example: "FRONTDOOR"
  sequence:
    - service: rest_command.launch_app_with_intent
      data:
        device_ip: "{{ device_ip }}"
        package_name: "com.tpn.streamviewer"
        action: "android.intent.action.MAIN"
        data: ""
        extra_string: "camera_name:{{ camera_name }}"
# Play selected camera from dropdown
stream_viewer_play_selected:
  alias: "Stream Viewer: Play Selected Camera"
  sequence:
    - service: script.stream_viewer_play_camera
      data:
        camera_name: "{{ states('input_select.stream_viewer_camera') }}"
# Play default camera
stream_viewer_play_default:
  alias: "Stream Viewer: Play Default Camera"
  sequence:
    - service: rest_command.stream_viewer_play_default
# Stop current stream (also ends a running tour)
stream_viewer_stop:
  alias: "Stream Viewer: Stop Stream"
  sequence:
    - service: rest_command.stream_viewer_stop
# Start camera tour
stream_viewer_start_tour:
  alias: "Stream Viewer: Start Tour"
  fields:
    duration:
      description: "Duration per camera in seconds"
      example: 10
      default: 10
  sequence:
    - service: rest_command.stream_viewer_tour_start
      data:
        duration: "{{ duration }}"
# Stop camera tour (the camera that is playing keeps playing)
stream_viewer_stop_tour:
  alias: "Stream Viewer: Stop Tour"
  sequence:
    - service: rest_command.stream_viewer_tour_stop
# Toggle specific camera on/off
stream_viewer_toggle_camera:
  alias: "Stream Viewer: Toggle Camera"
  fields:
    camera_id:
      description: "Camera ID to toggle"
      example: "1760549119136lrymuktx6"
  sequence:
    - service: rest_command.stream_viewer_toggle_camera
      data:
        camera_id: "{{ camera_id }}"
# Toggle burn-in protection
stream_viewer_toggle_burn_in:
  alias: "Stream Viewer: Toggle Burn-In Protection"
  fields:
    enabled:
      description: "Enable or disable"
      example: true
  sequence:
    - service: rest_command.stream_viewer_burn_in_toggle
      data:
        enabled: "{{ enabled }}"
# Set default camera
stream_viewer_set_default:
  alias: "Stream Viewer: Set Default Camera"
  fields:
    camera_name:
      description: "Camera name to set as default"
      example: "FRONTDOOR"
  sequence:
    - service: rest_command.stream_viewer_set_default
      data:
        camera: "{{ camera_name }}"
```

### 5. Add Automations (automations.yaml)
```yaml
# Auto-populate camera dropdown from API
- alias: "Stream Viewer: Populate Camera Dropdown"
  description: "Automatically populate camera list from device API"
  triggers:
    - platform: homeassistant
      event: start
    - platform: state
      entity_id: sensor.stream_viewer_camera_names
  conditions: []
  actions:
    - service: input_select.set_options
      target:
        entity_id: input_select.stream_viewer_camera
      data:
        options: >
          {% set names = states('sensor.stream_viewer_camera_names') %}
          {% if names not in ['unknown', 'unavailable', '', 'None'] %}
            {{ names.split(',') }}
          {% else %}
            ['Loading...']
          {% endif %}
      mode: single
# Example: Auto-play camera on doorbell press (API method)
- alias: "Stream Viewer: Show Front Door on Doorbell"
  description: "Show front door camera when doorbell is pressed"
  triggers:
    - platform: state
      entity_id: binary_sensor.front_door_button
      to: "on"
  actions:
    - service: script.stream_viewer_play_camera
      data:
        camera_name: "FRONTDOOR"
      mode: single
# Example: Auto-play camera on doorbell press (Intent method)
- alias: "Stream Viewer: Show Front Door on Doorbell (Intent)"
  description: "Show front door camera when doorbell is pressed using intent"
  triggers:
    - platform: state
      entity_id: binary_sensor.front_door_button
      to: "on"
  actions:
    - service: script.stream_viewer_play_camera_intent
      data:
        device_ip: "192.168.1.100"
        camera_name: "FRONTDOOR"
      mode: single
# Example: Return to default after 2 minutes
- alias: "Stream Viewer: Return to Default"
  description: "Return to default camera after doorbell event"
  triggers:
    - platform: state
      entity_id: sensor.stream_viewer_status
      to: "Playing"
      for:
        minutes: 2
  conditions:
    - condition: template
      value_template: >
        {{ state_attr('sensor.stream_viewer_status', 'streamName') != state_attr('sensor.stream_viewer_status', 'defaultStream') }}
  actions:
    - service: script.stream_viewer_play_default
      mode: single
```

## Intent-Based Camera Launch

Intent-based launching allows you to directly open the Stream Viewer app with a specific camera already loaded. This is more reliable than the API method for some use cases and works even if the app is not already running.

### Requirements
- Display Launcher app installed on the same device
- Display Launcher configured and running on port 9091
- Display Launcher's own access code in `secrets.yaml` (`display_launcher_access_code`)

### How It Works
1. Home Assistant sends an intent request to the Display Launcher app
2. Display Launcher launches Stream Viewer with the specified camera name as an intent extra
3. Stream Viewer receives the intent and automatically loads the requested camera

The intent can only pick a camera that is already saved in Stream Viewer. It does not need Stream Viewer's access code. The camera name is matched against the camera name and the stream name, ignoring case. A camera named `1` or `true` works as well, even though Display Launcher sends those values as a number or a boolean.

### Advantages Over API Method
- Works even if the Stream Viewer screen is closed or the app was never opened since the device restarted: the launch opens the screen
- More reliable for automation sequences
- Brings app to foreground automatically
- Needs only the Display Launcher access code, not the Stream Viewer one

### Example: Camera Rotation Automation
```yaml
# This automation rotates through multiple cameras on three different devices
- alias: "Display Control: Camera Rotation"
  description: "Rotate cameras across three displays"
  triggers:
    - platform: state
      entity_id: input_boolean.display_rotation_toggle
      from: "off"
      to: "on"
  actions:
    - repeat:
        sequence:
          # Show CAMERA1 on Device 1, CAMERA2 on Device 2, CAMERA3 on Device 3
          - parallel:
              - service: rest_command.launch_app_with_intent
                data:
                  device_ip: "192.168.1.101"
                  package_name: "com.tpn.streamviewer"
                  action: "android.intent.action.MAIN"
                  data: ""
                  extra_string: "camera_name:CAMERA1"
              - service: rest_command.launch_app_with_intent
                data:
                  device_ip: "192.168.1.102"
                  package_name: "com.tpn.streamviewer"
                  action: "android.intent.action.MAIN"
                  data: ""
                  extra_string: "camera_name:CAMERA2"
              - service: rest_command.launch_app_with_intent
                data:
                  device_ip: "192.168.1.103"
                  package_name: "com.tpn.streamviewer"
                  action: "android.intent.action.MAIN"
                  data: ""
                  extra_string: "camera_name:CAMERA3"
          - delay:
              minutes: 5
          # Rotate: Show CAMERA2 on Device 1, CAMERA3 on Device 2, CAMERA1 on Device 3
          - parallel:
              - service: rest_command.launch_app_with_intent
                data:
                  device_ip: "192.168.1.101"
                  package_name: "com.tpn.streamviewer"
                  action: "android.intent.action.MAIN"
                  data: ""
                  extra_string: "camera_name:CAMERA2"
              - service: rest_command.launch_app_with_intent
                data:
                  device_ip: "192.168.1.102"
                  package_name: "com.tpn.streamviewer"
                  action: "android.intent.action.MAIN"
                  data: ""
                  extra_string: "camera_name:CAMERA3"
              - service: rest_command.launch_app_with_intent
                data:
                  device_ip: "192.168.1.103"
                  package_name: "com.tpn.streamviewer"
                  action: "android.intent.action.MAIN"
                  data: ""
                  extra_string: "camera_name:CAMERA1"
          - delay:
              minutes: 5
        while:
          - condition: state
            entity_id: input_boolean.display_rotation_toggle
            state: "on"
```

## Dashboard Examples

### Basic Control Card
```yaml
type: vertical-stack
cards:
  - type: entities
    title: Camera Viewer Control
    entities:
      - entity: input_select.stream_viewer_camera
      - entity: sensor.stream_viewer_status
      - entity: sensor.stream_viewer_tour_status
      - entity: sensor.stream_viewer_burn_in_protection
  - type: horizontal-stack
    cards:
      - type: button
        name: Play Selected
        icon: mdi:play
        tap_action:
          action: call-service
          service: script.stream_viewer_play_selected
      - type: button
        name: Stop
        icon: mdi:stop
        tap_action:
          action: call-service
          service: script.stream_viewer_stop
```

### Advanced Control Panel
```yaml
type: vertical-stack
cards:
  - type: entities
    title: Stream Viewer
    entities:
      - entity: input_select.stream_viewer_camera
        name: Select Camera
      - entity: sensor.stream_viewer_status
        name: Current Status
        secondary_info: last-changed
      - type: attribute
        entity: sensor.stream_viewer_status
        attribute: streamName
        name: Playing Camera
      - entity: sensor.stream_viewer_tour_status
        name: Tour Mode
      - entity: sensor.stream_viewer_burn_in_protection
        name: Burn-In Protection
  - type: horizontal-stack
    cards:
      - type: button
        name: Play
        icon: mdi:play
        tap_action:
          action: call-service
          service: script.stream_viewer_play_selected
      - type: button
        name: Stop
        icon: mdi:stop
        tap_action:
          action: call-service
          service: script.stream_viewer_stop
      - type: button
        name: Default
        icon: mdi:home
        tap_action:
          action: call-service
          service: script.stream_viewer_play_default
  - type: horizontal-stack
    cards:
      - type: button
        name: Start Tour
        icon: mdi:camera-switch
        tap_action:
          action: call-service
          service: script.stream_viewer_start_tour
          data:
            duration: 10
      - type: button
        name: Stop Tour
        icon: mdi:stop-circle
        tap_action:
          action: call-service
          service: script.stream_viewer_stop_tour
```

### Quick Camera Buttons (Intent Method)
```yaml
type: horizontal-stack
cards:
  - type: button
    name: Front Door
    icon: mdi:door
    tap_action:
      action: call-service
      service: script.stream_viewer_play_camera_intent
      data:
        device_ip: "192.168.1.100"
        camera_name: "FRONTDOOR"
  - type: button
    name: Driveway
    icon: mdi:car
    tap_action:
      action: call-service
      service: script.stream_viewer_play_camera_intent
      data:
        device_ip: "192.168.1.100"
        camera_name: "DRIVEWAY"
  - type: button
    name: Backyard
    icon: mdi:tree
    tap_action:
      action: call-service
      service: script.stream_viewer_play_camera_intent
      data:
        device_ip: "192.168.1.100"
        camera_name: "BACKYARD"
```

## Features

### Implemented
- Dynamic camera list synchronization from device
- Real-time playback status monitoring
- Camera tour control with configurable duration
- Camera selection via dropdown or direct name
- Burn-in protection toggle
- Default camera configuration
- Remote camera enable/disable
- Server log access for debugging
- **Intent-based camera launching** (requires Display Launcher app)
- Persistent go2rtc server URL configuration
- Access code on every API call, shown and replaced on the TV
- Stop command that ends a tour and playback and returns the TV to the idle screen
- Web server in a background service that starts after a restart; play and tour commands wait for the screen when it is closed

### Use Cases
- Display front door camera on doorbell press
- Cycle through cameras on a schedule
- Quick access to specific cameras
- Return to default view after events
- Disable unused cameras
- Monitor currently displayed stream
- Rotate cameras across multiple display devices
- Launch specific cameras from automation without API calls

## Troubleshooting

### Everything returns 401 or the sensors are unavailable
1. Check `stream_viewer_access_code` in `secrets.yaml` against the code on the TV (hold select on the remote).
2. If you pressed **New code** on the TV, update the secret and reload the YAML configuration.
3. Test from a computer: `curl.exe -H "X-Access-Code: 123456" http://<DEVICE_IP>:9090/api/health` and `curl.exe -H "X-Access-Code: 123456" http://<DEVICE_IP>:9090/api/status`

### 429 Too Many Requests
Too many wrong codes were sent. The reply has a `Retry-After` header with the wait in seconds. Fix the secret, then wait. Restarting the app clears the lockout.

### 403 Forbidden
Use the device's IP address in the URL. Hostnames, reverse proxies and DNS names that point at the device are refused.

### 400, 404 or 405
The reply body is `{"success": false, "message": "..."}` and the message names the problem: a missing or wrong-typed field, a go2rtc address that is refused, an unknown camera id (404), or a path used with the wrong method (405, with an `Allow` header). Home Assistant logs a failed REST command with this status; `curl.exe -i` shows the body. See [API.md](../API.md).

### A play or tour command answers 202 and nothing shows
The Stream Viewer screen is closed, so the command was kept (`queued: true`). It runs when the screen opens. Open Stream Viewer on the device, or launch it with an intent. After a restart Android does not let the app open its own screen. The `displayAttached` attribute of `sensor.stream_viewer_status` tells you whether the screen is open.

### The API does not answer after a restart
1. Pull down the notifications on the device: Stream Viewer shows its address there while the server runs. On Android 13 and later the app asks once to show notifications; the server runs without them.
2. If the notification says port 9090 is not available, another app uses it. Stream Viewer keeps trying and never moves to another port.
3. Open Stream Viewer once on the device.

### Camera list not populating
1. Check sensor state: `sensor.stream_viewer_camera_names`
2. Verify endpoint: `curl.exe -H "X-Access-Code: <CODE>" http://<DEVICE_IP>:9090/api/camera-names`
3. Confirm automation is enabled
4. Verify sensor entity ID matches automation

### Cameras not playing (API method)
1. Confirm go2rtc server is running
2. Verify IP addresses in REST commands
3. Ensure camera stream names match exactly
4. The go2rtc address must be the one saved in Stream Viewer or a private network address, otherwise the command is refused with 400
5. View logs: `sensor.stream_viewer_logs`

### Intent launching not working
1. Confirm Display Launcher app is installed and running
2. Verify Display Launcher is on port 9091 and that `display_launcher_access_code` is correct
3. Check the camera name matches a saved camera name or stream name (case does not matter)
4. Ensure go2rtc server URL is configured in Stream Viewer web UI
5. Test with ADB: `adb shell am start -n com.tpn.streamviewer/.MainActivity --es camera_name "CAMERA_NAME"`

### "No server configured" error with intents
1. Open Stream Viewer web interface and sign in with the access code
2. Configure go2rtc server URL
3. Click "Discover Cameras" to save configuration
4. The URL is now persisted and will work with intents

### Tour not working
1. Ensure at least one camera is enabled
2. Check tour status: `sensor.stream_viewer_tour_status`
3. Verify tour duration is reasonable (>5 seconds)

### Stop does not stop the tour, or the stream keeps playing
`stream_viewer_stop` calls `/api/stop`, which ends both. `stream_viewer_tour_stop` calls `/api/tour/stop`, which ends the tour only and leaves the current camera playing. If your configuration still has `/api/tour/stop` under `stream_viewer_stop`, change the URL to `/api/stop`.

### Connection errors
1. Confirm Android device is on same network
2. Check firewall rules allow port 9090 (Stream Viewer) and 9091 (Display Launcher)
3. Verify apps are running on Android device
4. Open `http://<DEVICE_IP>:9090` in a browser. You should see the sign-in page.

## Display Launcher Setup

For intent-based launching, you need the Display Launcher companion app:

1. Install Display Launcher APK on the same device
2. Verify it's running (check `http://<DEVICE_IP>:9091`)
3. Note its access code for `display_launcher_access_code`

Display Launcher acts as an intent router, allowing Home Assistant to launch any Android app with custom intent extras.
