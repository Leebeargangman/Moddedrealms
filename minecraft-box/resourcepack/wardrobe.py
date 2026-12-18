"""Box hats, menu emblems and short cues. Geometry is in sixteenths, with y=8 at the helmet."""
import json
import math
import struct
import subprocess


def models():
    parts = []

    def block(texture, x, y, z, width, height, depth):
        parts.append(dict(m=texture, **{"from": [x-width/2, y, z-depth/2],
                                        "to": [x+width/2, y+height, z+depth/2]}))

    def layer(texture, y, side, height=1):
        block(texture, 8, y, 8, side, height, side)

    gold, ruby, cream = "gold_block", "red_concrete", "smooth_sandstone"
    ink, brass, blue = "black_concrete", "yellow_terracotta", "blue_concrete"
    white, steel = "white_concrete", "polished_andesite"

    layer(ink, 8, 14)
    layer("black_wool", 9, 10, 7)
    layer("crimson_planks", 9, 10.3, 2)
    layer(ink, 16, 10.75, 0.65)
    block(gold, 8, 9, 13.25, 2, 2, 0.5)
    block(ink, 8, 9.5, 13.6, 1, 1, 0.3)
    yield "hat_top", parts

    parts = []
    layer(brass, 8, 11)
    layer(gold, 9, 11.5, 1.5)
    layer("red_wool", 10.5, 9, 1.2)
    for sign in (-1, 1):
        for x in (3.25, 8, 12.75):
            block(gold, x, 10.5, 8 + sign*4.75, 2, 3 if x == 8 else 2, 2)
        block(gold, 8 + sign*4.75, 10.5, 8, 2, 3, 2)
        block("diamond_block", 8 + sign*5.7, 10, 8, 0.5, 2, 2)
        block("redstone_block", 8, 9.5, 8 + sign*5.7, 2, 2, 0.5)
        block(gold, 8, 13.5, 8 + sign*4.75, 1, 1, 1)
    yield "hat_crown", parts

    parts = []
    leather = "brown_terracotta"
    block(brass, 8, 8, 8, 15, 0.75, 14)
    for side in (-1, 1):
        block(brass, 8 + 7.6*side, 8.5, 8, 1.5, 1, 13)
        block(brass, 8 + 8.4*side, 9.25, 8, 1, 1, 11)
        block(brass, 8 + 2.5*side, 12, 8, 3.4, 1.5, 8)
    layer(brass, 8.75, 9, 3.25)
    layer(leather, 9, 9.5, 1.35)
    block(gold, 8, 8.7, 13, 1.6, 2, 0.5)
    block(gold, 8, 9.25, 13.1, 2.6, 0.85, 0.5)
    yield "hat_cowboy", parts

    parts = []
    layer("purple_concrete", 8, 15)
    layer(blue, 9, 11, 2)
    layer(gold, 11, 10)
    for i, width in enumerate((9, 7, 5, 3, 1.5)):
        block(blue, 8 + i*i/4, 12 + i*1.6, 8, width, 1.65, width)
    for x, y, z in ((6, 12, 12.6), (9, 14, 11.6), (12.8, 18, 8.9)):
        block(gold, x, y, z, 0.5, 1.5, 0.4)
        block(gold, x, y+0.5, z+0.1, 1.5, 0.5, 0.4)
    yield "hat_wizard", parts

    parts = []
    for i, tint in enumerate(("cyan_concrete", "pink_concrete", "yellow_concrete", "cyan_concrete", "pink_concrete")):
        layer(tint, 8+i*1.8, 10-i*1.8, 1.8)
    layer("yellow_wool", 17, 3, 2.5)
    yield "hat_party", parts

    parts = []
    layer(steel, 8, 11, 3)
    layer("iron_block", 11, 9, 1.5)
    layer(brass, 8, 11.5, 1)
    block(gold, 8, 8, 8, 1.5, 5, 11.7)
    for side in (-1, 1):
        for i, (dx, y, width) in enumerate(((6, 9, 3), (8, 10, 2.5), (9, 12, 2), (8.5, 14, 1))):
            block(brass if i == 0 else cream, 8+side*dx, y, 8, width, 2, width)
    yield "hat_viking", parts

    parts = []
    layer("white_wool", 8, 10, 4)
    layer(white, 8, 10.3, 1)
    for x, z in ((5, 5), (11, 5), (5, 11), (11, 11)):
        block(white, x, 12, z, 6.25, 4, 6.25)
    layer("snow", 15.8, 8, 1.75)
    block(ruby, 8, 9, 13.2, 1, 2, 0.5)
    yield "hat_chef", parts

    parts = []
    for side in (-1, 1):
        block(gold, 8, 11, 8+6*side, 9, 0.9, 1.5)
        block(gold, 8+6*side, 11, 8, 1.5, 0.9, 9)
        for z in (3, 13):
            block("yellow_concrete", 8+5*side, 11, z, 2, 0.9, 2)
        block("sea_lantern", 8, 10.5, 8+6*side, 2, 2, 2)
    yield "hat_halo", parts

    parts = []
    block(cream, 8, 2, 8, 10, 12, 1)
    for y in (1, 13.5):
        block(brass, 8, y, 8, 12, 1.5, 2)
    block(leather, 8, 11.5, 8.75, 8, 1, 0.5)
    block(leather, 8, 3.2, 8.75, 6, 0.7, 0.5)
    block(ink, 8, 6.5, 8.75, 5, 4, 0.5)
    block(ink, 8, 5, 8.75, 3, 2, 0.5)
    for x in (7, 9):
        block(cream, x, 7.5, 9.2, 1, 1, 0.5)
    block(ruby, 12, 2, 9, 2.5, 2.5, 1)
    yield "bounty_poster", parts

    parts = []
    block(leather, 8, 13, 8, 14, 1.25, 1.5)
    for x in (1.5, 14.5):
        block(gold, x, 12.6, 8, 1.5, 2, 2)
    for i, w in enumerate((2, 6, 10)):
        block("cyan_concrete", 8, 1+1.5*i, 8, w, 1.5 if i < 2 else 9, 1)
    block("warped_planks", 8, 5, 8.6, 8, 7, 0.4)
    for i, w in enumerate((2, 4, 6, 4, 2)):
        block(gold, 8, 6+i, 9, w, 1, 0.5)
    block("diamond_block", 8, 7.5, 9.5, 2, 2, 0.5)
    yield "gang_banner", parts


def cue(notes):
    """Synthesize a mono plucked bell with a fast attack and a falling overtone."""
    rate = 44100
    audio = [0.] * int(rate * max(t + length for t, hz, length in notes))
    for start, hz, length in notes:
        for i in range(int(length * rate)):
            t = i / rate
            a = 2 * math.pi * hz * t
            env = min(t*250, 1) * math.exp(-6*t/length) * min(1, (length-t)*160)
            audio[int(start*rate)+i] += env * (math.sin(a) + 0.36*math.sin(2.01*a) + 0.15*math.sin(4.2*a))
    gain = 24000 / max(map(abs, audio))
    pcm = struct.pack(f"<{len(audio)}h", *(round(s*gain) for s in audio))
    return subprocess.run(["ffmpeg", "-v", "error", "-f", "s16le", "-ar", str(rate), "-ac", "1",
                           "-i", "-", "-bitexact", "-c:a", "libvorbis", "-f", "ogg", "-"],
                          input=pcm, stdout=subprocess.PIPE, check=True).stdout


def build(elements):
    files = {}
    root = "assets/moddedrealms/"
    for name, parts in models():
        model = elements(parts)
        hat = name.startswith("hat_")
        model["display"] = {"gui": {"rotation": [24, -32, 0] if hat else [8, -14, 0],
                                     "translation": [0, -4 if hat else 0, 0],
                                     "scale": [0.68 if hat else 0.98]*3}}
        if hat:
            model["display"]["head"] = {"translation": [0, 7, 0], "scale": [1.03]*3}
        files[root + f"models/item/{name}.json"] = json.dumps(model, indent=1)
        files[root + f"items/{name}.json"] = json.dumps(
            {"model": {"type": "minecraft:model", "model": "moddedrealms:item/" + name}}, indent=1)
    sounds = {}
    for name, notes in {
        "bounty.placed": [(0, 392, .18), (.075, 294, .34)],
        "bounty.claimed": [(0, 587, .23), (.08, 880, .32), (.17, 1175, .55)],
        "gang.create": [(0, 196, .4), (.10, 294, .43), (.19, 392, .5), (.24, 494, .56)],
    }.items():
        path = name.replace(".", "/")
        sounds[name] = {"sounds": ["moddedrealms:" + path]}
        files[root + "sounds/" + path + ".ogg"] = cue(notes)
    files[root + "sounds.json"] = json.dumps(sounds, indent=1)
    return files
