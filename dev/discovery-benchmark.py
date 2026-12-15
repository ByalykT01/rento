"""Measure viewport JSON against the disposable discovery-baseline.sql fixture."""
import argparse
import json
import math
import time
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
    sample(options.origin, "sparse", dict(west=21.500, south=52.22, east=21.502, north=52.24),
           options.requests)
    sample(options.origin, "dense", dict(west=21.59, south=52.22, east=21.62, north=52.24),
           options.requests)


if __name__ == "__main__":
    main()
