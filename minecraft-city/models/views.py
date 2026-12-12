import sys
from PIL import Image
from preview import scene, place, ground
def views(name, out, dist=40, fov=9, size=(420, 300), tgt_y=0.8):
    sc = scene(); place(sc, name, 0, 0, 0, 0)
    cams = [((dist, tgt_y, 0.001), "side +x"), ((0.001, tgt_y, dist), "front +z"), ((0.01, dist, 0.02), "top"), ((dist*0.6, dist*0.45, dist*0.65), "3/4")]
    im = Image.new("RGB", (size[0]*2, size[1]*2))
    for i, (eye, _) in enumerate(cams):
        im.paste(sc.render(eye, (0, tgt_y, 0), size, fov=fov), ((i % 2) * size[0], (i // 2) * size[1]))
    im.save(out)
if __name__ == "__main__":
    views(sys.argv[1], sys.argv[2], float(sys.argv[3]) if len(sys.argv) > 3 else 40)
