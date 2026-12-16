"""1.17 display models. Derive the damage from each finished vehicle, keeping all anchors intact."""
from copy import deepcopy
from math import hypot, degrees, atan2
from PIL import ImageDraw
from models import MODELS, model
from textures import PAINTS, TEX, noise, paint, shade, solid, tex, vgrad


@tex("wreck_glass", fit=True)
def cracked():
    im = TEX["car_windscreen"]().resize((128, 64))
    d = ImageDraw.Draw(im)
    # Star fracture with a chipped centre and two incomplete rings.
    for ray in ([(2, 9), (51, 22), (58, 21), (83, 30)], [(64, 1), (72, 16), (84, 31)],
                [(100, 1), (93, 12), (95, 18), (85, 30)], [(125, 17), (105, 19), (87, 32)],
                [(125, 55), (106, 41), (101, 42), (87, 34)], [(94, 62), (95, 54), (85, 34)],
                [(45, 62), (65, 42), (71, 43), (84, 32)], [(8, 49), (39, 38), (47, 41), (86, 31)],
                [(66, 26), (79, 23), (88, 18), (98, 25), (99, 40), (90, 43), (75, 40), (71, 34)],
                [(58, 21), (69, 12), (93, 12), (113, 19), (116, 33), (106, 41), (95, 54)]):
        d.line(ray, (201, 239, 251, 240), 1)
    d.polygon([(76, 27), (86, 24), (94, 31), (88, 39), (79, 36)], (0, 0, 0, 0), "#e0fcff")
    return im


@tex("wreck_grille", fit=True)
def grille():
    im = solid((22, 26, 30), 64, n=8)
    d = ImageDraw.Draw(im)
    for i in range(5, 62, 5):
        d.line([(i, 2), (i-3, 32), (i, 60)], "#505966", 2)
    for y in (9, 24, 39, 54):
        d.line([(0, y), (22, y-5), (41, y+7), (63, y+2)], "#879099", 3)
    d.polygon([(36, 46), (49, 28), (60, 35), (53, 51)], "#161a1e")
    return im


def scraped(c):
    im = vgrad(shade(paint(c), 1.12), shade(paint(c), .48), 64)
    d = ImageDraw.Draw(im)
    for x, y, w in ((5, 30, 34), (18, 38, 44), (39, 45, 16), (3, 56, 24)):
        d.polygon([(x, y), (x+w, y-11), (x+w-6, y-4), (x+7, y+5)], "#29282a")
        d.line((x+5, y+3, x+w-6, y-4), "#b0b7b6", 2)
    return noise(im, 11)


for colour in PAINTS:
    tex("scraped_"+colour, fit=True)(lambda c=colour: scraped(c))


def loose_door(source, side, colour):
    """Turn a hinged panel paint side up. Keep its livery, break out the window and centre it on the road."""
    part = model(source.name+"_loose", source.scale)
    lo = [min(b.frm[i] for b in source.boxes) for i in range(3)]
    hi = [max(b.to[i] for b in source.boxes) for i in range(3)]
    floor = lo[0] if side == 1 else hi[0]
    def flat(p):
        x, y, z = p
        return [8-side*(z-(lo[2]+hi[2])/2), side*(x-floor), 8-y+(lo[1]+hi[1])/2]
    outside, inside = ("east", "west") if side == 1 else ("west", "east")
    faces = dict(up=outside, down=inside, north="up", south="down", east="north", west="south")
    if side < 0:
        faces.update(east="south", west="north")
    for b in source.boxes:
        assert not b.rot
        if b.face_tex(outside) == "car_side_glass":
            # Saloon B pillars stay on the body. Leave a narrow frame on the torn panel.
            if not source.name.startswith(("car_door_", "veh_police_car_door_")):
                continue
            a, end = flat(b.frm), flat([*b.to[:2], b.frm[2]+.48])
            part.box(list(map(min, a, end)), list(map(max, a, end)), "car_trim")
            continue
        a, end = flat(b.frm), flat(b.to)
        skin = {dst: b.face_tex(src) for dst, src in faces.items() if b.face_tex(src)}
        if skin.get("up", "").startswith("car_door"):
            skin["up"] = "scraped_"+colour
        part.box(list(map(min, a, end)), list(map(max, a, end)), skin)


def crash(source, layout, colour):
    m = deepcopy(source)
    m.name += "_wrecked"
    MODELS[m.name] = m
    scuff = "scraped_"+colour
    for b in m.boxes:
        b.emit = 0
        for face, t in b.tex.items():
            if t == "car_windscreen":
                b.tex[face] = "wreck_glass"
            elif t in ("car_headlight", "fleet_ice"):
                b.tex[face] = "wreck_grille"
    if layout["kind"] in ("scooter", "bike"):
        # Fold the stem back above the fork crown. Both grips follow the bar.
        z = layout["wheels"][-1][2]
        for b in m.boxes:
            if b.frm[1] >= 9 and b.frm[2] > 8:
                b.rot = ("x", -42, (8, 9, z-1.6))
            if b.face_tex("south") == "wreck_grille" and layout["kind"] == "bike":
                b.rot = ("x", 24, (8, 9, z))
            if b.face_tex("south") == "wreck_glass":
                b.rot = ("x", 10, (8, 9, z))
            if b.tex.get("*") == "car_paint_"+colour:
                b.tex["*"] = scuff
        return

    # Work in saloon units even on the long vehicles. Keep the wheel arches and cabin.
    k = 1.5/layout["scale"]
    half = layout["length"]/(2*k)
    w = layout["width"]/(2*k)
    screen = next(b for b in m.boxes if b.face_tex("south") == "wreck_glass")
    belt, front = screen.frm[1]/k, (screen.to[2]-8)/k
    def point(x, y, z):
        return [8+x*k, y*k, 8+z*k]
    def panel(x0, x1, y0, y1, z0, z1, texture, rot=None):
        m.box(point(x0, y0, z0), point(x1, y1, z1), texture, rot=rot)

    bus = layout["kind"] == "bus"
    nose = half-1
    # Strip lights, trim and projecting bumper. The bus has a vertical front below its screen.
    def keep(b):
        x, y, z = (b.frm[0]-8)/k, b.frm[1]/k, (b.frm[2]-8)/k
        if bus:
            return z < nose-.01 or y >= belt-.01
        if z >= nose-.01 or (z >= front-.01 and (y >= belt-.01 or b.rot)):
            return False
        # Mirrors hang on the removable door pillars.
        return not (y > belt and (x < -w or (b.to[0]-8)/k > w))

    m.boxes = [b for b in m.boxes if keep(b)]
    if not bus:
        # A raised crease across the bonnet. Two widths buckle by different amounts.
        for x0, x1, rise in ((1-w, -2, 1.6), (-2, w-1, 3.3)):
            mid = (front+nose)*.5
            for z, sign in ((front, -1), (nose, 1)):
                span = hypot(rise, mid-front)
                edge = z-sign*span
                panel(x0, x1, belt, belt+.55, min(z, edge), max(z, edge),
                      {"*": "metal_steel", "up": scuff, "down": "car_trim"},
                      ("x", sign*degrees(atan2(rise, mid-front)), point(0, belt, z)))

    # Split front valance, exposed fins and a bumper hanging from one end.
    panel(-w, w, 2 if bus else 3, belt, nose, nose+.35, scuff)
    panel(-5, w-1, 4, belt-.6, nose+.35, nose+.6, {"*": "car_trim", "south": "wreck_grille"},
          ("z", -5, point(-1, belt-.6, nose)))
    panel(-w+.6, -5.2, belt-2.7, belt-.7, nose+.35, nose+.7, "metal_steel",
          ("z", 9, point(-7, belt-1.7, nose)))
    panel(-w, w-.7, 2.7, 4.4, nose+.25, half, {"*": "car_trim", "south": "wreck_grille"},
          ("z", -7, point(1-w, 3, nose)))


@tex("device_screen", fit=True)
def display():
    im = vgrad((13, 47, 58), (5, 18, 30), 64)
    d = ImageDraw.Draw(im)
    for i in range(0, 64, 8):
        d.line((0, i, 63, i), "#15404d")
        d.line((i, 0, i, 63), "#15404d")
    d.line([(3, 33), (13, 33), (19, 18), (26, 47), (35, 8), (42, 39), (48, 28), (60, 28)], "#79ffdf", 4)
    for i in range(7):
        d.rectangle((5+i*8, 54, 10+i*8, 59), "#ffb33e" if i < 5 else "#235260")
    return im


def device():
    m = model("hacking_device")
    m.box((3, 1, 6), (13, 14, 10), "metal_black")
    for x in (2.6, 12.4):
        m.box((x, 2, 5.7), (x+1, 13, 10.3), "paint_yellow")
        for y in (2, 11):
            m.box((x-.2, y, 5.5), (x+1.2, y+1, 10.5), "car_trim")
    m.box((4, 6, 10), (12, 13, 10.4), {"*": "car_trim", "south": "device_screen"}, emit=12)
    for i, key in enumerate(("metal_steel", "metal_steel", "fleet_ice")):
        m.box((4+i*2.8, 3, 10), (6+i*2.8, 5, 10.6), key)
    m.box((4, 14, 7), (6, 15, 9), "metal_steel")
    m.box((4.3, 15, 7.3), (5.7, 18, 8.7), "car_trim")
    m.box((10, 14, 7), (11.5, 14.5, 9), "fleet_ice", emit=10)


def build(fleet):
    for v in fleet.values():
        v["damaged"] = v["body"]+"_wrecked"
        for c in v["colours"]:
            crash(MODELS[v["body"].replace("<colour>", c)], v, c)
            for d in v["doors"]:
                loose_door(MODELS[d["model"]+"_"+c], d["side"], c)
    for c in ("white", "black"):
        crash(MODELS["car_van_"+c], fleet["saloon"], c)
    device()
