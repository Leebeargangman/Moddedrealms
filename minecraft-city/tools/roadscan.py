#!/usr/bin/env python3
"""Road scanner: reads the roads built in a Minecraft world and works out where Realm City's NPC traffic drives.

    python3 roadscan.py WORLD_DIR x0 z0 x1 z1 [--world NAME] [--into roads.json] [--out roads-scanned.json]
                        [--png review.png] [--report review.txt]

WORLD_DIR is a world folder (with region/). Everything between x0 z0 and x1 z1 is read. A road is any column whose top
block (leaves ignored) is grey, black, white or yellow concrete (the white is lane dashes and zebra crossings), plus
slabs and stairs that touch a road (ramps). From those blocks it finds:

  - the middle line of every road, and the junctions where three or more meet;
  - roundabouts (a small round island with road all round it): one way, anticlockwise on the map, give way to the ring;
  - dual carriageways (a grass median or a 1-block barrier down the middle): cars keep to their own side;
  - each road's width, which sets how far right cars drive, how fast they go and how big a junction is.

It writes the NPC road network in the plugin's roads.json format (with --into, the file's other worlds are kept) and
a review: a map with the network drawn on it (--png) and a list of things that won't work for cars (--report): dead
ends too narrow to turn round, gaps between roads, roads too narrow for two cars, steps too high to drive up,
junctions too close together, pieces not joined to the rest. Load the result on the server with /roads reload.

Needs numpy and Pillow only.
"""
import argparse, json, math, os, struct, sys, zlib
from collections import deque

import numpy as np
from PIL import Image, ImageDraw

ROAD_BLOCKS = {"gray_concrete", "black_concrete", "white_concrete", "yellow_concrete",
               "gray_concrete_powder", "black_concrete_powder"}
MIN_Y = -64


# ---------------------------------------------------------------- reading the world

def nbt(buf):
    pos = [0]

    def rd(n):
        b = buf[pos[0]:pos[0] + n]
        pos[0] += n
        return b

    def payload(t):
        if t == 1: return struct.unpack('>b', rd(1))[0]
        if t == 2: return struct.unpack('>h', rd(2))[0]
        if t == 3: return struct.unpack('>i', rd(4))[0]
        if t == 4: return struct.unpack('>q', rd(8))[0]
        if t == 5: return struct.unpack('>f', rd(4))[0]
        if t == 6: return struct.unpack('>d', rd(8))[0]
        if t == 7:
            n = struct.unpack('>i', rd(4))[0]
            return rd(n)
        if t == 8:
            n = struct.unpack('>H', rd(2))[0]
            return rd(n).decode('utf8', 'replace')
        if t == 9:
            et = rd(1)[0]
            n = struct.unpack('>i', rd(4))[0]
            return [payload(et) for _ in range(n)]
        if t == 10:
            d = {}
            while True:
                tt = rd(1)[0]
                if tt == 0: return d
                ln = struct.unpack('>H', rd(2))[0]
                name = rd(ln).decode('utf8', 'replace')
                d[name] = payload(tt)
        if t == 11:
            n = struct.unpack('>i', rd(4))[0]
            return np.frombuffer(rd(4 * n), dtype='>i4')
        if t == 12:
            n = struct.unpack('>i', rd(4))[0]
            return np.frombuffer(rd(8 * n), dtype='>i8')
        raise ValueError(t)

    t = rd(1)[0]
    ln = struct.unpack('>H', rd(2))[0]
    rd(ln)
    return payload(t)


def unpack(longs, bits, count):
    """Minecraft's packed arrays (values don't span two longs)."""
    a = np.asarray(longs).astype('>i8').astype(np.int64).view(np.uint64)
    per = 64 // bits
    idx = np.arange(count)
    return ((a[idx // per] >> ((idx % per) * bits).astype(np.uint64)) & np.uint64((1 << bits) - 1)).astype(np.int64)


class Surface:
    """The top block (leaves ignored) of every column in a box: its name and the height a car stands at."""

    def __init__(self, world, x0, z0, x1, z1):
        self.x0, self.z0, self.x1, self.z1 = x0, z0, x1, z1
        W, H = x1 - x0 + 1, z1 - z0 + 1
        self.names = ["minecraft:air"]
        self.ids = {"minecraft:air": 0}
        self.block = np.zeros((H, W), dtype=np.int32)       # index into names
        self.top = np.full((H, W), np.nan)                  # height a car stands at (block y + 1, or + 0.5 on a slab)
        chunks = 0
        for rx in range(x0 >> 9, (x1 >> 9) + 1):
            for rz in range(z0 >> 9, (z1 >> 9) + 1):
                path = os.path.join(world, 'region', f'r.{rx}.{rz}.mca')
                if not os.path.exists(path): continue
                data = open(path, 'rb').read()
                for i in range(1024):
                    off = int.from_bytes(data[i * 4:i * 4 + 3], 'big')
                    if off == 0: continue
                    cx, cz = rx * 32 + i % 32, rz * 32 + i // 32
                    if cx * 16 + 15 < x0 or cx * 16 > x1 or cz * 16 + 15 < z0 or cz * 16 > z1: continue
                    ln = struct.unpack('>i', data[off * 4096:off * 4096 + 4])[0]
                    comp = data[off * 4096 + 4]
                    raw = data[off * 4096 + 5:off * 4096 + 4 + ln]
                    try:
                        c = nbt(zlib.decompress(raw) if comp == 2 else raw)
                    except Exception:
                        continue
                    self.chunk(c, cx, cz)
                    chunks += 1
        self.chunks = chunks

    def nid(self, name):
        i = self.ids.get(name)
        if i is None:
            i = self.ids[name] = len(self.names)
            self.names.append(name)
        return i

    def chunk(self, c, cx, cz):
        hm = c.get('Heightmaps', {}).get('MOTION_BLOCKING_NO_LEAVES')
        if hm is None or len(hm) == 0: return
        heights = unpack(hm, 9, 256) + MIN_Y - 1             # y of the top block
        secs = {}
        for s in c.get('sections', []):
            bs = s.get('block_states')
            if bs is None: continue
            pal = bs['palette']
            names = []
            for p in pal:
                n = p['Name']
                if n.endswith('_slab') and p.get('Properties', {}).get('type') == 'bottom': n += '[bottom]'
                names.append(self.nid(n))
            if len(pal) == 1 or 'data' not in bs:
                secs[s['Y']] = np.full(4096, names[0], dtype=np.int32)
            else:
                bits = max(4, (len(pal) - 1).bit_length())
                secs[s['Y']] = np.asarray(names, dtype=np.int32)[unpack(bs['data'], bits, 4096)]
        for lz in range(16):
            wz = cz * 16 + lz
            if not (self.z0 <= wz <= self.z1): continue
            for lx in range(16):
                wx = cx * 16 + lx
                if not (self.x0 <= wx <= self.x1): continue
                y = int(heights[lz * 16 + lx])
                arr = secs.get(y >> 4)
                b = 0 if arr is None else int(arr[((y & 15) * 16 + lz) * 16 + lx])
                self.block[wz - self.z0, wx - self.x0] = b
                self.top[wz - self.z0, wx - self.x0] = y + (0.5 if self.names[b].endswith('[bottom]') else 1.0)

    def mask(self, pred):
        ok = np.array([pred(n.replace('minecraft:', '').replace('[bottom]', '')) for n in self.names], dtype=bool)
        return ok[self.block]


# ---------------------------------------------------------------- image helpers (rows = z, columns = x)

def shift(a, dx, dz, fill=False):
    """b[z, x] = a[z - dz, x - dx]"""
    H, W = a.shape
    b = np.full_like(a, fill)
    xs, xd = (slice(0, W - dx), slice(dx, W)) if dx >= 0 else (slice(-dx, W), slice(0, W + dx))
    zs, zd = (slice(0, H - dz), slice(dz, H)) if dz >= 0 else (slice(-dz, H), slice(0, H + dz))
    b[zd, xd] = a[zs, xs]
    return b


N8 = [(-1, -1), (0, -1), (1, -1), (1, 0), (1, 1), (0, 1), (-1, 1), (-1, 0)]


def neighbours8(a):
    return sum(shift(a.astype(np.int16), dx, dz, 0) for dx, dz in N8)


def components(mask, conn8=True, limit=None):
    """Connected pieces of a mask: a list of (zs, xs) arrays. limit: stop collecting a piece past that size (it is
    still walked, and returned as None)."""
    H, W = mask.shape
    seen = np.zeros_like(mask, dtype=bool)
    out = []
    steps = N8 if conn8 else [(0, -1), (1, 0), (0, 1), (-1, 0)]
    zz, xx = np.nonzero(mask)
    for z, x in zip(zz.tolist(), xx.tolist()):
        if seen[z, x]: continue
        seen[z, x] = True
        q = deque([(z, x)])
        pts = []
        big = False
        while q:
            cz, cx = q.popleft()
            if not big:
                pts.append((cz, cx))
                if limit is not None and len(pts) > limit:
                    big = True
                    pts = None
            for dx, dz in steps:
                nz, nx = cz + dz, cx + dx
                if 0 <= nz < H and 0 <= nx < W and mask[nz, nx] and not seen[nz, nx]:
                    seen[nz, nx] = True
                    q.append((nz, nx))
        out.append(None if big else (np.array([p[0] for p in pts]), np.array([p[1] for p in pts])))
    return out


def distance(mask):
    """Roughly how far each road pixel is from the road's edge (in blocks; alternating 4- and 8-neighbour
    erosions, close to round)."""
    d = np.zeros(mask.shape, dtype=np.float32)
    cur = mask.copy()
    k = 0
    while cur.any() and k < 60:
        d[cur] += 1
        if k % 2 == 0:
            nxt = cur & shift(cur, 1, 0) & shift(cur, -1, 0) & shift(cur, 0, 1) & shift(cur, 0, -1)
        else:
            nxt = cur.copy()
            for dx, dz in N8: nxt &= shift(cur, dx, dz)
        cur = nxt
        k += 1
    return d   # 1 = on the edge


def exact_distance(mask, where, most=24):
    """For the pixels in `where`: the distance to the nearest pixel outside the mask, plus a half (so a road's half
    width is this - 0.5). Elsewhere 0."""
    zs, xs = np.nonzero(where)
    d = np.full(len(zs), float(most))
    H, W = mask.shape
    offs = sorted(((dx, dz, math.hypot(dx, dz)) for dx in range(-most, most + 1) for dz in range(-most, most + 1)
                   if 0 < math.hypot(dx, dz) <= most), key=lambda o: o[2])
    todo = np.ones(len(zs), dtype=bool)
    for dx, dz, r in offs:
        if not todo.any(): break
        z, x = zs + dz, xs + dx
        inside = (z >= 0) & (z < H) & (x >= 0) & (x < W)
        hit = ~inside
        hit[inside] = ~mask[z[inside], x[inside]]
        new = todo & hit
        d[new] = r
        todo &= ~new
    out = np.zeros(mask.shape, dtype=np.float32)
    out[zs, xs] = d
    return out


def thin(mask):
    """Zhang-Suen thinning: the middle line of every road, one pixel wide."""
    img = mask.astype(np.uint8).copy()
    while True:
        changed = False
        for step in (0, 1):
            P = np.pad(img, 1)
            p2, p3, p4, p5 = P[:-2, 1:-1], P[:-2, 2:], P[1:-1, 2:], P[2:, 2:]
            p6, p7, p8, p9 = P[2:, 1:-1], P[2:, :-2], P[1:-1, :-2], P[:-2, :-2]
            B = p2.astype(int) + p3 + p4 + p5 + p6 + p7 + p8 + p9
            seq = [p2, p3, p4, p5, p6, p7, p8, p9, p2]
            A = sum(((seq[i] == 0) & (seq[i + 1] == 1)).astype(int) for i in range(8))
            if step == 0: c = ((p2 * p4 * p6) == 0) & ((p4 * p6 * p8) == 0)
            else: c = ((p2 * p4 * p8) == 0) & ((p2 * p6 * p8) == 0)
            m = (img == 1) & (B >= 2) & (B <= 6) & (A == 1) & c
            if m.any():
                img[m] = 0
                changed = True
        if not changed: return img.astype(bool)


# ---------------------------------------------------------------- the road network

class Scan:
    def __init__(self, surf, log=print):
        self.s = surf
        self.log = log
        self.problems = []   # (x, z, text)
        H, W = surf.block.shape
        self.road = surf.mask(lambda n: n in ROAD_BLOCKS)
        ramp = surf.mask(lambda n: n.endswith('_slab') or n.endswith('_stairs'))
        # ramps: slabs and stairs joined to a road
        near_road = self.road.copy()
        for dx, dz in N8: near_road |= shift(self.road, dx, dz)
        self.ramps = np.zeros_like(self.road)
        for comp in components(ramp, limit=4000):
            if comp is None: continue
            zs, xs = comp
            if near_road[zs, xs].any(): self.ramps[zs, xs] = True
        raw = self.road | self.ramps
        # roofs, helipads and odd blocks: only road pieces near the ground (or big ones) are roads
        tops = surf.top[raw]
        ground = float(np.median(tops)) if tops.size else 68.0
        keep = np.zeros_like(raw)
        for comp in components(raw):
            zs, xs = comp
            n = len(zs)
            h = float(np.median(surf.top[zs, xs]))
            if n >= 2000 or (n >= 40 and abs(h - ground) <= 8): keep[zs, xs] = True
        self.dropped = int(raw.sum() - keep.sum())
        raw = keep
        self.road &= keep
        self.ramps &= keep
        self.raw = raw
        # holes of a block or two (a different block in the road)
        filled = raw.copy()
        for _ in range(2):
            filled |= (~filled) & (neighbours8(filled) >= 6)
        # medians and barriers: up to 3 blocks of something else with road on both sides, in long strips
        med = np.zeros_like(raw)
        for dx, dz in [(1, 0), (0, 1), (1, 1), (1, -1)]:
            back = np.full(raw.shape, 99, dtype=np.int16)
            fwd = np.full(raw.shape, 99, dtype=np.int16)
            for k in range(4, 0, -1):
                back = np.where(shift(raw, k * dx, k * dz), k, back)
                fwd = np.where(shift(raw, -k * dx, -k * dz), k, fwd)
            med |= (~raw) & (back + fwd - 1 <= 3)   # (on the blocks as built: hole filling mustn't split a median)
        self.median = np.zeros_like(raw)
        for comp in components(med, limit=20000):
            if comp is None: continue
            zs, xs = comp
            if max(zs.max() - zs.min(), xs.max() - xs.min()) >= 10: self.median[zs, xs] = True
        self.mask = filled | self.median
        self.skel = thin(self.mask)
        self.dist = exact_distance(self.mask, self.skel)
        self.log(f"road blocks: {int(self.road.sum())} ({self.dropped} on roofs or too small, left out), ramps: {int(self.ramps.sum())}, median: {int(self.median.sum())}, "
                 f"middle line: {int(self.skel.sum())} pixels")

    # ---------------------------------------------------------- skeleton -> graph
    def graph(self):
        sk = self.skel
        H, W = sk.shape
        cnt = neighbours8(sk)
        sk &= cnt > 0
        P = np.pad(sk.astype(np.uint8), 1)
        seq = [P[:-2, 1:-1], P[:-2, 2:], P[1:-1, 2:], P[2:, 2:], P[2:, 1:-1], P[2:, :-2], P[1:-1, :-2], P[:-2, :-2]]
        seq.append(seq[0])
        cross = sum(((seq[i] == 0) & (seq[i + 1] == 1)).astype(int) for i in range(8))
        cnt = neighbours8(sk)
        junction = sk & ((cross >= 3) | (cnt >= 4))
        end = sk & (cnt == 1)
        # nodes: clusters of junction pixels, and ends
        self.nodes = {}     # id -> dict(x, z, pix=[(z, x)], kind)
        owner = -np.ones(sk.shape, dtype=np.int32)
        nid = 0
        for comp in components(junction):
            zs, xs = comp
            self.nodes[nid] = {"pix": list(zip(zs.tolist(), xs.tolist())), "kind": "junction"}
            owner[zs, xs] = nid
            nid += 1
        for z, x in zip(*np.nonzero(end)):
            self.nodes[nid] = {"pix": [(int(z), int(x))], "kind": "end"}
            owner[z, x] = nid
            nid += 1
        for n in self.nodes.values(): self.place(n)

        def nbrs(z, x):
            for dx, dz in N8:
                nz, nx = z + dz, x + dx
                if 0 <= nz < H and 0 <= nx < W and sk[nz, nx]: yield nz, nx

        def bfs(comp, start, goals):
            """Shortest way through a piece of middle line from start to any of goals."""
            prev = {start: None}
            q = deque([start])
            while q:
                p = q.popleft()
                if p in goals:
                    out = []
                    while p is not None:
                        out.append(p)
                        p = prev[p]
                    return out[::-1]
                for n in nbrs(*p):
                    if n in comp and n not in prev:
                        prev[n] = p
                        q.append(n)
            return None

        self.edges = []     # dict(a, b, path=[(z, x)])
        # node pixels side by side
        for a, n in self.nodes.items():
            for p in n["pix"]:
                for q in nbrs(*p):
                    o = int(owner[q])
                    if o > a: self.edges.append({"a": a, "b": o, "path": [p, q]})
        # every piece of middle line between nodes is one road
        rest = sk & (owner < 0)
        for comp in components(rest):
            zs, xs = comp
            cset = set(zip(zs.tolist(), xs.tolist()))
            touch = {}   # node -> [(pixel in the piece, node pixel)]
            for p in cset:
                for q in nbrs(*p):
                    if owner[q] >= 0: touch.setdefault(int(owner[q]), []).append((p, q))
            if not touch:   # a loop with nothing on it
                p = min(cset)
                self.nodes[nid] = {"pix": [p], "kind": "loop", "z": float(p[0]), "x": float(p[1])}
                cset.discard(p)
                owner[p] = nid
                touch = {nid: [(q, p) for q in nbrs(*p) if q in cset]}
                nid += 1
            ks = list(touch)
            if len(ks) == 1:
                a = ks[0]
                ts = touch[a]
                # touching its node at two places apart: a loop back to it
                far = [(p, q) for p, q in ts if max(abs(p[0] - ts[0][0][0]), abs(p[1] - ts[0][0][1])) > 2]
                if far:
                    path = bfs(cset, ts[0][0], {far[0][0]})
                    if path: self.edges.append({"a": a, "b": a, "path": [ts[0][1]] + path + [far[0][1]]})
                continue
            if len(ks) == 2:
                a, b = ks
                path = bfs(cset, touch[a][0][0], {p for p, q in touch[b]})
                if path:
                    qb = next(q for p, q in touch[b] if p == path[-1])
                    self.edges.append({"a": a, "b": b, "path": [touch[a][0][1]] + path + [qb]})
                continue
            # three or more: a junction the thinning missed, at the middle of the piece
            cz = sum(p[0] for p in cset) / len(cset)
            cx = sum(p[1] for p in cset) / len(cset)
            hub = min(cset, key=lambda p: (p[0] - cz) ** 2 + (p[1] - cx) ** 2)
            self.nodes[nid] = {"pix": [hub], "kind": "junction", "z": float(hub[0]), "x": float(hub[1])}
            for a in ks:
                path = bfs(cset, hub, {p for p, q in touch[a]})
                if path:
                    qa = next(q for p, q in touch[a] if p == path[-1])
                    self.edges.append({"a": nid, "b": a, "path": path + [qa]})
            nid += 1
        self.nextnode = nid
        self.tidy()

    def place(self, n):
        """A node goes where the road is widest among its pixels (the middle of a junction)."""
        if "dist" not in self.__dict__:
            self.dist = exact_distance(self.mask, self.skel)
        cz = sum(p[0] for p in n["pix"]) / len(n["pix"])
        cx = sum(p[1] for p in n["pix"]) / len(n["pix"])
        best = max(n["pix"], key=lambda p: (round(float(self.dist[p]), 1), -((p[0] - cz) ** 2 + (p[1] - cx) ** 2)))
        n["z"], n["x"] = float(best[0]), float(best[1])

    def degree(self):
        d = {k: 0 for k in self.nodes}
        for e in self.edges:
            d[e["a"]] += 1
            d[e["b"]] += 1
        return d

    def half(self, n):
        """Half the road width at a node."""
        return max(self.dist[p] for p in self.nodes[n]["pix"]) - 0.5

    def tidy(self):
        """Prune short spurs (the corners of junctions), and join pieces through nodes that are no longer junctions."""
        for _ in range(50):
            changed = False
            deg = self.degree()
            keep = []
            for e in self.edges:
                a, b = e["a"], e["b"]
                spur = None
                if deg[a] == 1 and deg[b] >= 3: spur = b
                elif deg[b] == 1 and deg[a] >= 3: spur = a
                if spur is not None and len(e["path"]) < self.half(spur) * 2 + 4:
                    changed = True
                    deg[a] -= 1
                    deg[b] -= 1
                    continue
                if a == b and len(e["path"]) < 6:   # a tiny loop: thinning noise
                    changed = True
                    deg[a] -= 2
                    continue
                keep.append(e)
            self.edges = keep
            # merge through degree-2 nodes
            deg = self.degree()
            for n, d in list(deg.items()):
                if d == 0 and n in self.nodes:
                    del self.nodes[n]
                    continue
                if d != 2: continue
                es = [e for e in self.edges if n in (e["a"], e["b"])]
                if len(es) != 2 or es[0] is es[1]: continue
                e1, e2 = es
                p1 = e1["path"] if e1["b"] == n else e1["path"][::-1]
                a1 = e1["a"] if e1["b"] == n else e1["b"]
                p2 = e2["path"] if e2["a"] == n else e2["path"][::-1]
                b2 = e2["b"] if e2["a"] == n else e2["a"]
                self.edges.remove(e1)
                self.edges.remove(e2)
                self.edges.append({"a": a1, "b": b2, "path": p1 + p2[1:]})
                self.nodes[n]["kind"] = "gone"
                del self.nodes[n]
                changed = True
            if not changed: break

    # ---------------------------------------------------------- roundabouts
    def roundabouts(self):
        H, W = self.mask.shape
        self.rings = []
        for comp in components(~self.mask, conn8=False, limit=700):
            if comp is None: continue
            zs, xs = comp
            if zs.min() == 0 or xs.min() == 0 or zs.max() == H - 1 or xs.max() == W - 1: continue
            cz, cx = zs.mean() + 0.5, xs.mean() + 0.5
            r = math.sqrt(((zs + 0.5 - cz) ** 2 + (xs + 0.5 - cx) ** 2).max())
            if r < 2 or len(zs) < 0.55 * math.pi * r * r: continue
            # road all round it
            border = 0
            road = 0
            for k in range(48):
                t = 2 * math.pi * k / 48
                z, x = int(cz + (r + 1.5) * math.sin(t)), int(cx + (r + 1.5) * math.cos(t))
                if 0 <= z < H and 0 <= x < W:
                    border += 1
                    road += bool(self.mask[z, x])
            if border == 0 or road < 0.85 * border: continue
            # the ring's middle line: how far out the road goes
            outs = []
            for k in range(16):
                t = 2 * math.pi * k / 16
                d = r + 1
                while d < r + 25:
                    z, x = int(cz + d * math.sin(t)), int(cx + d * math.cos(t))
                    if not (0 <= z < H and 0 <= x < W) or not self.mask[z, x]: break
                    d += 0.5
                outs.append(d)
            outer = sorted(outs)[len(outs) // 2]   # the median: entries make some directions long
            self.rings.append({"x": cx, "z": cz, "island": r, "mid": (r + outer) / 2, "width": outer - r})
        # edges going round an island belong to its ring
        for e in self.edges:
            e["ring"] = 0
            for i, rg in enumerate(self.rings, 1):
                ds = [math.hypot(x + 0.5 - rg["x"], z + 0.5 - rg["z"]) for z, x in e["path"]]
                if all(abs(d - rg["mid"]) <= max(2.5, rg["width"] / 2 + 1) for d in ds[1:-1] or ds):
                    e["ring"] = i
                    # anticlockwise on the map: (p - c) x (step) < 0
                    s = 0
                    for (z1, x1), (z2, x2) in zip(e["path"], e["path"][1:]):
                        s += (x1 - rg["x"]) * (z2 - z1) - (z1 - rg["z"]) * (x2 - x1)
                    if s > 0:
                        e["path"] = e["path"][::-1]
                        e["a"], e["b"] = e["b"], e["a"]
                    break
        self.log(f"roundabouts: {len(self.rings)}")

    def merge_close(self):
        """Two junctions a few blocks apart (a wide crossing thins into two) become one."""
        ring_nodes = {e[k] for e in self.edges if e.get("ring") for k in ("a", "b")}
        for _ in range(40):
            deg = self.degree()
            best = None
            for e in self.edges:
                a, b = e["a"], e["b"]
                if a == b or e.get("ring") or deg[a] < 3 or deg[b] < 3 or a in ring_nodes or b in ring_nodes: continue
                if len(e["path"]) <= 2 * min(self.half(a), self.half(b), 8) + 3:
                    best = e
                    break
            if best is None: return
            a, b = best["a"], best["b"]
            self.edges.remove(best)
            na, nb = self.nodes[a], self.nodes[b]
            na["pix"] = na["pix"] + nb["pix"]
            self.place(na)
            for e in self.edges:
                if e["a"] == b: e["a"] = a
                if e["b"] == b: e["b"] = a
            del self.nodes[b]

    # ---------------------------------------------------------- measuring each road
    def measure(self):
        for e in self.edges:
            path = e["path"]
            a, b = e["a"], e["b"]
            ha = self.half(a) + 2 if self.nodes[a]["kind"] == "junction" else 0
            hb = self.half(b) + 2 if self.nodes[b]["kind"] == "junction" else 0
            inner = [p for p in path
                     if math.hypot(p[1] - self.nodes[a]["x"], p[0] - self.nodes[a]["z"]) > ha
                     and math.hypot(p[1] - self.nodes[b]["x"], p[0] - self.nodes[b]["z"]) > hb] or path
            ds = sorted(float(self.dist[p]) for p in inner)
            half = ds[len(ds) // 2] - 0.5
            e["width"] = round(2 * half, 1)
            med = [p for p in inner if self.median[p]]
            e["dual"] = len(med) > 0.5 * len(inner) and len(inner) >= 6
            if e["dual"]:
                # across the road at a few places: how far out the road starts (past the median) and ends
                ms, outs = [], []
                for i in range(2, len(inner) - 2, max(1, len(inner) // 8)):
                    (z1, x1), (z2, x2) = inner[i - 2], inner[i + 2]
                    dx, dz = x2 - x1, z2 - z1
                    L = math.hypot(dx, dz) or 1
                    nx, nz = -dz / L, dx / L
                    z0, x0 = inner[i][0] + 0.5, inner[i][1] + 0.5
                    for sgn in (1, -1):
                        at = lambda t: (int(math.floor(z0 + sgn * nz * t)), int(math.floor(x0 + sgn * nx * t)))
                        ok = lambda p, m: 0 <= p[0] < m.shape[0] and 0 <= p[1] < m.shape[1] and m[p]
                        t = 0.0
                        while t < 8 and not ok(at(t), self.raw): t += 0.25
                        t1 = t
                        while t < 24 and ok(at(t), self.mask): t += 0.25
                        ms.append(t1)
                        outs.append(t)
                m = sorted(ms)[len(ms) // 2] if ms else 0.5
                out = sorted(outs)[len(outs) // 2] if outs else half
                e["median"] = round(2 * m, 1)
                e["width"] = round(2 * out, 1)
                c = max(2.0, out - m)
                e["lane"] = round(m + c - 1.75 if c >= 6 else m + c / 2, 1)
                e["speed"] = 0.85 if c >= 6 else 0.6
            else:
                w = e["width"]
                e["lane"] = round(w / 2 - 1.75 if w >= 12 else max(0.9, w / 4), 1)
                # an avenue: as wide as a street, with wide pavements (kerb and 2+ blocks) both sides
                e["speed"] = 0.6 if w >= 10 or self.pavement(inner, half) >= 3 else 0.0
            if e.get("ring"):
                e["lane"] = 0.0
                e["speed"] = 0.32
            # height along the road
            e["heights"] = [float(self.s.top[p]) if self.raw[p] else float('nan') for p in path]

    def pavement(self, inner, half):
        """How wide the pavement beside a road is (the narrower side, the median along the road)."""
        if not hasattr(self, "walk"):
            self.walk = self.s.mask(lambda n: n in ("smooth_stone", "polished_andesite", "stone_bricks", "andesite")
                                    or n.endswith("_slab") or n.endswith("terracotta"))
        walk = self.walk
        ws = []
        for i in range(2, len(inner) - 2, max(1, len(inner) // 8)):
            (z1, x1), (z2, x2) = inner[i - 2], inner[i + 2]
            dx, dz = x2 - x1, z2 - z1
            L = math.hypot(dx, dz) or 1
            nx, nz = -dz / L, dx / L
            z0, x0 = inner[i]
            sides = []
            for sgn in (1, -1):
                t = half + 0.5
                while t < half + 4 and self.mask[int(round(z0 + sgn * nz * t)) % self.mask.shape[0], int(round(x0 + sgn * nx * t)) % self.mask.shape[1]]:
                    t += 0.5
                n = 0
                while n < 6:
                    z, x = int(round(z0 + sgn * nz * (t + n))), int(round(x0 + sgn * nx * (t + n)))
                    if not (0 <= z < walk.shape[0] and 0 <= x < walk.shape[1]) or not walk[z, x]: break
                    n += 1
                sides.append(n)
            ws.append(min(sides))
        return sorted(ws)[len(ws) // 2] if ws else 0

    # ---------------------------------------------------------- the plugin's network
    def network(self):
        out_nodes = {}
        out_edges = []
        nid = [1]

        def node(x, z, y, box=0.0):
            i = nid[0]
            nid[0] += 1
            out_nodes[str(i)] = {"id": i, "x": round(x + self.s.x0 + 0.5, 2), "y": y, "z": round(z + self.s.z0 + 0.5, 2),
                                 "box": box}
            return i

        def height(z, x):
            zi, xi = int(round(z)), int(round(x))
            zi = min(max(zi, 0), self.s.top.shape[0] - 1)
            xi = min(max(xi, 0), self.s.top.shape[1] - 1)
            v = self.s.top[zi, xi]
            return 68.0 if np.isnan(v) else float(v)

        deg = self.degree()
        ring_nodes = {e[k] for e in self.edges if e.get("ring") for k in ("a", "b")}
        gid = {}
        for n, d in self.nodes.items():
            box = 0.0
            if d["kind"] == "junction" and deg.get(n, 0) >= 3 and n not in ring_nodes:
                wide = max([e["width"] for e in self.edges if n in (e["a"], e["b"])] or [7])
                box = round(min(12.0, wide / 2 + 4) * 2) / 2
            gid[n] = node(d["x"], d["z"], height(d["z"], d["x"]), box)
        for e in self.edges:
            pts = smooth(e["path"])
            pts = simplify(pts, 0.75)
            pts = subdivide(pts, 12.0)
            ids = [gid[e["a"]]]
            for z, x in pts[1:-1]: ids.append(node(x, z, height(z, x)))
            ids.append(gid[e["b"]])
            for i, j in zip(ids, ids[1:]):
                if i == j: continue
                out_edges.append({"a": i, "b": j, "oneway": bool(e.get("ring")), "speed": e["speed"], "lane": e["lane"],
                                  "ring": e.get("ring", 0)})
        return {"nextId": nid[0], "nodes": out_nodes, "edges": out_edges}

    # ---------------------------------------------------------- the review
    def review(self):
        P = self.problems
        deg = self.degree()
        X = lambda x: int(round(x + self.s.x0))
        Z = lambda z: int(round(z + self.s.z0))
        # pieces not joined to the rest
        adj = {n: set() for n in self.nodes}
        for e in self.edges:
            adj[e["a"]].add(e["b"])
            adj[e["b"]].add(e["a"])
        seen, pieces = set(), []
        for n in self.nodes:
            if n in seen: continue
            q, comp = [n], set()
            while q:
                m = q.pop()
                if m in comp: continue
                comp.add(m)
                q.extend(adj[m] - comp)
            seen |= comp
            length = sum(len(e["path"]) for e in self.edges if e["a"] in comp)
            pieces.append((length, comp))
        pieces.sort(key=lambda p: -p[0])
        self.main = pieces[0][1] if pieces else set()
        for length, comp in pieces[1:]:
            if length < 8: continue
            n = self.nodes[next(iter(comp))]
            P.append((X(n["x"]), Z(n["z"]), f"a piece of road ({length} blocks) not joined to the rest: NPC cars never get here"))
        ends = [n for n, d in deg.items() if d == 1]
        for n in ends:
            d = self.nodes[n]
            e = next(e for e in self.edges if n in (e["a"], e["b"]))
            # a gap: another road just past the end
            path = e["path"] if e["b"] == n else e["path"][::-1]
            (z1, x1), (z2, x2) = path[max(0, len(path) - 6)], path[-1]
            L = math.hypot(x2 - x1, z2 - z1) or 1
            dx, dz = (x2 - x1) / L, (z2 - z1) / L
            gap = None
            t = 1.0
            edge_t = None
            while t < 14:
                z, x = int(round(z2 + dz * t)), int(round(x2 + dx * t))
                if not (0 <= z < self.mask.shape[0] and 0 <= x < self.mask.shape[1]): break
                if not self.mask[z, x]:
                    if edge_t is None: edge_t = t
                elif edge_t is not None:
                    gap = t - edge_t
                    break
                t += 0.5
            if gap is not None and gap <= 6:
                P.append((X(d["x"]), Z(d["z"]), f"a gap of about {gap:.0f} block(s) between this road's end and the next road: "
                                                 f"fill it to join them, or cars turn round here"))
            elif e["width"] < 7:
                P.append((X(d["x"]), Z(d["z"]), f"a dead end only {e['width']:.0f} wide: cars need about 7 to turn round "
                                                 f"(make the end wider, or join it to another road)"))
            else:
                P.append((X(d["x"]), Z(d["z"]), "a dead end: cars turn round here (fine, but joining roads into loops is better)"))
        for e in self.edges:
            mid = e["path"][len(e["path"]) // 2]
            if e["width"] < 5 and len(e["path"]) > 8 and not e.get("ring"):
                P.append((X(mid[1]), Z(mid[0]), f"a road only {e['width']:.0f} wide: two cars can't pass (make it 7 wide, "
                                                 f"or tell Claude it is one-way)"))
            if e["width"] > 22 and not e.get("dual"):
                P.append((X(mid[1]), Z(mid[0]), f"a road area {e['width']:.0f} wide (a car park or a square?): cars drive "
                                                 f"down its middle"))
            hs = e["heights"]
            last = None
            for i in range(len(hs)):
                if np.isnan(hs[i]): continue
                if last is None or i - last > 2:   # only from one road block to the next
                    last = i
                    continue
                step = abs(hs[i] - hs[last])
                last = i
                if step > 1.05:
                    z, x = e["path"][i]
                    P.append((X(x), Z(z), f"a step of {step:.1f} blocks: cars can't drive up it (use a ramp of slabs)"))
                    break
                if step > 0.6:
                    z, x = e["path"][i]
                    P.append((X(x), Z(z), "a full-block step: cars bump up it at walking pace (half slabs drive smoothly)"))
                    break
        # junctions too close together
        js = [n for n, d in deg.items() if d >= 3]
        ring_nodes = {e[k] for e in self.edges if e.get("ring") for k in ("a", "b")}
        for i, a in enumerate(js):
            for b in js[i + 1:]:
                if a in ring_nodes and b in ring_nodes: continue
                na, nb = self.nodes[a], self.nodes[b]
                d = math.hypot(na["x"] - nb["x"], na["z"] - nb["z"])
                if d < self.half(a) + self.half(b) + 8:
                    P.append((X((na["x"] + nb["x"]) / 2), Z((na["z"] + nb["z"]) / 2),
                              f"two junctions only {d:.0f} blocks apart: cars queueing for one block the other"))
        # sharp bends in the middle of a road
        for e in self.edges:
            pts = simplify(smooth(e["path"]), 1.0)
            for i in range(1, len(pts) - 1):
                (z0, x0), (z1, x1), (z2, x2) = pts[i - 1], pts[i], pts[i + 1]
                a1 = math.atan2(z1 - z0, x1 - x0)
                a2 = math.atan2(z2 - z1, x2 - x1)
                turn = abs((math.degrees(a2 - a1) + 180) % 360 - 180)
                if turn > 100 and not e.get("ring"):
                    P.append((X(x1), Z(z1), f"a hairpin bend ({turn:.0f} degrees): cars swing wide; round it off"))
                    break

    def check(self, net):
        """Every link must run over road: a link across grass is the scanner's mistake."""
        N = net["nodes"]
        bad = 0
        for e in net["edges"]:
            a, b = N[str(e["a"])], N[str(e["b"])]
            L = math.hypot(b["x"] - a["x"], b["z"] - a["z"])
            off = 0
            for k in range(int(L * 2) + 1):
                t = k / max(1, L * 2)
                x = a["x"] + (b["x"] - a["x"]) * t - self.s.x0
                z = a["z"] + (b["z"] - a["z"]) * t - self.s.z0
                zi, xi = int(z), int(x)
                near = self.mask[max(0, zi - 1):zi + 2, max(0, xi - 1):xi + 2]
                if near.size and not near.any(): off += 1
            if off > 0:
                bad += 1
                self.problems.append((int(a["x"]), int(a["z"]), "scanner mistake: a link runs off the road here (tell Claude)"))
        return bad

    def report(self):
        deg = self.degree()
        lines = []
        nj = sum(1 for d in deg.values() if d >= 3)
        length = sum(len(e["path"]) for e in self.edges)
        duals = sum(len(e["path"]) for e in self.edges if e.get("dual"))
        lines.append(f"Roads: about {length} blocks of road ({duals} dual carriageway), {nj} junctions, "
                     f"{len(self.rings)} roundabouts, {sum(1 for d in deg.values() if d == 1)} dead ends.")
        lines.append(f"Things to look at: {len(self.problems)}")
        for i, (x, z, t) in enumerate(self.problems, 1):
            lines.append(f"{i:3d}. at {x} {z}: {t}")
        return "\n".join(lines)

    def picture(self, net, path, scale=2):
        H, W = self.s.block.shape
        colours = np.array([colour(n) for n in self.s.names], dtype=np.uint8)
        rgb = colours[self.s.block]
        img = Image.fromarray(rgb, 'RGB').resize((W * scale, H * scale), Image.NEAREST)
        dr = ImageDraw.Draw(img)
        N = net["nodes"]
        P = lambda n: ((N[str(n)]["x"] - self.s.x0) * scale, (N[str(n)]["z"] - self.s.z0) * scale)
        for e in net["edges"]:
            a, b = P(e["a"]), P(e["b"])
            col = (40, 110, 255) if e["ring"] else (255, 150, 0) if e["oneway"] else (0, 200, 70) if e["lane"] < 3 else (0, 140, 40)
            dr.line([a, b], fill=col, width=max(1, scale))
            if e["oneway"]:
                mx, my = (a[0] + b[0]) / 2, (a[1] + b[1]) / 2
                ang = math.atan2(b[1] - a[1], b[0] - a[0])
                for side in (0.5, -0.5):
                    dr.line([(mx, my), (mx - 3 * scale * math.cos(ang + side), my - 3 * scale * math.sin(ang + side))],
                            fill=col, width=1)
        for n in N.values():
            x, y = (n["x"] - self.s.x0) * scale, (n["z"] - self.s.z0) * scale
            if n["box"] > 0:
                r = n["box"] * scale
                dr.rectangle([x - r, y - r, x + r, y + r], outline=(230, 40, 40), width=1)
            dr.ellipse([x - 1.5, y - 1.5, x + 1.5, y + 1.5], fill=(20, 20, 20))
        for i, (x, z, t) in enumerate(self.problems, 1):
            px, pz = (x - self.s.x0 + 0.5) * scale, (z - self.s.z0 + 0.5) * scale
            dr.ellipse([px - 7, pz - 7, px + 7, pz + 7], outline=(255, 0, 200), width=2)
            dr.text((px + 8, pz - 6), str(i), fill=(255, 0, 200))
        img.save(path)


def smooth(path, k=2):
    if len(path) <= 2 * k + 1: return [(float(z), float(x)) for z, x in path]
    out = [(float(path[0][0]), float(path[0][1]))]
    for i in range(1, len(path) - 1):
        j0, j1 = max(0, i - k), min(len(path), i + k + 1)
        out.append((sum(p[0] for p in path[j0:j1]) / (j1 - j0), sum(p[1] for p in path[j0:j1]) / (j1 - j0)))
    out.append((float(path[-1][0]), float(path[-1][1])))
    return out


def simplify(pts, eps):
    if len(pts) < 3: return list(pts)
    (z0, x0), (z1, x1) = pts[0], pts[-1]
    L = math.hypot(x1 - x0, z1 - z0)
    best, bi = 0, 0
    for i in range(1, len(pts) - 1):
        z, x = pts[i]
        d = abs((x1 - x0) * (z0 - z) - (x0 - x) * (z1 - z0)) / L if L > 0 else math.hypot(x - x0, z - z0)
        if d > best: best, bi = d, i
    if best <= eps: return [pts[0], pts[-1]]
    return simplify(pts[:bi + 1], eps)[:-1] + simplify(pts[bi:], eps)


def subdivide(pts, most):
    out = [pts[0]]
    for (z0, x0), (z1, x1) in zip(pts, pts[1:]):
        L = math.hypot(x1 - x0, z1 - z0)
        n = max(1, math.ceil(L / most))
        for k in range(1, n + 1): out.append((z0 + (z1 - z0) * k / n, x0 + (x1 - x0) * k / n))
    return out


def colour(name):
    n = name.replace('minecraft:', '')
    table = [('gray_concrete', (80, 80, 84)), ('black_concrete', (40, 40, 44)), ('white_concrete', (235, 235, 235)),
             ('yellow_concrete', (230, 200, 40)), ('smooth_stone', (170, 170, 170)), ('polished_andesite', (135, 140, 135)),
             ('grass_block', (95, 160, 70)), ('moss', (80, 130, 60)), ('water', (50, 100, 210)), ('sand', (220, 210, 160)),
             ('stone_brick', (120, 120, 120)), ('glass', (150, 200, 230)), ('log', (100, 75, 50)), ('planks', (170, 130, 80)),
             ('brick', (150, 70, 60)), ('concrete', (160, 160, 170)), ('terracotta', (160, 100, 80)), ('dirt', (130, 95, 65)),
             ('stone', (125, 125, 125)), ('quartz', (235, 230, 220)), ('slab', (150, 150, 150)), ('stairs', (150, 150, 150)),
             ('air', (0, 0, 0))]
    for k, c in table:
        if k in n: return c
    return (175, 140, 175)


def main():
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("world")
    ap.add_argument("x0", type=int)
    ap.add_argument("z0", type=int)
    ap.add_argument("x1", type=int)
    ap.add_argument("z1", type=int)
    ap.add_argument("--world-name", default="world", help="the world's name on the server (the key in roads.json)")
    ap.add_argument("--into", help="an existing roads.json: its other worlds are kept")
    ap.add_argument("--out", default="roads-scanned.json")
    ap.add_argument("--png", default="road-review.png")
    ap.add_argument("--report", default="road-review.txt")
    ap.add_argument("--scale", type=int, default=2)
    a = ap.parse_args()
    x0, x1 = sorted((a.x0, a.x1))
    z0, z1 = sorted((a.z0, a.z1))
    surf = Surface(a.world, x0, z0, x1, z1)
    print(f"read {surf.chunks} chunks")
    sc = Scan(surf)
    sc.graph()
    sc.roundabouts()
    sc.merge_close()
    sc.tidy()
    sc.measure()
    net = sc.network()
    sc.review()
    bad = sc.check(net)
    if bad: print(f"WARNING: {bad} links run off the road")
    allw = {}
    if a.into and os.path.exists(a.into):
        allw = json.load(open(a.into))
    old = allw.get(a.world_name)
    allw[a.world_name] = net
    json.dump(allw, open(a.out, "w"), indent=2)
    text = sc.report()
    if old: text = f"Before: {len(old['nodes'])} road points, {len(old['edges'])} links. Now: {len(net['nodes'])} road points, {len(net['edges'])} links.\n" + text
    open(a.report, "w").write(text + "\n")
    sc.picture(net, a.png, a.scale)
    print(text.split("\n")[0] if not old else "\n".join(text.split("\n")[:2]))
    print(f"wrote {a.out}, {a.png}, {a.report}")


if __name__ == "__main__":
    main()
