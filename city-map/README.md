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

What the world has: sea level Y 62, heights Y 22–228, build limits -64 to 320, sand coasts and river beds of gravel,
stone and snow on the mountains, broadleaf forests in the lowlands, pines higher up and scattered trees on open grass (none within about 670 blocks
of downtown, so the city has open ground), caves and deep caverns below Y 40 that never break the surface, and spawn
downtown. Minecraft decorates each chunk the first time it loads: its own trees, flowers, grass and ores for the
biome, on top of WorldPainter's forests (WorldPainter's own ores are off, so there aren't twice as many).
Pre-generate the whole map before players arrive (Chunky, for example) so this happens up front. The export sets no world border:
use `/worldborder center 0 0` and `/worldborder set 7000` for the map edge, or `/worldborder center -550 950` and
`/worldborder set 2000` for the starting border from the plan.

Checked on Paper 1.21.11: the export (196 region files, about 1.1 GB) loads in 9 seconds without chunk errors, and
blocks at sample spots match the maps (grass lowland, sand sea floor under water at Y 61, stone on the Strait Isle,
snow on the peaks, bedrock at Y -64, about 2,200 leaf blocks in one 24 × 24 forest patch).


## District plan

![district plan](district-plan.png)

A first plan for the starting area (2000 × 2000 around downtown): Downtown, Old Town, the Docks and Ironworks at
launch, then Palm Heights, Neon Beach, Vista Hills and Millionaire Isle (the Strait Isle) as the city grows. The
full plan is in the network handbook.
