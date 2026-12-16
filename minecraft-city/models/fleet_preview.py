"""Render the fleet from the plugin catalog, including hinged doors and axle positions."""
from PIL import Image, ImageDraw
from citykit import Model, _rot
from models import MODELS
from vehicles import VEHICLES
from textures import font
from preview import scene


def assemble(v, colour, opened=False, wreck=False):
    sc = scene()
    s = v["scale"]/16
    sc.add(MODELS[v["damaged" if wreck else "body"].replace("<colour>", colour)], (0, 0, 0))
    for i, door in enumerate(v["doors"]):
        if wreck and i == 0:
            sc.add(MODELS[door["model"]+"_"+colour+"_loose"], (v["size"][1]/2+1, 0, -.35), -32)
            continue
        x, z = door["hinge"]
        sc.add(MODELS[door["model"]+"_"+colour], ((x-8)*s, 0, (z-8)*s), door["swing"] if opened else 0)
    for x, y, z in v["wheels"]:
        sc.add(MODELS[v["wheel_model"]], ((x-8)*s, (y-8)*s, (z-8)*s))
    if v["steering"]:
        x, y, z = v["steering"]["centre"]
        i = len(sc.quads)
        sc.add(MODELS[v["steering"]["model"]], (0, -8*s, 0))
        for points, *_ in sc.quads[i:]:
            points[:] = points @ _rot("x", -v["steering"]["tilt"]).T + [(x-8)*s, y*s, (z-8)*s]
    return sc


def render(v):
    sc = assemble(v, v["colours"][0])
    length, width, height = v["size"]
    h = height*.39
    # One-block paving squares with lane markings 3.5 blocks apart.
    for x in range(-9, 9):
        for z in range(-10, 10):
            sc.cube(x, -.1, z, "metal_steel" if (x+z)%2 else "car_paint_silver", sy=.1)
    for x in (-1.78, 1.72):
        sc.cube(x, .002, -7, "car_paint_white", sx=.06, sy=.005, sz=14)
    d = max(2.9*length, 5*height, 7.2)
    eye = (.8*d, h+.32*d, .57*d)
    return sc.render(eye, (0, h, 0), (800, 448), fov=15).resize((400, 224), Image.Resampling.LANCZOS)


def seats(v):
    sc = assemble(v, v["colours"][0], True)
    s = v["scale"]/16
    # Remove the roof and upper panels, then mark mount points on the seat tops.
    sc.quads = [q for q in sc.quads if q[0][:,1].min() < v["seats"][0][1]*s + .48]
    for i, (x, y, z) in enumerate(v["seats"]):
        dot = Model("mount")
        dot.box((6, 0, 6), (10, .02, 10), "paint_yellow" if not i else "fleet_ice", emit=12)
        sc.add(dot, ((x-8)*s, y*s+.01, (z-8)*s))
    return sc.render((.01, 14, 0), (0, 0, 0), (800, 448), fov=21,
                     sky=(33, 56, 76)).resize((400, 224), Image.Resampling.LANCZOS)


def montage(cutaway=False):
    sheet = Image.new("RGB", (1280, 1780), "#112338")
    draw = ImageDraw.Draw(sheet)
    draw.text((24, 18), "REALM CITY    /    VEHICLES", font=font(30), fill="white")
    legend = "Yellow driver    /    Aqua passengers    /    Doors open" if cutaway else "1.16     •     3.5 block lanes     /     1 block tiles"
    draw.text((1256, 28), legend, font=font(17), fill="#97dcd4", anchor="ra")
    for i, v in enumerate(VEHICLES.values()):
        x, y = 24+416*(i%3), 80+282*(i//3)
        sheet.paste(seats(v) if cutaway else render(v), (x, y))
        draw.text((x, y+233), v["name"], font=font(18), fill="white")
        specs = " × ".join(f"{n:.2f}" for n in v["size"][:2])
        draw.text((x+400, y+236), f"{len(v['seats'])}P   /   {specs}", font=font(15), fill="#97dcd4", anchor="ra")
    sheet.quantize(256, dither=Image.Dither.NONE).save("previews/seats.png" if cutaway else "previews/vehicles.png")


if __name__ == "__main__":
    montage(True)
    montage()
