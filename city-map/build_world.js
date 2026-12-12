// Builds the Realm City WorldPainter world from the maps make_map.py writes, and optionally exports it.
//
//     python3 make_map.py heightmap maps
//     wpscript build_world.js maps RealmCity.world [export_dir]
//
// The images are one pixel per block with pixel (0, 0) at the north-west corner, so every mapping is shifted by
// half the map size to put block 0,0 in the middle, where make_map.py has it.

var maps = arguments[0], worldFile = arguments[1], exportDir = arguments.length > 2 ? arguments[2] : null;
var HALF = 3500, SEA = 62;
var CITY_X = -550, CITY_Z = 950;

var Anchor = Java.type("org.pepsoft.worldpainter.Dimension$Anchor");
var Point = Java.type("java.awt.Point");
var Frost = Java.type("org.pepsoft.worldpainter.layers.Frost");
var DeciduousForest = Java.type("org.pepsoft.worldpainter.layers.DeciduousForest");
var PineForest = Java.type("org.pepsoft.worldpainter.layers.PineForest");
var Biome = Java.type("org.pepsoft.worldpainter.layers.Biome");
var Resources = Java.type("org.pepsoft.worldpainter.layers.Resources");
var Caves = Java.type("org.pepsoft.worldpainter.layers.Caves");
var Caverns = Java.type("org.pepsoft.worldpainter.layers.Caverns");
var CavesSettings = Java.type("org.pepsoft.worldpainter.layers.exporters.CavesExporter$CavesSettings");
var CavernsSettings = Java.type("org.pepsoft.worldpainter.layers.exporters.CavernsExporter$CavernsSettings");

function map(name) {
    return wp.getHeightMap().fromFile(maps + "/" + name + ".png").go();
}

print("Importing heights");
// height.png holds Y * 257 in 16 bits, so 0..65535 is Y 0..255.
// Every map and id is fetched before the operation that uses it starts: the scripting host runs one at a time.
var heights = map("height"), platform = wp.getMapFormat().withId("org.pepsoft.anvil.1.21.11").go();
var world = wp.createWorld()
    .fromHeightMap(heights)
    .shift(-HALF, -HALF)
    .fromLevels(0, 65535).toLevels(0, 255)
    .withWaterLevel(SEA)
    .withMapFormat(platform)
    .withLowerBuildLimit(-64).withUpperBuildLimit(320)
    .go();
world.setName("Realm City");

print("Ground types");
// terrain.png holds each ground type's ordinal in WorldPainter's Terrain enum. toTerrain() counts in a different
// list (Terrain.VALUES, the order the editor shows them in), so translate by looking each one up there.
var Terrain = Java.type("org.pepsoft.worldpainter.Terrain");
var terrain = map("terrain");
["GRASS", "SAND", "SNOW", "GRAVEL", "CLAY", "PODZOL", "STONE_MIX"].forEach(function (name) {
    var t = Terrain.valueOf(name), index = Java.from(Terrain.VALUES).indexOf(t);
    wp.applyHeightMap(terrain).toWorld(world).shift(-HALF, -HALF).applyToTerrain().fromLevel(t.ordinal()).toTerrain(index).go();
});

print("Forests, frost and rivers");
// forest and pine maps hold a density of 0..15
var forest = map("forest"), pines = map("pines"), frost = map("frost"), river = map("river");
var RIVER_BIOME = wp.getBiomeId().withName("River").go();
wp.applyHeightMap(forest).toWorld(world).shift(-HALF, -HALF).applyToLayer(DeciduousForest.INSTANCE).fromLevels(0, 15).toLevels(0, 15).go();
wp.applyHeightMap(pines).toWorld(world).shift(-HALF, -HALF).applyToLayer(PineForest.INSTANCE).fromLevels(0, 15).toLevels(0, 15).go();
wp.applyHeightMap(frost).toWorld(world).shift(-HALF, -HALF).applyToLayer(Frost.INSTANCE).fromLevel(255).toLevel(1).go();
wp.applyHeightMap(river).toWorld(world).shift(-HALF, -HALF).applyToLayer(Biome.INSTANCE).fromLevel(255).toLevel(RIVER_BIOME).go();

var dim = world.getDimension(Anchor.NORMAL_DETAIL);
// Minecraft decorates every chunk the first time it loads: its own trees, flowers, grass and ores for each biome,
// on top of the forests painted above. So WorldPainter's own ores stay off, or there would be twice as many.
dim.setPopulate(true);
var ores = dim.getLayerSettings(Resources.INSTANCE);
if (ores != null) {
    ores.setMinimumLevel(0);
    dim.setLayerSettings(Resources.INSTANCE, ores);
}

// Caves everywhere underground, kept below Y 40 so they never open up under a street or a building's foundations;
// big caverns deep down. Nothing breaks the surface.
var caves = new CavesSettings();
caves.setCavesEverywhereLevel(8);
caves.setMinimumLevel(-58);
caves.setMaximumLevel(40);
caves.setSurfaceBreaking(false);
dim.setLayerSettings(Caves.INSTANCE, caves);
var caverns = new CavernsSettings();
caverns.setCavernsEverywhereLevel(4);
caverns.setMinimumLevel(-58);
caverns.setMaximumLevel(0);
caverns.setSurfaceBreaking(false);
dim.setLayerSettings(Caverns.INSTANCE, caverns);
print("Populate " + dim.isPopulate() + ", caves water level " + caves.getWaterLevel() + ", caverns lava " + caverns.isFloodWithLava());

// spawn downtown. The world border is left to the server (/worldborder): WorldPainter's script export does not
// write the border settings into level.dat.
world.setSpawnPoint(new Point(CITY_X, CITY_Z));

print("Saving " + worldFile);
wp.saveWorld(world).toFile(worldFile).go();
if (exportDir != null) {
    print("Exporting to " + exportDir);
    wp.exportWorld(world).toDirectory(exportDir).go();
}
print("Done");
