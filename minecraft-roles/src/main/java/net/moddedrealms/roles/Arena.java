package net.moddedrealms.roles;

import java.util.Random;
import java.util.concurrent.ThreadLocalRandom;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.type.Lantern;
import org.bukkit.generator.ChunkGenerator;
import org.bukkit.generator.WorldInfo;

/**
 * The map, built in code once in an empty world: a walled mafia-town square (streets, crates, low walls, lamp posts)
 * with a floating spawn platform above the middle. Players jump off the platform (no fall damage) to fight.
 */
final class Arena {

    static final int FLOOR = 64;          // top of the arena floor; feet at 65
    static final int R = 45;              // arena reaches -R..R
    static final int WALL = 8;            // wall height
    static final int LOBBY_Y = 90;        // top of the spawn platform; feet at 91
    static final int LOBBY_R = 8;         // platform reaches -LOBBY_R..LOBBY_R
    static final int VERSION = 2;         // bump to rebuild on start
    // the Kit Room: a closed room off the south side of the platform, barrels along its walls
    static final int ROOM_X = 7, ROOM_Z0 = LOBBY_R + 1, ROOM_Z1 = LOBBY_R + 10;

    /** A kit barrel: `kit` is "role:HITMAN" or "limited:SANTA". */
    record Barrel(int x, int z, BlockFace facing, String kit) {
    }

    static final java.util.List<Barrel> BARRELS = java.util.List.of(
            new Barrel(-6, ROOM_Z0 + 2, BlockFace.EAST, "limited:SANTA"),
            new Barrel(-6, ROOM_Z0 + 4, BlockFace.EAST, "limited:BOOTLEGGER"),
            new Barrel(-6, ROOM_Z0 + 6, BlockFace.EAST, "limited:PHANTOM"),
            new Barrel(-6, ROOM_Z0 + 8, BlockFace.EAST, "limited:KINGPIN"),
            new Barrel(6, ROOM_Z0 + 2, BlockFace.WEST, "role:MAFIA"),
            new Barrel(6, ROOM_Z0 + 4, BlockFace.WEST, "role:THUG"),
            new Barrel(6, ROOM_Z0 + 6, BlockFace.WEST, "role:SMUGGLER"),
            new Barrel(6, ROOM_Z0 + 8, BlockFace.WEST, "role:HITMAN"),
            new Barrel(3, ROOM_Z1 - 1, BlockFace.NORTH, "role:ENFORCER"),
            new Barrel(0, ROOM_Z1 - 1, BlockFace.NORTH, "role:UNDERBOSS"),
            new Barrel(-3, ROOM_Z1 - 1, BlockFace.NORTH, "role:GODFATHER"));

    static Barrel barrelAt(org.bukkit.block.Block b) {
        if (b.getY() != LOBBY_Y + 1) return null;
        for (Barrel br : BARRELS) if (br.x() == b.getX() && br.z() == b.getZ()) return br;
        return null;
    }

    private final RolesPlugin plugin;
    World world;

    Arena(RolesPlugin plugin) {
        this.plugin = plugin;
    }

    static final class Void extends ChunkGenerator {
        @Override
        public void generateNoise(WorldInfo info, Random random, int cx, int cz, ChunkData data) {
        }

        @Override
        public boolean shouldGenerateSurface() {
            return false;
        }

        @Override
        public boolean shouldGenerateCaves() {
            return false;
        }

        @Override
        public boolean shouldGenerateDecorations() {
            return false;
        }

        @Override
        public boolean shouldGenerateMobs() {
            return false;
        }

        @Override
        public boolean shouldGenerateStructures() {
            return false;
        }
    }

    Location lobby() {
        Location l = new Location(world, 0.5, LOBBY_Y + 1, 0.5);
        l.setYaw(0);
        return l;
    }

    /** On the spawn platform (the safe zone)? */
    static boolean inLobby(Location l) {
        return Math.abs(l.getX()) <= LOBBY_R + 2 && l.getZ() >= -LOBBY_R - 2 && l.getZ() <= ROOM_Z1 + 2 && l.getY() >= LOBBY_Y - 3;
    }

    /** Inside the arena walls, below the platform? */
    static boolean inArena(Location l) {
        return Math.abs(l.getX()) < R + 1 && Math.abs(l.getZ()) < R + 1 && l.getY() < LOBBY_Y - 3 && l.getY() > FLOOR - 4;
    }

    /** A random clear spot on the arena floor, away from the middle (where people land). */
    Location randomSpot() {
        ThreadLocalRandom rnd = ThreadLocalRandom.current();
        for (int i = 0; i < 40; i++) {
            int x = rnd.nextInt(-R + 3, R - 2), z = rnd.nextInt(-R + 3, R - 2);
            if (Math.abs(x) < 8 && Math.abs(z) < 8) continue;
            Block feet = world.getBlockAt(x, FLOOR + 1, z);
            if (feet.isPassable() && feet.getRelative(0, 1, 0).isPassable() && !feet.getRelative(0, -1, 0).isPassable()) {
                Location l = feet.getLocation().add(0.5, 0, 0.5);
                l.setYaw(rnd.nextFloat() * 360 - 180);
                return l;
            }
        }
        return new Location(world, 12.5, FLOOR + 1, 12.5);
    }

    // ---------------------------------------------------------------- building

    void build() {
        long t0 = System.currentTimeMillis();
        Random rnd = new Random(1907);
        // clear the box first (rebuilds)
        fill(-R - 2, FLOOR - 3, -R - 2, R + 2, LOBBY_Y + 12, R + 2, Material.AIR);
        // floor: streets in a plus, pavements round them, cobbled squares in between
        for (int x = -R; x <= R; x++)
            for (int z = -R; z <= R; z++) {
                set(x, FLOOR - 2, z, Material.STONE);
                set(x, FLOOR - 1, z, Material.STONE);
                int ax = Math.abs(x), az = Math.abs(z);
                Material m;
                if (ax <= 3 || az <= 3) m = (ax == 0 || az == 0) && ((x + z) & 3) < 2 && !(ax <= 3 && az <= 3) ? Material.YELLOW_CONCRETE : Material.GRAY_CONCRETE;
                else if (ax <= 5 || az <= 5) m = Material.SMOOTH_STONE;
                else if (ax <= 6 || az <= 6) m = Material.POLISHED_ANDESITE;
                else {
                    int r = rnd.nextInt(10);
                    m = r < 5 ? Material.STONE_BRICKS : r < 7 ? Material.CRACKED_STONE_BRICKS : r < 9 ? Material.COBBLESTONE : Material.MOSSY_STONE_BRICKS;
                }
                set(x, FLOOR, z, m);
            }
        // the crossroads in the middle: a red-brick square with a gold star where people land
        for (int x = -3; x <= 3; x++) for (int z = -3; z <= 3; z++) set(x, FLOOR, z, (Math.abs(x) + Math.abs(z)) % 2 == 0 ? Material.BRICKS : Material.RED_NETHER_BRICKS);
        set(0, FLOOR, 0, Material.GOLD_BLOCK);
        // walls with lanterns and a dark-oak trim on top
        for (int i = -R - 1; i <= R + 1; i++)
            for (int y = FLOOR - 2; y <= FLOOR + WALL; y++) {
                Material m = y == FLOOR + WALL ? Material.POLISHED_BLACKSTONE_BRICK_WALL : y == FLOOR + 1 ? Material.POLISHED_BLACKSTONE : Material.DEEPSLATE_BRICKS;
                set(i, y, -R - 1, m);
                set(i, y, R + 1, m);
                set(-R - 1, y, i, m);
                set(R + 1, y, i, m);
            }
        for (int i = -R + 4; i <= R - 4; i += 8) {
            wallLantern(i, -R, BlockFace.SOUTH);
            wallLantern(i, R, BlockFace.NORTH);
            wallLantern(-R, i, BlockFace.EAST);
            wallLantern(R, i, BlockFace.WEST);
        }
        // cover in the four squares: crate stacks, low walls, pillars, lamp posts
        for (int qx = -1; qx <= 1; qx += 2)
            for (int qz = -1; qz <= 1; qz += 2) {
                for (int n = 0; n < 9; n++) crates(qx * (9 + rnd.nextInt(R - 13)), qz * (9 + rnd.nextInt(R - 13)), rnd);
                for (int n = 0; n < 3; n++) lowWall(qx * (10 + rnd.nextInt(R - 18)), qz * (10 + rnd.nextInt(R - 18)), rnd);
                pillar(qx * 20, qz * 20);
                pillar(qx * 34, qz * 12);
                pillar(qx * 12, qz * 34);
                car(qx * 28, qz * 30, rnd);
            }
        // lamp posts along the streets
        for (int i = -R + 6; i <= R - 6; i += 10) {
            if (Math.abs(i) < 8) continue;
            lamp(4, i);
            lamp(-4, i);
            lamp(i, 4);
            lamp(i, -4);
        }
        buildLobby();
        plugin.getLogger().info("Arena built in " + (System.currentTimeMillis() - t0) + " ms");
    }

    private void buildLobby() {
        int y = LOBBY_Y;
        for (int x = -LOBBY_R; x <= LOBBY_R; x++)
            for (int z = -LOBBY_R; z <= LOBBY_R; z++) {
                int ax = Math.abs(x), az = Math.abs(z);
                Material m = ax == LOBBY_R || az == LOBBY_R ? Material.GOLD_BLOCK : (ax + az) % 4 == 0 ? Material.POLISHED_BLACKSTONE_BRICKS : Material.POLISHED_BLACKSTONE;
                set(x, y, z, m);
                set(x, y - 1, z, Material.BLACKSTONE);
                // railing with a 5-wide gap in the middle of each side: the jumps
                boolean edge = ax == LOBBY_R || az == LOBBY_R;
                boolean gap = (ax == LOBBY_R && az <= 2) || (az == LOBBY_R && ax <= 2);
                if (edge && !gap) set(x, y + 1, z, Material.DARK_OAK_FENCE);
            }
        for (int x = -2; x <= 2; x++) {
            set(x, LOBBY_Y, -LOBBY_R, Material.RED_CONCRETE);
            set(x, LOBBY_Y, LOBBY_R, Material.SPRUCE_PLANKS); // the way into the Kit Room
            set(-LOBBY_R, LOBBY_Y, x, Material.RED_CONCRETE);
            set(LOBBY_R, LOBBY_Y, x, Material.RED_CONCRETE);
        }
        // corner lamps
        for (int sx = -1; sx <= 1; sx += 2)
            for (int sz = -1; sz <= 1; sz += 2) {
                int x = sx * (LOBBY_R - 1), z = sz * (LOBBY_R - 1);
                set(x, y + 1, z, Material.DARK_OAK_FENCE);
                set(x, y + 2, z, Material.DARK_OAK_FENCE);
                set(x, y + 3, z, Material.LANTERN);
            }
        buildKitRoom();
    }

    private void buildKitRoom() {
        int y = LOBBY_Y;
        for (int x = -ROOM_X; x <= ROOM_X; x++)
            for (int z = ROOM_Z0; z <= ROOM_Z1; z++) {
                boolean wall = Math.abs(x) == ROOM_X || z == ROOM_Z0 || z == ROOM_Z1;
                set(x, y - 1, z, Material.BLACKSTONE);
                set(x, y, z, wall ? Material.POLISHED_BLACKSTONE_BRICKS : (x + z) % 2 == 0 ? Material.SPRUCE_PLANKS : Material.DARK_OAK_PLANKS);
                for (int h = 1; h <= 4; h++) {
                    boolean door = z == ROOM_Z0 && Math.abs(x) <= 2 && h <= 3;
                    set(x, y + h, z, wall && !door ? (h == 4 ? Material.DARK_OAK_PLANKS : Material.STRIPPED_DARK_OAK_LOG) : Material.AIR);
                }
                set(x, y + 5, z, (Math.abs(x) % 4 == 2 && (z - ROOM_Z0) % 4 == 2) ? Material.GLOWSTONE : Material.DARK_OAK_SLAB);
            }
        // red carpet down the middle
        for (int z = ROOM_Z0 + 1; z < ROOM_Z1; z++) set(0, y + 1, z, Material.RED_CARPET);
        for (Barrel b : BARRELS) {
            Block bl = world.getBlockAt(b.x(), y + 1, b.z());
            bl.setType(Material.BARREL, false);
            if (bl.getBlockData() instanceof org.bukkit.block.data.Directional d) {
                d.setFacing(b.facing());
                bl.setBlockData(d, false);
            }
        }
    }

    private void crates(int x, int z, Random rnd) {
        if (Math.abs(x) <= 6 || Math.abs(z) <= 6) return;
        int w = 1 + rnd.nextInt(2), d = 1 + rnd.nextInt(2);
        for (int i = 0; i < w; i++)
            for (int j = 0; j < d; j++) {
                int h = 1 + (rnd.nextInt(4) == 0 ? 1 : 0);
                for (int k = 1; k <= h; k++)
                    set(x + i, FLOOR + k, z + j, rnd.nextInt(3) == 0 ? Material.BARREL : rnd.nextBoolean() ? Material.SPRUCE_PLANKS : Material.STRIPPED_SPRUCE_WOOD);
            }
    }

    private void lowWall(int x, int z, Random rnd) {
        if (Math.abs(x) <= 7 || Math.abs(z) <= 7) return;
        boolean alongX = rnd.nextBoolean();
        int len = 4 + rnd.nextInt(3);
        for (int i = 0; i < len; i++) {
            int bx = alongX ? x + i : x, bz = alongX ? z : z + i;
            if (Math.abs(bx) <= 6 || Math.abs(bz) <= 6 || Math.abs(bx) >= R || Math.abs(bz) >= R) continue;
            set(bx, FLOOR + 1, bz, Material.BRICKS);
            set(bx, FLOOR + 2, bz, i == 0 || i == len - 1 ? Material.BRICKS : Material.BRICK_WALL);
        }
    }

    private void pillar(int x, int z) {
        for (int i = -1; i <= 1; i++)
            for (int j = -1; j <= 1; j++)
                for (int y = 1; y <= 4; y++) set(x + i, FLOOR + y, z + j, y == 4 ? Material.CHISELED_STONE_BRICKS : Material.STONE_BRICKS);
        set(x, FLOOR + 5, z, Material.LANTERN);
    }

    private void lamp(int x, int z) {
        for (int y = 1; y <= 3; y++) set(x, FLOOR + y, z, Material.DARK_OAK_FENCE);
        set(x, FLOOR + 4, z, Material.LANTERN);
    }

    /** A parked getaway car made of blocks (cover you can stand on). */
    private void car(int x, int z, Random rnd) {
        Material body = new Material[]{Material.BLACK_CONCRETE, Material.RED_CONCRETE, Material.CYAN_CONCRETE}[rnd.nextInt(3)];
        for (int i = 0; i < 5; i++)
            for (int j = 0; j < 3; j++) {
                set(x + i, FLOOR + 1, z + j, (i == 0 || i == 4) && (j == 0 || j == 2) ? Material.BLACKSTONE : body);
                if (i >= 1 && i <= 3) set(x + i, FLOOR + 2, z + j, i == 2 ? body : Material.BLACK_STAINED_GLASS);
            }
    }

    private void wallLantern(int x, int z, BlockFace towardInside) {
        int y = FLOOR + 4;
        Block b = world.getBlockAt(x + towardInside.getModX(), y, z + towardInside.getModZ());
        b.setType(Material.LANTERN, false);
        BlockData d = b.getBlockData();
        if (d instanceof Lantern l) {
            l.setHanging(false);
            b.setBlockData(l, false);
        }
        world.getBlockAt(x + towardInside.getModX(), y - 1, z + towardInside.getModZ()).setType(Material.POLISHED_BLACKSTONE_BRICKS, false);
    }

    private void set(int x, int y, int z, Material m) {
        world.getBlockAt(x, y, z).setType(m, false);
    }

    private void fill(int x0, int y0, int z0, int x1, int y1, int z1, Material m) {
        for (int x = x0; x <= x1; x++) for (int y = y0; y <= y1; y++) for (int z = z0; z <= z1; z++) {
            Block b = world.getBlockAt(x, y, z);
            if (b.getType() != m) b.setType(m, false);
        }
    }
}
