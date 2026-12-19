"""Realm City highway, custody suite and furnished room modules. +Z faces the visitor."""
from functools import partial
from PIL import Image, ImageDraw
from textures import font, tex

STEEL, IRON, GOLD = "metal_steel", "metal_black", "paint_yellow"
OAK, DARK, WHITE = "wood_oak", "wood_walnut", "ceramic_white"
TEAL, LINEN = "fabric_teal", "fabric_cream"
SIGNS = ["highway_sign", "highway_sign_roadside", "town_welcome_sign", "speed_sign_60", "speed_sign_80"]
CUSTODY = ["cell_bars", "cell_door_closed", "cell_door_open", "prison_bunk", "cell_toilet",
           "booking_desk", "visiting_booth", "mugshot_board", "yard_fence"]
ROOMS = ["bed", "kitchen_counter", "office_desk", "shop_shelf", "restaurant_table", "bar_counter", "hotel_reception"]


def speed(limit):
    im = Image.new("RGB", (128, 128), "#34424b")
    d = ImageDraw.Draw(im)
    d.rounded_rectangle((2, 2, 125, 125), 10, "#fcfaf1")
    d.ellipse((6, 6, 121, 121), outline="#cf2937", width=10)
    d.text((64, 61), str(limit), "#151e2a", font(56), "mm")
    return im


@tex("height_chart", fit=True)
def chart():
    im = Image.new("RGB", (192, 256), "#e6eae6")
    d = ImageDraw.Draw(im)
    for cm in range(5, 201, 5):
        y = round(256 - cm*1.28)
        large = cm % 20 == 0
        for x in (0, 155):
            d.rectangle((x, y, x+(36 if large else 17), y+1), "#1c333a")
        if large:
            d.line((36, y, 155, y), "#92a5a6")
            d.text((40, y+1), str(cm), "#162931", font(11))
    return im


@tex("wire_mesh", fit=True)
def mesh():
    im = Image.new("RGBA", (64, 128))
    d = ImageDraw.Draw(im)
    for x in range(-128, 192, 8):
        for end in (x-128, x+128):
            d.line((x, 0, end, 128), "#566570")
    return im


@tex("visiting_glass", fit=True)
def glass():
    im = Image.new("RGBA", (64, 64))
    d = ImageDraw.Draw(im)
    d.rectangle((0, 0, 63, 63), outline="#9ac7dc", width=2)
    for start in (5, 14, 48):
        d.line((start, 55, start+22, 33), "#c3e4ee", 2)
    return im


def roads(model):
    # Front face centres (y,z), in blocks: (6.25,.5), (2.75,.25), (1.5,.25).
    for name, scale, dx, y, h in (("highway_sign", 4, 22, 20, 10),
                                  ("highway_sign_roadside", 2, 10, 16, 12),
                                  ("town_welcome_sign", 2, 12, 6, 12)):
        town = name == "town_welcome_sign"
        m = model(name, scale, about="Blank sign for a text display on the +Z face")
        for x in (8-dx, 8+dx):
            m.box((x-1.6, 0, 6), (x+1.6, 1, 9), "concrete_grey")
            m.box((x-.8, 1, 6.4), (x+.8, y+h+1, 8), DARK if town else STEEL)
            for yy in (1, y-1, y+h):
                m.box((x-1, yy, 6.2), (x+1, yy+.65, 8.2), GOLD if town else IRON)
        for yy in (y, y+h-1):
            m.box((7-dx, yy, 8), (9+dx, yy+1, 8.7), DARK if town else STEEL)
        w = 16 if scale == 4 else dx+3
        m.box((8-w, y, 8.7), (8+w, y+h, 9.3), DARK if town else IRON)
        m.box((8.3-w, y+.3, 9.3), (7.7+w, y+h-.3, 9.6), GOLD if town else WHITE)
        m.box((8.6-w, y+.6, 9.6), (7.4+w, y+h-.6, 10), LINEN if town else "paint_green")
        if town:
            m.box((7-w, y+h, 6), (9+w, y+h+1, 11), DARK)
    for limit in (60, 80):
        name = "speed_sign_"+str(limit)
        tex(name, fit=True)(partial(speed, limit))
        m = model(name, 2, about=f"{limit} km/h")
        m.box((6.5, 0, 6.5), (9.5, .8, 9.5), IRON)
        m.box((7.5, .8, 7.5), (8.5, 23, 8.5), STEEL)
        m.box((4, 16, 8.5), (12, 24, 9.2), {"*": STEEL, "south": name})


def custody(model):
    for name in CUSTODY[:3]:
        door = name != "cell_bars"
        m = model(name, about="One metre wide, double height" if door else "One metre square, stackable")
        h = 32 if door else 16

        def bar(x, y, z, w, height, depth, material):
            # Swing a quarter turn into +Z on the left jamb, keeping the display fixed.
            if name.endswith("_open"):
                m.box((8-z-depth, y, 8+x), (8-z, y+height, 8+x+w), material)
            else:
                m.box((x, y, z), (x+w, y+height, z+depth), material)

        for x in range(0, 16, 3):
            bar(x, 0, 7.5, 1, h, 1, STEEL)
        for yy in ([0, 14, 30] if door else [0, 14]):
            bar(0, yy, 7, 16, 2, 2, IRON)
        if door:
            bar(12, 12, 6.5, 4, 7, 3, IRON)
            bar(13, 15, 9.5, 2, 2, .5, GOLD)
            bar(13.75, 15.4, 10, .5, 1.2, .2, IRON)

    m = model("prison_bunk", about="Two steel bunks with a ladder and folded blankets")
    for x in (-8, 23):
        for z in (0, 15):
            m.box((x, 0, z), (x+1, 30, z+1), IRON)
    for y in (4, 21):
        m.box((-8, y, 0), (24, y+1, 16), STEEL)
        m.box((-7, y+1, 1), (23, y+3, 15), "bed_sheet")
        m.box((-6, y+3, 2), (-1, y+4, 14), "pillow")
        m.box((14, y+3, 1), (22, y+4, 15), "fabric_grey")
    for x in (15, 22):
        m.box((x, 0, 16), (x+1, 30, 17), IRON)
    for y in range(3, 29, 5):
        m.box((16, y, 16), (22, y+1, 17), STEEL)
    m.box((-7, 28, 15), (15, 29, 16), STEEL)

    m = model("cell_toilet", about="Wall cistern and brushed steel bowl")
    m.box((3, 0, 0), (13, 16, 4), STEEL)
    m.box((7, 12, 4), (9, 13, 4.5), IRON)
    m.box((5, 0, 4), (11, 5, 12), STEEL)
    m.box((3, 5, 4), (13, 8, 15), STEEL)
    m.box((5, 8, 5), (11, 8.1, 13), "bath_water")
    for x in (3, 11):
        m.box((x, 8, 4), (x+2, 9, 15), IRON)
    m.box((5, 8, 13), (11, 9, 15), IRON)

    m = model("visiting_booth", about="Partition with a ledge and handset on each side")
    for x in (-4, 18):
        m.box((x, 0, 2), (x+2, 32, 14), IRON)
    m.box((-2, 0, 7), (18, 12, 9), STEEL)
    m.box((-2, 12, 0), (18, 13, 16), DARK)
    m.box((-2, 13, 7.7), (18, 31, 8.3), "visiting_glass")
    m.box((-2, 31, 7), (18, 32, 9), IRON)
    for x, z in ((-2, 10), (14, 2)):
        m.box((x, 18, z+1), (x+4, 28, z+3), STEEL)
        m.box((x+1, 19, z), (x+3, 27, z+4), IRON)
        for y in (18, 26):
            m.box((x+.5, y, z-.5), (x+3.5, y+2, z+4.5), "plastic_black")
        m.box((x+1, 13, z+2), (x+1.5, 18, z+2.5), IRON)

    m = model("mugshot_board", about="Two metre height chart")
    m.box((-4, 0, 7), (20, 32, 9), {"*": IRON, "south": "height_chart"})

    m = model("yard_fence", 1.5, about="Two metre fence run with coiled wire")
    for x in (-2.66, 17.66):
        m.box((x, 0, 7.5), (x+1, 29, 8.5), STEEL)
    for y in (0, 25, 28):
        m.box((-2.66, y, 7.45), (18.66, y+.8, 8.55), IRON)
    m.box((-1.66, .8, 7.95), (17.66, 25, 8.05), {"north": "wire_mesh", "south": "wire_mesh"})
    for x in range(0, 20, 4):
        for angle in (-45, 45):
            m.box((x-.2, 26, 7.8), (x+.2, 31, 8.2), STEEL, rot=("z", angle, (x, 28.5, 8)))


def rooms(model):
    m = model("bed", about="Oak single bed with a teal runner")
    m.box((0, 0, -8), (16, 14, -6), DARK)
    m.box((1, 1, -6), (15, 4, 23), DARK)
    m.box((0, 4, -6), (16, 7, 24), "bed_sheet")
    m.box((2, 7, -5), (14, 9, 0), "pillow")
    m.box((0, 7, 2), (16, 8, 24), "duvet")
    m.box((0, 8, 16), (16, 8.5, 22), TEAL)
    for x in (1, 13):
        m.box((x, 0, 20), (x+2, 1, 23), DARK)

    m = model("shop_shelf", about="Two bays of boxed goods with shelf labels")
    m.box((-8, 0, 2), (24, 30, 3), "wood_grey")
    for x in (-8, 7.5, 23):
        m.box((x, 0, 3), (x+1, 30, 13), DARK)
    for row, y in enumerate((1, 8, 15, 22, 29)):
        m.box((-8, y, 3), (24, y+1, 14), OAK)
        if row == 4:
            break
        for i, x in enumerate((-6, -2, 2, 10, 14, 18)):
            col = ("paint_blue", GOLD, "paint_red", "paint_green")[(row+i//3) % 4]
            m.box((x, y+1, 5), (x+3.5, y+6, 12), col)
            m.box((x, y+2, 12), (x+3.5, y+4, 12.1), WHITE)
            m.box((x, y, 14), (x+2, y+1, 14.1), LINEN)

    # A table for two with matching upholstered seats, one display.
    m = model("restaurant_table", about="Bistro table for two")
    m.box((2, 0, 2), (14, 1, 14), IRON)
    m.box((7, 1, 7), (9, 12, 9), STEEL)
    m.box((0, 12, 0), (16, 13, 16), DARK)
    m.box((6, 13, 0), (10, 13.2, 16), TEAL)
    m.box((7, 13.2, 7), (9, 17, 9), WHITE)
    m.box((7.5, 17, 7.5), (8.5, 18, 8.5), "lamp_glow", emit=12)
    for x, back, plate in ((-7, -13, 1), (23, 28, 10)):
        for leg in (x-5, x+4):
            for z in (3, 12):
                m.box((leg, 0, z), (leg+1, 8, z+1), DARK)
        m.box((x-6, 8, 2), (x+6, 9, 14), TEAL)
        m.box((back, 9, 2), (back+1, 17, 14), TEAL)
        m.box((plate, 13, 5), (plate+5, 13.4, 11), WHITE)

    for name, body, top in (("kitchen_counter", "cabinet_front", "stone_counter"),
                            ("office_desk", "drawer_front", OAK),
                            ("bar_counter", DARK, OAK), ("hotel_reception", DARK, "marble_white"),
                            ("booking_desk", "wood_grey", STEEL)):
        m = model(name, about="Two metre "+name.replace("_", " "))
        office = name == "office_desk"
        y = 12 if office else 15
        m.box((-7, 0, 1), (-6 if office else 23, 1, 15), IRON)
        m.box((-7, 1, 1), (-6 if office else 23, y, 15), {"*": DARK, "south": body})
        if office:
            m.box((14, 0, 1), (23, y, 15), {"*": DARK, "south": body})
        m.box((-8, y, 0), (24, y+1, 16), top)
        if name == "kitchen_counter":
            m.box((-5, 16, 3), (6, 16.3, 13), OAK)
            m.box((11, 16, 3), (19, 18, 11), "fruit")
        elif name == "bar_counter":
            for x in (-4, 19):
                m.box((x, 1, 15), (x+1, 5, 16), GOLD)
            m.box((-6, 4, 16), (22, 5, 17), GOLD)
            for x in (1, 6):
                m.box((x, 16, 3), (x+1, 23, 4), STEEL)
                m.box((x-.5, 22, 2), (x+1.5, 25, 5), IRON)
            for x in (13, 17):
                m.box((x, 16, 9), (x+3, 20, 12), "mug")
        else:
            # Guest-facing counters have the screen turned towards staff.
            front = "south" if office else "north"
            m.box((-5, y+1, 4), (4, y+2, 8), IRON)
            m.box((-1, y+2, 5), (0, y+6, 6), STEEL)
            m.box((-7, y+4, 5), (6, y+12, 6), {"*": IRON, front: "monitor_screen"})
            m.box((10, y+1, 5), (16, y+1.4, 13), WHITE)
            m.box((11, y+1.4, 6), (15, y+1.6, 6.5), "paint_blue")
            if not office:
                m.box((-7, 11, 15), (23, 12, 15.3), GOLD)
            if name == "hotel_reception":
                for x in range(-6, 23, 3):
                    m.box((x, 1, 15), (x+1, 11, 15.3), OAK)
                m.box((17, 16, 9), (22, 17, 14), IRON)
                m.box((17.5, 17, 9.5), (21.5, 19, 13.5), GOLD)
                m.box((19, 19, 11), (20, 20, 12), STEEL)
            if name == "booking_desk":
                m.box((17, 16, 1), (22, 20, 9), IRON)
                for z, t in ((2, "paint_red"), (5, "paint_green")):
                    m.box((18, 20, z), (21, 21, z+2), t, emit=8)
