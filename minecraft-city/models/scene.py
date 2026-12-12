"""The Realm City test set: one street corner with a three-storey building whose ground floor is a furnished flat.

    python3 scene.py commands OUT.txt        server console commands that build it (Paper / vanilla)
    python3 scene.py render OUT_DIR          preview pictures

Everything is laid out in a 48 x 48 square; ORIGIN is its north-west corner at ground level (y 0 = the ground block,
y 1 = the first block above it). Two 9-wide roads cross at x/z 24..32 with 4-wide pavements.
"""
import math, os, sys

ORIGIN = (-600, 67, 860)
N = 48
ROAD = range(24, 33)
WALK = list(range(20, 24)) + list(range(33, 37))

blocks = {}   # (x, y, z) -> block state
displays = []  # (model, x, y, z, yaw) in local block coordinates, model bottom centre


def put(x, y, z, b):
    blocks[(x, y, z)] = b


def fill(x0, y0, z0, x1, y1, z1, b):
    for x in range(min(x0, x1), max(x0, x1) + 1):
        for y in range(min(y0, y1), max(y0, y1) + 1):
            for z in range(min(z0, z1), max(z0, z1) + 1):
                put(x, y, z, b)


def show(model, x, y, z, yaw=0.0):
    displays.append((model, x, y, z, yaw))


# ------------------------------------------------------------------------------------------------ ground and roads
for x in range(N):
    for z in range(N):
        on_road = x in ROAD or z in ROAD
        on_walk = (x in WALK or z in WALK) and not on_road
        if on_road:
            put(x, 0, z, "minecraft:gray_concrete")
        elif on_walk:
            put(x, 0, z, "minecraft:stone")
            put(x, 1, z, "minecraft:smooth_stone_slab[type=bottom]")
        else:
            put(x, 0, z, "minecraft:grass_block")
# centre lines (not across the junction) and zebra crossings
for i in range(N):
    if i not in ROAD:
        put(i, 0, 28, "minecraft:yellow_concrete")
        put(28, 0, i, "minecraft:yellow_concrete")
for a in list(range(20, 24)) + list(range(33, 37)):
    for b in ROAD:
        if b % 2 == 0:
            put(a, 0, b, "minecraft:white_concrete")  # crossing over the east-west road
            put(b, 0, a, "minecraft:white_concrete")  # crossing over the north-south road
# car park (south-east)
for x in range(37, N):
    for z in range(37, N):
        put(x, 0, z, "minecraft:gray_concrete")
for x in (39, 42, 45):
    for z in range(40, 45):
        put(x, 0, z, "minecraft:white_concrete")


def tree(x, z, h=4):
    for y in range(1, h + 1):
        put(x, y, z, "minecraft:oak_log")
    for dy, r in ((h - 1, 2), (h, 2), (h + 1, 1)):
        for dx in range(-r, r + 1):
            for dz in range(-r, r + 1):
                if (dx, dz) != (0, 0) or dy > h:
                    if not (abs(dx) == r and abs(dz) == r):
                        put(x + dx, dy, z + dz, "minecraft:oak_leaves[persistent=true]")
    put(x, h + 2, z, "minecraft:oak_leaves[persistent=true]")


# park in the north-east lot, trees to the south-west
for x, z in ((40, 5), (45, 11), (41, 14)):
    tree(x, z)
for x, z in ((5, 41), (12, 44), (16, 40)):
    tree(x, z)
# street trees in pavement pits
for x, z in ((35, 6), (35, 14), (6, 35), (14, 35)):
    put(x, 0, z, "minecraft:grass_block")
    put(x, 1, z, "minecraft:air")
    tree(x, z, 3)

# ------------------------------------------------------------------------------------------------ the building
B0, B1 = 2, 19          # outer walls on x and z
F1, F2, F3, ROOF = 1, 6, 11, 16  # floor levels (y of the floor's top block is level - 1)
WALL, TRIM = "minecraft:white_concrete", "minecraft:light_gray_concrete"

for y in range(1, ROOF + 2):
    for x in range(B0, B1 + 1):
        for z in range(B0, B1 + 1):
            edge = x in (B0, B1) or z in (B0, B1)
            corner = x in (B0, B1) and z in (B0, B1)
            if y in (F2 - 1, F3 - 1, ROOF - 1):
                put(x, y, z, TRIM if edge else "minecraft:smooth_stone")  # floor slabs
            elif y == ROOF + 1:
                if edge:
                    put(x, y, z, TRIM)  # parapet
            elif y == ROOF:
                if edge:
                    put(x, y, z, TRIM)
            elif edge:
                put(x, y, z, TRIM if corner else WALL)
# ground floor: wood floor inside
fill(B0 + 1, 0, B0 + 1, B1 - 1, 0, B1 - 1, "minecraft:birch_planks")
# ground-floor windows: big glass to both streets, smaller at the back
for x in list(range(3, 9)) + list(range(12, 19)):
    for y in (2, 3, 4):
        put(x, y, B1, "minecraft:glass")
for z in list(range(3, 10)) + list(range(11, 19)):
    for y in (2, 3, 4):
        put(B1, y, z, "minecraft:glass")
for a in (5, 6, 13, 14):
    for y in (2, 3, 4):
        put(a, y, B0, "minecraft:glass")
        put(B0, y, a, "minecraft:glass")
# front door on the south side
put(10, 1, B1, "minecraft:dark_oak_door[facing=south,half=lower,hinge=left]")
put(10, 2, B1, "minecraft:dark_oak_door[facing=south,half=upper,hinge=left]")
for x in (9, 10, 11):
    put(x, 3, B1, "minecraft:glass")
    put(x, 4, B1, "minecraft:glass")
put(10, 0, B1 + 1, "minecraft:stone")  # step to the pavement
put(10, 1, B1 + 1, "minecraft:smooth_stone_slab[type=bottom]")
# upper floors: dark glass windows in pairs
for fy in (F2, F3):
    for a in (4, 5, 8, 9, 12, 13, 16, 17):
        for y in (fy + 1, fy + 2):
            for pos in ((a, y, B0), (a, y, B1), (B0, y, a), (B1, y, a)):
                put(*pos, "minecraft:gray_stained_glass")
# bedroom walls (north-west corner): x 3..8, z 3..9, door at x 9 z 8
for z in range(3, 10):
    for y in (1, 2, 3, 4):
        put(9, y, z, WALL)
for x in range(3, 10):
    for y in (1, 2, 3, 4):
        put(x, y, 10, WALL)
for z in range(3, 9):
    for y in (1, 2, 3, 4):
        put(15, y, z, WALL)
for x in range(15, 19):
    for y in (1, 2, 3, 4):
        put(x, y, 8, WALL)
put(15, 1, 6, "minecraft:birch_door[facing=west,half=lower,hinge=left]")
put(15, 2, 6, "minecraft:birch_door[facing=west,half=upper,hinge=left]")
put(9, 1, 8, "minecraft:birch_door[facing=east,half=lower,hinge=right]")
put(9, 2, 8, "minecraft:birch_door[facing=east,half=upper,hinge=right]")

# ------------------------------------------------------------------------------------------------ the flat (y 1 = floor level)
F = 1.0
# bedroom
show("painting", 7.6, F + 1.0, 9.5, 180)
show("painting", 5.5, F + 1.0, 11.5, 0)
show("double_bed", 6.0, F, 3.0 + 12 / 16, 0)
show("bedside_table", 4.5, F, 3.5, 0)
show("bedside_table", 7.5, F, 3.5, 0)
show("table_lamp", 4.5, F + 10 / 16, 3.6, 0)
show("table_lamp", 7.5, F + 10 / 16, 3.6, 0)
show("wardrobe", 5.0, F, 9.5, 180)
show("ceiling_light", 6.0, 4.0, 6.0)
# bathroom (north-east corner, x 16..18, z 3..7)
show("bathtub", 17.0, F, 3.5, 90)
show("toilet", 18.5, F, 6.0, 90)
show("basin", 16.5, F, 7.5 + 0.5, 180)
show("washing_machine", 17.6, F, 7.5, 180)
show("towel_rail", 15.2, F, 4.5, -90)
show("ceiling_light", 17.0, 4.0, 5.5)
# kitchen along the north wall, island, stools
show("counter", 10.5, F, 3.5, 0)
show("counter_hob", 11.5, F, 3.5, 0)
show("counter_drawers", 12.5, F, 3.5, 0)
show("counter_sink", 13.5, F, 3.5, 0)
show("fridge", 14.5, F, 3.5, 0)
for x in (10.5, 12.5, 13.5):
    show("wall_cabinet", x, F + 1.6, 3.5, 0)
show("microwave", 10.5, F + 15 / 16, 3.5, 0)
show("kettle", 12.6, F + 15 / 16, 3.6, 20)
show("toaster", 12.2, F + 15 / 16, 3.5, 0)
show("counter_drawers", 11.5, F, 6.5, 180)
show("counter_drawers", 12.5, F, 6.5, 180)
show("fruit_bowl", 12.0, F + 15 / 16, 6.5)
show("bar_stool", 11.5, F, 7.6)
show("bar_stool", 12.5, F, 7.6)
show("ceiling_light", 12.0, 4.0, 5.0)
show("plant_small", 10.3, F + 15 / 16, 6.6)
# dining
show("rug", 12.0, F, 11.0, 0)
show("dining_table", 12.0, F, 11.0)
show("chair", 12.0, F, 9.85, 0)
show("chair", 12.0, F, 12.15, 180)
show("chair", 10.85, F, 11.0, -90)
show("chair", 13.15, F, 11.0, 90)
show("laptop", 11.8, F + 13.5 / 16, 10.9, 20)
show("ceiling_light", 12.0, 4.0, 11.0)
# living room
show("tv_stand", 3.5, F, 15.0, -90)
show("tv", 3.6, F + 8 / 16, 15.0, -90)
show("rug", 7.3, F, 15.0, 90)
show("coffee_table", 7.2, F, 15.0, 90)
show("sofa", 10.0, F, 15.0, 90)
show("armchair", 7.2, F, 12.7, 0)
show("armchair", 7.2, F, 17.4, 180)
show("side_table", 10.0, F, 17.6)
show("table_lamp", 10.0, F + 11 / 16, 17.6)
show("floor_lamp", 10.0, F, 12.3)
show("plant_big", 3.6, F, 12.0)
show("bookshelf", 2.875 + 0.5, F, 17.5, -90)
show("ceiling_light", 7.5, 4.0, 15.0)
# work corner by the east window
show("desk", 18.5, F, 13.0, 90)
show("office_chair", 17.4, F, 13.0, -90)
show("monitor", 18.55, F + 13 / 16, 13.0, 90)
show("desk_lamp", 18.5, F + 13 / 16, 11.9, 90)
show("plant_small", 18.5, F + 13 / 16, 14.3)
show("plant_big", 17.5, F, 17.5)
# sideboard against the bathroom wall
show("tv_stand", 17.0, F, 9.5, 0)
show("plant_small", 16.0, F + 8 / 16, 9.6)
show("fruit_bowl", 17.8, F + 8 / 16, 9.6)
show("painting", 17.0, F + 1.1, 9.5, 0)
# hall by the front door
show("coat_rack", 11.6, F, 17.8)
show("shoe_cabinet", 8.5, F, 18.5, 180)
# curtains inside the big windows
for x in (3.0, 8.2, 12.0, 17.6):
    show("curtain", x + 0.4, F, 18.9, 180)
for z in (11.0, 17.6):
    show("curtain", 18.9, F, z + 0.4, 90)
# light inside (light blocks are invisible)
for x, y, z, lv in ((6, 3, 6, 13), (12, 3, 5, 13), (17, 3, 5, 12), (12, 3, 11, 13), (7, 3, 15, 13), (10, 2, 12, 11), (10, 2, 17, 10), (4, 2, 4, 10), (8, 2, 4, 10), (17, 2, 12, 10)):
    put(x, y, z, f"minecraft:light[level={lv}]")

# ------------------------------------------------------------------------------------------------ the street
show("street_lamp", 21.5, 1.5, 10.5, -90)
show("street_lamp", 34.5, 1.5, 15.5, 90)
show("street_lamp", 10.5, 1.5, 21.5, 0)
show("street_lamp", 40.5, 1.5, 34.5, 180)
for x, y, z in ((23, 5, 10), (32, 5, 15), (10, 5, 23), (40, 5, 32)):
    put(x, y, z, "minecraft:light[level=15]")
show("traffic_light", 22.5, 1.5, 22.5, 0)
show("traffic_light", 34.5, 1.5, 34.5, 180)
show("sign_post", 34.5, 1.5, 22.5, 90)
show("hydrant", 21.5, 1.5, 17.5, 0)
show("mailbox", 13.5, 1.5, 21.0, 0)
show("trash_bin", 8.5, 1.5, 21.0, 0)
show("bus_shelter", 43.0, 1.5, 35.5, 180)
show("trash_bin", 39.5, 1.5, 35.8, 0)
show("bench", 42.5, F, 17.5, 0)
show("bench", 43.5, F, 7.5, 180)
for z in (8.5, 10.5, 12.5):
    show("traffic_cone", 25.5, F, z)
show("billboard", 10.0, float(ROOF), 15.5, 0)
# cars: one heading east, one waiting at the lights heading south, one parked
CARS = [("car_saloon_blue", 9.0, F, 30.8, -90), ("car_saloon_white", 25.9, F, 15.0, 0), ("car_saloon_red", 42.0, F, 42.0, 90)]
for c in CARS:
    show(*c)

SPAWN = (16.5, 1.5, 35.5)


# ------------------------------------------------------------------------------------------------ output

def world_displays():
    """Every display entity: (item model, world x, y, z, yaw, scale). Cars get their four wheels."""
    from models import MODELS, WHEELS
    out = []
    ox, oy, oz = ORIGIN
    for name, x, y, z, yaw in displays:
        m = MODELS[name]
        s = m.scale
        wx, wy, wz = ox + x, oy + y - m.base / 16 * s, oz + z
        out.append((name, wx, wy, wz, yaw, s))
        if name.startswith("car_saloon"):
            w = MODELS["car_wheel"]
            a = math.radians(yaw)
            for px, py, pz in WHEELS:
                lx, lz = (px - 8) / 16 * s, (pz - 8) / 16 * s
                dx, dz = lx * math.cos(a) - lz * math.sin(a), lx * math.sin(a) + lz * math.cos(a)
                out.append(("car_wheel", wx + dx, oy + y + py / 16 * s - 8 / 16 * s, wz + dz, yaw, s))
    return out


def commands():
    ox, oy, oz = ORIGIN
    c = [f"forceload add {ox - 16} {oz - 16} {ox + N + 16} {oz + N + 16}",
         f"kill @e[type=item_display,tag=rc_test]"]
    for y0 in range(1, 40, 8):  # clear the air above the square
        c.append(f"fill {ox} {oy + y0} {oz} {ox + N - 1} {oy + y0 + 7} {oz + N - 1} minecraft:air")
    c.append(f"fill {ox} {oy - 4} {oz} {ox + N - 1} {oy - 1} {oz + N - 1} minecraft:dirt")
    # doors and the like go last so they have support
    order = sorted(blocks.items(), key=lambda kv: (kv[0][1], "door" in kv[1]))
    for (x, y, z), b in order:
        if b != "minecraft:air":
            c.append(f"setblock {ox + x} {oy + y} {oz + z} {b}")
        else:
            c.append(f"setblock {ox + x} {oy + y} {oz + z} minecraft:air")
    for name, x, y, z, yaw, s in world_displays():
        c.append(f"summon minecraft:item_display {x:.4f} {y:.4f} {z:.4f} "
                 f"{{item:{{id:\"minecraft:paper\",count:1,components:{{\"minecraft:item_model\":\"realmcity:{name}\"}}}},"
                 f"item_display:\"none\",Rotation:[{yaw:.1f}f,0f],Tags:[\"rc_test\"],"
                 f"transformation:{{left_rotation:[0f,0f,0f,1f],right_rotation:[0f,0f,0f,1f],"
                 f"translation:[0f,{0.5 * s:.4f}f,0f],scale:[{s}f,{s}f,{s}f]}}}}")
    sx, sy, sz = SPAWN
    c.append(f"setworldspawn {ox + int(sx)} {oy + int(sy)} {oz + int(sz)}")
    return c


def render(out_dir):
    from preview import scene, place
    os.makedirs(out_dir, exist_ok=True)
    VAN = {"minecraft:smooth_stone_slab[type=bottom]": ("smooth_stone", 0.5)}
    shots = {
        "corner": ((52, 22, 58), (18, 4, 20), 50),
        "street": ((30, 3.2, 46), (18, 3, 24), 60),
        "flat": ((14, 16, 22), (10, 0, 11), 60),
        "kitchen": ((11, 2.6, 13), (15, 1.5, 4), 70),
        "living": ((15, 2.6, 13), (5, 1.4, 15), 70),
    }
    for shot, (eye, tgt, fov) in shots.items():
        sc = scene()
        cut = shot in ("flat",)
        inside = shot in ("kitchen", "living")
        for (x, y, z), b in blocks.items():
            if b.startswith("minecraft:light") or b == "minecraft:air":
                continue
            if cut and y >= 5 and B0 <= x <= B1 and B0 <= z <= B1:
                continue  # look into the flat from above
            if inside and y >= 5 and B0 <= x <= B1 and B0 <= z <= B1:
                continue
            name = b.split("[")[0].split(":")[1]
            h = 1.0
            if name.endswith("_slab"):
                name, h = "smooth_stone", 0.5
            if "door" in name:
                name = name.replace("_door", "_planks")
            if name.endswith("leaves"):
                name = "oak_leaves"
            if name == "grass_block":
                name = "grass_block_top"
            if name == "oak_log":
                name = "oak_log"
            if not _exposed(x, y, z):
                continue
            sc.cube(x, y, z, "minecraft:block/" + name, sy=h)
        for name, x, y, z, yaw in displays:
            if (cut or inside) and y >= 5 and B0 <= x <= B1 and B0 <= z <= B1:
                continue
            place(sc, name, x, y, z, yaw)
        sc.render(eye, tgt, (1100, 680), fov=fov).save(os.path.join(out_dir, f"scene_{shot}.png"))
        print(shot)


def _exposed(x, y, z):
    for d in ((1, 0, 0), (-1, 0, 0), (0, 1, 0), (0, -1, 0), (0, 0, 1), (0, 0, -1)):
        b = blocks.get((x + d[0], y + d[1], z + d[2]))
        if b is None or "slab" in b or "glass" in b or "leaves" in b or "light" in b or "door" in b or b == "minecraft:air":
            return True
    return False


if __name__ == "__main__":
    if sys.argv[1] == "commands":
        cs = commands()
        open(sys.argv[2], "w").write("\n".join(cs) + "\n")
        print(len(cs), "commands")
    else:
        render(sys.argv[2])
