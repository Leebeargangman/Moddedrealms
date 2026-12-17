# Realm City models

Every Realm City model is our own: cuboids written in code (`models.py`) with textures drawn in code
(`textures.py`), so they can be changed, recoloured or redrawn at any time. Nothing is bought or copied.

The pack includes the city fleet, furniture for a flat, street props and car sounds.
The saloon and its original parts still work with the 1.15 plugin.

## Vehicles (1.16)

![Fleet on one-block paving with 3.5-block lanes](previews/vehicles.png)
![Open doors and seat anchors at a common scale](previews/seats.png)

`vehicles.py` adds the fleet to the pack through `catalog.py`. Run `python3 fleet_preview.py` for both sheets.
After building, run `python3 check_fleet.py hosted/realmcity-<hash>.zip` to check the catalog and packed parts.

Read `furniture.json` → `vehicles` by ID. Keep the legacy `car` section for engines and older saves.

- Replace the literal `<colour>` in `body` with a value from that vehicle's `colours`. As before, append
  `_<colour>` to each door's `model`. Use `wheel_model` and `steering.model` verbatim. The three
  `police_*` bodies include their own light bars. Skip the separate saloon kit on them.
- `size` is length, body width (excluding mirrors), height in blocks. All other dimensions and positions
  use that vehicle's model units. Apply its `scale` to every display. Convert positions from (8, 0, 8)
  using `scale / 16`, with +x left and +z forward. Door hinges are [x, z] at ground level.
  `swing` is signed yaw in degrees, already multiplied by `side`.
- Wheel centres are rear first, front last. Steer the last half. Two-wheelers have two centres,
  no doors, fixed handlebars and null steering. Interact with the body to mount. Seat 0 drives.
  On the bus, the right entry serves seats 1–8. Allocate the first free passenger seat there.
- `electric` means no combustion engine audio or exhaust. Other engines use the original sound keys.
  `parts` follows door order.

## Vehicle damage (1.17)

![Wrecks, detached doors and handheld device](previews/wrecks.png)

`damage.py` builds the variants alongside the fleet. Run `python3 wreck_preview.py` to render this sheet.

- Swap only the body for `vehicles[id].damaged` with `<colour>` replaced as usual.
  Keep the scale, wheels, steering and any attached doors. The 1.16 Java loader skips
  `vehicles.saloon` in favour of `car`, so use `veh_saloon_<colour>_wrecked` for that layout.
  The old black and white police vans use `car_van_<colour>_wrecked`. Hide separate police kits on wrecks.
- For detached part i, remove the hinged display and use `doors[i].model + "_" + colour + "_loose"`
  for the debris. For example, `car_door_fl_red_loose` is the red saloon driver's door.
  These models lie flat, paint up. Use the body display settings and vehicle scale at the road surface,
  with yaw only. The origin is the centre of the debris, not the hinge. Two-wheelers have no door parts.
- The handheld item uses `minecraft:item_model="realmcity:hacking_device"`. It has its own menu and
  first-person transforms and stays out of the furniture menu.

## Bus service (1.18)

![Numbered route boards and stops, shelter map and travel card](previews/transit.png)

Run `python3 transit_preview.py` to render the sheet. `transit.py` adds ten item models outside the
furniture menu. Use the `realmcity:` namespace, display transform `none`, bottom anchoring and yaw + 180°
as for the bus body. Routes 1–4 use amber, mint, coral and violet. Each has a large numeral as well.

| Model | Scale | Position |
| --- | --- | --- |
| `bus_board_1` through `bus_board_4` | 2.375 | Match the body exactly, including teleport duration. Layout point [8, 0, 8], zero offset. The panel itself sits above the windscreen, covering the default CITY BUS label. |
| `bus_stop_sign_1` through `bus_stop_sign_4` | 1.5 | Pole base at pavement level, three blocks tall, readable from both sides. The preview puts it 2.2 blocks to the left as viewed from the street and 0.3 forward of the shelter centre. |
| `bus_map` | 2 | On the rear glass of `bus_shelter`, same yaw. Shelter point [15.5, 8, 1] or local block offset [+0.9375, +1, -0.875], rotated with the shelter. Generic diagram only, no stop names or times. |
| `travel_card` | 1 | Use the item model directly for the day pass in hand or in the phone menu. |

Play `realmcity:bus.door_open` and `realmcity:bus.door_close` at the entrance (16 blocks).
The single stop request ding is `realmcity:bus.bell` and the two-note announcement is
`realmcity:bus.next_stop` (12 blocks each). All four are single plays with English subtitles.

## Autopilot and navigation (1.19)

![Driver view, dashboard states, Phone 2, uniform textures and navigation cues](previews/navigation.png)

Run `python3 navigation_preview.py` to render this sheet. Like the bus boards, these items stay
outside the furniture menu. All IDs below use the `realmcity:` namespace.

- On the electric car, use one of `autopilot_screen_off`, `autopilot_screen_on` and
  `autopilot_screen_arrive`. Swap the item on the same display and hide it on wrecks.
  Copy the body transform (layout point **[8, 0, 8]**, zero offset, scale **1.5**, bottom anchored,
  transform `none`, yaw + 180°, teleport duration 2). The lit face points toward the seats at
  [5.54, 10.36, 17.32] in the mesh. No second offset or turn is needed.
- Set the upgraded phone's item model to `phone2` at normal scale. The map on the case is decorative.
  Apply font `realmcity:gps` to just the symbol in the live directions. The 11-pixel white glyphs
  take the text colour. Keep the distance and street name in the usual font.
- Use `autopilot.on` for engagement, `autopilot.off` for taking control, `autopilot.arrive` at the
  destination and `gps.turn` before a turn. Play once for the driver at pitch 1. Each has an
  English subtitle and 8-block attenuation.
- For the uniforms, set both `minecraft:item_model` (inventory icon) and the `asset_id` in
  `minecraft:equippable` (worn layer) to the same namespaced ID at normal scale.
  Use `realmcity:bus_driver_cap` in slot `head` and `realmcity:tow_vest` in slot `chest`.
  The cap is a textured helmet layer with a flat band. Both leave skin and sleeves visible.

| Straight | Left | Right | Slight left | Slight right | U-turn | Arrive |
| --- | --- | --- | --- | --- | --- | --- |
| U+E100 | U+E101 | U+E102 | U+E103 | U+E104 | U+E105 | U+E106 |

## Traffic signals and tickets (1.19)

![Pole and arm above a crossing, the four lamp states, pedestrian symbols and ticket](previews/signals.png)

Run `python3 signals_preview.py` to render this sheet. Use one item display per post, swapping
its paper's `minecraft:item_model` when the state changes. The old two-way `traffic_light` in
the furniture menu stays static. These new IDs use the `realmcity:` namespace.

Place the display at the pavement surface. All three posts use transform `none`, scale **2**,
translation **[0, 3, 0]** (base at model [8, -16, 8]). Aim local +Z towards approaching traffic
or pedestrians. Set entity yaw to that facing yaw + 180°. Rotate the offsets below by the facing
yaw. For traffic travelling north, the lamp faces south, entity yaw is 180° and the arm extends
west from the east kerb.

| Item model | Centre of lit face in blocks from base [x, y, z] |
| --- | --- |
| `traffic_light_<state>` | [0, 3.75, 0.5] |
| `traffic_light_arm_<state>` | [-2.5, 4.75, 0.5], 3.625 blocks clear below the head |
| `ped_signal_walk`, `ped_signal_stop` | [0, 2.5, 0.5] |

Use `red`, `amber`, `green` or `off` for either road light. The table gives the middle (amber)
lens. Red is 0.6875 higher, green 0.6875 lower. Only the active lens or pedestrian symbol emits light.

Give the driver paper with item model `realmcity:ticket` at normal scale. The receipt artwork
is generic so the offence, fine and points can go in the item lore. Play `realmcity:police.ticket`
once at pitch 1 on issue (printer feed and cut, 8-block attenuation, English subtitle).

## Insurance (1.20)

Use paper with item model `realmcity:insurance_card` for both the phone button and the player's
certificate, like the bus pass. Give one per car and put the car ID and cover type in the lore.
On approval, play `realmcity:insurance.claim` once to the claimant at pitch 1. The rising chime
lasts 0.73 seconds and has the English subtitle “Insurance claim approved”.

## City scenes

Models are only for what vanilla can't do well: sofas and chairs, kitchens, screens, bathrooms, cars and street
props. Beds, bookshelves, plants in pots, rugs (carpet) and lights (froglights in the ceiling) are vanilla blocks,
because they already look right in Minecraft. Kitchen counters are exactly one block tall so vanilla blocks and
small models sit flush on top.

![street corner](previews/corner.png)
![the flat](previews/flat.png)
![inside](previews/inside.png)
![kitchen](previews/kitchen.png)
![car](previews/car.png)

## Files

| File | What it does |
| --- | --- |
| `citykit.py` | The model toolkit: cuboids, Minecraft model JSON, and a small renderer for preview pictures |
| `textures.py` | Every texture, drawn with Pillow (car paint and panels, glass, wood, fabric, screens, signs, posters) |
| `models.py` | Base models. Units are 1/16 block, (8, 0, 8) is the bottom centre, +z is the front |
| `build_pack.py` | Builds `hosted/realmcity-<sha>.zip`: item models `realmcity:<name>`, their textures and the sounds; also writes the plugin's `furniture.json` |
| `sounds.py` | Every car sound, made in code: the engine at nine rpm bands on and off the throttle, start, stop, doors, horn, tyre squeal, crash, lock |
| `catalog.py` | `furniture.json` for the plugin: each model's scale, size and seats, the furniture menu, the car layout (doors, seats, wheels, steering wheel) |
| `scene.py` | The test set as a street corner: server commands that build it, and preview pictures |
| `designs.py` | The plugin's starter designs (café, restaurant, shop, home) as design files in `../plugin/src/main/resources/starter` |
| `preview.py`, `views.py`, `montage.py` | Preview pictures of single models or groups |

```bash
python3 build_pack.py                         # the resource pack
python3 scene.py commands testset.txt         # console commands that build the corner (Paper or vanilla)
VANILLA_TEX=<path to Minecraft's block textures> python3 scene.py render previews/
```

## How a model is shown

Each model is an item model. A plugin (or the commands from `scene.py`) shows it with an item display holding
paper with the `minecraft:item_model` component set to `realmcity:<name>`, display transform `none`, scale
`Model.scale` and translation `0.5 × scale` up, so the model's bottom centre sits on the entity's position.

Facing: a model's front is +z. Minecraft draws an item display's model turned half a turn, so the entity's yaw
must be the yaw you want **plus 180**: entity yaw 180 shows the front facing south (+z). `scene.py` adds the 180.

## Seats and solid furniture

Furniture you can sit on (sofas, armchairs, chairs, stools, the office chair, benches, the bus shelter) gets an
invisible interaction entity as tall as the seat. `python3 scene.py datapack DIR` writes the `realmcity_seats`
datapack: right-clicking a seat puts the player on a tiny invisible armour stand at seat height, sneaking stands
them up and the stand is removed. Tested on Paper 1.21.11 with a bot: it sits at the right height and stands up on
sneak. The city plugin does the same in Java; the datapack is only for the test world without the plugin.

Big furniture that players shouldn't walk through (counters, the fridge, wardrobe, bath, TV unit) has invisible
barrier blocks inside it.

## The car

![car](previews/car.png)

The car is several models so the plugin can move the parts: `car_saloon_<colour>` (body, cabin, seats, dashboard,
see-through glass), `car_door_fl/fr/rl/rr_<colour>` (drawn with the hinge at the model's centre, so turning the
display swings the door), `car_wheel` and `car_steering`. `CAR` in `models.py` says where each part sits; seated
players' heads clear the roof. The plugin reads it from `furniture.json`.

## Sounds

`sounds.py` builds every car sound with numpy (no recordings). There are five engines (`ENGINES`: four-cylinder,
three-cylinder, V8, diesel with injector clatter, flat-six); each differs in which engine orders lead, its exhaust
and body resonances, and its rev range. Each engine is modelled on a four-stroke:
the harmonics of the engine speed (the firing note, R/30 Hz at R rpm, leads; the half orders that make a
burble are kept quiet), shaped by a few broad exhaust and body resonances, plus an exhaust rush that rises with load.
Each band keeps the set of harmonic phases (out of twelve tried) that pulses least, so it hums rather than puffs. Nine bands per engine from idle to the red line, on and off the
throttle, each about 0.6 s (a whole number of engine cycles, so pieces join cleanly) with soft ends; the plugin plays the nearest band pitched to the exact rpm and overlaps
the pieces.

One item model must fit inside -16..32 units, about 3 blocks at scale 1, so big things use a larger display
scale: the car and curtains 1.5, lamps, traffic lights, signs and the bus shelter 2, the billboard 3. The car is
a body plus four wheel models, so a plugin can spin and steer the wheels.

Minecraft 1.21.11 allows element rotation at any angle and `light_emission` per element; the windscreens,
chair backs and laptop screens use the first, headlights, screens, lamps and signs the second (they glow but do
not light the room, so the scene adds invisible light blocks next to them).

## Still to do

- Bedrock players need simpler versions (Box's approach: block displays or armor stands).
- The preview renderer skips Minecraft's biome tint, so grass and leaves look grey in the pictures only.
- The plugin (`../plugin`) places, turns and picks up furniture in the design editor and drives the cars; how the
  moving parts look in a real client and how the sounds sound haven't been checked by a person yet.
