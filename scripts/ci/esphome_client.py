#!/usr/bin/env python3
"""Runs the real aioesphomeapi client against the ESPHome server under test (CP2, CP3 and CP4 of #42).

Usage: esphome_client.py PORT EXPECTED_NAME EXPECTED_MAC [home]

Without "home" it connects over plaintext the way Home Assistant does (with the expected name and
MAC address checked), reads the API version, the device info and the entity list (which must be
empty: the server has no backend), and disconnects.

With "home" the server has a backend with a known state. The script also checks that the 13 entities
and the 2 services (play_stream and start_tour, with their argument names) are listed, subscribes to
the states and waits for the 10 that exist, checks the values the client decodes, sends a switch
command and a button command, and waits for the new switch state. The test that starts the script
checks that the backend received both commands. The script does not call a service: the service
calls are tested over raw sockets in EsphomeServerServicesTest, because the signature of
execute_service was not read at v46.34.0.

Exit code 0 means everything matched; any other result is a failure, with the reason on stderr.

The client version is pinned in .github/workflows/pr.yml and in docs/design/esphome.md. The calls
used here were read in aioesphomeapi v46.34.0 (README: APIClient(..., noise_psk=...),
connect(login=True), api_version, device_info(); model.py: APIVersion(major, minor) and the
DeviceInfo fields) and on its main branch (list_entities_services() returns a tuple of entities and
services; subscribe_states(on_state), switch_command(key, state) and button_command(key) are
plain functions, not coroutines). The attributes read on a service, name and args (each with a
name), were not read in either place: they are the field names of the message, which the client
model uses as attribute names. If they are wrong, this script fails and says which one.
"""

import asyncio
import inspect
import sys
import time

from aioesphomeapi import APIClient

# What ESPHome 2026.11.x reports: the move to 1.20 came after the 2026.11 beta (see the design note).
EXPECTED_API_VERSION = (1, 19)
EXPECTED_ESPHOME_VERSION = "2026.11.3"

EXPECTED_ENTITY_NAMES = sorted(
    [
        "Stop",
        "Stop tour",
        "Start tour",
        "Burn-in protection",
        "Low-power mode",
        "Player",
        "Tour interval",
        "Playing now",
        "Playing",
        "Tour active",
        "Screen open",
        "Protocol",
        "Default stream",
    ]
)
EXPECTED_SERVICES = {
    "play_stream": ["stream_name", "protocol"],
    "start_tour": ["duration"],
}
STATE_COUNT = 10  # the three buttons have no state


def check(condition: bool, message: str) -> None:
    if not condition:
        raise AssertionError(message)


async def wait_until(predicate, what: str, timeout: float = 10.0) -> None:
    deadline = time.monotonic() + timeout
    while not predicate():
        if time.monotonic() > deadline:
            raise AssertionError(f"timed out waiting for {what}")
        await asyncio.sleep(0.05)


def check_services(services) -> None:
    found = {}
    for service in services:
        check(hasattr(service, "name"), f"a listed service has no name attribute: {service!r}")
        check(hasattr(service, "args"), f"service {service.name!r} has no args attribute")
        names = []
        for arg in service.args:
            check(hasattr(arg, "name"), f"an argument of {service.name!r} has no name attribute: {arg!r}")
            names.append(arg.name)
        found[service.name] = names
    check(found == EXPECTED_SERVICES, f"services are {found!r}, expected {EXPECTED_SERVICES!r}")
    keys = {service.key for service in services}
    check(len(keys) == len(found), "two services share a key")


async def check_home(client: APIClient, entities) -> None:
    by_name = {entity.name: entity for entity in entities}
    check(
        sorted(by_name) == EXPECTED_ENTITY_NAMES,
        f"entity names are {sorted(by_name)!r}, expected {EXPECTED_ENTITY_NAMES!r}",
    )
    check(len({entity.key for entity in entities}) == len(entities), "two entities share a key")

    states = {}
    client.subscribe_states(lambda state: states.__setitem__(state.key, state))
    await wait_until(lambda: len(states) >= STATE_COUNT, f"{STATE_COUNT} states")
    check(len(states) == STATE_COUNT, f"expected {STATE_COUNT} states, got {len(states)}")

    def state_of(name: str):
        return states[by_name[name].key].state

    # The server was given: playing HALL, player media3, burn-in on, low power off, interval 10.
    check(state_of("Playing") is True, f"Playing is {state_of('Playing')!r}")
    check(state_of("Tour active") is False, f"Tour active is {state_of('Tour active')!r}")
    check(state_of("Playing now") == "HALL", f"Playing now is {state_of('Playing now')!r}")
    check(state_of("Player") == "media3", f"Player is {state_of('Player')!r}")
    check(state_of("Burn-in protection") is True, "Burn-in protection is not on")
    check(state_of("Low-power mode") is False, "Low-power mode is not off")
    check(state_of("Tour interval") == 10.0, f"Tour interval is {state_of('Tour interval')!r}")
    check(state_of("Default stream") == "None", f"Default stream is {state_of('Default stream')!r}")

    low_power = by_name["Low-power mode"]
    client.switch_command(low_power.key, True)
    await wait_until(
        lambda: states[low_power.key].state is True, "the Low-power mode switch to turn on"
    )
    client.button_command(by_name["Stop"].key)
    await asyncio.sleep(0.3)


async def run(port: int, name: str, mac: str, home: bool) -> None:
    client = APIClient(
        "127.0.0.1",
        port,
        None,
        client_info="esphome-interop-test",
        expected_name=name,
        expected_mac=mac.replace(":", "").lower(),
    )
    # The README at v46.34.0 calls connect(login=True). A later client may drop the argument.
    if "login" in inspect.signature(client.connect).parameters:
        await client.connect(login=True)
    else:
        await client.connect()
    try:
        check(client.is_connected, "the client is not connected after connect()")

        version = client.api_version
        check(version is not None, "the client has no API version")
        check(
            (version.major, version.minor) == EXPECTED_API_VERSION,
            f"API version is {version.major}.{version.minor}, expected {EXPECTED_API_VERSION}",
        )

        info = await client.device_info()
        check(info.name == name, f"device name is {info.name!r}, expected {name!r}")
        check(info.mac_address == mac, f"MAC address is {info.mac_address!r}, expected {mac!r}")
        check(
            info.esphome_version == EXPECTED_ESPHOME_VERSION,
            f"esphome_version is {info.esphome_version!r}",
        )
        check(info.model == "Android app", f"model is {info.model!r}")
        check(info.manufacturer == "Stream Viewer", f"manufacturer is {info.manufacturer!r}")

        entities, services = await client.list_entities_services()
        if home:
            check_services(list(services))
            await check_home(client, list(entities))
        else:
            check(list(services) == [], f"expected no services, got {services!r}")
            check(list(entities) == [], f"expected no entities, got {entities!r}")
    finally:
        await client.disconnect()

    check(not client.is_connected, "the client is still connected after disconnect()")
    print(f"OK: {name} {mac} API {version.major}.{version.minor}" + (" with entities" if home else ""))


def main() -> int:
    if len(sys.argv) not in (4, 5) or (len(sys.argv) == 5 and sys.argv[4] != "home"):
        print(__doc__, file=sys.stderr)
        return 2
    try:
        asyncio.run(run(int(sys.argv[1]), sys.argv[2], sys.argv[3], len(sys.argv) == 5))
    except Exception as error:  # noqa: BLE001 - any failure must fail the check
        print(f"FAILED: {type(error).__name__}: {error}", file=sys.stderr)
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())
