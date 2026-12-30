"""Measure viewport JSON on a disposable database.

Load discovery-baseline.sql and run once. Then load discovery-mixed-rates.sql
and repeat with the same arguments. Use the same calendar date as PostgreSQL.
Only the dense filtered count should change, from 1,755 to 1,323.
"""
import argparse
import json
import math
import time
from datetime import date, timedelta
from urllib.parse import urlencode
from urllib.request import urlopen


def sample(origin, label, query, count):
    url = f"{origin.rstrip('/')}/api/listings?{urlencode(query)}"
    timings = []
    for attempt in range(count + 5):
        started = time.perf_counter()
        with urlopen(url, timeout=5) as response:
            payload = response.read()
        if attempt >= 5:
            timings.append((time.perf_counter() - started) * 1000)
    result = json.loads(payload)
    p95 = sorted(timings)[math.ceil(len(timings) * 0.95) - 1]
    print(f"{label}: {count} requests, p95 {p95:.1f} ms, {len(payload)} bytes, "
          f"{len(result['listings'])} cards, total {result.get('total', 'unreported')}")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("origin")
    parser.add_argument("--requests", type=int, default=50)
    options = parser.parse_args()
    if options.requests <= 0:
        parser.error("--requests must be positive")
    arrival = date.today() + timedelta(days=30)
    stay = dict(checkIn=arrival, checkOut=arrival + timedelta(days=2), minGuests=4, maxTotalGrosz=50002)
    for label, west, east in [("sparse", 21.500, 21.502), ("dense", 21.59, 21.62)]:
        bounds = dict(west=west, south=52.22, east=east, north=52.24)
        sample(options.origin, label, bounds, options.requests)
        sample(options.origin, label + " filtered", {**bounds, **stay}, options.requests)


if __name__ == "__main__":
    main()
