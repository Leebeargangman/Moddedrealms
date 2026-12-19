#!/usr/bin/env python3
"""Build the R0les HUD and audio from scratch. Needs Pillow, numpy, ffmpeg with libvorbis."""
import hashlib
import io
import json
from pathlib import Path
import subprocess
import zipfile

import numpy as np
from PIL import Image, ImageDraw, ImageFont

ROOT = Path(__file__).resolve().parent
HUD = "assets/minecraft/textures/gui/sprites/hud/heart/"
RATE = 24000

# Outline, empty well and rim stay behind the fill, including during damage flashes.
SHELL = (
    ".###.###.",
    "#sss#sss#",
    "#s-----s#",
    "#-------#",
    "#-------#",
    ".#-----#.",
    "..#---#..",
    "...#-#...",
    "....#....",
)
# Three poses. The lightning split jumps one scanline at a time.
FILL = (
    ".rr...pp.",
    ".hll.rlp.",
    ".whrkrrd.",
    ".hrkrrcd.",
    ".rrckkdp.",
    "..rckdp..",
    "...rdp...",
    "....d....",
    ".........",
)
GLITCH = {
    1: {2: ".whrkrrdp", 3: ".hhrkccp.", 4: ".rrrkkdp.", 5: ".rrckdp.."},
    2: {1: ".hhp.rrp.", 3: ".hrkkrcd.", 4: ".rckcrdp.", 5: "..rrkpp.."},
}
# Reading order for each palette: glint, highlight, light, red, core, shadow, purple, split.
PALETTES = {
    (False, False): "fff0d8 ff9391 ff555e ff1744 bc092f 790d38 a343ff 240b27",
    (False, True):  "ffffff fff6e9 ffd2cb ff939d ef456c b82562 e796ff 5e2055",
    (True, False):  "ffffec fff6ac ffe14b ffb31c ed7114 a4431c d660c9 4c1732",
    (True, True):   "ffffff fffff0 ffffd3 fff39b ffc250 e58a32 ffa5da 854061",
}


def sprite(rows, palette):
    image = Image.new("RGBA", (9, 9))
    for y, row in enumerate(rows):
        for x, key in enumerate(row):
            if key != ".":
                image.putpixel((x, y), (*bytes.fromhex(palette[key]), 255))
    return image


def hearts():
    images = {}
    for hardcore in (False, True):
        for flash in (False, True):
            suffix = "_blinking" if flash else ""
            shell = list(SHELL)
            if hardcore:
                shell[3] = "#-#---#-#"
            rim = "fff4eb 995879 462442" if flash else "10091c 674367 3a223f"
            name = "container" + ("_hardcore" if hardcore else "") + suffix
            images[name] = [sprite(shell, dict(zip("#s-", rim.split())))]
            for gold in (False, True):
                palette = dict(zip("whlrcdpk", PALETTES[gold, flash].split()))
                prefix = ("absorbing_" if gold else "") + ("hardcore_" if hardcore else "")
                frames = []
                for pose in range(3):
                    rows = list(FILL)
                    for y, row in GLITCH.get(pose, {}).items():
                        rows[y] = row
                    if hardcore:
                        rows[3] = ".kkhrhkk."
                        rows[4] = ".rkkckkp."
                    frames.append(sprite(rows, palette))
                images[prefix + "full" + suffix] = frames
                halves = []
                for frame in frames:
                    half = frame.copy()
                    half.paste((0, 0, 0, 0), (5, 0, 9, 9))
                    halves.append(half)
                images[prefix + "half" + suffix] = halves
    return images


def preview(images):
    """Show the actual layered sprites, including a HUD row with eight-pixel spacing."""
    sheet = Image.new("RGBA", (840, 530), "#17111f")
    draw = ImageDraw.Draw(sheet)
    font = ImageFont.truetype("DejaVuSansMono.ttf", 17)
    bold = ImageFont.truetype("DejaVuSansMono-Bold.ttf", 26)
    draw.text((40, 26), "R0LES  /  UNSTABLE", font=bold, fill="#fff0df")
    draw.text((620, 35), "HUD   +   9 x 9", font=font, fill="#cc99fa")

    def layer(name, pos, scale, pose=0):
        image = images[name][pose]
        sheet.alpha_composite(image.resize((9 * scale, 9 * scale), Image.Resampling.NEAREST), pos)

    for i in reversed(range(10)):
        pos = (96 + i * 64, 86)
        layer("container", pos, 8)
        if i < 7:
            layer("half" if i == 6 else "full", pos, 8)
    draw.line((40, 195, 800, 195), fill="#593b58", width=2)
    for col, title in enumerate(("NORMAL", "GLITCH 1", "GLITCH 2", "BLINK", "HARDCORE", "ABSORB")):
        x = 50 + 130 * col
        draw.text((x + 45, 230), title, font=font, fill="#efc3df", anchor="mm")
        blink = "_blinking" if col == 3 else ""
        prefix = {4: "hardcore_", 5: "absorbing_"}.get(col, "")
        for row, fill in enumerate(("full", "half")):
            pos = (x, 262 + row * 123)
            layer(("container_hardcore" if col == 4 else "container") + blink, pos, 10)
            layer(prefix + fill + blink, pos, 10, col if col < 3 else 0)
    sheet.save(ROOT / "preview.png")


def heartbeat():
    t = np.arange(int(0.52 * RATE)) / RATE
    out = np.zeros_like(t)
    for start, hz, strength in [(0, 58, 1), (0.215, 72, 0.72)]:
        u = np.maximum(t - start, 0)
        phase = 2 * np.pi * (hz * u + 1.6 * (1 - np.exp(-38 * u)))
        body = np.sin(phase) + 0.28 * np.sin(2.04 * phase)
        envelope = (1 - np.exp(-300 * u)) * np.exp(-20 * u)
        out += strength * envelope * np.tanh(1.85 * body)
    return out


def death():
    rng = np.random.default_rng(83)
    t = np.arange(RATE) / RATE
    # Bent sub-bass, four broken repeats and a final static burst.
    phase = 2 * np.pi * (42 * t + 24 * (1 - np.exp(-10 * t)))
    out = 0.8 * np.exp(-5 * t) * np.tanh(2 * np.sin(phase))
    noise = rng.standard_normal(len(t))
    for start, hz in [(0, 610), (0.16, 170), (0.26, 121), (0.34, 151), (0.42, 89)]:
        u = np.maximum(0, t - start)
        gate = np.minimum(1, u * 600) * np.exp(-32 * u)
        out += gate * (0.43 * np.sign(np.sin(2 * np.pi * hz * u)) + 0.3 * noise)
    u = np.maximum(0, t - 0.53)
    crushed = np.repeat(rng.standard_normal(len(t) // 6), 6)
    out += (0.42 * crushed + 0.21 * noise) * np.minimum(1, 90 * u) * np.exp(-9 * u)
    return np.tanh(out)


def ogg(signal):
    signal[-480:] *= np.linspace(1, 0, 480)
    pcm = (signal * (23000 / np.max(np.abs(signal)))).astype("<i2")
    return subprocess.run([
        "ffmpeg", "-loglevel", "error", "-f", "s16le", "-ar", str(RATE), "-ac", "1",
        "-i", "pipe:0", "-bitexact", "-c:a", "libvorbis", "-q:a", "5", "-f", "ogg", "pipe:1"
    ], input=pcm.tobytes(), stdout=subprocess.PIPE, check=True).stdout


def encode(data):
    return json.dumps(data, separators=(",", ":")).encode()


def build():
    files = {"pack.mcmeta": encode({"pack": {
        "description": "R0les | Unstable hearts and sounds",
        "min_format": [75, 0], "max_format": [75, 0],
    }})}
    images = hearts()
    preview(images)
    for name, frames in images.items():
        path = HUD + name + ".png"
        strip = Image.new("RGBA", (9, 9 * len(frames)))
        for i, frame in enumerate(frames):
            strip.paste(frame, (0, 9 * i))
        png = io.BytesIO()
        strip.save(png, format="PNG")
        files[path] = png.getvalue()
        if len(frames) > 1:
            files[path + ".mcmeta"] = encode({"animation": {
                "frames": [{"index": 0, "time": 20}, 1, 2]
            }})
    events = {}
    for name, sound in [("death", death), ("heartbeat", heartbeat)]:
        files[f"assets/roles/sounds/unstable/{name}.ogg"] = ogg(sound())
        events[f"unstable.{name}"] = {"sounds": [f"roles:unstable/{name}"]}
    files["assets/roles/sounds.json"] = encode(events)

    buf = io.BytesIO()
    with zipfile.ZipFile(buf, "w") as pack:
        for name in sorted(files):
            entry = zipfile.ZipInfo(name, (2026, 1, 1, 0, 0, 0))
            pack.writestr(entry, files[name], compress_type=zipfile.ZIP_DEFLATED)
    data = buf.getvalue()
    digest = hashlib.sha1(data).hexdigest()
    path = ROOT / "hosted" / f"roles-{digest[:10]}.zip"
    path.parent.mkdir(exist_ok=True)
    path.write_bytes(data)
    print(path.name, len(data), "bytes", digest)


if __name__ == "__main__":
    build()
