#!/usr/bin/env python3
"""Builds the Box resource pack from src/main/resources/box-models.json.

Each model becomes item models moddedrealms:<id> (the still parts) and moddedrealms:<id>_anim (the moving parts,
moved so their pivot is the model centre, which is what an item display turns round). Only vanilla textures are
used, so the pack is small. Output: resourcepack/hosted/box-<sha1[:10]>.zip; prints the sha1 for config.yml.
Run: python3 resourcepack/build_pack.py  (from minecraft-box/)
"""
import hashlib, io, json, os, struct, sys, zipfile, zlib

HERE = os.path.dirname(os.path.abspath(__file__))
SPEC = os.path.join(HERE, "..", "src", "main", "resources", "box-models.json")
OUT = os.path.join(HERE, "hosted")

def texture(part):
    return part.get("t") or "minecraft:block/" + part["m"].lower()

def elements(parts, shift=(0, 0, 0)):
    tex, out = {}, []
    for p in parts:
        t = tex.setdefault(texture(p), str(len(tex)))
        frm = [round(p["from"][i] + shift[i], 3) for i in range(3)]
        to = [round(p["to"][i] + shift[i], 3) for i in range(3)]
        for v in frm + to:
            if v < -16 or v > 32:
                sys.exit(f"cuboid outside -16..32 after shift: {p} -> {frm} {to}")
        face = {"uv": [0, 0, 16, 16], "texture": "#" + t}
        out.append({"from": frm, "to": to, "faces": {f: dict(face) for f in ("north", "east", "south", "west", "up", "down")}})
    textures = {k: path for path, k in tex.items()}
    textures["particle"] = textures[next(iter(textures))] if textures else "minecraft:block/stone"
    return {"textures": textures, "elements": out}

def png(w, h, px):
    """px(x, y) -> (r, g, b, a). Plain stdlib PNG writer."""
    raw = b"".join(b"\x00" + bytes(c for x in range(w) for c in px(x, y)) for y in range(h))
    chunk = lambda t, d: struct.pack(">I", len(d)) + t + d + struct.pack(">I", zlib.crc32(t + d) & 0xffffffff)
    return (b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", struct.pack(">IIBBBBB", w, h, 8, 6, 0, 0, 0))
            + chunk(b"IDAT", zlib.compress(raw, 9)) + chunk(b"IEND", b""))

def grey(v, a=255):
    v = max(0, min(255, int(v)))
    return (v, v, v, a)

def wing_texture():
    """Our own elytra wings (64x32, the vanilla elytra layout), light grey so the dye tint shows the tier's colour.
    The wing is a 10x20x2 box at uv (22, 0): front face x 24..33, back x 36..45, sides x 22..23 / 34..35, rows 2..21."""
    def face(fx, y):  # fx 0..9 (0 = hinge side), y 0..19 (0 = shoulder)
        if y >= 17 and (fx + (y - 17)) % 3 == 0 and fx > 1:
            return (0, 0, 0, 0)  # notched feather tips
        if y == 19 and fx % 2 == 1:
            return (0, 0, 0, 0)
        v = 250 - y * 2.2 - fx * 1.5
        if (fx + y) % 4 == 0 or (fx - y // 2) % 5 == 0:
            v -= 26  # feather vanes
        if fx == 9 or y == 0 or fx == 0:
            v -= 55  # outline
        return grey(v)
    def px(x, y):
        if 24 <= x <= 33 and 2 <= y <= 21:
            return face(x - 24, y - 2)
        if 36 <= x <= 45 and 2 <= y <= 21:
            return face(45 - x, y - 2)
        if (22 <= x <= 23 or 34 <= x <= 35) and 2 <= y <= 21:
            return (0, 0, 0, 0) if y >= 19 and x in (22, 35) else grey(175 - y * 2)
        if 24 <= x <= 43 and 0 <= y <= 1:
            return grey(200)
        return (0, 0, 0, 0)
    return png(64, 32, px)

ICON = [  # left half of the 16x16 icon; the right half is its mirror. # outline, o light, m shade
    "........",
    "...#####",
    "..#oooo#",
    ".#ooooo#",
    ".#oooom#",
    "#oomoom#",
    "#ooommm#",
    "#oomom#.",
    "#ooomm#.",
    "#omom#..",
    "#oomm#..",
    "#omm#...",
    "#om#....",
    "#m#.....",
    "##......",
    "........",
]

def icon_texture():
    def px(x, y):
        c = ICON[y][x if x < 8 else 15 - x]
        return {"#": grey(70), "o": grey(245), "m": grey(185)}.get(c, (0, 0, 0, 0))
    return png(16, 16, px)

def elytra_files():
    """Box elytra carry a dyed_color (their tier's colour): wings and icon are tinted with it. Plain elytra look vanilla."""
    vanilla = {"type": "minecraft:condition", "property": "minecraft:broken",
               "on_true": {"type": "minecraft:model", "model": "minecraft:item/broken_elytra"},
               "on_false": {"type": "minecraft:model", "model": "minecraft:item/elytra"}}
    dyed = {"type": "minecraft:model", "model": "moddedrealms:item/elytra", "tints": [{"type": "minecraft:dye", "default": -1}]}
    return {
        "assets/minecraft/items/elytra.json": json.dumps({"model": {
            "type": "minecraft:condition", "property": "minecraft:has_component", "component": "minecraft:dyed_color",
            "on_true": dyed, "on_false": vanilla}}, indent=1),
        "assets/moddedrealms/models/item/elytra.json": json.dumps(
            {"parent": "minecraft:item/generated", "textures": {"layer0": "moddedrealms:item/elytra"}}, indent=1),
        "assets/moddedrealms/textures/item/elytra.png": icon_texture(),
        # wings: undyed elytra keep a vanilla-like lavender grey
        "assets/minecraft/equipment/elytra.json": json.dumps({"layers": {"wings": [
            {"texture": "moddedrealms:elytra", "dyeable": {"color_when_undyed": 0xA9A6C4}}]}}, indent=1),
        "assets/moddedrealms/textures/entity/equipment/wings/elytra.png": wing_texture(),
    }

def main():
    spec = json.load(open(SPEC))
    files = {
        "pack.mcmeta": json.dumps({"pack": {"description": [{"text": "Moddedrealms Box", "color": "#E0B53A"},
                                                             {"text": " - machines, vehicles, elytra", "color": "gray"}],
                                            "min_format": 75, "max_format": 99}}, indent=1),
    }
    for mid, m in spec.items():
        if mid.startswith("_") or "pack" in m:
            continue  # variants reuse another model's item model
        models = {mid: elements(m["parts"])}
        if "anim" in m:
            px, py, pz = m["anim"]["pivot"]
            models[mid + "_anim"] = elements(m["anim"]["parts"], (8 - px, 8 - py, 8 - pz))
        for name, model in models.items():
            files[f"assets/moddedrealms/models/item/{name}.json"] = json.dumps(model, indent=1)
            files[f"assets/moddedrealms/items/{name}.json"] = json.dumps(
                {"model": {"type": "minecraft:model", "model": f"moddedrealms:item/{name}"}}, indent=1)
    files.update(elytra_files())
    buf = io.BytesIO()
    with zipfile.ZipFile(buf, "w", zipfile.ZIP_DEFLATED) as z:
        for name in sorted(files):
            info = zipfile.ZipInfo(name, date_time=(2026, 1, 1, 0, 0, 0))
            info.compress_type = zipfile.ZIP_DEFLATED
            z.writestr(info, files[name] if isinstance(files[name], bytes) else files[name].encode())
    data = buf.getvalue()
    sha1 = hashlib.sha1(data).hexdigest()
    os.makedirs(OUT, exist_ok=True)
    for old in os.listdir(OUT):
        if old.startswith("box-") and old.endswith(".zip"):
            os.remove(os.path.join(OUT, old))
    path = os.path.join(OUT, f"box-{sha1[:10]}.zip")
    open(path, "wb").write(data)
    print(path)
    print(sha1)

main()
