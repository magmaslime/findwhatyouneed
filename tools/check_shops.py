#!/usr/bin/env python3
"""
Reads a shops.bin.gz the same way the app does and prints the nearest shops to
a few test points, as GitHub Actions notices. A quick sanity check on the data.

usage: check_shops.py shops.bin.gz
"""
import gzip
import math
import struct
import sys

KIND_NAMES = ["Konbini", "Liquor shop", "Drinks shop", "Wine shop", "Supermarket",
              "Tobacco shop", "Kiosk", "Pub", "Bar", "Beer garden"]

POINTS = [
    ("Hachinohe Station", 40.5093, 141.4310),
    ("Sendai Station", 38.2601, 140.8822),
    ("Shibuya", 35.6595, 139.7005),
    ("Ulaanbaatar", 47.9186, 106.9177),
]


def load(path):
    data = gzip.open(path, "rb").read()
    assert data[:4] == b"SHP1", "bad magic"
    count, built, _ = struct.unpack_from(">iqi", data, 4)
    p = 20
    shops = []
    for _ in range(count):
        lat, lon, kind, nl, hl = struct.unpack_from(">iiBHH", data, p)
        p += 13
        name = data[p:p + nl].decode("utf-8")
        hours = data[p + nl:p + nl + hl].decode("utf-8")
        p += nl + hl
        shops.append((lat / 1e6, lon / 1e6, kind, name, hours))
    assert p == len(data), f"{len(data) - p} trailing bytes"
    return built, shops


def meters(lat1, lon1, lat2, lon2):
    dy = (lat2 - lat1) * 111195
    dx = (lon2 - lon1) * 111195 * math.cos(math.radians(lat1))
    return math.hypot(dx, dy)


def main():
    built, shops = load(sys.argv[1])
    print(f"::notice title=Shop map::{len(shops)} shops, built at unix {built}")
    for label, lat, lon in POINTS:
        near = sorted(shops, key=lambda s: meters(lat, lon, s[0], s[1]))[:3]
        text = " | ".join(
            f"{s[3] or KIND_NAMES[s[2]]} ({KIND_NAMES[s[2]]}, {meters(lat, lon, s[0], s[1]):.0f} m, {s[4] or '?'})"
            for s in near
        )
        print(f"::notice title=Nearest to {label}::{text}")


if __name__ == "__main__":
    main()
