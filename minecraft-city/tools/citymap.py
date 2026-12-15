#!/usr/bin/env python3
"""Top-down picture of the city for road-editor.html.

    python3 citymap.py <world folder> <x0> <z0> <x1> <z1> [--png file.png]

Reads the world's region files (copy them from the server first; nothing is written to the world) and writes
the picture (1 pixel = 1 block, north up) into road-editor.html itself, so the editor is one file that shows the
city when opened. --png also saves it as a separate picture.
"""
import argparse, base64, io, json, os, re, sys

import numpy as np
from PIL import Image

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from roadscan import Surface, colour  # noqa: E402


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument('world')
    ap.add_argument('box', nargs=4, type=int)
    ap.add_argument('--editor', default=os.path.join(os.path.dirname(os.path.abspath(__file__)), 'road-editor.html'))
    ap.add_argument('--png')
    a = ap.parse_args()
    x0, z0, x1, z1 = min(a.box[0], a.box[2]), min(a.box[1], a.box[3]), max(a.box[0], a.box[2]), max(a.box[1], a.box[3])
    s = Surface(a.world, x0, z0, x1, z1)
    rgb = np.array([colour(n) for n in s.names], dtype=np.float32)[s.block]
    # shade by height so buildings stand out: brighter when higher than the block to the north-west
    top = np.nan_to_num(s.top, nan=np.nanmin(s.top) if np.isfinite(s.top).any() else 0)
    d = top - np.roll(np.roll(top, 1, 0), 1, 1)
    rgb *= np.clip(1 + 0.08 * d, 0.6, 1.4)[..., None]
    rgb[~np.isfinite(s.top)] = (20, 22, 26)  # not generated
    img = Image.fromarray(np.clip(rgb, 0, 255).astype(np.uint8), 'RGB')
    if a.png: img.save(a.png)
    buf = io.BytesIO()
    img.quantize(128).save(buf, 'PNG', optimize=True)
    src = 'data:image/png;base64,' + base64.b64encode(buf.getvalue()).decode()
    page = open(a.editor, encoding='utf-8').read()
    js = 'window.CITY_MAP = ' + json.dumps({'x': x0, 'z': z0, 'scale': 1, 'src': src}) + ';'
    page, n = re.subn(r'(<script id="citymap">).*?(</script>)', lambda m: m.group(1) + js + m.group(2), page, count=1, flags=re.S)
    if not n: sys.exit('No <script id="citymap"> in ' + a.editor)
    open(a.editor, 'w', encoding='utf-8').write(page)
    print(f'city map {x1 - x0 + 1}x{z1 - z0 + 1}, {s.chunks} chunks, top-left x {x0} z {z0}')


if __name__ == '__main__':
    main()
