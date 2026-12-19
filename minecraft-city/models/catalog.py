#!/usr/bin/env python3
"""Writes furniture.json for the city plugin: every model the plugin can place (with its display scale, size and
seats) and the car layout (where the doors, seats, wheels and steering wheel sit).

    python3 catalog.py OUT.json     (build_pack.py also writes it into the plugin's resources)
"""
import json, os, sys
from models import MODELS, CAR
from vehicles import VEHICLES
import town

HERE = os.path.dirname(os.path.abspath(__file__))
PLUGIN_RES = os.path.join(HERE, "..", "plugin", "src", "main", "resources", "furniture.json")

# model -> seat spots in model units (x, z) and the seat height in model units
SEAT_SPOTS = {
    "restaurant_table": ([(-7, 8), (23, 8)], 9),
    "sofa": ([(-2.67, 8.5), (8, 8.5), (18.67, 8.5)], 9.5),
    "armchair": ([(8, 8)], 9.5),
    "chair": ([(8, 8)], 8.8),
    "bar_stool": ([(8, 8)], 17.5),
    "office_chair": ([(8, 8)], 8.5),
    "bench": ([(0, 8), (16, 8)], 8.0),
    "bus_shelter": ([(4.5, 2.5)], 5.6),
}

# shown in the editor's furniture menu, in this order; car parts are not furniture
GROUPS = [
    ("Living room", ["sofa", "armchair", "coffee_table", "side_table", "tv_stand", "tv", "painting", "curtain"]),
    ("Kitchen and dining", None),  # filled below: everything with these words
    ("Bathroom", ["toilet", "bathtub", "basin", "towel_rail"]),
    ("Work and hall", ["desk", "office_chair", "monitor", "laptop", "desk_lamp", "coat_rack", "shoe_cabinet", "wardrobe"]),
    ("Street", ["street_lamp", "traffic_light", "hydrant", "bench", "trash_bin", "mailbox", "sign_post",
                "traffic_cone", "bus_shelter", "billboard"]),
    ("Interiors", town.ROOMS), ("Custody", town.CUSTODY), ("Highway", town.SIGNS),
]


def bounds(m):
    """Model bounds in blocks, relative to the bottom centre: [minx, miny, minz, maxx, maxy, maxz]."""
    lo = [min(b.frm[i] for b in m.boxes) for i in range(3)]
    hi = [max(b.to[i] for b in m.boxes) for i in range(3)]
    s = m.scale
    return [round((lo[0] - 8) / 16 * s, 3), round((lo[1] - m.base) / 16 * s, 3), round((lo[2] - 8) / 16 * s, 3),
            round((hi[0] - 8) / 16 * s, 3), round((hi[1] - m.base) / 16 * s, 3), round((hi[2] - 8) / 16 * s, 3)]


def catalog():
    furniture = [n for n in MODELS if n != "hacking_device" and not n.startswith(("car_", "veh_"))]
    listed = {n for _, ns in GROUPS if ns for n in ns}
    groups = []
    for title, names in GROUPS:
        if names is None:
            names = [n for n in furniture if n not in listed]
        groups.append({"title": title, "models": [n for n in names if n in MODELS]})
    items = {}
    for n in furniture:
        m = MODELS[n]
        e = {"about": m.about, "scale": m.scale, "base": round(m.base / 16 * m.scale, 4), "bounds": bounds(m)}
        if n in SEAT_SPOTS:
            spots, h = SEAT_SPOTS[n]
            e["seats"] = [[round((x - 8) / 16 * m.scale, 4), round((z - 8) / 16 * m.scale, 4)] for x, z in spots]
            e["seat_height"] = round(h / 16 * m.scale, 4)
        items[n] = e
    colours = sorted({n[len("car_saloon_"):] for n in MODELS if n.startswith("car_saloon_")})
    import sounds
    return {"furniture": items, "groups": groups, "vehicles": VEHICLES,
            "car": dict(CAR, colours=colours, engines=sounds.engine_catalog(), default_engine=sounds.DEFAULT_ENGINE)}


def write(path):
    os.makedirs(os.path.dirname(os.path.abspath(path)), exist_ok=True)
    with open(path, "w") as f:
        json.dump(catalog(), f, indent=1)
    return path


if __name__ == "__main__":
    print(write(sys.argv[1] if len(sys.argv) > 1 else PLUGIN_RES))
