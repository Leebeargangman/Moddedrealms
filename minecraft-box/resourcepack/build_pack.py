#!/usr/bin/env python3
"""Builds the Box resource pack from src/main/resources/box-models.json.

Each model becomes item models moddedrealms:<id> (the still parts) and moddedrealms:<id>_anim (the moving parts,
moved so their pivot is the model centre, which is what an item display turns round). Only vanilla textures are
used, so the pack is small. Output: resourcepack/hosted/box-<sha1[:10]>.zip; prints the sha1 for config.yml.
Run: python3 resourcepack/build_pack.py  (from minecraft-box/)
"""
import hashlib, io, json, os, sys, zipfile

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

def main():
    spec = json.load(open(SPEC))
    files = {
        "pack.mcmeta": json.dumps({"pack": {"description": [{"text": "Moddedrealms Box", "color": "#E0B53A"},
                                                             {"text": " - machines and vehicles", "color": "gray"}],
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
    buf = io.BytesIO()
    with zipfile.ZipFile(buf, "w", zipfile.ZIP_DEFLATED) as z:
        for name in sorted(files):
            info = zipfile.ZipInfo(name, date_time=(2026, 1, 1, 0, 0, 0))
            info.compress_type = zipfile.ZIP_DEFLATED
            z.writestr(info, files[name])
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
