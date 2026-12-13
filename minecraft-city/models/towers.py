"""Bigger buildings for Realm City (release 1.4): office towers, hotels, blocks of flats, a neon bar, a townhouse and
a villa with a pool. Every floor is 4 blocks (a concrete slab and 3 of room), ceilings have lights in them so the
towers glow at night, and a switchback staircase in the back corner goes from the lobby to the roof. The ground
floor (and first floor) are furnished with Realm City furniture so /design survey passes for the type; the floors
above use vanilla blocks only (desks of slabs, beds, smokers), so a tower doesn't carry hundreds of models.

Used by designs.py, which writes every design into the plugin's starter designs. Every design faces north: its
front door is in the z = 0 wall.
"""
from designs import Design

F = 4  # blocks per floor


def pane(along_x, colour=""):
    g = f"minecraft:{colour + '_' if colour else ''}stained_glass_pane" if colour else "minecraft:glass_pane"
    return g + ("[east=true,north=false,south=false,waterlogged=false,west=true]" if along_x else
                "[east=false,north=true,south=true,waterlogged=false,west=false]")


def stairs(block, facing):
    return f"minecraft:{block}[facing={facing},half=bottom,shape=straight,waterlogged=false]"


def bed(colour, x, y, z, facing, d):
    """A bed whose head is at (x, z) and foot one block the other way from facing."""
    dx, dz = {"north": (0, 1), "south": (0, -1), "east": (-1, 0), "west": (1, 0)}[facing]
    d.set(x, y, z, f"minecraft:{colour}_bed[facing={facing},occupied=false,part=head]")
    d.set(x + dx, y, z + dz, f"minecraft:{colour}_bed[facing={facing},occupied=false,part=foot]")


class Tower(Design):
    """A building of `floors` storeys on a w x d footprint with a facade style."""

    def __init__(self, ident, name, kind, w, d, floors, *, glass, frame, band, wall=None, floor="minecraft:smooth_stone",
                 lobby="minecraft:polished_diorite", partition="minecraft:white_concrete", light="minecraft:sea_lantern",
                 crown=None, top="parapet", pitch=4):
        self.floors = floors
        super().__init__(ident, name, kind, w, floors * F + 7, d)
        self.glass, self.frame, self.band, self.wall = glass, frame, band, wall
        self.floor_block, self.lobby, self.partition, self.light = floor, lobby, partition, light
        self.crown, self.top, self.pitch = crown, top, pitch
        self.sx, self.sz = w - 4, d - 8  # the stair shaft: x sx..sx+1, z sz..sz+5
        self.core = {(x, z) for x in range(self.sx - 1, self.sx + 3) for z in range(self.sz - 1, self.sz + 7)}

    def free(self, x, z):
        return (x, z) not in self.core and 0 < x < self.w - 1 and 0 < z < self.d - 1

    # ---------------------------------------------------------------------------------------- the shell

    def shell_all(self):
        w, d = self.w, self.d
        for k in range(self.floors + 1):
            y = k * F
            self.box(0, y, 0, w - 1, y, d - 1, self.lobby if k == 0 else (self.floor_block if k < self.floors else "minecraft:smooth_stone"))
            if 0 < k:
                for x in range(w):
                    self.set(x, y, 0, self.band)
                    self.set(x, y, d - 1, self.band)
                for z in range(d):
                    self.set(0, y, z, self.band)
                    self.set(w - 1, y, z, self.band)
        for k in range(self.floors):
            for yy in range(1, F):
                y = k * F + yy
                for i in range(w):
                    self.set(i, y, 0, self.facade(i, yy, True))
                    self.set(i, y, d - 1, self.facade(i, yy, True))
                for i in range(d):
                    self.set(0, y, i, self.facade(i, yy, False))
                    self.set(w - 1, y, i, self.facade(i, yy, False))
            # ceiling lights (in the slab above)
            for x in range(2, w - 1, 4):
                for z in range(2, d - 1, 4):
                    if self.free(x, z):
                        self.set(x, (k + 1) * F, z, self.light if k + 1 < self.floors else "minecraft:smooth_stone")
            if k + 1 == self.floors:
                for x in range(2, w - 1, 4):
                    for z in range(2, d - 1, 4):
                        if self.free(x, z):
                            self.set(x, (k + 1) * F, z, self.light)
        # the way in: double doors in the middle of the front, glass round them
        m = w // 2
        for x in (m - 1, m):
            hinge = "left" if x == m - 1 else "right"
            self.set(x, 1, 0, f"minecraft:dark_oak_door[facing=north,half=lower,hinge={hinge},open=false,powered=false]")
            self.set(x, 2, 0, f"minecraft:dark_oak_door[facing=north,half=upper,hinge={hinge},open=false,powered=false]")
        self.stairs_up()
        self.roof()

    def facade(self, i, yy, along_x):
        n = self.w if along_x else self.d
        if i == 0 or i == n - 1:
            return self.frame
        if self.wall:  # brick or render with windows two wide
            if i % self.pitch in (1, 2) and yy >= 2:
                return pane(along_x, self.glass)
            return self.wall
        if i % self.pitch == 0:
            return self.frame
        return f"minecraft:{self.glass}_stained_glass" if self.glass else "minecraft:glass"

    def stairs_up(self):
        sx, sz = self.sx, self.sz
        for k in range(self.floors):
            base = k * F
            # clear the shaft cells of this floor
            for x in (sx, sx + 1):
                for z in range(sz, sz + 6):
                    for yy in range(1, F):
                        self.set(x, base + yy, z, "minecraft:air")
            if k % 2 == 0:  # up the near column going south
                for i in range(4):
                    self.set(sx, base + 1 + i, sz + 1 + i, stairs("polished_andesite_stairs", "south"))
                for i in range(3):
                    self.set(sx, base + F, sz + 1 + i, "minecraft:air")
            else:  # up the far column going north
                for i in range(4):
                    self.set(sx + 1, base + 1 + i, sz + 4 - i, stairs("polished_andesite_stairs", "north"))
                for i in range(3):
                    self.set(sx + 1, base + F, sz + 4 - i, "minecraft:air")
            # a lantern on the landing wall
            self.set(sx - 1, base + 3, sz + 5, "minecraft:lantern[hanging=true,waterlogged=false]")

    def roof(self):
        w, d, y = self.w, self.d, self.floors * F + 1
        for x in range(w):
            for z in (0, d - 1):
                self.set(x, y, z, self.frame)
        for z in range(d):
            for x in (0, w - 1):
                self.set(x, y, z, self.frame)
        # the stair house over the top flight, with a door out onto the roof
        sx, sz, R = self.sx, self.sz, self.floors * F
        for yy in range(R + 1, R + 4):
            for x in range(sx - 1, sx + 3):
                for z in range(sz - 1, sz + 7):
                    inner = sx <= x <= sx + 1 and sz <= z <= sz + 5
                    self.set(x, yy, z, "minecraft:air" if inner else self.frame)
        self.box(sx - 1, R + 4, sz - 1, sx + 2, R + 4, sz + 6, "minecraft:smooth_stone")
        self.set(sx, R + 3, sz + 2, "minecraft:lantern[hanging=true,waterlogged=false]")
        if (self.floors - 1) % 2:  # the top flight comes up the far column going north: out at the north end
            dx, dz, facing = sx + 1, sz - 1, "north"
        else:  # up the near column going south: out of the west side at the south end
            dx, dz, facing = sx - 1, sz + 5, "west"
        self.set(dx, R + 1, dz, f"minecraft:spruce_door[facing={facing},half=lower,hinge=left,open=false,powered=false]")
        self.set(dx, R + 2, dz, f"minecraft:spruce_door[facing={facing},half=upper,hinge=left,open=false,powered=false]")
        if self.crown:  # a lit band round the top
            for x in range(1, w - 1, 2):
                self.set(x, y, 0, self.crown)
                self.set(x, y, d - 1, self.crown)
            for z in range(1, d - 1, 2):
                self.set(0, y, z, self.crown)
                self.set(w - 1, y, z, self.crown)
        if self.top == "helipad" and w >= 18:
            cx, cz = w // 2 - 1, d // 2 - 2
            r = 5
            for x in range(cx - r, cx + r + 1):
                for z in range(cz - r, cz + r + 1):
                    dd = max(abs(x - cx), abs(z - cz))
                    if 0 < x < w - 1 and 0 < z < d - 1:
                        self.set(x, y - 1, z, "minecraft:yellow_concrete" if dd == r else "minecraft:gray_concrete")
            for z in range(cz - 2, cz + 3):
                self.set(cx - 2, y - 1, z, "minecraft:white_concrete")
                self.set(cx + 2, y - 1, z, "minecraft:white_concrete")
            for x in range(cx - 1, cx + 2):
                self.set(x, y - 1, cz, "minecraft:white_concrete")
        elif self.top == "mast":
            cx, cz = 3, 3
            for yy in range(y, y + 5):
                self.set(cx, yy, cz, "minecraft:lightning_rod[facing=up,powered=false,waterlogged=false]" if yy == y + 4 else "minecraft:iron_bars[east=false,north=false,south=false,waterlogged=false,west=false]")
            self.set(cx, y + 5, cz, "minecraft:sea_lantern")
        # air-conditioning units
        for (ax, az) in ((2, d - 4), (5, d - 4)):
            if self.free(ax, az) and self.free(ax + 1, az + 1) and ax + 1 < self.sx - 3:
                self.box(ax, y, az, ax + 1, y, az + 1, "minecraft:light_gray_concrete")
                self.set(ax, y + 1, az, "minecraft:iron_trapdoor[facing=north,half=bottom,open=false,powered=false,waterlogged=false]")

    # ---------------------------------------------------------------------------------------- inside

    def room_walls(self, y0, x0, z0, x1, z1, door=None, block=None):
        """Walls round a room (inclusive box on one floor); door = (x, z, along_x)."""
        b = block or self.partition
        for yy in range(1, F):
            for x in range(x0, x1 + 1):
                for z in (z0, z1):
                    if 0 < x < self.w - 1 and 0 < z < self.d - 1:
                        self.set(x, y0 + yy, z, b)
            for z in range(z0, z1 + 1):
                for x in (x0, x1):
                    if 0 < x < self.w - 1 and 0 < z < self.d - 1:
                        self.set(x, y0 + yy, z, b)
        if door:
            self.door_at(door[0], y0, door[1], door[2])

    def door_at(self, x, y0, z, along_x, wood="oak"):
        facing = "north" if along_x else "east"
        self.set(x, y0 + 1, z, f"minecraft:{wood}_door[facing={facing},half=lower,hinge=left,open=false,powered=false]")
        self.set(x, y0 + 2, z, f"minecraft:{wood}_door[facing={facing},half=upper,hinge=left,open=false,powered=false]")

    def plants(self, y0):
        for x, z in ((1, 1), (self.w - 2, 1), (1, self.d - 2)):
            if self.free(x, z) and self.cells[y0 + 1][z][x] == "minecraft:air":
                self.set(x, y0 + 1, z, "minecraft:potted_bamboo" if (x + z) % 2 else "minecraft:potted_fern")

    def bathroom(self, y0, x0, z0):
        """A 3 x 3 toilet room (walls included at x0..x0+4, z0..z0+4) with its door on the north side."""
        self.room_walls(y0, x0, z0, x0 + 4, z0 + 4, door=(x0 + 2, z0, True))
        self.piece("toilet", x0 + 1.5, z0 + 3.5, "N", y=y0 + 1.0)
        self.piece("basin", x0 + 3.5, z0 + 3.6, "N", y=y0 + 1.0)
        self.set(x0 + 2, y0 + 3, z0 + 2, "minecraft:lantern[hanging=true,waterlogged=false]")

    def vanilla_offices(self, y0):
        """Rows of desks made of slabs, chairs of stairs, and plants."""
        for z in range(3, self.d - 3, 4):
            for x in range(2, self.w - 3, 3):
                if self.free(x, z) and self.free(x + 1, z) and self.free(x, z + 1):
                    self.set(x, y0 + 1, z, "minecraft:spruce_slab[type=top,waterlogged=false]")
                    self.set(x + 1, y0 + 1, z, "minecraft:spruce_slab[type=top,waterlogged=false]")
                    self.set(x, y0 + 1, z + 1, stairs("dark_oak_stairs", "south"))
        self.plants(y0)


# -------------------------------------------------------------------------------------------- offices

def office_floor1(t):
    """Desks with monitors and office chairs on the first floor (what the survey counts)."""
    y0 = F
    n = 0
    for z in (3, 7):
        for x in (3, 7, 11):
            if t.free(x, z) and t.free(x + 1, z + 1) and x + 1 < t.w - 2:
                t.piece("desk", x + 0.5, z + 0.5, "S", y=y0 + 1.0)
                t.piece("monitor", x + 0.5, z + 0.35, "S", y=y0 + 1.81)
                t.piece("office_chair", x + 0.5, z + 1.4, "N", y=y0 + 1.0)
                n += 1
    t.plants(y0)
    return n


def office_lobby(t):
    w, d = t.w, t.d
    # reception desk facing the doors
    for i, model in enumerate(("counter", "counter_drawers", "counter")):
        t.piece(model, w // 2 - 1 + i + 0.5, 6.5, "N", y=1.0)
    t.piece("laptop", w // 2 + 0.5, 6.5, "N", y=2.0)
    t.piece("office_chair", w // 2 + 0.5, 7.5, "N", y=1.0)
    # waiting area
    t.piece("sofa", 3.5, 2.5, "S", y=1.0)
    t.piece("coffee_table", 3.5, 4.0, "S", y=1.0)
    t.piece("armchair", 1.6, 4.0, "E", y=1.0)
    t.bathroom(0, 1, d - 6)
    t.plants(0)


def office_tower(ident, name, w, d, floors, **style):
    t = Tower(ident, name, "office", w, d, floors, **style)
    t.shell_all()
    office_lobby(t)
    office_floor1(t)
    for k in range(2, floors):
        t.vanilla_offices(k * F)
    return t


# -------------------------------------------------------------------------------------------- hotels and flats

def guest_floor(t, y0, furnished=False, flats=False):
    """Rooms both sides of a corridor along x; the east end is the stair core."""
    w, d = t.w, t.d
    zc = d // 2 - 1  # corridor z zc..zc+1
    end = t.sx - 2   # rooms stop before the core
    unit = 6
    rooms = []
    for x0 in range(0, end - unit + 1, unit - 1):
        for north in (True, False):
            z0, z1 = (0, zc - 1) if north else (zc + 2, d - 1)
            dz = z1 if north else z0
            t.room_walls(y0, x0, z0, x0 + unit - 1, z1, door=(x0 + 2, dz, True))
            rooms.append((x0, z0, z1, north))
    # what is in each room
    for i, (x0, z0, z1, north) in enumerate(rooms):
        far = z0 + 1 if north else z1 - 1   # against the outside wall
        near = z1 - 1 if north else z0 + 1  # by the door
        inward = 1 if north else -1         # from the outside wall into the room
        bed("white" if not flats else ("light_blue" if i % 2 else "lime"), x0 + 1, y0 + 1, far, "north" if north else "south", t)
        kitchen = flats and (furnished and i < 2 or (not furnished and (i + y0 // F) % 2 == 0))
        if kitchen:
            t.set(x0 + 4, y0 + 1, far, "minecraft:smoker[facing=" + ("south" if north else "north") + ",lit=false]")
            t.set(x0 + 3, y0 + 1, far, "minecraft:cauldron")
        else:
            t.set(x0 + 4, y0 + 1, far, "minecraft:potted_azalea_bush")
        if flats:
            t.set(x0 + 1, y0 + 1, near, "minecraft:chest[facing=" + ("north" if north else "south") + ",type=single,waterlogged=false]")
        t.set(x0 + 2, y0 + 3, (z0 + z1) // 2, "minecraft:lantern[hanging=true,waterlogged=false]")
        if furnished and i < 2:
            # a toilet room in the corner by the door: cells (x0+4, near) and (x0+4, near - inward), behind a door
            a, b = near, near - inward
            for yy in range(1, F):
                t.set(x0 + 4, y0 + yy, b - inward, t.partition)
                t.set(x0 + 3, y0 + yy, b, t.partition)
            t.door_at(x0 + 3, y0, a, False)
            t.set(x0 + 3, y0 + 3, a, t.partition)  # over the door
            t.piece("toilet", x0 + 4.5, b + 0.5, "S" if north else "N", y=y0 + 1.0)
            if flats:
                t.piece("fridge", x0 + 2.5, far + 0.5, "S" if north else "N", y=y0 + 1.0)
                t.piece("armchair", x0 + 2.5, far + inward * 2 + 0.5, "S" if north else "N", y=y0 + 1.0)
                t.piece("chair", x0 + 1.5, far + inward * 2 + 0.5, "S" if north else "N", y=y0 + 1.0)


def hotel_lobby(t):
    w, d = t.w, t.d
    for i, model in enumerate(("counter", "counter_drawers", "counter", "counter")):
        t.piece(model, 3 + i + 0.5, d - 4.5, "N", y=1.0)
    t.piece("laptop", 4.5, d - 4.5, "N", y=2.0)
    t.piece("office_chair", 4.5, d - 3.5, "N", y=1.0)
    for x in (4, w - 8):
        t.piece("sofa", x + 0.5, 2.5, "S", y=1.0)
        t.piece("coffee_table", x + 0.5, 4.0, "S", y=1.0)
    t.piece("armchair", 2.0, 4.0, "E", y=1.0)
    t.piece("armchair", w - 4.0, 4.0, "W", y=1.0)
    t.set(w // 2, 3, d // 2, "minecraft:lantern[hanging=true,waterlogged=false]")
    t.plants(0)


def hotel(ident, name, w, d, floors, **style):
    t = Tower(ident, name, "hotel", w, d, floors, **style)
    t.shell_all()
    hotel_lobby(t)
    guest_floor(t, F, furnished=True)
    for k in range(2, floors):
        guest_floor(t, k * F)
    return t


def flats_lobby(t):
    w, d = t.w, t.d
    t.piece("bench", 3.5, 2.0, "S", y=1.0)
    t.piece("sofa", w // 2 - 2 + 0.5, d - 4.5, "N", y=1.0)
    t.piece("armchair", 2.0, d - 4.5, "E", y=1.0)
    for x in range(w - 6, w - 2):
        t.set(x, 1, 1, "minecraft:barrel[facing=south,open=false]")  # post boxes
    t.plants(0)


def flats(ident, name, w, d, floors, **style):
    t = Tower(ident, name, "flats", w, d, floors, **style)
    t.shell_all()
    flats_lobby(t)
    guest_floor(t, F, furnished=True, flats=True)
    for k in range(2, floors):
        guest_floor(t, k * F, flats=True)
    return t


# -------------------------------------------------------------------------------------------- low buildings

def neon_bar():
    b = Design("neon_bar", "Neon bar", "bar", 12, 7, 12)
    b.shell("minecraft:polished_blackstone", "minecraft:black_concrete", "minecraft:black_concrete", corner="minecraft:purple_concrete", wall_top=5)
    for x in range(12):
        b.set(x, 5, 0, "minecraft:magenta_stained_glass" if x % 2 else "minecraft:pearlescent_froglight[axis=y]")
    for x, hinge in ((5, "left"), (6, "right")):
        b.set(x, 1, 0, f"minecraft:crimson_door[facing=north,half=lower,hinge={hinge},open=false,powered=false]")
        b.set(x, 2, 0, f"minecraft:crimson_door[facing=north,half=upper,hinge={hinge},open=false,powered=false]")
    for x in (1, 2, 3, 8, 9, 10):
        for y in (2, 3):
            b.set(x, y, 0, "minecraft:magenta_stained_glass")
    # the bar along the back
    for x, model in ((2, "counter_sink"), (3, "counter"), (4, "counter_drawers"), (5, "counter"), (6, "counter"), (7, "counter")):
        b.piece(model, x + 0.5, 8.5, "N")
    b.piece("fridge", 8.5, 10.4, "N")
    b.piece("wall_cabinet", 4.5, 10.4, "N", y=2.6)
    for x in (2, 3, 4, 5, 6, 7):
        b.piece("bar_stool", x + 0.5, 7.3, "S")
    b.piece("sofa", 2.5, 1.6, "S")
    b.piece("coffee_table", 2.5, 3.0, "S")
    b.piece("sofa", 8.5, 1.6, "S")
    b.piece("coffee_table", 8.5, 3.0, "S")
    # a toilet in the back corner
    b.wall_z(9, 7, 10, "minecraft:black_concrete", top=5)
    b.wall_x(7, 9, 10, "minecraft:black_concrete", top=5)
    b.set(9, 1, 8, "minecraft:air")
    b.set(9, 2, 8, "minecraft:air")
    b.set(9, 1, 8, "minecraft:crimson_door[facing=east,half=lower,hinge=left,open=false,powered=false]")
    b.set(9, 2, 8, "minecraft:crimson_door[facing=east,half=upper,hinge=left,open=false,powered=false]")
    b.piece("toilet", 10.5, 9.5, "W")
    for x, z in ((3, 4), (8, 4), (5, 9)):
        b.set(x, 5, z, "minecraft:ochre_froglight[axis=y]")
    b.set(1, 1, 5, "minecraft:potted_bamboo")
    b.set(10, 1, 5, "minecraft:potted_bamboo")
    return b


def house(ident, name, w, d, wall, wood, floor, inside="minecraft:white_terracotta", beds=1):
    """A two-storey house: living room at the front, kitchen behind, upstairs a bathroom, a landing and the
    bedroom at the back, under a gable roof. w >= 10, d >= 12."""
    h = Design(ident, name, "home", w, 12, d)
    zw = d // 2  # the wall between the front and back rooms
    h.box(0, 0, 0, w - 1, 0, d - 1, f"minecraft:{floor}")
    h.box(0, 4, 0, w - 1, 4, d - 1, f"minecraft:{wood}_planks")
    for y in range(1, 8):
        for x in range(w):
            h.set(x, y, 0, wall)
            h.set(x, y, d - 1, wall)
        for z in range(d):
            h.set(0, y, z, wall)
            h.set(w - 1, y, z, wall)
    # a gable roof: eaves at the front and back, the ridge along x
    for z in range(d):
        y = 8 + min(z, d - 1 - z, 3)
        for x in range(w):
            for yy in range(8, y):
                h.set(x, yy, z, f"minecraft:{wood}_planks")
            h.set(x, y, z, stairs(f"{wood}_stairs", "south" if z < d // 2 else "north"))
    h.door(4, 0, wood=wood)
    h.window(1, 2, 0)
    h.window(w - 4, w - 3, 0)
    h.window(2, 3, 0, y0=5, y1=6)
    h.window(w - 4, w - 3, 0, y0=5, y1=6)
    h.window(2, 3, d - 1)
    h.window(2, 3, d - 1, y0=5, y1=6)
    h.window(w - 4, w - 3, d - 1, y0=5, y1=6)
    # downstairs: the living room at the front
    h.piece("sofa", 2.5, 1.6, "S")
    h.piece("coffee_table", 2.5, 3.1, "S")
    h.piece("tv_stand", 2.5, 4.6, "N")
    h.piece("tv", 2.5, 4.6, "N", y=1.5)
    h.piece("armchair", 5.0, 3.1, "W")
    h.set(1, 1, 5, "minecraft:potted_fern")
    # the kitchen behind
    h.wall_x(zw, 1, w - 2, inside, top=3)
    h.door(3, zw, wood=wood)
    h.piece("fridge", 1.5, d - 1.5, "N")
    h.piece("counter_hob", 2.5, d - 1.5, "N")
    h.piece("counter_sink", 3.5, d - 1.5, "N")
    h.piece("counter", 4.5, d - 1.5, "N")
    h.piece("wall_cabinet", 3.5, d - 1.5, "N", y=2.6)
    h.table_with_chairs(w - 3.5, zw + 2.6, ns=False, ew=True)
    h.lantern(3, 3, y=3)
    h.lantern(w - 4, d - 3, y=3)
    # the stairs along the east wall, from the front going back
    sx = w - 2
    for i in range(4):
        h.set(sx, 1 + i, 2 + i, stairs(f"{wood}_stairs", "south"))
        if i < 3:
            h.set(sx, 4, 2 + i, "minecraft:air")
    # upstairs: the bathroom in the front corner, the landing, the bedroom at the back
    for y in range(5, 8):
        for z in range(1, 6):
            h.set(5, y, z, inside)
        for x in range(1, 5):
            h.set(x, y, 5, inside)
        for x in range(1, w - 1):
            h.set(x, y, zw, inside)
    h.set(5, 5, 3, f"minecraft:{wood}_door[facing=east,half=lower,hinge=left,open=false,powered=false]")
    h.set(5, 6, 3, f"minecraft:{wood}_door[facing=east,half=upper,hinge=left,open=false,powered=false]")
    h.set(w - 3, 5, zw, f"minecraft:{wood}_door[facing=north,half=lower,hinge=left,open=false,powered=false]")
    h.set(w - 3, 6, zw, f"minecraft:{wood}_door[facing=north,half=upper,hinge=left,open=false,powered=false]")
    h.piece("toilet", 1.5, 1.5, "S", y=5.0)
    h.piece("basin", 3.5, 1.4, "S", y=5.0)
    h.piece("towel_rail", 4.5, 3.5, "W", y=6.0)
    for i in range(beds):
        bed(("white", "light_blue")[i % 2], 2 + 3 * i, 5, d - 3, "south", h)
    h.piece("wardrobe", w - 4.0, d - 1.5, "N", y=5.0)
    h.piece("side_table", 1.5, d - 2.5, "S", y=5.0)
    h.lantern(3, d - 4, y=7)
    h.lantern(2, 3, y=7)
    h.lantern(w - 4, 3, y=7)
    return h


def supermarket():
    s = Design("supermarket", "Supermarket", "shop", 14, 7, 14)
    w, d = 14, 14
    s.shell("minecraft:polished_diorite", "minecraft:white_concrete", "minecraft:smooth_stone", corner="minecraft:green_concrete", wall_top=5)
    for x in range(w):
        s.set(x, 5, 0, "minecraft:lime_concrete" if x % 2 else "minecraft:green_concrete")
    for x in (5, 6, 7, 8):
        s.set(x, 1, 0, "minecraft:air")
        s.set(x, 2, 0, "minecraft:air")
    for x, hinge in ((6, "left"), (7, "right")):
        s.set(x, 1, 0, f"minecraft:birch_door[facing=north,half=lower,hinge={hinge},open=false,powered=false]")
        s.set(x, 2, 0, f"minecraft:birch_door[facing=north,half=upper,hinge={hinge},open=false,powered=false]")
    s.window(1, 4, 0, y0=1, y1=3)
    s.window(9, 12, 0, y0=1, y1=3)
    s.set(5, 1, 0, "minecraft:white_concrete")
    s.set(8, 1, 0, "minecraft:white_concrete")
    s.window(5, 5, 0, y0=2, y1=3)
    s.window(8, 8, 0, y0=2, y1=3)
    # aisles: barrels below, shelves of goods above
    for x in (3, 6, 9):
        for z in range(5, 11):
            s.set(x, 1, z, "minecraft:barrel[facing=up,open=false]")
            s.set(x, 2, z, "minecraft:bookshelf" if z % 2 else "minecraft:chiseled_bookshelf[facing=east,slot_0_occupied=false,slot_1_occupied=false,slot_2_occupied=false,slot_3_occupied=false,slot_4_occupied=false,slot_5_occupied=false]")
    for z in range(4, 12):
        s.set(12, 1, z, "minecraft:barrel[facing=west,open=false]")
        s.set(12, 2, z, "minecraft:bookshelf")
    s.set(12, 3, 7, "minecraft:decorated_pot[cracked=false,facing=west,waterlogged=false]")
    s.set(12, 3, 9, "minecraft:melon")
    s.set(12, 3, 5, "minecraft:pumpkin")
    # fridges along the back
    for x in (2, 4, 6, 8, 10):
        s.piece("fridge", x + 0.5, d - 1.5, "N")
    # two tills by the doors
    for x in (2, 9):
        s.piece("counter_drawers", x + 0.5, 2.5, "E")
        s.piece("counter", x + 0.5, 3.5, "E")
        s.piece("laptop", x + 0.5, 2.5, "E", y=2.0)
        s.piece("office_chair", x - 0.5, 3.0, "E")
    s.piece("trash_bin", 1.5, 1.5, "S")
    for x in range(2, 13, 4):
        for z in range(3, 13, 4):
            s.set(x, 5, z, "minecraft:sea_lantern")
    return s


def villa():
    v = Design("beach_villa", "Beach villa", "home", 16, 9, 18)
    w, d = 16, 18
    # the house at the back (z 7-17), a pool and terrace in front
    v.box(0, 0, 0, w - 1, 0, d - 1, "minecraft:smooth_sandstone")
    for x in range(w):
        v.set(x, 1, 0, "minecraft:oak_leaves[distance=7,persistent=true,waterlogged=false]")
    for z in range(1, 7):
        v.set(0, 1, z, "minecraft:oak_leaves[distance=7,persistent=true,waterlogged=false]")
        v.set(w - 1, 1, z, "minecraft:oak_leaves[distance=7,persistent=true,waterlogged=false]")
    v.set(7, 1, 0, "minecraft:air")
    v.set(8, 1, 0, "minecraft:air")
    for x in range(3, 11):
        for z in range(2, 5):
            v.set(x, 0, z, "minecraft:water[level=0]")
    v.piece("bench", 13.0, 3.0, "W")
    hz = 7
    for y in range(1, 8):
        for x in range(w):
            v.set(x, y, hz, "minecraft:white_concrete")
            v.set(x, y, d - 1, "minecraft:white_concrete")
        for z in range(hz, d):
            v.set(0, y, z, "minecraft:white_concrete")
            v.set(w - 1, y, z, "minecraft:white_concrete")
    v.box(0, 4, hz, w - 1, 4, d - 1, "minecraft:birch_planks")
    v.box(0, 8, hz - 1, w - 1, 8, d - 1, "minecraft:smooth_quartz_slab[type=bottom,waterlogged=false]")
    for x in range(1, w - 1):
        for y in (1, 2, 3, 5, 6, 7):
            if x not in (7, 8) or y > 3:
                v.set(x, y, hz, pane(True, "light_blue") if x % 4 else "minecraft:white_concrete")
    v.set(7, 1, hz, "minecraft:birch_door[facing=north,half=lower,hinge=left,open=false,powered=false]")
    v.set(7, 2, hz, "minecraft:birch_door[facing=north,half=upper,hinge=left,open=false,powered=false]")
    v.set(8, 1, hz, "minecraft:birch_door[facing=north,half=lower,hinge=right,open=false,powered=false]")
    v.set(8, 2, hz, "minecraft:birch_door[facing=north,half=upper,hinge=right,open=false,powered=false]")
    v.set(7, 3, hz, "minecraft:white_concrete")
    v.set(8, 3, hz, "minecraft:white_concrete")
    # downstairs: open living room and kitchen, a toilet room
    v.piece("sofa", 4.0, 9.6, "S")
    v.piece("coffee_table", 4.0, 11.2, "S")
    v.piece("tv_stand", 4.0, 13.4, "N")
    v.piece("tv", 4.0, 13.4, "N", y=1.5)
    v.piece("armchair", 6.6, 11.2, "W")
    for x, model in ((9, "fridge"), (10, "counter_hob"), (11, "counter_sink"), (12, "counter")):
        v.piece(model, x + 0.5, 16.5, "N")
    v.table_with_chairs(11.5, 12.5, ns=False, ew=True)
    v.wall_x(14, 1, 3, "minecraft:white_concrete", top=3)
    v.wall_z(3, 14, 16, "minecraft:white_concrete", top=3)
    v.set(2, 1, 14, "minecraft:birch_door[facing=north,half=lower,hinge=left,open=false,powered=false]")
    v.set(2, 2, 14, "minecraft:birch_door[facing=north,half=upper,hinge=left,open=false,powered=false]")
    v.piece("toilet", 1.5, 16.4, "N")
    v.piece("basin", 2.5, 16.6, "N")
    # stairs along the east wall, then upstairs bedrooms
    for i in range(4):
        v.set(14, 1 + i, 15 - i, stairs("birch_stairs", "north"))
        if i < 3:
            v.set(14, 4, 15 - i, "minecraft:air")
    v.wall_z(8, 8, 16, "minecraft:white_concrete", top=7)
    for y in range(1, 4):
        for z in range(8, 17):
            v.set(8, y, z, "minecraft:air")
    v.set(8, 5, 12, "minecraft:birch_door[facing=east,half=lower,hinge=left,open=false,powered=false]")
    v.set(8, 6, 12, "minecraft:birch_door[facing=east,half=upper,hinge=left,open=false,powered=false]")
    bed("light_blue", 3, 5, 15, "south", v)
    bed("white", 5, 5, 15, "south", v)
    v.piece("wardrobe", 4.0, 9.4, "S", y=5.0)
    v.piece("side_table", 1.5, 15.5, "S", y=5.0)
    v.piece("desk", 11.5, 15.4, "N", y=5.0)
    v.piece("office_chair", 11.5, 14.3, "S", y=5.0)
    v.piece("laptop", 11.5, 15.4, "N", y=5.81)
    for (x, y, z) in ((4, 3, 11), (11, 3, 11), (4, 7, 12), (11, 7, 12)):
        v.lantern(x, z, y=y)
    for x in (2, 13):
        v.set(x, 1, 5, "minecraft:potted_bamboo")
    return v


def all_designs():
    out = []
    out.append(office_tower("azure_tower", "Azure Tower", 20, 20, 24, glass="light_blue", frame="minecraft:gray_concrete",
                            band="minecraft:light_gray_concrete", crown="minecraft:sea_lantern", top="mast"))
    out.append(office_tower("onyx_tower", "Onyx Tower", 22, 22, 30, glass="black", frame="minecraft:polished_deepslate",
                            band="minecraft:polished_deepslate", crown="minecraft:pearlescent_froglight[axis=y]", top="helipad",
                            light="minecraft:pearlescent_froglight[axis=y]"))
    out.append(office_tower("harbour_bank", "Harbour Bank", 24, 24, 20, glass="cyan", frame="minecraft:smooth_quartz",
                            band="minecraft:smooth_quartz", crown="minecraft:sea_lantern", top="helipad", pitch=3))
    out.append(office_tower("market_offices", "Market Offices", 18, 18, 10, glass="gray", frame="minecraft:white_concrete",
                            band="minecraft:white_concrete", wall="minecraft:light_gray_concrete"))
    out.append(hotel("grand_hotel", "Grand Hotel", 26, 26, 18, glass="light_blue", frame="minecraft:sandstone",
                     band="minecraft:cut_sandstone", wall="minecraft:smooth_sandstone", crown="minecraft:sea_lantern", top="helipad",
                     partition="minecraft:smooth_sandstone"))
    out.append(hotel("seafront_hotel", "Seafront Hotel", 22, 20, 14, glass="light_blue", frame="minecraft:white_concrete",
                     band="minecraft:light_blue_concrete", wall="minecraft:white_concrete", crown="minecraft:pearlescent_froglight[axis=y]"))
    out.append(flats("tower_block", "Tower block", 20, 20, 12, glass="", frame="minecraft:gray_concrete",
                     band="minecraft:gray_concrete", wall="minecraft:light_gray_concrete", top="mast"))
    out.append(flats("brick_flats", "Brick flats", 14, 16, 6, glass="", frame="minecraft:bricks", band="minecraft:stone_bricks",
                     wall="minecraft:bricks", partition="minecraft:white_terracotta"))
    out.append(flats("corner_flats", "Corner flats", 12, 14, 4, glass="", frame="minecraft:terracotta", band="minecraft:white_terracotta",
                     wall="minecraft:orange_terracotta", partition="minecraft:white_terracotta", pitch=3))
    out.append(neon_bar())
    out.append(house("townhouse", "Townhouse", 10, 12, "minecraft:bricks", "dark_oak", "oak_planks"))
    out.append(house("family_house", "Family house", 14, 14, "minecraft:mud_bricks", "spruce", "birch_planks", beds=2))
    out.append(supermarket())
    out.append(villa())
    return out
