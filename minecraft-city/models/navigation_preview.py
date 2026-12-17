"""Render the dashboard in the existing electric car and sample the uniform UVs."""
from PIL import Image, ImageDraw
from fleet_preview import assemble
from navigation import MODELS, gps, uniform, INK, SLATE, MINT, PAPER
from preview import scene
from textures import font
from vehicles import VEHICLES


def sheet():
    im = Image.new("RGB", (1280, 880), INK)
    d = ImageDraw.Draw(im)

    def title(x, y, text, size=18, colour=PAPER):
        d.text((x, y), text, font=font(size), fill=colour, anchor="lt")

    def panel(sc, box, eye, target, fov):
        x, y, w, h = box
        frame = sc.render(eye, target, (2*w, 2*h), fov, (161, 198, 214))
        im.paste(frame.resize((w, h), Image.Resampling.LANCZOS), (x, y))

    title(32, 26, "REALM CITY    /    AUTOPILOT", 30)
    title(1020, 33, "1.19    /    NAVIGATION", 18, MINT)
    car = assemble(VEHICLES["electric"], "silver")
    car.add(MODELS["autopilot_screen_on"], (0, 0, 0))
    # Split the floor for the preview renderer, which skips faces crossing the camera.
    car.cube(-.60, .22, .49, "car_carpet", 1.2, .097, .62)
    car.cube(-4, -.1, 2.25, "metal_steel", 8, .1, 16)
    panel(car, (32, 82, 760, 390), (.375, 1.41, .28), (.13, 1.035, .91), 48)
    for i, state in enumerate(("off", "on", "arrive")):
        sc = scene()
        sc.add(MODELS["autopilot_screen_"+state], (0, 0, 0))
        x = 32+i*256
        panel(sc, (x, 482, 248, 162), (-.23, .975, -.7), (-.23, .975, .88), 14)
        title(x, 657, state.upper(), 16, MINT)

    sc = scene()
    sc.add(MODELS["phone2"], (0, 0, 0))
    panel(sc, (804, 82, 444, 390), (.72, .68, 3), (0, .5, 0), 19)
    title(820, 99, "PHONE 2", 16, INK)
    cap, vest = uniform("bus_driver_cap"), uniform("tow_vest")
    for i, (a, b, side) in enumerate(((16, 40, "FRONT"), (48, 64, "BACK"))):
        x = 882+i*214
        d.rectangle((x, 482, x+63, 546), "#897566")
        d.rectangle((x-32, 547, x+95, 642), SLATE)
        for atlas, u, v, h, y in ((cap, a, 16, 16, 482), (vest, b, 40, 24, 547)):
            piece = atlas.crop((u, v, u+16, v+h)).resize((64, 4*h), Image.Resampling.NEAREST)
            im.paste(piece, (x, y), piece)
        title(x-43, 657, "SHIFT   /   "+side, 16, MINT)

    d.rectangle((32, 709, 1247, 847), SLATE)
    strip = gps()
    for i, name in enumerate(("STRAIGHT", "LEFT", "RIGHT", "SLIGHT LEFT", "SLIGHT RIGHT", "U-TURN", "ARRIVE")):
        x = 119+i*173
        icon = strip.crop((i*11, 0, i*11+11, 11)).resize((55, 55), Image.Resampling.NEAREST)
        im.paste(icon, (x-28, 731), icon)
        d.text((x, 814), name, font=font(15), anchor="mm", fill=PAPER)
    im.quantize(256, dither=Image.Dither.NONE).save("previews/navigation.png")


if __name__ == "__main__":
    sheet()
