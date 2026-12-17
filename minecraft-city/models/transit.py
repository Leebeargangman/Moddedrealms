"""Bus displays and ticket. Kept separate from the building furniture menu."""
from functools import partial
from PIL import Image, ImageDraw
from citykit import Model
from textures import font, tex
from vehicles import VEHICLES

INK, PAPER = "#0e213b", "#f7f6e9"
ROUTES = {1: "#ffc239", 2: "#46e5c4", 3: "#ff786a", 4: "#ba9aff"}
MODELS = {}


def label(d, xy, text, size, colour=INK):
    f = font(size)
    x0, y0, x1, y1 = f.getbbox(text)
    d.text((xy[0]-(x0+x1)/2, xy[1]-(y0+y1)/2), text, font=f, fill=colour)


def bus_icon(d, x, y, colour, bg):
    for dx in (6, 34):
        d.rectangle((x+dx, y+35, x+dx+8, y+45), colour)
    d.rounded_rectangle((x, y, x+48, y+40), radius=7, fill=colour)
    d.rectangle((x+14, y+4, x+34, y+6), bg)
    d.rectangle((x+5, y+10, x+43, y+26), bg)
    for dx in (6, 36):
        d.rectangle((x+dx, y+31, x+dx+6, y+35), bg)


def route_plate(n):
    im = Image.new("RGB", (256, 56), INK)
    d = ImageDraw.Draw(im)
    d.rectangle((191, 0, 255, 55), ROUTES[n])
    label(d, (223, 28), str(n), 60)
    label(d, (111, 28), "ROUTE", 36, PAPER)
    for x in (9, 23):
        d.line([(x, 14), (x+11, 28), (x, 42)], ROUTES[n], 6)
    return im


def stop(n):
    im = Image.new("RGB", (128, 128), ROUTES[n])
    d = ImageDraw.Draw(im)
    bus_icon(d, 10, 24, INK, ROUTES[n])
    label(d, (92, 48), str(n), 98)
    d.rectangle((0, 94, 127, 127), INK)
    label(d, (64, 111), "BUS STOP", 21, PAPER)
    return im


@tex("bus_map", fit=True)
def route_map():
    # A network symbol for all four lines. Actual stops and times belong to the plugin.
    im = Image.new("RGB", (192, 256), PAPER)
    d = ImageDraw.Draw(im)
    d.rectangle((0, 0, 191, 43), INK)
    label(d, (96, 22), "BUS ROUTES", 23, PAPER)
    for n, colour in ROUTES.items():
        y = 38 + n*34
        d.rounded_rectangle((9, y-13, 37, y+13), 5, colour)
        label(d, (23, y), str(n), 24)
        end = y + (14 if n % 2 else -14)
        d.line([(46, y), (110, y), (124, end), (176, end)], INK, 12)
        d.line([(46, y), (110, y), (124, end), (176, end)], colour, 8)
        for x, h in ((51, y), (145, end), (173, end)):
            d.ellipse((x-5, h-5, x+5, h+5), PAPER, INK, 3)
    d.rounded_rectangle((78, 65, 92, 181), 7, PAPER, INK, 3)
    for n, colour in ROUTES.items():
        y = 38 + n*34
        d.ellipse((81, y-4, 89, y+4), colour, INK, 2)
    d.rectangle((0, 205, 191, 255), INK)
    label(d, (96, 221), "REALM CITY", 19, PAPER)
    label(d, (96, 242), "DAY PASS", 15, ROUTES[2])
    return im


@tex("travel_card", fit=True)
def ticket():
    im = Image.new("RGB", (224, 136), INK)
    d = ImageDraw.Draw(im)
    d.rectangle((0, 0, 223, 79), ROUTES[2])
    d.ellipse((134, 10, 192, 68), ROUTES[1])
    for i, top in enumerate((64, 51, 43, 59, 38, 52, 66, 54, 27, 47, 56, 68, 61, 48, 36, 53)):
        x = 14*i
        d.rectangle((x, top, x+13, 81), INK)
        for y in range(top+6, 74, 11):
            d.rectangle((x+4, y, x+7, y+3), ROUTES[1] if (i+y)%3 else ROUTES[2])
    label(d, (62, 19), "REALM CITY", 17)
    label(d, (110, 99), "DAY PASS", 33, PAPER)
    for n, colour in ROUTES.items():
        x = (n-1)*56
        d.rectangle((x, 121, x+55, 135), colour)
    return im


for n in ROUTES:
    name = f"bus_board_{n}"
    tex(name, fit=True)(partial(route_plate, n))
    board = MODELS[name] = Model(name, VEHICLES["bus"]["scale"])
    # Same origin as the moving bus. Cover the fixed label (z=31.747) inside the bumper plane.
    board.box((2.25, 13.26, 31.76), (13.75, 15.79, 31.98),
              {"*": "metal_black", "south": name}, emit=13)

    name = f"bus_stop_sign_{n}"
    tex(name, fit=True)(partial(stop, n))
    pole = MODELS[name] = Model(name, 1.5)
    pole.box((6, 0, 6), (10, .6, 10), "metal_black")
    pole.box((6.8, .6, 6.8), (9.2, 4, 9.2), "metal_black")
    pole.box((7.25, 4, 7.25), (8.75, 21, 8.75), "metal_steel")
    for y in (5, 18, 19):
        pole.box((7.15, y, 7.15), (8.85, y+.5, 8.85), "metal_black")
    pole.box((2.5, 21, 7), (13.5, 32, 9), "metal_black")
    pole.box((2.85, 21.35, 6.94), (13.15, 31.65, 9.06), {"south": name, "north": name}, emit=10)

wall = MODELS["bus_map"] = Model("bus_map", 2)
wall.box((4.75, 0, 7.75), (11.25, 8.5, 8.25), "metal_black")
wall.box((5, .25, 8.25), (11, 8.25, 8.32), {"south": "bus_map"}, emit=10)

card = MODELS["travel_card"] = Model("travel_card")
card.box((1, 3.75, 7.8), (15, 12.25, 8.2),
         {"*": "metal_black", "south": "travel_card", "north": "travel_card"}, shade=False)
