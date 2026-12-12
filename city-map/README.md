# Realm City map

The terrain for Realm City: 7000 × 7000 blocks with two large continents across a strait, four medium islands
(North, South, Strait and Far Isle), mountains on the outer coasts, four rivers, and a flat downtown at Y 68 where
the west continent's main river meets the strait. Block 0,0 is the middle of the map; downtown is at -550, 950.

![sketch](sketch.png)

Nothing is hand-painted: `make_map.py` describes the whole map in world blocks (discs for the land, bays, rivers,
the city), so the sketch and the full-size heightmap always agree.

## Rebuilding the world

Needs Python 3 with numpy and Pillow, and WorldPainter 2.27+ (its `wpscript` command).

```bash
python3 make_map.py sketch sketch.png          # the overview above, 5 blocks per pixel
python3 make_map.py heightmap maps             # full size, about 4 minutes on 16 cores
INSTALL4J_ADD_VM_PARAMS=-Xmx10g wpscript build_world.js maps RealmCity.world export
```

`maps/` gets `height.png` (16-bit, Y × 257) and 8-bit masks: `terrain.png` (WorldPainter terrain ids), `forest.png`
and `pines.png` (tree density 0–15), `frost.png` (snow cover) and `river.png` (river biome). `build_world.js` turns
them into `RealmCity.world` (open it in WorldPainter to paint on top) and, with a third argument, exports a
Minecraft 1.21.11 world into that folder.

What the world has: sea level Y 62, heights Y 22–209, build limits -64 to 320, sand coasts and river beds of gravel,
stone and snow on the mountains, broadleaf forests in the lowlands and pines higher up (none within about 870 blocks
of downtown, so the city has open ground), ores underground, spawn downtown and a world border at the map edge.
The 2000-block starting border from the plan is a server setting:
`/worldborder center -550 950` then `/worldborder set 2000`.
