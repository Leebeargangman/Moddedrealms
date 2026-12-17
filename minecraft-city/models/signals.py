"""Switchable junction displays and driving documents."""
from functools import partial

from PIL import Image, ImageDraw

from citykit import Model
from textures import tex
from transit import INK, PAPER, label

MODELS = {}
COLOURS = {"red": "#ff3936", "amber": "#ffb51b", "green": "#25f296"}


def lens(colour):
    im = Image.new("RGB", (64, 64), "#10141b")
    d = ImageDraw.Draw(im)
    d.ellipse((1, 1, 62, 62), "#22303c", "#45515b", 2)
    d.ellipse((4, 4, 59, 59), COLOURS.get(colour, "#1a222c"))
    for x in range(8, 58, 5):
        for y in range(8, 58, 5):
            if (x-31)**2 + (y-31)**2 < 25**2:
                d.ellipse((x, y, x+2, y+2), "#ffefb9" if colour != "off" else "#29313d")
    return im


def crossing(state):
    im = Image.new("RGB", (64, 64), "#10141b")
    d = ImageDraw.Draw(im)
    if state == "walk":
        c = COLOURS["green"]
        d.ellipse((31, 5, 42, 16), c)
        d.line([(13, 32), (22, 22), (33, 21), (42, 31), (53, 32)], c, 5)
        d.line((33, 21, 29, 36), c, 10)
        d.line([(11, 54), (20, 49), (29, 35), (41, 43), (47, 57)], c, 7)
    else:
        c = COLOURS["red"]
        for i, top in enumerate((14, 6, 9, 17)):
            x = 18+i*8
            d.rounded_rectangle((x, top, x+5, 37), 3, c)
        d.polygon([(18, 30), (47, 30), (47, 44), (40, 57), (25, 57),
                   (7, 33), (9, 29), (13, 30), (18, 35)], c)
    return im


def pole(name, top):
    # All posts start at y=-16 and stand at x=z=8.
    m = MODELS[name] = Model(name, 2)
    m.box((6, -16, 6), (10, -15, 10), "metal_black")
    m.box((6.6, -15, 6.6), (9.4, -10, 9.4), "paint_black")
    m.box((7.1, -10, 7.1), (8.9, top, 8.9), "metal_steel")
    for y in (-10, -8.8, top-1):
        m.box((6.95, y, 6.95), (9.05, y+.65, 9.05), "metal_black")
    return m


for state in (*COLOURS, "off"):
    tex("diodes_"+state, fit=True)(partial(lens, state))
    for prefix, x, y in (("traffic_light_", 8, 14), ("traffic_light_arm_", -12, 22)):
        m = pole(prefix+state, y+7)
        if x != 8:
            m.box((x-1, y+3, 7.2), (7.1, y+4.8, 8.8), "metal_steel")
            m.box((5, y+2.7, 6.9), (9.1, y+5.1, 9.1), "metal_black")
            m.box((x-.8, y-4, 7.3), (x+.8, y+3, 8.7), "metal_black")
        for dy in (-4, 4):
            m.box((x-.7, y+dy-.6, 8.5), (x+.7, y+dy+.6, 9.5), "metal_black")
        m.box((x-3.5, y-9, 9.5), (x+3.5, y+9, 10), "paint_yellow")
        m.box((x-3.1, y-8.6, 10), (x+3.1, y+8.6, 11.8), "metal_black")
        for colour, dy in zip(COLOURS, (5.5, 0, -5.5)):
            h = y+dy
            lit = state == colour
            m.box((x-2.5, h-2.5, 11.8), (x+2.5, h+2.5, 12),
                  {"south": "diodes_"+(colour if lit else "off")}, emit=15 if lit else 0)
            m.box((x-2.65, h+2.5, 11.8), (x+2.65, h+2.85, 13.8), "plastic_black")

for state in ("walk", "stop"):
    name = "ped_signal_"+state
    tex(name, fit=True)(partial(crossing, state))
    m = pole(name, 8)
    m.box((7.4, 3, 8.9), (8.6, 5, 9.5), "metal_black")
    m.box((3.5, -.5, 9.5), (12.5, 8.5, 11.8), "metal_black")
    m.box((4, 0, 11.8), (12, 8, 12), {"south": name}, emit=15)
    m.box((3.5, 8.5, 9.5), (12.5, 9, 14), "paint_yellow")


@tex("ticket", fit=True)
def receipt():
    im = Image.new("RGB", (160, 224), PAPER)
    d = ImageDraw.Draw(im)
    d.rectangle((0, 0, 159, 35), INK)
    label(d, (80, 18), "REALM CITY", 19, PAPER)
    d.rectangle((0, 36, 159, 71), "#ffbb37")
    label(d, (80, 54), "TICKET", 28)
    for y, end in ((87, 142), (100, 108), (113, 135), (126, 86)):
        d.rectangle((14, y, end, y+4), "#687583")
    d.line([(64, 156), (98, 136), (88, 160), (116, 143), (113, 154), (144, 147)], "#2959ac", 3)
    for x in range(0, 160, 10):
        d.line((x, 171, x+4, 171), INK, 2)
    for x in range(14, 146, 6):
        d.rectangle((x, 181, x+(x*x//7)%4, 197), INK)
    label(d, (80, 211), "DRIVER COPY", 13)
    return im


ticket = MODELS["ticket"] = Model("ticket")
ticket.box((3, 1, 7.9), (13, 15, 8.1),
           {"*": "plastic_white", "south": "ticket", "north": "ticket"}, shade=False)


@tex("insurance_card", fit=True)
def certificate():
    # Keep the shield large enough to read in a phone slot. Both policies share the artwork.
    im = Image.new("RGB", (224, 144), INK)
    d = ImageDraw.Draw(im)
    mint, gold = "#4ce9be", "#ffc34a"
    d.polygon([(5, 5), (123, 5), (85, 139), (5, 139)], "#16405a")
    d.polygon([(60, 12), (109, 30), (104, 83), (90, 106), (60, 129),
               (30, 106), (16, 83), (11, 30)], mint)
    d.polygon([(60, 24), (97, 38), (93, 79), (81, 99), (60, 115)], "#19bcaa")
    d.line([(31, 63), (53, 85), (88, 45)], INK, 15, joint="curve")

    label(d, (166, 24), "REALM CITY", 14, mint)
    # Head-on car with a gold roof, dark windscreen and two lamps.
    d.polygon([(128, 75), (140, 46), (192, 46), (204, 75)], gold)
    d.polygon([(139, 68), (146, 53), (186, 53), (193, 68)], INK)
    for x in (126, 192):
        d.rounded_rectangle((x, 87, x+14, 104), 3, "#07101f")
    d.rounded_rectangle((120, 68, 212, 96), 7, gold)
    for x in (127, 190):
        d.rounded_rectangle((x, 75, x+15, 84), 3, PAPER)
    d.rectangle((150, 82, 182, 89), INK)
    label(d, (166, 121), "INSURANCE", 16, PAPER)
    return im


card = MODELS["insurance_card"] = Model("insurance_card")
card.box((1, 3.5, 7.8), (15, 12.5, 8.2),
         {"*": "metal_black", "south": "insurance_card", "north": "insurance_card"}, shade=False)
