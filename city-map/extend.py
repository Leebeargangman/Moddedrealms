"""Realm City 1.22: the plan for the bigger city and the nearby town, on empty land only.

The live city is hand-built now, so this never touches it: every new street, lot and building sits on ground
that has no player-placed blocks (checked against a scan of the live world) and stays clear of the live road
network and lots. The land round the city is not flat: the city sits in a basin at Y 68 and an escarpment climbs
60 blocks to a plateau (Y 125-135) about 450 blocks west of the centre. So:

  - Westgate: a new district at the foot of the escarpment, west of the ring road at Mill Circle, cut down to
    street level (Y 67) with a retaining wall where the hill rises behind it.
  - Highmoor: a small town on the plateau (street level Y 128), joined to Westgate by Moor Road, a highway that
    climbs the escarpment in two long legs and one hairpin (about a 1-in-10 climb, built with slab ramps).

Writes extension-1.22.json (streets with a street level each, lots, districts, bus stops, service spots) and a
picture of it over the live world for the owner to check.

    python3 extend.py SURFACE.pkl LIVE_DATA_DIR [--out extension-1.22.json] [--png proposal.png]

SURFACE.pkl is the top-block scan of the live world (made with minecraft-city/tools/roadscan.py's Surface);
LIVE_DATA_DIR holds the live plugin's roads.json and lots.json.
"""
import argparse
import json
import math
import pickle
import random

import numpy as np
from PIL import Image, ImageDraw

NATURAL = {"water", "grass_block", "podzol", "sand", "stone", "gravel", "dirt", "tall_seagrass", "kelp", "granite",
           "andesite", "diorite", "coal_ore", "iron_ore", "copper_ore", "air", "lava", "pumpkin", "bee_nest",
           "birch_log", "oak_log", "jungle_log", "spruce_wood", "oak_wood", "birch_wood"}
KINDS = {  # same as streets.py
    "street": {"half": 5, "lane": 1.7, "speed": 0.0},
    "avenue": {"half": 6, "lane": 1.7, "speed": 0.6},
    "highway": {"half": 9, "lane": 5.7, "speed": 0.85},
}
CITY_Y = 67     # the live city's street level (city.json roadY)
TOWN_Y = 128    # Highmoor's street level
MAX_GRADE = 0.125  # 1 in 8

# Districts: name, street level, the box its lots may use (x0, z0, x1, z1), lot sizes and what goes on them.
DISTRICTS = {
    "Westgate": {"y": CITY_Y, "box": (-1085, 880, -935, 1200),
                 "lots": [(22, 22, {"flats": 2, "office": 1, "shop": 1}), (16, 18, {"shop": 2, "cafe": 1, "restaurant": 1, "flats": 1}),
                          (13, 14, {"cafe": 1, "shop": 1, "home": 2})]},
    "Highmoor": {"y": TOWN_Y, "box": (-1500, 960, -1280, 1200),
                 "lots": [(18, 20, {"home": 3, "shop": 1}), (16, 18, {"shop": 2, "cafe": 1, "restaurant": 1, "bar": 1, "home": 2}),
                          (14, 16, {"home": 3})]},
}

# Streets: name, kind, district (sets the street level; the highway has its own climb), points.
STREETS = [
    # Westgate: an avenue from Mill Circle out to the foot of the hill, a loop of streets round it.
    ("Westgate Avenue", "avenue", "Westgate", [(-921, 1046), (-985, 1046), (-1050, 1046)]),
    ("Quarry Street", "street", "Westgate", [(-985, 900), (-985, 973), (-985, 1046), (-985, 1119), (-985, 1185)]),
    ("Kiln Street", "street", "Westgate", [(-1050, 900), (-1050, 973), (-1050, 1046), (-1050, 1119), (-1050, 1185)]),
    ("Chalk Lane", "street", "Westgate", [(-1050, 900), (-985, 900), (-945, 900)]),
    ("Flint Row", "street", "Westgate", [(-1050, 973), (-985, 973)]),
    ("Slate Row", "street", "Westgate", [(-1050, 1119), (-985, 1119)]),
    ("Lime Lane", "street", "Westgate", [(-1050, 1185), (-985, 1185), (-930, 1185)]),
    # Highmoor: a high street and a small grid.
    ("Highmoor High Street", "avenue", "Highmoor", [(-1290, 1080), (-1340, 1080), (-1395, 1080), (-1450, 1080), (-1495, 1080)]),
    ("Church Street", "street", "Highmoor", [(-1395, 970), (-1395, 1025), (-1395, 1080), (-1395, 1135), (-1395, 1190)]),
    ("Market Street", "street", "Highmoor", [(-1340, 1025), (-1340, 1080), (-1340, 1135)]),
    ("Mill Lane", "street", "Highmoor", [(-1450, 1025), (-1450, 1080), (-1450, 1135)]),
    ("Moor Close", "street", "Highmoor", [(-1450, 1025), (-1395, 1025), (-1340, 1025)]),
    ("Heath Row", "street", "Highmoor", [(-1450, 1135), (-1395, 1135), (-1340, 1135)]),
    # Moor Road: Westgate's west end, north-west up the hill face, a hairpin, south-west to the town.
    ("Moor Road", "highway", None, [(-1050, 1046), (-1075, 985), (-1105, 905), (-1130, 850), (-1160, 830), (-1185, 845),
                                    (-1205, 900), (-1235, 980), (-1260, 1050), (-1290, 1080)]),
]

BUS_STOPS = ["Westgate", "Highmoor", "Highmoor Church Street"]  # route 5: City Plaza, Westgate, Highmoor


def plen(pts):
    return sum(math.hypot(q[0] - p[0], q[1] - p[1]) for p, q in zip(pts, pts[1:]))


def seg_dist(x, z, p, q):
    dx, dz = q[0] - p[0], q[1] - p[1]
    l2 = dx * dx + dz * dz
    t = 0 if l2 == 0 else max(0, min(1, ((x - p[0]) * dx + (z - p[1]) * dz) / l2))
    return math.hypot(x - p[0] - dx * t, z - p[1] - dz * t)


class Live:
    def __init__(self, surface, data):
        d = pickle.load(open(surface, "rb"))
        self.x0, self.z0, self.x1, self.z1 = d["box"]
        names = d["names"]
        self.top = d["top"]
        self.block = d["block"]
        self.water = self.block == names.index("water")
        self.man = np.array([n not in NATURAL for n in names])[self.block]
        self.names = names
        g = json.load(open(f"{data}/roads.json"))["world"]
        self.nodes = g["nodes"]
        self.edges = g["edges"]
        self.lots = json.load(open(f"{data}/lots.json"))

    def h(self, x, z):
        return float(self.top[int(z) - self.z0, int(x) - self.x0])

    def area(self, x0, z0, x1, z1):
        sl = (slice(z0 - self.z0, z1 - self.z0 + 1), slice(x0 - self.x0, x1 - self.x0 + 1))
        return self.top[sl], self.water[sl], self.man[sl]

    def near_road(self, x, z, gap):
        for e in self.edges:
            a, b = self.nodes[str(e["a"])], self.nodes[str(e["b"])]
            if seg_dist(x, z, (a["x"], a["z"]), (b["x"], b["z"])) < gap:
                return True
        return False


def highway_profile(pts, y0, y1):
    """Street level along the highway: a straight climb from y0 to y1 (the ground is cut or filled to it)."""
    L = plen(pts)
    out, acc = [], 0.0
    for i, p in enumerate(pts):
        if i:
            acc += math.hypot(p[0] - pts[i - 1][0], p[1] - pts[i - 1][1])
        out.append(round(y0 + (y1 - y0) * acc / L, 2))
    return out, (y1 - y0) / L


def footprint_hits(streets, x, z, sx, sz, gap):
    for s in streets:
        half = KINDS[s["kind"]]["half"] + gap
        for p, q in zip(s["pts"], s["pts"][1:]):
            # the lot's nearest point to the segment
            for cx, cz in ((x, z), (x + sx, z), (x, z + sz), (x + sx, z + sz), (x + sx / 2, z + sz / 2),
                           (x + sx / 2, z), (x + sx / 2, z + sz), (x, z + sz / 2), (x + sx, z + sz / 2)):
                if seg_dist(cx, cz, p, q) < half:
                    return True
    return False


def overlaps(a, b, gap=1):
    return not (a[0] + a[2] + gap <= b[0] or b[0] + b[2] + gap <= a[0] or a[1] + a[3] + gap <= b[1] or b[1] + b[3] + gap <= a[1])


def pack_lots(live, streets, rnd):
    lots, problems = [], []
    taken = [(l["x"], l["z"], l["sx"], l["sz"]) for l in live.lots]
    for s in streets:
        if s["district"] is None:
            continue
        dist = DISTRICTS[s["district"]]
        bx0, bz0, bx1, bz1 = dist["box"]
        half = KINDS[s["kind"]]["half"]
        for p, q in zip(s["pts"], s["pts"][1:]):
            L = math.hypot(q[0] - p[0], q[1] - p[1])
            ux, uz = (q[0] - p[0]) / L, (q[1] - p[1]) / L
            if abs(ux) < 0.95 and abs(uz) < 0.95:  # lots only along grid-aligned pieces
                continue
            for side in (-1, 1):
                nx, nz = -uz * side, ux * side  # outward normal
                t = 12.0
                while t < L - 12:
                    placed = False
                    for fw, dp, mix in dist["lots"]:
                        if t + fw > L - 10:
                            continue
                        # the lot's corner: along the street t, out from the middle by half + 1
                        ax, az = p[0] + ux * t + nx * (half + 1), p[1] + uz * t + nz * (half + 1)
                        bx, bz = ax + ux * fw + nx * dp, az + uz * fw + nz * dp
                        x, z = int(math.floor(min(ax, bx))), int(math.floor(min(az, bz)))
                        sx, sz = int(round(abs(bx - ax))), int(round(abs(bz - az)))
                        box = (x, z, sx, sz)
                        if x < bx0 or z < bz0 or x + sx > bx1 or z + sz > bz1:
                            continue
                        if any(overlaps(box, o) for o in taken):
                            continue
                        if footprint_hits(streets, x, z, sx, sz, 0.5):
                            continue
                        top, water, man = live.area(x - 2, z - 2, x + sx + 2, z + sz + 2)
                        if water.any() or man.any() or np.isnan(top).any():
                            continue
                        if live.near_road(x + sx / 2, z + sz / 2, max(sx, sz) / 2 + 8):
                            continue
                        kind = rnd.choices(list(mix), weights=list(mix.values()))[0]
                        # which side faces the street: 0 north (-z), 1 east, 2 south, 3 west
                        front = {(0, -1): 0, (1, 0): 1, (0, 1): 2, (-1, 0): 3}[(round(-nx), round(-nz))]
                        cut = float(np.nanmax(top)) - dist["y"] - 1
                        lots.append({"x": x, "z": z, "sx": sx, "sz": sz, "front": front, "type": kind,
                                     "district": s["district"], "y": dist["y"], "cut": round(max(0.0, cut), 1)})
                        taken.append(box)
                        t += fw + 2
                        placed = True
                        break
                    if not placed:
                        t += 4
    return lots


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("surface")
    ap.add_argument("data")
    ap.add_argument("--out", default="extension-1.22.json")
    ap.add_argument("--png", default="proposal-1.22.png")
    a = ap.parse_args()
    live = Live(a.surface, a.data)
    rnd = random.Random(20261219)
    streets, report = [], []
    for name, kind, district, pts in STREETS:
        s = {"name": name, "kind": kind, "district": district, "pts": [list(p) for p in pts], **KINDS[kind]}
        if district:
            s["y"] = [DISTRICTS[district]["y"]] * len(pts)
        else:
            s["y"], grade = highway_profile(pts, CITY_Y, TOWN_Y)
            report.append(f"{name}: {plen(pts):.0f} blocks, climbs {TOWN_Y - CITY_Y} at 1 in {1 / grade:.1f}"
                          + ("  (TOO STEEP)" if grade > MAX_GRADE else ""))
        # cut and fill along the street
        hs = []
        for p, q, ya, yb in zip(s["pts"], s["pts"][1:], s["y"], s["y"][1:]):
            n = max(1, int(math.hypot(q[0] - p[0], q[1] - p[1]) / 4))
            for i in range(n + 1):
                f = i / n
                x, z, y = p[0] + (q[0] - p[0]) * f, p[1] + (q[1] - p[1]) * f, ya + (yb - ya) * f
                g = live.h(x, z)
                if not math.isnan(g):
                    hs.append(g - 1 - y)
        hs = np.array(hs)
        # empty land: no player-placed blocks under the street (the joins onto the live roads excepted)
        hits = 0
        for p, q in zip(s["pts"], s["pts"][1:]):
            n = max(1, int(math.hypot(q[0] - p[0], q[1] - p[1])))
            for i in range(n + 1):
                x, z = p[0] + (q[0] - p[0]) * i / n, p[1] + (q[1] - p[1]) * i / n
                if live.near_road(x, z, 14):
                    continue
                _, _, man = live.area(int(x) - s["half"], int(z) - s["half"], int(x) + s["half"], int(z) + s["half"])
                hits += int(man.any())
        s["cut_max"], s["fill_max"] = round(float(hs.max()), 1), round(float(-hs.min()), 1)
        report.append(f"{name} ({kind}, {plen(pts):.0f} blocks): cut up to {max(0, hs.max()):.0f}, fill up to {max(0, -hs.min()):.0f}"
                      + (f", {hits} spots over built blocks" if hits else ""))
        streets.append(s)
    lots = pack_lots(live, streets, rnd)
    counts = {}
    for l in lots:
        counts.setdefault(l["district"], {}).setdefault(l["type"], 0)
        counts[l["district"]][l["type"]] += 1
    for d, c in counts.items():
        report.append(f"{d}: {sum(c.values())} lots " + ", ".join(f"{k} {v}" for k, v in sorted(c.items())))
    out = {"about": "Realm City 1.22 extension, made by city-map/extend.py. Empty land only.", "format": 1,
           "districts": {k: {"y": v["y"], "box": v["box"]} for k, v in DISTRICTS.items()},
           "streets": streets, "lots": lots,
           "joins": [{"street": "Westgate Avenue", "to": "Mill Circle"}],
           "bus_route": ["City Plaza", "Westgate", "Highmoor"],
           "services": {"jail": "Westgate", "prison": "Highmoor"}}
    json.dump(out, open(a.out, "w"), indent=1)
    draw(live, streets, lots, a.png)
    print("\n".join(report))


def draw(live, streets, lots, path):
    X0, Z0, X1, Z1 = -1560, 760, -480, 1500
    top, water, man = live.area(X0, Z0, X1, Z1)
    t = np.nan_to_num(top, nan=0)
    v = np.clip((t - 60) * 2.2 + 40, 0, 255).astype(np.uint8)
    img = np.stack([v * 0.55, v * 0.75, v * 0.45], -1).astype(np.uint8)
    img[water] = (50, 95, 190)
    img[man] = (200, 200, 200)
    S = 2
    im = Image.fromarray(img).resize(((X1 - X0 + 1) * S, (Z1 - Z0 + 1) * S), Image.NEAREST)
    dr = ImageDraw.Draw(im)
    P = lambda x, z: ((x - X0) * S, (z - Z0) * S)
    for e in live.edges:
        a, b = live.nodes[str(e["a"])], live.nodes[str(e["b"])]
        dr.line([P(a["x"], a["z"]), P(b["x"], b["z"])], fill=(255, 220, 0), width=3)
    for l in live.lots:
        dr.rectangle([P(l["x"], l["z"]), P(l["x"] + l["sx"], l["z"] + l["sz"])], outline=(150, 150, 150))
    colours = {"Westgate": (255, 140, 60), "Highmoor": (255, 90, 200)}
    for name, d in DISTRICTS.items():
        x0, z0, x1, z1 = d["box"]
        dr.rectangle([P(x0, z0), P(x1, z1)], outline=colours[name], width=2)
        dr.text((P(x0, z0)[0] + 4, P(x0, z0)[1] + 4), f"{name} (street level Y {d['y']})", fill=colours[name])
    for s in streets:
        w = (KINDS[s["kind"]]["half"] * 2 + 1) * S
        col = (255, 60, 60) if s["kind"] == "highway" else (255, 255, 255)
        dr.line([P(*p) for p in s["pts"]], fill=col, width=w, joint="curve")
    for l in lots:
        dr.rectangle([P(l["x"], l["z"]), P(l["x"] + l["sx"], l["z"] + l["sz"])], outline=colours[l["district"]], width=2)
        dr.text((P(l["x"], l["z"])[0] + 3, P(l["x"], l["z"])[1] + 3), l["type"][:4], fill=(0, 0, 0))
    hw = next(s for s in streets if s["kind"] == "highway")
    for p, y in list(zip(hw["pts"], hw["y"]))[::3]:
        dr.text((P(*p)[0] + 12, P(*p)[1]), f"Y {y:.0f}", fill=(255, 255, 255))
    for x in range((X0 // 100 + 1) * 100, X1, 100):
        dr.text((P(x, Z0)[0] + 2, 2), str(x), fill=(255, 255, 255))
    for z in range((Z0 // 100 + 1) * 100, Z1, 100):
        dr.text((2, P(X0, z)[1] + 2), str(z), fill=(255, 255, 255))
    dr.text((10, im.height - 60), "Yellow: live roads (untouched). Grey boxes: live lots. Light grey: built blocks.\n"
            "White: new streets. Red: Moor Road (highway). Coloured boxes: new lots. Darker = lower ground.",
            fill=(255, 255, 255))
    im.save(path)


if __name__ == "__main__":
    main()
