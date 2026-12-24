"""Check a real session using only the fictional training account. Never log responses."""
import json
import time
from pathlib import Path
from urllib.error import HTTPError
from urllib.request import Request, urlopen

origin = "http://127.0.0.1:18082"
auth = origin + "/api/v1/auth/"
accounts = Path("/opt/carelink/secrets/demo_accounts.tsv")
password = dict(line.split("\t") for line in accounts.read_text().splitlines())["demo_patient"]


def check(condition):
    if not condition:
        raise RuntimeError("Unexpected response")


def request(path, token=None, body=None):
    headers = {"Content-Type": "application/json", "Origin": origin}
    if token:
        headers["Authorization"] = "Bearer " + token
    data = None if body is None else json.dumps(body).encode()
    with urlopen(Request(auth + path, data, headers), timeout=6) as resp:
        result = json.load(resp)
        check(result["code"] == 200)
        return result.get("data")


def smoke():
    with urlopen(origin + "/healthz", timeout=3) as response:
        check(response.read().strip() == b"ok")
    with urlopen(origin, timeout=3) as response:
        check(b'id="app"' in response.read())
    try:
        urlopen(origin + "/internal/v1/users/1002", timeout=3)
    except HTTPError as exc:
        check(exc.code == 404)
    else:
        raise RuntimeError("Internal route exposed")
    token = request("login", body={"username": "demo_patient", "password": password})["token"]
    try:
        check(str(request("me", token)["userId"]) == "1002")
    finally:
        request("logout", token, {})
    try:
        request("me", token)
    except HTTPError as exc:
        check(exc.code == 401)
    else:
        raise RuntimeError("Session not revoked")


if __name__ == "__main__":
    deadline = time.monotonic() + 200
    while True:
        try:
            smoke()
            print("Web, API isolation, login, identity, logout and revocation OK")
            break
        except (OSError, ValueError, KeyError, RuntimeError) as error:
            if time.monotonic() >= deadline or getattr(error, "code", None) in (400, 401, 403):
                raise SystemExit(f"Smoke failed: {type(error).__name__} {getattr(error, 'code', '')}")
            time.sleep(5)
