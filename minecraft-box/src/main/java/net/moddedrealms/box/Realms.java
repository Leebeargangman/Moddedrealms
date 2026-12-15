package net.moddedrealms.box;

import java.io.File;
import java.io.IOException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.title.Title;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.TreeType;
import org.bukkit.World;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.entity.TextDisplay;
import org.bukkit.inventory.ItemStack;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.scheduler.BukkitTask;

/**
 * The boxes. Box 1 is the spawn with Mines #1-10, Box 2 is Frostpeak (Rank 20, Mines #11-15), and Boxes 3-17 are
 * real boxes: a walled hall with a glass roof, each bigger than the last, from Ember Canyon (Rank 40) to the Omega
 * Core (Rank 500). Each has five mines, its own gen, a shop, a boss arena with its own boss, bots, and perks.
 *
 * <p>The higher the box, the stronger the things that work in it: Cosmic powers from Box 5, Godly from Box 10, Omega
 * from Box 15; more clones (6 in Box 1 up to 30 in Box 17); the big mining vehicles. Coming into a smaller box, the
 * stronger things you own stay behind (they just don't work there), so nobody walks into Box 1 and wipes it out.
 *
 * <p>The boxes are built once, a few blocks a tick in the background, then left alone (admins can edit them).
 * A box wakes up (its labels, NPCs, bots and boss) while somebody is in it and sleeps a minute after it's empty.
 */
final class Realms {

    static final int MAX_RANK = 600;
    static final int FIRST_MINE = 16, MINES_PER = 5;
    static final int ROW_X = -6000, ROW_Z = -6000, ROW_STEP = 600;
    private static final int FROST_WALL = 62, FROST_ROOF = 40;

    record MineDef(String name, TextColor color, Object... palette) {
    }

    /** One box's look and contents. Index i = tier - 3. */
    record Def(String name, TextColor color, int rank, Material floor, Material floor2, Material wall, Material trim, Material glass, Material light,
               Material decoA, Material decoB, String feature, String genName, Material genBlock, String bossName, Material bossHead,
               Color armor, Particle fx, String[] attacks, MineDef[] mines) {
    }

    private static MineDef m(String name, int rgb, Object... palette) {
        return new MineDef(name, TextColor.color(rgb), palette);
    }

    private static String[] a(String... s) {
        return s;
    }

    static final Def[] DEFS = {
            new Def("Ember Canyon", TextColor.color(0xE8622C), 40, Material.SMOOTH_RED_SANDSTONE, Material.RED_TERRACOTTA, Material.CUT_RED_SANDSTONE,
                    Material.ORANGE_TERRACOTTA, Material.ORANGE_STAINED_GLASS, Material.SHROOMLIGHT, Material.RED_TERRACOTTA, Material.BLACKSTONE, "spires",
                    "Ember", Material.SHROOMLIGHT, "Molten Colossus", Material.MAGMA_BLOCK, Color.fromRGB(0xC1440E), Particle.FLAME,
                    a("SLAM", "METEORS", "RING"), new MineDef[]{
                    m("Terracotta", 0xD9783F, Material.TERRACOTTA, 50, Material.ORANGE_TERRACOTTA, 30, Material.RED_TERRACOTTA, 20),
                    m("Red Sandstone", 0xC2552B, Material.RED_SANDSTONE, 55, Material.CHISELED_RED_SANDSTONE, 25, Material.CUT_RED_SANDSTONE, 20),
                    m("Blaze Rock", 0xE0A030, Material.NETHERRACK, 50, Material.NETHER_QUARTZ_ORE, 30, Material.NETHER_GOLD_ORE, 20),
                    m("Basalt", 0x6E6E78, Material.BASALT, 45, Material.POLISHED_BASALT, 30, Material.SMOOTH_BASALT, 25),
                    m("Ember Core", 0xFF7A1A, Material.BLACKSTONE, 40, Material.GILDED_BLACKSTONE, 30, Material.SHROOMLIGHT, 30)}),
            new Def("Verdant Vault", TextColor.color(0x55C247), 60, Material.MOSS_BLOCK, Material.GRASS_BLOCK, Material.MOSSY_STONE_BRICKS,
                    Material.STRIPPED_OAK_LOG, Material.LIME_STAINED_GLASS, Material.GLOWSTONE, Material.MOSSY_COBBLESTONE, Material.AZALEA_LEAVES, "trees",
                    "Verdant", Material.VERDANT_FROGLIGHT, "Thornback Treant", Material.JUNGLE_LOG, Color.fromRGB(0x3B7D23), Particle.HAPPY_VILLAGER,
                    a("SLAM", "ROOTS", "RING"), new MineDef[]{
                    m("Moss", 0x5E8C31, Material.MOSS_BLOCK, 50, Material.MOSSY_COBBLESTONE, 30, Material.MOSSY_STONE_BRICKS, 20),
                    m("Jungle Wood", 0x9C6B3C, Material.JUNGLE_PLANKS, 50, Material.JUNGLE_LOG, 30, Material.STRIPPED_JUNGLE_LOG, 20),
                    m("Emerald Vein", 0x2ECC71, Material.DEEPSLATE, 50, Material.EMERALD_ORE, 30, Material.DEEPSLATE_EMERALD_ORE, 20),
                    m("Lush Clay", 0x9FA8B8, Material.CLAY, 45, Material.MUD_BRICKS, 30, Material.PACKED_MUD, 25),
                    m("Verdant Heart", 0x7CFC00, Material.GREEN_GLAZED_TERRACOTTA, 40, Material.LIME_GLAZED_TERRACOTTA, 30, Material.EMERALD_BLOCK, 30)}),
            new Def("Sandstone Tomb", TextColor.color(0xE6C76A), 85, Material.SMOOTH_SANDSTONE, Material.CUT_SANDSTONE, Material.CUT_SANDSTONE,
                    Material.ORANGE_TERRACOTTA, Material.YELLOW_STAINED_GLASS, Material.GLOWSTONE, Material.SANDSTONE, Material.GOLD_BLOCK, "ruins",
                    "Pharaoh", Material.CHISELED_SANDSTONE, "Sand Pharaoh", Material.GOLD_BLOCK, Color.fromRGB(0xD8B65A), Particle.WHITE_ASH,
                    a("SANDSTORM", "CHARGE", "METEORS"), new MineDef[]{
                    m("Sandstone", 0xE3D195, Material.SANDSTONE, 55, Material.CHISELED_SANDSTONE, 20, Material.CUT_SANDSTONE, 25),
                    m("Tomb Brick", 0xD9A05B, Material.SMOOTH_SANDSTONE, 45, Material.ORANGE_TERRACOTTA, 30, Material.YELLOW_TERRACOTTA, 25),
                    m("Gold Tomb", 0xF2C94C, Material.SANDSTONE, 40, Material.GOLD_ORE, 35, Material.RAW_GOLD_BLOCK, 25),
                    m("Lapis Relic", 0x2E5BC9, Material.SMOOTH_SANDSTONE, 40, Material.LAPIS_ORE, 30, Material.LAPIS_BLOCK, 30),
                    m("Pharaoh's Gold", 0xFFD700, Material.CUT_SANDSTONE, 30, Material.GOLD_BLOCK, 40, Material.CHISELED_SANDSTONE, 30)}),
            new Def("Crystal Caverns", TextColor.color(0xB57BE6), 110, Material.CALCITE, Material.SMOOTH_BASALT, Material.POLISHED_DEEPSLATE,
                    Material.AMETHYST_BLOCK, Material.PURPLE_STAINED_GLASS, Material.GLOWSTONE, Material.AMETHYST_BLOCK, Material.PURPUR_BLOCK, "crystals",
                    "Crystal", Material.PURPLE_GLAZED_TERRACOTTA, "Crystal Matriarch", Material.AMETHYST_BLOCK, Color.fromRGB(0x9A5CC6), Particle.WITCH,
                    a("SPIKES", "BEAM", "RING"), new MineDef[]{
                    m("Calcite", 0xE8E8E0, Material.CALCITE, 55, Material.TUFF, 25, Material.DRIPSTONE_BLOCK, 20),
                    m("Amethyst", 0x9966CC, Material.AMETHYST_BLOCK, 50, Material.BUDDING_AMETHYST, 20, Material.CALCITE, 30),
                    m("Glowing Geode", 0xFFE680, Material.SMOOTH_BASALT, 40, Material.AMETHYST_BLOCK, 35, Material.GLOWSTONE, 25),
                    m("Diamond Geode", 0x5CE1E6, Material.DEEPSLATE, 40, Material.DEEPSLATE_DIAMOND_ORE, 35, Material.DIAMOND_BLOCK, 25),
                    m("Prism Core", 0xC77DFF, Material.PURPUR_BLOCK, 30, Material.PURPLE_GLAZED_TERRACOTTA, 30, Material.AMETHYST_BLOCK, 40)}),
            new Def("Sunken Reef", TextColor.color(0x2FB5AD), 140, Material.PRISMARINE_BRICKS, Material.DARK_PRISMARINE, Material.PRISMARINE_BRICKS,
                    Material.DARK_PRISMARINE, Material.CYAN_STAINED_GLASS, Material.SEA_LANTERN, Material.PRISMARINE, Material.SEA_LANTERN, "pools",
                    "Tidal", Material.WET_SPONGE, "Tide Leviathan", Material.PRISMARINE, Color.fromRGB(0x2F8F8A), Particle.NAUTILUS,
                    a("WAVE", "BEAM", "PULL"), new MineDef[]{
                    m("Prismarine", 0x63A69F, Material.PRISMARINE, 55, Material.PRISMARINE_BRICKS, 25, Material.DARK_PRISMARINE, 20),
                    m("Sea Glass", 0x4FC3D9, Material.PRISMARINE_BRICKS, 45, Material.CYAN_TERRACOTTA, 30, Material.LIGHT_BLUE_TERRACOTTA, 25),
                    m("Pearl Bed", 0xE0F7FA, Material.DARK_PRISMARINE, 40, Material.SEA_LANTERN, 35, Material.QUARTZ_BLOCK, 25),
                    m("Deep Diamond", 0x40E0D0, Material.PRISMARINE, 40, Material.DIAMOND_ORE, 30, Material.DIAMOND_BLOCK, 30),
                    m("Heart of the Sea", 0x1E90FF, Material.DARK_PRISMARINE, 35, Material.SEA_LANTERN, 30, Material.LAPIS_BLOCK, 35)}),
            new Def("Mushroom Grove", TextColor.color(0xD96C5B), 170, Material.MYCELIUM, Material.PODZOL, Material.MUSHROOM_STEM,
                    Material.RED_MUSHROOM_BLOCK, Material.RED_STAINED_GLASS, Material.SHROOMLIGHT, Material.BROWN_MUSHROOM_BLOCK, Material.RED_MUSHROOM_BLOCK,
                    "mushrooms", "Shroom", Material.RED_MUSHROOM_BLOCK, "Sporelord", Material.RED_MUSHROOM_BLOCK, Color.fromRGB(0xA04030),
                    Particle.CRIMSON_SPORE, a("SPORES", "SLAM", "METEORS"), new MineDef[]{
                    m("Mushroom", 0xC9B79C, Material.MUSHROOM_STEM, 50, Material.BROWN_MUSHROOM_BLOCK, 30, Material.RED_MUSHROOM_BLOCK, 20),
                    m("Fungal Stone", 0x8B6B4E, Material.TUFF, 45, Material.BROWN_MUSHROOM_BLOCK, 30, Material.SHROOMLIGHT, 25),
                    m("Spore Rock", 0x6B4F3A, Material.COARSE_DIRT, 45, Material.ROOTED_DIRT, 30, Material.PACKED_MUD, 25),
                    m("Truffle", 0xB08D57, Material.PACKED_MUD, 40, Material.RAW_IRON_BLOCK, 30, Material.RAW_GOLD_BLOCK, 30),
                    m("Royal Shroom", 0xE0503C, Material.BROWN_MUSHROOM_BLOCK, 30, Material.RED_MUSHROOM_BLOCK, 20, Material.SHROOMLIGHT, 25, Material.EMERALD_BLOCK, 25)}),
            new Def("Copper Works", TextColor.color(0xD27D46), 200, Material.WAXED_CUT_COPPER, Material.WAXED_EXPOSED_CUT_COPPER, Material.WAXED_WEATHERED_COPPER,
                    Material.WAXED_OXIDIZED_CUT_COPPER, Material.BROWN_STAINED_GLASS, Material.OCHRE_FROGLIGHT, Material.WAXED_COPPER_GRATE, Material.WAXED_COPPER_BLOCK,
                    "spires", "Patina", Material.WAXED_OXIDIZED_COPPER, "Brass Automaton", Material.WAXED_COPPER_BLOCK, Color.fromRGB(0xB87333),
                    Particle.ELECTRIC_SPARK, a("BEAM", "CHARGE", "SHOCK"), new MineDef[]{
                    m("Copper Ore", 0xE07A3F, Material.STONE, 40, Material.COPPER_ORE, 40, Material.DEEPSLATE_COPPER_ORE, 20),
                    m("Cut Copper", 0xC96A3A, Material.WAXED_CUT_COPPER, 50, Material.WAXED_EXPOSED_CUT_COPPER, 30, Material.WAXED_WEATHERED_CUT_COPPER, 20),
                    m("Raw Copper", 0xB5673A, Material.TUFF, 40, Material.RAW_COPPER_BLOCK, 40, Material.WAXED_COPPER_BLOCK, 20),
                    m("Oxidized", 0x4FA88F, Material.WAXED_OXIDIZED_CUT_COPPER, 45, Material.WAXED_OXIDIZED_COPPER, 30, Material.WAXED_COPPER_GRATE, 25),
                    m("Gear Core", 0xDAA520, Material.WAXED_COPPER_GRATE, 35, Material.IRON_BLOCK, 35, Material.GOLD_BLOCK, 30)}),
            new Def("Nether Forge", TextColor.color(0xB22222), 235, Material.POLISHED_BLACKSTONE_BRICKS, Material.NETHER_BRICKS, Material.NETHER_BRICKS,
                    Material.RED_NETHER_BRICKS, Material.BLACK_STAINED_GLASS, Material.GLOWSTONE, Material.BLACKSTONE, Material.CRYING_OBSIDIAN, "spires",
                    "Gilded", Material.GILDED_BLACKSTONE, "Infernal Smith", Material.NETHERITE_BLOCK, Color.fromRGB(0x5A1010), Particle.SOUL_FIRE_FLAME,
                    a("METEORS", "RING", "CHARGE", "SLAM"), new MineDef[]{
                    m("Netherrack", 0x8B2E2E, Material.NETHERRACK, 55, Material.NETHER_QUARTZ_ORE, 25, Material.NETHER_GOLD_ORE, 20),
                    m("Blackstone", 0x3A3A44, Material.BLACKSTONE, 45, Material.POLISHED_BLACKSTONE, 30, Material.GILDED_BLACKSTONE, 25),
                    m("Soul Forge", 0x6FD0E6, Material.SOUL_SOIL, 45, Material.BONE_BLOCK, 30, Material.QUARTZ_BLOCK, 25),
                    m("Ancient Debris", 0x7A5548, Material.BLACKSTONE, 40, Material.ANCIENT_DEBRIS, 35, Material.NETHERITE_BLOCK, 25),
                    m("Forge Core", 0xFF4500, Material.NETHER_BRICKS, 30, Material.RED_NETHER_BRICKS, 30, Material.NETHERITE_BLOCK, 40)}),
            new Def("Cherry Sanctum", TextColor.color(0xF4A6C9), 270, Material.GRASS_BLOCK, Material.PINK_TERRACOTTA, Material.CHERRY_PLANKS,
                    Material.STRIPPED_CHERRY_LOG, Material.PINK_STAINED_GLASS, Material.PEARLESCENT_FROGLIGHT, Material.PINK_WOOL, Material.CHERRY_LEAVES, "trees",
                    "Blossom", Material.PEARLESCENT_FROGLIGHT, "Blossom Ronin", Material.CHERRY_LOG, Color.fromRGB(0xF4A6C9), Particle.END_ROD,
                    a("CHARGE", "RING", "SLAM"), new MineDef[]{
                    m("Cherry Wood", 0xE8A0B4, Material.CHERRY_PLANKS, 50, Material.CHERRY_LOG, 30, Material.STRIPPED_CHERRY_LOG, 20),
                    m("Pink Stone", 0xF08CB4, Material.PINK_TERRACOTTA, 45, Material.PINK_GLAZED_TERRACOTTA, 30, Material.PINK_CONCRETE, 25),
                    m("Rose Quartz", 0xF7C6D9, Material.QUARTZ_BLOCK, 40, Material.QUARTZ_BRICKS, 30, Material.PINK_GLAZED_TERRACOTTA, 30),
                    m("Sakura Gems", 0x9BE7C4, Material.CALCITE, 40, Material.EMERALD_BLOCK, 30, Material.DIAMOND_BLOCK, 30),
                    m("Spirit Blossom", 0xFFB7E3, Material.CHERRY_PLANKS, 30, Material.PEARLESCENT_FROGLIGHT, 35, Material.AMETHYST_BLOCK, 35)}),
            new Def("Sculk Depths", TextColor.color(0x1A8FA0), 310, Material.DEEPSLATE_TILES, Material.SCULK, Material.DEEPSLATE_BRICKS,
                    Material.POLISHED_DEEPSLATE, Material.BLUE_STAINED_GLASS, Material.SEA_LANTERN, Material.SCULK, Material.DEEPSLATE_TILES, "crystals",
                    "Echo", Material.CHISELED_DEEPSLATE, "Echo Stalker", Material.SCULK_CATALYST, Color.fromRGB(0x0A3A44), Particle.SCULK_SOUL,
                    a("BEAM", "PULL", "SLAM", "RING"), new MineDef[]{
                    m("Deepslate", 0x505058, Material.DEEPSLATE, 55, Material.COBBLED_DEEPSLATE, 25, Material.DEEPSLATE_TILES, 20),
                    m("Sculk", 0x0F5E6E, Material.DEEPSLATE_BRICKS, 30, Material.SCULK, 50, Material.SCULK_CATALYST, 20),
                    m("Echo Ore", 0x3FD0C9, Material.DEEPSLATE, 40, Material.DEEPSLATE_DIAMOND_ORE, 30, Material.DEEPSLATE_EMERALD_ORE, 30),
                    m("Ancient City", 0x2B3A4A, Material.DEEPSLATE_TILES, 40, Material.CHISELED_DEEPSLATE, 30, Material.POLISHED_DEEPSLATE, 30),
                    m("Echo Core", 0x00CED1, Material.SCULK, 30, Material.DIAMOND_BLOCK, 35, Material.LAPIS_BLOCK, 35)}),
            new Def("Sky Citadel", TextColor.color(0xF5F5F5), 350, Material.SMOOTH_QUARTZ, Material.QUARTZ_BRICKS, Material.QUARTZ_PILLAR,
                    Material.GOLD_BLOCK, Material.WHITE_STAINED_GLASS, Material.SEA_LANTERN, Material.QUARTZ_PILLAR, Material.GOLD_BLOCK, "spires",
                    "Skyward", Material.CHISELED_QUARTZ_BLOCK, "Storm Seraph", Material.GOLD_BLOCK, Color.fromRGB(0xF2F2F2), Particle.END_ROD,
                    a("SHOCK", "BEAM", "RING", "METEORS"), new MineDef[]{
                    m("Quartz", 0xEDE7DF, Material.QUARTZ_BLOCK, 55, Material.QUARTZ_BRICKS, 25, Material.SMOOTH_QUARTZ, 20),
                    m("Cloud Stone", 0xFFFFFF, Material.WHITE_CONCRETE, 45, Material.WHITE_TERRACOTTA, 30, Material.SNOW_BLOCK, 25),
                    m("Gilded Marble", 0xFFE08A, Material.CALCITE, 40, Material.GOLD_BLOCK, 35, Material.RAW_GOLD_BLOCK, 25),
                    m("Sky Diamond", 0x7FFFD4, Material.QUARTZ_BRICKS, 35, Material.DIAMOND_BLOCK, 35, Material.EMERALD_BLOCK, 30),
                    m("Halo", 0xFFF3B0, Material.SMOOTH_QUARTZ, 30, Material.GOLD_BLOCK, 35, Material.GLOWSTONE, 35)}),
            new Def("Void Rift", TextColor.color(0x8E44AD), 390, Material.END_STONE_BRICKS, Material.PURPUR_BLOCK, Material.OBSIDIAN,
                    Material.PURPUR_PILLAR, Material.MAGENTA_STAINED_GLASS, Material.PEARLESCENT_FROGLIGHT, Material.OBSIDIAN, Material.CRYING_OBSIDIAN, "chorus",
                    "Void", Material.CRYING_OBSIDIAN, "Void Herald", Material.DRAGON_HEAD, Color.fromRGB(0x2A0A3A), Particle.PORTAL,
                    a("BLINK", "BEAM", "PULL", "METEORS"), new MineDef[]{
                    m("End Stone", 0xDDDDA0, Material.END_STONE, 55, Material.END_STONE_BRICKS, 25, Material.PURPUR_BLOCK, 20),
                    m("Obsidian Rift", 0x3C1E5A, Material.OBSIDIAN, 50, Material.CRYING_OBSIDIAN, 30, Material.PURPUR_PILLAR, 20),
                    m("Shulker Shell", 0xA65FA6, Material.PURPUR_BLOCK, 45, Material.MAGENTA_GLAZED_TERRACOTTA, 30, Material.PURPLE_CONCRETE, 25),
                    m("Void Gems", 0x9B59B6, Material.END_STONE, 35, Material.EMERALD_BLOCK, 30, Material.DIAMOND_BLOCK, 35),
                    m("Void Core", 0x6A0DAD, Material.OBSIDIAN, 30, Material.CRYING_OBSIDIAN, 35, Material.NETHERITE_BLOCK, 35)}),
            new Def("Dragon's Hoard", TextColor.color(0xFFC125), 430, Material.GOLD_BLOCK, Material.RAW_GOLD_BLOCK, Material.POLISHED_BLACKSTONE_BRICKS,
                    Material.GOLD_BLOCK, Material.YELLOW_STAINED_GLASS, Material.GLOWSTONE, Material.GOLD_BLOCK, Material.EMERALD_BLOCK, "hoard",
                    "Hoard", Material.RAW_GOLD_BLOCK, "Elder Wyrm", Material.DRAGON_HEAD, Color.fromRGB(0x7A1F1F), Particle.LAVA,
                    a("BREATH", "METEORS", "CHARGE", "RING"), new MineDef[]{
                    m("Gold Pile", 0xFFD34D, Material.DEEPSLATE_GOLD_ORE, 50, Material.GOLD_BLOCK, 30, Material.RAW_GOLD_BLOCK, 20),
                    m("Emerald Heap", 0x2ECC71, Material.DEEPSLATE_EMERALD_ORE, 45, Material.EMERALD_BLOCK, 35, Material.EMERALD_ORE, 20),
                    m("Diamond Heap", 0x4FE3F0, Material.DEEPSLATE_DIAMOND_ORE, 45, Material.DIAMOND_BLOCK, 35, Material.DIAMOND_ORE, 20),
                    m("Dragon Scale", 0x5C2A2A, Material.BLACKSTONE, 40, Material.NETHERITE_BLOCK, 30, Material.CRYING_OBSIDIAN, 30),
                    m("Dragon's Heart", 0xFF5050, Material.POLISHED_BLACKSTONE, 25, Material.GOLD_BLOCK, 25, Material.DIAMOND_BLOCK, 25, Material.NETHERITE_BLOCK, 25)}),
            new Def("Celestial Halls", TextColor.color(0x6FA8FF), 465, Material.LIGHT_BLUE_TERRACOTTA, Material.WHITE_CONCRETE, Material.LAPIS_BLOCK,
                    Material.GOLD_BLOCK, Material.LIGHT_BLUE_STAINED_GLASS, Material.SEA_LANTERN, Material.PACKED_ICE, Material.BEACON, "crystals",
                    "Astral", Material.LIGHT_BLUE_GLAZED_TERRACOTTA, "Astral Titan", Material.BEACON, Color.fromRGB(0x3A6FD8), Particle.END_ROD,
                    a("METEORS", "BEAM", "RING", "PULL"), new MineDef[]{
                    m("Moonstone", 0xDDE6F0, Material.CALCITE, 50, Material.SMOOTH_QUARTZ, 30, Material.PACKED_ICE, 20),
                    m("Starlight", 0x9EC9FF, Material.LIGHT_BLUE_TERRACOTTA, 45, Material.SEA_LANTERN, 30, Material.LAPIS_BLOCK, 25),
                    m("Comet Ice", 0x74B9FF, Material.PACKED_ICE, 45, Material.BLUE_ICE, 35, Material.DIAMOND_BLOCK, 20),
                    m("Nebula", 0x8E7CC3, Material.BLUE_CONCRETE, 40, Material.MAGENTA_CONCRETE, 30, Material.AMETHYST_BLOCK, 30),
                    m("Supernova", 0xFFFFE0, Material.WHITE_CONCRETE, 30, Material.BEACON, 30, Material.DIAMOND_BLOCK, 40)}),
            new Def("Omega Core", TextColor.color(0xFF2D55), 500, Material.POLISHED_BLACKSTONE, Material.CRYING_OBSIDIAN, Material.POLISHED_BLACKSTONE_BRICKS,
                    Material.REDSTONE_BLOCK, Material.RED_STAINED_GLASS, Material.SHROOMLIGHT, Material.NETHERITE_BLOCK, Material.BEACON, "spires",
                    "Omega", Material.LODESTONE, "OMEGA", Material.WITHER_SKELETON_SKULL, Color.fromRGB(0x1A1A1A), Particle.REVERSE_PORTAL,
                    a("METEORS", "BEAM", "RING", "CHARGE", "PULL", "SLAM"), new MineDef[]{
                    m("Obsidian Core", 0x2E1A47, Material.OBSIDIAN, 50, Material.CRYING_OBSIDIAN, 30, Material.NETHERITE_BLOCK, 20),
                    m("Redstone Core", 0xFF0000, Material.DEEPSLATE, 40, Material.DEEPSLATE_REDSTONE_ORE, 30, Material.REDSTONE_BLOCK, 30),
                    m("Netherite Vein", 0x4A3B3B, Material.BLACKSTONE, 40, Material.ANCIENT_DEBRIS, 30, Material.NETHERITE_BLOCK, 30),
                    m("Infinity Gems", 0xFF66CC, Material.POLISHED_BLACKSTONE_BRICKS, 30, Material.DIAMOND_BLOCK, 25, Material.EMERALD_BLOCK, 25, Material.NETHERITE_BLOCK, 20),
                    m("Omega Shard", 0xFF2D55, Material.POLISHED_BLACKSTONE, 25, Material.BEACON, 25, Material.NETHERITE_BLOCK, 25, Material.DIAMOND_BLOCK, 25)}),
    };

    /** Clones that work in each box (tier 1..17). */
    private static final int[] CLONE_CAP = {6, 8, 10, 11, 12, 13, 14, 15, 16, 18, 19, 20, 22, 23, 25, 27, 30};

    static int tiers() {
        return 2 + DEFS.length;
    }

    /** The rank a box opens at. */
    static int tierRank(int tier) {
        if (tier <= 1) return 1;
        if (tier == 2) return Train.RANK;
        return DEFS[Math.min(DEFS.length, tier - 2) - 1].rank;
    }

    /** The highest box this rank lets you into. */
    static int highestTier(int rank) {
        int t = 1;
        for (int i = 2; i <= tiers(); i++) if (tierRank(i) <= rank) t = i;
        return t;
    }

    static int cloneCap(int tier) {
        return CLONE_CAP[Math.max(1, Math.min(CLONE_CAP.length, tier)) - 1];
    }

    /** The rank Mine #n (16+) opens at: the box's rank, then evenly up to the next box. */
    static int mineRank(int n) {
        int i = (n - FIRST_MINE) / MINES_PER, j = (n - FIRST_MINE) % MINES_PER;
        int from = DEFS[i].rank, to = i + 1 < DEFS.length ? DEFS[i + 1].rank : MAX_RANK;
        return from + j * Math.max(1, (to - from) / MINES_PER);
    }

    static int half(int tier) {
        return 52 + 6 * (tier - 3);
    }

    static int roofHeight(int tier) {
        return 28 + 2 * (tier - 3);
    }

    static int mineSize(int tier) {
        return 13 + 2 * ((tier - 3) / 3);
    }

    static int mineHeight(int tier) {
        return 9 + (tier - 3) / 3;
    }

    /** Box tier needed for a power of this rarity (the old ones work everywhere). */
    static int powerTier(Power.Rarity r) {
        return switch (r) {
            case COSMIC -> 5;
            case GODLY -> 10;
            case OMEGA -> 15;
            default -> 1;
        };
    }

    static String tierName(int tier) {
        return tier <= 1 ? "Box 1" : tier == 2 ? "Frostpeak" : DEFS[tier - 3].name();
    }

    /** The gen tier each box sells (Box 3 -> 13 ... Box 17 -> 27). */
    static int genTier(int tier) {
        return tier + 10;
    }

    // ---------------------------------------------------------------- the boxes in the world

    static final class Realm {
        final int tier;
        final Def def; // null for Box 1 and Frostpeak
        final String name;
        final TextColor color;
        int cx, cz, half, height;
        final List<Mines.Mine> mines = new ArrayList<>();
        boolean built, active;
        long emptySince;
        int playersIn;
        final List<Entity> ents = new ArrayList<>();
        final Set<Long> tickets = new HashSet<>();
        TextDisplay bossLabel;
        Location spawn, arena, plaza;
        Portals.Gate gate;
        double arenaR, plazaR;

        Realm(int tier, Def def, String name, TextColor color) {
            this.tier = tier;
            this.def = def;
            this.name = name;
            this.color = color;
        }

        boolean contains(Location l) {
            return Math.abs(l.getX() - (cx + 0.5)) <= half + 0.5 && Math.abs(l.getZ() - (cz + 0.5)) <= half + 0.5;
        }

        /** Inside the walls. */
        boolean inside(Location l) {
            return Math.abs(l.getBlockX() - cx) < half && Math.abs(l.getBlockZ() - cz) < half;
        }

        boolean inPlaza(Location l) {
            return plaza != null && l.getWorld() == plaza.getWorld() && Math.hypot(l.getX() - plaza.getX(), l.getZ() - plaza.getZ()) <= plazaR;
        }
    }

    private final BoxPlugin plugin;
    final List<Realm> all = new ArrayList<>(); // index tier - 1
    private final Map<UUID, Integer> where = new HashMap<>();
    private final ArrayDeque<Runnable> queue = new ArrayDeque<>();
    private BukkitTask builder;
    private File stateFile;
    private YamlConfiguration state;

    Realms(BoxPlugin plugin) {
        this.plugin = plugin;
        Realm box1 = new Realm(1, null, "Box 1", NamedTextColor.GOLD);
        box1.half = 90;
        box1.arenaR = 0;
        box1.plazaR = 12;
        all.add(box1);
        Realm frost = new Realm(2, null, "Frostpeak", NamedTextColor.AQUA);
        frost.cx = Train.FROST_X;
        frost.cz = Train.FROST_Z;
        frost.half = FROST_WALL;
        frost.height = FROST_ROOF;
        frost.arenaR = 13;
        frost.plazaR = 8;
        all.add(frost);
        for (int i = 0; i < DEFS.length; i++) {
            int tier = i + 3;
            Def d = DEFS[i];
            Realm r = new Realm(tier, d, d.name(), d.color());
            r.cx = ROW_X + i * ROW_STEP;
            r.cz = ROW_Z;
            r.half = half(tier);
            r.height = roofHeight(tier);
            r.arenaR = 12 + (tier - 3) / 2.0;
            r.plazaR = 9;
            int size = mineSize(tier), ring = (int) Math.max(r.arenaR + size + 8, r.half * 0.55);
            for (int j = 0; j < MINES_PER; j++) {
                MineDef md = d.mines()[j];
                int n = FIRST_MINE + i * MINES_PER + j;
                Mines.Mine mine = new Mines.Mine(n, md.name(), md.color(), md.palette());
                mine.size = size;
                mine.height = mineHeight(tier);
                mine.filler = java.util.EnumSet.of(mine.blocks[0]);
                mine.realm = tier;
                double ang = Math.toRadians(60 + j * 60);
                mine.cx = r.cx + (int) Math.round(Math.sin(ang) * ring);
                mine.cz = r.cz + (int) Math.round(Math.cos(ang) * ring);
                mine.y = BoxPlugin.GROUND + 1;
                r.mines.add(mine);
                plugin.mines.list.add(mine);
            }
            all.add(r);
        }
        for (Mines.Mine mine : plugin.mines.list) {
            if (mine.n <= 10) box1.mines.add(mine);
            else if (mine.n <= 15) frost.mines.add(mine);
        }
    }

    Realm get(int tier) {
        return all.get(Math.max(1, Math.min(all.size(), tier)) - 1);
    }

    /** Where everything is, once the world is loaded. */
    void place(World w) {
        Realm box1 = all.get(0);
        box1.spawn = plugin.spawn.spawn(w);
        box1.plaza = new Location(w, 0.5, BoxPlugin.GROUND + 1, Spawn.SPAWN_Z + 0.5);
        Realm frost = all.get(1);
        frost.spawn = plugin.train.frostSpawn();
        frost.arena = new Location(w, Train.FROST_X + 0.5, BoxPlugin.GROUND + 1, Train.FROST_Z + 0.5);
        frost.plaza = new Location(w, Train.FROST_X + 0.5, BoxPlugin.GROUND + 1, Train.ST2_Z + 0.5);
        for (Realm r : all) {
            if (r.def == null) continue;
            int pz = r.cz + r.half - 16;
            r.plaza = new Location(w, r.cx + 0.5, BoxPlugin.GROUND + 1, pz + 0.5);
            r.spawn = new Location(w, r.cx + 0.5, BoxPlugin.GROUND + 1, pz + 3.5, 180, 0);
            r.arena = new Location(w, r.cx + 0.5, BoxPlugin.GROUND + 1, r.cz + 0.5);
        }
    }

    /** The box a spot is in: 1 for Box 1, the plots and the Dungeon, 2 for Frostpeak, 3-17 for the new boxes. */
    int tierAt(Location l) {
        if (l == null || l.getWorld() != plugin.world) return 1;
        if (Train.inFrost(l)) return 2;
        for (int i = 2; i < all.size(); i++) if (all.get(i).contains(l)) return all.get(i).tier;
        return 1;
    }

    Realm at(Location l) {
        return get(tierAt(l));
    }

    int tierOf(Player p) {
        return tierAt(p.getLocation());
    }

    /** Inside one of the new boxes' walls (somewhere players may walk). */
    boolean allowed(Location l) {
        if (l.getWorld() != plugin.world) return false;
        for (int i = 2; i < all.size(); i++) if (all.get(i).inside(l)) return true;
        return false;
    }

    boolean ready(Realm r) {
        return r.def == null || r.built;
    }

    // ---------------------------------------------------------------- building (once, in the background)

    void startBuilds(File dataFolder) {
        stateFile = new File(dataFolder, "world.yml");
        state = YamlConfiguration.loadConfiguration(stateFile);
        if (!state.getBoolean("frost-box")) queue.add(() -> {
            enclose(plugin.world, get(2), Material.PACKED_ICE, Material.BLUE_ICE, Material.LIGHT_BLUE_STAINED_GLASS, Material.SEA_LANTERN);
            state.set("frost-box", true);
            saveState();
        });
        int todo = 0;
        for (Realm r : all) {
            if (r.def == null) continue;
            r.built = state.getBoolean("realm-" + r.tier);
            if (!r.built) {
                queueBuild(r);
                todo++;
            }
        }
        if (todo > 0) plugin.getLogger().info("Building " + todo + " boxes in the background...");
        runBuilder();
    }

    private void saveState() {
        try {
            state.save(stateFile);
        } catch (IOException e) {
            plugin.getLogger().warning("Couldn't save world.yml: " + e.getMessage());
        }
    }

    void rebuild(Realm r) {
        if (r.def == null) return;
        deactivate(r);
        r.built = false;
        queueBuild(r);
        runBuilder();
    }

    private void runBuilder() {
        if (builder != null || queue.isEmpty()) return;
        builder = Bukkit.getScheduler().runTaskTimer(plugin, () -> {
            long until = System.nanoTime() + plugin.getConfig().getLong("boxes.build-ms-per-tick", 12) * 1_000_000L;
            while (!queue.isEmpty() && System.nanoTime() < until) {
                try {
                    queue.poll().run();
                } catch (RuntimeException e) {
                    plugin.getLogger().warning("Box build step failed: " + e);
                }
            }
            if (queue.isEmpty()) {
                builder.cancel();
                builder = null;
            }
        }, 20, 1);
    }

    boolean building() {
        return builder != null;
    }

    private void queueBuild(Realm r) {
        World w = plugin.world;
        Def d = r.def;
        int g = BoxPlugin.GROUND, h = r.half, top = g + r.height;
        // the shell: floor, walls and roof, a slice of x at a time
        for (int x = r.cx - h; x <= r.cx + h; x++) {
            int xx = x;
            queue.add(() -> {
                for (int z = r.cz - h; z <= r.cz + h; z++) {
                    boolean edge = Math.abs(xx - r.cx) == h || Math.abs(z - r.cz) == h;
                    if (edge) {
                        for (int y = g; y <= top; y++) {
                            int along = Math.abs(xx - r.cx) == h ? z - r.cz : xx - r.cx;
                            Material m = (y - g) % 8 == 0 || y == top ? d.trim() : Math.floorMod(along, 6) == 0 && (y - g) % 8 == 4 ? d.light() : d.wall();
                            w.getBlockAt(xx, y, z).setType(m, false);
                        }
                        continue;
                    }
                    w.getBlockAt(xx, g, z).setType(floorAt(d, xx, z), false);
                    int fx = xx - r.cx, fz = z - r.cz;
                    boolean frame = Math.floorMod(fx, 8) == 0 || Math.floorMod(fz, 8) == 0;
                    w.getBlockAt(xx, top, z).setType(Math.floorMod(fx, 16) == 0 && Math.floorMod(fz, 16) == 0 ? d.light() : frame ? d.wall() : d.glass(), false);
                }
            });
        }
        // the plaza, the path, the arena
        queue.add(() -> {
            Location pl = new Location(w, r.cx, g, r.cz + h - 16);
            for (int x = -9; x <= 9; x++)
                for (int z = -9; z <= 9; z++) {
                    double dd = Math.hypot(x, z);
                    if (dd > 9.5) continue;
                    w.getBlockAt(pl.getBlockX() + x, g, pl.getBlockZ() + z).setType(dd > 8.5 ? d.trim() : dd < 2 ? d.light() : ((x + z) & 1) == 0 ? d.floor2() : d.trim(), false);
                }
            for (int z = r.cz + (int) r.arenaR + 1; z < pl.getBlockZ() - 9; z++)
                for (int x = -1; x <= 1; x++) w.getBlockAt(r.cx + x, g, z).setType(x == 0 ? d.floor2() : d.trim(), false);
            for (int x = -(int) r.arenaR - 1; x <= r.arenaR + 1; x++)
                for (int z = -(int) r.arenaR - 1; z <= r.arenaR + 1; z++) {
                    double dd = Math.hypot(x, z);
                    if (dd > r.arenaR + 0.5) continue;
                    Material m = dd > r.arenaR - 0.6 ? d.light() : Math.floorMod((int) dd, 4) == 0 ? d.trim() : d.floor2();
                    w.getBlockAt(r.cx + x, g, r.cz + z).setType(m, false);
                }
        });
        // pillars holding up the roof, on a grid
        Random rnd = new Random(1000L + r.tier);
        for (int px = -h + 16; px <= h - 16; px += 24)
            for (int pz = -h + 16; pz <= h - 16; pz += 24) {
                int x = r.cx + px, z = r.cz + pz;
                if (!clear(r, x, z, 5)) continue;
                queue.add(() -> {
                    for (int y = g + 1; y < top; y++)
                        for (int dx = 0; dx <= 1; dx++)
                            for (int dz = 0; dz <= 1; dz++)
                                w.getBlockAt(x + dx, y, z + dz).setType((y - g) % 6 == 0 ? d.light() : y < g + 3 || y > top - 3 ? d.trim() : d.wall(), false);
                });
            }
        // decorations
        int count = (2 * h + 1) * (2 * h + 1) / 700;
        for (int i = 0; i < count; i++) {
            int x = r.cx + rnd.nextInt(-h + 5, h - 4), z = r.cz + rnd.nextInt(-h + 5, h - 4);
            if (!clear(r, x, z, 4)) continue;
            long seed = rnd.nextLong();
            queue.add(() -> feature(w, r, x, z, new Random(seed)));
        }
        // the mines
        for (Mines.Mine m : r.mines)
            queue.add(() -> {
                int mh = m.size / 2;
                for (int x = m.cx - mh - 1; x <= m.cx + mh + 1; x++)
                    for (int z = m.cz - mh - 1; z <= m.cz + mh + 1; z++) w.getBlockAt(x, g, z).setType(d.trim(), false);
                plugin.mines.refill(w, m, false);
            });
        queue.add(() -> {
            r.built = true;
            state.set("realm-" + r.tier, true);
            saveState();
            plugin.getLogger().info("Box " + r.tier + " (" + r.name + ") is built.");
        });
    }

    private static Material floorAt(Def d, int x, int z) {
        int hsh = (x * 73856093) ^ (z * 19349663);
        return Math.floorMod(hsh, 7) == 0 ? d.floor2() : d.floor();
    }

    /** Far enough from the mines, the arena, the plaza, the path and the walls to put something at x, z. */
    private boolean clear(Realm r, int x, int z, int margin) {
        if (Math.abs(x - r.cx) > r.half - margin - 2 || Math.abs(z - r.cz) > r.half - margin - 2) return false;
        if (Math.hypot(x - r.cx, z - r.cz) < r.arenaR + margin + 2) return false;
        int pz = r.cz + r.half - 16;
        if (Math.hypot(x - r.cx, z - pz) < 11 + margin) return false;
        if (Math.abs(x - r.cx) < 3 + margin && z > r.cz && z < pz) return false;
        for (Mines.Mine m : r.mines) if (Math.abs(x - m.cx) < m.size / 2 + 2 + margin && Math.abs(z - m.cz) < m.size / 2 + 2 + margin) return false;
        return true;
    }

    private void feature(World w, Realm r, int x, int z, Random rnd) {
        Def d = r.def;
        int g = BoxPlugin.GROUND, maxY = g + r.height - 3;
        switch (d.feature()) {
            case "trees" -> {
                w.getBlockAt(x, g, z).setType(Material.GRASS_BLOCK, false);
                TreeType t = d.decoB() == Material.CHERRY_LEAVES ? TreeType.CHERRY : rnd.nextInt(3) == 0 ? TreeType.BIG_TREE : rnd.nextBoolean() ? TreeType.TREE : TreeType.AZALEA;
                if (!w.generateTree(new Location(w, x, g + 1, z), rnd, t)) w.generateTree(new Location(w, x, g + 1, z), rnd, TreeType.TREE);
                if (rnd.nextInt(3) == 0) blob(w, x + rnd.nextInt(-3, 4), g + 1, z + rnd.nextInt(-3, 4), d.decoA(), 1, rnd);
            }
            case "mushrooms" -> {
                w.getBlockAt(x, g, z).setType(Material.MYCELIUM, false);
                if (!w.generateTree(new Location(w, x, g + 1, z), rnd, rnd.nextBoolean() ? TreeType.RED_MUSHROOM : TreeType.BROWN_MUSHROOM))
                    blob(w, x, g + 1, z, d.decoA(), 2, rnd);
            }
            case "chorus" -> {
                if (rnd.nextBoolean()) {
                    w.getBlockAt(x, g, z).setType(Material.END_STONE, false);
                    w.generateTree(new Location(w, x, g + 1, z), rnd, TreeType.CHORUS_PLANT);
                } else spire(w, x, z, g, Math.min(maxY, g + 6 + rnd.nextInt(12)), d.decoA(), d.decoB(), rnd);
            }
            case "crystals" -> {
                int n = 2 + rnd.nextInt(4);
                for (int i = 0; i < n; i++) {
                    int cx = x + rnd.nextInt(-2, 3), cz = z + rnd.nextInt(-2, 3), len = 3 + rnd.nextInt(7);
                    double dx = rnd.nextDouble() - 0.5, dz = rnd.nextDouble() - 0.5;
                    for (int k = 0; k < len; k++) {
                        int bx = cx + (int) Math.round(dx * k), bz = cz + (int) Math.round(dz * k), by = g + 1 + k;
                        if (by > maxY) break;
                        w.getBlockAt(bx, by, bz).setType(k == len - 1 ? d.decoB() : d.decoA(), false);
                    }
                }
            }
            case "pools" -> {
                int rad = 2 + rnd.nextInt(3);
                for (int dx = -rad - 1; dx <= rad + 1; dx++)
                    for (int dz = -rad - 1; dz <= rad + 1; dz++) {
                        double dd = Math.hypot(dx, dz);
                        if (dd > rad + 1) continue;
                        w.getBlockAt(x + dx, g, z + dz).setType(dd > rad ? d.decoA() : Material.WATER, false);
                        if (dd <= rad) w.getBlockAt(x + dx, g - 1, z + dz).setType(d.decoB(), false);
                    }
                spire(w, x + rad + 2, z, g, Math.min(maxY, g + 4 + rnd.nextInt(5)), d.decoA(), d.decoB(), rnd);
            }
            case "ruins" -> {
                int len = 4 + rnd.nextInt(6), hgt = 2 + rnd.nextInt(4);
                boolean alongX = rnd.nextBoolean();
                for (int k = 0; k < len; k++)
                    for (int y = 1; y <= hgt - (rnd.nextInt(4) == 0 ? 1 : 0); y++) {
                        int bx = alongX ? x + k : x, bz = alongX ? z : z + k;
                        w.getBlockAt(bx, g + y, bz).setType(y == hgt ? d.trim() : d.decoA(), false);
                    }
                if (rnd.nextInt(3) == 0) w.getBlockAt(x, g + 1, z + (alongX ? 2 : 0) + (alongX ? 0 : -2)).setType(d.decoB(), false);
            }
            case "hoard" -> {
                int rad = 2 + rnd.nextInt(3);
                Material[] loot = {Material.GOLD_BLOCK, Material.RAW_GOLD_BLOCK, Material.GOLD_BLOCK, Material.EMERALD_BLOCK, Material.DIAMOND_BLOCK};
                for (int dx = -rad; dx <= rad; dx++)
                    for (int dz = -rad; dz <= rad; dz++) {
                        int hh = (int) Math.round(rad - Math.hypot(dx, dz) + rnd.nextDouble());
                        for (int y = 1; y <= hh; y++) w.getBlockAt(x + dx, g + y, z + dz).setType(loot[rnd.nextInt(loot.length)], false);
                    }
            }
            default -> spire(w, x, z, g, Math.min(maxY, g + 5 + rnd.nextInt(10)), d.decoA(), d.decoB(), rnd);
        }
    }

    private static void spire(World w, int x, int z, int g, int topY, Material body, Material tip, Random rnd) {
        int hgt = topY - g;
        for (int y = 1; y <= hgt; y++) {
            int rad = Math.max(0, 2 - (y * 3) / Math.max(1, hgt));
            for (int dx = -rad; dx <= rad; dx++)
                for (int dz = -rad; dz <= rad; dz++)
                    if (dx * dx + dz * dz <= rad * rad + 1) w.getBlockAt(x + dx, g + y, z + dz).setType(y == hgt ? tip : body, false);
        }
    }

    private static void blob(World w, int x, int y, int z, Material m, int rad, Random rnd) {
        for (int dx = -rad; dx <= rad; dx++)
            for (int dy = 0; dy <= rad; dy++)
                for (int dz = -rad; dz <= rad; dz++)
                    if (dx * dx + dy * dy + dz * dz <= rad * rad + rnd.nextInt(2)) w.getBlockAt(x + dx, y + dy, z + dz).setType(m, false);
    }

    /** Walls and a glass roof round Frostpeak, so it's a real box too. */
    private void enclose(World w, Realm r, Material wall, Material trim, Material glass, Material light) {
        int g = BoxPlugin.GROUND, top = g + r.height, h = r.half;
        for (int x = r.cx - h; x <= r.cx + h; x++)
            for (int z = r.cz - h; z <= r.cz + h; z++) {
                boolean edge = Math.abs(x - r.cx) == h || Math.abs(z - r.cz) == h;
                if (edge) {
                    for (int y = g; y <= top; y++) {
                        int along = Math.abs(x - r.cx) == h ? z - r.cz : x - r.cx;
                        w.getBlockAt(x, y, z).setType((y - g) % 8 == 0 || y == top ? trim : Math.floorMod(along, 6) == 0 && (y - g) % 8 == 4 ? light : wall, false);
                    }
                } else {
                    int fx = x - r.cx, fz = z - r.cz;
                    w.getBlockAt(x, top, z).setType(Math.floorMod(fx, 16) == 0 && Math.floorMod(fz, 16) == 0 ? light
                            : Math.floorMod(fx, 8) == 0 || Math.floorMod(fz, 8) == 0 ? wall : glass, false);
                }
            }
    }

    // ---------------------------------------------------------------- waking boxes up and putting them to sleep

    private void activate(Realm r) {
        if (r.active) return;
        r.active = true;
        if (r.def == null) return; // Box 1 and Frostpeak are always loaded
        World w = plugin.world;
        int g = BoxPlugin.GROUND;
        ticket(r, r.spawn);
        ticket(r, r.arena);
        for (Mines.Mine m : r.mines) ticket(r, new Location(w, m.cx, g, m.cz));
        Def d = r.def;
        r.ents.add(plugin.spawn.label(r.plaza.clone().add(0, 8, -9), Component.text(d.name().toUpperCase(), d.color(), TextDecoration.BOLD), 4f));
        r.ents.add(plugin.spawn.label(r.plaza.clone().add(0, 6.6, -9), Component.text("Box " + r.tier + " • Mines #" + r.mines.get(0).n + "-" + r.mines.get(r.mines.size() - 1).n
                + " • Rank " + d.rank() + "+", NamedTextColor.WHITE), 1.4f));
        r.ents.add(plugin.spawn.label(r.plaza.clone().add(0, 5.6, -9), Component.text(perkLine(r.tier), NamedTextColor.GRAY), 1.1f));
        Location p = r.plaza;
        r.ents.add(plugin.spawn.npc(w, face(p.clone().add(-6, 0, -2), p), "rshop", d.name() + " Shop", d.color(), "makena", d.genBlock()));
        r.ents.add(plugin.spawn.npc(w, face(p.clone().add(6, 0, -2), p), "rankup", "Rank Up", NamedTextColor.LIGHT_PURPLE, "zuri", Material.NETHER_STAR));
        r.ents.add(plugin.spawn.npc(w, face(p.clone().add(-6, 0, 4), p), "gate", "All Boxes", NamedTextColor.GOLD, "kai", Material.ENDER_EYE));
        r.ents.add(plugin.spawn.npc(w, face(p.clone().add(6, 0, 4), p), "garage", "Garage", NamedTextColor.YELLOW, "efe", Material.MINECART));
        for (Mines.Mine m : r.mines) {
            Location top = new Location(w, m.cx + 0.5, m.y + m.height, m.cz + 0.5);
            r.ents.add(plugin.spawn.label(top.clone().add(0, 4.6, 0), Component.text("MINE #" + m.n, m.color, TextDecoration.BOLD), 3.5f));
            r.ents.add(plugin.spawn.label(top.clone().add(0, 2.6, 0), Component.text(m.ore, NamedTextColor.WHITE).appendNewline()
                    .append(Component.text("Rank " + Mines.rankFor(m.n) + "+", NamedTextColor.YELLOW)), 1.3f));
        }
        // the Box Portal at the back of the plaza, behind where you arrive
        r.gate = plugin.portals.build(w, r.cx, g, p.getBlockZ() + 11, d.wall(), d.trim(), d.color(), r.ents);
        plugin.portals.addGate(r.gate);
        r.bossLabel = plugin.spawn.label(r.arena.clone().add(0, 7, 0), Component.text("BOSS ARENA", NamedTextColor.RED, TextDecoration.BOLD), 2f);
        r.ents.add(r.bossLabel);
        // the cubes may have been mined while nobody was here: top them up
        for (Mines.Mine m : r.mines) if (m.left < m.total()) plugin.mines.refill(w, m, false);
    }

    private static Location face(Location at, Location toward) {
        Location l = at.clone();
        l.setDirection(toward.toVector().subtract(at.toVector()).setY(0));
        l.setPitch(0);
        return l;
    }

    private void ticket(Realm r, Location l) {
        for (int dx = -1; dx <= 1; dx++)
            for (int dz = -1; dz <= 1; dz++) {
                int x = (l.getBlockX() >> 4) + dx, z = (l.getBlockZ() >> 4) + dz;
                if (r.tickets.add(((long) x << 32) | (z & 0xffffffffL))) plugin.world.addPluginChunkTicket(x, z, plugin);
            }
    }

    private void deactivate(Realm r) {
        if (!r.active) return;
        r.active = false;
        plugin.bots.sleep(r);
        plugin.boxBosses.sleep(r);
        if (r.def == null) return;
        for (Entity e : r.ents) e.remove();
        r.ents.clear();
        if (r.gate != null) plugin.portals.removeGate(r.gate);
        r.gate = null;
        r.bossLabel = null;
        for (long k : r.tickets) plugin.world.removePluginChunkTicket((int) (k >> 32), (int) k, plugin);
        r.tickets.clear();
    }

    void shutdown() {
        if (builder != null) builder.cancel();
        for (Realm r : all) deactivate(r);
    }

    static String perkLine(int tier) {
        StringBuilder s = new StringBuilder("Here: up to " + cloneCap(tier) + " clones");
        if (tier >= 15) s.append(" • Omega powers");
        else if (tier >= 10) s.append(" • Godly powers");
        else if (tier >= 5) s.append(" • Cosmic powers");
        if (tier >= 13) s.append(" • flight");
        if (tier >= 4) s.append(" • Haste " + (tier >= 12 ? "III" : tier >= 8 ? "II" : "I"));
        return s.toString();
    }

    // ---------------------------------------------------------------- every second

    void second() {
        long now = System.currentTimeMillis();
        for (Realm r : all) r.playersIn = 0;
        for (Player p : Bukkit.getOnlinePlayers()) {
            if (p.getWorld() != plugin.world) {
                where.remove(p.getUniqueId());
                continue;
            }
            int t = tierOf(p);
            Realm r = get(t);
            r.playersIn++;
            Integer old = where.put(p.getUniqueId(), t);
            if (old == null || old != t) entered(p, old == null ? 0 : old, r);
            perks(p, t);
        }
        for (Realm r : all) {
            if (r.playersIn > 0 && ready(r)) {
                activate(r);
                r.emptySince = 0;
            } else if (r.active) {
                if (r.emptySince == 0) r.emptySince = now;
                else if (now - r.emptySince > 60_000) deactivate(r);
            }
            if (r.active && r.bossLabel != null && r.bossLabel.isValid()) r.bossLabel.text(plugin.boxBosses.label(r));
        }
    }

    void quit(Player p) {
        where.remove(p.getUniqueId());
        if (p.getAllowFlight() && p.getGameMode() == GameMode.SURVIVAL) {
            p.setFlying(false);
            p.setAllowFlight(false);
        }
    }

    /** Walked or teleported into another box. */
    private void entered(Player p, int from, Realm r) {
        Profile pr = plugin.profiles.get(p);
        if (r.tier >= 2 && pr.rank < tierRank(r.tier) && !p.hasPermission("box.admin")) {
            plugin.deny(p, r.name + " needs Rank " + tierRank(r.tier));
            Bukkit.getScheduler().runTask(plugin, () -> plugin.toSpawn(p));
            return;
        }
        if (r.tier >= 2 && pr.visitedBoxes.add(r.tier)) firstVisit(p, pr, r);
        else if (from != 0 && r.def != null) {
            p.showTitle(Title.title(Component.text(r.name.toUpperCase(), r.color, TextDecoration.BOLD),
                    Component.text("Box " + r.tier + " • " + perkLine(r.tier).replace("Here: ", ""), NamedTextColor.WHITE)));
            p.playSound(p.getLocation(), Sound.BLOCK_BEACON_ACTIVATE, 0.6f, 1.2f);
        }
        plugin.clones.boxChanged(p);
        plugin.vehicles.boxChanged(p, r.tier);
        plugin.powers.boxChanged(p, r.tier);
        plugin.boxBosses.showBar(p, r);
        if (from > r.tier && from != 0) {
            List<String> left = new ArrayList<>();
            Power pw = Power.byId(pr.power);
            if (pw != null && powerTier(pw.rarity) > r.tier) left.add("your " + pw.rarity.label + " power");
            if (pr.clones > cloneCap(r.tier)) left.add((pr.clones - cloneCap(r.tier)) + " of your clones");
            for (String v : pr.vehicles) {
                Vehicles.Type vt = Vehicles.Type.byId(v);
                if (vt != null && vt.tier > r.tier) left.add("your " + vt.label);
            }
            if (!left.isEmpty())
                p.sendMessage(Component.text("⚠ " + r.name + " is a smaller box: " + String.join(", ", left) + " stay" + (left.size() == 1 && !left.get(0).contains(" of ") ? "s" : "")
                        + " behind here (too strong for it). They work again in bigger boxes.", NamedTextColor.YELLOW));
        }
        if (p.getAllowFlight() && r.tier < 13 && p.getGameMode() == GameMode.SURVIVAL && !plugin.opPowers.flying(p)) {
            p.setFlying(false);
            p.setAllowFlight(false);
            plugin.antiCheat.exempt(p, 3000);
        }
    }

    /** The first time anyone sets foot in a box: a welcome, a short tour of where things are, and a reward. */
    private void firstVisit(Player p, Profile pr, Realm r) {
        int tokens = 100 * r.tier;
        Power.Rarity key = r.tier >= 13 ? Power.Rarity.LEGENDARY : r.tier >= 8 ? Power.Rarity.EPIC : Power.Rarity.RARE;
        plugin.events.addTokens(pr, tokens);
        plugin.storage.give(p, plugin.crates.key(key, 1));
        p.showTitle(Title.title(Component.text(r.name.toUpperCase(), r.color, TextDecoration.BOLD),
                Component.text("First visit! +" + tokens + " tokens and a " + key.label + " Crate Key", NamedTextColor.GOLD)));
        p.playSound(p.getLocation(), Sound.UI_TOAST_CHALLENGE_COMPLETE, 0.7f, 1.1f);
        Mines.Mine first = r.mines.get(0), last = r.mines.get(r.mines.size() - 1);
        p.sendMessage(Component.text("━━ Welcome to " + r.name + " (Box " + r.tier + ") ━━", r.color, TextDecoration.BOLD));
        if (r.tier == 2) {
            p.sendMessage(Component.text("⛏ Mines #" + first.n + "-" + last.n + " are all around you. The Frost Shop sells the best gens.", NamedTextColor.WHITE));
            p.sendMessage(Component.text("🚂 The train takes you back to Box 1, or type /boxes to go anywhere.", NamedTextColor.GRAY));
        } else {
            p.sendMessage(Component.text("⛏ Mines #" + first.n + "-" + last.n + " ring the hall - bigger and richer than the last box's.", NamedTextColor.WHITE));
            p.sendMessage(Component.text("⚔ The Boss Arena is in the middle: " + plugin.boxBosses.bossName(r) + " wakes there now and then.", NamedTextColor.WHITE));
            p.sendMessage(Component.text("🛒 Here at the plaza: this box's Shop (its own gen and vehicle), Rank Up, Garage and All Boxes.", NamedTextColor.WHITE));
            p.sendMessage(Component.text("🌀 The Box Portal behind you (or /boxes) goes to any box you've unlocked.", NamedTextColor.GRAY));
        }
        p.sendMessage(Component.text("✦ " + perkLine(r.tier), NamedTextColor.AQUA));
        int next = nextTier(pr.rank);
        if (next > 0) p.sendMessage(Component.text("Next box: " + get(next).name + " at Rank " + tierRank(next) + ".", NamedTextColor.DARK_GRAY));
    }

    /** The first box this rank hasn't opened yet, or 0 if every box is open. */
    static int nextTier(int rank) {
        for (int t = 2; t <= tiers(); t++) if (tierRank(t) > rank) return t;
        return 0;
    }

    /** "/boxes", "/boxes 5", "/boxes ember", "/boxes next" (the newest you've unlocked), "/boxes spawn". */
    void command(Player pl, String[] args) {
        if (args.length == 0) {
            menu(pl);
            return;
        }
        String q = String.join("", args).toLowerCase().replace(" ", "").replace("'", "");
        Profile p = plugin.profiles.get(pl);
        int tier = -1;
        if (q.equals("next") || q.equals("best") || q.equals("newest") || q.equals("top")) tier = pl.hasPermission("box.admin") ? tiers() : highestTier(p.rank);
        else if (q.equals("spawn") || q.equals("home") || q.equals("box1")) tier = 1;
        else if (q.matches("(box)?\\d+")) tier = Integer.parseInt(q.replaceAll("\\D", ""));
        else for (Realm r : all) if (r.name.toLowerCase().replace(" ", "").replace("'", "").startsWith(q)) {
                tier = r.tier;
                break;
            }
        if (tier < 1 || tier > tiers()) {
            plugin.deny(pl, "No box called \"" + String.join(" ", args) + "\" - try /boxes for the list");
            return;
        }
        travel(pl, tier);
    }

    /** Tab completion for /boxes: the names of the boxes (and numbers). */
    List<String> names(String start) {
        List<String> out = new ArrayList<>();
        String s = start.toLowerCase();
        for (String x : List.of("next", "spawn")) if (x.startsWith(s)) out.add(x);
        for (Realm r : all) {
            String n = r.name.toLowerCase().replace(" ", "").replace("'", "");
            if (n.startsWith(s)) out.add(n);
        }
        for (int t = 1; t <= tiers(); t++) if (String.valueOf(t).startsWith(s) && !s.isEmpty()) out.add(String.valueOf(t));
        return out;
    }

    private void perks(Player p, int tier) {
        if (p.getGameMode() != GameMode.SURVIVAL) return;
        if (tier >= 4) p.addPotionEffect(new PotionEffect(PotionEffectType.HASTE, 60, tier >= 12 ? 2 : tier >= 8 ? 1 : 0, true, false, false));
        if (tier >= 8) p.addPotionEffect(new PotionEffect(PotionEffectType.SPEED, 60, tier >= 15 ? 1 : 0, true, false, false));
        if (tier >= 13) {
            if (!p.getAllowFlight()) {
                p.setAllowFlight(true);
                p.sendActionBar(Component.text("✈ You can fly in this box: double-tap jump", NamedTextColor.AQUA));
            }
            if (p.isFlying()) plugin.antiCheat.exempt(p, 2500);
        }
    }

    // ---------------------------------------------------------------- travel

    void travel(Player pl, int tier) {
        Realm r = get(tier);
        Profile p = plugin.profiles.get(pl);
        boolean admin = pl.hasPermission("box.admin");
        if (p.rank < tierRank(tier) && !admin) {
            plugin.deny(pl, r.name + " opens at Rank " + tierRank(tier) + " (you're Rank " + p.rank + ")");
            return;
        }
        if (!ready(r)) {
            plugin.deny(pl, r.name + " is still being built - try again in a minute");
            return;
        }
        pl.closeInventory();
        plugin.vehicles.despawn(pl);
        plugin.antiCheat.exempt(pl, 3000);
        if (tier == 1) plugin.toSpawn(pl);
        else pl.teleport(r.spawn);
        pl.playSound(pl.getLocation(), Sound.ENTITY_ENDERMAN_TELEPORT, 0.7f, 1.1f);
        pl.getWorld().spawnParticle(Particle.PORTAL, pl.getLocation().add(0, 1, 0), 60, 0.4, 0.8, 0.4, 0.4);
    }

    private static final int[] MENU_SLOTS = {10, 11, 12, 13, 14, 15, 16, 19, 20, 21, 22, 23, 24, 25, 29, 31, 33};

    /** All 17 boxes: where you can go and what's in each. */
    void menu(Player pl) {
        Profile p = plugin.profiles.get(pl);
        Menus mm = plugin.menus;
        Menus.Menu m = mm.open(pl, 5, "All Boxes");
        boolean admin = pl.hasPermission("box.admin");
        int here = tierOf(pl);
        for (int tier = 1; tier <= tiers(); tier++) {
            Realm r = get(tier);
            int need = tierRank(tier);
            boolean open = p.rank >= need || admin;
            Material icon = tier == 1 ? Material.GRASS_BLOCK : tier == 2 ? Material.PACKED_ICE : r.def.genBlock();
            List<Component> lore = new ArrayList<>();
            lore.add(Menus.t("Box " + tier + (tier == 2 ? " (Frostpeak)" : ""), NamedTextColor.GRAY));
            Mines.Mine first = r.mines.get(0), last = r.mines.get(r.mines.size() - 1);
            lore.add(Menus.t("Mines #" + first.n + "-" + last.n + (tier >= 3 ? " • " + Plots.GEN_NAMES[genTier(tier) - 1] + " Gen" : ""), NamedTextColor.WHITE));
            if (tier >= 2) lore.add(Menus.t("Boss: " + plugin.boxBosses.bossName(r), NamedTextColor.RED));
            lore.add(Menus.t(perkLine(tier).replace("Here: ", ""), NamedTextColor.AQUA));
            if (tier >= 3 && !r.built) lore.add(Menus.t("Being built...", NamedTextColor.DARK_GRAY));
            if (tier >= 2 && open && !p.visitedBoxes.contains(tier)) lore.add(Menus.t("★ Not visited yet: first visit pays tokens + a key!", NamedTextColor.GOLD));
            lore.add(open ? Menus.t(here == tier ? "You're here" : "Click to go!", NamedTextColor.GREEN) : Menus.t("Needs Rank " + need + " (you're " + p.rank + ")", NamedTextColor.RED));
            ItemStack it = Menus.item(open ? icon : Material.BARRIER, Menus.t(r.name, r.color).decorate(TextDecoration.BOLD), lore);
            if (here == tier) it.editMeta(x -> x.setEnchantmentGlintOverride(true));
            int tt = tier;
            mm.set(m, MENU_SLOTS[tier - 1], it, c -> travel(pl, tt));
        }
        int next = nextTier(p.rank);
        List<Component> how = new ArrayList<>();
        if (next > 0) {
            int from = tierRank(next - 1 >= 1 ? next - 1 : 1), to = tierRank(next);
            double f = Math.max(0, Math.min(1, (p.rank - from) / (double) Math.max(1, to - from)));
            StringBuilder bar = new StringBuilder();
            for (int i = 0; i < 10; i++) bar.append(i < Math.round(f * 10) ? '▰' : '▱');
            how.add(Menus.t("Next: " + get(next).name + " at Rank " + to, get(next).color));
            how.add(Menus.t(bar + " Rank " + p.rank + "/" + to, NamedTextColor.GRAY));
        } else how.add(Menus.t("You've unlocked every box!", NamedTextColor.GREEN));
        how.add(Menus.t("Rank up to open bigger boxes.", NamedTextColor.GRAY));
        how.add(Menus.t("Click a box below to go there.", NamedTextColor.GRAY));
        how.add(Menus.t("Box Portals at each plaza bring you here.", NamedTextColor.DARK_GRAY));
        how.add(Menus.t("Or type /boxes <name>, e.g. /boxes ember", NamedTextColor.DARK_GRAY));
        mm.set(m, 4, Menus.item(Material.COMPASS, Menus.t("How boxes work", NamedTextColor.GOLD).decorate(TextDecoration.BOLD), how), null);
        mm.set(m, 40, Menus.item(Material.ARROW, Menus.t("Back", NamedTextColor.GRAY), List.of()), c -> plugin.menus.travel(pl));
        pl.openInventory(m.inv);
    }

    // ---------------------------------------------------------------- a box's own shop

    void shop(Player pl) {
        Realm r = at(pl.getLocation());
        if (r.def == null) {
            plugin.menus.shop(pl);
            return;
        }
        Profile p = plugin.profiles.get(pl);
        Econ e = plugin.econ;
        Menus mm = plugin.menus;
        Menus.Menu m = mm.open(pl, 4, r.name + " Shop - " + Econ.money(p.balance));
        mm.set(m, 4, Menus.item(r.def.genBlock(), Menus.t(r.name, r.color).decorate(TextDecoration.BOLD),
                List.of(Menus.t("Box " + r.tier + " • Rank " + r.def.rank() + "+", NamedTextColor.GRAY), Menus.t(perkLine(r.tier), NamedTextColor.AQUA),
                        Menus.t("Boss: " + r.def.bossName(), NamedTextColor.RED))), null);
        // the box's gen
        int tier = genTier(r.tier);
        double cost = e.genCost(tier);
        boolean locked = p.rank < e.genRank(tier);
        mm.set(m, 10, Menus.item(locked ? Material.BARRIER : Plots.GEN_BLOCKS[tier - 1], Menus.t(Plots.GEN_NAMES[tier - 1] + " Gen", r.color).decorate(TextDecoration.BOLD),
                List.of(Menus.t("Makes " + Econ.money(e.genRate(tier)) + " every 5 s", NamedTextColor.GREEN), Menus.t("Gens: " + p.gens.size() + "/" + e.maxGens(p), NamedTextColor.GRAY),
                        locked ? Menus.t("Needs Rank " + e.genRank(tier), NamedTextColor.RED) : mm.price(p, cost))), c -> {
            if (locked) {
                plugin.deny(pl, "That gen needs Rank " + e.genRank(tier));
                return;
            }
            if (p.gens.size() + plugin.menus.countGenItems(pl) >= e.maxGens(p)) {
                plugin.deny(pl, "You can have " + e.maxGens(p) + " gens at your rank. Rank up for more!");
                return;
            }
            if (mm.buy(pl, p, cost)) {
                plugin.storage.give(pl, plugin.plots.genItem(tier));
                pl.sendMessage(Menus.t("Bought a " + Plots.GEN_NAMES[tier - 1] + " Gen! Place it on your plot: /plot", r.color));
            }
            shop(pl);
        });
        double rc = Math.max(1, e.rankCost(Math.min(e.maxRank, p.rank + 1)));
        double orb = Math.max(2500, rc * 0.35);
        mm.set(m, 11, Menus.item(Material.ENDER_EYE, Menus.t("Power Orb", NamedTextColor.LIGHT_PURPLE).decorate(TextDecoration.BOLD),
                List.of(Menus.t("Rolls a random superpower", NamedTextColor.GRAY), mm.price(p, orb))), c -> {
            if (mm.buy(pl, p, orb)) {
                p.orbs++;
                pl.sendMessage(Menus.t("Bought a Power Orb! /powers to open it", NamedTextColor.LIGHT_PURPLE));
            }
            shop(pl);
        });
        // the strong orbs, only in the boxes they work in
        Power.Rarity op = r.tier >= 15 ? Power.Rarity.OMEGA : r.tier >= 10 ? Power.Rarity.GODLY : r.tier >= 5 ? Power.Rarity.COSMIC : null;
        if (op != null) {
            double price = rc * (op == Power.Rarity.OMEGA ? 12 : op == Power.Rarity.GODLY ? 5 : 2);
            mm.set(m, 12, Menus.glow(Menus.item(Material.HEART_OF_THE_SEA, Menus.t(op.label + " Orb", op.color).decorate(TextDecoration.BOLD),
                    List.of(Menus.t("Rolls an " + op.label + " power (or levels one up)", NamedTextColor.GRAY),
                            Menus.t(op.label + " powers work in Box " + powerTier(op) + " and up", NamedTextColor.DARK_GRAY), mm.price(p, price))), true), c -> {
                if (mm.buy(pl, p, price)) {
                    p.addOpOrb(op, 1);
                    pl.sendMessage(Menus.t("Bought an " + op.label + " Orb! Open it in /powers", op.color));
                }
                shop(pl);
            });
        } else mm.set(m, 12, Menus.item(Material.BARRIER, Menus.t("Cosmic Orbs", Power.Rarity.COSMIC.color),
                List.of(Menus.t("Sold from Box 5 (Crystal Caverns) up", NamedTextColor.GRAY))), null);
        // keys
        Power.Rarity key = r.tier >= 13 ? Power.Rarity.LEGENDARY : r.tier >= 8 ? Power.Rarity.EPIC : Power.Rarity.RARE;
        double kp = rc * (key == Power.Rarity.LEGENDARY ? 3 : key == Power.Rarity.EPIC ? 1.2 : 0.5);
        mm.set(m, 13, Menus.item(key == Power.Rarity.LEGENDARY ? Material.OMINOUS_TRIAL_KEY : Material.TRIAL_KEY, Menus.t(key.label + " Crate Key", key.color).decorate(TextDecoration.BOLD),
                List.of(Menus.t("Open it at the crates at Box 1 spawn", NamedTextColor.GRAY), mm.price(p, kp))), c -> {
            if (mm.buy(pl, p, kp)) plugin.storage.give(pl, plugin.crates.key(key, 1));
            shop(pl);
        });
        // the box's vehicle
        Vehicles.Type vt = Vehicles.Type.forTier(r.tier);
        if (vt != null) {
            boolean owned = p.vehicles.contains(vt.name());
            double vc = plugin.vehicles.cost(vt);
            mm.set(m, 14, Menus.item(vt.icon, Menus.t(vt.label, owned ? NamedTextColor.GREEN : NamedTextColor.YELLOW).decorate(TextDecoration.BOLD),
                    List.of(Menus.t(vt.blurb, NamedTextColor.GRAY), Menus.t("Works in Box " + vt.tier + " and up", NamedTextColor.DARK_GRAY),
                            owned ? Menus.t("Click to ride!", NamedTextColor.GREEN) : p.rank < vt.rank ? Menus.t("Needs Rank " + vt.rank, NamedTextColor.RED) : mm.price(p, vc))), c -> {
                if (!owned) {
                    if (p.rank < vt.rank) {
                        plugin.deny(pl, "The " + vt.label + " needs Rank " + vt.rank);
                        return;
                    }
                    if (!mm.buy(pl, p, vc)) return;
                    p.vehicles.add(vt.name());
                }
                pl.closeInventory();
                plugin.vehicles.spawn(pl, vt);
            });
        }
        mm.set(m, 15, Menus.item(Material.PLAYER_HEAD, Menus.t("Clones: " + Math.min(p.clones, cloneCap(r.tier)) + " out here", NamedTextColor.AQUA).decorate(TextDecoration.BOLD),
                List.of(Menus.t("Up to " + cloneCap(r.tier) + " clones work in this box", NamedTextColor.GRAY), Menus.t("You have " + p.clones + " (make more: Workers)", NamedTextColor.GRAY))),
                c -> plugin.menus.workers(pl));
        mm.set(m, 16, Menus.item(Material.ENDER_EYE, Menus.t("All Boxes", NamedTextColor.GOLD).decorate(TextDecoration.BOLD),
                List.of(Menus.t("Travel to any box you've unlocked", NamedTextColor.GRAY))), c -> menu(pl));
        mm.set(m, 31, Menus.item(Material.ARROW, Menus.t("Close", NamedTextColor.GRAY), List.of()), c -> pl.closeInventory());
        pl.openInventory(m.inv);
    }

    // ---------------------------------------------------------------- for others

    /** Players in this box now. */
    List<Player> players(Realm r) {
        List<Player> out = new ArrayList<>();
        for (Player p : plugin.world.getPlayers()) if (tierOf(p) == r.tier) out.add(p);
        return out;
    }

    /** A random spot on the floor of a box, away from the walls (for bots to wander to). */
    Location randomSpot(Realm r, Random rnd) {
        World w = plugin.world;
        if (r.tier == 1) {
            double a = rnd.nextDouble() * Math.PI * 2, d = 8 + rnd.nextDouble() * 40;
            return new Location(w, Math.sin(a) * d, BoxPlugin.GROUND + 1, Math.cos(a) * d + 10);
        }
        if (r.tier == 2) {
            double a = rnd.nextDouble() * Math.PI * 2, d = 6 + rnd.nextDouble() * 34;
            return new Location(w, r.cx + Math.sin(a) * d, BoxPlugin.GROUND + 1, r.cz + Math.cos(a) * d);
        }
        int lim = r.half - 6;
        return new Location(w, r.cx + rnd.nextInt(-lim, lim + 1) + 0.5, BoxPlugin.GROUND + 1, r.cz + rnd.nextInt(-lim, lim + 1) + 0.5);
    }
}
