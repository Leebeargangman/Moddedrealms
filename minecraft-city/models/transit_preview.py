"""Render the route panels at their actual bus and shelter mount points."""
from PIL import Image, ImageDraw
from fleet_preview import assemble
from models import MODELS
from preview import scene
from textures import font
from transit import MODELS as BUS, ROUTES
from vehicles import VEHICLES


def sheet():
    out = Image.new("RGB", (1360, 1024), "#0e213b")
    d = ImageDraw.Draw(out)
    d.text((30, 22), "REALM CITY    /    BUS SERVICE", font=font(30), fill="white")
    d.text((1330, 30), "1.18    /    ROUTE COLOURS", font=font(18), fill=ROUTES[2], anchor="ra")

    def panel(sc, rect, eye, aim, fov, night=False):
        x, y, w, h = rect
        sky = (46, 69, 96) if night else (179, 205, 219)
        im = sc.render(eye, aim, (2*w, 2*h), fov, sky, night)
        out.paste(im.resize((w, h), Image.Resampling.LANCZOS), (x, y))

    sc = assemble(VEHICLES["bus"], "blue")
    sc.add(BUS["bus_board_1"], (0, 0, 0))
    sc.cube(-14, -.1, -13, "metal_steel", 28, .1, 26)
    for x in (-1.8, 1.8):
        sc.cube(x, .002, -12, "car_paint_white", .08, .005, 24)
    panel(sc, (30, 82, 740, 438), (-7, 3.2, 10), (0, 1.25, 1), 23)

    sc = scene()
    sc.add(MODELS["bus_shelter"], (0, 0, 0))
    sc.add(BUS["bus_map"], (.9375, 1, -.875))
    sc.add(BUS["bus_stop_sign_2"], (-2.2, 0, .3))
    sc.cube(-10, -.1, -10, "metal_steel", 20, .1, 20)
    panel(sc, (784, 82, 546, 438), (-2.5, 2.4, 8), (-.68, 1.47, 0), 27)

    for n in ROUTES:
        x = 30 + (n-1)*228
        sc = assemble(VEHICLES["bus"], "blue")
        sc.add(BUS[f"bus_board_{n}"], (0, 0, 0))
        panel(sc, (x, 536, 214, 100), (0, 2, 7), (0, 2.155, 3.55), 16, True)
        sc = scene()
        sc.add(BUS[f"bus_stop_sign_{n}"], (0, 0, 0), 12)
        panel(sc, (x, 636, 214, 328), (0, 2, 5), (0, 2.22, 0), 24, True)

    for name, y, centre, fov in (("bus_map", 536, .53, 17), ("travel_card", 800, .5, 13)):
        sc = scene()
        sc.add(BUS[name], (0, 0, 0))
        panel(sc, (942, y, 388, 250 if y == 536 else 164), (.45, centre, 4), (0, centre, 0), fov)
    d.text((30, 979), "NIGHT VIEW    /    ROUTES 1 – 4", font=font(18), fill="white")
    d.text((942, 979), "SHELTER MAP    /    DAY PASS", font=font(18), fill="white")
    out.quantize(256, dither=Image.Dither.NONE).save("previews/transit.png")


if __name__ == "__main__":
    sheet()
