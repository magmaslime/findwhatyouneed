#!/usr/bin/env python3
"""
Builds the shop map that ships inside the app, so finding the nearest shop
needs no internet.

usage: make_shops.py OUT.bin.gz FILTERED.osm.pbf [MORE.osm.pbf ...]

Inputs are OpenStreetMap extracts already cut down with `osmium tags-filter`
(see .github/workflows/build.yml). Output (big-endian, gzip-compressed):

  "SHP1"  int32 count  int64 built_unix_seconds  int32 string_bytes
  count x { int32 lat*1e6, int32 lon*1e6, uint8 kind, uint16 name_len,
            uint16 hours_len, name (UTF-8), opening_hours (UTF-8) }

Records are sorted by latitude. Kind numbers must match OfflineShops.KIND_NAMES.
Set MIN_SHOPS to fail when the result looks too small (a broken download).
"""
import gzip
import os
import struct
import sys
import time

import osmium

KINDS = [
    ("shop", "convenience"),
    ("shop", "alcohol"),
    ("shop", "beverages"),
    ("shop", "wine"),
    ("shop", "supermarket"),
    ("shop", "tobacco"),
    ("shop", "kiosk"),
    ("amenity", "pub"),
    ("amenity", "bar"),
    ("amenity", "biergarten"),
]
LOOKUP = {kv: i for i, kv in enumerate(KINDS)}


def kind_of(tags):
    for key in ("shop", "amenity"):
        value = tags.get(key)
        if value is not None:
            kind = LOOKUP.get((key, value))
            if kind is not None:
                return kind
    return None


def clip(text, max_bytes):
    data = text.strip().encode("utf-8")
    if len(data) <= max_bytes:
        return data
    return data[:max_bytes].decode("utf-8", "ignore").encode("utf-8")


class Collector(osmium.SimpleHandler):
    def __init__(self, rows):
        super().__init__()
        self.rows = rows

    def _add(self, tags, kind, lat, lon):
        name = tags.get("name") or tags.get("brand") or ""
        hours = tags.get("opening_hours") or ""
        self.rows.append((round(lat * 1e6), round(lon * 1e6), kind, clip(name, 240), clip(hours, 400)))

    def node(self, n):
        if not n.tags:
            return
        kind = kind_of(n.tags)
        if kind is not None and n.location.valid():
            self._add(n.tags, kind, n.location.lat, n.location.lon)

    def way(self, w):
        kind = kind_of(w.tags)
        if kind is None:
            return
        pts = [(nd.location.lat, nd.location.lon) for nd in w.nodes if nd.location.valid()]
        if len(pts) > 1 and pts[0] == pts[-1]:
            pts.pop()
        if not pts:
            return
        lat = sum(p[0] for p in pts) / len(pts)
        lon = sum(p[1] for p in pts) / len(pts)
        self._add(w.tags, kind, lat, lon)


def main():
    if len(sys.argv) < 3:
        sys.exit(__doc__)
    out_path, inputs = sys.argv[1], sys.argv[2:]

    rows = []
    for path in inputs:
        before = len(rows)
        Collector(rows).apply_file(path, locations=True)
        print(f"{os.path.basename(path)}: {len(rows) - before} shops")

    # the same shop mapped twice (as a point and as a building) counts once
    seen = set()
    unique = []
    for row in rows:
        key = (row[2], row[3], row[0] // 200, row[1] // 200)
        if key not in seen:
            seen.add(key)
            unique.append(row)
    unique.sort(key=lambda r: (r[0], r[1]))

    body = bytearray()
    string_bytes = 0
    for lat, lon, kind, name, hours in unique:
        body += struct.pack(">iiBHH", lat, lon, kind, len(name), len(hours))
        body += name
        body += hours
        string_bytes += len(name) + len(hours)
    header = b"SHP1" + struct.pack(">iqi", len(unique), int(time.time()), string_bytes)

    tmp = out_path + ".tmp"
    with gzip.open(tmp, "wb", compresslevel=9) as f:
        f.write(header)
        f.write(body)
    os.replace(tmp, out_path)

    counts = [0] * len(KINDS)
    for row in unique:
        counts[row[2]] += 1
    summary = ", ".join(f"{v}={counts[i]}" for i, (_, v) in enumerate(KINDS))
    print(f"wrote {len(unique)} shops ({os.path.getsize(out_path) // 1024} KB): {summary}")

    minimum = int(os.environ.get("MIN_SHOPS", "0"))
    if len(unique) < minimum:
        sys.exit(f"only {len(unique)} shops, expected at least {minimum}")


if __name__ == "__main__":
    main()
