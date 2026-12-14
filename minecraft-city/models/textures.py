"""Realm City textures, drawn in code so they are ours and can be redrawn at any time.

TEX maps a name to a function returning an RGBA PIL image (square, a power of two). Names in FIT stretch over a
whole face (decals: car sides, screens, posters); the others crop by face size like normal block textures.
"""
import math
import random
from PIL import Image, ImageDraw, ImageFilter, ImageFont


def font(size, bold=True):
    return ImageFont.truetype("/usr/share/fonts/truetype/dejavu/DejaVuSans%s.ttf" % ("-Bold" if bold else ""), size)


def ctext(d, xy, text, size, fill, bold=True):
    f = font(size, bold)
    w = d.textlength(text, font=f)
    d.text((xy[0] - w / 2, xy[1] - size * 0.6), text, font=f, fill=fill)

TEX, FIT = {}, set()


def tex(name, fit=False):
    def deco(fn):
        TEX[name] = fn
        if fit:
            FIT.add(name)
        return fn
    return deco


def rgb(h):
    h = h.lstrip("#")
    return tuple(int(h[i:i + 2], 16) for i in (0, 2, 4))


def mix(a, b, t):
    return tuple(int(a[i] + (b[i] - a[i]) * t) for i in range(3))


def shade(c, f):
    return tuple(max(0, min(255, int(v * f))) for v in c)


def noise(img, amount, seed=1, mono=True):
    r = random.Random(seed)
    px = img.load()
    for y in range(img.height):
        for x in range(img.width):
            p = px[x, y]
            if len(p) == 4 and p[3] == 0:
                continue
            n = r.uniform(-amount, amount)
            px[x, y] = tuple(max(0, min(255, int(v + n))) for v in p[:3]) + ((p[3],) if len(p) == 4 else ())
    return img


def solid(c, size=16, n=0, seed=1):
    im = Image.new("RGBA", (size, size), tuple(c) + (255,))
    return noise(im, n, seed) if n else im


def vgrad(top, bottom, size=16, w=None):
    w = w or size
    im = Image.new("RGBA", (w, size))
    d = ImageDraw.Draw(im)
    for y in range(size):
        d.line([(0, y), (w, y)], fill=mix(top, bottom, y / max(1, size - 1)) + (255,))
    return im


# ------------------------------------------------------------------------------------------------ car

PAINTS = {"blue": "#1f4e8c", "red": "#b3202a", "white": "#e6e8ea", "black": "#1d1f22", "silver": "#9aa1a8",
          "yellow": "#e8b92a", "green": "#2f6b4a"}
GLASS = rgb("#1b2530")


def paint(colour):
    return rgb(PAINTS[colour])


def glass_panel(w, h, frame=None, streak=True):
    """Tinted glass: dark at the bottom, sky-tinted at the top, one soft diagonal reflection."""
    im = vgrad(mix(GLASS, (110, 140, 165), 0.45), shade(GLASS, 0.8), h, w)
    if streak:
        hl = Image.new("RGBA", (w, h), (0, 0, 0, 0))
        d = ImageDraw.Draw(hl)
        x = w * 0.18
        d.polygon([(x, h), (x + h * 0.7, 0), (x + h * 0.7 + w * 0.16, 0), (x + w * 0.16, h)], fill=(170, 190, 210, 90))
        d.polygon([(x + w * 0.22, h), (x + w * 0.22 + h * 0.7, 0), (x + w * 0.26 + h * 0.7, 0), (x + w * 0.26, h)], fill=(170, 190, 210, 60))
        hl = hl.filter(ImageFilter.GaussianBlur(max(1, w / 40)))
        im = Image.alpha_composite(im, hl)
    if frame:
        ImageDraw.Draw(im).rectangle([0, 0, w - 1, h - 1], outline=frame + (255,), width=1)
    return im


def side_panel(colour, length, height, top_y, arch=None, handle=None, strip=True, sill=True):
    """A painted side panel drawn for the car's left (east) face: u runs from the front (u 0) to the rear, v from
    the top down. Sizes in car units (8 px each). arch: (distance from the front edge, wheel centre y) cuts a
    see-through wheel arch; handle: distance from the front edge of a door handle."""
    c = paint(colour)
    W, H = int(length * 8), int(height * 8)
    im = vgrad(shade(c, 1.15), shade(c, 0.78), H, W)
    d = ImageDraw.Draw(im)
    d.line([(0, 1), (W, 1)], fill=shade(c, 1.35) + (255,), width=1)  # shoulder highlight
    if sill:
        d.rectangle([0, H - 4, W, H], fill=shade(c, 0.5) + (255,))
    if strip:
        y = int(H * 0.55)
        d.line([(0, y), (W, y)], fill=(185, 190, 196, 255), width=1)  # chrome strip
    if handle is not None:
        x = int(handle * 8)
        d.rounded_rectangle([x - 6, 6, x + 6, 10], 2, fill=(205, 210, 215, 255), outline=shade(c, 0.5) + (255,))
    if arch:
        ax, ay = arch[0] * 8, (top_y - arch[1]) * 8
        r = (WHEEL_ARCH) * 8
        d.ellipse([ax - r - 2, ay - r - 2, ax + r + 2, ay + r + 2], fill=shade(c, 0.45) + (255,))  # arch lip
        mask = Image.new("L", (W, H), 0)
        ImageDraw.Draw(mask).ellipse([ax - r, ay - r, ax + r, ay + r], fill=255)
        im.paste((0, 0, 0, 0), (0, 0, W, H), mask)
    return im


WHEEL_ARCH = 4.0


def door_panel(colour, length):
    im = side_panel(colour, length, 6, 9.5, handle=length - 2.2)
    d = ImageDraw.Draw(im)
    W, H = im.size
    d.line([(0, 0), (0, H)], fill=(20, 20, 22, 255))  # shut lines at both edges
    d.line([(W - 1, 0), (W - 1, H)], fill=(20, 20, 22, 255))
    return im


def body_front(colour):
    c = paint(colour)
    W, H = 64, 32
    im = vgrad(shade(c, 1.1), shade(c, 0.8), H, W)
    d = ImageDraw.Draw(im)
    d.rounded_rectangle([18, 9, 46, 20], 3, fill=(22, 24, 27, 255))  # grille
    for y in range(11, 19, 2):
        d.line([(20, y), (44, y)], fill=(70, 74, 80, 255))
    d.ellipse([29, 12, 35, 17], fill=(205, 210, 215, 255))  # made-up badge
    d.rectangle([24, 22, 40, 27], fill=(235, 235, 230, 255), outline=(40, 40, 40, 255))  # plate
    d.rectangle([4, 28, W - 5, H], fill=(28, 28, 30, 255))  # lower intake
    d.rectangle([6, 23, 11, 26], fill=(225, 225, 210, 255))  # fog lights
    d.rectangle([W - 12, 23, W - 7, 26], fill=(225, 225, 210, 255))
    return im


def body_rear(colour):
    c = paint(colour)
    W, H = 64, 32
    im = vgrad(shade(c, 1.1), shade(c, 0.8), H, W)
    d = ImageDraw.Draw(im)
    d.line([(8, 4), (56, 4)], fill=shade(c, 0.55) + (255,))  # boot lid line
    d.rectangle([24, 13, 40, 18], fill=(235, 235, 230, 255), outline=(40, 40, 40, 255))  # plate
    d.ellipse([30, 8, 34, 11], fill=(205, 210, 215, 255))
    d.rectangle([6, 27, W - 7, H], fill=(28, 28, 30, 255))
    d.rectangle([8, 22, 12, 24], fill=(200, 30, 30, 255))  # reflectors
    d.rectangle([W - 13, 22, W - 9, 24], fill=(200, 30, 30, 255))
    return im


for _c in PAINTS:
    tex(f"car_paint_{_c}")(lambda c=_c: noise(vgrad(shade(paint(c), 1.12), shade(paint(c), 0.9)), 3, 7))
    tex(f"car_front_{_c}", fit=True)(lambda c=_c: body_front(c))
    tex(f"car_rear_{_c}", fit=True)(lambda c=_c: body_rear(c))
    tex(f"car_fender_{_c}", fit=True)(lambda c=_c: side_panel(c, 12, 7, 9.5, arch=(31 - 22.5, 3.6)))
    tex(f"car_quarter_{_c}", fit=True)(lambda c=_c: side_panel(c, 13, 7, 9.5, arch=(-2 + 5.5, 3.6)))
    tex(f"car_doorf_{_c}", fit=True)(lambda c=_c: door_panel(c, 12))
    tex(f"car_doorr_{_c}", fit=True)(lambda c=_c: door_panel(c, 9))


def van_panel(colour, length, height, band, text):
    """A police van's side: paint, a band of blue and yellow blocks along it, and POLICE across the middle."""
    c = paint(colour)
    W, H = int(length * 8), int(height * 8)
    im = vgrad(shade(c, 1.1), shade(c, 0.85), H, W)
    d = ImageDraw.Draw(im)
    if band:
        y0, y1 = int(H * 0.32), int(H * 0.68)
        step = 12
        for i, x in enumerate(range(0, W, step)):
            for row, (ya, yb) in enumerate(((y0, (y0 + y1) // 2), ((y0 + y1) // 2, y1))):
                col = (28, 60, 160) if (i + row) % 2 == 0 else (240, 205, 30)
                d.rectangle([x, ya, x + step - 1, yb - 1], fill=col + (255,))
    if text:
        fill = (255, 255, 255, 255) if colour == "black" else (20, 40, 120, 255)
        if band:
            d.rectangle([W // 2 - 64, int(H * 0.3), W // 2 + 64, int(H * 0.7)], fill=shade(c, 1.0) + (255,))
        size = int(H * 0.32)
        while size > 8 and d.textlength(text, font=font(size)) > W * 0.86:
            size -= 1
        ctext(d, (W // 2, H // 2 + 2), text, size, fill)
    d.line([(0, 0), (W, 0)], fill=shade(c, 1.3) + (255,))
    return im


def van_back(colour):
    """The van's back doors: two doors, small windows up top, the lower half a plain panel."""
    c = paint(colour)
    W, H = 128, 128
    im = vgrad(shade(c, 1.08), shade(c, 0.82), H, W)
    d = ImageDraw.Draw(im)
    d.line([(W // 2, 0), (W // 2, H)], fill=(20, 20, 22, 255), width=2)
    for x0 in (14, W // 2 + 10):
        d.rectangle([x0, 70, x0 + 40, 100], fill=(30, 38, 48, 255), outline=(15, 15, 17, 255))
        d.rectangle([x0 + 2, 74, x0 + 38, 78], fill=(220, 220, 220, 255))  # bars on the windows
        d.rectangle([x0 + 2, 86, x0 + 38, 90], fill=(220, 220, 220, 255))
    d.rectangle([W // 2 - 12, 32, W // 2 - 4, 36], fill=(205, 210, 215, 255))  # handles
    d.rectangle([W // 2 + 4, 32, W // 2 + 12, 36], fill=(205, 210, 215, 255))
    fill = (255, 255, 255, 255) if colour == "black" else (20, 40, 120, 255)
    ctext(d, (W // 2, 112), "POLICE", 13, fill)
    return im


for _c in ("white", "black"):
    tex(f"van_lower_{_c}", fit=True)(lambda c=_c: van_panel(c, 14, 8.8, False, "POLICE" if c == "white" else "ARMED POLICE"))
    tex(f"van_upper_{_c}", fit=True)(lambda c=_c: van_panel(c, 23, 8.7, c == "white", "POLICE" if c == "white" else ""))
    tex(f"van_back_{_c}", fit=True)(lambda c=_c: van_back(c))


@tex("van_cage", fit=True)
def _van_cage():
    im = Image.new("RGBA", (32, 32), (0, 0, 0, 0))
    d = ImageDraw.Draw(im)
    for x in range(0, 32, 4):
        d.line([(x, 0), (x, 31)], fill=(150, 155, 160, 255))
    for y in range(0, 32, 8):
        d.line([(0, y), (31, y)], fill=(150, 155, 160, 255))
    return im


tex("light_red")(lambda: solid((255, 40, 40)))
tex("light_blue")(lambda: solid((40, 90, 255)))


def see_through(im, alpha):
    """Glass you can see through: keeps the tint, sets the alpha (frames drawn afterwards stay solid)."""
    px = im.load()
    for y in range(im.height):
        for x in range(im.width):
            r, g, b, a = px[x, y]
            px[x, y] = (r, g, b, min(a, alpha))
    return im


@tex("car_windscreen", fit=True)
def _windscreen():
    im = see_through(glass_panel(64, 32), 120)
    ImageDraw.Draw(im).rectangle([0, 0, 63, 31], outline=(15, 15, 17, 255), width=2)
    return im


@tex("car_side_glass", fit=True)
def _side_glass():
    im = see_through(glass_panel(64, 48), 130)
    ImageDraw.Draw(im).rectangle([0, 0, 63, 47], outline=(15, 15, 17, 255), width=2)
    return im


@tex("car_glass_in", fit=True)
def _glass_in():
    return see_through(vgrad((120, 140, 155), (70, 85, 95), 32), 60)


@tex("car_trim")
def _trim():
    return solid((24, 25, 28), n=4, seed=3)


@tex("car_chrome")
def _chrome():
    return vgrad((235, 238, 242), (120, 125, 132))


@tex("car_headlight", fit=True)
def _headlight():
    im = solid((240, 245, 250))
    d = ImageDraw.Draw(im)
    d.rectangle([0, 0, 15, 15], outline=(160, 170, 180, 255))
    d.ellipse([3, 4, 8, 11], fill=(255, 255, 230, 255))
    return im


@tex("car_taillight", fit=True)
def _taillight():
    im = vgrad((235, 40, 40), (150, 10, 15))
    d = ImageDraw.Draw(im)
    d.rectangle([11, 0, 15, 15], fill=(240, 150, 40, 255))  # indicator
    return im


@tex("car_tyre")
def _tyre():
    im = solid((26, 26, 28))
    d = ImageDraw.Draw(im)
    for x in range(0, 16, 3):
        d.line([(x, 0), (x, 15)], fill=(40, 40, 43, 255))
    return im


tex("car_tyre_side")(lambda: solid((24, 24, 26)))


@tex("car_wheel", fit=True)
def _wheel():
    """Wheel face: tyre ring, five-spoke alloy, centre cap; transparent outside the circle."""
    S = 64
    im = Image.new("RGBA", (S, S), (0, 0, 0, 0))
    d = ImageDraw.Draw(im)
    d.ellipse([0, 0, S - 1, S - 1], fill=(24, 24, 26, 255))
    d.ellipse([12, 12, S - 13, S - 13], fill=(70, 74, 80, 255))
    for i in range(5):
        a = math.radians(90 + i * 72)
        for w in range(-3, 4):
            b = a + w * 0.04
            d.line([(S / 2, S / 2), (S / 2 + math.cos(b) * 19, S / 2 - math.sin(b) * 19)], fill=(200, 205, 212, 255), width=2)
    d.ellipse([12, 12, S - 13, S - 13], outline=(185, 190, 196, 255), width=2)
    d.ellipse([S / 2 - 5, S / 2 - 5, S / 2 + 5, S / 2 + 5], fill=(150, 155, 160, 255))
    return im


@tex("car_interior")
def _interior():
    return solid((40, 38, 36), n=5, seed=9)


tex("car_carpet")(lambda: solid((34, 33, 32), n=7, seed=10))
tex("car_headliner")(lambda: solid((168, 164, 156), n=4, seed=11))
tex("car_dash")(lambda: solid((30, 30, 32), n=3, seed=12))


@tex("car_dash_top")
def _dash_top():
    im = solid((26, 26, 28), n=3, seed=13)
    d = ImageDraw.Draw(im)
    for x in (2, 13):  # air vents
        d.rectangle([x, 12, x + 1, 15], fill=(12, 12, 13, 255))
    return im


@tex("car_dials", fit=True)
def _dials():
    """The instrument panel: speedometer and rev counter, lit."""
    im = Image.new("RGBA", (64, 16), (14, 14, 16, 255))
    d = ImageDraw.Draw(im)
    for cx, col in ((18, (235, 240, 245)), (46, (235, 240, 245))):
        d.ellipse([cx - 11, 0, cx + 11, 22], outline=(120, 170, 230, 255), width=1)
        for i in range(7):
            a = math.radians(210 - i * 40)
            d.line([(cx + math.cos(a) * 8, 11 - math.sin(a) * 8), (cx + math.cos(a) * 10, 11 - math.sin(a) * 10)], fill=col + (255,))
        d.line([(cx, 11), (cx + 6, 5)], fill=(240, 90, 40, 255), width=1)
    return im


@tex("car_radio", fit=True)
def _radio():
    im = solid((22, 22, 24))
    d = ImageDraw.Draw(im)
    d.rectangle([2, 3, 13, 7], fill=(40, 140, 190, 255))
    for x in (3, 7, 11):
        d.ellipse([x - 1, 10, x + 1, 12], fill=(140, 145, 150, 255))
    return im


@tex("car_seat")
def _seat():
    im = solid((52, 50, 48), n=6, seed=14)
    return im


@tex("car_seat_top")
def _seat_top():
    im = solid((58, 56, 54), n=6, seed=15)
    d = ImageDraw.Draw(im)
    for x in (5, 10):  # stitched panels
        d.line([(x, 0), (x, 15)], fill=(40, 38, 36, 255))
    return im


@tex("car_door_inner")
def _door_inner():
    im = solid((44, 42, 40), n=4, seed=16)
    ImageDraw.Draw(im).line([(0, 5), (15, 5)], fill=(90, 90, 92, 255))
    return im


@tex("car_hub", fit=True)
def _hub():
    im = solid((24, 24, 26))
    ImageDraw.Draw(im).ellipse([5, 5, 10, 10], fill=(150, 155, 160, 255))
    return im


# ------------------------------------------------------------------------------------------------ materials

def wood(base, size=32, seed=2, planks=False):
    r = random.Random(seed)
    c = rgb(base)
    im = Image.new("RGBA", (size, size), c + (255,))
    d = ImageDraw.Draw(im)
    for y in range(size):
        f = 1 + 0.08 * math.sin(y * 0.9 + r.random()) + r.uniform(-0.03, 0.03)
        d.line([(0, y), (size, y)], fill=shade(c, f) + (255,))
    for _ in range(size // 3):
        y = r.randrange(size)
        x = r.randrange(size)
        d.line([(x, y), (x + r.randint(4, 12), y)], fill=shade(c, 0.82) + (255,))
    if planks:
        for y in range(0, size, size // 4):
            d.line([(0, y), (size, y)], fill=shade(c, 0.7) + (255,))
    return im


tex("wood_oak")(lambda: wood("#b8894f", seed=2))
tex("wood_walnut")(lambda: wood("#5c3d26", seed=3))
tex("wood_white")(lambda: noise(solid((236, 233, 226)), 3, 4))
tex("wood_grey")(lambda: wood("#8e8b86", seed=5))


@tex("fabric_grey")
def _fabric_grey():
    im = solid((112, 116, 122), 32)
    px = im.load()
    for y in range(32):
        for x in range(32):
            if (x + y) % 2 == 0:
                px[x, y] = shade(px[x, y][:3], 0.94) + (255,)
    return noise(im, 4, 11)


@tex("fabric_teal")
def _fabric_teal():
    return noise(solid((46, 106, 112), 32), 6, 12)


@tex("fabric_cream")
def _fabric_cream():
    return noise(solid((225, 216, 196), 32), 4, 13)


@tex("leather_brown")
def _leather():
    return noise(vgrad((128, 80, 50), (96, 58, 36), 32), 5, 14)


@tex("cushion_grey", fit=True)
def _cushion():
    im = vgrad((130, 134, 140), (100, 104, 110), 32)
    d = ImageDraw.Draw(im)
    d.rounded_rectangle([1, 1, 30, 30], 6, outline=(90, 94, 100, 255))
    return noise(im, 3, 15)


tex("metal_steel")(lambda: noise(vgrad((205, 208, 212), (160, 164, 170)), 4, 16))
tex("metal_black")(lambda: noise(solid((34, 35, 38)), 3, 17))
tex("plastic_white")(lambda: noise(solid((240, 240, 238)), 2, 18))
tex("plastic_black")(lambda: noise(solid((20, 20, 22)), 2, 19))
tex("ceramic_white")(lambda: noise(vgrad((250, 250, 250), (220, 222, 225)), 2, 20))
tex("stone_counter")(lambda: noise(solid((54, 56, 60), 32), 9, 21))
tex("marble_white")(lambda: noise(solid((236, 236, 232), 32), 6, 22))
tex("soil")(lambda: noise(solid((70, 50, 34)), 14, 23))
tex("terracotta_pot")(lambda: noise(vgrad((190, 100, 64), (150, 76, 48)), 6, 24))
tex("concrete_grey")(lambda: noise(solid((150, 150, 148), 32), 8, 25))
tex("paint_green")(lambda: noise(solid((38, 92, 62)), 4, 26))
tex("paint_red")(lambda: noise(vgrad((210, 36, 36), (170, 24, 26)), 4, 27))
tex("paint_yellow")(lambda: noise(solid((230, 186, 30)), 4, 28))
tex("paint_black")(lambda: noise(solid((30, 32, 34)), 3, 29))
tex("paint_blue")(lambda: noise(solid((36, 80, 150)), 4, 30))


@tex("leaves")
def _leaves():
    r = random.Random(31)
    im = Image.new("RGBA", (32, 32), (0, 0, 0, 0))
    d = ImageDraw.Draw(im)
    for _ in range(140):
        x, y = r.randrange(32), r.randrange(32)
        g = r.randint(80, 150)
        d.ellipse([x - 2, y - 1, x + 2, y + 1], fill=(int(g * 0.35), g, int(g * 0.3), 255))
    return im


@tex("tv_screen", fit=True)
def _tv():
    """A made-up show: a sunset coast, so the room looks lived in."""
    W, H = 64, 36
    im = Image.new("RGBA", (64, 64), (8, 8, 10, 255))
    pic = vgrad((250, 150, 80), (90, 60, 140), H, W)
    d = ImageDraw.Draw(pic)
    d.ellipse([36, 14, 50, 28], fill=(255, 220, 120, 255))
    d.rectangle([0, 26, W, H], fill=(30, 70, 120, 255))
    d.polygon([(0, 26), (18, 16), (30, 26)], fill=(40, 40, 60, 255))
    im.paste(pic.resize((60, 60)), (2, 2))
    return im


@tex("tv_back")
def _tv_back():
    return noise(solid((24, 24, 27)), 3, 32)


@tex("laptop_screen", fit=True)
def _laptop():
    im = vgrad((40, 90, 160), (20, 50, 100), 32)
    d = ImageDraw.Draw(im)
    for y in (6, 10, 14, 18):
        d.line([(5, y), (5 + (y * 7) % 20, y)], fill=(220, 230, 240, 255))
    d.rectangle([0, 0, 31, 31], outline=(18, 18, 20, 255), width=2)
    return im


@tex("fridge_door", fit=True)
def _fridge():
    im = vgrad((245, 246, 247), (215, 218, 222), 64)
    d = ImageDraw.Draw(im)
    d.line([(0, 22), (63, 22)], fill=(160, 165, 170, 255), width=1)
    d.rectangle([52, 8, 54, 18], fill=(170, 175, 182, 255))
    d.rectangle([52, 28, 54, 46], fill=(170, 175, 182, 255))
    return im


@tex("oven_front", fit=True)
def _oven():
    im = solid((40, 42, 46), 32)
    d = ImageDraw.Draw(im)
    d.rectangle([3, 9, 28, 28], fill=(18, 18, 20, 255), outline=(120, 124, 130, 255))
    d.rectangle([6, 12, 25, 25], fill=(48, 30, 20, 255))  # window, warm inside
    d.line([(6, 6), (25, 6)], fill=(190, 195, 200, 255), width=1)  # handle
    for x in (5, 11, 17, 23):
        d.ellipse([x, 1, x + 3, 4], fill=(170, 175, 180, 255))
    return im


@tex("hob", fit=True)
def _hob():
    im = solid((16, 16, 18), 32)
    d = ImageDraw.Draw(im)
    for cx, cy, r in ((9, 9, 6), (23, 9, 5), (9, 23, 5), (23, 23, 6)):
        d.ellipse([cx - r, cy - r, cx + r, cy + r], outline=(80, 80, 86, 255), width=1)
    return im


@tex("sink_top", fit=True)
def _sink():
    im = noise(solid((54, 56, 60), 32), 9, 21)
    d = ImageDraw.Draw(im)
    d.rounded_rectangle([4, 6, 27, 27], 3, fill=(185, 190, 196, 255), outline=(130, 135, 140, 255))
    d.ellipse([14, 15, 17, 18], fill=(90, 92, 96, 255))
    return im


@tex("cabinet_front", fit=True)
def _cabinet():
    im = noise(solid((236, 233, 226), 32), 3, 4)
    d = ImageDraw.Draw(im)
    d.line([(16, 0), (16, 31)], fill=(190, 186, 178, 255))
    d.rectangle([0, 0, 31, 31], outline=(200, 196, 188, 255))
    d.rectangle([12, 4, 13, 10], fill=(60, 62, 66, 255))
    d.rectangle([19, 4, 20, 10], fill=(60, 62, 66, 255))
    return im


@tex("drawer_front", fit=True)
def _drawer():
    im = wood("#5c3d26", seed=3)
    d = ImageDraw.Draw(im)
    d.line([(0, 16), (31, 16)], fill=(40, 26, 16, 255))
    d.rectangle([13, 7, 18, 8], fill=(200, 190, 160, 255))
    d.rectangle([13, 23, 18, 24], fill=(200, 190, 160, 255))
    return im


@tex("wardrobe_front", fit=True)
def _wardrobe():
    im = noise(solid((236, 233, 226), 64), 3, 4)
    d = ImageDraw.Draw(im)
    d.line([(32, 0), (32, 63)], fill=(180, 176, 168, 255), width=1)
    d.rectangle([28, 26, 29, 38], fill=(60, 62, 66, 255))
    d.rectangle([35, 26, 36, 38], fill=(60, 62, 66, 255))
    return im


@tex("microwave_front", fit=True)
def _microwave():
    im = solid((30, 31, 34), 32)
    d = ImageDraw.Draw(im)
    d.rectangle([2, 4, 22, 27], fill=(14, 14, 16, 255), outline=(110, 114, 120, 255))
    d.rectangle([25, 6, 29, 10], fill=(60, 200, 120, 255))  # clock
    for y in (14, 18, 22):
        d.rectangle([25, y, 29, y + 2], fill=(90, 92, 98, 255))
    return im


@tex("washer_front", fit=True)
def _washer():
    im = vgrad((245, 246, 247), (220, 222, 226), 32)
    d = ImageDraw.Draw(im)
    d.ellipse([7, 10, 25, 28], fill=(90, 110, 130, 255), outline=(170, 175, 180, 255), width=2)
    d.rectangle([3, 2, 28, 6], fill=(210, 212, 216, 255))
    d.ellipse([22, 3, 26, 6], fill=(120, 124, 130, 255))
    return im


@tex("books", fit=True)
def _books():
    r = random.Random(33)
    im = Image.new("RGBA", (32, 32), (60, 40, 26, 255))
    d = ImageDraw.Draw(im)
    for row in (0, 16):
        x = 1
        while x < 31:
            w = r.randint(2, 4)
            h = r.randint(10, 14)
            col = r.choice([(150, 40, 40), (40, 70, 130), (220, 200, 160), (50, 110, 70), (200, 140, 50), (90, 60, 120)])
            d.rectangle([x, row + 15 - h, x + w - 1, row + 14], fill=col + (255,))
            x += w
    return im


@tex("painting_coast", fit=True)
def _painting():
    """Our own picture for the wall: palm trees on a beach at dusk."""
    im = vgrad((255, 170, 110), (120, 80, 170), 32)
    d = ImageDraw.Draw(im)
    d.rectangle([0, 22, 31, 31], fill=(60, 120, 170, 255))
    d.rectangle([0, 27, 31, 31], fill=(230, 200, 150, 255))
    d.line([(8, 27), (10, 12)], fill=(60, 40, 30, 255), width=1)
    for a in (-60, -20, 20, 60, 160, 200):
        d.line([(10, 12), (10 + 6 * math.cos(math.radians(a)), 12 + 4 * math.sin(math.radians(a)))], fill=(20, 60, 30, 255))
    d.rectangle([0, 0, 31, 31], outline=(30, 26, 22, 255), width=2)
    return im


@tex("rug", fit=True)
def _rug():
    im = solid((180, 70, 60), 64)
    d = ImageDraw.Draw(im)
    d.rectangle([4, 4, 59, 59], outline=(235, 220, 190, 255), width=2)
    d.rectangle([10, 10, 53, 53], outline=(40, 60, 90, 255), width=2)
    for i in range(16, 50, 8):
        d.line([(i, 16), (i, 48)], fill=(200, 110, 80, 255))
    return noise(im, 5, 34)


@tex("bed_sheet")
def _sheet():
    return noise(solid((235, 236, 238), 32), 3, 35)


@tex("duvet", fit=True)
def _duvet():
    im = solid((70, 96, 140), 32)
    d = ImageDraw.Draw(im)
    for y in range(4, 32, 6):
        d.line([(0, y), (31, y)], fill=(84, 112, 158, 255))
    return noise(im, 3, 36)


@tex("pillow", fit=True)
def _pillow():
    im = vgrad((250, 250, 248), (220, 220, 222), 16)
    ImageDraw.Draw(im).rounded_rectangle([0, 0, 15, 15], 3, outline=(200, 200, 205, 255))
    return im


@tex("lamp_shade")
def _shade():
    return noise(vgrad((250, 236, 200), (235, 210, 160)), 2, 37)


@tex("bulb")
def _bulb():
    return solid((255, 244, 210))


@tex("mug", fit=True)
def _mug():
    im = solid((220, 80, 60))
    return im


# ------------------------------------------------------------------------------------------------ street

@tex("lamp_glow")
def _lamp_glow():
    return vgrad((255, 250, 225), (255, 225, 160))


tex("traffic_red_on", fit=True)(lambda: lens((235, 45, 35)))
tex("traffic_red_off", fit=True)(lambda: lens((70, 22, 20)))
tex("traffic_amber_off", fit=True)(lambda: lens((75, 55, 20)))
tex("traffic_green_on", fit=True)(lambda: lens((60, 230, 110)))
tex("traffic_green_off", fit=True)(lambda: lens((25, 65, 38)))


def lens(c):
    im = solid((22, 22, 24))
    d = ImageDraw.Draw(im)
    d.ellipse([2, 2, 13, 13], fill=c + (255,), outline=(10, 10, 10, 255))
    return im


@tex("ped_signal", fit=True)
def _ped():
    im = solid((20, 20, 22))
    d = ImageDraw.Draw(im)
    d.rectangle([3, 3, 12, 12], fill=(255, 255, 255, 255))
    d.ellipse([6, 4, 9, 6], fill=(20, 20, 22, 255))
    d.line([(7, 7), (7, 10)], fill=(20, 20, 22, 255))
    return im


@tex("sign_stop", fit=True)
def _stop():
    S = 64
    im = Image.new("RGBA", (S, S), (0, 0, 0, 0))
    d = ImageDraw.Draw(im)
    pts = [(S / 2 + 31.5 * math.cos(math.radians(22.5 + 45 * i)), S / 2 + 31.5 * math.sin(math.radians(22.5 + 45 * i))) for i in range(8)]
    d.polygon(pts, fill=(255, 255, 255, 255))
    pts = [(S / 2 + 28.5 * math.cos(math.radians(22.5 + 45 * i)), S / 2 + 28.5 * math.sin(math.radians(22.5 + 45 * i))) for i in range(8)]
    d.polygon(pts, fill=(200, 25, 30, 255))
    ctext(d, (S / 2, S / 2 + 1), "STOP", 17, (255, 255, 255, 255))
    return im


@tex("sign_street", fit=True)
def _street_sign():
    im = Image.new("RGBA", (256, 64), (24, 100, 60, 255))
    d = ImageDraw.Draw(im)
    d.rectangle([3, 3, 252, 60], outline=(255, 255, 255, 255), width=3)
    ctext(d, (128, 34), "HARBOR AVE", 36, (255, 255, 255, 255))
    return im.resize((256, 256))


@tex("bus_ad", fit=True)
def _bus_ad():
    """Poster for a made-up drink brand, 'Wave Cola'."""
    W, H = 128, 192
    im = vgrad((40, 170, 220), (20, 70, 150), H, W)
    d = ImageDraw.Draw(im)
    d.ellipse([24, 30, 104, 110], fill=(255, 255, 255, 255))
    d.ellipse([32, 38, 96, 102], fill=(225, 45, 55, 255))
    d.arc([40, 50, 88, 90], 200, 340, fill=(255, 255, 255, 255), width=5)
    ctext(d, (64, 138), "WAVE", 30, (255, 255, 255, 255))
    ctext(d, (64, 166), "COLA", 30, (255, 220, 90, 255))
    return im.resize((128, 128))


@tex("billboard_ad", fit=True)
def _billboard():
    """Billboard for a made-up car brand, 'Vela Motors'."""
    W, H = 384, 192
    im = vgrad((255, 150, 90), (225, 60, 120), H, W)
    d = ImageDraw.Draw(im)
    d.ellipse([250, 20, 330, 100], fill=(255, 225, 140, 255))
    d.rectangle([0, 140, W, H], fill=(28, 28, 40, 255))
    d.polygon([(190, 120), (215, 92), (300, 88), (335, 110), (365, 116), (365, 132), (190, 132)], fill=(30, 80, 150, 255))
    d.polygon([(222, 96), (298, 93), (318, 108), (215, 110)], fill=(150, 190, 220, 255))
    for cx in (225, 330):
        d.ellipse([cx - 14, 118, cx + 14, 146], fill=(20, 20, 22, 255))
        d.ellipse([cx - 7, 125, cx + 7, 139], fill=(190, 195, 200, 255))
    d.text((18, 22), "VELA", font=font(64), fill=(255, 255, 255, 255))
    d.text((22, 92), "MOTORS", font=font(30), fill=(255, 255, 255, 255))
    ctext(d, (W / 2, 166), "DRIVE THE COAST", 28, (255, 220, 120, 255))
    return im.resize((256, 256))


@tex("glass_shelter")
def _shelter_glass():
    im = Image.new("RGBA", (16, 16), (170, 210, 230, 255))
    d = ImageDraw.Draw(im)
    d.line([(0, 15), (15, 0)], fill=(215, 235, 245, 255))
    return im


@tex("bin_body", fit=True)
def _bin():
    im = vgrad((50, 90, 60), (34, 64, 44), 32)
    d = ImageDraw.Draw(im)
    for x in range(3, 32, 5):
        d.line([(x, 2), (x, 29)], fill=(28, 52, 36, 255))
    return im


@tex("mailbox_front", fit=True)
def _mailbox():
    """Realm City Post: our own postal service."""
    im = vgrad((40, 80, 160), (28, 56, 120), 32)
    d = ImageDraw.Draw(im)
    d.rectangle([6, 6, 25, 9], fill=(20, 20, 24, 255))  # slot
    d.rectangle([5, 14, 26, 23], fill=(240, 200, 60, 255))
    ctext(d, (15.5, 19.5), "POST", 7, (28, 56, 120, 255))
    return im


@tex("cone", fit=True)
def _cone():
    im = solid((240, 110, 30))
    d = ImageDraw.Draw(im)
    d.rectangle([0, 6, 15, 9], fill=(240, 240, 240, 255))
    return im


@tex("monitor_screen", fit=True)
def _monitor():
    im = vgrad((30, 60, 110), (60, 30, 90), 64)
    d = ImageDraw.Draw(im)
    d.rectangle([6, 8, 36, 40], fill=(240, 242, 245, 255))
    for y in range(12, 38, 5):
        d.line([(9, y), (9 + (y * 11) % 24, y)], fill=(80, 90, 110, 255))
    d.rectangle([40, 8, 58, 24], fill=(250, 200, 90, 255))
    d.rectangle([40, 28, 58, 40], fill=(110, 200, 150, 255))
    d.rectangle([0, 56, 63, 63], fill=(20, 22, 28, 255))
    d.rectangle([0, 0, 63, 63], outline=(12, 12, 14, 255), width=2)
    return im


@tex("bath_water")
def _water():
    im = vgrad((150, 205, 230), (110, 175, 215))
    return noise(im, 4, 40)


@tex("mirror", fit=True)
def _mirror():
    im = vgrad((205, 220, 230), (150, 170, 185), 32)
    d = ImageDraw.Draw(im)
    d.line([(6, 31), (20, 0)], fill=(230, 240, 245, 255), width=3)
    d.rectangle([0, 0, 31, 31], outline=(170, 175, 180, 255), width=1)
    return im


@tex("towel_white")
def _towel():
    return noise(solid((242, 240, 236)), 4, 41)


@tex("towel_teal")
def _towel2():
    return noise(solid((60, 150, 150)), 5, 42)


@tex("fruit")
def _fruit():
    r = random.Random(43)
    im = Image.new("RGBA", (16, 16), (200, 160, 60, 255))
    d = ImageDraw.Draw(im)
    for _ in range(9):
        x, y = r.randrange(16), r.randrange(16)
        d.ellipse([x - 3, y - 3, x + 3, y + 3], fill=r.choice([(220, 60, 40), (250, 190, 40), (120, 180, 50), (240, 130, 30)]) + (255,))
    return im


@tex("coat_a")
def _coat_a():
    return noise(solid((150, 110, 70)), 5, 44)


@tex("coat_b")
def _coat_b():
    return noise(solid((40, 50, 70)), 5, 45)


@tex("curtain", fit=True)
def _curtain():
    im = Image.new("RGBA", (32, 64), (226, 214, 190, 255))
    d = ImageDraw.Draw(im)
    for x in range(0, 32, 4):
        d.line([(x, 0), (x, 63)], fill=(205, 192, 168, 255), width=1)
        d.line([(x + 2, 0), (x + 2, 63)], fill=(238, 228, 206, 255), width=1)
    return im
tex("gun_grip")(lambda: noise(solid((28, 28, 30)), 10, 31))
tex("gun_metal")(lambda: noise(vgrad((70, 72, 76), (44, 46, 50)), 4, 32))
tex("plastic_yellow")(lambda: noise(solid((236, 200, 24)), 3, 33))
