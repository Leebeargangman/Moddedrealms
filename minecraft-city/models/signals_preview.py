"""Render the junction hardware at street scale and each face up close."""
from PIL import Image, ImageDraw

from preview import scene
from signals import MODELS
from textures import font
from transit import INK, PAPER, ROUTES


def sheet():
    im = Image.new("RGB", (1200, 760), INK)
    d = ImageDraw.Draw(im)

    def panel(sc, box, eye, target, fov, sky=(171, 207, 226)):
        x, y, w, h = box
        view = sc.render(eye, target, (2*w, 2*h), fov, sky)
        im.paste(view.resize((w, h), Image.Resampling.LANCZOS), (x, y))

    def caption(x, y, text):
        d.text((x, y), text, font=font(16), anchor="lt", fill=ROUTES[2])

    d.text((32, 26), "REALM CITY    /    TRAFFIC LIGHTS", font=font(30), fill=PAPER, anchor="lt")
    caption(975, 35, "1.19    /    TRAFFIC LAW")
    sc = scene()
    sc.add(MODELS["traffic_light_arm_red"], (0, 2, 0))
    sc.add(MODELS["traffic_light_green"], (-6, 2, 0))
    sc.add(MODELS["ped_signal_walk"], (1.45, 2, 0))
    sc.cube(-10, -.25, -12, "stone_counter", 16, .15, 18)
    for side in (-9, -.5):
        sc.cube(side, -.1, -12, "concrete_grey", 3.5, .1, 18)
    for i in range(6):
        sc.cube(-5.3+i*.8, -.1, -1.4, "plastic_white", .45, .01, 1.7)
    sc.cube(-5.4, -.1, 1, "plastic_white", 4.8, .01, .14)
    panel(sc, (32, 82, 650, 600), (1.4, 1.55, 11.8), (-1.9, 2.86, 0), 38)
    caption(32, 705, "POLE    /    OVERHEAD ARM    /    CROSSING")
    for i, state in enumerate(("red", "amber", "green", "off")):
        sc = scene()
        sc.add(MODELS["traffic_light_"+state], (0, 2, 0))
        x = 700+119*i
        panel(sc, (x, 82, 111, 268), (.58, 3.64, 6), (0, 3.75, .5), 26, (58, 84, 109))
        caption(x, 367, state.upper())
    for i, state in enumerate(("walk", "stop")):
        sc = scene()
        sc.add(MODELS["ped_signal_"+state], (0, 2, 0))
        x = 700+119*i
        panel(sc, (x, 423, 111, 259), (.5, 2.25, 5), (0, 2.5, .5), 40, (58, 84, 109))
        caption(x, 705, state.upper())
    sc = scene()
    sc.add(MODELS["ticket"], (0, 0, 0))
    panel(sc, (938, 423, 230, 259), (.36, .58, 2), (0, .5, 0), 29)
    caption(938, 705, "TICKET")
    im.quantize(256, dither=Image.Dither.NONE).save("previews/signals.png")


if __name__ == "__main__":
    sheet()
