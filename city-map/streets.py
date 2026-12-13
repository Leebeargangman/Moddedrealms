"""The Realm City street plan, version 2: no longer one grid. Downtown keeps a grid of avenues (with a boulevard and
two diagonal parkways meeting it at roundabouts), drives follow both banks of the river, five bridges cross it, Old
Town's winding streets spread out from a roundabout square, a palm-lined parade follows the Neon Beach coast, the
suburbs get curving crescents, and a ring road (a dual carriageway, two lanes each way) goes round the whole city
with roundabout junctions. It uses the same terrain function that made the map, so it knows exactly where the land,
river and sea are.

Writes ../minecraft-city/plugin/src/main/resources/city/plan.json (format 2: every street is a line of points, any
direction); the plugin builds it with /city build (roads, kerbs, pavements, medians with palms, bridges, lamps,
street signs, roundabouts, the NPC road network, the lots and spawn) and /design generate puts buildings on the
lots. Also draws streets-plan.png.

    python3 streets.py
"""
import json
import math
import os
import random

import numpy as np
from PIL import Image, ImageDraw

import make_map as m

HERE = os.path.dirname(os.path.abspath(__file__))
OUT = os.path.join(HERE, "..", "minecraft-city", "plugin", "src", "main", "resources", "city", "plan.json")

X0, Z0, X1, Z1 = -1000, 500, -100, 1400  # the area the plan covers
FLAT = 400            # stay where the ground is flat (the map is flat within 420 of the city centre)
CENTRE = (-550, 950)  # the city centre (make_map.CITY)
RING = 365            # the ring road's radius round the centre
MAX_BRIDGE = 48       # longest river crossing
MIN_PIECE = 26        # shortest street between two junctions
PLAZA = (-591, 894, -541, 944)  # the spawn plaza (unchanged from plan 1)
SPAWN = (-565.5, 938.5, 180.0)

# Street kinds. half: from the middle to the outside of the pavement. lane: how far right of the middle NPC cars
# drive. speed: NPC speed limit in blocks per tick (0 = the plugin's default).
KINDS = {
    "street": {"half": 5, "lane": 1.7, "speed": 0.0},      # 7-wide road, kerb, 1 pavement
    "avenue": {"half": 6, "lane": 1.7, "speed": 0.6},      # 7-wide road, kerb, 2 pavement
    "boulevard": {"half": 9, "lane": 3.5, "speed": 0.6},   # 3-wide planted median, 4-wide road each way, 3 pavement
    "highway": {"half": 9, "lane": 5.7, "speed": 0.85},    # barrier, two 3.5 lanes each way, hard shoulder, verge
    "ring": {"half": 4, "lane": 0.0, "speed": 0.32},       # a roundabout's carriageway, one way (anticlockwise)
}
RANK = {"ring": 5, "highway": 4, "boulevard": 3, "avenue": 2, "street": 1}

DISTRICTS = ["Downtown", "The Docks", "Old Town", "Neon Beach", "Ironworks", "Palm Heights", "Vista Hills"]
# lot sizes per district (frontage, depth), biggest first, and what goes on each size
LOT_SIZES = {
    "Downtown": [(30, 30, "big"), (22, 22, "big"), (16, 18, "mid"), (13, 14, "small")],
    "The Docks": [(28, 24, "big"), (16, 18, "mid")],
    "Old Town": [(16, 18, "mid"), (13, 14, "small")],
    "Neon Beach": [(26, 26, "big"), (16, 18, "mid"), (13, 14, "small")],
    "Ironworks": [(28, 24, "big"), (16, 18, "mid")],
    "Palm Heights": [(18, 20, "home"), (14, 16, "home")],
    "Vista Hills": [(18, 20, "home"), (14, 16, "home")],
}
LOT_TYPES = {
    "big": {"Downtown": {"office": 4, "hotel": 1, "flats": 2}, "The Docks": {"office": 1, "flats": 2, "shop": 1},
            "Neon Beach": {"hotel": 3, "flats": 1}, "Ironworks": {"flats": 1, "office": 1}},
    "mid": {"Downtown": {"shop": 3, "cafe": 2, "restaurant": 2, "bar": 1, "flats": 2},
            "The Docks": {"shop": 2, "bar": 2, "restaurant": 2, "flats": 1},
            "Old Town": {"home": 4, "flats": 2, "cafe": 1, "shop": 1, "restaurant": 1},
            "Neon Beach": {"bar": 2, "restaurant": 2, "cafe": 1, "shop": 1, "flats": 1},
            "Ironworks": {"shop": 2, "home": 1, "flats": 1}},
    "small": {"Downtown": {"cafe": 2, "shop": 2}, "Old Town": {"home": 5, "cafe": 1, "shop": 1},
              "Neon Beach": {"cafe": 1, "shop": 1, "home": 1}},
    "home": {"Palm Heights": {"home": 1}, "Vista Hills": {"home": 1}},
}


# ---------------------------------------------------------------------------------------------- terrain

class Terrain:
    def __init__(self):
        xs, zs = np.arange(X0, X1 + 1), np.arange(Z0, Z1 + 1)
        X, Z = np.meshgrid(xs, zs)
        t = m.terrain_at(X.astype(float), Z.astype(float))
        self.land, self.river, self.dc = t["land"], t["river"], t["city"]
        self.north, self.south = {}, {}
        for x in range(X0, X1 + 1):
            col = np.where(self.river[:, x - X0])[0]
            if len(col):
                self.north[x], self.south[x] = Z0 + col.min(), Z0 + col.max()

    def kind(self, x, z):
        ix, iz = int(round(x)) - X0, int(round(z)) - Z0
        if not (0 <= ix <= X1 - X0 and 0 <= iz <= Z1 - Z0) or self.dc[iz, ix] > FLAT:
            return "out"
        if self.river[iz, ix]:
            return "river"
        return "land" if self.land[iz, ix] else "sea"

    def bank(self, x, side):
        """The river's edge at x (side -1 north, +1 south), smoothed over 60 blocks."""
        src = self.north if side < 0 else self.south
        vals = [src[k] for k in range(int(x) - 30, int(x) + 31) if k in src]
        return sum(vals) / len(vals)

    def coast(self, z):
        """The east-most land at row z, smoothed over 80 blocks."""
        out = []
        for zz in range(int(z) - 40, int(z) + 41, 4):
            iz = zz - Z0
            if 0 <= iz <= Z1 - Z0:
                row = np.where(self.land[iz, :] | self.river[iz, :])[0]
                if len(row):
                    out.append(X0 + row.max())
        return sum(out) / len(out)


# ---------------------------------------------------------------------------------------------- geometry

def seglen(p, q):
    return math.hypot(q[0] - p[0], q[1] - p[1])


def plen(pts):
    return sum(seglen(p, q) for p, q in zip(pts, pts[1:]))


def at_len(pts, s):
    """The point s blocks along a polyline, and the direction there."""
    for p, q in zip(pts, pts[1:]):
        L = seglen(p, q)
        if s <= L or q is pts[-1]:
            f = 0 if L == 0 else max(0.0, min(1.0, s / L))
            return (p[0] + (q[0] - p[0]) * f, p[1] + (q[1] - p[1]) * f), ((q[0] - p[0]) / max(L, 1e-9), (q[1] - p[1]) / max(L, 1e-9))
        s -= L
    return pts[-1], (0.0, 0.0)


def sub(pts, s0, s1):
    """The part of a polyline from s0 to s1 blocks along it."""
    out, acc = [], 0.0
    out.append(at_len(pts, s0)[0])
    for p, q in zip(pts, pts[1:]):
        acc += seglen(p, q)
        if s0 < acc < s1:
            out.append(q)
    end = at_len(pts, s1)[0]
    if seglen(out[-1], end) > 1e-6:
        out.append(end)
    return out


def resample(pts, step):
    L = plen(pts)
    n = max(1, int(math.ceil(L / step)))
    return [at_len(pts, L * i / n)[0] for i in range(n + 1)]


def bezier(p0, c, p1, n=None):
    if n is None:
        n = max(2, int((seglen(p0, c) + seglen(c, p1)) / 9))
    return [((1 - t) ** 2 * p0[0] + 2 * (1 - t) * t * c[0] + t * t * p1[0],
             (1 - t) ** 2 * p0[1] + 2 * (1 - t) * t * c[1] + t * t * p1[1]) for t in (i / n for i in range(n + 1))]


def bend(p0, p1, amount):
    """A gentle curve from p0 to p1: the middle pushed sideways by amount x the length."""
    mx, mz = (p0[0] + p1[0]) / 2, (p0[1] + p1[1]) / 2
    L = seglen(p0, p1)
    nx, nz = -(p1[1] - p0[1]) / L, (p1[0] - p0[0]) / L
    return bezier(p0, (mx + nx * L * amount, mz + nz * L * amount), p1)


def arc(c, r, a0, a1, step=12.0):
    """Points round a circle from angle a0 to a1 (degrees; x = cos, z = sin)."""
    n = max(2, int(abs(a1 - a0) * math.pi / 180 * r / step))
    return [(c[0] + r * math.cos(math.radians(a0 + (a1 - a0) * i / n)), c[1] + r * math.sin(math.radians(a0 + (a1 - a0) * i / n)))
            for i in range(n + 1)]


def seg_x(p, q, r, s, eps=1e-9):
    """Where segments pq and rs cross: (t along pq, u along rs) or None."""
    d1x, d1z, d2x, d2z = q[0] - p[0], q[1] - p[1], s[0] - r[0], s[1] - r[1]
    den = d1x * d2z - d1z * d2x
    if abs(den) < eps:
        return None
    t = ((r[0] - p[0]) * d2z - (r[1] - p[1]) * d2x) / den
    u = ((r[0] - p[0]) * d1z - (r[1] - p[1]) * d1x) / den
    if -1e-7 <= t <= 1 + 1e-7 and -1e-7 <= u <= 1 + 1e-7:
        return t, u
    return None


def crossings(a, b):
    """Every place polyline a crosses polyline b, as distances along a (sorted)."""
    out, sa = [], 0.0
    for p, q in zip(a, a[1:]):
        for r, s in zip(b, b[1:]):
            x = seg_x(p, q, r, s)
            if x:
                out.append(sa + x[0] * seglen(p, q))
        sa += seglen(p, q)
    return sorted(out)


def dist_point_poly(pt, pts):
    best = 1e18
    for p, q in zip(pts, pts[1:]):
        dx, dz = q[0] - p[0], q[1] - p[1]
        L2 = dx * dx + dz * dz
        t = 0 if L2 == 0 else max(0, min(1, ((pt[0] - p[0]) * dx + (pt[1] - p[1]) * dz) / L2))
        best = min(best, math.hypot(pt[0] - p[0] - dx * t, pt[1] - p[1] - dz * t))
    return best


class Road:
    def __init__(self, name, kind, pts, bridge=False):
        self.name, self.kind, self.pts, self.bridge = name, kind, [(float(x), float(z)) for x, z in pts], bridge
        self.oneway, self.ring = False, 0

    def __repr__(self):
        return f"{self.name} ({self.kind}, {plen(self.pts):.0f})"


def clip(road, barriers, keep):
    """Cuts a road where it crosses any of the barrier roads and keeps the piece nearest the point keep."""
    cuts = sorted(set(c for b in barriers for c in crossings(road.pts, b.pts)))
    L = plen(road.pts)
    bounds = [0.0] + [c for c in cuts if 0.5 < c < L - 0.5] + [L]
    best, bd = None, 1e18
    for s0, s1 in zip(bounds, bounds[1:]):
        piece = sub(road.pts, s0, s1)
        d = dist_point_poly(keep, piece)
        if d < bd:
            best, bd = piece, d
    road.pts = best
    return road


# ---------------------------------------------------------------------------------------------- the roads

def design(T):
    """Every road of the plan as a line of points, and the roundabouts."""
    C = CENTRE

    def ring_at(deg):
        return (C[0] + RING * math.cos(math.radians(deg)), C[1] + RING * math.sin(math.radians(deg)))

    def ring_deg_at_z(z, west=True):
        s = (z - C[1]) / RING
        a = math.degrees(math.asin(max(-1, min(1, s))))
        return 180 - a if west else a

    circles = []

    def circle(name, p, r):
        circles.append({"name": name, "x": p[0], "z": p[1], "r": r})
        return p

    north_c = circle("North Circle", ring_at(270), 18)
    sunset_c = circle("Sunset Circle", ring_at(ring_deg_at_z(695)), 18)
    market_c = circle("Market Circle", ring_at(ring_deg_at_z(759)), 18)
    mill_c = circle("Mill Circle", ring_at(165), 18)
    chapel_c = circle("Chapel Circle", ring_at(125), 18)
    south_c = circle("South Circle", ring_at(90), 18)
    elm_c = circle("Elm Circle", (-726, 759), 14)
    foundry_c = circle("Foundry Circle", (-662, 823), 14)
    ivy_c = circle("Ivy Circle", (-470, 823), 14)
    juniper_c = circle("Juniper Circle", (-406, 759), 14)
    harbour_c = circle("Harbour Circle", (-332, 992), 14)
    beach_c = circle("Beach Circle", (-382, 1082), 14)
    square = circle("Old Town Square", (-690, 1135), 18)

    roads = []

    def road(name, kind, pts, bridge=False):
        r = Road(name, kind, pts, bridge)
        roads.append(r)
        return r

    # the ring road: round the west of the city from North Circle to South Circle, over the river
    road("Ring Road", "highway", arc(C, RING, 270, 90, 12), bridge=True)
    # the coast: Quay Road down the Docks, the Harbour Bridge over the river mouth, Coral Parade along Neon Beach
    quay = [(T.coast(z) - 32, z) for z in range(640, 961, 16)]
    quay_r = road("Quay Road", "avenue", [north_c] + bezier(north_c, (-470, 610), quay[0], 6)[1:-1] + quay + [harbour_c])
    road("Harbour Bridge", "avenue", [harbour_c, beach_c], bridge=True)
    coral = [(T.coast(z) - 36, z) for z in range(1110, 1271, 16)]
    road("Coral Parade", "boulevard", [beach_c] + coral + bezier(coral[-1], (T.coast(1300) - 40, 1310), south_c, 5)[1:])
    # the river drives, 9 blocks back from each bank
    rdw = [(x, T.bank(x, -1) - 9) for x in range(-598, -841, -12)]
    river_w = road("River Drive", "avenue", rdw + bezier(rdw[-1], (-858, 790), market_c, 5)[1:])
    rde = [(x, T.bank(x, -1) - 9) for x in range(-534, -369, 12)]
    river_e = road("River Drive", "avenue", rde + [harbour_c])
    sbk = [(x, T.bank(x, 1) + 9) for x in range(-402, -853, -12)]
    southbank = road("Southbank Road", "avenue", bezier(beach_c, (-392, 1058), sbk[0], 3)[:-1] + sbk)
    vista = road("Vista Crescent", "street", [sbk[-1]] + bezier(sbk[-1], (-884, 900), (-872, 975), 7)[1:] + bezier((-872, 975), (-866, 1030), mill_c, 6)[1:])

    # downtown: the grid north of the river
    road("Sunset Road", "avenue", [sunset_c, (-300, 695)])
    clip(roads[-1], [quay_r], (-600, 695))
    road("Market Boulevard", "boulevard", [market_c, elm_c, juniper_c, (-300, 759)])
    clip(roads[-1], [quay_r], (-600, 759))
    road("Union Avenue", "avenue", [(-790, 823), foundry_c, ivy_c, (-300, 823)])
    clip(roads[-1], [quay_r], (-600, 823))
    road("Station Avenue", "avenue", [(-662, 887), (-300, 887)])
    clip(roads[-1], [quay_r], (-600, 887))
    road("Drover Street", "street", [(-790, 759), (-790, 823)])
    road("Elm Street", "street", [(-726, 695), elm_c, (-726, 1000)], bridge=True)
    clip(roads[-1], [southbank], (-726, 800))
    road("Foundry Street", "street", [(-662, 695), foundry_c, (-662, 1000)])
    clip(roads[-1], [river_w], (-662, 800))
    road("Granite Avenue", "avenue", [(-598, 695), (-598, 1000)], bridge=True)
    clip(roads[-1], [southbank], (-598, 800))
    road("Harbour Avenue", "avenue", [(-534, 695), (-534, rde[0][1])])
    road("Ivy Street", "street", [(-470, 695), ivy_c, (-470, 1060)], bridge=True)
    clip(roads[-1], [southbank], (-470, 800))
    road("Juniper Street", "street", [juniper_c, (-406, 1060)])
    clip(roads[-1], [river_e], (-406, 800))
    road("Liberty Parkway", "boulevard", [elm_c, foundry_c])
    road("Harbour Parkway", "boulevard", [ivy_c, juniper_c, (-300, 653)])
    clip(roads[-1], [quay_r], (-430, 790))

    # Palm Heights: curving streets between the ring road and Sunset Road
    palm = road("Palm Drive", "avenue", bend(north_c, (-534, 695), 0.08))
    p_orchid = at_len(palm.pts, plen(palm.pts) * 0.42)[0]
    orchid = road("Orchid Crescent", "street", bezier(p_orchid, (-650, 590), (-726, 695)))
    road("Laurel Way", "street", bend((-662, 695), at_len(orchid.pts, plen(orchid.pts) * 0.62)[0], -0.12))
    road("Bayview Road", "street", bend(at_len(palm.pts, plen(palm.pts) * 0.7)[0], (-380, 640), 0.1))
    clip(roads[-1], [quay_r], (-470, 650))

    # Old Town: winding streets out of the square
    gran_s = [r for r in roads if r.name == "Granite Avenue"][0].pts[-1]
    elm_s = [r for r in roads if r.name == "Elm Street"][0].pts[-1]
    ivy_s = [r for r in roads if r.name == "Ivy Street"][0].pts[-1]
    road("Granite Avenue", "avenue", bend(gran_s, square, -0.12))
    road("Elm Street", "street", bend(elm_s, square, 0.1))
    road("Mill Road", "avenue", bend(square, mill_c, 0.1))
    road("Chapel Road", "street", bend(square, chapel_c, -0.12))
    road("Quarry Road", "avenue", bend(square, south_c, 0.1))
    neon = road("Neon Avenue", "avenue", bezier(ivy_s, (-468, 1190), south_c))
    road("Bay Road", "street", bend(square, (-420, 1150), -0.06))
    clip(roads[-1], [neon], (-600, 1140))
    road("Lantern Row", "street", arc(square, 74, 0, 360, 10))
    road("Willow Walk", "street", arc(square, 136, 165, 450, 11))  # not on the side where the ring road passes close
    # Neon Beach: streets from Neon Avenue to the sea front
    coral_r = [r for r in roads if r.name == "Coral Parade"][0]
    for z, name in ((1112, "Surf Street"), (1186, "Palm Street"), (1252, "Marina Street")):
        road(name, "street", [(-640, z), (-300, z + 4)])
        clip(roads[-1], [coral_r, neon], (-445, z))
    # Vista Hills
    elm_r = [r for r in roads if r.name == "Elm Street"][-1]
    road("Hillside Drive", "street", bend((-905, 980), (-640, 1050), 0.08))
    clip(roads[-1], [vista, elm_r], (-800, 1010))
    return roads, circles


# ---------------------------------------------------------------------------------------------- the network

def network(T, roads, circles):
    """Turns the roads into a network: cut where they meet water they can't bridge and round each roundabout,
    split wherever two cross, drop short pieces and dead ends. Returns pieces (roads between junctions)."""
    # water and the edge of the flat ground
    out = []
    for r in roads:
        L = plen(r.pts)
        n = max(2, int(L))
        ok, run = [], 0
        h = KINDS[r.kind]["half"]
        for i in range(n + 1):
            p, d = at_len(r.pts, L * i / n)
            nx, nz = -d[1], d[0]
            ks = {T.kind(p[0] + nx * s, p[1] + nz * s) for s in (-h, 0, h)}
            bad = "sea" in ks or "out" in ks
            if "river" in ks:
                run += L / n
                bad = bad or not r.bridge or run > MAX_BRIDGE
            else:
                run = 0
            ok.append(not bad)
        i = 0
        while i <= n:
            if not ok[i]:
                i += 1
                continue
            j = i
            while j + 1 <= n and ok[j + 1]:
                j += 1
            if j > i:
                piece = Road(r.name, r.kind, sub(r.pts, L * i / n, L * j / n), r.bridge)
                if plen(piece.pts) > 4:
                    out.append(piece)
            i = j + 1
    roads = out

    # roundabouts: cut each road that reaches one at its radius; the ring joins the cut ends
    rings = []
    for ci, c in enumerate(circles):
        ctr, R = (c["x"], c["z"]), c["r"]
        entries = []
        new = []
        for r in roads:
            pts = r.pts
            if min(math.hypot(p[0] - ctr[0], p[1] - ctr[1]) for p in resample(pts, 2)) > R:
                new.append(r)
                continue
            # crossings of the circle along the road
            L, n = plen(pts), max(4, int(plen(pts) * 2))
            inside = [math.hypot(at_len(pts, L * i / n)[0][0] - ctr[0], at_len(pts, L * i / n)[0][1] - ctr[1]) < R for i in range(n + 1)]
            i = 0
            while i <= n:
                if inside[i]:
                    i += 1
                    continue
                j = i
                while j + 1 <= n and not inside[j + 1]:
                    j += 1
                s0, s1 = L * i / n, L * j / n
                # move the ends that touch the circle exactly onto it
                def onto(s, step):
                    lo, hi = s, s + step
                    for _ in range(40):
                        mid = (lo + hi) / 2
                        p = at_len(pts, mid)[0]
                        if math.hypot(p[0] - ctr[0], p[1] - ctr[1]) >= R:
                            lo = mid
                        else:
                            hi = mid
                    return lo
                if i > 0:
                    s0 = onto(s0, -L / n)
                if j < n:
                    s1 = onto(s1, L / n)
                if s1 - s0 > 3:
                    piece = Road(r.name, r.kind, sub(pts, s0, s1), r.bridge)
                    for end, s in ((piece.pts[0], s0), (piece.pts[-1], s1)):
                        if abs(math.hypot(end[0] - ctr[0], end[1] - ctr[1]) - R) < 0.6:
                            a = math.degrees(math.atan2(end[1] - ctr[1], end[0] - ctr[0])) % 360
                            snapped = (ctr[0] + R * math.cos(math.radians(a)), ctr[1] + R * math.sin(math.radians(a)))
                            if end is piece.pts[0]:
                                piece.pts[0] = snapped
                            else:
                                piece.pts[-1] = snapped
                            entries.append(a)
                    new.append(piece)
                i = j + 1
        roads = new
        # the ring: anticlockwise on the map (angle going down), joined at every entry, points every 8 blocks
        entries = sorted(set(round(a, 4) for a in entries), reverse=True)
        if len(entries) < 2:
            print("roundabout with fewer than two roads:", c["name"])
            continue
        for k, a0 in enumerate(entries):
            a1 = entries[(k + 1) % len(entries)]
            if a1 >= a0:
                a1 -= 360
            seg = arc(ctr, R, a0, a1, 7)
            rr = Road(c["name"], "ring", seg)
            rr.oneway, rr.ring = True, ci + 1
            rings.append(rr)
    roads = roads + rings

    # split every road wherever another crosses it or ends on it
    def key(p):
        return (round(p[0] * 4) / 4, round(p[1] * 4) / 4)

    cuts = {i: [] for i in range(len(roads))}
    for i in range(len(roads)):
        for j in range(i + 1, len(roads)):
            a, b = roads[i], roads[j]
            if a.ring and b.ring:
                continue
            sa = 0.0
            for p, q in zip(a.pts, a.pts[1:]):
                sb = 0.0
                for r_, s_ in zip(b.pts, b.pts[1:]):
                    x = seg_x(p, q, r_, s_)
                    if x:
                        cuts[i].append(sa + x[0] * seglen(p, q))
                        cuts[j].append(sb + x[1] * seglen(r_, s_))
                    sb += seglen(r_, s_)
                sa += seglen(p, q)
        # ends lying on another road (T junctions the intersection test can miss by a hair)
    for i, a in enumerate(roads):
        for end in (a.pts[0], a.pts[-1]):
            for j, b in enumerate(roads):
                if j == i:
                    continue
                sb = 0.0
                for r_, s_ in zip(b.pts, b.pts[1:]):
                    dx, dz = s_[0] - r_[0], s_[1] - r_[1]
                    L2 = dx * dx + dz * dz
                    t = 0 if L2 == 0 else max(0, min(1, ((end[0] - r_[0]) * dx + (end[1] - r_[1]) * dz) / L2))
                    if math.hypot(end[0] - r_[0] - dx * t, end[1] - r_[1] - dz * t) < 0.75:
                        cuts[j].append(sb + t * math.sqrt(L2))
                    sb += math.sqrt(L2)
    pieces = []
    for i, r in enumerate(roads):
        L = plen(r.pts)
        bounds = sorted(set([0.0, L] + [round(c, 3) for c in cuts[i] if 0.05 < c < L - 0.05]))
        merged = [bounds[0]]
        for b in bounds[1:]:
            if b - merged[-1] > 0.3:
                merged.append(b)
        merged[-1] = L
        for s0, s1 in zip(merged, merged[1:]):
            p = Road(r.name, r.kind, sub(r.pts, s0, s1), r.bridge)
            p.oneway, p.ring = r.oneway, r.ring
            pieces.append(p)

    # nodes: piece ends closer than 2 blocks are one junction
    nodes = []

    def node_of(p):
        for k, q in enumerate(nodes):
            if math.hypot(p[0] - q[0], p[1] - q[1]) < 2.0:
                return k
        nodes.append(p)
        return len(nodes) - 1

    for p in pieces:
        p.a, p.b = node_of(p.pts[0]), node_of(p.pts[-1])
        p.pts[0], p.pts[-1] = nodes[p.a], nodes[p.b]
    pieces = [p for p in pieces if p.a != p.b or p.ring]

    ring_nodes = {p.a for p in pieces if p.ring} | {p.b for p in pieces if p.ring}
    on_highway = {}
    for p in pieces:
        if p.kind == "highway":
            for n in (p.a, p.b):
                on_highway[n] = on_highway.get(n, 0) + 1
    for n, c in on_highway.items():
        if n in ring_nodes:
            continue
        for p in [q for q in pieces if n in (q.a, q.b) and q.kind != "highway"]:
            print("dropped a street that met the ring road away from a roundabout:", p)
            pieces.remove(p)

    def degree():
        d = {}
        for p in pieces:
            d[p.a] = d.get(p.a, 0) + 1
            d[p.b] = d.get(p.b, 0) + 1
        return d

    def connected_without(skip):
        adj = {}
        for p in pieces:
            if p is skip:
                continue
            adj.setdefault(p.a, set()).add(p.b)
            adj.setdefault(p.b, set()).add(p.a)
        if not adj:
            return True
        start = next(iter(adj))
        seen, todo = {start}, [start]
        while todo:
            n = todo.pop()
            for o in adj.get(n, ()):
                if o not in seen:
                    seen.add(o)
                    todo.append(o)
        need = {p.a for p in pieces if p is not skip} | {p.b for p in pieces if p is not skip}
        return need <= seen

    # short pieces of small streets between two junctions go (if the city stays joined up)
    changed = True
    while changed:
        changed = False
        deg = degree()
        for p in sorted(pieces, key=lambda q: plen(q.pts)):
            if p.ring or RANK[p.kind] >= 3 or plen(p.pts) >= MIN_PIECE:
                continue
            if deg.get(p.a, 0) >= 3 and deg.get(p.b, 0) >= 3 and connected_without(p):
                pieces.remove(p)
                changed = True
                break
        # dead ends go
        deg = degree()
        for p in list(pieces):
            if not p.ring and (deg.get(p.a, 0) == 1 or deg.get(p.b, 0) == 1):
                pieces.remove(p)
                changed = True
    # keep what joins up with the plaza
    adj = {}
    for p in pieces:
        adj.setdefault(p.a, set()).add(p.b)
        adj.setdefault(p.b, set()).add(p.a)
    start = min(adj, key=lambda k: math.hypot(nodes[k][0] - (-598), nodes[k][1] - 887))
    seen, todo = {start}, [start]
    while todo:
        n = todo.pop()
        for o in adj.get(n, ()):
            if o not in seen:
                seen.add(o)
                todo.append(o)
    pieces = [p for p in pieces if p.a in seen]

    # join pieces of the same road through points that aren't junctions
    while True:
        deg = degree()
        done = False
        for i, p in enumerate(pieces):
            for q in pieces[i + 1:]:
                if p.ring or q.ring or p.name != q.name or p.kind != q.kind:
                    continue
                shared = {p.a, p.b} & {q.a, q.b}
                if len(shared) != 1:
                    continue
                n = shared.pop()
                if deg.get(n, 0) != 2:
                    continue
                a = p.pts if p.b == n else p.pts[::-1]
                b = q.pts if q.a == n else q.pts[::-1]
                p.pts = a + b[1:]
                p.a = p.a if p.b == n else p.b
                p.b = q.b if q.a == n else q.a
                p.bridge = p.bridge or q.bridge
                pieces.remove(q)
                done = True
                break
            if done:
                break
        if not done:
            break
    return pieces, nodes


# ---------------------------------------------------------------------------------------------- lots

def district_of(T, x, z):
    north = z < (T.bank(max(X0 + 31, min(-331, x)), -1) + T.bank(max(X0 + 31, min(-331, x)), 1)) / 2
    if north:
        if z < 712:
            return "Palm Heights" if x < -470 else "The Docks"
        if x > -440:
            return "The Docks"
        if x < -760:
            return "Ironworks"
        return "Downtown"
    if x > -560 and math.hypot(x + 690, z - 1135) > 150:
        return "Neon Beach"
    if math.hypot(x + 690, z - 1135) > 150 and x < -780:
        return "Vista Hills"
    return "Old Town"


def footprint(T, pieces, circles, nodes):
    """The ground the streets take, as a mask over the plan area (with a block to spare)."""
    W, H = X1 - X0 + 1, Z1 - Z0 + 1
    taken = ~T.land.copy()
    taken |= T.dc > FLAT
    for p in pieces:
        if p.ring:
            continue
        h = KINDS[p.kind]["half"] + 1.5
        for a, b in zip(p.pts, p.pts[1:]):
            xa, xb = int(min(a[0], b[0]) - h - 1), int(max(a[0], b[0]) + h + 2)
            za, zb = int(min(a[1], b[1]) - h - 1), int(max(a[1], b[1]) + h + 2)
            xs, zs = np.arange(max(X0, xa), min(X1, xb) + 1), np.arange(max(Z0, za), min(Z1, zb) + 1)
            if len(xs) == 0 or len(zs) == 0:
                continue
            X, Z = np.meshgrid(xs, zs)
            dx, dz = b[0] - a[0], b[1] - a[1]
            L2 = max(1e-9, dx * dx + dz * dz)
            t = np.clip(((X - a[0]) * dx + (Z - a[1]) * dz) / L2, 0, 1)
            d = np.hypot(X - a[0] - dx * t, Z - a[1] - dz * t)
            taken[np.ix_(zs - Z0, xs - X0)] |= d <= h
    for c in circles:
        R = c["r"] + 8
        xs = np.arange(int(c["x"] - R), int(c["x"] + R) + 1)
        zs = np.arange(int(c["z"] - R), int(c["z"] + R) + 1)
        X, Z = np.meshgrid(xs, zs)
        taken[np.ix_(zs - Z0, xs - X0)] |= np.hypot(X - c["x"], Z - c["z"]) <= R
    x0, z0, x1, z1 = PLAZA
    taken[z0 - Z0 - 1:z1 - Z0 + 60, x0 - X0 - 1:x1 - X0 + 2] = True  # the plaza and its riverside
    return taken


def lots_for(T, pieces, taken, seed=20261214):
    rnd = random.Random(seed)
    lots = []
    for rank in range(4):
        lots_pass(T, pieces, taken, rnd, lots, rank)
    return lots


def lots_pass(T, pieces, taken, rnd, lots, rank):
    """One pass along every street placing lots of each district's size number `rank` (0 = its biggest)."""
    order = sorted(pieces, key=lambda p: (-RANK[p.kind], -plen(p.pts)))
    for p in order:
        if p.ring or p.kind == "highway":
            continue
        half = KINDS[p.kind]["half"]
        L = plen(p.pts)
        for side in (1, -1):
            s = 6.0
            while s < L - 6:
                pt, d = at_len(p.pts, s)
                nx, nz = -d[1] * side, d[0] * side  # away from the road on this side
                # the front faces the street: the compass direction nearest to -n
                fx, fz = -nx, -nz
                if abs(fx) > abs(fz):
                    front = 1 if fx > 0 else 3
                else:
                    front = 2 if fz > 0 else 0
                ex, ez = pt[0] + nx * (half + 1.5), pt[1] + nz * (half + 1.5)
                dist = district_of(T, ex + nx * 10, ez + nz * 10)
                placed = None
                for w, dep, size in LOT_SIZES[dist][rank:rank + 1]:
                    sx, sz = (w, dep) if front in (0, 2) else (dep, w)
                    # the front edge centred on the pavement edge, then pushed back until it is clear of the street
                    if front == 0:
                        lx, lz, mx, mz = round(ex - sx / 2), round(ez), 0, 1
                    elif front == 2:
                        lx, lz, mx, mz = round(ex - sx / 2), round(ez) - sz + 1, 0, -1
                    elif front == 3:
                        lx, lz, mx, mz = round(ex), round(ez - sz / 2), 1, 0
                    else:
                        lx, lz, mx, mz = round(ex) - sx + 1, round(ez - sz / 2), -1, 0
                    for push in range(0, 9):
                        ax, az = lx + mx * push, lz + mz * push
                        ix, iz = ax - X0, az - Z0
                        if ix < 0 or iz < 0 or ix + sx > X1 - X0 or iz + sz > Z1 - Z0:
                            break
                        if not taken[iz:iz + sz, ix:ix + sx].any():
                            placed = (ax, az, sx, sz, size)
                            break
                    if placed:
                        break
                if placed:
                    ax, az, sx, sz, size = placed
                    dist = district_of(T, ax + sx / 2, az + sz / 2)
                    weights = LOT_TYPES[size].get(dist) or LOT_TYPES["mid"].get(dist) or {"home": 1}
                    kind = rnd.choices(list(weights), list(weights.values()))[0]
                    lots.append({"x": ax, "z": az, "sx": sx, "sz": sz, "front": front, "type": kind, "district": dist})
                    taken[az - Z0 - 1:az - Z0 + sz + 1, ax - X0 - 1:ax - X0 + sx + 1] = True
                    s += 3
                else:
                    s += 1


# ---------------------------------------------------------------------------------------------- main

def main():
    T = Terrain()
    roads, circles = design(T)
    pieces, nodes = network(T, roads, circles)
    deg = {}
    for p in pieces:
        deg[p.a] = deg.get(p.a, 0) + 1
        deg[p.b] = deg.get(p.b, 0) + 1
    # checks: junctions too close along a street, and sharp junction angles
    for p in pieces:
        if not p.ring and deg[p.a] >= 3 and deg[p.b] >= 3 and plen(p.pts) < MIN_PIECE:
            print("short piece between junctions:", p, nodes[p.a], nodes[p.b])
    for n, d in deg.items():
        if d < 3:
            continue
        dirs = []
        for p in pieces:
            if p.ring:
                continue
            if p.a == n:
                q = at_len(p.pts, min(8, plen(p.pts)))[0]
            elif p.b == n:
                q = at_len(p.pts, max(0, plen(p.pts) - 8))[0]
            else:
                continue
            dirs.append((math.degrees(math.atan2(q[1] - nodes[n][1], q[0] - nodes[n][0])), p.name))
        for i in range(len(dirs)):
            for j in range(i + 1, len(dirs)):
                a = abs((dirs[i][0] - dirs[j][0] + 180) % 360 - 180)
                if a < 30:
                    print(f"sharp junction ({a:.0f} degrees) at {nodes[n][0]:.0f} {nodes[n][1]:.0f}: {dirs[i][1]} / {dirs[j][1]}")
    taken = footprint(T, pieces, circles, nodes)
    lots = lots_for(T, pieces, taken)

    # districts on a 16-block grid for "where am I"
    cell = 16
    gx_a, gz_a = X0, Z0
    gw, gh = (X1 - X0) // cell + 1, (Z1 - Z0) // cell + 1
    rows = []
    for j in range(gh):
        row = ""
        for i in range(gw):
            x, z = gx_a + i * cell + cell // 2, gz_a + j * cell + cell // 2
            k = T.kind(x, z)
            row += "." if k in ("out", "sea") else str(DISTRICTS.index(district_of(T, x, z)))
        rows.append(row)

    # the plaza runs down to the river: the paving there, column by column
    x0, z0, x1, z1 = PLAZA
    promenade = []
    for x in range(x0, x1 + 1):
        z = z1 + 1
        while T.kind(x, z) == "land" and z < z1 + 60:
            z += 1
        if z > z1 + 1:
            promenade.append([x, z1 + 1, z - 1])

    streets = []
    for p in pieces:
        k = KINDS[p.kind]
        streets.append({"name": p.name, "kind": p.kind, "half": k["half"], "lane": k["lane"], "speed": k["speed"],
                        "oneway": p.oneway, "ring": p.ring,
                        "pts": [[round(x, 2), round(z, 2)] for x, z in p.pts]})
    plan = {
        "about": "Realm City street plan 2, made by city-map/streets.py",
        "format": 2,
        "spawn": list(SPAWN),
        "plaza": list(PLAZA),
        "promenade": promenade,
        "districts": DISTRICTS,
        "district_grid": {"x": gx_a, "z": gz_a, "cell": cell, "rows": rows},
        "streets": streets,
        "roundabouts": [{"name": c["name"], "x": round(c["x"], 2), "z": round(c["z"], 2), "r": c["r"]} for c in circles],
        "lots": lots,
    }
    os.makedirs(os.path.dirname(OUT), exist_ok=True)
    with open(OUT, "w") as f:
        json.dump(plan, f, separators=(",", ":"))
    draw(T, pieces, circles, lots, os.path.join(HERE, "streets-plan.png"))
    by = {}
    for lot in lots:
        by[lot["district"]] = by.get(lot["district"], 0) + 1
    sizes = {}
    for lot in lots:
        k = "big" if lot["sx"] >= 22 and lot["sz"] >= 22 else "other"
        sizes[k] = sizes.get(k, 0) + 1
    print(len(streets), "street pieces,", sum(1 for p in pieces if p.ring), "roundabout pieces,", len(circles), "roundabouts,",
          sum(1 for n, d in deg.items() if d >= 3), "junctions,", len(lots), "lots:", by, sizes)


def draw(T, pieces, circles, lots, path):
    img = np.zeros(T.land.shape + (3,), np.uint8)
    img[...] = (30, 60, 140)
    img[T.land] = (90, 150, 80)
    img[T.river] = (60, 120, 220)
    im = Image.fromarray(img)
    dr = ImageDraw.Draw(im)
    col = {"Downtown": (230, 90, 80), "The Docks": (150, 150, 170), "Old Town": (240, 170, 60), "Neon Beach": (240, 90, 200),
           "Ironworks": (130, 110, 90), "Palm Heights": (90, 200, 120), "Vista Hills": (170, 120, 240)}
    for lot in lots:
        c = col[lot["district"]]
        if lot["sx"] >= 22 and lot["sz"] >= 22:
            c = tuple(max(0, v - 60) for v in c)
        dr.rectangle([lot["x"] - X0, lot["z"] - Z0, lot["x"] + lot["sx"] - 1 - X0, lot["z"] + lot["sz"] - 1 - Z0], fill=c)
    shade = {"street": (70, 70, 70), "avenue": (55, 55, 55), "boulevard": (40, 40, 40), "highway": (25, 25, 25), "ring": (55, 55, 55)}
    for c in circles:
        R = c["r"] + 4
        dr.ellipse([c["x"] - R - X0, c["z"] - R - Z0, c["x"] + R - X0, c["z"] + R - Z0], fill=(55, 55, 55))
        r = c["r"] - 4
        dr.ellipse([c["x"] - r - X0, c["z"] - r - Z0, c["x"] + r - X0, c["z"] + r - Z0], fill=(70, 160, 70))
    for p in pieces:
        if p.ring:
            continue
        w = KINDS[p.kind]["half"] * 2 - 2
        dr.line([(x - X0, z - Z0) for x, z in p.pts], fill=shade[p.kind], width=int(w), joint="curve")
        if p.kind in ("boulevard", "highway"):
            dr.line([(x - X0, z - Z0) for x, z in p.pts], fill=(60, 140, 60) if p.kind == "boulevard" else (200, 200, 200), width=2)
    x0, z0, x1, z1 = PLAZA
    dr.rectangle([x0 - X0, z0 - Z0, x1 - X0, z1 - Z0], fill=(240, 240, 240))
    seen = set()
    for p in pieces:
        if p.ring or p.name in seen or plen(p.pts) < 60:
            continue
        seen.add(p.name)
        pt, _ = at_len(p.pts, plen(p.pts) / 2)
        dr.text((pt[0] - X0 + 4, pt[1] - Z0 + 2), p.name, fill=(255, 255, 255))
    im.save(path)


if __name__ == "__main__":
    main()
