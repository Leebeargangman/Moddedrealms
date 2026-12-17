"""Electric dashboard, Phone 2, navigation font and shift uniforms."""
from functools import partial
from io import BytesIO
import json

from PIL import Image, ImageDraw, ImageOps

from citykit import Model
from textures import tex, solid
from transit import INK, PAPER, ROUTES, label
from vehicles import VEHICLES

MINT, GOLD = ROUTES[2], ROUTES[1]
SLATE, BLUE = "#263e5a", "#4285b7"
MODELS = {}


def pointer(d, x, y, r):
    d.polygon([(x, y-r), (x+r, y+r), (x, y+r//2), (x-r, y+r)], PAPER)
    d.polygon([(x, y-r+6), (x+r-4, y+r-4), (x, y+r//2-2)], MINT)


def dashboard(state):
    im = Image.new("RGB", (192, 112), "#0a1628")
    d = ImageDraw.Draw(im)
    if state == "off":
        d.polygon([(0, 0), (100, 0), (0, 72)], "#182639")
        d.arc((78, 39, 114, 75), -54, 234, "#708195", 5)
        d.rectangle((94, 34, 98, 54), "#708195")
    elif state == "on":
        d.polygon([(0, 111), (60, 3), (132, 3), (191, 111)], SLATE)
        for s in (-1, 1):
            d.line((96+s*81, 116, 96+s*29, 0), MINT, 8)
            for i in range(3):
                d.line((96+s*(13+i*8), 8+i*36, 96+s*(17+i*8), 24+i*36), PAPER, 4)
        pointer(d, 96, 69, 21)
    else:
        d.ellipse((64, 9, 128, 73), MINT)
        d.polygon([(68, 58), (124, 58), (96, 94)], MINT)
        d.line([(80, 41), (92, 52), (112, 29)], INK, 7)
        d.line((76, 100, 116, 100), MINT, 4)
    return im


for state in ("off", "on", "arrive"):
    name = "autopilot_screen_" + state
    tex(name, fit=True)(partial(dashboard, state))
    m = MODELS[name] = Model(name, VEHICLES["electric"]["scale"])
    # Same origin as the car. Cover the radio, stay to the passenger side of the steering rim.
    m.box((6.32, 7, 17.83), (9.68, 10.1, 17.96), "car_trim")
    m.box((2.72, 8.6, 17.35), (8.36, 12.12, 17.85), "metal_black")
    m.box((2.92, 8.82, 17.32), (8.16, 11.90, 17.35), {"north": name},
          emit=0 if state == "off" else 13)


@tex("phone2_map", fit=True)
def phone_map():
    im = Image.new("RGB", (128, 240), INK)
    d = ImageDraw.Draw(im)
    d.polygon([(0, 105), (50, 155), (50, 240), (0, 240)], "#16638b")
    for x in (19, 55, 101):
        d.line((x, 60, x, 200), SLATE, 6)
    for y in (82, 118, 152, 184):
        d.line((0, y, 127, y), SLATE, 6)
    d.rounded_rectangle((62, 124, 92, 144), 4, "#286562")
    d.line([(55, 183), (55, 118), (101, 118), (101, 83)], MINT, 7)
    d.ellipse((91, 73, 111, 93), ROUTES[3], PAPER, 3)
    d.ellipse((38, 147, 72, 181), BLUE)
    pointer(d, 55, 163, 11)
    d.rounded_rectangle((0, 0, 127, 62), 12, MINT)
    d.rounded_rectangle((46, 5, 82, 12), 4, INK)
    d.line([(20, 50), (20, 31), (38, 31)], INK, 6)
    d.polygon([(34, 20), (46, 31), (34, 42)], INK)
    label(d, (84, 37), "40 m", 21)
    for x, c in zip((14, 51, 88), (GOLD, ROUTES[4], MINT)):
        d.rounded_rectangle((x, 198, x+25, 223), 7, c)
    d.line((44, 232, 84, 232), PAPER, 3)
    return im


tex("phone2_teal")(partial(solid, (21, 135, 140), n=5))
m = MODELS["phone2"] = Model("phone2")
m.box((4, 1, 7.4), (12, 15, 8.6), "phone2_teal")
m.box((4.1, 1.1, 8.6), (11.9, 14.9, 8.72), "metal_black")
m.box((4.35, 1.35, 8.72), (11.65, 14.65, 8.75), {"south": "phone2_map"}, emit=12)
m.box((3.82, 9, 7.8), (4, 11.5, 8.2), "car_chrome")
m.box((12, 8.5, 7.8), (12.17, 10, 8.2), "car_chrome")
m.box((8.9, 10, 7.17), (11.45, 14.45, 7.4), "car_trim")
for y in (11.2, 13.2):
    m.box((9.4, y-.72, 7.05), (10.9, y+.72, 7.17), "metal_black")
    m.box((9.7, y-.36, 7), (10.5, y+.36, 7.05), "fleet_ice")


def gps():
    # One 11-pixel cell per cue. White ink inherits the text component's colour.
    strip = Image.new("RGBA", (77, 11))
    for i in range(7):
        tile = Image.new("RGBA", (11, 11))
        d = ImageDraw.Draw(tile)
        if i == 0:
            d.polygon([(0, 5), (5, 0), (10, 5), (7, 5), (7, 10), (3, 10), (3, 5)], "white")
        elif i in (1, 2):
            d.polygon([(0, 4), (4, 0), (4, 3), (8, 3), (10, 5), (10, 10),
                       (7, 10), (7, 6), (4, 6), (4, 8)], "white")
        elif i in (3, 4):
            d.polygon([(0, 0), (7, 0), (5, 2), (10, 7), (10, 10), (7, 10),
                       (7, 8), (2, 4), (0, 6)], "white")
        elif i == 5:
            d.line([(9, 10), (9, 3), (7, 1), (5, 1), (3, 3), (3, 6)], "white", 3)
            d.polygon([(0, 6), (6, 6), (3, 10)], "white")
        else:
            d.ellipse((1, 0, 9, 8), "white")
            d.polygon([(2, 7), (8, 7), (5, 10)], "white")
            d.ellipse((4, 3, 6, 5), (0, 0, 0, 0))
        strip.paste(ImageOps.mirror(tile) if i in (2, 4) else tile, (11*i, 0))
    return strip


def uniform(name):
    # Double-resolution humanoid UV sheet. Leave the face, sleeves and legs clear.
    im = Image.new("RGBA", (128, 64))
    d = ImageDraw.Draw(im)
    if name == "bus_driver_cap":
        d.rectangle((16, 0, 31, 15), SLATE)
        d.rectangle((0, 16, 63, 22), INK)
        d.rectangle((0, 16, 63, 17), SLATE)
        d.line((0, 21, 63, 21), GOLD)
        d.rectangle((16, 22, 31, 23), "#060f21")
        d.polygon([(20, 16), (27, 16), (27, 19), (24, 22), (20, 19)], GOLD)
        d.rectangle((22, 17, 25, 18), INK)
    else:
        lime, orange = "#d6f53c", "#ff791e"
        d.rectangle((40, 32, 55, 39), lime)
        d.rectangle((32, 40, 79, 63), lime)
        for y in (52, 59):
            d.rectangle((32, y-1, 79, y+2), orange)
            d.rectangle((32, y, 79, y+1), PAPER)
        for x in (42, 51, 66, 75):
            d.rectangle((x, 32 if x < 56 else 40, x+2, 51), orange)
            d.rectangle((x+1, 32 if x < 56 else 40, x+1, 51), PAPER)
        d.rectangle((46, 32, 49, 39), (0, 0, 0, 0))
        d.polygon([(44, 40), (51, 40), (48, 47), (47, 47)], (0, 0, 0, 0))
        d.rectangle((47, 47, 48, 63), INK)
        d.rectangle((65, 43, 78, 49), INK)
        for y, row in enumerate(("1110111010001", "0100101010001", "0100101010101",
                                 "0100101010101", "0100111001010")):
            for x, pixel in enumerate(row):
                if pixel == "1":
                    d.point((66+x, 44+y), PAPER)
    return im


def extras(files):
    def png(path, im):
        buf = BytesIO()
        im.save(buf, "PNG")
        files["assets/realmcity/textures/"+path+".png"] = buf.getvalue()

    def write(path, obj):
        files["assets/realmcity/"+path+".json"] = json.dumps(obj, indent=1).encode()

    png("font/gps", gps())
    write("font/gps", {"providers": [{"type": "bitmap", "file": "realmcity:font/gps.png",
                                      "ascent": 9, "height": 11, "chars": ["\ue100\ue101\ue102\ue103\ue104\ue105\ue106"]}]})
    for name in ("bus_driver_cap", "tow_vest"):
        atlas = uniform(name)
        png("entity/equipment/humanoid/"+name, atlas)
        write("equipment/"+name, {"layers": {"humanoid": [{"texture": "realmcity:"+name}]}})
        icon = Image.new("RGBA", (32, 32))
        if name == "bus_driver_cap":
            icon.paste(atlas.crop((12, 16, 36, 24)), (4, 10))
            ImageDraw.Draw(icon).polygon([(7, 18), (24, 18), (27, 21), (5, 21)], INK)
        else:
            icon.paste(atlas.crop((38, 40, 58, 64)), (6, 4))
        png("item/"+name, icon)
        write("models/item/"+name, {"parent": "minecraft:item/generated", "textures": {"layer0": "realmcity:item/"+name}})
        write("items/"+name, {"model": {"type": "minecraft:model", "model": "realmcity:item/"+name}})
