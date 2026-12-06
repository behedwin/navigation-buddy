"""Builds app/src/main/assets/basemap.json, the overview map drawn when zoomed far out.

Source: Natural Earth 1:10m (public domain), https://www.naturalearthdata.com/
  ne_10m_admin_0_countries.geojson, ne_10m_lakes.geojson, ne_10m_populated_places_simple.geojson
from https://github.com/nvkelso/natural-earth-vector/tree/master/geojson

Usage: python tools/build_basemap.py <folder with the three files> <output json>
"""
import json
import math
import os
import sys

# Area kept: Sweden and enough around it to fill the screen when zoomed out.
WEST, SOUTH, EAST, NORTH = -4.0, 49.0, 42.0, 72.5
COUNTRIES = {"SWE", "NOR", "FIN", "DNK", "ALD", "EST", "LVA", "LTU", "DEU", "POL", "RUS"}
SWEDISH_NAMES = {"Vannersborg": "Vänersborg", "København": "Köpenhamn", "Copenhagen": "Köpenhamn", "Helsinki": "Helsingfors", "St.  Petersburg": "S:t Petersburg"}


def simplify(pts, tol):
    """Douglas-Peucker on (lon, lat) with lon scaled by cos(lat) so tolerance is roughly isotropic."""
    if len(pts) < 3:
        return pts
    k = math.cos(math.radians(sum(p[1] for p in pts) / len(pts)))
    keep = [False] * len(pts)
    keep[0] = keep[-1] = True
    stack = [(0, len(pts) - 1)]
    while stack:
        a, b = stack.pop()
        ax, ay = pts[a][0] * k, pts[a][1]
        bx, by = pts[b][0] * k, pts[b][1]
        dx, dy = bx - ax, by - ay
        n = math.hypot(dx, dy)
        best, idx = -1.0, -1
        for i in range(a + 1, b):
            px, py = pts[i][0] * k, pts[i][1]
            d = abs(dy * (px - ax) - dx * (py - ay)) / n if n > 0 else math.hypot(px - ax, py - ay)
            if d > best:
                best, idx = d, i
        if idx >= 0 and best > tol:
            keep[idx] = True
            stack += [(a, idx), (idx, b)]
    return [p for p, f in zip(pts, keep) if f]


def clip(ring):
    """Sutherland-Hodgman against the kept rectangle."""
    def cut(pts, inside, inter):
        out = []
        for i, cur in enumerate(pts):
            prev = pts[i - 1]
            if inside(cur):
                if not inside(prev):
                    out.append(inter(prev, cur))
                out.append(cur)
            elif inside(prev):
                out.append(inter(prev, cur))
        return out

    def at_x(x):
        return lambda p, q: (x, p[1] + (q[1] - p[1]) * (x - p[0]) / (q[0] - p[0]))

    def at_y(y):
        return lambda p, q: (p[0] + (q[0] - p[0]) * (y - p[1]) / (q[1] - p[1]), y)

    pts = ring
    for inside, inter in (
        (lambda p: p[0] >= WEST, at_x(WEST)), (lambda p: p[0] <= EAST, at_x(EAST)),
        (lambda p: p[1] >= SOUTH, at_y(SOUTH)), (lambda p: p[1] <= NORTH, at_y(NORTH)),
    ):
        if not pts:
            break
        pts = cut(pts, inside, inter)
    return pts


def rings(geom):
    polys = [geom["coordinates"]] if geom["type"] == "Polygon" else geom["coordinates"]
    for poly in polys:
        yield poly[0]  # Outer ring only: holes are lakes, drawn from the lakes layer.


def area_km2(ring):
    k = math.cos(math.radians(sum(p[1] for p in ring) / len(ring)))
    s = 0.0
    for i in range(len(ring)):
        x0, y0 = ring[i - 1]
        x1, y1 = ring[i]
        s += (x0 * k) * y1 - (x1 * k) * y0
    return abs(s) / 2 * 111.32 ** 2


def flat(ring):
    return [v for p in ring for v in (round(p[0], 4), round(p[1], 4))]


def polygons(features, tol, min_km2):
    out = []
    for f in features:
        for r in rings(f["geometry"]):
            r = clip(simplify([tuple(p[:2]) for p in r], tol))
            if len(r) >= 4 and area_km2(r) >= min_km2:
                out.append(flat(r))
    return out


def main(src, dst):
    load = lambda name: json.load(open(os.path.join(src, name), encoding="utf-8"))["features"]
    countries = [f for f in load("ne_10m_admin_0_countries.geojson") if f["properties"]["ADM0_A3"] in COUNTRIES]
    land = polygons([f for f in countries if f["properties"]["ADM0_A3"] == "SWE"], 0.003, 0.5)
    land += polygons([f for f in countries if f["properties"]["ADM0_A3"] != "SWE"], 0.01, 5)
    lakes = polygons([f for f in load("ne_10m_lakes.geojson")], 0.004, 60)
    places = []
    for f in load("ne_10m_populated_places_simple.geojson"):
        p = f["properties"]
        lon, lat = f["geometry"]["coordinates"]
        if not (WEST <= lon <= EAST and SOUTH <= lat <= NORTH):
            continue
        if p["adm0_a3"] != "SWE" and (p["scalerank"] > 3 or not (4 <= lon <= 32 and 54 <= lat <= 71)):
            continue
        name = SWEDISH_NAMES.get(p["name"], p["name"])
        places.append({"n": name, "lat": round(lat, 4), "lon": round(lon, 4), "p": int(p["pop_max"])})
    places.sort(key=lambda p: -p["p"])
    with open(dst, "w", encoding="utf-8") as f:
        json.dump({"land": land, "lakes": lakes, "places": places}, f, ensure_ascii=False, separators=(",", ":"))
    print(f"{len(land)} land rings, {len(lakes)} lakes, {len(places)} places, {os.path.getsize(dst) // 1024} KiB")


if __name__ == "__main__":
    main(sys.argv[1], sys.argv[2])
