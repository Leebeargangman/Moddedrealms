"""Realm City model toolkit: models are written in code as cuboids, textures are drawn in code (textures.py), and
the same data becomes the resource pack (build_pack.py) and preview pictures (render()).

Units are 1/16 block at scale 1. (8, 0, 8) is the bottom centre of a model and +z is its front. One Minecraft item
model must stay inside -16..32 on every axis, so a big model (a car) is drawn at a larger display scale.

Face texture mapping follows Minecraft's own: seen from outside, u runs left to right and v top to bottom.
"""
import math
import numpy as np
from PIL import Image

NS = "realmcity"
FACES = ("north", "south", "east", "west", "up", "down")


class Box:
    def __init__(self, frm, to, tex, uv=None, rot=None, emit=0, shade=True):
        self.frm, self.to = [float(v) for v in frm], [float(v) for v in to]
        for v in self.frm + self.to:
            if v < -16 or v > 32:
                raise ValueError(f"cuboid outside -16..32: {frm} {to}")
        # tex: one texture name for every face, or a dict face -> name (missing faces fall back to "*", or are left out)
        self.tex = tex if isinstance(tex, dict) else {"*": tex}
        self.uv = uv or {}  # face -> [u0, v0, u1, v1]; default: crop by face size, or stretch if bigger than 16
        self.rot = rot  # (axis, angle, origin)
        self.emit = emit
        self.shade = shade

    def face_tex(self, f):
        return self.tex.get(f, self.tex.get("*"))

    def size(self, f):
        dx, dy, dz = (self.to[i] - self.frm[i] for i in range(3))
        return {"north": (dx, dy), "south": (dx, dy), "east": (dz, dy), "west": (dz, dy), "up": (dx, dz), "down": (dx, dz)}[f]

    def face_uv(self, f, fit=False):
        if f in self.uv:
            return self.uv[f]
        w, h = self.size(f)
        if fit:
            return [0, 0, 16, 16]
        return [0, 0, min(16, round(w, 3)) if w <= 16 else 16, min(16, round(h, 3)) if h <= 16 else 16]


class Model:
    """A list of cuboids. Texture names are looked up in textures.TEX; 'fit' textures stretch over the whole face."""

    def __init__(self, name, scale=1.0, about=""):
        self.name, self.scale, self.about = name, scale, about
        self.boxes = []

    def box(self, frm, to, tex, **kw):
        b = Box(frm, to, tex, **kw)
        self.boxes.append(b)
        return b

    def textures(self):
        out = []
        for b in self.boxes:
            for f in FACES:
                t = b.face_tex(f)
                if t and t not in out:
                    out.append(t)
        return out

    def json(self, fit_names):
        names = self.textures()
        key = {t: str(i) for i, t in enumerate(names)}
        tex = {key[t]: (t if ":" in t else f"{NS}:block/{t}") for t in names}
        tex["particle"] = tex[key[names[0]]]
        els = []
        for b in self.boxes:
            faces = {}
            for f in FACES:
                t = b.face_tex(f)
                if t:
                    faces[f] = {"uv": b.face_uv(f, t in fit_names), "texture": "#" + key[t]}
            e = {"from": [round(v, 3) for v in b.frm], "to": [round(v, 3) for v in b.to], "faces": faces}
            if b.rot:
                axis, angle, origin = b.rot
                e["rotation"] = {"axis": axis, "angle": angle, "origin": [round(v, 3) for v in origin]}
            if b.emit:
                e["light_emission"] = b.emit
            if not b.shade:
                e["shade"] = False
            els.append(e)
        return {"textures": tex, "elements": els}


# ------------------------------------------------------------------------------------------------ preview renderer

def _rot(axis, angle):
    a = math.radians(angle)
    c, s = math.cos(a), math.sin(a)
    if axis == "x":
        return np.array([[1, 0, 0], [0, c, -s], [0, s, c]])
    if axis == "y":
        return np.array([[c, 0, s], [0, 1, 0], [-s, 0, c]])
    return np.array([[c, -s, 0], [s, c, 0], [0, 0, 1]])


def _corners(b, f):
    (x0, y0, z0), (x1, y1, z1) = b.frm, b.to
    return {  # top-left, top-right, bottom-right, bottom-left, seen from outside
        "south": [(x0, y1, z1), (x1, y1, z1), (x1, y0, z1), (x0, y0, z1)],
        "north": [(x1, y1, z0), (x0, y1, z0), (x0, y0, z0), (x1, y0, z0)],
        "east": [(x1, y1, z1), (x1, y1, z0), (x1, y0, z0), (x1, y0, z1)],
        "west": [(x0, y1, z0), (x0, y1, z1), (x0, y0, z1), (x0, y0, z0)],
        "up": [(x0, y1, z0), (x1, y1, z0), (x1, y1, z1), (x0, y1, z1)],
        "down": [(x0, y0, z1), (x1, y0, z1), (x1, y0, z0), (x0, y0, z0)],
    }[f]


class Scene:
    """Models placed in the world (block coordinates) plus plain textured cubes, for preview pictures."""

    def __init__(self, texture_lookup, fit_names):
        self.quads = []  # (4 world points, 4 uvs, texture image, shade)
        self.tex = texture_lookup
        self.fit = fit_names

    def add(self, model, pos, yaw=0.0, scale=None):
        s = model.scale if scale is None else scale
        R = _rot("y", -yaw)  # Minecraft yaw turns clockwise seen from above
        for b in model.boxes:
            Rb = _rot(b.rot[0], b.rot[1]) if b.rot else None
            for f in FACES:
                t = b.face_tex(f)
                if not t:
                    continue
                pts = np.array(_corners(b, f), dtype=float)
                if Rb is not None:
                    o = np.array(b.rot[2])
                    pts = (pts - o) @ Rb.T + o
                local = np.stack([(pts[:, 0] - 8) / 16 * s, pts[:, 1] / 16 * s, (pts[:, 2] - 8) / 16 * s], 1)
                world = local @ R.T + np.array(pos)
                u0, v0, u1, v1 = b.face_uv(f, t in self.fit)
                uvs = [(u0, v0), (u1, v0), (u1, v1), (u0, v1)]
                self.quads.append((world, uvs, self.tex(t), 1.0 if b.emit else None))

    def cube(self, x, y, z, tex, sx=1, sy=1, sz=1):
        """A plain block-sized cuboid (or a slab with sy=0.5) at block corner (x, y, z)."""
        class _B:
            pass
        b = _B()
        b.frm, b.to = (x, y, z), (x + sx, y + sy, z + sz)
        for f in FACES:
            pts = np.array(_corners(b, f), dtype=float)
            w = {"north": sx, "south": sx, "east": sz, "west": sz, "up": sx, "down": sx}[f]
            h = {"up": sz, "down": sz}.get(f, sy)
            self.quads.append((pts, [(0, 16 - 16 * h), (16 * w, 16 - 16 * h), (16 * w, 16), (0, 16)] if f not in ("up", "down")
                               else [(0, 0), (16 * w, 0), (16 * w, 16 * h), (0, 16 * h)], self.tex(tex), None))

    def render(self, eye, target, size=(960, 640), fov=50, sky=(150, 190, 230), night=False):
        W, H = size
        eye, target = np.array(eye, float), np.array(target, float)
        fwd = target - eye
        fwd /= np.linalg.norm(fwd)
        right = np.cross(fwd, [0, 1, 0])
        right /= np.linalg.norm(right)
        up = np.cross(right, fwd)
        foc = (H / 2) / math.tan(math.radians(fov) / 2)
        img = np.zeros((H, W, 3), np.float32)
        img[:] = sky
        zb = np.full((H, W), np.inf, np.float32)
        light_dir = np.array([0.3, 1.0, 0.5])
        light_dir /= np.linalg.norm(light_dir)
        later = []
        for world, uvs, tex, fixed in self.quads:
            rel = world - eye
            cz = rel @ fwd
            if np.any(cz < 0.05):
                continue
            n = np.cross(world[3] - world[0], world[1] - world[0])
            nn = np.linalg.norm(n)
            if nn == 0:
                continue
            n /= nn
            if n @ (eye - world[0]) <= 0:
                continue  # back face
            if fixed:
                shade = 1.0
            else:
                shade = min(1.0, n[0] ** 2 * 0.6 + n[1] ** 2 * ((3 + n[1]) / 4) + n[2] ** 2 * 0.8)
                if night:
                    shade *= 0.35
            sx = W / 2 + foc * (rel @ right) / cz
            sy = H / 2 - foc * (rel @ up) / cz
            tw, th = tex.shape[1], tex.shape[0]
            for tri in ((0, 1, 2), (0, 2, 3)):
                _raster(img, zb, sx[list(tri)], sy[list(tri)], cz[list(tri)], [uvs[i] for i in tri], tex, tw, th, shade)
            if tex.dtype == np.float32 and _translucent(tex):
                later.append((float(cz.mean()), sx, sy, cz, uvs, tex, tw, th, shade))
        for _, sx, sy, cz, uvs, tex, tw, th, shade in sorted(later, key=lambda q: -q[0]):
            for tri in ((0, 1, 2), (0, 2, 3)):
                _raster(img, zb, sx[list(tri)], sy[list(tri)], cz[list(tri)], [uvs[i] for i in tri], tex, tw, th, shade, True)
        return Image.fromarray(np.clip(img, 0, 255).astype(np.uint8))


def _raster(img, zb, xs, ys, zs, uvs, tex, tw, th, shade, blend=False):
    H, W = zb.shape
    x0, x1 = max(int(math.floor(xs.min())), 0), min(int(math.ceil(xs.max())), W - 1)
    y0, y1 = max(int(math.floor(ys.min())), 0), min(int(math.ceil(ys.max())), H - 1)
    if x0 > x1 or y0 > y1:
        return
    px, py = np.meshgrid(np.arange(x0, x1 + 1) + 0.5, np.arange(y0, y1 + 1) + 0.5)
    (ax, bx, cx), (ay, by, cy) = xs, ys
    d = (by - cy) * (ax - cx) + (cx - bx) * (ay - cy)
    if abs(d) < 1e-9:
        return
    w0 = ((by - cy) * (px - cx) + (cx - bx) * (py - cy)) / d
    w1 = ((cy - ay) * (px - cx) + (ax - cx) * (py - cy)) / d
    w2 = 1 - w0 - w1
    m = (w0 >= -1e-6) & (w1 >= -1e-6) & (w2 >= -1e-6)
    if not m.any():
        return
    iz = w0 / zs[0] + w1 / zs[1] + w2 / zs[2]  # perspective-correct
    z = 1 / iz
    u = (w0 * uvs[0][0] / zs[0] + w1 * uvs[1][0] / zs[1] + w2 * uvs[2][0] / zs[2]) * z
    v = (w0 * uvs[0][1] / zs[0] + w1 * uvs[1][1] / zs[1] + w2 * uvs[2][1] / zs[2]) * z
    tu = np.clip((u / 16 * tw).astype(int), 0, tw - 1)
    tv = np.clip((v / 16 * th).astype(int), 0, th - 1)
    col = tex[tv, tu]
    a = col[..., 3]
    sub = zb[y0:y1 + 1, x0:x1 + 1]
    if blend:  # see-through glass: mixes over what is behind it, doesn't hide what comes later
        m &= (a > 10) & (a <= 235) & (z < sub)
        dst = img[y0:y1 + 1, x0:x1 + 1]
        k = (a[m] / 255.0)[:, None]
        dst[m] = dst[m] * (1 - k) + col[..., :3][m] * shade * k
        return
    m &= a > (235 if tex.dtype == np.float32 and _translucent(tex) else 127)
    m &= z < sub
    sub[m] = z[m]
    img[y0:y1 + 1, x0:x1 + 1][m] = col[..., :3][m] * shade


_TRANSLUCENT = {}


def _translucent(tex):
    k = id(tex)
    if k not in _TRANSLUCENT:
        a = tex[..., 3]
        _TRANSLUCENT[k] = bool(((a > 10) & (a <= 235)).mean() > 0.2)
    return _TRANSLUCENT[k]
