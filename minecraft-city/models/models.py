"""Realm City test set: one car (body + four wheels), the furniture for one flat, and the props for one street corner.

Every model is cuboids in 1/16-block units: (8, 0, 8) is the bottom centre and +z is the front. Model.scale is the
display scale it is meant to be shown at; base is the model y that stands on the ground (default 0).
"""
import math
from citykit import Model

MODELS = {}


def model(name, scale=1.0, base=0.0, about=""):
    m = Model(name, scale, about)
    m.base = base
    MODELS[name] = m
    return m


def tilt(axis, deg, origin):
    return (axis, deg, origin)


# ------------------------------------------------------------------------------------------------ car
# A four-door saloon shown at scale 1.5: 48 units long (4.5 blocks), 19 wide, 19 high. It is several models so a
# plugin can move the parts: the body (with the cabin, seats and dashboard inside), four doors that swing on their
# hinges, four wheels that spin and steer, and a steering wheel that turns. CAR lists where every part sits, in
# car-model units; the plugin reads it from furniture.json (catalog.py).
#
# Layout (car-model units, +z is the front, +x is the car's left): bumpers z -16 and 32, boot z -15..-10, rear door
# z -2..7, front door z 7..19, bonnet z 19..31. Floor top y 4, waist y 9.5, roof y 18.3..19. Left-hand drive: the
# driver sits on the left (+x), cars keep to the right.

CAR_SCALE = 1.5
WHEEL_R = 3.6
WHEELS = [(0.2, WHEEL_R, -5.5), (15.8, WHEEL_R, -5.5), (0.2, WHEEL_R, 22.5), (15.8, WHEEL_R, 22.5)]
SILL, FLOOR, WAIST, ROOF_IN, ROOF = 2.5, 4.0, 9.5, 18.3, 19.0
WS = (19.0, 15.5)   # windscreen: bottom z, top z
RW = (-10.0, -5.0)  # rear window: bottom z, top z
SEAT_TOP = 5.8
CAR = {
    "scale": CAR_SCALE,
    "wheels": [list(w) for w in WHEELS],          # wheel centres; the first two are the rear wheels
    "wheel_radius": WHEEL_R,
    # door model, hinge (x, z) in car units, side (+1 left, -1 right), the seat it leads to
    "doors": [
        {"model": "car_door_fl", "hinge": [17.5, 19.0], "side": 1, "seat": 0, "length": 12.0},
        {"model": "car_door_fr", "hinge": [-1.5, 19.0], "side": -1, "seat": 1, "length": 12.0},
        {"model": "car_door_rl", "hinge": [17.5, 7.0], "side": 1, "seat": 2, "length": 9.0},
        {"model": "car_door_rr", "hinge": [-1.5, 7.0], "side": -1, "seat": 3, "length": 9.0},
    ],
    # seat tops (x, y, z): driver, front passenger, rear left, rear right
    "seats": [[12.0, SEAT_TOP, 9.4], [4.0, SEAT_TOP, 9.4], [12.0, SEAT_TOP, -1.4], [4.0, SEAT_TOP, -1.4]],
    "steering": {"model": "car_steering", "centre": [12.0, 11.9, 15.0], "tilt": 24.0},
    "exhaust": [12.5, 3.0, -16.2],
    "length": 48.0, "width": 19.0, "height": ROOF,
}


def wall_steps(m, x0, x1, z0, z1, ylow, ytop0, ytop1, tex, n=8):
    """A side panel whose top slopes from ytop0 at z0 to ytop1 at z1, as n steps (fills beside a sloped window)."""
    for i in range(n):
        za, zb = z0 + (z1 - z0) * i / n, z0 + (z1 - z0) * (i + 1) / n
        yt = ytop0 + (ytop1 - ytop0) * (i + 0.5) / n
        m.box((x0, ylow, min(za, zb)), (x1, yt, max(za, zb)), tex)


def car(colour):
    m = model(f"car_saloon_{colour}", CAR_SCALE, about=f"Four-door saloon, {colour}: body, cabin and interior")
    paint = f"car_paint_{colour}"
    mirror = [16, 0, 0, 16]  # the right side uses the left side's texture mirrored
    # bonnet block and boot block (full width), sides drawn with the wheel arches cut out
    m.box((-1.5, SILL, 19), (17.5, WAIST, 31), {"east": f"car_fender_{colour}", "west": f"car_fender_{colour}",
                                                "south": f"car_front_{colour}", "up": paint, "down": "car_trim",
                                                "north": "car_interior"}, uv={"west": mirror})
    m.box((0, SILL, -15), (16, WAIST, -10), {"north": f"car_rear_{colour}", "up": paint, "down": "car_trim",
                                             "south": "car_interior"})
    for x0, x1, face in ((16, 17.5, "east"), (-1.5, 0, "west")):  # rear quarter panels, boot to rear door
        m.box((x0, SILL, -15), (x1, WAIST, -2), {face: f"car_quarter_{colour}", "up": paint, "down": "car_trim",
                                                 "north": paint, "south": paint,
                                                 ("west" if face == "east" else "east"): "car_interior"},
              uv={"west": mirror} if face == "west" else None)
    # wheel wells: dark faces behind each wheel so the arches don't show the inside of the body
    for wx, _, wz in WHEELS:
        x = 14.4 if wx > 8 else 1.5
        m.box((x, SILL, wz - 4), (x + 0.1, WAIST - 1, wz + 4), {"east" if wx > 8 else "west": "car_trim"})
    # sills under the doors, floor, firewall
    m.box((-1.5, SILL, -2), (17.5, FLOOR - 0.5, 19), {"*": "car_trim", "up": "car_interior"})
    m.box((0, FLOOR - 0.5, -10), (16, FLOOR, 19), {"up": "car_carpet"})
    # bonnet and boot lids sit a touch higher at the centre; rounded nose and tail
    m.box((0.5, WAIST, 19.5), (15.5, WAIST + 0.4, 30.5), {"up": paint, "south": paint, "east": paint, "west": paint})
    m.box((0.5, WAIST, -14.5), (15.5, WAIST + 0.4, -10.5), {"up": paint, "north": paint, "east": paint, "west": paint})
    m.box((-1.5, 8.6, 29.6), (17.5, 10.0, 31.0), paint, rot=tilt("x", 45, (8, 9.3, 30.3)))
    m.box((-1.5, 8.6, -15), (17.5, 10.0, -13.6), paint, rot=tilt("x", 45, (8, 9.3, -14.3)))
    # windscreen and rear window: thin glass plates tilted from the waist up to the roof
    zb, zt = WS
    ln = math.hypot(zb - zt, ROOF_IN - WAIST)
    m.box((-0.5, WAIST, zb - 0.3), (16.5, WAIST + ln, zb), {"south": "car_windscreen", "north": "car_glass_in"},
          rot=tilt("x", -math.degrees(math.atan2(zb - zt, ROOF_IN - WAIST)), (8, WAIST, zb)))
    zb, zt = RW
    ln = math.hypot(zt - zb, ROOF_IN - WAIST)
    m.box((-0.5, WAIST, zb), (16.5, WAIST + ln, zb + 0.3), {"north": "car_windscreen", "south": "car_glass_in"},
          rot=tilt("x", math.degrees(math.atan2(zt - zb, ROOF_IN - WAIST)), (8, WAIST, zb)))
    # C pillars: solid from the rear window to the rear door, stepped under the sloping rear window
    for x0, x1 in ((15.4, 16.5), (-0.5, 0.6)):
        m.box((x0, WAIST, -5), (x1, ROOF_IN, -2), {"*": paint, "down": "car_interior"})
        wall_steps(m, x0, x1, RW[0], RW[1], WAIST, WAIST, ROOF_IN, paint)
    # roof with a headliner inside
    m.box((-0.5, ROOF_IN, RW[1] - 0.3), (16.5, ROOF, WS[1] + 0.3), {"*": paint, "down": "car_headliner"})
    # B pillars (dark), between the doors
    for x0, x1 in ((15.4, 16.0), (0.0, 0.6)):
        m.box((x0, WAIST, 6.6), (x1, ROOF_IN, 7.4), "car_trim")
    # bumpers, lights, mirrors
    m.box((-1.3, 2.2, 31), (17.3, 5.6, 32), {"*": paint, "down": "car_trim", "south": f"car_front_{colour}"},
          uv={"south": [0, 11, 16, 16]})
    m.box((-1.3, 2.2, -16), (17.3, 5.6, -15), {"*": paint, "down": "car_trim", "north": f"car_rear_{colour}"},
          uv={"north": [0, 11, 16, 16]})
    m.box((-1.3, 2.4, 31.4), (17.3, 2.9, 32), "car_trim")
    m.box((0.2, 6.9, 31), (4.6, 8.7, 31.4), {"south": "car_headlight", "east": "car_chrome", "west": "car_chrome", "up": "car_chrome"}, emit=11)
    m.box((11.4, 6.9, 31), (15.8, 8.7, 31.4), {"south": "car_headlight", "east": "car_chrome", "west": "car_chrome", "up": "car_chrome"}, emit=11)
    m.box((-1.2, 6.7, -15.4), (4.0, 8.5, -15), {"north": "car_taillight", "east": "car_trim", "west": "car_trim"}, emit=9)
    m.box((12.0, 6.7, -15.4), (17.2, 8.5, -15), {"north": "car_taillight", "east": "car_trim", "west": "car_trim"}, emit=9)
    m.box((4, 9.5, 31), (12, 9.8, 31.3), "car_chrome")  # bonnet edge
    m.box((-2.6, 10.6, 17.2), (-0.5, 12.0, 18.6), paint)  # mirrors on the A pillars
    m.box((16.5, 10.6, 17.2), (18.6, 12.0, 18.6), paint)
    # ---- inside: dashboard, instruments, console, seats, parcel shelf
    m.box((0, 7.6, 16.2), (16, 10.8, 19), {"*": "car_dash", "up": "car_dash_top"})
    m.box((9.0, 10.8, 17.0), (15.0, 11.6, 18.4), {"*": "car_dash", "south": "car_dash", "north": "car_dials"}, emit=6)
    m.box((6.6, 6.8, 16.0), (9.4, 10.2, 16.3), {"north": "car_radio"}, emit=5)
    m.box((6.8, FLOOR, 4.0), (9.2, 6.6, 16.2), {"*": "car_dash", "up": "car_interior"})  # centre console
    for cx in (12.0, 4.0):  # front bucket seats
        m.box((cx - 3.2, FLOOR, 6.4), (cx + 3.2, SEAT_TOP, 12.6), {"*": "car_seat", "up": "car_seat_top"})
        m.box((cx - 3.2, SEAT_TOP, 5.0), (cx + 3.2, 15.2, 6.6), {"*": "car_seat", "south": "car_seat_top"},
              rot=tilt("x", -10, (8, SEAT_TOP, 5.8)))
        m.box((cx - 1.9, 15.0, 4.4), (cx + 1.9, 17.0, 5.8), "car_seat", rot=tilt("x", -10, (8, SEAT_TOP, 5.8)))
    m.box((0.6, FLOOR, -4.4), (15.4, SEAT_TOP, 1.8), {"*": "car_seat", "up": "car_seat_top"})  # rear bench
    m.box((0.6, SEAT_TOP, -6.2), (15.4, 14.6, -4.6), {"*": "car_seat", "south": "car_seat_top"},
          rot=tilt("x", -12, (8, SEAT_TOP, -5.4)))
    m.box((0.6, FLOOR, -10), (15.4, WAIST, -6.2), {"*": "car_interior"})  # behind the rear seat
    m.box((0.6, WAIST, -10), (15.4, WAIST + 0.3, -6.0), {"up": "car_interior"})  # parcel shelf
    return m


def door(name, colour, length, front, mirror_side):
    """One door, drawn for the car's left side with its hinge (front outer corner) at (8, y, 8); the right-hand
    doors are the same door mirrored. Glass above the waist, the A pillar is part of the front doors."""
    m = model(f"{name}_{colour}", CAR_SCALE, about=f"Car door ({name[-2:]}), {colour}")
    paint = f"car_paint_{colour}"
    skin = f"car_door{'f' if front else 'r'}_{colour}"

    def X(x0, x1):  # left door: outer face at x 8, inner at lower x; right door mirrored
        return (x0, x1) if not mirror_side else (16 - x1, 16 - x0)

    out, inn = ("east", "west") if not mirror_side else ("west", "east")
    z0 = 8 - length
    a, b = X(6.5, 8.0)
    m.box((a, SILL + 1, z0), (b, WAIST, 8), {out: skin, inn: "car_door_inner", "up": paint, "north": paint,
                                             "south": paint, "down": "car_trim"},
          uv={out: [16, 0, 0, 16]} if mirror_side else None)
    a, b = X(6.6, 7.0)
    glass_end = 8 - (WS[0] - WS[1]) if front else 8
    m.box((a, WAIST, z0), (b, ROOF_IN, glass_end), {out: "car_side_glass", inn: "car_glass_in"},
          uv={out: [16, 0, 0, 16]} if mirror_side else None)
    m.box((a, ROOF_IN - 0.4, z0), (b, ROOF_IN, glass_end), "car_trim")  # window frame top
    if front:  # A pillar, stepped beside the sloping windscreen
        a, b = X(6.2, 7.0)
        wall_steps(m, a, b, glass_end, 8, WAIST, ROOF_IN, WAIST, paint)
        a, b = X(5.9, 6.5)
        m.box((a, 7.0, z0 + 2), (b, 7.6, z0 + 6), "car_chrome")  # inner handle / armrest
    return m


for _c in ("blue", "red", "white", "black", "silver", "yellow", "green"):
    car(_c)
    door("car_door_fl", _c, 12.0, True, False)
    door("car_door_fr", _c, 12.0, True, True)
    door("car_door_rl", _c, 9.0, False, False)
    door("car_door_rr", _c, 9.0, False, True)

# ------------------------------------------------------------------------------------------------ police vehicles
# The police van: the saloon's chassis, cab and doors (so the plugin drives it like any car, prisoners in the back
# seats), with a tall box from the B pillar back. White for the police van, black for the armed response team.
VAN_TOP = 27.0


def van(colour):
    m = model(f"car_van_{colour}", CAR_SCALE, about=f"Police van, {colour}: the saloon cab with a tall box behind")
    paint = f"car_paint_{colour}"
    mirror = [16, 0, 0, 16]
    # the cab: bonnet, sills, floor, windscreen, A pillars come from the doors; roof over the front seats
    m.box((-1.5, SILL, 19), (17.5, WAIST, 31), {"east": f"car_fender_{colour}", "west": f"car_fender_{colour}",
                                                "south": f"car_front_{colour}", "up": paint, "down": "car_trim",
                                                "north": "car_interior"}, uv={"west": mirror})
    for x0, x1, face in ((16, 17.5, "east"), (-1.5, 0, "west")):  # lower rear sides with the wheel arches
        m.box((x0, SILL, -15), (x1, WAIST, -2), {face: f"car_quarter_{colour}", "up": paint, "down": "car_trim",
                                                 "north": paint, "south": paint,
                                                 ("west" if face == "east" else "east"): "car_interior"},
              uv={"west": mirror} if face == "west" else None)
    for wx, _, wz in WHEELS:
        x = 14.4 if wx > 8 else 1.5
        m.box((x, SILL, wz - 4), (x + 0.1, WAIST - 1, wz + 4), {"east" if wx > 8 else "west": "car_trim"})
    m.box((-1.5, SILL, -2), (17.5, FLOOR - 0.5, 19), {"*": "car_trim", "up": "car_interior"})
    m.box((0, FLOOR - 0.5, -15), (16, FLOOR, 19), {"up": "car_carpet"})
    m.box((0.5, WAIST, 19.5), (15.5, WAIST + 0.4, 30.5), {"up": paint, "south": paint, "east": paint, "west": paint})
    m.box((-1.5, 8.6, 29.6), (17.5, 10.0, 31.0), paint, rot=tilt("x", 45, (8, 9.3, 30.3)))
    zb, zt = WS
    ln = math.hypot(zb - zt, ROOF_IN - WAIST)
    m.box((-0.5, WAIST, zb - 0.3), (16.5, WAIST + ln, zb), {"south": "car_windscreen", "north": "car_glass_in"},
          rot=tilt("x", -math.degrees(math.atan2(zb - zt, ROOF_IN - WAIST)), (8, WAIST, zb)))
    m.box((-0.5, ROOF_IN, 7), (16.5, ROOF, WS[1] + 0.3), {"*": paint, "down": "car_headliner"})
    for x0, x1 in ((15.4, 16.0), (0.0, 0.6)):  # B pillars
        m.box((x0, WAIST, 6.6), (x1, ROOF_IN, 7.4), "car_trim")
    # the box: sides from the waist up behind the rear doors, and over everything from the cab roof up
    m.box((-1.5, WAIST, -15.5), (17.5, ROOF_IN, -2), {"east": f"van_lower_{colour}", "west": f"van_lower_{colour}",
                                                     "north": f"van_back_{colour}", "up": paint, "south": paint,
                                                     "down": "car_interior"}, uv={"north": [0, 0, 16, 8]})
    m.box((0, SILL, -15.5), (16, WAIST, -15), {"north": f"car_rear_{colour}", "up": paint, "down": "car_trim",
                                               "east": paint, "west": paint})
    m.box((-1.5, ROOF_IN, -15.5), (17.5, VAN_TOP, 7), {"east": f"van_upper_{colour}", "west": f"van_upper_{colour}",
                                                      "north": f"van_back_{colour}", "south": paint, "up": paint,
                                                      "down": "car_headliner"}, uv={"north": [0, 8, 16, 16]})
    # inside the box (faces turned in, so it looks closed from the back seats): walls, roof, the cage behind the cab
    m.box((0, FLOOR, -15.4), (0.1, VAN_TOP - 0.1, 6.6), {"east": "car_interior"})
    m.box((15.9, FLOOR, -15.4), (16, VAN_TOP - 0.1, 6.6), {"west": "car_interior"})
    m.box((0, VAN_TOP - 0.2, -15.4), (16, VAN_TOP - 0.1, 6.6), {"down": "car_headliner"})
    m.box((0, FLOOR, -15.4), (16, VAN_TOP - 0.1, -15.3), {"south": "car_interior"})
    m.box((0.6, WAIST, 6.0), (15.4, ROOF_IN, 6.3), {"north": "van_cage", "south": "van_cage"})
    # bumpers, lights, mirrors, dashboard, seats (the saloon's)
    m.box((-1.3, 2.2, 31), (17.3, 5.6, 32), {"*": paint, "down": "car_trim", "south": f"car_front_{colour}"},
          uv={"south": [0, 11, 16, 16]})
    m.box((-1.3, 2.2, -16), (17.3, 5.6, -15.5), "car_trim")
    m.box((0.2, 6.9, 31), (4.6, 8.7, 31.4), {"south": "car_headlight", "east": "car_chrome", "west": "car_chrome", "up": "car_chrome"}, emit=11)
    m.box((11.4, 6.9, 31), (15.8, 8.7, 31.4), {"south": "car_headlight", "east": "car_chrome", "west": "car_chrome", "up": "car_chrome"}, emit=11)
    m.box((-1.2, 6.7, -15.9), (2.0, 10.5, -15.5), {"north": "car_taillight", "east": "car_trim", "west": "car_trim"}, emit=9)
    m.box((14.0, 6.7, -15.9), (17.2, 10.5, -15.5), {"north": "car_taillight", "east": "car_trim", "west": "car_trim"}, emit=9)
    m.box((-2.6, 10.6, 17.2), (-0.5, 12.0, 18.6), paint)
    m.box((16.5, 10.6, 17.2), (18.6, 12.0, 18.6), paint)
    m.box((0, 7.6, 16.2), (16, 10.8, 19), {"*": "car_dash", "up": "car_dash_top"})
    m.box((9.0, 10.8, 17.0), (15.0, 11.6, 18.4), {"*": "car_dash", "south": "car_dash", "north": "car_dials"}, emit=6)
    m.box((6.6, 6.8, 16.0), (9.4, 10.2, 16.3), {"north": "car_radio"}, emit=5)
    m.box((6.8, FLOOR, 7.0), (9.2, 6.6, 16.2), {"*": "car_dash", "up": "car_interior"})
    for cx in (12.0, 4.0):
        m.box((cx - 3.2, FLOOR, 7.4), (cx + 3.2, SEAT_TOP, 12.6), {"*": "car_seat", "up": "car_seat_top"})
        m.box((cx - 3.2, SEAT_TOP, 7.0), (cx + 3.2, 15.2, 8.6), {"*": "car_seat", "south": "car_seat_top"},
              rot=tilt("x", -6, (8, SEAT_TOP, 7.8)))
    for x0, x1 in ((0.6, 15.4),):  # benches along the back for prisoners (or the team)
        m.box((x0, FLOOR, -4.4), (x1, SEAT_TOP, 1.8), {"*": "car_seat", "up": "car_seat_top"})
        m.box((x0, SEAT_TOP, -6.2), (x1, 14.6, -4.6), {"*": "car_seat", "south": "car_seat_top"})
    light_bar(m, VAN_TOP, 5.0)  # on the box roof
    return m


def light_bar(m, y, z):
    m.box((2.5, y, z - 1.2), (13.5, y + 0.5, z + 1.2), "car_trim")
    m.box((8.2, y + 0.5, z - 1), (13.3, y + 1.6, z + 1), {"*": "light_blue", "down": "car_trim"}, emit=15)
    m.box((2.7, y + 0.5, z - 1), (7.8, y + 1.6, z + 1), {"*": "light_red", "down": "car_trim"}, emit=15)
    m.box((7.8, y + 0.5, z - 1), (8.2, y + 1.6, z + 1), "car_trim")


def push_bar(m, dz):
    """The bar on a police car's nose: what it pushes and PITs with (dz: the kit model sits this far forward)."""
    for x in (3.0, 12.0):
        m.box((x, 1.8, 31.6 - dz), (x + 1, 9.4, 33.0 - dz), "metal_black")
    for y0, y1 in ((7.6, 8.6), (3.4, 4.4)):
        m.box((2.2, y0, 32.8 - dz), (13.8, y1, 33.8 - dz), "metal_black")
    m.box((2.2, 3.4, 32.8 - dz), (3.2, 8.6, 33.8 - dz), "metal_black")
    m.box((12.8, 3.4, 32.8 - dz), (13.8, 8.6, 33.8 - dz), "metal_black")


for _c in ("white", "black"):
    van(_c)

# a patrol car's extras, shown over the saloon body: the push bar and a light bar; the interceptor adds a spoiler.
# The plugin places these KIT_SHIFT car units further forward than the body (the push bar is past the bumper, beyond
# the -16..32 a model may use), so every z here is the car's z less KIT_SHIFT.
KIT_SHIFT = 2.0
CAR["kit_shift"] = KIT_SHIFT
m = model("car_kit_police", CAR_SCALE, about="Police car extras: push bar and light bar (over the saloon body)")
push_bar(m, KIT_SHIFT)
light_bar(m, ROOF, 4.5 - KIT_SHIFT)
m = model("car_kit_interceptor", CAR_SCALE, about="Interceptor extras: push bar, light bar, rear spoiler")
push_bar(m, KIT_SHIFT)
light_bar(m, ROOF, 4.5 - KIT_SHIFT)
for x in (2.0, 13.0):  # spoiler over the boot lid (car z -14..-11.6)
    m.box((x, WAIST + 0.4, -13.4 - KIT_SHIFT), (x + 1, 12.2, -12.4 - KIT_SHIFT), "metal_black")
m.box((-0.5, 12.2, -14.0 - KIT_SHIFT), (16.5, 12.8, -11.6 - KIT_SHIFT), {"*": "metal_black", "up": "car_trim"})

w = model("car_wheel", CAR_SCALE, base=8 - WHEEL_R, about="Saloon wheel: axle along x, centre at (8, 8, 8)")
_a = WHEEL_R
_t = _a * math.tan(math.radians(22.5))
for _ang in (0, 45, -45):
    w.box((6.7, 8 - _a, 8 - _t), (9.3, 8 + _a, 8 + _t), {"up": "car_tyre", "down": "car_tyre", "north": "car_tyre",
                                                         "south": "car_tyre", "east": "car_tyre_side", "west": "car_tyre_side"},
          rot=tilt("x", _ang, (8, 8, 8)) if _ang else None)
w.box((6.7, 8 - _t, 8 - _a), (9.3, 8 + _t, 8 + _a), {"north": "car_tyre", "south": "car_tyre", "east": "car_tyre_side", "west": "car_tyre_side"})
w.box((6.62, 8 - _a, 8 - _a), (9.38, 8 + _a, 8 + _a), {"east": "car_wheel", "west": "car_wheel"})

# steering wheel: centre at (8, 8, 8), rim upright facing the driver (-z). The plugin tilts it back by
# CAR["steering"]["tilt"] degrees and turns it about its column.
st = model("car_steering", CAR_SCALE, base=8, about="Steering wheel; centre at (8, 8, 8)")
_R, _w = 2.6, 0.55  # rim radius to the middle of the bar, bar thickness
_side = 2 * _R * math.tan(math.radians(22.5)) + 0.2
for _k in range(8):  # an octagon: four straight bars plus four turned 45 degrees
    _an = math.radians(_k * 45)
    cx, cy = 8 + _R * math.sin(_an), 8 + _R * math.cos(_an)
    rot = tilt("z", 45 if _k % 2 else 0, (cx, cy, 8)) if _k % 2 else None
    if _k % 4 == 0:   # top and bottom bars run along x
        st.box((cx - _side / 2, cy - _w / 2, 7.65), (cx + _side / 2, cy + _w / 2, 8.35), "car_trim")
    elif _k % 4 == 2:  # side bars run along y
        st.box((cx - _w / 2, cy - _side / 2, 7.65), (cx + _w / 2, cy + _side / 2, 8.35), "car_trim")
    else:  # corner bars
        st.box((cx - _side / 2, cy - _w / 2, 7.65), (cx + _side / 2, cy + _w / 2, 8.35), "car_trim",
               rot=tilt("z", -45 if _k in (1, 5) else 45, (cx, cy, 8)))
st.box((5.6, 7.7, 7.75), (10.4, 8.3, 8.25), "car_trim")  # spokes
st.box((7.7, 5.4, 7.75), (8.3, 8.0, 8.25), "car_trim")
st.box((7.0, 7.0, 7.5), (9.0, 9.0, 8.4), {"*": "car_trim", "north": "car_hub"})  # hub (horn)
st.box((7.6, 7.6, 8.4), (8.4, 8.4, 11.4), "car_trim")  # column


def car_parts(colour, door_open=0.0, steer=0.0):
    """Every model of one car with its anchor in car units (model bottom centre (8, 0, 8) goes there) and its
    extra yaw: [(model, (x, y, z), yaw)]. door_open swings every door out by that many degrees (previews)."""
    s = [(f"car_saloon_{colour}", (8.0, 0.0, 8.0), 0.0)]
    for d in CAR["doors"]:
        hx, hz = d["hinge"]
        s.append((f"{d['model']}_{colour}", (hx, 0.0, hz), d["side"] * door_open))
    for i, (wx, wy, wz) in enumerate(WHEELS):
        s.append(("car_wheel", (wx, wy - 8, wz), steer if i >= 2 else 0.0))
    cx, cy, cz = CAR["steering"]["centre"]
    s.append(("car_steering", (cx, cy - 8, cz), 0.0))
    return s


# Beds, bookshelves, plants, rugs and lights are vanilla blocks in the flat: they look right in Minecraft already.
# Models are kept for what vanilla can't do: sofas, chairs, kitchens, screens, bathrooms, cars and street props.

# ------------------------------------------------------------------------------------------------ living room

m = model("sofa", about="Three-seat sofa, 2.5 blocks wide")
m.box((-12, 2, 0), (28, 7, 15), "fabric_grey")
for i in range(3):
    x0 = -8 + i * 32 / 3
    m.box((x0 + 0.2, 7, 2), (x0 + 32 / 3 - 0.2, 9.5, 15), {"*": "fabric_grey", "up": "cushion_grey"})
    m.box((x0 + 0.3, 9, 3.5), (x0 + 32 / 3 - 0.3, 16, 6.5), {"*": "fabric_grey", "south": "cushion_grey"},
          rot=tilt("x", -10, (8, 9, 5)))
m.box((-12, 7, 0), (28, 17, 3.5), "fabric_grey")
m.box((-12, 2, 0), (-8, 12, 15), "fabric_grey")
m.box((24, 2, 0), (28, 12, 15), "fabric_grey")
for x, z in ((-11, 1), (26, 1), (-11, 13), (26, 13)):
    m.box((x, 0, z), (x + 1.5, 2, z + 1.5), "wood_walnut")

m = model("coffee_table", about="Walnut coffee table with a mug and two books")
m.box((-4, 6, 2), (20, 7.5, 14), "wood_walnut")
m.box((-3, 2, 3), (19, 2.8, 13), "wood_walnut")
for x, z in ((-3.5, 2.5), (18.5, 2.5), (-3.5, 12.5), (18.5, 12.5)):
    m.box((x, 0, z), (x + 1, 6, z + 1), "metal_black")
m.box((2, 7.5, 5), (3.6, 9.3, 6.6), "ceramic_white")
m.box((3.6, 8, 5.5), (4.2, 8.9, 6.1), "ceramic_white")
m.box((10, 7.5, 6), (16, 8.3, 10), {"*": "paint_blue", "up": "paint_blue"})
m.box((10.5, 8.3, 6.5), (15.5, 9, 9.5), {"*": "paint_red"})

m = model("tv_stand", about="Low walnut TV cabinet, 2 blocks wide")
m.box((-8, 1, 3), (24, 8, 13), {"*": "wood_walnut", "south": "drawer_front"})
for x in (-7.5, 22.5):
    for z in (3.5, 11.5):
        m.box((x, 0, z), (x + 1, 1, z + 1), "metal_black")

m = model("tv", about="Flat TV on a stand, about 1.75 blocks wide; the screen glows")
m.box((-6, 3, 7.5), (22, 19, 8.5), {"*": "tv_back", "south": "tv_screen"}, emit=7)
m.box((6, 0, 6), (10, 0.6, 10), "tv_back")
m.box((7.5, 0.6, 7), (8.5, 3, 7.5), "tv_back")


m = model("painting", about="Framed picture to hang on a wall (back against z 0)")
m.box((-4, 2, 0), (20, 16, 0.8), {"*": "wood_walnut", "south": "painting_coast"})

# ------------------------------------------------------------------------------------------------ dining

m = model("dining_table", about="Oak dining table, 1.5 x 1.5 blocks")
m.box((-4, 12, -4), (20, 13.5, 20), "wood_oak")
for x, z in ((-3, -3), (18, -3), (-3, 18), (18, 18)):
    m.box((x, 0, z), (x + 1.2, 12, z + 1.2), "wood_oak")

m = model("chair", about="Oak chair with a cushion; faces +z")
m.box((3, 7, 3), (13, 8, 13), "wood_oak")
m.box((3.5, 8, 3.5), (12.5, 8.8, 12.5), "fabric_teal")
for x, z in ((3, 3), (12, 3), (3, 12), (12, 12)):
    m.box((x, 0, z), (x + 1, 7, z + 1), "wood_oak")
m.box((3, 8, 3), (13, 18, 4.2), "wood_oak", rot=tilt("x", -6, (8, 8, 3.6)))

m = model("laptop", about="Open laptop; the screen glows")
m.box((4, 0, 5), (12, 0.5, 11), "metal_steel")
m.box((4, 0.5, 4.8), (12, 6, 5.2), {"*": "metal_steel", "south": "laptop_screen"}, emit=6, rot=tilt("x", -12, (8, 0.5, 5)))

# ------------------------------------------------------------------------------------------------ kitchen

def counter(name, top="stone_counter", front="cabinet_front", about=""):
    m = model(name, about=about or "Kitchen counter, a full block; back against z 0")
    m.box((0, 1, 0), (16, 15, 15), {"*": "wood_white", "south": front})
    m.box((0, 0, 0), (16, 1, 14), "plastic_black")
    m.box((0, 15, 0), (16, 16, 16), {"*": "stone_counter", "up": top})
    return m


counter("counter")
counter("counter_drawers", front="drawer_front")
m = counter("counter_sink", top="sink_top", about="Kitchen counter with a sink and tap")
m.box((7.2, 16, 1.5), (8.8, 21, 3), "metal_steel")
m.box((7.2, 19.5, 3), (8.8, 21, 7), "metal_steel")
m = counter("counter_hob", top="hob", front="oven_front", about="Kitchen counter with a hob and an oven")

m = model("wall_cabinet", about="Wall cupboard; hang it with its bottom 1.6 blocks above the floor")
m.box((0, 0, 0), (16, 11, 7), {"*": "wood_white", "south": "cabinet_front"})

m = model("fridge", about="Tall fridge-freezer, 2 blocks tall")
m.box((1, 0, 1), (15, 30, 15), {"*": "plastic_white", "south": "fridge_door"})

m = model("microwave", about="Microwave for the counter top")
m.box((2, 0, 4), (14, 7, 13), {"*": "metal_black", "south": "microwave_front"})

m = model("washing_machine", about="Washing machine, fits under a counter")
m.box((1, 0, 1), (15, 14, 15), {"*": "plastic_white", "south": "washer_front"})

m = model("bar_stool", about="Bar stool for the kitchen island")
m.box((5, 0, 5), (11, 0.6, 11), "metal_black")
m.box((7.5, 0.6, 7.5), (8.5, 16, 8.5), "metal_black")
m.box((4.5, 16, 4.5), (11.5, 17.5, 11.5), "leather_brown")
m.box((5, 6, 5), (11, 6.6, 11), "metal_black")


# ------------------------------------------------------------------------------------------------ bedroom


m = model("wardrobe", about="Two-door wardrobe, 2 blocks wide and 2 tall; back against z 0")
m.box((-8, 0, 0), (24, 31, 12), {"*": "wood_white", "south": "wardrobe_front"})
m.box((-8, 31, 0), (24, 32, 12.5), "wood_white")

# ------------------------------------------------------------------------------------------------ street (most at scale 2: 1 unit = 1/8 block)

m = model("street_lamp", 2.0, base=-16, about="Street lamp, 6 blocks tall; the arm reaches 1.5 blocks over +z")
m.box((6, -16, 6), (10, -13, 10), "metal_black")
m.box((7, -13, 7), (9, 29.5, 9), "metal_black")
m.box((7.25, 28, 9), (8.75, 29.5, 20), "metal_black")
m.box((5.5, 26.6, 16), (10.5, 28.6, 22.5), {"*": "metal_black", "down": "lamp_glow"}, emit=15)

m = model("traffic_light", 2.0, base=-16, about="Traffic light pole with heads facing +z and +x, about 5 blocks tall")
m.box((6.5, -16, 6.5), (9.5, -14.5, 9.5), "metal_black")
m.box((7, -14.5, 7), (9, 26, 9), "paint_black")
m.box((6, 14, 9), (10, 26, 11.5), "paint_black")
for i, (t, e) in enumerate((("traffic_red_on", 15), ("traffic_amber_off", 0), ("traffic_green_off", 0))):
    y = 22 - i * 3.8
    m.box((6.4, y, 11.5), (9.6, y + 3.4, 11.7), {"south": t}, emit=e)
    m.box((6.4, y + 3.2, 11.5), (9.6, y + 3.4, 13), "paint_black")
m.box((9, 14, 6), (11.5, 26, 10), "paint_black")
for i, (t, e) in enumerate((("traffic_red_off", 0), ("traffic_amber_off", 0), ("traffic_green_on", 15))):
    y = 22 - i * 3.8
    m.box((11.5, y, 6.4), (11.7, y + 3.4, 9.6), {"east": t}, emit=e)
    m.box((11.5, y + 3.2, 6.4), (13, y + 3.4, 9.6), "paint_black")
m.box((6.5, 2, 9), (9.5, 6, 10.5), {"*": "paint_black", "south": "ped_signal"}, emit=10)

m = model("hydrant", about="Fire hydrant")
m.box((4, 0, 4), (12, 1.5, 12), "paint_red")
m.box((5, 1.5, 5), (11, 11, 11), "paint_red")
m.box((5.5, 11, 5.5), (10.5, 12.5, 10.5), "paint_red")
m.box((7, 12.5, 7), (9, 14, 9), "metal_steel")
m.box((2.5, 6.5, 6.8), (13.5, 9, 9.2), "paint_red")
m.box((6.8, 6.5, 11), (9.2, 9, 13), "metal_steel")

m = model("bench", about="Park bench, 2 blocks wide; you sit facing +z")
for x in (-6, 21):
    m.box((x, 0, 3), (x + 1, 7, 13), "metal_black")
    m.box((x, 7, 2), (x + 1, 17, 3.2), "metal_black", rot=tilt("x", -10, (x, 7, 3)))
for i in range(3):
    m.box((-8, 7, 3 + i * 3.4), (24, 8, 5.9 + i * 3.4), "wood_oak")
for i in range(2):
    m.box((-8, 10 + i * 3.5, 2.5), (24, 12.5 + i * 3.5, 3.5), "wood_oak", rot=tilt("x", -10, (8, 7, 3)))

m = model("trash_bin", about="Street bin")
m.box((4, 0, 4), (12, 14, 12), {"*": "bin_body", "up": "paint_black"})
m.box((3.5, 14, 3.5), (12.5, 15.5, 12.5), "paint_black")
m.box((6, 12, 12), (10, 13.5, 12.3), "paint_black")

m = model("mailbox", about="Realm City Post box")
m.box((5, 0, 6), (6, 6, 7), "metal_black")
m.box((10, 0, 6), (11, 6, 7), "metal_black")
m.box((5, 0, 9), (6, 6, 10), "metal_black")
m.box((10, 0, 9), (11, 6, 10), "metal_black")
m.box((4, 6, 5), (12, 20, 11), {"*": "paint_blue", "south": "mailbox_front"})
m.box((4.5, 20, 5.5), (11.5, 21.5, 10.5), "paint_blue")

m = model("sign_post", 2.0, about="Stop sign with a street-name sign on top, about 4 blocks tall")
m.box((7.6, 0, 7.6), (8.4, 30, 8.4), "metal_steel")
m.box((3, 18, 8.4), (13, 28, 8.8), {"south": "sign_stop", "north": "metal_steel"})
m.box((1, 28.5, 7.7), (15, 31, 8.3), {"south": "sign_street", "north": "sign_street", "east": "paint_green", "west": "paint_green", "up": "paint_green"})

m = model("traffic_cone", about="Traffic cone")
m.box((3, 0, 3), (13, 1, 13), "paint_black")
m.box((5, 1, 5), (11, 5, 11), "cone")
m.box((6, 5, 6), (10, 9, 10), "cone")
m.box((7, 9, 7), (9, 12, 9), "cone")

m = model("bus_shelter", 2.0, about="Bus shelter, 3 blocks wide and 2.5 tall; open side faces +z")
m.box((-4, 19, -0.5), (20, 20.5, 12.5), "metal_black")
for x, z in ((-4, 0), (19, 0), (-4, 11), (19, 11)):
    m.box((x, 0, z), (x + 1, 19, z + 1), "metal_black")
m.box((-3, 1, 0.3), (19, 18, 0.7), {"south": "glass_shelter", "north": "glass_shelter"})
m.box((19.2, 1, 1), (19.8, 18, 11), {"east": "bus_ad", "west": "bus_ad"}, emit=9)
m.box((-3, 5, 1), (12, 5.6, 4), "wood_oak")
m.box((-2, 0, 1.5), (-1, 5, 2.5), "metal_black")
m.box((10.5, 0, 1.5), (11.5, 5, 2.5), "metal_black")

m = model("billboard", 3.0, about="Rooftop billboard, 6 blocks wide; the board glows a little")
m.box((-8, 8, 7), (24, 24, 8), {"*": "metal_black", "south": "billboard_ad"}, emit=8)
m.box((-8.5, 7.5, 7.5), (24.5, 8, 8.5), "metal_black")
for x in (-2, 17):
    m.box((x, 0, 8), (x + 1, 8, 9), "metal_black")
    m.box((x, 0, 12), (x + 1, 8, 13), "metal_black")
    m.box((x, 3, 8), (x + 1, 4, 13), "metal_black")

# ------------------------------------------------------------------------------------------------ more for a lived-in flat

m = model("armchair", about="Armchair; you sit facing +z")
m.box((1, 2, 0), (15, 7, 14), "fabric_teal")
m.box((3.5, 7, 2), (12.5, 9.5, 14), {"*": "fabric_teal", "up": "fabric_teal"})
m.box((1, 7, 0), (15, 17, 3.5), "fabric_teal", rot=tilt("x", -6, (8, 7, 2)))
m.box((1, 2, 0), (3.5, 11.5, 14), "fabric_teal")
m.box((12.5, 2, 0), (15, 11.5, 14), "fabric_teal")
for x, z in ((1.5, 0.5), (13.5, 0.5), (1.5, 12.5), (13.5, 12.5)):
    m.box((x, 0, z), (x + 1, 2, z + 1), "wood_walnut")

m = model("side_table", about="Small walnut side table")
m.box((3, 10, 3), (13, 11, 13), "wood_walnut")
m.box((7.2, 1, 7.2), (8.8, 10, 8.8), "wood_walnut")
m.box((5, 0, 5), (11, 1, 11), "wood_walnut")

m = model("desk", about="Oak desk with a drawer unit; you sit on the +z side")
m.box((-4, 12, 2), (20, 13, 14), "wood_oak")
m.box((-3.5, 0, 2.5), (-2.5, 12, 3.5), "metal_black")
m.box((-3.5, 0, 12.5), (-2.5, 12, 13.5), "metal_black")
m.box((13, 0, 3), (19.5, 12, 13.5), {"*": "wood_white", "south": "drawer_front"})

m = model("office_chair", about="Office chair on castors; faces +z")
m.box((2, 0.5, 7.5), (14, 1.5, 8.5), "plastic_black")
m.box((7.5, 0.5, 2), (8.5, 1.5, 14), "plastic_black")
m.box((7.5, 1.5, 7.5), (8.5, 7, 8.5), "metal_steel")
m.box((3.5, 7, 3.5), (12.5, 8.5, 12.5), "fabric_grey")
m.box((4, 8.5, 2.5), (12, 20, 4), "fabric_grey", rot=tilt("x", -8, (8, 8.5, 3)))
for x in (3.5, 11.5):
    m.box((x, 8.5, 6), (x + 1, 12, 7), "plastic_black")
    m.box((x, 12, 5), (x + 1, 12.6, 10), "plastic_black")

m = model("monitor", about="Computer monitor; the screen glows")
m.box((0, 3, 7.4), (16, 12.5, 8.4), {"*": "plastic_black", "south": "monitor_screen"}, emit=6)
m.box((7, 0, 6), (9, 0.6, 10), "plastic_black")
m.box((7.6, 0.6, 7), (8.4, 3, 7.4), "plastic_black")
m.box((3, 0, 10.5), (13, 0.5, 13.5), "plastic_black")  # keyboard

m = model("desk_lamp", about="Desk lamp")
m.box((5.5, 0, 5.5), (10.5, 0.8, 10.5), "metal_black")
m.box((7.5, 0.8, 7.5), (8.5, 9, 8.5), "metal_black", rot=tilt("x", 15, (8, 0.8, 8)))
m.box((6, 8, 9.5), (10, 10.5, 13.5), {"*": "metal_black", "down": "bulb"}, emit=12)

m = model("coat_rack", about="Coat stand with two coats")
m.box((5, 0, 5), (11, 0.8, 11), "metal_black")
m.box((7.5, 0.8, 7.5), (8.5, 28, 8.5), "metal_black")
m.box((4.5, 26, 7.5), (11.5, 26.8, 8.5), "metal_black")
m.box((5, 14, 8.5), (10, 25.5, 11), "coat_a")
m.box((5.5, 15, 4.5), (10.5, 25.5, 7.5), "coat_b")

m = model("shoe_cabinet", about="Low cabinet for the hall with shoes on top; back against z 0")
m.box((0, 0, 0), (16, 8, 6), {"*": "wood_white", "south": "cabinet_front"})
m.box((2, 8, 1), (5, 9.5, 5), "leather_brown")
m.box((6, 8, 1.5), (9, 9.2, 5.5), "plastic_black")
m.box((11, 8, 1), (14, 9.5, 5), "paint_red")

m = model("curtain", 1.5, about="Curtain, 3 blocks tall at scale 1.5; hangs against z 0")
for i in range(5):
    z0 = 0.4 if i % 2 else 0
    m.box((i * 1.6, 0.5, z0), (i * 1.6 + 1.6, 31, z0 + 1.0), "curtain")
m.box((-1, 31, 0.2), (10, 31.6, 0.8), "metal_black")


m = model("kettle", about="Kettle")
m.box((5.5, 0, 5.5), (10.5, 0.6, 10.5), "plastic_black")
m.box((6, 0.6, 6), (10, 6, 10), "metal_steel")
m.box((10, 3, 7.4), (11.4, 6, 8.6), "plastic_black")
m.box((5, 4.5, 7.6), (6, 5.5, 8.4), "metal_steel")


m = model("toilet", about="Toilet; faces +z")
m.box((5, 0, 5), (11, 6, 12), "ceramic_white")
m.box((4.5, 6, 4.5), (11.5, 7, 13), "ceramic_white")
m.box((4, 7, 1), (12, 14, 4.5), "ceramic_white")
m.box((3.5, 14, 0.8), (12.5, 14.6, 4.8), "ceramic_white")

m = model("bathtub", about="Bath, 2 blocks long along z")
m.box((1, 0, -8), (15, 9, 24), {"*": "ceramic_white", "up": None})
for a, b in (((1, 8, -8), (2.5, 9, 24)), ((13.5, 8, -8), (15, 9, 24)), ((2.5, 8, -8), (13.5, 9, -6.5)), ((2.5, 8, 22.5), (13.5, 9, 24))):
    m.box(a, b, {"up": "ceramic_white", "north": "ceramic_white", "south": "ceramic_white", "east": "ceramic_white", "west": "ceramic_white"})
m.box((2.5, 6.5, -6.5), (13.5, 7.6, 22.5), {"up": "bath_water"})
m.box((7.2, 9, 21), (8.8, 13, 22.5), "metal_steel")
m.box((7.2, 12, 19), (8.8, 13, 21), "metal_steel")

m = model("basin", about="Washbasin on a cabinet with a mirror above; back against z 0")
m.box((1, 0, 0), (15, 12, 9), {"*": "wood_white", "south": "cabinet_front"})
m.box((0.5, 12, 0), (15.5, 13.5, 10), {"*": "ceramic_white", "up": "sink_top"})
m.box((7.3, 13.5, 0.8), (8.7, 17, 2.2), "metal_steel")
m.box((7.3, 16, 2.2), (8.7, 17, 4.5), "metal_steel")
m.box((2, 18, 0), (14, 30, 0.6), {"*": "metal_steel", "south": "mirror"})

m = model("towel_rail", about="Towel rail with two towels; back against z 0")
m.box((1, 10, 0), (2, 22, 2), "metal_steel")
m.box((14, 10, 0), (15, 22, 2), "metal_steel")
m.box((1, 20, 1), (15, 21, 2), "metal_steel")
m.box((2, 11, 1.6), (8, 21, 2.8), "towel_white")
m.box((8.4, 12, 1.6), (14, 21, 2.8), "towel_teal")


# ------------------------------------------------------------------------------------------------ police kit
# Held items: +z is the muzzle. GUNS lists the ones shown with a gun's hand poses (build_pack.py).
GUNS = {}

m = model("gun_pistol", about="Police service pistol (held item)")
m.box((7, 8.6, 1.5), (9, 11.2, 14), "gun_metal")                 # slide
m.box((7.6, 9.6, 14), (8.4, 10.4, 14.4), "metal_black")           # muzzle
m.box((7.1, 7.4, 3), (8.9, 8.6, 13), "metal_black")               # frame
m.box((7.6, 11.2, 12.6), (8.4, 11.8, 13.4), "metal_black")        # front sight
m.box((7.2, 11.2, 2), (8.8, 11.8, 2.8), "metal_black")            # rear sight
m.box((7.1, 1.5, 2.2), (8.9, 7.6, 6), "gun_grip", rot=tilt("x", -18, (8, 7.5, 4)))
m.box((7.6, 6.2, 6), (8.4, 7.4, 9.5), "metal_black")              # trigger guard
GUNS["gun_pistol"] = 0.75

m = model("gun_carbine", about="Police patrol carbine (held item)")
m.box((7.2, 6.5, -14), (8.8, 11, -10), "gun_grip")                # stock
m.box((7.5, 8.5, -10), (8.5, 10.5, -4), "metal_black")            # stock tube
m.box((7, 8, -4), (9, 12, 10), "gun_metal")                       # receiver
m.box((6.8, 8.3, 10), (9.2, 11.4, 20), "gun_grip")                # handguard
m.box((7.5, 9.4, 20), (8.5, 10.4, 28), "metal_black")             # barrel
m.box((7.3, 12, -1), (8.7, 12.6, 19), "metal_black")              # rail
m.box((7.4, 12.6, 1), (8.6, 14, 7), "metal_black")                # sight
m.box((7.6, 10.4, 26), (8.4, 12.6, 27), "metal_black")            # front sight
m.box((7.25, 1.5, 3), (8.75, 8, 7), "metal_black", rot=tilt("x", 12, (8, 8, 5)))   # magazine
m.box((7.2, 2.5, -3.5), (8.8, 8, -0.5), "gun_grip", rot=tilt("x", -15, (8, 8, -2)))
GUNS["gun_carbine"] = 0.42

m = model("gun_taser", about="Police taser, yellow (held item)")
m.box((7, 8.2, 3), (9, 11, 12), "plastic_yellow")                 # body
m.box((6.8, 8.4, 12), (9.2, 10.8, 14.5), "plastic_black")         # cartridge
m.box((7.3, 11, 4), (8.7, 11.6, 10), "plastic_black")             # top
m.box((7.1, 1.8, 3.4), (8.9, 8.2, 7.2), "plastic_black", rot=tilt("x", -15, (8, 8, 5)))
m.box((7.6, 6.6, 7.2), (8.4, 8.2, 10), "plastic_black")           # trigger guard
GUNS["gun_taser"] = 0.75

m = model("police_cuffs", about="Handcuffs (held item)")
for cx in (4.5, 11.5):
    m.box((cx - 3, 6, 5), (cx + 3, 7, 6), "metal_steel")
    m.box((cx - 3, 6, 10), (cx + 3, 7, 11), "metal_steel")
    m.box((cx - 3, 6, 6), (cx - 2, 7, 10), "metal_steel")
    m.box((cx + 2, 6, 6), (cx + 3, 7, 10), "metal_steel")
m.box((7.5, 6.2, 7.6), (8.5, 6.8, 8.4), "metal_steel")           # chain
GUNS["police_cuffs"] = 0.8

# Town expansion. Register with the same catalogue used by the editor and pack.
import town
town.roads(model)
town.custody(model)
town.rooms(model)
