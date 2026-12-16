"""Realm City fleet. Dimensions below use the saloon's 1.5 scale, measured from the
middle of the chassis. Frame converts long bodies AND their moving parts together."""
from copy import deepcopy
import damage
from math import atan2, degrees, hypot
from PIL import ImageDraw
from models import CAR, MODELS, model, light_bar, WHEEL_R
from textures import PAINTS, ctext, solid, tex, vgrad

VEHICLES = {}
TRIM, STEEL, WHITE = "car_trim", "metal_steel", "car_paint_white"
GLASS = {"south": "car_windscreen", "north": "car_glass_in"}
SIDES = ((1, "east", "west"), (-1, "west", "east"))


@tex("fleet_patrol", fit=True)
def patrol(label=True):
    im = solid((240, 246, 250), 128)
    d = ImageDraw.Draw(im)
    for x in range(0, 128, 16):
        for y in (88, 108):
            blue = (x // 16 + y // 20) % 2
            d.rectangle((x, y, x + 15, y + 19), fill="#1352bd" if blue else "#eaff30")
    if label:
        ctext(d, (64, 51), "POLICE", 30, "#122a54")
    else:
        for x in (24, 52, 80):
            d.polygon([(x, 75), (x+20, 18), (x+34, 18), (x+14, 75)], "#1352bd")
    return im


tex("fleet_stripes", fit=True)(lambda: patrol(False))


@tex("fleet_route", fit=True)
def route():
    im = vgrad((16, 23, 31), (16, 23, 31), 36, 128)
    ctext(ImageDraw.Draw(im), (64, 16), "7  PLAZA", 25, "#ffbf41")
    return im


@tex("fleet_freight", fit=True)
def freight():
    im = vgrad((249, 250, 248), (211, 221, 234), 128)
    d = ImageDraw.Draw(im)
    for x in (23, 50, 77):
        d.polygon([(x, 20), (x+21, 20), (x+34, 44), (x+21, 68), (x, 68), (x+13, 44)], "#ed6028")
    ctext(d, (64, 91), "CITY POST", 19, "#203862")
    d.rectangle((0, 113, 127, 127), "#203862")
    return im


@tex("fleet_hazard", fit=True)
def hazard():
    im = solid((248, 167, 26), 64)
    for i in range(-1, 5):
        ImageDraw.Draw(im).line((i*16, 0, i*16+12, 64), "#232833", 8)
    return im


tex("fleet_ice")(lambda: solid((75, 245, 238)))
tex("fleet_rust")(lambda: solid((144, 73, 39), n=28))


def centred_part(source, scale, factor):
    """Wheel and steering displays turn about (8,8,8), unlike bottom-anchored bodies."""
    if factor == 1:
        return source
    name = f"veh_{source[4:]}_{round(factor*10000)}"
    if name not in MODELS:
        part = model(name, scale)
        def scaled(p):
            return [8 + (v-8)*factor for v in p]
        for b in MODELS[source].boxes:
            rot = (b.rot[0], b.rot[1], scaled(b.rot[2])) if b.rot else None
            part.box(scaled(b.frm), scaled(b.to), b.tex, rot=rot, uv=b.uv)
    return name


class Frame:
    def __init__(self, key, name, kind, engine, colours, length, width, height, radius, axles, seats):
        self.key = key
        self.k = min(1, 48/length)
        self.scale = 1.5/self.k
        track = (0,) if kind in ("bike", "scooter") else (-width/2+1.4, width/2-1.4)
        self.data = VEHICLES[key] = dict(
            name=name, kind=kind, engine=engine, colours=colours, body=f"veh_{key}_<colour>",
            scale=self.scale, size=[round(v*1.5/16, 6) for v in (length, width, height)],
            length=self.unit(length), width=self.unit(width), height=self.unit(height),
            wheel_model=centred_part("car_wheel", self.scale, self.k*radius/WHEEL_R),
            wheel_radius=self.unit(radius), wheels=[self.point(x, radius, z) for z in axles for x in track],
            seats=[self.point(*s) for s in seats], doors=[], steering=None,
            exhaust=self.point(0, 3, -length/2), parts=[], damaged=None)

    def unit(self, n):
        return round(n*self.k, 5)

    def point(self, x, y, z):
        return [round(8+self.unit(x), 5), self.unit(y), round(8+self.unit(z), 5)]

    def start(self, colour, suffix=""):
        self.m = model(f"veh_{self.key}{suffix}_{colour}", self.scale)

    def box(self, x0, x1, y0, y1, z0, z1, texture, angle=0, pivot=None, emit=0):
        rot = ("x", angle, self.point(0, *pivot)) if angle else None
        self.m.box(self.point(min(x0, x1), y0, z0), self.point(max(x0, x1), y1, z1), texture, rot=rot, emit=emit)

    def seat(self, x, y, z):
        self.box(x-3.2, x+3.2, y-2, y, z-3, z+3, {"*": "car_seat", "up": "car_seat_top"})
        self.box(x-3.2, x+3.2, y, y+8.6, z-4, z-3, {"*": "car_seat", "south": "car_seat_top"})
        self.box(x-2, x+2, y+8.6, y+10.5, z-4, z-3, "car_seat")

    def dashboard(self, x, y, z):
        self.box(-8, 8, y-3.2, y, z-2, z+.2, {"*": "car_dash", "up": "car_dash_top"})
        self.box(x-3, x+3, y, y+1.2, z-1.8, z, {"*": TRIM, "north": "car_dials"}, emit=5)
        self.box(-1.6, 1.6, y-3, y, z-2.1, z-2, {"north": "car_radio"}, emit=4)
        self.data["steering"] = dict(model=centred_part("car_steering", self.scale, self.k),
                                     centre=self.point(x, y+1, z-3.5), tilt=24)

    def door(self, colour, side, seat, x, z, length, low, belt, roof, rake=0, patrol=False):
        # The edge of the door sits on its own display origin. Hinges stay on the body.
        tag = f"door_{seat}"
        if colour == self.data["colours"][0]:
            self.data["parts"].append(tag)
            self.data["doors"].append(dict(model=f"veh_{self.key}_{tag}", seat=seat, side=side,
                hinge=self.point(x, 0, z)[::2], length=self.unit(length), swing=68*side))
        self.start(colour, "_"+tag)
        paint = "car_paint_"+colour
        out, inside = ("east", "west") if side == 1 else ("west", "east")
        skin = "car_doorf_"+colour
        if patrol:
            skin = "fleet_patrol" if seat < 2 else "fleet_stripes"
        self.box(0, -1.3*side, low, belt, -length+.04, -.04,
                 {"*": paint, out: skin, inside: "car_door_inner"})
        self.box(-.8*side, -side, belt, roof, -length, -rake, {out: "car_side_glass", inside: "car_glass_in"})
        self.box(-.6*side, -1.2*side, belt, roof, -length, -length+.65, TRIM)
        self.box(-.6*side, -1.2*side, roof-.45, roof, -length, -rake, TRIM)
        if rake:
            for i in range(7):
                self.box(-.65*side, -1.35*side, belt, belt+(roof-belt)*(7-i)/7,
                         -rake*(7-i)/7, -rake*(6-i)/7, paint)


def saloon(police=False):
    key = "police_saloon" if police else "saloon"
    colours = ["black"] if police else sorted(PAINTS)
    layout = deepcopy(CAR)
    layout.update(name="Police saloon" if police else "Saloon", kind="car", engine="v8" if police else "i4",
                  colours=colours, body=f"veh_{key}_<colour>", wheel_model="car_wheel",
                  parts=["door_fl", "door_fr", "door_rl", "door_rr"], damaged=None)
    if police:
        layout["height"] += 1.6
    layout["size"] = [layout[k]*CAR["scale"]/16 for k in ("length", "width", "height")]
    VEHICLES[key] = layout
    for colour in colours:
        name = f"veh_{key}_{colour}"
        m = MODELS[name] = deepcopy(MODELS["car_saloon_"+colour])
        m.name = name
        if police:
            light_bar(m, CAR["height"], 5)
    for d in layout["doors"]:
        d["swing"] = d["side"]*68
        if police:
            old = d["model"]+"_black"
            d["model"] = "veh_police_"+d["model"]
            name = d["model"]+"_black"
            door = MODELS[name] = deepcopy(MODELS[old])
            door.name = name
            door.box((7.96, 3.6, 8-d["length"]+.1), (8.04, 9.4, 7.9),
                     {"east" if d["side"] == 1 else "west": "fleet_patrol" if d["seat"] < 2 else "fleet_stripes"})


saloon()


def road(key, name, engine, colours, length, belt, rake, rows, kind="car"):
    """Cab with opening doors between the wheels. Extend the tail for cargo or passenger space."""
    style = key.removeprefix("police_")
    police = key.startswith("police_")
    cargo = style in ("tow", "pickup", "van")
    tall = style in ("suv", "pickup", "van", "tow")
    fast = style in ("sports", "coupe")
    half = length/2
    w = 10 if tall else 9.5
    low = 4 if tall else 2.8 if fast else 3.4
    seat = low+2
    roof = seat + (14.8 if tall else 13.2)
    top = roof+.8
    height = dict(van=26, tow=26, estate=top+1, suv=top+1.6 if police else top+1).get(style, top)
    front = half - (10 if tall or style == "hatch" else 14 if fast else 12)
    back = front - rows*11
    rear_axle = min(back-4.1, -half+8)
    axles = (rear_axle, front+4.1)
    assert rear_axle-4 >= -half+1, key
    seats = [(s*4, seat, front-i*11-8) for i in range(rows) for s in (1, -1)]
    f = Frame(key, name, kind, engine, colours, length, w*2, height, WHEEL_R, axles, seats)
    b = f.box
    for c in colours:
        f.start(c)
        paint = "car_paint_"+c
        accent = "car_chrome" if style in ("old", "limo") else TRIM
        # Floor, sills, inset wheel wells, front and rear quarter panels.
        b(3-w, w-3, low-1, low, 1-half, half-1, "car_carpet")
        for s in (1, -1):
            b(s*(w-3), s*w, low-1, low, back, front, accent)
        b(3-w, w-3, low, belt, front, half-1, paint)
        b(3-w, w-3, low, 8.3 if cargo else belt, 1-half, back-1, TRIM if cargo else paint)
        b(3-w, w-3, low, seat-.1, back-1, back, TRIM)
        for s in (1, -1):
            for z0, z1, axle in ((1-half, back, rear_axle), (front, half-1, axles[1])):
                h = 8.3 if cargo and z1 == back else belt
                b(s*(w-3), s*w, 7.8, h, z0, z1, paint)
                for a, end in ((z0, axle-4), (axle+4, z1)):
                    b(s*(w-3), s*w, low-1, 7.8, a, end, paint)
                for dz in (-4, 2.8):
                    b(s*(w-3), s*w, 6.4, 7.8, axle+dz, axle+dz+1.2, paint)
            b(s*(w-1.2), s*(w+1.1), belt+.7, belt+1.9, front-1.5, front, {"*": paint, "north": STEEL})
        # Glass, roof, pillars, interior.
        tail = back-1 if cargo else -half+2 if style in ("suv", "estate", "hatch") else -half+6
        slope = min(back-tail-1, 7 if fast else 4) if not cargo else 0
        rise = roof-belt
        b(1-w, w-1, belt, belt+hypot(rise, rake), front-.2, front, GLASS,
          -degrees(atan2(rake, rise)), (belt, front))
        b(1-w, w-1, belt, belt+hypot(rise, slope), tail, tail+.2,
          {"north": "car_windscreen", "south": "car_glass_in"}, degrees(atan2(slope, rise)), (belt, tail))
        roof_paint = WHITE if style in ("hatch", "old") else TRIM if fast or style == "electric" else paint
        b(1-w, w-1, roof, top, tail+slope-.1, front-rake+.2, {"*": roof_paint, "down": "car_headliner"})
        for s, out, inn in SIDES:
            a, end = s*(w-1), s*(w-1.8)
            if slope:
                for i in range(6):
                    b(a, end, belt, belt+rise*(i+1)/6, tail+slope*i/6, tail+slope*(i+1)/6, paint)
            z = tail+slope
            b(a, end, belt, roof, z, z+1, paint)
            if back-z > 1.001:
                b(a, end, belt, roof, z+1, back, {out: "car_side_glass", inn: "car_glass_in"})
            if style in ("estate", "suv") and not police:
                b(s*6, s*6.7, top, top+1, z, front-rake-1, STEEL)
        for pos in seats:
            f.seat(*pos)
        f.dashboard(4, belt+.6, front)
        # Bumpers, grille, lighting signatures.
        b(-w, w, low-.9, low+1.7, half-1, half-.05, accent)
        b(-w, w, low-.9, low+1.7, .05-half, 1-half, accent)
        b(-w, w, low+1.7, belt-.1, half-1, half-.5, paint)
        b(-w, w, low+1.7, 8.2 if cargo else belt-.1, .5-half, 1-half, paint)
        if style == "electric":
            b(-9, 9, belt-1.4, belt-.7, half-.5, half-.1, "fleet_ice", emit=13)
            b(-8, 8, belt-1, belt-.5, .1-half, .5-half, "light_red", emit=10)
        else:
            b(-4.6, 4.6, low+1.8, belt-.5, half-.5, half-.2, TRIM)
            for i in range(3 if tall else 1):
                b(-4.4, 4.4, belt-1.3-i, belt-1-i, half-.2, half-.1, STEEL if not fast else "metal_black")
            for s in (1, -1):
                lamp = "car_headlight" if style != "old" or s == 1 else "metal_steel"
                b(5*s, 8.9*s, belt-(1.4 if fast else 2.8), belt-.4, half-.5, half-.1, lamp, emit=11)
                b(5*s, 9*s, 5.8, 7.9, .1-half, .5-half, "car_taillight", emit=9)
        b(-2, 2, low-.2, low+1.2, -half, .4-half, {"north": "paint_yellow"})
        if style == "old":
            for s in (1, -1):
                b(s*w, s*(w+.06), 5, 8.2, front, front+2, "fleet_rust")
                b(s*7, s*8, low-1.4, low+2.3, half-.8, half-.01, "metal_black")
            b(-6, 6, belt, belt+.3, front+.6, half-2, "car_paint_silver")
        if style == "sports":
            for s in (1, -1):
                b(5*s, 6*s, belt, belt+2.6, 2-half, 3-half, TRIM)
                b(s, 2.7*s, belt, belt+.1, front, half-1, WHITE)
            b(-9, 9, belt+2.6, belt+3.2, 1-half, 4-half, TRIM)
        if style == "coupe":
            for i in range(3):
                b(-5, 5, belt, belt+.25, front+2+i, front+2.5+i, TRIM)
        if style == "limo":
            b(-6, 6, top-.1, top+.05, -5, 5, "metal_black")
        if police:
            light_bar(f.m, top, 8)
        if cargo:
            b(-w, w, 8.3, 8.6, 1-half, back, TRIM)
            b(-w, w, 8.6, belt, back-1.08, back-1, paint)
        if style == "pickup":
            for s in (1, -1):
                b(s*w, s*(w-1), 8.6, 12, 2-half, back-1, paint)
                b(s*6, s*6.9, 8.6, top-1, back-3, back-2, STEEL)
            b(-7, 7, top-1, top, back-3, back-2, STEEL)
            b(-w, w, 8.6, 12, 1-half, 2-half, paint)
        if style == "van":
            b(-w, w, 8.6, 26, 1-half, back-1.2, {"*": paint, "east": "fleet_freight", "west": "fleet_freight"})
            b(-.15, .15, 8.6, 25, .8-half, 1-half, TRIM)
            b(-2, 2, 13, 13.7, .6-half, 1-half, TRIM)
        if style == "tow":
            for s in (1, -1):
                b(s*w, s*(w-1.2), 8.6, 11, 1-half, back, "fleet_hazard")
                b(s*6, s*7, 8.6, 23, back-3, back-2, STEEL)
            b(-7, 7, 23, 24, back-3, back-2, TRIM)
            b(-6, 6, 24, 26, back-3, back-2, "paint_yellow", emit=13)
            b(-2.5, 2.5, 8.6, 16, back-9, back-4, TRIM)
            b(-1.5, 1.5, 14, 17, back-23, back-6, "paint_yellow", 25, (15, back-6))
            b(-.25, .25, 12, 22, back-21.5, back-21, STEEL)
            b(-1, 1, 11, 12, back-22, back-19, TRIM)
            b(-1, 1, 12, 13, back-20, back-19, TRIM)
        for i in range(len(seats)):
            s = 1 if i%2 == 0 else -1
            f.door(c, s, i, s*w, front-i//2*11, 11, low, belt, roof, rake if i<2 else 0, police)


road("hatch", "Hatchback", "i3", ["yellow", "red", "blue"], 38, 9.6, 3, 1)
road("estate", "Estate", "i4", ["green", "silver", "white"], 50, 10, 3, 2)
road("coupe", "Coupé", "flat6", ["blue", "silver", "red"], 44, 8.8, 5, 1)
road("suv", "SUV", "diesel", ["silver", "black", "blue"], 48, 12, 2, 2)
road("pickup", "Pickup", "diesel", ["red", "green", "black"], 50, 12, 2, 1)
road("sports", "Sports car", "v8", ["red", "yellow", "black"], 46, 8.4, 6, 1)
road("old", "Old banger", "i3", ["green", "blue"], 46, 10, 1.5, 2)
road("electric", "Autopilot", "electric", ["white", "silver", "black"], 48, 9.5, 5, 2)
road("limo", "Limousine", "v8", ["black", "white"], 64, 10, 3, 3)


def two_wheeler(scooter=False, police=False):
    key = "scooter" if scooter else "police_bike" if police else "bike"
    name = "E-scooter" if scooter else "Police motorbike" if police else "Motorbike"
    r, z = (1.45, 6) if scooter else (3.6, 8)
    colours = ["white"] if police else ["green", "yellow"] if scooter else ["red", "black", "blue"]
    f = Frame(key, name, "scooter" if scooter else "bike", "electric" if scooter else "i4",
              colours, 16 if scooter else 24, 9 if scooter else 12 if police else 10,
              15 if scooter else 16, r, (-z, z), [(0, 2.6, -1) if scooter else (0, 9, -2)])
    b = f.box
    for c in colours:
        f.start(c)
        p = "car_paint_"+c
        for s in (1, -1):
            b(1.4*s, 1.9*s, r-.3, r+.4, -z-.4, 0, STEEL)
            b(1.4*s, 1.9*s, r, 11, z-.4, z+.4, STEEL, -11, (r, z))
            b(-1.9, 1.9, r*2+.4, r*2+.9, s*z-1.8, s*z+1.8, p)
            b(-1.8, 1.8, r-.35, r+.35, s*z-.35, s*z+.35, STEEL)
        b(-1.8, 1.8, 10, 10.8, z-2.1, z-.8, STEEL)
        b(-.7, .7, 9, 14, z-2.5, z-1, p)
        b(-4.5, 4.5, 13.3, 14, z-2.2, z-1.3, STEEL)
        for s in (1, -1):
            b(2.6*s, 4.5*s, 13.1, 14.2, z-2.3, z-1.2, TRIM)
        if scooter:
            b(-.7, .7, 1.8, 3.4, -4.7, -4.2, TRIM)
            b(-1.7, 1.7, 1.2, 2.6, -4.5, 4.5, {"*": p, "up": TRIM})
            b(-.9, .9, 2.2, 10, 4, 5.2, p)
            b(-.6, .6, 11, 12, 5, 5.6, "fleet_ice", emit=13)
            b(-1, 1, 3.3, 3.8, -8, -7.8, "light_red", emit=9)
        else:
            b(-2.1, 2.1, 2.7, 8, -4, 4, "metal_black")
            for y in (4, 5, 6):
                b(-2.4, 2.4, y, y+.4, -2.8, 3, STEEL)
            b(-2.5, 2.5, 8, 9, -7, 1, "car_seat")
            b(-2.6, 2.6, 7, 10.8, 1, 5, p, -14, (8, 3))
            b(-2.3, 2.3, 8.1, 11.8, 6, 9, {"*": p, "south": "car_headlight"}, emit=10)
            b(-2.2, 2.2, 11.8, 16, 8, 8.3, GLASS, -24, (11.8, 8))
            b(-2, 2, 8, 9.5, -10, -7, {"*": p, "north": "car_taillight"}, emit=8)
            b(-3.4, -2.1, 3, 4.6, -10, 2, {"*": STEEL, "north": TRIM})
            if police:
                for s, out, _ in SIDES:
                    b(s*2.5, s*6, 5.5, 10, -11, -3, {"*": WHITE, out: "fleet_patrol"})
                b(-5, 5, 10, 11, -10, -8, TRIM)
                b(-5, 0, 11, 12, -10, -8, "light_red", emit=15)
                b(0, 5, 11, 12, -10, -8, "light_blue", emit=15)


def bus():
    # A driver's door and a single public entrance. The aisle leads to four pairs of seats.
    seats = [(5, 8, 27)] + [(x, 8, z) for z in (12, 0, -12, -24) for x in (-5, 5)]
    f = Frame("bus", "City bus", "bus", "diesel", ["blue"], 76, 23, 29, 4.5, (-23, 20), seats)
    f.start("blue")
    b = f.box
    p = "car_paint_blue"
    b(-8.3, 8.3, 2, 6, -37, 37, "car_carpet")
    b(-11.5, 11.5, 25, 27, -37, 37, WHITE)
    b(-8, 8, 27, 29, -26, -3, STEEL)
    for s, out, inn in SIDES:
        for z0, z1 in ((-37, -28), (-18, 15), (25, 37)):
            b(s*8.3, s*11.5, 2, 4 if z0==25 else 10, z0, z1, p)
        b(s*8.3, s*11.5, 10, 12, -37, 25, WHITE)
        for z0 in range(-35, 25, 12):
            b(s*10, s*11, 12, 25, z0, z0+11, {out:"car_side_glass", inn:"car_glass_in"})
            b(s*10, s*11, 12, 25, z0+11, z0+12, TRIM)
        b(s*10, s*11, 12, 25, -37, -35, p)
        b(s*10, s*11, 4, 25, 36, 37, p)
        b(s*6, s*10, 6, 8, 37.5, 37.9, "car_headlight", emit=12)
        b(s*7, s*10, 5, 9, -38, -37.5, "car_taillight", emit=10)
        b(s*1.4, s*1.8, 6, 25, -19, -18.5, "paint_yellow")
        b(s*1.4, s*1.8, 6, 25, 16, 16.5, "paint_yellow")
        b(s*1.4, s*1.8, 22, 22.5, -29, 16, "paint_yellow")
    b(-11.5, 11.5, 2, 10, 37, 37.5, p)
    b(-11.5, 11.5, 2, 4, 37.5, 38, TRIM)
    b(-11, 11, 10, 21, 37, 37.3, GLASS)
    b(-11, 11, 21, 25, 37, 37.5, TRIM)
    b(-7, 7, 21, 25, 37.5, 37.6, {"south": "fleet_route"}, emit=12)
    b(-11.5, 11.5, 2, 12, -37.5, -37, p)
    b(-11, 11, 12, 25, -37.4, -37, {"north":"car_windscreen", "south":"car_glass_in"})
    for seat in seats:
        f.seat(*seat)
    f.dashboard(5, 12, 36)
    for i, s in enumerate((1, -1)):
        f.door("blue", s, i, s*11.5, 36, 11, 4, 12, 25)


two_wheeler(scooter=True)
two_wheeler()
bus()
road("tow", "Tow truck", "diesel", ["yellow"], 58, 12, 2, 1, "truck")
road("van", "Delivery van", "diesel", ["white"], 52, 12, 2, 1, "van")
saloon(police=True)
road("police_suv", "Police SUV", "v8", ["white"], 48, 12, 2, 2)
two_wheeler(police=True)

damage.build(VEHICLES)
