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
# Vanilla blocks where Minecraft already looks right (beds, bookshelves, plants, rugs, lights); models for the rest.
# Solid furniture gets barrier blocks so players can't walk through it; seats get an interaction entity (see SEATS).
F = 1.0
seats = []  # (x, y, z, yaw, seat height in blocks)

# model name -> seat spots in model units (x, z) and the seat height in model units
SEAT_SPOTS = {
    "sofa": ([(-2.67, 8.5), (8, 8.5), (18.67, 8.5)], 9.5),
    "armchair": ([(8, 8)], 9.5),
    "chair": ([(8, 8)], 8.8),
    "bar_stool": ([(8, 8)], 17.5),
    "office_chair": ([(8, 8)], 8.5),
    "bench": ([(0, 8), (16, 8)], 8.0),
    "bus_shelter": ([(4.5, 2.5)], 5.6),
}


def seat(model, x, y, z, yaw=0.0):
    """Shows a model and adds its seats."""
    from models import MODELS
    show(model, x, y, z, yaw)
    spots, h = SEAT_SPOTS[model]
    s = MODELS[model].scale
    a = math.radians(yaw)
    for mx, mz in spots:
        lx, lz = (mx - 8) / 16 * s, (mz - 8) / 16 * s
        seats.append((x + lx * math.cos(a) - lz * math.sin(a), y, z + lx * math.sin(a) + lz * math.cos(a), yaw, h / 16 * s))


def solid(*cells):
    for c in cells:
        put(*c, "minecraft:barrier")


# bedroom: a vanilla double bed (two beds side by side), bedside shelves with a lantern and a plant
for x in (5, 6):
    put(x, 1, 3, "minecraft:blue_bed[facing=north,part=head]")
    put(x, 1, 4, "minecraft:blue_bed[facing=north,part=foot]")
put(4, 1, 3, "minecraft:chiseled_bookshelf[facing=south,slot_0_occupied=true,slot_1_occupied=true,slot_3_occupied=true,slot_5_occupied=true]")
put(7, 1, 3, "minecraft:chiseled_bookshelf[facing=south,slot_1_occupied=true,slot_2_occupied=true,slot_4_occupied=true]")
put(4, 2, 3, "minecraft:lantern")
put(7, 2, 3, "minecraft:potted_azalea_bush")
fill(4, 1, 5, 7, 1, 6, "minecraft:light_blue_carpet")
show("wardrobe", 5.0, F, 9.5, 180)
solid((4, 1, 9), (5, 1, 9), (4, 2, 9), (5, 2, 9))
show("painting", 7.6, F + 1.0, 9.5, 180)
put(6, 5, 6, "minecraft:pearlescent_froglight")

# bathroom (north-east corner, x 16..18, z 3..7)
show("bathtub", 17.0, F, 3.5, 90)
solid((16, 1, 3), (17, 1, 3))
show("toilet", 18.5, F, 6.0, 90)
show("basin", 16.5, F, 7.5, 180)
show("washing_machine", 17.6, F, 7.5, 180)
solid((16, 1, 7), (17, 1, 7))
show("towel_rail", 16.5, F, 4.5, -90)
put(17, 1, 4, "minecraft:blue_carpet")
put(18, 1, 4, "minecraft:potted_fern")
put(17, 5, 5, "minecraft:pearlescent_froglight")

# kitchen along the north wall, island with stools
show("counter", 10.5, F, 3.5, 0)
show("counter_hob", 11.5, F, 3.5, 0)
show("counter_drawers", 12.5, F, 3.5, 0)
show("counter_sink", 13.5, F, 3.5, 0)
show("fridge", 14.5, F, 3.5, 0)
solid((10, 1, 3), (11, 1, 3), (12, 1, 3), (13, 1, 3), (14, 1, 3), (14, 2, 3))
for x in (10.5, 12.5, 13.5):
    show("wall_cabinet", x, F + 1.6, 3.5, 0)
show("microwave", 10.5, F + 1, 3.5, 0)
show("kettle", 12.6, F + 1, 3.6, 20)
show("counter_drawers", 11.5, F, 6.5, 180)
show("counter_drawers", 12.5, F, 6.5, 180)
solid((11, 1, 6), (12, 1, 6))
put(12, 2, 6, "minecraft:potted_fern")
seat("bar_stool", 11.5, F, 7.6, 180)
seat("bar_stool", 12.5, F, 7.6, 180)
put(12, 5, 5, "minecraft:pearlescent_froglight")

# dining
fill(11, 1, 10, 13, 1, 12, "minecraft:light_gray_carpet")
show("dining_table", 12.0, F, 11.0)
seat("chair", 12.0, F, 9.85, 0)
seat("chair", 12.0, F, 12.15, 180)
seat("chair", 10.85, F, 11.0, -90)
seat("chair", 13.15, F, 11.0, 90)
show("laptop", 11.8, F + 13.5 / 16, 10.9, 20)
put(12, 5, 11, "minecraft:pearlescent_froglight")

# living room
show("tv_stand", 3.5, F, 15.0, -90)
show("tv", 3.6, F + 8 / 16, 15.0, -90)
solid((3, 1, 14), (3, 1, 15))
fill(5, 1, 13, 9, 1, 17, "minecraft:white_carpet")
fill(6, 1, 14, 8, 1, 16, "minecraft:red_carpet")
show("coffee_table", 7.2, F, 15.0, 90)
seat("sofa", 10.0, F, 15.0, 90)
seat("armchair", 7.2, F, 12.7, 0)
seat("armchair", 7.2, F, 17.4, 180)
show("side_table", 10.0, F, 17.6)
put(3, 1, 12, "minecraft:potted_flowering_azalea_bush")
fill(3, 1, 17, 3, 2, 18, "minecraft:bookshelf")
show("painting", 5.5, F + 1.0, 11.5, 0)
put(7, 5, 15, "minecraft:pearlescent_froglight")

# work corner by the east window
show("desk", 18.5, F, 13.0, 90)
seat("office_chair", 17.4, F, 13.0, -90)
show("monitor", 18.55, F + 13 / 16, 13.0, 90)
show("desk_lamp", 18.5, F + 13 / 16, 11.9, 90)
put(18, 1, 18, "minecraft:potted_bamboo")
put(16, 5, 14, "minecraft:pearlescent_froglight")

# sideboard against the bathroom wall
show("tv_stand", 17.0, F, 9.5, 0)
solid((16, 1, 9), (17, 1, 9))
show("painting", 17.0, F + 1.1, 9.5, 0)

# hall by the front door
show("coat_rack", 11.6, F, 17.8)
show("shoe_cabinet", 8.5, F, 18.5, 180)
solid((8, 1, 18))
put(7, 1, 18, "minecraft:potted_cactus")

# curtains just inside the big windows (scale 1.5: the back is 0.75 blocks behind the entity)
for x in (3.0, 12.0, 17.6):  # none at 8.2: the shoe cabinet stands there
    show("curtain", x + 0.4, F, 18.25, 180)
for z in (11.0, 17.6):
    show("curtain", 18.25, F, z + 0.4, 90)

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
seat("bus_shelter", 43.0, 1.5, 35.5, 180)
show("trash_bin", 39.5, 1.5, 35.8, 0)
seat("bench", 42.5, F, 17.5, 0)
seat("bench", 43.5, F, 7.5, 180)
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
    # Item displays draw their model turned half a turn (Minecraft's item display renderer does that), so the
    # entity yaw is the model's yaw plus 180: then the model's front (+z) faces the way the scene says.
    for name, x, y, z, yaw, s in world_displays():
        c.append(f"summon minecraft:item_display {x:.4f} {y:.4f} {z:.4f} "
                 f"{{item:{{id:\"minecraft:paper\",count:1,components:{{\"minecraft:item_model\":\"realmcity:{name}\"}}}},"
                 f"item_display:\"none\",Rotation:[{(yaw + 180) % 360:.1f}f,0f],Tags:[\"rc_test\"],"
                 f"transformation:{{left_rotation:[0f,0f,0f,1f],right_rotation:[0f,0f,0f,1f],"
                 f"translation:[0f,{0.5 * s:.4f}f,0f],scale:[{s}f,{s}f,{s}f]}}}}")
    # seats: a click box as tall as the seat; the realmcity_seats datapack sits the player on it
    c.append("kill @e[type=interaction,tag=rc_seat]")
    for x, y, z, yaw, h in seats:
        c.append(f"summon minecraft:interaction {ox + x:.4f} {oy + y:.4f} {oz + z:.4f} "
                 f"{{width:0.7f,height:{h:.3f}f,response:1b,Rotation:[{yaw % 360:.1f}f,0f],Tags:[\"rc_seat\",\"rc_test\"]}}")
    sx, sy, sz = SPAWN
    c.append(f"setworldspawn {ox + int(sx)} {oy + int(sy)} {oz + int(sz)}")
    return c


def datapack(out_dir):
    """The realmcity_seats datapack: right-click a seat to sit, sneak to stand up."""
    import json
    files = {
        "pack.mcmeta": json.dumps({"pack": {"description": "Realm City seats", "min_format": 94, "max_format": 99}}, indent=1),
        "data/realmcity/advancement/sit.json": json.dumps({
            "criteria": {"sit": {"trigger": "minecraft:player_interacted_with_entity",
                                 "conditions": {"entity": [{"condition": "minecraft:entity_properties", "entity": "this",
                                                            "predicate": {"type": "minecraft:interaction"}}]}}},
            "rewards": {"function": "realmcity:sit"}}, indent=1),
        # as the player who clicked: find the seat that was just clicked (it carries interaction data)
        "data/realmcity/function/sit.mcfunction": "\n".join([
            "advancement revoke @s only realmcity:sit",
            "execute if predicate realmcity:riding run return 0",
            "tag @s add rc_sitter",
            "execute as @e[type=interaction,tag=rc_seat,distance=..8] if data entity @s interaction run function realmcity:seat_at with entity @s",
            "tag @s remove rc_sitter", ""]),
        # as the seat: a tiny invisible armour stand at seat height, the player rides it. A rider's feet sit 0.6
        # below the stand and the sitting pose lifts the body back up, so the stand goes at the top of the seat.
        "data/realmcity/function/seat_at.mcfunction": "\n".join([
            "data remove entity @s interaction",
            "data remove entity @s attack",
            "execute if entity @e[type=armor_stand,tag=rc_seat_stand,distance=..0.3] run return 0",
            "$execute at @s rotated as @s run summon minecraft:armor_stand ~ ~$(height) ~ {Tags:[\"rc_seat_stand\",\"rc_new\"],Invisible:1b,Marker:1b,NoGravity:1b,Small:1b,Invulnerable:1b,Silent:1b}",
            "ride @a[tag=rc_sitter,limit=1] mount @e[type=armor_stand,tag=rc_new,limit=1]",
            "tag @e[type=armor_stand,tag=rc_new] remove rc_new", ""]),
        "data/realmcity/function/tick.mcfunction": "\n".join([
            # (players are never saved in Passengers, so ask the predicate instead)
            "execute as @e[type=armor_stand,tag=rc_seat_stand] unless predicate realmcity:has_rider run kill @s", ""]),
        "data/realmcity/predicate/has_rider.json": json.dumps({"condition": "minecraft:entity_properties", "entity": "this",
                                                               "predicate": {"passenger": {}}}, indent=1),
        "data/realmcity/predicate/riding.json": json.dumps({"condition": "minecraft:entity_properties", "entity": "this",
                                                            "predicate": {"vehicle": {}}}, indent=1),
        "data/minecraft/tags/function/tick.json": json.dumps({"values": ["realmcity:tick"]}, indent=1),
    }
    for name, text in files.items():
        path = os.path.join(out_dir, name)
        os.makedirs(os.path.dirname(path), exist_ok=True)
        open(path, "w").write(text)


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
            if name in ("barrier", "lantern"):
                continue
            small = {"potted_azalea_bush": "azalea_top", "potted_flowering_azalea_bush": "flowering_azalea_top",
                     "potted_fern": "fern", "potted_bamboo": "bamboo_stalk", "potted_cactus": "cactus_side"}
            if name in small:  # pot and plant as two small cubes
                sc.cube(x + 0.3, y, z + 0.3, "minecraft:block/flower_pot", 0.4, 0.4, 0.4)
                sc.cube(x + 0.25, y + 0.4, z + 0.25, "minecraft:block/" + small[name], 0.5, 0.5, 0.5)
                continue
            if name.endswith("_carpet"):
                sc.cube(x, y, z, "minecraft:block/" + name.replace("_carpet", "_wool"), sy=1 / 16)
                continue
            if name.endswith("_bed"):
                sc.cube(x, y, z, "minecraft:block/" + ("white_wool" if "part=head" in b else name.replace("_bed", "_wool")), sy=9 / 16)
                continue
            if name == "chiseled_bookshelf":
                name = "chiseled_bookshelf_occupied"
            if name == "pearlescent_froglight":
                name = "pearlescent_froglight_top"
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
            if not _exposed(x, y, z) and name != "pearlescent_froglight_top":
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
        if b is None or "slab" in b or "carpet" in b or "barrier" in b or "bed" in b or "potted" in b or "lantern" in b or "glass" in b or "leaves" in b or "light" in b or "door" in b or b == "minecraft:air":
            return True
    return False


if __name__ == "__main__":
    if sys.argv[1] == "datapack":
        datapack(sys.argv[2])
    elif sys.argv[1] == "commands":
        cs = commands()
        open(sys.argv[2], "w").write("\n".join(cs) + "\n")
        print(len(cs), "commands")
    else:
        render(sys.argv[2])
