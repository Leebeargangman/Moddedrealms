package net.moddedrealms.minigames;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.title.Title;
import org.bukkit.Bukkit;
import org.bukkit.FluidCollisionMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.Tag;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.Orientable;
import org.bukkit.block.data.type.Leaves;
import org.bukkit.entity.Entity;
import org.bukkit.entity.FallingBlock;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.util.RayTraceResult;
import org.bukkit.util.Vector;

/**
 * Hide and Seek in a little market village. Hiders turn into a block (a barrel, a hay bale, a pumpkin...): it follows
 * them while they move, and when they stand still for a moment it locks into a real block. Seekers wait blindfolded
 * while the hiders hide, then tap blocks to find them: three hits and a hider is caught and joins the seekers.
 * Any hider still free when the time runs out wins. Everything works with taps: long-press a block to look like it.
 */
final class HideSeek extends Match {

    static final int SIZE = 40;
    static final Material[] PROPS = {Material.BARREL, Material.HAY_BLOCK, Material.PUMPKIN, Material.MELON, Material.CRAFTING_TABLE,
            Material.BOOKSHELF, Material.OAK_LOG, Material.COMPOSTER, Material.FURNACE, Material.OAK_LEAVES, Material.MOSS_BLOCK,
            Material.SMOKER, Material.LOOM};
    static final int HEARTS = 3;

    static final class Disguise {
        Material block;
        FallingBlock fb;
        Block locked;      // the real block while hidden
        Location lockAt;
        long stillSince;
        Location lastPos;
        int hp = HEARTS;
        long hurtUntil;
        long changedAt = -1000;
    }

    Grid grid;
    final Set<Participant> seekers = new LinkedHashSet<>();
    final Map<Participant, Disguise> disguises = new HashMap<>();
    private final Map<Participant, HideBrain> brains = new HashMap<>();
    private final Map<Participant, Long> nextHit = new HashMap<>();
    long releaseAt, endTick;
    private boolean released;

    HideSeek(MinigamesPlugin plugin, int slot) {
        super(plugin, GameType.HIDE, slot);
    }

    // ------------------------------------------------------------ the map

    /** The built-in village: houses with two doors, market stalls, hay, pumpkins, trees and a well in the middle. */
    static void buildArena(Location o) {
        World w = o.getWorld();
        int ox = o.getBlockX(), oy = o.getBlockY(), oz = o.getBlockZ();
        Random r = new Random(42);
        for (int x = -2; x < SIZE + 2; x++)
            for (int z = -2; z < SIZE + 2; z++)
                for (int y = oy - 2; y <= oy + 9; y++) w.getBlockAt(ox + x, y, oz + z).setType(Material.AIR, false);
        for (int x = 0; x < SIZE; x++) {
            for (int z = 0; z < SIZE; z++) {
                boolean edge = x == 0 || z == 0 || x == SIZE - 1 || z == SIZE - 1;
                w.getBlockAt(ox + x, oy - 1, oz + z).setType(Material.DIRT, false);
                Material floor = Material.GRASS_BLOCK;
                boolean pathX = z >= 18 && z <= 21, pathZ = x >= 18 && x <= 21;
                if (pathX || pathZ) floor = Material.DIRT_PATH;
                else if (z == 17 || z == 22 || x == 17 || x == 22) floor = r.nextInt(3) == 0 ? Material.COARSE_DIRT : Material.GRASS_BLOCK;
                double d = Math.hypot(x + 0.5 - 20, z + 0.5 - 20);
                if (d < 6.5) floor = ((x + z) & 1) == 0 ? Material.STONE_BRICKS : Material.POLISHED_ANDESITE;
                w.getBlockAt(ox + x, oy, oz + z).setType(floor, false);
                if (edge) {
                    for (int y = 1; y <= 3; y++) w.getBlockAt(ox + x, oy + y, oz + z).setType(r.nextInt(10) < 3 ? Material.MOSSY_STONE_BRICKS : Material.STONE_BRICKS, false);
                    for (int y = 4; y <= 8; y++) w.getBlockAt(ox + x, oy + y, oz + z).setType(Material.BARRIER, false);
                }
            }
        }
        // the well
        for (int x = 18; x <= 21; x++) {
            for (int z = 18; z <= 21; z++) {
                boolean ring = x == 18 || x == 21 || z == 18 || z == 21;
                if (!ring) {
                    w.getBlockAt(ox + x, oy - 1, oz + z).setType(Material.STONE, false);
                    w.getBlockAt(ox + x, oy, oz + z).setType(Material.WATER, false);
                    continue;
                }
                boolean corner = (x == 18 || x == 21) && (z == 18 || z == 21);
                w.getBlockAt(ox + x, oy + 1, oz + z).setType(Material.COBBLESTONE_WALL, false);
                if (corner) for (int y = 2; y <= 3; y++) w.getBlockAt(ox + x, oy + y, oz + z).setType(Material.OAK_FENCE, false);
            }
        }
        for (int x = 18; x <= 21; x++) for (int z = 18; z <= 21; z++) w.getBlockAt(ox + x, oy + 4, oz + z).setType(Material.OAK_SLAB, false);
        // houses
        Material[] planks = {Material.OAK_PLANKS, Material.SPRUCE_PLANKS, Material.BIRCH_PLANKS, Material.DARK_OAK_PLANKS};
        int[][] houses = {{9, 9}, {30, 9}, {9, 30}, {30, 30}};
        Material[] inside = {Material.BOOKSHELF, Material.CRAFTING_TABLE, Material.FURNACE, Material.BARREL, Material.SMOKER, Material.LOOM,
                Material.COMPOSTER, Material.BOOKSHELF, Material.BARREL};
        for (int i = 0; i < houses.length; i++) {
            int cx = houses[i][0], cz = houses[i][1];
            int doorX = cx < 20 ? 4 : -4, doorZ = cz < 20 ? 4 : -4; // the walls facing the paths
            for (int dx = -4; dx <= 4; dx++) {
                for (int dz = -4; dz <= 4; dz++) {
                    int x = ox + cx + dx, z = oz + cz + dz;
                    w.getBlockAt(x, oy, z).setType(planks[(i + 1) % 4], false);
                    w.getBlockAt(x, oy + 4, z).setType(Material.SPRUCE_PLANKS, false);
                    boolean wall = Math.abs(dx) == 4 || Math.abs(dz) == 4;
                    if (!wall) continue;
                    boolean door = (dx == doorX && Math.abs(dz) <= 1) || (dz == doorZ && Math.abs(dx) <= 1);
                    for (int y = 1; y <= 3; y++) {
                        Material m;
                        if (door) m = Material.AIR;
                        else if (Math.abs(dx) == 4 && Math.abs(dz) == 4) m = Material.OAK_LOG;
                        else if (y == 2 && (Math.abs(dx) == 2 || Math.abs(dz) == 2)) m = Material.GLASS_PANE;
                        else m = planks[i];
                        w.getBlockAt(x, oy + y, z).setType(m, false);
                    }
                }
            }
            for (int dx = -3; dx <= 3; dx++) {
                for (int dz = -3; dz <= 3; dz++) {
                    if (Math.abs(dx) != 3 && Math.abs(dz) != 3) continue;
                    boolean byDoor = (Math.signum(dx) == Math.signum(doorX) && Math.abs(dx) == 3 && Math.abs(dz) <= 1)
                            || (Math.signum(dz) == Math.signum(doorZ) && Math.abs(dz) == 3 && Math.abs(dx) <= 1);
                    if (byDoor || r.nextInt(100) >= 50) continue;
                    Material m = inside[r.nextInt(inside.length)];
                    w.getBlockAt(ox + cx + dx, oy + 1, oz + cz + dz).setType(m, false);
                    if (m == Material.BOOKSHELF && r.nextInt(3) == 0) w.getBlockAt(ox + cx + dx, oy + 2, oz + cz + dz).setType(Material.BOOKSHELF, false);
                }
            }
        }
        // market stalls along the paths
        int[][] stalls = {{16, 3, 1}, {23, 3, 1}, {16, 34, 1}, {23, 34, 1}, {3, 16, 0}, {34, 16, 0}, {3, 23, 0}, {34, 23, 0}};
        Material[] wool = {Material.RED_WOOL, Material.YELLOW_WOOL, Material.LIGHT_BLUE_WOOL, Material.LIME_WOOL, Material.ORANGE_WOOL,
                Material.MAGENTA_WOOL, Material.WHITE_WOOL, Material.PINK_WOOL};
        Material[] goods = {Material.BARREL, Material.HAY_BLOCK, Material.MELON, Material.PUMPKIN, Material.BARREL};
        for (int i = 0; i < stalls.length; i++) {
            int sx = stalls[i][0], sz = stalls[i][1];
            boolean alongZ = stalls[i][2] == 1;
            for (int k = 0; k < 3; k++) {
                int x = ox + sx + (alongZ ? 0 : k), z = oz + sz + (alongZ ? k : 0);
                w.getBlockAt(x, oy + 1, z).setType(goods[r.nextInt(goods.length)], false);
                if (k != 1) w.getBlockAt(x, oy + 2, z).setType(Material.OAK_FENCE, false);
                w.getBlockAt(x, oy + 3, z).setType(wool[i], false);
            }
        }
        // lamps round the plaza
        for (int[] p : new int[][] {{14, 14}, {25, 14}, {14, 25}, {25, 25}}) {
            for (int y = 1; y <= 2; y++) w.getBlockAt(ox + p[0], oy + y, oz + p[1]).setType(Material.OAK_FENCE, false);
            w.getBlockAt(ox + p[0], oy + 3, oz + p[1]).setType(Material.LANTERN, false);
        }
        // trees
        for (int[] p : new int[][] {{4, 4}, {35, 4}, {4, 35}, {35, 35}, {26, 15}, {13, 24}}) {
            int x = ox + p[0], z = oz + p[1];
            for (int y = 1; y <= 4; y++) w.getBlockAt(x, oy + y, z).setType(Material.OAK_LOG, false);
            for (int dx = -2; dx <= 2; dx++)
                for (int dz = -2; dz <= 2; dz++)
                    for (int y = 4; y <= 6; y++) {
                        int rad = y == 6 ? 1 : 2;
                        if (Math.abs(dx) > rad || Math.abs(dz) > rad || (Math.abs(dx) == 2 && Math.abs(dz) == 2)) continue;
                        Block b = w.getBlockAt(x + dx, oy + y, z + dz);
                        if (b.getType().isAir() && inside(p[0] + dx, p[1] + dz)) b.setBlockData(leaves(), false);
                    }
        }
        // garden clutter on the grass
        Material[] clutter = {Material.HAY_BLOCK, Material.HAY_BLOCK, Material.PUMPKIN, Material.PUMPKIN, Material.MELON, Material.OAK_LEAVES,
                Material.OAK_LEAVES, Material.MOSS_BLOCK, Material.OAK_LOG, Material.COMPOSTER, Material.BARREL};
        int placed = 0;
        for (int tries = 0; tries < 600 && placed < 70; tries++) {
            int x = 2 + r.nextInt(SIZE - 4), z = 2 + r.nextInt(SIZE - 4);
            boolean ok = true;
            for (int[] d : new int[][] {{0, 0}, {1, 0}, {-1, 0}, {0, 1}, {0, -1}}) {
                Block f = w.getBlockAt(ox + x + d[0], oy, oz + z + d[1]);
                if (f.getType() != Material.GRASS_BLOCK || !f.getRelative(0, 1, 0).getType().isAir()) ok = false;
            }
            if (!ok) continue;
            Material m = clutter[r.nextInt(clutter.length)];
            Block b = w.getBlockAt(ox + x, oy + 1, oz + z);
            b.setBlockData(data(m), false);
            if (m == Material.OAK_LOG && b.getBlockData() instanceof Orientable or) {
                or.setAxis(r.nextBoolean() ? org.bukkit.Axis.X : org.bukkit.Axis.Z);
                b.setBlockData(or, false);
            }
            if (m == Material.HAY_BLOCK && r.nextInt(3) == 0) b.getRelative(0, 1, 0).setType(Material.HAY_BLOCK, false);
            placed++;
        }
    }

    private static boolean inside(int x, int z) {
        return x > 0 && z > 0 && x < SIZE - 1 && z < SIZE - 1;
    }

    private static BlockData leaves() {
        BlockData d = Material.OAK_LEAVES.createBlockData();
        if (d instanceof Leaves l) l.setPersistent(true);
        return d;
    }

    static BlockData data(Material m) {
        return Tag.LEAVES.isTagged(m) ? leavesOf(m) : m.createBlockData();
    }

    private static BlockData leavesOf(Material m) {
        BlockData d = m.createBlockData();
        if (d instanceof Leaves l) l.setPersistent(true);
        return d;
    }

    /** Blocks a hider can copy: whole-looking blocks, not walls, glass panes, fences, doors or barriers. */
    static boolean copyable(Material m) {
        if (m == null || !m.isBlock() || m == Material.BARRIER || m == Material.WATER) return false;
        if (Tag.LEAVES.isTagged(m)) return true;
        if (!m.isSolid()) return false;
        return !(Tag.DOORS.isTagged(m) || Tag.TRAPDOORS.isTagged(m) || Tag.FENCES.isTagged(m) || Tag.WALLS.isTagged(m)
                || Tag.SLABS.isTagged(m) || Tag.STAIRS.isTagged(m) || Tag.ALL_SIGNS.isTagged(m) || m == Material.GLASS_PANE
                || m == Material.LANTERN || m == Material.DIRT_PATH);
    }

    static String nameOf(Material m) {
        String s = m.name().toLowerCase(java.util.Locale.ROOT).replace('_', ' ');
        return Character.toUpperCase(s.charAt(0)) + s.substring(1);
    }

    // ------------------------------------------------------------ the match

    @Override
    void prepareArena() {
        plugin.maps().rebuildArena(type, slot); // a fresh village (nothing a crash left behind)
        grid = new Grid(origin.getWorld(), origin.getBlockX(), origin.getBlockY(), origin.getBlockZ(), SIZE, SIZE);
        // the seekers' waiting box, high above the village
        World w = origin.getWorld();
        int cx = origin.getBlockX() + 20, cy = origin.getBlockY() + 12, cz = origin.getBlockZ() + 20;
        for (int x = -2; x <= 2; x++)
            for (int z = -2; z <= 2; z++)
                for (int y = -1; y <= 3; y++) {
                    boolean shell = y == -1 || y == 3 || Math.abs(x) == 2 || Math.abs(z) == 2;
                    w.getBlockAt(cx + x, cy + y, cz + z).setType(shell ? Material.BARRIER : Material.AIR, false);
                }
    }

    private Location cage() {
        return origin.clone().add(20.5, 12, 20.5);
    }

    @Override
    Location waitingSpot(int index) {
        double a = Math.toRadians(index * 137.5);
        double r = 3.6 + (index % 3) * 1.0;
        Location l = origin.clone().add(20 - Math.sin(a) * r, 1, 20 + Math.cos(a) * r);
        l.setYaw((float) Math.toDegrees(Math.atan2(Math.sin(a), -Math.cos(a))));
        return l;
    }

    @Override
    boolean lobbyWalkable(Location a, Location b) {
        double dx = b.getX() - origin.getX() - 20, dz = b.getZ() - origin.getZ() - 20;
        return Math.hypot(dx, dz) < 6 && super.lobbyWalkable(a, b);
    }

    @Override
    void onBotJoined(Participant p) {
        brains.put(p, new HideBrain(this, p));
    }

    int hideSeconds() {
        return Math.max(10, cfg().getInt("hide-seconds", 30));
    }

    @Override
    void onStart() {
        List<Participant> all = new ArrayList<>(alive());
        Collections.shuffle(all);
        int n = Math.max(1, (int) Math.round(all.size() / 5.0));
        seekers.clear();
        for (int i = 0; i < n && i < all.size() - 1; i++) seekers.add(all.get(i));
        releaseAt = t + 20L * hideSeconds();
        endTick = releaseAt + 20L * Math.max(60, cfg().getInt("seek-seconds", 150));
        List<String> humanNames = new ArrayList<>();
        for (Participant p : players) if (!p.isBot()) humanNames.add(p.name);
        for (Participant p : all) {
            if (p.isBot()) {
                p.bot.setNameVisible(false);
                brains.computeIfAbsent(p, k -> new HideBrain(this, k));
            }
            Player pl = p.player();
            if (pl != null) plugin.board().hideNames(pl, true, humanNames);
            if (seekers.contains(p)) {
                LivingEntity e = p.entity();
                if (e != null) e.teleport(cage());
                if (pl != null) {
                    pl.getInventory().clear();
                    pl.getInventory().setItem(8, Items.leave());
                    pl.addPotionEffect(new PotionEffect(PotionEffectType.BLINDNESS, 20 * (hideSeconds() + 2), 0, false, false));
                    pl.showTitle(Title.title(Component.text("YOU'RE A SEEKER", NamedTextColor.RED, TextDecoration.BOLD),
                            Component.text("Wait " + hideSeconds() + "s while they hide...", NamedTextColor.GRAY), times(3)));
                }
            } else {
                Material m = PROPS[rnd(PROPS.length)];
                disguise(p, m);
                if (pl != null) {
                    pl.getInventory().clear();
                    pl.getInventory().setItem(0, Items.make(Material.ARMOR_STAND, "disguise", Component.text("Change disguise", NamedTextColor.GREEN, TextDecoration.BOLD),
                            "Right-click (hold on phones) to pick a block.", "Or right-click any block to look like it."));
                    pl.getInventory().setItem(8, Items.leave());
                    pl.getInventory().setHeldItemSlot(4);
                    pl.showTitle(Title.title(Component.text("HIDE!", NamedTextColor.GREEN, TextDecoration.BOLD),
                            Component.text("You're a " + nameOf(m) + ". Stand still to lock in place.", NamedTextColor.GRAY), times(4)));
                }
            }
            HideBrain b = brains.get(p);
            if (b != null) b.start(seekers.contains(p));
        }
        broadcast(Component.text("» ", NamedTextColor.GOLD).append(Component.text(seekers.size() == 1 ? "1 seeker" : seekers.size() + " seekers", NamedTextColor.RED))
                .append(Component.text(" will be let out in " + hideSeconds() + " seconds. Hiders: long-press any block to look like it!", NamedTextColor.YELLOW)));
    }

    private static Title.Times times(int s) {
        return Title.Times.times(Duration.ofMillis(200), Duration.ofSeconds(s), Duration.ofMillis(500));
    }

    boolean hider(Participant p) {
        return p != null && !p.gone && disguises.containsKey(p);
    }

    List<Participant> hiders() {
        List<Participant> l = new ArrayList<>();
        for (Participant p : players) if (hider(p)) l.add(p);
        return l;
    }

    boolean seeking() {
        return released && state == State.PLAYING;
    }

    @Override
    void tickGame() {
        if (!released && t >= releaseAt) release();
        if (!released && t % 10 == 0) {
            for (Participant s : seekers) {
                LivingEntity e = s.entity();
                if (e != null && e.getLocation().distanceSquared(cage()) > 4) e.teleport(cage());
            }
        }
        for (Participant p : new ArrayList<>(disguises.keySet())) {
            if (p.gone) continue;
            updateDisguise(p, disguises.get(p));
        }
        for (HideBrain b : new ArrayList<>(brains.values())) b.tick(t);
        // the last minute: hiders make a noise every 20 seconds
        long left = endTick - t;
        if (released && left <= 20 * 60 && left > 0 && left % (20 * 20) == 0) {
            for (Participant p : hiders()) {
                Location l = p.loc();
                if (l == null) continue;
                l.getWorld().playSound(l, Sound.BLOCK_NOTE_BLOCK_BELL, 1.2f, 0.6f + rnd(8) * 0.1f);
                l.getWorld().spawnParticle(Particle.NOTE, l.clone().add(0, 1.3, 0), 4, 0.3, 0.2, 0.3, 1);
            }
            broadcast(Component.text("♪ ", NamedTextColor.LIGHT_PURPLE).append(Component.text("The hiders made a noise! Listen...", NamedTextColor.GRAY)));
        }
        if (t % 10 == 0) bars();
        int hidersLeft = hiders().size();
        if (hidersLeft == 0) {
            finish(new ArrayList<>(seekers), Component.text("The seekers found everyone!", NamedTextColor.RED, TextDecoration.BOLD));
        } else if (seekers.isEmpty()) {
            finish(hiders(), Component.text("The seekers left: the hiders win!", NamedTextColor.GREEN, TextDecoration.BOLD));
        } else if (t >= endTick) {
            finish(hiders(), Component.text("Time's up: the hiders win!", NamedTextColor.GREEN, TextDecoration.BOLD));
        }
    }

    private void release() {
        released = true;
        int i = 0;
        for (Participant s : seekers) {
            LivingEntity e = s.entity();
            if (e != null) e.teleport(waitingSpot(i++));
            armSeeker(s);
            Player pl = s.player();
            if (pl != null) {
                pl.removePotionEffect(PotionEffectType.BLINDNESS);
                pl.showTitle(Title.title(Component.text("SEEK!", NamedTextColor.RED, TextDecoration.BOLD),
                        Component.text("Tap blocks that look out of place", NamedTextColor.GRAY), times(2)));
            }
        }
        for (Player pl : humansOnline()) pl.playSound(pl.getLocation(), Sound.ENTITY_ELDER_GUARDIAN_CURSE, 0.5f, 1.4f);
        broadcast(Component.text("» ", NamedTextColor.GOLD).append(Component.text("The seekers are out! " + hiders().size() + " hiders to find.", NamedTextColor.RED)));
    }

    private void armSeeker(Participant s) {
        Player pl = s.player();
        if (pl != null) {
            pl.getInventory().clear();
            pl.getInventory().setItem(0, Items.make(Material.IRON_SWORD, "seeker", Component.text("Seeker's sword", NamedTextColor.RED, TextDecoration.BOLD),
                    "Tap a block (or anything) to hit it.", HEARTS + " hits catch a hider."));
            pl.getInventory().setItem(8, Items.leave());
            pl.getInventory().setHeldItemSlot(0);
        } else if (s.isBot()) {
            s.bot.hold(Material.IRON_SWORD);
        }
    }

    private void bars() {
        for (Player pl : humansOnline()) {
            Participant me = of(pl);
            if (me == null) continue;
            Disguise d = disguises.get(me);
            if (d != null) {
                Component hp = Component.text("❤".repeat(Math.max(0, d.hp)), NamedTextColor.RED).append(Component.text("❤".repeat(HEARTS - Math.max(0, d.hp)), NamedTextColor.DARK_GRAY));
                Component state = d.locked != null ? Component.text("  HIDDEN as " + nameOf(d.block), NamedTextColor.GREEN)
                        : Component.text("  " + nameOf(d.block) + " · stand still to hide", NamedTextColor.YELLOW);
                pl.sendActionBar(hp.append(state));
            } else if (!released) {
                pl.sendActionBar(Component.text("Let out in " + secondsLeft(releaseAt) + "s", NamedTextColor.RED));
            } else {
                pl.sendActionBar(Component.text(hiders().size() + " hiders left · " + secondsLeft(endTick) + "s", NamedTextColor.RED));
            }
        }
    }

    // ------------------------------------------------------------ disguises

    void disguise(Participant p, Material m) {
        Disguise d = disguises.computeIfAbsent(p, k -> new Disguise());
        d.block = m;
        d.stillSince = t;
        LivingEntity e = p.entity();
        if (e != null) e.setInvisible(true);
        if (d.locked != null) {
            d.locked.setBlockData(data(m), false);
            Player pl = p.player();
            if (pl != null) hideOwnBlock(pl, d.locked);
        } else {
            removeFb(d);
            spawnFb(p, d);
        }
    }

    /** A hider picked a new look (the menu, or long-pressing a block). */
    void changeDisguise(Participant p, Material m) {
        Disguise d = disguises.get(p);
        if (d == null || state != State.PLAYING || !copyable(m)) return;
        Player pl = p.player();
        if (t - d.changedAt < 40) {
            if (pl != null) pl.sendActionBar(Component.text("Wait a moment before changing again", NamedTextColor.RED));
            return;
        }
        if (d.block == m) return;
        d.changedAt = t;
        disguise(p, m);
        if (pl != null) {
            pl.playSound(pl.getLocation(), Sound.ENTITY_ILLUSIONER_MIRROR_MOVE, 0.7f, 1.4f);
            pl.sendActionBar(Component.text("You're a " + nameOf(m) + " now", NamedTextColor.GREEN));
        }
    }

    private void spawnFb(Participant p, Disguise d) {
        Location l = p.loc();
        if (l == null) return;
        Location at = l.clone();
        at.setYaw(0);
        at.setPitch(0);
        d.fb = at.getWorld().spawnFallingBlock(at, data(d.block));
        d.fb.setGravity(false);
        d.fb.setDropItem(false);
        d.fb.setCancelDrop(true);
        d.fb.setHurtEntities(false);
        d.fb.shouldAutoExpire(false);
        d.fb.setPersistent(false);
        d.fb.setInvulnerable(true);
        d.fb.setVelocity(new Vector());
        d.fb.getPersistentDataContainer().set(plugin.corpseKey, PersistentDataType.STRING, "disguise");
    }

    private static void removeFb(Disguise d) {
        if (d.fb != null && d.fb.isValid()) d.fb.remove();
        d.fb = null;
    }

    boolean isDisguiseBlock(FallingBlock fb) {
        for (Disguise d : disguises.values()) if (d.fb == fb) return true;
        return false;
    }

    private void updateDisguise(Participant p, Disguise d) {
        LivingEntity e = p.entity();
        if (e == null) return;
        Location l = e.getLocation();
        boolean moved = d.lastPos == null || d.lastPos.getWorld() != l.getWorld()
                || Math.hypot(l.getX() - d.lastPos.getX(), l.getZ() - d.lastPos.getZ()) > 0.06 || Math.abs(l.getY() - d.lastPos.getY()) > 0.08;
        d.lastPos = l;
        if (d.locked != null) {
            if (Math.hypot(l.getX() - d.lockAt.getX(), l.getZ() - d.lockAt.getZ()) > 0.45 || Math.abs(l.getY() - d.lockAt.getY()) > 0.6) {
                unlock(p, d);
            } else if (t % 20 == 0) {
                Player pl = p.player();
                if (pl != null) hideOwnBlock(pl, d.locked);
            }
            return;
        }
        if (moved) d.stillSince = t;
        if (d.fb == null || !d.fb.isValid()) spawnFb(p, d);
        else {
            Location at = l.clone();
            at.setYaw(0);
            at.setPitch(0);
            d.fb.teleport(at);
            d.fb.setVelocity(new Vector());
        }
        if (t - d.stillSince >= 30 && e.isOnGround()) lock(p, d, l);
    }

    private void lock(Participant p, Disguise d, Location l) {
        Block b = l.getBlock();
        if (!b.getType().isAir() || !b.getRelative(0, -1, 0).getType().isSolid()) {
            d.stillSince = t; // try again in a moment (standing on something odd)
            return;
        }
        Location c = b.getLocation().add(0.5, 0, 0.5);
        c.setYaw(l.getYaw());
        c.setPitch(l.getPitch());
        LivingEntity e = p.entity();
        if (e != null && Math.hypot(l.getX() - c.getX(), l.getZ() - c.getZ()) > 0.05) e.teleport(c);
        b.setBlockData(data(d.block), false);
        d.locked = b;
        d.lockAt = c;
        d.lastPos = c;
        removeFb(d);
        grid.refresh(b.getX() - grid.x0, b.getZ() - grid.z0);
        Player pl = p.player();
        if (pl != null) {
            hideOwnBlock(pl, b);
            pl.playSound(pl.getLocation(), Sound.BLOCK_WOOD_PLACE, 0.4f, 1.6f);
        }
    }

    /** The hider's own client mustn't see the block they're in (it would push them out of it). */
    private void hideOwnBlock(Player pl, Block b) {
        BlockData air = Material.AIR.createBlockData();
        Location at = b.getLocation();
        pl.sendBlockChange(at, air);
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (pl.isOnline() && b.getType() != Material.AIR) pl.sendBlockChange(at, air);
        }, 1L);
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (pl.isOnline() && b.getType() != Material.AIR) pl.sendBlockChange(at, air);
        }, 3L);
    }

    private void unlock(Participant p, Disguise d) {
        if (d.locked == null) return;
        if (d.locked.getType() == d.block) d.locked.setType(Material.AIR, false);
        grid.refresh(d.locked.getX() - grid.x0, d.locked.getZ() - grid.z0);
        d.locked = null;
        d.lockAt = null;
        d.stillSince = t;
        spawnFb(p, d);
    }

    /** Back to a normal player or bot: no block, visible. */
    private void undisguise(Participant p) {
        Disguise d = disguises.remove(p);
        if (d == null) return;
        if (d.locked != null) {
            if (d.locked.getType() == d.block) d.locked.setType(Material.AIR, false);
            if (grid != null) grid.refresh(d.locked.getX() - grid.x0, d.locked.getZ() - grid.z0);
        }
        removeFb(d);
        LivingEntity e = p.entity();
        if (e != null) e.setInvisible(false);
    }

    // ------------------------------------------------------------ seeking

    Participant hiderOf(Entity e) {
        if (e == null) return null;
        for (Map.Entry<Participant, Disguise> en : disguises.entrySet()) {
            if (en.getValue().fb == e || en.getKey().entity() == e) return en.getKey();
        }
        return null;
    }

    Participant hiderAt(Block b) {
        for (Map.Entry<Participant, Disguise> en : disguises.entrySet()) if (b.equals(en.getValue().locked)) return en.getKey();
        return null;
    }

    /** A seeker swung (a tap, a click, a hit): whatever is in front of them within reach gets hit. */
    void swing(Participant s) {
        if (!seeking() || !seekers.contains(s)) return;
        if (t < nextHit.getOrDefault(s, 0L)) return;
        nextHit.put(s, t + 6);
        LivingEntity e = s.entity();
        if (e == null) return;
        Location eye = e.getEyeLocation();
        RayTraceResult r = e.getWorld().rayTrace(eye, eye.getDirection(), 4.2, FluidCollisionMode.NEVER, true, 0.2,
                x -> x != e && hiderOf(x) != null);
        if (r == null) return;
        Participant v = r.getHitEntity() != null ? hiderOf(r.getHitEntity()) : r.getHitBlock() != null ? hiderAt(r.getHitBlock()) : null;
        if (v != null) {
            hit(s, v);
        } else if (r.getHitBlock() != null && copyable(r.getHitBlock().getType())) {
            Location at = r.getHitBlock().getLocation().add(0.5, 0.5, 0.5);
            at.getWorld().spawnParticle(Particle.SMOKE, at, 3, 0.2, 0.2, 0.2, 0.01);
            Player pl = s.player();
            if (pl != null) pl.playSound(at, Sound.BLOCK_WOOD_HIT, 0.6f, 0.7f);
        }
    }

    void hit(Participant s, Participant v) {
        Disguise d = disguises.get(v);
        if (d == null || t < d.hurtUntil || !seeking()) return;
        d.hp--;
        d.hurtUntil = t + 16;
        if (d.locked != null) unlock(v, d);
        Location l = v.loc();
        Location sl = s.loc();
        if (l != null) {
            l.getWorld().playSound(l, Sound.ENTITY_PLAYER_HURT, 1f, 1f);
            l.getWorld().spawnParticle(Particle.DAMAGE_INDICATOR, l.clone().add(0, 0.8, 0), 6, 0.3, 0.3, 0.3, 0.1);
            LivingEntity e = v.entity();
            if (e != null && sl != null) {
                Vector away = l.toVector().subtract(sl.toVector()).setY(0);
                if (away.lengthSquared() > 1e-4) e.setVelocity(away.normalize().multiply(0.45).setY(0.32));
            }
        }
        Player vp = v.player();
        if (vp != null) vp.showTitle(Title.title(Component.empty(), Component.text("FOUND! Run! " + d.hp + " ❤ left", NamedTextColor.RED, TextDecoration.BOLD), times(1)));
        Player sp = s.player();
        if (sp != null) sp.sendActionBar(Component.text("Hit " + v.name + "! " + Math.max(0, d.hp) + " ❤ left", NamedTextColor.GOLD));
        HideBrain b = brains.get(v);
        if (b != null) b.hurt(sl);
        if (d.hp <= 0) caught(v, s);
    }

    private void caught(Participant v, Participant by) {
        undisguise(v);
        if (by != null) by.kills++;
        seekers.add(v);
        armSeeker(v);
        int left = hiders().size();
        broadcast((by == null ? Component.empty() : by.display(NamedTextColor.RED).append(Component.text(" found ", NamedTextColor.GRAY)))
                .append(v.display(NamedTextColor.GREEN)).append(Component.text("! " + left + (left == 1 ? " hider" : " hiders") + " left", NamedTextColor.YELLOW)));
        Player pl = v.player();
        if (pl != null) {
            pl.showTitle(Title.title(Component.text("CAUGHT!", NamedTextColor.RED, TextDecoration.BOLD),
                    Component.text("Now you're a seeker: find the others!", NamedTextColor.GRAY), times(3)));
        }
        HideBrain b = brains.get(v);
        if (b != null) b.becomeSeeker();
        if (v.isBot() && chance(plugin.getConfig().getDouble("bots.chat-chance", 0.35))) botSay(v, pick("noo", "how", "rip", "dang", "nooo", "ugh"), 10 + rnd(40));
    }

    /** A hider long-pressed a block: look like it. */
    void copy(Participant p, Block b) {
        if (b == null || !hider(p)) return;
        if (!copyable(b.getType())) {
            Player pl = p.player();
            if (pl != null) pl.sendActionBar(Component.text("You can't be that block", NamedTextColor.RED));
            return;
        }
        changeDisguise(p, b.getType());
    }

    // ------------------------------------------------------------ the disguise menu

    static final class PropMenu implements InventoryHolder {
        Inventory inv;

        @Override
        public Inventory getInventory() {
            return inv;
        }
    }

    void openMenu(Player pl) {
        Participant p = of(pl);
        if (!hider(p)) return;
        PropMenu h = new PropMenu();
        h.inv = Bukkit.createInventory(h, 18, Component.text("Pick a disguise"));
        for (int i = 0; i < PROPS.length; i++) {
            ItemStack it = new ItemStack(PROPS[i]);
            ItemMeta meta = it.getItemMeta();
            meta.displayName(Component.text(nameOf(PROPS[i]), NamedTextColor.GREEN).decoration(TextDecoration.ITALIC, false));
            meta.getPersistentDataContainer().set(plugin.itemKey, PersistentDataType.STRING, "prop:" + PROPS[i].name());
            it.setItemMeta(meta);
            h.inv.setItem(i, it);
        }
        pl.openInventory(h.inv);
    }

    void menuClick(Player pl, String id) {
        if (id == null || !id.startsWith("prop:")) return;
        Material m = Material.matchMaterial(id.substring(5));
        Participant p = of(pl);
        pl.closeInventory();
        pl.getInventory().setHeldItemSlot(4);
        if (m != null && p != null) changeDisguise(p, m);
    }

    // ------------------------------------------------------------ end

    @Override
    void onOut(Participant p, String why) {
        undisguise(p);
        seekers.remove(p);
        brains.remove(p);
    }

    @Override
    void onFinish(List<Participant> winners) {
        for (Participant p : new ArrayList<>(disguises.keySet())) {
            Location l = p.loc();
            undisguise(p);
            if (l != null) l.getWorld().spawnParticle(Particle.POOF, l.clone().add(0, 0.5, 0), 12, 0.3, 0.3, 0.3, 0.02);
        }
        for (Participant w : winners) {
            Location l = w.loc();
            if (l != null) l.getWorld().spawnParticle(Particle.TOTEM_OF_UNDYING, l.clone().add(0, 1, 0), 40, 0.5, 1, 0.5, 0.3);
            if (w.isBot()) w.bot.stop();
        }
        int best = 0;
        Participant top = null;
        for (Participant p : players) if (p.kills > best) {
            best = p.kills;
            top = p;
        }
        if (top != null) broadcast(Component.text("  Best seeker: ", NamedTextColor.GRAY).append(top.display(NamedTextColor.RED))
                .append(Component.text(" (" + best + " found)", NamedTextColor.GRAY)));
        brains.clear();
    }

    @Override
    void onCleanup() {
        for (Participant p : new ArrayList<>(disguises.keySet())) undisguise(p);
        for (Player pl : humansOnline()) {
            pl.removePotionEffect(PotionEffectType.BLINDNESS);
            pl.setInvisible(false);
        }
        brains.clear();
        seekers.clear();
        // anything a crash or a quit left behind
        for (Entity e : origin.getWorld().getNearbyEntities(origin.clone().add(20, 4, 20), 24, 12, 24)) {
            if (e instanceof FallingBlock && e.getPersistentDataContainer().has(plugin.corpseKey)) e.remove();
        }
    }

    @Override
    List<Component> sidebar(Participant viewer) {
        List<Component> lines = new ArrayList<>();
        Disguise d = disguises.get(viewer);
        lines.add(Component.empty());
        lines.add(Component.text("You: ", NamedTextColor.GRAY).append(d != null ? Component.text("Hider", NamedTextColor.GREEN, TextDecoration.BOLD)
                : Component.text("Seeker", NamedTextColor.RED, TextDecoration.BOLD)));
        if (d != null) {
            lines.add(Component.text("Block: ", NamedTextColor.GRAY).append(Component.text(nameOf(d.block), NamedTextColor.WHITE)));
            lines.add(Component.text("Hearts: ", NamedTextColor.GRAY).append(Component.text("❤".repeat(Math.max(0, d.hp)), NamedTextColor.RED)));
        } else {
            lines.add(Component.text("Found: ", NamedTextColor.GRAY).append(Component.text(String.valueOf(viewer.kills), NamedTextColor.GOLD)));
        }
        lines.add(Component.empty());
        lines.add(Component.text("Hiders: ", NamedTextColor.GRAY).append(Component.text(String.valueOf(hiders().size()), NamedTextColor.GREEN)));
        lines.add(Component.text("Seekers: ", NamedTextColor.GRAY).append(Component.text(String.valueOf(seekers.size()), NamedTextColor.RED)));
        long s = released ? secondsLeft(endTick) : secondsLeft(releaseAt);
        lines.add(Component.text(released ? "Time left: " : "Seekers out in: ", NamedTextColor.GRAY)
                .append(Component.text(String.format("%d:%02d", s / 60, s % 60), NamedTextColor.WHITE)));
        lines.add(Component.empty());
        lines.add(Component.text("play.moddedrealms.net", NamedTextColor.YELLOW));
        return lines;
    }
}
