"""Starter building designs for the plugin: a café, a restaurant, a corner shop and a small home, each furnished with
Realm City furniture and laid out so /design survey passes for its type, and (towers.py) office towers, hotels,
blocks of flats, a neon bar, a townhouse and a beach villa. They ship in the plugin jar
(plugin/src/main/resources/starter) and are installed once into the designs folder; staff then place, adjust and
save them like any other design.

Design files are what Designs.java writes: design.json (id, name, type, history) and v1.json (w, h, d, a block
palette, cells indexed (y * d + z) * w + x, and furniture as model, x, y, z in blocks from the box's corner, yaw).
Every design here faces north: its front door is in the z = 0 wall.

    python3 designs.py     # writes plugin/src/main/resources/starter
"""
import json
import os
import shutil

HERE = os.path.dirname(os.path.abspath(__file__))
OUT = os.path.join(HERE, "..", "plugin", "src", "main", "resources", "starter")
TIME = 1797120000000  # 13 Dec 2026

YAW = {"S": 0, "W": 90, "N": 180, "E": 270}  # the way the furniture's front faces


class Design:
    def __init__(self, ident, name, kind, w, h, d, air="minecraft:air"):
        self.id, self.name, self.kind = ident, name, kind
        self.w, self.h, self.d = w, h, d
        self.cells = [[[air] * w for _ in range(d)] for _ in range(h)]
        self.furniture = []

    def set(self, x, y, z, block):
        self.cells[y][z][x] = block

    def box(self, x0, y0, z0, x1, y1, z1, block):
        for y in range(y0, y1 + 1):
            for z in range(z0, z1 + 1):
                for x in range(x0, x1 + 1):
                    self.set(x, y, z, block)

    def piece(self, model, x, z, facing, y=1.0):
        self.furniture.append({"model": model, "x": float(x), "y": float(y), "z": float(z), "yaw": float(YAW[facing])})

    # ---------------------------------------------------------------------------------------- building parts

    def shell(self, floor, wall, roof, corner=None, wall_top=4):
        w, d = self.w, self.d
        self.box(0, 0, 0, w - 1, 0, d - 1, floor)
        for y in range(1, wall_top + 1):
            for x in range(w):
                self.set(x, y, 0, wall)
                self.set(x, y, d - 1, wall)
            for z in range(d):
                self.set(0, y, z, wall)
                self.set(w - 1, y, z, wall)
        if corner:
            for y in range(1, wall_top + 1):
                for x, z in ((0, 0), (w - 1, 0), (0, d - 1), (w - 1, d - 1)):
                    self.set(x, y, z, corner)
        self.box(0, wall_top + 1, 0, w - 1, wall_top + 1, d - 1, roof)

    def wall_x(self, z, x0, x1, block, top=4):
        """An inside wall along x at z."""
        for y in range(1, top + 1):
            for x in range(x0, x1 + 1):
                self.set(x, y, z, block)

    def wall_z(self, x, z0, z1, block, top=4):
        for y in range(1, top + 1):
            for z in range(z0, z1 + 1):
                self.set(x, y, z, block)

    def door(self, x, z, along_x=True, wood="oak"):
        facing = "north" if along_x else "east"
        for y, half in ((1, "lower"), (2, "upper")):
            self.set(x, y, z, f"minecraft:{wood}_door[facing={facing},half={half},hinge=left,open=false,powered=false]")

    def window(self, x0, x1, z, y0=2, y1=3, glass="glass_pane"):
        """Panes in a wall along x (z fixed)."""
        for y in range(y0, y1 + 1):
            for x in range(x0, x1 + 1):
                self.set(x, y, z, f"minecraft:{glass}[east=true,north=false,south=false,waterlogged=false,west=true]")

    def window_z(self, x, z0, z1, y0=2, y1=3, glass="glass_pane"):
        for y in range(y0, y1 + 1):
            for z in range(z0, z1 + 1):
                self.set(x, y, z, f"minecraft:{glass}[east=false,north=true,south=true,waterlogged=false,west=false]")

    def lantern(self, x, z, y=4):
        self.set(x, y, z, "minecraft:lantern[hanging=true,waterlogged=false]")

    def table_with_chairs(self, x, z, ns=True, ew=False):
        self.piece("dining_table", x, z, "S")
        if ns:
            self.piece("chair", x, z - 1.1, "S")
            self.piece("chair", x, z + 1.1, "N")
        if ew:
            self.piece("chair", x - 1.1, z, "E")
            self.piece("chair", x + 1.1, z, "W")

    # ---------------------------------------------------------------------------------------- files

    def write(self):
        palette, index, cells = [], {}, []
        for y in range(self.h):
            for z in range(self.d):
                for x in range(self.w):
                    b = self.cells[y][z][x]
                    if b not in index:
                        index[b] = len(palette)
                        palette.append(b)
                    cells.append(index[b])
        folder = os.path.join(OUT, self.id)
        os.makedirs(folder, exist_ok=True)
        note = "Starter design (" + self.kind + ")"
        meta = {"id": self.id, "name": self.name, "type": self.kind, "current": 1, "landmark": False,
                "history": [{"number": 1, "basedOn": 0, "author": "Claude", "note": note, "time": TIME}]}
        version = {"number": 1, "basedOn": 0, "author": "Claude", "note": note, "time": TIME,
                   "w": self.w, "h": self.h, "d": self.d, "palette": palette, "cells": cells, "furniture": self.furniture}
        with open(os.path.join(folder, "design.json"), "w") as f:
            json.dump(meta, f, indent=2)
        with open(os.path.join(folder, "v1.json"), "w") as f:
            json.dump(version, f, separators=(",", ":"))
        return self.id


# -------------------------------------------------------------------------------------------- the designs

def cafe():
    c = Design("corner_cafe", "Corner café", "cafe", 9, 6, 9)
    c.shell("minecraft:spruce_planks", "minecraft:bricks", "minecraft:dark_oak_planks", corner="minecraft:stripped_dark_oak_log[axis=y]")
    c.door(4, 0, wood="spruce")
    c.window(1, 3, 0)
    c.window(5, 7, 0)
    c.window_z(0, 2, 6)
    c.window_z(8, 2, 6)
    # the counter along the back wall, its front facing the room
    for x, model in ((1, "counter_sink"), (2, "counter"), (3, "counter_drawers"), (4, "counter"), (5, "counter")):
        c.piece(model, x + 0.5, 7.5, "N")
    c.piece("kettle", 2.5, 7.5, "N", y=2.0)
    c.piece("microwave", 4.5, 7.5, "N", y=2.0)
    c.piece("fridge", 7.5, 7.5, "N")
    c.piece("wall_cabinet", 2.5, 7.5, "N", y=2.6)
    c.piece("wall_cabinet", 4.5, 7.5, "N", y=2.6)
    c.table_with_chairs(2.5, 3.5)
    c.table_with_chairs(6.5, 3.5)
    c.piece("bar_stool", 3.5, 6.2, "S")
    c.piece("bar_stool", 4.5, 6.2, "S")
    c.set(1, 1, 1, "minecraft:potted_azalea_bush")
    c.set(7, 1, 1, "minecraft:potted_azalea_bush")
    c.lantern(2, 3)
    c.lantern(6, 3)
    c.lantern(4, 6)
    return c


def restaurant():
    r = Design("family_restaurant", "Family restaurant", "restaurant", 13, 6, 13)
    r.shell("minecraft:polished_andesite", "minecraft:white_terracotta", "minecraft:stone_bricks", corner="minecraft:polished_deepslate")
    r.door(6, 0, wood="dark_oak")
    r.window(1, 4, 0)
    r.window(8, 11, 0)
    r.window_z(0, 2, 6)
    r.window_z(12, 2, 6)
    # dining room (z 1-7), kitchen (back left), toilet (back right)
    r.wall_x(8, 1, 11, "minecraft:white_terracotta")
    r.wall_z(8, 9, 11, "minecraft:white_terracotta")
    r.door(4, 8)
    r.door(10, 8)
    for x, z in ((3.5, 2.5), (9.5, 2.5), (3.5, 5.6), (9.5, 5.6)):
        r.table_with_chairs(x, z)
    r.lantern(3, 4)
    r.lantern(9, 4)
    r.lantern(6, 2)
    r.set(1, 1, 1, "minecraft:potted_fern")
    r.set(11, 1, 1, "minecraft:potted_fern")
    # kitchen: everything along the back wall facing into the room
    r.piece("fridge", 1.5, 11.5, "N")
    for x, model in ((2, "counter_hob"), (3, "counter_hob"), (4, "counter"), (5, "counter_sink"), (6, "counter_drawers"), (7, "counter")):
        r.piece(model, x + 0.5, 11.5, "N")
    r.piece("microwave", 7.5, 11.5, "N", y=2.0)
    r.piece("wall_cabinet", 4.5, 11.5, "N", y=2.6)
    r.piece("wall_cabinet", 6.5, 11.5, "N", y=2.6)
    r.lantern(4, 10)
    # toilet
    r.piece("toilet", 11.5, 11.5, "N")
    r.piece("basin", 9.5, 11.5, "N")
    r.piece("towel_rail", 11.5, 9.5, "W", y=1.0)
    r.lantern(10, 10)
    return r


def shop():
    s = Design("corner_shop", "Corner shop", "shop", 9, 6, 9)
    s.shell("minecraft:smooth_stone", "minecraft:light_gray_concrete", "minecraft:gray_concrete", corner="minecraft:polished_blackstone")
    s.door(4, 0, wood="birch")
    s.window(1, 3, 0, y0=1)
    s.window(5, 7, 0, y0=1)
    # shelves down both sides
    for z in range(2, 7):
        s.set(1, 1, z, "minecraft:barrel[facing=east,open=false]")
        s.set(1, 2, z, "minecraft:bookshelf")
        s.set(7, 1, z, "minecraft:barrel[facing=west,open=false]")
        s.set(7, 2, z, "minecraft:bookshelf")
    s.set(1, 3, 3, "minecraft:decorated_pot[cracked=false,facing=east,waterlogged=false]")
    s.set(7, 3, 5, "minecraft:decorated_pot[cracked=false,facing=west,waterlogged=false]")
    # the till near the back, the shopkeeper behind it
    s.piece("counter_drawers", 3.5, 6.5, "N")
    s.piece("counter", 4.5, 6.5, "N")
    s.piece("counter", 5.5, 6.5, "N")
    s.piece("laptop", 4.5, 6.5, "N", y=2.0)
    s.piece("office_chair", 4.5, 7.4, "N")
    s.set(3, 1, 2, "minecraft:chest[facing=south,type=single,waterlogged=false]")
    s.lantern(4, 2)
    s.lantern(4, 5)
    s.lantern(2, 4)
    s.lantern(6, 4)
    return s


def home():
    h = Design("small_home", "Small home", "home", 12, 6, 11)
    h.shell("minecraft:oak_planks", "minecraft:stone_bricks", "minecraft:spruce_planks", corner="minecraft:stripped_spruce_log[axis=y]")
    h.door(8, 0)
    h.window(2, 4, 0)
    h.window_z(0, 2, 4)
    h.window_z(11, 2, 4)
    h.window(9, 9, 10)
    h.window(2, 2, 10)
    # living room in front (z 1-5); kitchen, bathroom and bedroom at the back (z 7-9)
    h.wall_x(6, 1, 10, "minecraft:stone_bricks")
    h.wall_z(4, 7, 9, "minecraft:stone_bricks")
    h.wall_z(7, 7, 9, "minecraft:stone_bricks")
    h.door(2, 6)
    h.door(5, 6)
    h.door(9, 6)
    # living room
    h.piece("sofa", 3.0, 1.55, "S")
    h.piece("coffee_table", 3.0, 3.2, "S")
    h.piece("tv_stand", 3.0, 5.6, "N")
    h.piece("tv", 3.0, 5.6, "N", y=1.5)
    h.piece("armchair", 6.0, 3.2, "W")
    h.piece("side_table", 6.0, 1.6, "S")
    h.piece("coat_rack", 10.5, 1.5, "S")
    h.piece("shoe_cabinet", 10.5, 2.5, "W")
    h.lantern(3, 3)
    h.lantern(8, 3)
    # kitchen (x 1-3)
    h.piece("fridge", 1.5, 9.5, "N")
    h.piece("counter_hob", 2.5, 9.5, "N")
    h.piece("counter_sink", 3.5, 9.5, "N")
    h.piece("kettle", 2.5, 9.5, "N", y=2.0)
    h.piece("wall_cabinet", 3.5, 9.5, "N", y=2.6)
    h.lantern(2, 8)
    # bathroom (x 5-6)
    h.piece("toilet", 5.5, 9.5, "N")
    h.piece("basin", 6.5, 9.5, "N")
    h.lantern(6, 8)
    # bedroom (x 8-10)
    h.set(9, 1, 9, "minecraft:light_blue_bed[facing=south,occupied=false,part=head]")
    h.set(9, 1, 8, "minecraft:light_blue_bed[facing=south,occupied=false,part=foot]")
    h.piece("side_table", 10.5, 9.5, "N")
    h.set(8, 1, 9, "minecraft:chest[facing=north,type=single,waterlogged=false]")
    h.lantern(9, 8)
    return h


def main():
    if os.path.isdir(OUT):
        shutil.rmtree(OUT)
    import towers
    ids = [f().write() for f in (cafe, restaurant, shop, home)] + [t.write() for t in towers.all_designs()]
    with open(os.path.join(OUT, "index.txt"), "w") as f:
        f.write("\n".join(ids) + "\n")
    print("wrote", ", ".join(ids), "to", os.path.relpath(OUT, HERE))


if __name__ == "__main__":
    main()
