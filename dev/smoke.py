"""Smoke test a fresh Compose stack configured with .env.example."""

import json
import os
import re
from datetime import date, timedelta
from http.cookiejar import CookieJar
from pathlib import Path
from time import monotonic, sleep
from urllib.error import HTTPError
from urllib.parse import urlencode
from urllib.request import HTTPCookieProcessor, Request, build_opener

BASE_URL = f"http://127.0.0.1:{os.environ.get('RENTO_PORT', '8080')}"
DEMO_SETTINGS = dict(
    line.split("=", 1)
    for line in Path(__file__).resolve().parents[1].joinpath(".env.example").read_text().splitlines()
    if line and not line.startswith("#")
)


def request(client, path, *, method="GET", body=None, headers=None):
    try:
        with client.open(Request(BASE_URL + path, data=body, headers=headers or {}, method=method), timeout=10) as response:
            return response.read()
    except HTTPError as error:
        raise RuntimeError(f"{method} {path} returned HTTP {error.code}: {error.read().decode()}") from error


def api(client, path, *, method="GET", payload=None, csrf=None):
    headers = {"Accept": "application/json"}
    if csrf:
        headers[csrf["csrfHeader"]] = csrf["csrfToken"]
    body = None
    if payload is not None:
        headers["Content-Type"] = "application/json"
        body = json.dumps(payload).encode()
    return json.loads(request(client, path, method=method, body=body, headers=headers))


def sign_in(role):
    client = build_opener(HTTPCookieProcessor(CookieJar()))
    form = request(client, "/login").decode()
    token = re.search(r'name="_csrf"[^>]*\bvalue="([^"]+)"', form)
    assert token, "Login form is missing a CSRF token"
    username = DEMO_SETTINGS[f"RENTO_{role.upper()}_USERNAME"]
    password = DEMO_SETTINGS[f"RENTO_{role.upper()}_PASSWORD"]
    credentials = urlencode({"username": username, "password": password, "_csrf": token[1]}).encode()
    request(client, "/login", method="POST", body=credentials)
    session = api(client, f"/api/{role}/session")
    assert session["username"] == username, f"{role} sign-in failed"
    return client, session


def main():
    public = build_opener()
    assert api(public, "/api/status")["status"] == "ok"
    index = request(public, "/").decode()
    asset = re.search(r'<script[^>]+src="(/assets/[^"]+\.js)"', index)
    assert asset and request(public, asset[1]), "Frontend bundle did not load"

    owner, owner_csrf = sign_in("owner")
    listing = api(owner, "/api/owner/listings", method="POST", csrf=owner_csrf, payload={
        "title": "CI smoke listing",
        "longitude": 21.013,
        "latitude": 52.249,
        "nightlyRatePln": 250,
    })
    listing_id = listing["id"]
    api(owner, f"/api/owner/listings/{listing_id}/publication", method="PUT",
        csrf=owner_csrf, payload={"published": True})

    check_in = date.today() + timedelta(days=14)
    dates = {"checkIn": str(check_in), "checkOut": str(check_in + timedelta(days=2))}
    assert b'id="root"' in request(public, f"/listings/{listing_id}"), "Listing deep link did not load"

    renter, renter_csrf = sign_in("renter")
    quote = api(renter, f"/api/listings/{listing_id}/stay-quotes", method="POST", payload=dates)
    quote_id = quote["id"]
    api(renter, f"/api/renter/holds/{quote_id}", method="PUT", csrf=renter_csrf)
    api(renter, f"/api/renter/bookings/{quote_id}", method="PUT", csrf=renter_csrf, payload={"outcome": "APPROVE"})

    deadline = monotonic() + 15
    while monotonic() < deadline:
        bookings = api(renter, "/api/renter/bookings")
        if any(booking["id"] == quote_id and booking["status"] == "CONFIRMED" for booking in bookings):
            break
        sleep(0.25)
    else:
        raise AssertionError("Demo booking was not confirmed")

    stays = api(owner, f"/api/owner/listings/{listing_id}/bookings")
    assert stays == [{**dates, "currency": "PLN", "totalGrosz": 50_000}], stays
    print("Docker smoke test passed")


if __name__ == "__main__":
    main()
