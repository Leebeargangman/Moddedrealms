"""Check a built pack against the layouts shipped to Paper. Run with the path to the hosted ZIP."""
import json
from PIL import Image
import math
import sys
from zipfile import ZipFile
from catalog import PLUGIN_RES, catalog
from models import MODELS
from textures import FIT
import transit
import navigation


def check(path):
    with open(PLUGIN_RES) as fp:
        data = json.load(fp)
    assert data == catalog(), "stale furniture.json"
    fleet = data["vehicles"]
    assert len(fleet) == 18
    assert not any(n.startswith("veh_") for n in data["furniture"])
    used = set()
    with ZipFile(path) as pack:
        assert pack.testzip() is None
        for key, v in fleet.items():
            s = v["scale"]/16
            assert v["engine"] in data["car"]["engines"] or v["engine"] == "electric"
            for dim, size in zip(("length", "width", "height"), v["size"]):
                assert math.isclose(v[dim]*s, size, abs_tol=.00001), key
            for x, y, z in v["seats"]:
                assert abs(x-8)*2 < v["width"] and abs(z-8)*2 < v["length"] and 0 < y < v["height"], key
            single = v["kind"] in ("scooter", "bike")
            assert len(v["wheels"]) == (2 if single else 4)
            assert v["wheels"][0][2] < v["wheels"][-1][2]
            assert all(y == v["wheel_radius"] for x, y, z in v["wheels"])
            assert bool(v["steering"]) == bool(v["doors"]) == (not single)
            assert len(v["parts"]) == len(v["doors"])
            for d in v["doors"]:
                assert d["side"]*d["swing"] == 68
                assert 0 <= d["seat"] < len(v["seats"])
            for colour in v["colours"]:
                names = [v["body"].replace("<colour>", colour), v["wheel_model"]]
                names.extend(d["model"]+"_"+colour for d in v["doors"])
                if v["steering"]:
                    names.append(v["steering"]["model"])
                wreck = v["damaged"].replace("<colour>", colour)
                assert wreck == names[0]+"_wrecked"
                assert not any(b.emit for b in MODELS[wreck].boxes)
                names.append(wreck)
                for d in v["doors"]:
                    loose = d["model"]+"_"+colour+"_loose"
                    part = MODELS[loose]
                    assert min(b.frm[1] for b in part.boxes) == 0, loose
                    assert max(b.to[1] for b in part.boxes)*s < .25, loose
                    assert "car_side_glass" not in part.textures()
                    names.append(loose)
                for n in names:
                    assert MODELS[n].scale == v["scale"], n
                    used.add(n)
        used.update(("hacking_device", "car_van_white_wrecked", "car_van_black_wrecked"))
        # The route overlay travels at the body origin and must hide the default label.
        bus = MODELS["veh_bus_blue"]
        plate = next(b for b in bus.boxes if b.face_tex("south") == "fleet_route")
        for n in range(1, 5):
            board = transit.MODELS[f"bus_board_{n}"]
            assert board.scale == bus.scale
            face = board.boxes[0]
            assert face.frm[2] > plate.to[2]
            for i in (0, 1):
                assert face.frm[i] <= plate.frm[i] and face.to[i] >= plate.to[i]
            pole = transit.MODELS[f"bus_stop_sign_{n}"]
            assert max(b.to[1] for b in pole.boxes)*pole.scale/16 == 3
        events = json.loads(pack.read("assets/realmcity/sounds.json"))
        captions = json.loads(pack.read("assets/realmcity/lang/en_us.json"))
        for sound in ("bus.door_open", "bus.door_close", "bus.bell", "bus.next_stop",
                      "autopilot.on", "autopilot.off", "autopilot.arrive", "gps.turn"):
            e = events[sound]
            assert captions[e["subtitle"]] != sound
            path = e["sounds"][0]["name"].split(":")[1]
            assert pack.read("assets/realmcity/sounds/"+path+".ogg").startswith(b"OggS")
        # Gaps in the font or a missing equipment layer are invisible to Paper.
        root = "assets/realmcity/"
        provider, = json.loads(pack.read(root+"font/gps.json"))["providers"]
        assert provider["chars"] == ["".join(map(chr, range(0xe100, 0xe107)))]
        with Image.open(pack.open(root+"textures/"+provider["file"].split(":")[1])) as strip:
            assert strip.size == (77, 11)
            assert all(strip.crop((x, 0, x+11, 11)).getbbox() for x in range(0, 77, 11))
        for name in ("bus_driver_cap", "tow_vest"):
            item = json.loads(pack.read(root+"items/"+name+".json"))
            assert item["model"]["model"] == "realmcity:item/"+name
            icon = json.loads(pack.read(root+"models/item/"+name+".json"))
            assert icon["textures"]["layer0"] == "realmcity:item/"+name
            assert root+"textures/item/"+name+".png" in pack.namelist()
            layer, = json.loads(pack.read(root+"equipment/"+name+".json"))["layers"]["humanoid"]
            assert layer["texture"] == "realmcity:"+name
            with Image.open(pack.open(root+"textures/entity/equipment/humanoid/"+name+".png")) as atlas:
                assert atlas.size == (128, 64) and atlas.getbbox()
        for state in ("off", "on", "arrive"):
            display = navigation.MODELS["autopilot_screen_"+state]
            assert display.scale == fleet["electric"]["scale"]
            assert display.boxes[-1].face_tex("north") == display.name
        used.update(navigation.MODELS)
        used.update(transit.MODELS)
        assert used.isdisjoint(data["furniture"])
        files = set(pack.namelist())
        for n in sorted(used):
            item = json.loads(pack.read(f"assets/realmcity/items/{n}.json"))
            assert item["model"]["model"] == f"realmcity:item/{n}"
            m = json.loads(pack.read(f"assets/realmcity/models/item/{n}.json"))
            expected = (navigation.MODELS.get(n) or transit.MODELS.get(n) or MODELS[n]).json(FIT)
            assert m["elements"] == expected["elements"] and m["textures"] == expected["textures"], n
            for t in set(m["textures"].values()):
                assert "assets/realmcity/textures/"+t.split(":")[1]+".png" in files, t
            for e in m["elements"]:
                assert all(-16 <= a < b <= 32 for a, b in zip(e["from"], e["to"])), n
    assert all(n in used for n in MODELS if n.startswith("veh_"))
    print(len(fleet), "layouts,", sum(len(v["colours"]) for v in fleet.values()), "finishes,", len(used), "parts checked")


if __name__ == "__main__":
    check(sys.argv[1])
