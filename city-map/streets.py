"""The Realm City street plan: a grid of streets over the flat downtown (bridges where they cross the river, none
into the sea), the districts, building lots along every street, and the spawn plaza. It uses the same terrain
function that made the map, so it knows exactly where the land, river and sea are.

Writes ../minecraft-city/plugin/src/main/resources/city/plan.json; the plugin builds it with /city build (roads,
pavements, bridges, lamps, street signs, the NPC road network, the lots and spawn), and /design generate then puts
buildings on the lots. Also draws streets-plan.png.

    python3 streets.py
"""
import json
import os
import random

import numpy as np
from PIL import Image, ImageDraw

import make_map as m

HERE = os.path.dirname(os.path.abspath(__file__))
OUT = os.path.join(HERE, "..", "minecraft-city", "plugin", "src", "main", "resources", "city", "plan.json")

PITCH = 64            # blocks from one street to the next
STREET_HALF = 5       # carriageway 7 (centre +-3) and a 2-block pavement each side
AVENUE_HALF = 6       # pavement 3
FLAT = 400            # stay where the ground is flat (the map is flat within 420 of the city centre)
MAX_BRIDGE = 44       # longest river crossing on one street
LOT_DEPTH = 18
LOT_FRONT = 16        # at least this wide
SPAWN_NEAR = (-566, 919)

# street names, west to east and north to south
NS_NAMES = ["Anchor", "Beacon", "Copper", "Drover", "Elm", "Foundry", "Granite", "Harbour", "Ivy", "Juniper", "Keel"]
EW_NAMES = ["Orchard", "Hill", "Sunset", "Market", "Union", "Station", "Canal", "Mill", "Chapel", "Bay", "Willow",
            "Quarry", "Ferry", "Tide"]

DISTRICTS = ["Downtown", "The Docks", "Old Town", "Neon Beach", "Ironworks", "Palm Heights", "Vista Hills"]
# what each district's lots are for (weights); types without a ready design stay empty until staff make one
LOT_TYPES = {
    "Downtown": {"shop": 4, "cafe": 2, "restaurant": 2, "office": 2, "hotel": 1, "bar": 1},
    "The Docks": {"shop": 2, "bar": 2, "restaurant": 2, "home": 1},
    "Old Town": {"home": 6, "flats": 2, "cafe": 1, "shop": 1},
    "Neon Beach": {"hotel": 2, "bar": 2, "restaurant": 2, "cafe": 1, "shop": 1},
    "Ironworks": {"shop": 2, "home": 2},
    "Palm Heights": {"home": 6, "cafe": 1},
    "Vista Hills": {"home": 6},
}


def terrain(x0, z0, x1, z1):
    xs = np.arange(x0, x1 + 1)
    zs = np.arange(z0, z1 + 1)
    X, Z = np.meshgrid(xs, zs)
    t = m.terrain_at(X.astype(float), Z.astype(float))
    return xs, zs, t


def main():
    x0, z0, x1, z1 = -1000, 500, -250, 1400
    xs, zs, t = terrain(x0, z0, x1, z1)
    land, river, dc = t["land"], t["river"], t["city"]

    def at(arr, x, z):
        return arr[int(z) - z0, int(x) - x0]

    def kind(x, z):
        if not (x0 <= x <= x1 and z0 <= z <= z1):
            return "out"
        if at(dc, x, z) > FLAT:
            return "out"
        if at(river, x, z):
            return "river"
        return "land" if at(land, x, z) else "sea"

    # river centre z for each x (for districts)
    river_z = {}
    for x in range(x0, x1 + 1):
        col = np.where(river[:, x - x0])[0]
        if len(col):
            river_z[x] = zs[col].mean()
    known = sorted(river_z)

    def river_at(x):
        if x in river_z:
            return river_z[x]
        lo = max([k for k in known if k < x], default=None)
        hi = min([k for k in known if k > x], default=None)
        if lo is None:
            return river_z[hi]
        if hi is None:
            return river_z[lo]
        return river_z[lo] + (river_z[hi] - river_z[lo]) * (x - lo) / (hi - lo)

    def district(x, z):
        north = z < river_at(x)
        if north:
            if x < -780:
                return "Ironworks"
            if x >= -470:
                return "The Docks"
            return "Palm Heights" if z < 720 else "Downtown"
        if x > -560:
            return "Neon Beach"
        return "Vista Hills" if x < -780 else "Old Town"

    # grid lines placed so the spawn plaza is one block of the grid
    gx0 = SPAWN_NEAR[0] - PITCH // 2
    gz0 = SPAWN_NEAR[1] - PITCH // 2
    lines_x = [gx0 + i * PITCH for i in range(-8, 9) if x0 + 10 < gx0 + i * PITCH < x1 - 10]
    lines_z = [gz0 + j * PITCH for j in range(-8, 9) if z0 + 10 < gz0 + j * PITCH < z1 - 10]
    plaza = (gx0, gz0)  # the plaza's north-west grid node
    avenue_x = {gx0, gx0 + PITCH}  # the plaza is between two avenues each way
    avenue_z = {gz0, gz0 + PITCH}

    def segment_ok(ax, az, bx, bz, half):
        """A street from node a to b (axis-aligned): only over land, with short river crossings."""
        n = max(abs(bx - ax), abs(bz - az))
        dx, dz = (bx - ax) // n, (bz - az) // n
        water = run = 0
        for i in range(n + 1):
            x, z = ax + dx * i, az + dz * i
            ks = {kind(x + dz * s, z + dx * s) for s in (-half, 0, half)}
            if "sea" in ks or "out" in ks:
                return False
            if "river" in ks:
                run += 1
                water = max(water, run)
            else:
                run = 0
        return water <= MAX_BRIDGE

    nodes = {(x, z) for x in lines_x for z in lines_z}
    segs = []
    for x in lines_x:
        for a, b in zip(lines_z, lines_z[1:]):
            half = AVENUE_HALF if x in avenue_x else STREET_HALF
            if segment_ok(x, a, x, b, half):
                segs.append(((x, a), (x, b)))
    for z in lines_z:
        for a, b in zip(lines_x, lines_x[1:]):
            half = AVENUE_HALF if z in avenue_z else STREET_HALF
            if segment_ok(a, z, b, z, half):
                segs.append(((a, z), (b, z)))

    # keep what connects to the plaza
    adj = {}
    for a, b in segs:
        adj.setdefault(a, []).append(b)
        adj.setdefault(b, []).append(a)
    seen, todo = {plaza}, [plaza]
    while todo:
        n = todo.pop()
        for o in adj.get(n, []):
            if o not in seen:
                seen.add(o)
                todo.append(o)
    segs = [s for s in segs if s[0] in seen]
    used = {p for s in segs for p in s}

    def name_x(x):
        return NS_NAMES[lines_x.index(x) % len(NS_NAMES)] + (" Avenue" if x in avenue_x else " Street")

    def name_z(z):
        return EW_NAMES[lines_z.index(z) % len(EW_NAMES)] + (" Avenue" if z in avenue_z else " Road")

    streets = []
    for (ax, az), (bx, bz) in segs:
        vertical = ax == bx
        streets.append({"name": name_x(ax) if vertical else name_z(az),
                        "avenue": (ax in avenue_x) if vertical else (az in avenue_z),
                        "a": [ax, az], "b": [bx, bz]})
    have = {(tuple(s["a"]), tuple(s["b"])) for s in streets}

    def has(a, b):
        return (a, b) in have or (b, a) in have

    # lots: each grid block, along each side that has a street
    rnd = random.Random(20261213)
    lots = []

    def half_of(line, xs_line):
        return AVENUE_HALF if line in (avenue_x if xs_line else avenue_z) else STREET_HALF

    def area_ok(lx, lz, sx, sz):
        for x in range(lx, lx + sx, 3):
            for z in range(lz, lz + sz, 3):
                if kind(x, z) != "land":
                    return False
        return kind(lx + sx - 1, lz + sz - 1) == "land"

    def add_lot(lx, lz, sx, sz, front):
        if not area_ok(lx, lz, sx, sz):
            return
        d = district(lx + sx / 2, lz + sz / 2)
        weights = LOT_TYPES[d]
        kind_ = rnd.choices(list(weights), list(weights.values()))[0]
        lots.append({"x": lx, "z": lz, "sx": sx, "sz": sz, "front": front, "type": kind_, "district": d})

    def split(start, length):
        n = max(1, length // LOT_FRONT)
        out, pos = [], start
        for i in range(n):
            w = length // n + (1 if i < length % n else 0)
            out.append((pos, w))
            pos += w
        return out

    for gx, nx in zip(lines_x, lines_x[1:]):
        for gz, nz in zip(lines_z, lines_z[1:]):
            if (gx, gz) == plaza:
                continue
            west, east = gx + half_of(gx, True) + 1, nx - half_of(nx, True) - 1
            north, south = gz + half_of(gz, False) + 1, nz - half_of(nz, False) - 1
            w, d = east - west + 1, south - north + 1
            if w < 2 * LOT_DEPTH or d < 2 * LOT_DEPTH:
                continue
            if has((gx, gz), (nx, gz)):  # street on the north
                for px, pw in split(west, w):
                    add_lot(px, north, pw, LOT_DEPTH, 0)
            if has((gx, nz), (nx, nz)):  # south
                for px, pw in split(west, w):
                    add_lot(px, south - LOT_DEPTH + 1, pw, LOT_DEPTH, 2)
            mid0, mid1 = north + LOT_DEPTH, south - LOT_DEPTH
            if mid1 - mid0 + 1 >= LOT_FRONT:
                if has((gx, gz), (gx, nz)):  # west
                    for pz, pw in split(mid0, mid1 - mid0 + 1):
                        add_lot(west, pz, LOT_DEPTH, pw, 3)
                if has((nx, gz), (nx, nz)):  # east
                    for pz, pw in split(mid0, mid1 - mid0 + 1):
                        add_lot(east - LOT_DEPTH + 1, pz, LOT_DEPTH, pw, 1)

    # districts on a 16-block grid for "where am I"
    cell = 16
    gx_a, gz_a = min(lines_x) - 32, min(lines_z) - 32
    gw, gh = (max(lines_x) + 32 - gx_a) // cell + 1, (max(lines_z) + 32 - gz_a) // cell + 1
    rows = []
    for j in range(gh):
        row = ""
        for i in range(gw):
            x, z = gx_a + i * cell + cell // 2, gz_a + j * cell + cell // 2
            k = kind(x, z)
            row += "." if k in ("out", "sea") else str(DISTRICTS.index(district(x, z)))
        rows.append(row)

    px0, pz0 = plaza[0] + AVENUE_HALF + 1, plaza[1] + AVENUE_HALF + 1
    px1, pz1 = plaza[0] + PITCH - AVENUE_HALF - 1, plaza[1] + PITCH - AVENUE_HALF - 1
    plan = {
        "about": "Realm City street plan, made by city-map/streets.py",
        "street_half": STREET_HALF, "avenue_half": AVENUE_HALF,
        "spawn": [(px0 + px1) / 2 + 0.5, pz1 - 6 + 0.5, 180.0],
        "plaza": [px0, pz0, px1, pz1],
        "districts": DISTRICTS,
        "district_grid": {"x": gx_a, "z": gz_a, "cell": cell, "rows": rows},
        "streets": streets,
        "lots": lots,
    }
    os.makedirs(os.path.dirname(OUT), exist_ok=True)
    with open(OUT, "w") as f:
        json.dump(plan, f, separators=(",", ":"))

    # a picture to check it by
    s = 1
    img = np.zeros((len(zs), len(xs), 3), np.uint8)
    img[...] = (30, 60, 140)
    img[land] = (90, 150, 80)
    img[river] = (60, 120, 220)
    im = Image.fromarray(img)
    dr = ImageDraw.Draw(im)
    col = {"Downtown": (230, 90, 80), "The Docks": (150, 150, 170), "Old Town": (240, 170, 60), "Neon Beach": (240, 90, 200),
           "Ironworks": (130, 110, 90), "Palm Heights": (90, 200, 120), "Vista Hills": (170, 120, 240)}
    for lot in lots:
        dr.rectangle([lot["x"] - x0, lot["z"] - z0, lot["x"] + lot["sx"] - 1 - x0, lot["z"] + lot["sz"] - 1 - z0],
                     fill=col[lot["district"]])
    for st in streets:
        h = AVENUE_HALF if st["avenue"] else STREET_HALF
        (ax, az), (bx, bz) = st["a"], st["b"]
        dr.rectangle([min(ax, bx) - h - x0, min(az, bz) - h - z0, max(ax, bx) + h - x0, max(az, bz) + h - z0], fill=(60, 60, 60))
    dr.rectangle([px0 - x0, pz0 - z0, px1 - x0, pz1 - z0], fill=(240, 240, 240))
    for (x, z) in used:
        pass
    for x in lines_x:
        if any(st["a"][0] == x and st["b"][0] == x for st in streets):
            dr.text((x - x0 + 3, 2), name_x(x).split()[0], fill=(255, 255, 255))
    for z in lines_z:
        if any(st["a"][1] == z and st["b"][1] == z for st in streets):
            dr.text((2, z - z0 + 3), name_z(z).split()[0], fill=(255, 255, 255))
    im.save(os.path.join(HERE, "streets-plan.png"))
    by = {}
    for lot in lots:
        by.setdefault(lot["district"], 0)
        by[lot["district"]] += 1
    print(len(streets), "street pieces,", len(used), "junctions/ends,", len(lots), "lots:", by)


if __name__ == "__main__":
    main()
