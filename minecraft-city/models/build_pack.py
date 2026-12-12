#!/usr/bin/env python3
"""Builds the Realm City resource pack from models.py and textures.py.

Each model becomes the item model realmcity:<name> (shown with an item display: paper with the item_model
component). Textures are drawn by textures.py and saved square, a power of two in size.
Output: OUT_DIR/realmcity-<sha1[:10]>.zip; prints the path and the sha1.
Run: python3 build_pack.py [OUT_DIR]   (default: ./hosted)
"""
import hashlib, io, json, os, sys, zipfile
from PIL import Image
from textures import TEX, FIT
from models import MODELS

HERE = os.path.dirname(os.path.abspath(__file__))


def square(im):
    n = 16
    while n < max(im.size):
        n *= 2
    return im if im.size == (n, n) else im.resize((n, n), Image.LANCZOS if min(im.size) > 16 else Image.NEAREST)


def build(out_dir):
    files = {"pack.mcmeta": json.dumps({"pack": {
        "description": [{"text": "Realm City", "color": "#F08A5D"}, {"text": " - test set", "color": "gray"}],
        "min_format": 75, "max_format": 99}}, indent=1).encode()}
    used = set()
    for name, m in MODELS.items():
        files[f"assets/realmcity/models/item/{name}.json"] = json.dumps(m.json(FIT), indent=1).encode()
        files[f"assets/realmcity/items/{name}.json"] = json.dumps(
            {"model": {"type": "minecraft:model", "model": f"realmcity:item/{name}"}}, indent=1).encode()
        used.update(t for t in m.textures() if ":" not in t)
    for t in sorted(used):
        if t not in TEX:
            sys.exit(f"missing texture {t}")
        buf = io.BytesIO()
        square(TEX[t]().convert("RGBA")).save(buf, "PNG", optimize=True)
        files[f"assets/realmcity/textures/block/{t}.png"] = buf.getvalue()
    buf = io.BytesIO()
    with zipfile.ZipFile(buf, "w", zipfile.ZIP_DEFLATED) as z:
        for name in sorted(files):
            info = zipfile.ZipInfo(name, date_time=(2026, 1, 1, 0, 0, 0))
            info.compress_type = zipfile.ZIP_DEFLATED
            z.writestr(info, files[name])
    data = buf.getvalue()
    sha1 = hashlib.sha1(data).hexdigest()
    os.makedirs(out_dir, exist_ok=True)
    for old in os.listdir(out_dir):
        if old.startswith("realmcity-") and old.endswith(".zip"):
            os.remove(os.path.join(out_dir, old))
    path = os.path.join(out_dir, f"realmcity-{sha1[:10]}.zip")
    open(path, "wb").write(data)
    return path, sha1, len(used), len(data)


if __name__ == "__main__":
    path, sha1, n, size = build(sys.argv[1] if len(sys.argv) > 1 else os.path.join(HERE, "hosted"))
    print(path)
    print(sha1)
    print(f"{len(MODELS)} models, {n} textures, {size / 1024:.0f} KB")
