#!/usr/bin/env python3
"""Replays the Home Assistant guide and the API.md curl examples against the route table.

It checks, without a device, that every documented call uses a route the server has, with the
right method, the access-code header and the required body fields. Only the standard library is used.
"""
import json
import re
import shlex
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
ROUTES_KT = ROOT / "app/src/main/java/com/tpn/streamviewer/server/ApiRoutes.kt"
API_MD = ROOT / "API.md"
HA_MD = ROOT / "home-assistant/README.md"

PUBLIC = {("GET", "/api/health"), ("POST", "/api/login")}
TOGGLE = re.compile(r"^/api/camera/[^/]+/toggle$")
SAMPLES = {
    "camera": "FRONTDOOR",
    "protocol": "mse",
    "duration": "10",
    "enabled": "true",
    "camera_id": "abc-123",
    "device_ip": "192.168.1.50",
    "package_name": "com.tpn.streamviewer",
    "action": "android.intent.action.MAIN",
    "data": "",
    "extra_string": "camera_name:FRONTDOOR",
}

errors = []


def fail(message):
    errors.append(message)


def pattern(path):
    return "/api/camera/{id}/toggle" if TOGGLE.match(path) else path


def load_code_routes():
    text = ROUTES_KT.read_text(encoding="utf-8")
    return set(re.findall(r'"(GET|POST) (/api/[^"\s]*)"', text))


def load_doc():
    sections = {}
    current = None
    for line in API_MD.read_text(encoding="utf-8").splitlines():
        heading = re.match(r"^### (GET|POST) (/\S+)\s*$", line)
        if heading:
            current = (heading.group(1), heading.group(2))
            sections[current] = {"required": None}
            continue
        if current:
            required = re.match(r"^Required fields: (.+)$", line)
            if required:
                value = required.group(1).strip()
                sections[current]["required"] = [] if value == "none" else [
                    part.strip(" `") for part in value.split(",")
                ]
    return sections


def check_call(origin, method, path, headers, body, routes, doc):
    route = (method, pattern(path))
    if route not in routes:
        fail(f"{origin}: {method} {path} is not a route")
        return
    if route not in PUBLIC and "x-access-code" not in headers and "cookie" not in headers:
        fail(f"{origin}: {method} {path} sends no X-Access-Code header")
    section = doc.get(route)
    if section is None:
        fail(f"{origin}: {method} {pattern(path)} is not documented in API.md")
        return
    required = section["required"] or []
    if not required:
        return
    if body is None or not body.strip():
        fail(f"{origin}: {method} {path} needs a body with {', '.join(required)}")
        return
    try:
        data = json.loads(body)
    except ValueError as error:
        fail(f"{origin}: body is not JSON ({error}): {body}")
        return
    if not isinstance(data, dict):
        fail(f"{origin}: body must be a JSON object")
        return
    for field in required:
        if field not in data:
            fail(f"{origin}: body misses required field {field}")


def render(text):
    def substitute(match):
        expr = match.group(1).strip()
        name = re.split(r"[\s|]", expr)[0]
        default = re.search(r"\|\s*default\(\s*(.*?)\s*\)\s*$", expr)
        if name in SAMPLES:
            value = SAMPLES[name]
        elif default:
            value = default.group(1).strip("'\"")
        elif expr.startswith("state_attr"):
            value = "FRONTDOOR"
        else:
            value = "x"
        return value.lower() if "lower" in expr else value

    return re.sub(r"\{\{(.*?)\}\}", substitute, text)


def yaml_blocks(text):
    return re.findall(r"```yaml\n(.*?)```", text, re.S)


def parse_rest_commands(block):
    commands = {}
    lines = block.splitlines()
    current = None
    in_section = False
    i = 0
    while i < len(lines):
        line = lines[i]
        if line.startswith("rest_command:"):
            in_section = True
        elif in_section and line.strip() and not line.startswith("#"):
            name = re.match(r"^  ([a-z0-9_]+):\s*$", line)
            if name:
                current = name.group(1)
                commands[current] = {"headers": {}, "method": "GET", "payload": None, "url": ""}
            elif current:
                field = re.match(r"^    (url|method):\s*(.*)$", line)
                if field:
                    commands[current][field.group(1)] = field.group(2).strip().strip("\"'")
                elif re.match(r"^    headers:\s*$", line):
                    while i + 1 < len(lines) and lines[i + 1].startswith("      "):
                        i += 1
                        key, _, value = lines[i].strip().partition(":")
                        commands[current]["headers"][key.strip().lower()] = value.strip()
                else:
                    payload = re.match(r"^    payload:\s*(.*)$", line)
                    if payload:
                        rest = payload.group(1).strip()
                        if rest in (">", ">-", "|"):
                            parts = []
                            while i + 1 < len(lines) and lines[i + 1].startswith("      "):
                                i += 1
                                parts.append(lines[i].strip())
                            rest = " ".join(parts)
                        else:
                            rest = rest.strip("'")
                        commands[current]["payload"] = rest
        i += 1
    return commands


def check_home_assistant(routes, doc):
    text = HA_MD.read_text(encoding="utf-8")
    blocks = yaml_blocks(text)
    commands = {}
    for block in blocks:
        commands.update(parse_rest_commands(block))
    if not commands:
        fail("home-assistant/README.md: no rest_command block found")
    for name, command in commands.items():
        url = render(command["url"])
        origin = f"home-assistant/README.md rest_command.{name}"
        if ":9091" in url:
            if "<DEVICE_IP>" in command["url"]:
                fail(f"{origin}: the URL must use {{{{ device_ip }}}}, not a fixed address")
            continue
        match = re.match(r"^http://<DEVICE_IP>:9090(/[^\s]*)$", url)
        if not match:
            fail(f"{origin}: unexpected URL {url}")
            continue
        payload = command["payload"]
        if payload is not None:
            payload = render(payload).replace("<GO2RTC_IP>", "192.168.1.10")
        check_call(origin, command["method"].upper(), match.group(1), command["headers"], payload, routes, doc)

    expected = {"stream_viewer_stop": "/api/stop", "stream_viewer_tour_stop": "/api/tour/stop"}
    for name, path in expected.items():
        command = commands.get(name)
        if command is None or not command["url"].endswith(path):
            fail(f"home-assistant/README.md rest_command.{name} must call {path}")

    for block in blocks:
        for sensor in re.split(r"(?m)^\s*- resource: ", block)[1:]:
            first, _, rest = sensor.partition("\n")
            url = first.strip()
            match = re.match(r"^http://<DEVICE_IP>:9090(/[^\s]*)$", url)
            origin = f"home-assistant/README.md sensor {url}"
            if not match:
                fail(f"{origin}: unexpected URL")
                continue
            headers = {"x-access-code": "x"} if "X-Access-Code:" in rest.split("sensor:")[0] else {}
            check_call(origin, "GET", match.group(1), headers, None, routes, doc)

    defined = set(commands)
    for referenced in re.findall(r"service: rest_command\.([a-z0-9_]+)", text):
        if referenced not in defined:
            fail(f"home-assistant/README.md calls rest_command.{referenced}, which is not defined")


def check_curl_examples(routes, doc):
    text = API_MD.read_text(encoding="utf-8")
    count = 0
    for block in re.findall(r"```\w*\n(.*?)```", text, re.S):
        for line in block.splitlines():
            line = line.strip()
            if not line.startswith("curl.exe"):
                continue
            count += 1
            args = shlex.split(line)
            method, url, data, headers = None, None, None, {}
            i = 1
            while i < len(args):
                arg = args[i]
                if arg in ("-X", "--request"):
                    method = args[i + 1]
                    i += 2
                elif arg in ("-H", "--header"):
                    key, _, value = args[i + 1].partition(":")
                    headers[key.strip().lower()] = value.strip()
                    i += 2
                elif arg in ("-d", "--data", "--data-raw"):
                    data = args[i + 1].replace('\\"', '"')
                    i += 2
                elif arg in ("-c", "-b", "--cookie", "--cookie-jar"):
                    if arg in ("-b", "--cookie"):
                        headers["cookie"] = args[i + 1]
                    i += 2
                elif arg.startswith("http"):
                    url = arg
                    i += 1
                else:
                    i += 1
            origin = f"API.md: {line[:70]}"
            match = re.match(r"^http://<DEVICE_IP>:9090(/[^?\s]*)", url or "")
            if not match:
                fail(f"{origin}: the URL must be http://<DEVICE_IP>:9090/...")
                continue
            method = (method or ("POST" if data is not None else "GET")).upper()
            check_call(origin, method, match.group(1), headers, data, routes, doc)
    if count == 0:
        fail("API.md: no curl.exe examples found")


def main():
    routes = load_code_routes()
    doc = load_doc()
    if not routes:
        fail("ApiRoutes.kt lists no routes")
    for route in sorted(routes - set(doc)):
        fail(f"API.md has no section for {route[0]} {route[1]}")
    for route in sorted(set(doc) - routes):
        fail(f"API.md documents {route[0]} {route[1]}, which the server does not have")
    for route, section in sorted(doc.items()):
        if section["required"] is None:
            fail(f"API.md: {route[0]} {route[1]} has no 'Required fields:' line")
    check_home_assistant(routes, doc)
    check_curl_examples(routes, doc)
    if errors:
        print("Contract check failed:")
        for message in errors:
            print(" -", message)
        return 1
    print(f"Contract check passed: {len(routes)} routes, {len(doc)} documented.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
