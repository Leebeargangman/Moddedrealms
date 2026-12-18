#!/usr/bin/env python3
"""Builds the Realm City resource pack from models.py and textures.py.

Each model becomes the item model realmcity:<name> (shown with an item display: paper with the item_model
component). Textures are drawn by textures.py and saved square, a power of two in size.
Output: OUT_DIR/realmcity-<sha1[:10]>.zip; prints the path and the sha1.
Run: python3 build_pack.py [OUT_DIR]   (default: ./hosted)
"""
import hashlib, io, json, os, sys, tempfile, zipfile
import numpy as np
from PIL import Image
from textures import TEX, FIT
from models import MODELS, GUNS
import catalog
import sounds
import transit
import navigation
import signals
import medical

HERE = os.path.dirname(os.path.abspath(__file__))


def square(im):
    n = 16
    while n < max(im.size):
        n *= 2
    return im if im.size == (n, n) else im.resize((n, n), Image.LANCZOS if min(im.size) > 16 else Image.NEAREST)


SUBTITLES = {"police.ticket": "Ticket prints", "insurance.claim": "Insurance claim approved",
             "medical.bandage": "Gauze rustles", "medical.inject": "Injector clicks",
             "medical.down": "Heartbeat thuds", "medical.revive": "Player revived",
             "autopilot.on": "Autopilot engaged", "autopilot.off": "Take the wheel",
             "autopilot.arrive": "Destination reached", "gps.turn": "Turn approaching",
             "bus.door_open": "Bus doors open", "bus.door_close": "Bus doors close",
             "bus.bell": "Stop bell rings", "bus.next_stop": "Next stop chime",
             "engine": "Car engine", "start": "Car starts", "stop": "Car engine stops", "door_open": "Car door opens",
             "door_close": "Car door shuts", "horn": "Car horn", "skid": "Tyres squeal", "crash": "Car crashes", "lock": "Car locks",
             "pistol": "Pistol shot", "carbine": "Rifle shot", "taser": "Taser crackles", "reload": "Gun reloads", "empty": "Gun clicks empty",
             "cuffs": "Handcuffs click", "wail": "Siren wails", "yelp": "Siren yelps", "hilo": "Two-tone siren", "tyre": "Tyre bursts"}


def icon_display(m):
    """How a model looks as an item (menus, hand): shrunk to fit a slot. Item displays use 'none', left alone."""
    lo = [min(b.frm[i] for b in m.boxes) for i in range(3)]
    hi = [max(b.to[i] for b in m.boxes) for i in range(3)]
    size = max(hi[i] - lo[i] for i in range(3))
    k = min(1.0, 16 / max(size, 1))
    centre = np.array([(lo[i] + hi[i]) / 2 - 8 for i in range(3)])
    sc = 0.625 * k
    rx, ry = np.radians(30), np.radians(225)  # Minecraft applies translation, then rotation (x, then y), then scale
    Rx = np.array([[1, 0, 0], [0, np.cos(rx), -np.sin(rx)], [0, np.sin(rx), np.cos(rx)]])
    Ry = np.array([[np.cos(ry), 0, np.sin(ry)], [0, 1, 0], [-np.sin(ry), 0, np.cos(ry)]])
    t = [round(float(v), 3) for v in np.clip(-(Rx @ Ry @ (centre * sc)), -80, 80)]
    gui = {"rotation": [30, 225, 0], "translation": t, "scale": [round(sc, 3)] * 3}
    hand = {"rotation": [0, 45, 0], "translation": [0, 2, 0], "scale": [round(0.4 * k, 3)] * 3}
    return {"gui": gui, "ground": {"scale": [round(0.25 * k, 3)] * 3}, "fixed": {"scale": [round(0.5 * k, 3)] * 3},
            "thirdperson_righthand": hand, "firstperson_righthand": hand, "head": {"scale": [round(0.6 * k, 3)] * 3}}


def gun_display(m, scale):
    """Guns and cuffs: the muzzle (+z) points where you look in first person, forward from the hand in third
    person, and to the right in menus."""
    k = round(scale, 3)
    return {"firstperson_righthand": {"rotation": [0, 180, 0], "translation": [0, 1.5, 0], "scale": [k] * 3},
            "firstperson_lefthand": {"rotation": [0, 180, 0], "translation": [0, 1.5, 0], "scale": [k] * 3},
            "thirdperson_righthand": {"rotation": [-90, 0, 0], "translation": [0, 3, 1], "scale": [round(k * 0.7, 3)] * 3},
            "thirdperson_lefthand": {"rotation": [-90, 0, 0], "translation": [0, 3, 1], "scale": [round(k * 0.7, 3)] * 3},
            "gui": {"rotation": [0, 90, 0], "translation": [0, 0, 0], "scale": [round(k * 0.95, 3)] * 3},
            "ground": {"scale": [round(k * 0.5, 3)] * 3}, "fixed": {"rotation": [0, 90, 0], "scale": [k] * 3}}


def build(out_dir):
    files = {"pack.mcmeta": json.dumps({"pack": {
        "description": [{"text": "Realm City", "color": "#F08A5D"}, {"text": " - models, furniture, cars", "color": "gray"}],
        "min_format": 75, "max_format": 99}}, indent=1).encode()}
    used = set()
    for name, m in {**MODELS, **transit.MODELS, **navigation.MODELS, **signals.MODELS, **medical.MODELS}.items():
        j = m.json(FIT)
        j["display"] = gun_display(m, GUNS[name]) if name in GUNS else icon_display(m)
        if name in medical.MODELS:
            j["display"]["gui"] = {"rotation": [12, -16, 0], "scale": [.9]*3}
        if name in ("travel_card", "ticket", "insurance_card"):
            j["display"]["gui"] = {"rotation": [0, 0, 0], "scale": [1.1]*3}
            for side, angle in (("right", -18), ("left", 18)):
                j["display"]["firstperson_"+side+"hand"] = {
                    "rotation": [0, angle, 0], "translation": [0, 2, 0], "scale": [.42]*3}
        if name in ("hacking_device", "phone2"):
            j["display"]["gui"] = {"rotation": [8, -16, 0], "translation": [0, -1, 0], "scale": [.85]*3}
            for side, angle in (("right", -12), ("left", 12)):
                j["display"]["firstperson_"+side+"hand"] = {
                    "rotation": [8, angle, 0], "translation": [0, 2, 0], "scale": [.43]*3}
        files[f"assets/realmcity/models/item/{name}.json"] = json.dumps(j, indent=1).encode()
        files[f"assets/realmcity/items/{name}.json"] = json.dumps(
            {"model": {"type": "minecraft:model", "model": f"realmcity:item/{name}"}}, indent=1).encode()
        used.update(t for t in m.textures() if ":" not in t)
    for t in sorted(used):
        if t not in TEX:
            sys.exit(f"missing texture {t}")
        buf = io.BytesIO()
        square(TEX[t]().convert("RGBA")).save(buf, "PNG", optimize=True)
        files[f"assets/realmcity/textures/block/{t}.png"] = buf.getvalue()
    navigation.extras(files)
    # car sounds (made by sounds.py) and their subtitles
    with tempfile.TemporaryDirectory() as tmp:
        entries = sounds.write(tmp)
        for f in sorted(os.listdir(tmp)):
            files[f"assets/realmcity/sounds/car/{f}"] = open(os.path.join(tmp, f), "rb").read()
    files["assets/realmcity/sounds.json"] = json.dumps(entries, indent=1).encode()
    subtitles = {}
    for event, entry in entries.items():
        key = event if event in SUBTITLES else event.split(".")[1].rstrip("0123456789")
        subtitles[entry["subtitle"]] = SUBTITLES.get(key, event)
    files["assets/realmcity/lang/en_us.json"] = json.dumps(subtitles, indent=1).encode()
    catalog.write(catalog.PLUGIN_RES)  # the plugin's copy of the model list and car layout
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
    with zipfile.ZipFile(path) as pack:
        count = sum(f.startswith("assets/realmcity/items/") for f in pack.namelist())
    print(f"{count} models, {n} textures, {size / 1024:.0f} KB")
