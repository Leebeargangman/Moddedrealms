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
# A four-door saloon shown at scale 1.5: 48 units long (4.5 blocks), 20 wide, 15.6 high. The wheels are their own
# model so they can turn and steer; WHEELS lists where they sit (car-model units: x, y of the axle, z).

CAR_SCALE = 1.5
WHEEL_R = 3.6
WHEELS = [(0.2, WHEEL_R, -5.5), (15.8, WHEEL_R, -5.5), (0.2, WHEEL_R, 22.5), (15.8, WHEEL_R, 22.5)]


def car(colour):
    m = model(f"car_saloon_{colour}", CAR_SCALE, about=f"Four-door saloon, {colour}")
    paint = f"car_paint_{colour}"
    # lower body: the side texture draws arches where the wheels are
    m.box((-1.5, 2.5, -15), (17.5, 9.5, 31), {"east": f"car_side_{colour}", "west": f"car_side_{colour}",
                                                 "south": f"car_front_{colour}", "north": f"car_rear_{colour}",
                                                 "up": paint, "down": "car_trim"})
    # bonnet and boot lids sit a touch higher at the centre
    m.box((0.5, 9.5, 19), (15.5, 9.9, 30.5), {"up": paint, "south": paint, "east": paint, "west": paint})
    m.box((0.5, 9.5, -14.5), (15.5, 9.9, -11), {"up": paint, "north": paint, "east": paint, "west": paint})
    # cabin and roof
    m.box((-0.5, 9.5, -8), (16.5, 15, 13), {"east": f"car_cabin_{colour}", "west": f"car_cabin_{colour}", "up": paint})
    m.box((-0.2, 15, -7.4), (16.2, 15.6, 12.4), paint)
    # windscreen and rear window: plates tilted from the bonnet / boot up to the roof, deep enough to close the sides
    ws_len = math.hypot(19 - 13, 15.6 - 9.5)
    ang = math.degrees(math.atan2(19 - 13, 15.6 - 9.5))
    m.box((-0.5, 9.5, 12), (16.5, 9.5 + ws_len, 19), {"south": "car_windscreen", "east": "car_glass", "west": "car_glass"},
          rot=tilt("x", -ang, (8, 9.5, 19)))
    rw_len = math.hypot(12.5 - 8, 15.6 - 9.5)
    ang = math.degrees(math.atan2(12.5 - 8, 15.6 - 9.5))
    m.box((-0.5, 9.5, -12.5), (16.5, 9.5 + rw_len, -6), {"north": "car_windscreen", "east": "car_glass", "west": "car_glass"},
          rot=tilt("x", ang, (8, 9.5, -12.5)))
    # bumpers, lights, mirrors, door sills
    m.box((-1.3, 2.2, 31), (17.3, 5.6, 32), {"*": paint, "down": "car_trim", "south": f"car_front_{colour}"},
          uv={"south": [0, 11, 16, 16]})
    m.box((-1.3, 2.2, -16), (17.3, 5.6, -15), {"*": paint, "down": "car_trim", "north": f"car_rear_{colour}"},
          uv={"north": [0, 11, 16, 16]})
    m.box((-1.3, 2.4, 31.4), (17.3, 2.9, 32), "car_trim")
    # rounded edge where the bonnet meets the nose, and over the boot
    m.box((-1.5, 8.6, 29.6), (17.5, 10.0, 31.0), paint, rot=tilt("x", 45, (8, 9.3, 30.3)))
    m.box((-1.5, 8.6, -15), (17.5, 10.0, -13.6), paint, rot=tilt("x", 45, (8, 9.3, -14.3)))
    m.box((0.2, 6.9, 31), (4.6, 8.7, 31.4), {"south": "car_headlight", "east": "car_chrome", "west": "car_chrome", "up": "car_chrome"}, emit=11)
    m.box((11.4, 6.9, 31), (15.8, 8.7, 31.4), {"south": "car_headlight", "east": "car_chrome", "west": "car_chrome", "up": "car_chrome"}, emit=11)
    m.box((-1.2, 6.7, -15.4), (4.0, 8.5, -15), {"north": "car_taillight", "east": "car_trim", "west": "car_trim"}, emit=9)
    m.box((12.0, 6.7, -15.4), (17.2, 8.5, -15), {"north": "car_taillight", "east": "car_trim", "west": "car_trim"}, emit=9)
    m.box((-2.2, 10.2, 14.5), (-0.5, 11.6, 16.2), paint)
    m.box((16.5, 10.2, 14.5), (18.2, 11.6, 16.2), paint)
    m.box((4, 9.5, 31), (12, 9.8, 31.3), "car_chrome")  # bonnet edge
    return m


for _c in ("blue", "red", "white"):
    car(_c)

w = model("car_wheel", CAR_SCALE, base=8 - WHEEL_R, about="Saloon wheel: axle along x, centre at (8, 8, 8)")
_a = WHEEL_R
_t = _a * math.tan(math.radians(22.5))
for _ang in (0, 45, -45):
    w.box((6.7, 8 - _a, 8 - _t), (9.3, 8 + _a, 8 + _t), {"up": "car_tyre", "down": "car_tyre", "north": "car_tyre",
                                                         "south": "car_tyre", "east": "car_tyre_side", "west": "car_tyre_side"},
          rot=tilt("x", _ang, (8, 8, 8)) if _ang else None)
w.box((6.7, 8 - _t, 8 - _a), (9.3, 8 + _t, 8 + _a), {"north": "car_tyre", "south": "car_tyre", "east": "car_tyre_side", "west": "car_tyre_side"})
w.box((6.62, 8 - _a, 8 - _a), (9.38, 8 + _a, 8 + _a), {"east": "car_wheel", "west": "car_wheel"})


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

m = model("floor_lamp", about="Floor lamp with a glowing shade")
m.box((5, 0, 5), (11, 0.8, 11), "metal_black")
m.box((7.5, 0.8, 7.5), (8.5, 25, 8.5), "metal_black")
m.box((3.5, 24, 3.5), (12.5, 31, 12.5), {"*": "lamp_shade", "up": None, "down": "bulb"}, emit=13)

m = model("plant_big", about="Potted plant, about 1.7 blocks tall")
m.box((4, 0, 4), (12, 8, 12), {"*": "terracotta_pot", "up": "soil"})
for ang in (0, 45, -45):
    m.box((-2, 6, 7.99), (18, 27, 8.01), {"north": "leaves", "south": "leaves"}, rot=tilt("y", ang, (8, 8, 8)) if ang else None)
m.box((7.99, 6, -2), (8.01, 27, 18), {"east": "leaves", "west": "leaves"})

m = model("bookshelf", about="Walnut bookshelf, 1 block wide and 2 tall")
m.box((0, 0, 10), (16, 31, 16), {"*": "wood_walnut", "south": "books"})
m.box((0, 31, 10), (16, 32, 16.5), "wood_walnut")
m.box((0, 0, 16), (1, 31, 16.5), "wood_walnut")
m.box((15, 0, 16), (16, 31, 16.5), "wood_walnut")
m.box((1, 15.2, 16), (15, 16, 16.5), "wood_walnut")

m = model("rug", about="Rug, 2.5 x 2 blocks")
m.box((-12, 0, -8), (28, 0.4, 24), {"up": "rug", "north": "rug", "south": "rug", "east": "rug", "west": "rug"})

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
    m = model(name, about=about or "Kitchen counter, 1 block; back against z 0")
    m.box((0, 1, 0), (16, 14, 15), {"*": "wood_white", "south": front})
    m.box((0, 0, 0), (16, 1, 14), "plastic_black")
    m.box((0, 14, 0), (16, 15, 16), {"*": "stone_counter", "up": top})
    return m


counter("counter")
counter("counter_drawers", front="drawer_front")
m = counter("counter_sink", top="sink_top", about="Kitchen counter with a sink and tap")
m.box((7.2, 15, 1.5), (8.8, 20, 3), "metal_steel")
m.box((7.2, 18.5, 3), (8.8, 20, 7), "metal_steel")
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

m = model("ceiling_light", about="Ceiling light; hangs from the block above (top at y 16)")
m.box((5, 15, 5), (11, 16, 11), "plastic_white")
m.box((7.5, 11, 7.5), (8.5, 15, 8.5), "metal_black")
m.box((5, 8, 5), (11, 11, 11), {"*": "lamp_shade", "down": "bulb"}, emit=14)

# ------------------------------------------------------------------------------------------------ bedroom

m = model("double_bed", about="Double bed, 2 blocks wide and about 2.2 long; headboard at the back (-z)")
m.box((-8, 2, -12), (24, 6, 23), "wood_walnut")
m.box((-7.5, 6, -10), (23.5, 10, 22.5), "bed_sheet")
m.box((-7.8, 7, -3), (23.8, 10.8, 22.8), {"*": "duvet", "down": None})
m.box((-6, 10, -9.5), (6.5, 12.6, -4), "pillow")
m.box((9.5, 10, -9.5), (22, 12.6, -4), "pillow")
m.box((-8, 2, -12), (24, 24, -10), "fabric_teal")
for x, z in ((-8, -12), (22.5, -12), (-8, 21.5), (22.5, 21.5)):
    m.box((x, 0, z), (x + 1.5, 2, z + 1.5), "wood_walnut")

m = model("bedside_table", about="Bedside table with drawers")
m.box((2, 1, 3), (14, 10, 15), {"*": "wood_walnut", "south": "drawer_front"})
for x, z in ((2, 3), (13, 3), (2, 14), (13, 14)):
    m.box((x, 0, z), (x + 1, 1, z + 1), "metal_black")

m = model("table_lamp", about="Small table lamp")
m.box((6, 0, 6), (10, 0.8, 10), "ceramic_white")
m.box((7.5, 0.8, 7.5), (8.5, 5, 8.5), "ceramic_white")
m.box((5, 5, 5), (11, 10, 11), {"*": "lamp_shade", "down": "bulb", "up": None}, emit=12)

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

m = model("plant_small", about="Small potted plant")
m.box((5.5, 0, 5.5), (10.5, 5, 10.5), {"*": "ceramic_white", "up": "soil"})
for ang in (0, 45, -45):
    m.box((3, 4, 7.99), (13, 13, 8.01), {"north": "leaves", "south": "leaves"}, rot=tilt("y", ang, (8, 8, 8)) if ang else None)

m = model("fruit_bowl", about="Bowl of fruit")
m.box((4, 0, 4), (12, 2, 12), "ceramic_white")
m.box((4.5, 2, 4.5), (11.5, 3.6, 11.5), "fruit")

m = model("kettle", about="Kettle")
m.box((5.5, 0, 5.5), (10.5, 0.6, 10.5), "plastic_black")
m.box((6, 0.6, 6), (10, 6, 10), "metal_steel")
m.box((10, 3, 7.4), (11.4, 6, 8.6), "plastic_black")
m.box((5, 4.5, 7.6), (6, 5.5, 8.4), "metal_steel")

m = model("toaster", about="Toaster")
m.box((4.5, 0, 6), (11.5, 5, 10), {"*": "paint_red", "up": "metal_black"})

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
