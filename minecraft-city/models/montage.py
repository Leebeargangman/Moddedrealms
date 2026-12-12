import sys, math
from PIL import Image, ImageDraw
from preview import scene, place, ground
from models import MODELS
names = sys.argv[2:]
cols = 4; W, H = 330, 260
im = Image.new("RGB", (cols * W, math.ceil(len(names) / cols) * H), (40, 40, 44))
for i, n in enumerate(names):
    m = MODELS[n]; sc = scene()
    ground(sc, -3, -3, 6, "minecraft:block/oak_planks")
    place(sc, n, 0, 0, 0, 0)
    s = m.scale; ext = max(1.2, 1.0 * s * 1.3)
    if n in ("sofa", "double_bed", "wardrobe", "rug", "tv_stand", "bench"): ext = 2.2
    if n in ("bus_shelter",): ext = 3.5
    if n in ("street_lamp", "traffic_light", "sign_post"): ext = 4.5
    if n in ("billboard",): ext = 6
    ty = {"street_lamp": 2.8, "traffic_light": 2.5, "sign_post": 2.0, "billboard": 2.8, "bus_shelter": 1.2, "wardrobe": 1, "fridge": 1, "bookshelf": 1}.get(n, 0.45 * min(ext, 1.6))
    img = sc.render((ext * 1.5, ty + ext * 0.9, ext * 1.8), (0, ty, 0), (W, H), fov=45)
    ImageDraw.Draw(img).text((6, 6), n, fill=(255, 255, 255))
    im.paste(img, ((i % cols) * W, (i // cols) * H))
im.save(sys.argv[1])
