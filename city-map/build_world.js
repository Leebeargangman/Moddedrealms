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
// ores everywhere underground, as a fresh WorldPainter world has them
var ores = dim.getLayerSettings(Resources.INSTANCE);
if (ores != null) {
    ores.setMinimumLevel(8);
    dim.setLayerSettings(Resources.INSTANCE, ores);
}
print("Ores applied everywhere: " + (ores != null ? ores.isApplyEverywhere() : "no settings"));

// spawn downtown; the world border covers the whole map (the 2000-block starting border is a server setting)
world.setSpawnPoint(new Point(CITY_X, CITY_Z));
var border = world.getBorderSettings();
border.setCentreX(0);
border.setCentreY(0);
border.setSize(2 * HALF);

print("Saving " + worldFile);
wp.saveWorld(world).toFile(worldFile).go();
if (exportDir != null) {
    print("Exporting to " + exportDir);
    wp.exportWorld(world).toDirectory(exportDir).go();
}
print("Done");
