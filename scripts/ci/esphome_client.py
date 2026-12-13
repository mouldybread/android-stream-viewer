#!/usr/bin/env python3
"""Runs the real aioesphomeapi client against the ESPHome server under test (CP2 of #42).

Usage: esphome_client.py PORT EXPECTED_NAME EXPECTED_MAC

It connects over plaintext the way Home Assistant does (with the expected name and MAC address
checked), reads the API version, the device info and the entity list, and disconnects. Exit code 0
means everything matched; any other result is a failure, with the reason on stderr.

The client version is pinned in .github/workflows/pr.yml and in docs/design/esphome.md. The calls
used here were read in aioesphomeapi v46.34.0 (README: APIClient(..., noise_psk=...),
connect(login=True), api_version, device_info(); model.py: APIVersion(major, minor) and the
DeviceInfo fields) and on its main branch (list_entities_services() returns a tuple of entities
and services).
"""

import asyncio
import inspect
import sys

from aioesphomeapi import APIClient

# What ESPHome 2026.11.x reports: the move to 1.20 came after the 2026.11 beta (see the design note).
EXPECTED_API_VERSION = (1, 19)
EXPECTED_ESPHOME_VERSION = "2026.11.3"


def check(condition: bool, message: str) -> None:
    if not condition:
        raise AssertionError(message)


async def run(port: int, name: str, mac: str) -> None:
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
        check(list(entities) == [], f"expected no entities yet, got {entities!r}")
        check(list(services) == [], f"expected no services yet, got {services!r}")
    finally:
        await client.disconnect()

    check(not client.is_connected, "the client is still connected after disconnect()")
    print(f"OK: {name} {mac} API {version.major}.{version.minor}")


def main() -> int:
    if len(sys.argv) != 4:
        print(__doc__, file=sys.stderr)
        return 2
    try:
        asyncio.run(run(int(sys.argv[1]), sys.argv[2], sys.argv[3]))
    except Exception as error:  # noqa: BLE001 - any failure must fail the check
        print(f"FAILED: {type(error).__name__}: {error}", file=sys.stderr)
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())
