"""Preview pictures of the models: python3 preview.py OUT_DIR [model ...]"""
import os, sys, math
import numpy as np
from PIL import Image
import textures
from textures import TEX, FIT
from models import MODELS, WHEELS, CAR_SCALE, car_parts
from citykit import Scene

_cache = {}
VANILLA = os.environ.get("VANILLA_TEX", "")


def lookup(name):
    if name not in _cache:
        if name.startswith("minecraft:"):
            im = Image.open(os.path.join(VANILLA, name.split("/")[-1] + ".png")).convert("RGBA")
            im = im.crop((0, 0, im.width, im.width))
        else:
            im = TEX[name]().convert("RGBA")
        _cache[name] = np.asarray(im).astype(np.float32)
    return _cache[name]


def scene():
    return Scene(lookup, FIT)


def place(sc, name, x, y, z, yaw=0.0, door_open=0.0):
    """Puts a model's bottom centre at (x, y, z); a car body brings its doors, wheels and steering wheel."""
    m = MODELS[name]
    s = m.scale
    if name.startswith("car_saloon_"):
        a = math.radians(yaw)
        for part, (px, py, pz), extra in car_parts(name[len("car_saloon_"):], door_open):
            lx, lz = (px - 8) / 16 * s, (pz - 8) / 16 * s
            dx, dz = lx * math.cos(a) - lz * math.sin(a), lx * math.sin(a) + lz * math.cos(a)
            sc.add(MODELS[part], (x + dx, y + py / 16 * s, z + dz), yaw + extra)
        return
    sc.add(m, (x, y - m.base / 16 * s, z), yaw)


def ground(sc, x0, z0, n, tex="minecraft:block/gray_concrete", y=0):
    for x in range(x0, x0 + n):
        for z in range(z0, z0 + n):
            sc.cube(x, y - 1, z, tex)


if __name__ == "__main__":
    out = sys.argv[1]
    os.makedirs(out, exist_ok=True)
    names = sys.argv[2:] or [n for n in MODELS if n != "car_wheel" and not n.startswith(("car_door", "car_steering"))]
    for n in names:
        m = MODELS[n]
        sc = scene()
        ground(sc, -4, -4, 8, "minecraft:block/smooth_stone")
        place(sc, n, 0, 0, 0, 0)
        size = max(1.0, 48 / 16 * m.scale * 0.6)
        h = 0.6 * size
        img1 = sc.render((size * 1.6, h + size * 0.6, size * 1.9), (0, h * 0.5, 0), (480, 360))
        img2 = sc.render((-size * 1.7, h + size * 0.5, -size * 1.5), (0, h * 0.5, 0), (480, 360))
        im = Image.new("RGB", (960, 360))
        im.paste(img1, (0, 0)); im.paste(img2, (480, 0))
        im.save(os.path.join(out, n + ".png"))
        print(n)
