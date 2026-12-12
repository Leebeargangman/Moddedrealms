# Realm City models

Every Realm City model is our own: cuboids written in code (`models.py`) with textures drawn in code
(`textures.py`), so they can be changed, recoloured or redrawn at any time. Nothing is bought or copied.

The test set: one saloon car (body plus four wheels, three colours), the furniture for one flat (living room,
kitchen, dining, bedroom, bathroom, work corner) and the props for one street corner. 57 models, 88 textures,
a 176 KB resource pack.

![street corner](previews/corner.png)
![the flat](previews/flat.png)
![inside](previews/inside.png)
![car](previews/car.png)

## Files

| File | What it does |
| --- | --- |
| `citykit.py` | The model toolkit: cuboids, Minecraft model JSON, and a small renderer for preview pictures |
| `textures.py` | Every texture, drawn with Pillow (car paint and panels, glass, wood, fabric, screens, signs, posters) |
| `models.py` | Every model. Units are 1/16 block, (8, 0, 8) is the bottom centre, +z is the front |
| `build_pack.py` | Builds `hosted/realmcity-<sha>.zip`: item models `realmcity:<name>` and their textures |
| `scene.py` | The test set as a street corner: server commands that build it, and preview pictures |
| `preview.py`, `views.py`, `montage.py` | Preview pictures of single models or groups |

```bash
python3 build_pack.py                         # the resource pack
python3 scene.py commands testset.txt         # console commands that build the corner (Paper or vanilla)
VANILLA_TEX=<path to Minecraft's block textures> python3 scene.py render previews/
```

## How a model is shown

Each model is an item model. A plugin (or the commands from `scene.py`) shows it with an item display holding
paper with the `minecraft:item_model` component set to `realmcity:<name>`, display transform `none`, scale
`Model.scale` and translation `0.5 × scale` up, so the model's bottom centre sits on the entity's position. Yaw 0
faces +z, as with Box's models.

One item model must fit inside -16..32 units, about 3 blocks at scale 1, so big things use a larger display
scale: the car and curtains 1.5, lamps, traffic lights, signs and the bus shelter 2, the billboard 3. The car is
a body plus four wheel models, so a plugin can spin and steer the wheels.

Minecraft 1.21.11 allows element rotation at any angle and `light_emission` per element; the windscreens,
chair backs and laptop screens use the first, headlights, screens, lamps and signs the second (they glow but do
not light the room, so the scene adds invisible light blocks next to them).

## Still to do

- Bedrock players need simpler versions (Box's approach: block displays or armor stands).
- The preview renderer skips Minecraft's biome tint, so grass and leaves look grey in the pictures only.
- A plugin to place, rotate and pick up furniture, and to drive the cars.
