#!/usr/bin/env python3
"""Realm City map: two large continents and four medium islands on a 7000 x 7000 block map.

Everything is defined in world blocks (x = east, z = south, 0,0 = map centre), so the same script draws the
low-resolution sketch and the full one-pixel-per-block heightmap for WorldPainter (build_world.js).

    python3 make_map.py sketch OUT.png [blocks_per_pixel]     (default 5: a 1400 x 1400 map)
    python3 make_map.py heightmap OUT_DIR                       (full size: height.png and masks for WorldPainter)
"""
import math
import sys

import numpy as np
from PIL import Image, ImageDraw, ImageFont

SIZE = 7000
HALF = SIZE // 2
SEA = 62  # water level, WorldPainter's default
SEED = 20261212

# Land is the union of these discs (x, z, radius), bent by noise so the coasts look natural.
WEST = [(-1900, -1500, 1100), (-1700, 200, 1250), (-2100, 1500, 900), (-2400, -300, 750), (-800, 1000, 650),
        (-1200, -2300, 550), (-2600, 2300, 450), (-1300, 1500, 600)]
EAST = [(1800, -1300, 1100), (1650, 900, 1300), (2400, 300, 800), (1300, 2100, 750), (900, -1900, 600),
        (2500, 1900, 650), (1500, -350, 700), (2400, -1850, 450)]
# bays and inlets cut back into the land
BAYS = [(-2950, 850, 420), (2150, -2550, 380), (2700, -2450, 260), (900, 2850, 380), (-1050, -1150, 330), (3050, -700, 330)]
ISLANDS = [
    ("North Isle", 0, -2800, 400),
    ("South Isle", -500, 2800, 380),
    ("Strait Isle", 50, 100, 280),
    ("Far Isle", 2700, -2950, 330),
]
CITY = (-550, 950)  # downtown: the first city, on the river mouth facing the strait
CITY_FLAT = 420  # fully flat within this many blocks, blending out to CITY_FLAT + 330
START_BORDER = 2000  # the world border players get first, centred on the city
RIVERS = [
    [(-2550, -900), (-2150, -350), (-1550, 380), (-1000, 800), (-550, 950), (-60, 1000)],
    [(-2450, 1950), (-2100, 1750), (-1650, 1700), (-1250, 1850), (-950, 2050)],
    [(2650, -800), (2450, -850), (1950, -1250), (1450, -1500), (900, -1650), (200, -1700)],
    [(2600, 1500), (2200, 1300), (1700, 1100), (1150, 900), (600, 760), (200, 720)],
]


# ---------------------------------------------------------------- noise (in world blocks, so any resolution agrees)

def _hash(ix, iz, seed):
    h = (ix * 374761393 + iz * 668265263 + seed * 1442695041) & 0xFFFFFFFF
    h = ((h ^ (h >> 13)) * 1274126177) & 0xFFFFFFFF
    h = h ^ (h >> 16)
    return h.astype(np.float64) / 4294967295.0 * 2 - 1


def value_noise(x, z, cell, seed):
    gx, gz = x / cell, z / cell
    ix, iz = np.floor(gx).astype(np.int64), np.floor(gz).astype(np.int64)
    fx, fz = gx - ix, gz - iz
    ux, uz = fx * fx * (3 - 2 * fx), fz * fz * (3 - 2 * fz)
    a, b = _hash(ix, iz, seed), _hash(ix + 1, iz, seed)
    c, d = _hash(ix, iz + 1, seed), _hash(ix + 1, iz + 1, seed)
    return (a + (b - a) * ux) * (1 - uz) + (c + (d - c) * ux) * uz


def _rot(x, z, o):
    # each octave is turned a little, so the noise grid never lines up into straight edges
    a = 0.62 * (o + 1)
    return x * math.cos(a) - z * math.sin(a), x * math.sin(a) + z * math.cos(a)


def fractal(x, z, cell, octaves, seed, gain=0.5):
    total, amp, norm = 0.0, 1.0, 0.0
    for o in range(octaves):
        rx, rz = _rot(x, z, o)
        total = total + amp * value_noise(rx, rz, cell / (2 ** o), seed + o * 101)
        norm += amp
        amp *= gain
    return total / norm


def ridged(x, z, cell, octaves, seed):
    total, amp, norm = 0.0, 1.0, 0.0
    for o in range(octaves):
        rx, rz = _rot(x, z, o + 3)
        n = 1 - np.abs(value_noise(rx, rz, cell / (2 ** o), seed + o * 131))
        total = total + amp * n * n
        norm += amp
        amp *= 0.5
    return total / norm


def smoothstep(e0, e1, v):
    t = np.clip((v - e0) / (e1 - e0), 0, 1)
    return t * t * (3 - 2 * t)


def seg_dist(x, z, p, q):
    (x1, z1), (x2, z2) = p, q
    dx, dz = x2 - x1, z2 - z1
    t = np.clip(((x - x1) * dx + (z - z1) * dz) / (dx * dx + dz * dz), 0, 1)
    return np.hypot(x - (x1 + t * dx), z - (z1 + t * dz))


# ---------------------------------------------------------------- terrain

def terrain(bpp):
    """Heights (Minecraft Y, float) and land/river masks on a grid of SIZE / bpp pixels."""
    n = SIZE // bpp
    c = (np.arange(n) + 0.5) * bpp - HALF
    x, z = np.meshgrid(c, c)
    t = terrain_at(x, z)
    return x, z, t["h"], t["land"], t["river"]


def terrain_at(x, z):
    """Everything about the ground at world coordinates x, z (arrays of the same shape)."""
    # bend the coordinates so the disc edges become bays, capes and peninsulas
    wx = x + 480 * fractal(x, z, 1900, 4, SEED + 1)
    wz = z + 480 * fractal(x, z, 1900, 4, SEED + 2)
    wx = wx + 140 * fractal(wx, wz, 520, 4, SEED + 11)
    wz = wz + 140 * fractal(wx, wz, 520, 4, SEED + 12)
    f = np.full(x.shape, -1.0)
    for bx, bz, r in WEST + EAST + [(i[1], i[2], i[3]) for i in ISLANDS]:
        f = np.maximum(f, 1 - ((wx - bx) ** 2 + (wz - bz) ** 2) / (r * r))
    for bx, bz, r in BAYS:
        f = np.minimum(f, ((wx - bx) ** 2 + (wz - bz) ** 2) / (r * r) - 1)
    f = f + 0.16 * fractal(x, z, 260, 5, SEED + 3)
    # keep an open ocean ring along the map edge
    edge = np.maximum(np.abs(x), np.abs(z))
    f = f - 1.5 * smoothstep(HALF - 450, HALF - 80, edge)
    land = f > 0
    inland = np.clip(f, 0, 1)

    # a narrow beach, then lowland rising inland
    h = SEA + 1 + 5 * smoothstep(0, 0.04, inland) + 12 * smoothstep(0.04, 0.4, inland)
    hills = (fractal(x, z, 700, 6, SEED + 4) + 1) / 2
    # more than half the land is hill country, with rolling plains between
    hilly = smoothstep(-0.35, 0.2, fractal(x, z, 1700, 3, SEED + 8))
    h = h + (12 + 60 * hilly) * hills * smoothstep(0.03, 0.4, inland)
    # foothills: sharper, smaller ridges on top, strongest in the hill country
    h = h + 22 * hilly * ridged(x, z, 420, 4, SEED + 40) * smoothstep(0.05, 0.45, inland)
    mtn = np.maximum(smoothstep(-1650, -2600, x), smoothstep(1950, 2850, x))
    mtn = np.maximum(mtn, 0.7 * smoothstep(900, 400, np.hypot(x - 900, z + 1950)))  # a smaller range in the north-east
    h = h + 135 * mtn * ridged(x, z, 1100, 5, SEED + 5) * smoothstep(0.08, 0.5, inland)

    # downtown: flat ground at Y 68
    dc = np.hypot(x - CITY[0], z - CITY[1])
    w = 1 - smoothstep(CITY_FLAT, CITY_FLAT + 330, dc)
    h = h * (1 - w) + 68 * w

    # rivers, wobbling a little; they only cut through land
    river = np.zeros(x.shape, bool)
    rx = x + 150 * fractal(x, z, 900, 3, SEED + 6) + 35 * fractal(x, z, 220, 3, SEED + 9)
    rz = z + 150 * fractal(x, z, 900, 3, SEED + 7) + 35 * fractal(x, z, 220, 3, SEED + 10)
    for path in RIVERS:
        d = np.full(x.shape, 1e9)
        for p, q in zip(path, path[1:]):
            d = np.minimum(d, seg_dist(rx, rz, p, q))
        half = 14
        bank = smoothstep(half, half + 70, d)
        h = np.where(land, h * bank + (SEA + 4) * (1 - bank), h)
        river |= land & (d < half)
    h = np.where(river, SEA - 3, h)

    # sea floor: shallow by the coast, deeper offshore
    depth = smoothstep(0, 0.9, -f)
    h = np.where(land, h, SEA - 2 - 38 * depth)
    return {"h": np.clip(h, 8, 255), "land": land & ~river, "river": river, "inland": inland, "city": dc}


# ---------------------------------------------------------------- sketch

def colour(h, land, river):
    img = np.zeros(h.shape + (3,), np.float64)
    stops = [  # land: Y -> colour
        (SEA, (219, 205, 155)), (SEA + 2.5, (214, 200, 150)), (SEA + 4, (120, 178, 92)), (80, (92, 160, 76)),
        (95, (82, 140, 66)), (115, (128, 146, 80)), (140, (150, 128, 90)), (175, (128, 116, 106)), (205, (150, 146, 142)),
        (230, (240, 240, 245)),
    ]
    ys = np.array([s[0] for s in stops], float)
    for ch in range(3):
        img[..., ch] = np.interp(h, ys, [s[1][ch] for s in stops])
    sea_cols = np.array([(28, 64, 120), (52, 112, 170), (84, 150, 196)], float)
    t = np.clip((h - (SEA - 40)) / 38, 0, 1)[..., None]  # 0 deep, 1 shallow
    water = sea_cols[0] * (1 - t) + sea_cols[2] * t
    img = np.where(land[..., None], img, water)
    img[river] = (70, 140, 200)
    # hillshade, light from the north-west
    gy, gx = np.gradient(np.where(land, h, SEA))
    shade = np.clip(1 + (-gx - gy) * 0.09, 0.55, 1.35)
    img = np.where(land[..., None], img * shade[..., None], img)
    return np.clip(img, 0, 255).astype(np.uint8)


def sketch(out, bpp=5):
    x, z, h, land, river = terrain(bpp)
    n = h.shape[0]
    base = Image.fromarray(colour(h, land, river))
    panel = 360
    img = Image.new("RGB", (n + panel, n), (22, 24, 30))
    img.paste(base, (0, 0))
    d = ImageDraw.Draw(img, "RGBA")
    font = lambda s, b=False: ImageFont.truetype("/usr/share/fonts/truetype/dejavu/DejaVuSans%s.ttf" % ("-Bold" if b else ""), s)
    P = lambda wx, wz: ((wx + HALF) / bpp, (wz + HALF) / bpp)

    # 1000-block grid with coordinates
    for k in range(-3000, 3001, 1000):
        a = P(k, 0)[0]
        d.line([(a, 0), (a, n)], fill=(255, 255, 255, 38), width=1)
        d.line([(0, a), (n, a)], fill=(255, 255, 255, 38), width=1)
        d.text((a + 3, 3), str(k), font=font(12), fill=(255, 255, 255, 150))
        d.text((3, a + 3), str(k), font=font(12), fill=(255, 255, 255, 150))

    # starting world border (dashed)
    sx0, sz0 = P(CITY[0] - START_BORDER / 2, CITY[1] - START_BORDER / 2)
    sx1, sz1 = P(CITY[0] + START_BORDER / 2, CITY[1] + START_BORDER / 2)
    for (ax, az, bx, bz) in [(sx0, sz0, sx1, sz0), (sx1, sz0, sx1, sz1), (sx1, sz1, sx0, sz1), (sx0, sz1, sx0, sz0)]:
        L = math.hypot(bx - ax, bz - az)
        for s in range(0, int(L), 14):
            t0, t1 = s / L, min(1, (s + 8) / L)
            d.line([(ax + (bx - ax) * t0, az + (bz - az) * t0), (ax + (bx - ax) * t1, az + (bz - az) * t1)], fill=(255, 220, 60, 230), width=3)

    def label(text, wx, wz, size=16, bold=True, fill=(255, 255, 255)):
        px, pz = P(wx, wz)
        f = font(size, bold)
        w = d.textlength(text, font=f)
        d.text((px - w / 2, pz - size / 2), text, font=f, fill=fill, stroke_width=3, stroke_fill=(0, 0, 0, 200))

    label("WEST CONTINENT", -1500, -1250, 30)
    label("EAST CONTINENT", 1900, 250, 30)
    for name, ix, iz, r in ISLANDS:
        if ix > 2000:
            label(name, ix - r - 380, iz, 15)  # beside it: below would land on the east continent
        else:
            label(name, ix, iz - r - 150 if iz > -2500 else iz + r + 170, 15)
    label("Mountains", -2750, -1700, 14, False, (235, 235, 235))
    label("Mountains", 2800, -1000, 14, False, (235, 235, 235))
    label("The Strait: bridges or a ferry", 40, -900, 15, True, (200, 230, 255))
    # the city
    cx, cz = P(*CITY)
    rr = CITY_FLAT / bpp
    d.ellipse([cx - rr, cz - rr, cx + rr, cz + rr], outline=(255, 90, 70, 255), width=3)
    star = [(cx + (12 if i % 2 == 0 else 5) * math.sin(i * math.pi / 5), cz - (12 if i % 2 == 0 else 5) * math.cos(i * math.pi / 5)) for i in range(10)]
    d.polygon(star, fill=(255, 90, 70), outline=(0, 0, 0))
    label("Realm City", CITY[0], CITY[1] - CITY_FLAT - 90, 18, True, (255, 200, 190))

    # north arrow and scale bar
    d.polygon([(n - 40, 20), (n - 50, 48), (n - 30, 48)], fill=(255, 255, 255))
    d.text((n - 45, 50), "N", font=font(14, True), fill=(255, 255, 255))
    sb = 1000 / bpp
    d.rectangle([20, n - 34, 20 + sb, n - 26], fill=(255, 255, 255))
    d.text((20, n - 24), "1000 blocks", font=font(12), fill=(255, 255, 255))

    # side panel
    X = n + 20
    d.text((X, 18), "Realm City map sketch", font=font(20, True), fill=(255, 255, 255))
    d.text((X, 46), "7000 x 7000 blocks, seen from above", font=font(13), fill=(190, 190, 190))
    d.text((X, 64), "1 pixel = %d blocks" % bpp, font=font(13), fill=(190, 190, 190))
    land_pct = 100 * land.mean()
    rows = [
        ((28, 64, 120), "Deep ocean"), ((84, 150, 196), "Shallow sea"), ((219, 205, 155), "Beach"),
        ((92, 160, 76), "Lowland (Y 64-95)"), ((128, 146, 80), "Hills (Y 95-140)"), ((128, 116, 106), "Mountains (Y 140-210)"),
        ((240, 240, 245), "Snow peaks (Y 210+)"), ((70, 140, 200), "Rivers"),
    ]
    y0 = 100
    for col, t in rows:
        d.rectangle([X, y0, X + 18, y0 + 18], fill=col, outline=(0, 0, 0))
        d.text((X + 28, y0 + 1), t, font=font(14), fill=(230, 230, 230))
        y0 += 28
    y0 += 10
    d.polygon([(X + 9 + 9 * math.sin(i * math.pi / 5) * (1 if i % 2 == 0 else 0.45), y0 + 9 - 9 * math.cos(i * math.pi / 5) * (1 if i % 2 == 0 else 0.45)) for i in range(10)], fill=(255, 90, 70))
    d.text((X + 28, y0 + 1), "Realm City: flat ground, Y 68", font=font(14), fill=(230, 230, 230))
    y0 += 28
    for s in range(0, 18, 7):
        d.line([(X + s, y0 + 9), (X + s + 4, y0 + 9)], fill=(255, 220, 60), width=3)
    d.text((X + 28, y0 + 1), "Starting world border", font=font(14), fill=(230, 230, 230))
    y0 += 40
    notes = [
        "Land: %d%% of the map" % round(land_pct),
        "Sea level Y %d; open ocean along the edge" % SEA,
        "",
        "Two continents across a strait.",
        "The Strait Isle is a stepping stone",
        "for bridges between them.",
        "",
        "Realm City sits where the river",
        "meets the strait: a port and a",
        "flat downtown about 840 blocks",
        "across.",
        "",
        "Players start inside the yellow",
        "border (%d x %d). The rest of" % (START_BORDER, START_BORDER),
        "the map opens as the city grows.",
        "",
        "A first sketch: the coast shapes,",
        "heights and city spot can change.",
    ]
    for t in notes:
        d.text((X, y0), t, font=font(14), fill=(220, 220, 220))
        y0 += 21
    img.save(out)
    print("saved %s (%dx%d), land %.1f%%" % (out, img.width, img.height, land_pct))


# ---------------------------------------------------------------- full size, for WorldPainter

# WorldPainter terrain ids (the order of org.pepsoft.worldpainter.Terrain)
T_GRASS, T_SAND, T_GRAVEL, T_CLAY, T_SNOW, T_STONE_MIX, T_PODZOL = 0, 2, 10, 11, 8, 75, 50
STRIP = 200  # rows per work unit


def _strip(z0):
    """One strip of the full map, one pixel per block, with a row of margin each side for slopes."""
    rows = np.arange(z0 - 1, min(z0 + STRIP, SIZE) + 1)
    c = np.arange(SIZE) + 0.5 - HALF
    x, z = np.meshgrid(c, rows + 0.5 - HALF)
    t = terrain_at(x, z)
    h, land, river, inland, city = t["h"], t["land"], t["river"], t["inland"], t["city"]
    gz, gx = np.gradient(h)
    slope = np.hypot(gx, gz)  # blocks of rise per block
    keep = slice(1, -1)
    h, land, river, inland, city, slope, x, z = (a[keep] for a in (h, land, river, inland, city, slope, x, z))

    rough = fractal(x, z, 90, 3, SEED + 30)  # breaks up the edges between ground types
    ter = np.full(h.shape, T_GRASS, np.uint8)
    water = ~land
    ter[water & (h >= SEA - 14 + 4 * rough)] = T_SAND
    ter[water & (h < SEA - 14 + 4 * rough)] = T_GRAVEL
    ter[water & (fractal(x, z, 160, 3, SEED + 31) > 0.45)] = T_CLAY
    ter[river] = T_GRAVEL
    ter[river & (rough > 0.25)] = T_SAND
    beach = land & (inland < 0.045 + 0.02 * rough) & (h < SEA + 5) & (city > CITY_FLAT + 60)
    ter[beach] = T_SAND
    rock = land & ((slope > 0.95 + 0.15 * rough) | (h > 150 + 14 * rough))
    ter[rock] = T_STONE_MIX
    snow = land & (h > 196 + 10 * rough)
    ter[snow] = T_SNOW

    # forests: broadleaf in the lowlands, pines higher up, scattered trees on open grass; none downtown
    open_ground = land & ~beach & ~rock & (city > CITY_FLAT + 250)
    fn = fractal(x, z, 650, 4, SEED + 20)
    broad = np.where(open_ground & (h < 135), np.maximum(smoothstep(-0.3, 0.15, fn), 0.2) * (1 - smoothstep(120, 135, h)), 0)
    pn = fractal(x, z, 500, 4, SEED + 21)
    pine = np.where(open_ground & (h > 110), smoothstep(-0.35, 0.1, pn) * smoothstep(110, 125, h), 0)
    ter[(pine > 0.5) & (rough > 0)] = T_PODZOL
    frost = land & (h > 175 + 10 * rough)
    return (z0, np.round(h * 257).astype(np.uint16), ter, np.round(broad * 15).astype(np.uint8),
            np.round(pine * 15).astype(np.uint8), (frost * 255).astype(np.uint8), (river * 255).astype(np.uint8))


def heightmap(out_dir):
    import os
    from multiprocessing import Pool
    os.makedirs(out_dir, exist_ok=True)
    names = ["height", "terrain", "forest", "pines", "frost", "river"]
    outs = [np.zeros((SIZE, SIZE), np.uint16)] + [np.zeros((SIZE, SIZE), np.uint8) for _ in names[1:]]
    with Pool() as pool:
        for i, (z0, *parts) in enumerate(pool.imap_unordered(_strip, range(0, SIZE, STRIP))):
            for o, p in zip(outs, parts):
                o[z0:z0 + p.shape[0]] = p
            print("strip %d/%d" % (i + 1, -(-SIZE // STRIP)), flush=True)
    Image.frombytes("I;16", (SIZE, SIZE), outs[0].astype("<u2").tobytes()).save(os.path.join(out_dir, "height.png"))
    for name, o in zip(names[1:], outs[1:]):
        Image.fromarray(o).save(os.path.join(out_dir, name + ".png"))
    print("heights Y %.1f-%.1f; terrain ids %s" % (outs[0].min() / 257, outs[0].max() / 257, sorted(np.unique(outs[1]).tolist())))


if __name__ == "__main__":
    if len(sys.argv) >= 3 and sys.argv[1] == "sketch":
        sketch(sys.argv[2], int(sys.argv[3]) if len(sys.argv) > 3 else 5)
    elif len(sys.argv) == 3 and sys.argv[1] == "heightmap":
        heightmap(sys.argv[2])
    else:
        print(__doc__)
