package net.moddedrealms.box;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.title.Title;
import org.bukkit.Bukkit;
import org.bukkit.Difficulty;
import org.bukkit.GameMode;
import org.bukkit.GameRule;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.WorldCreator;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Entity;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Player;
import org.bukkit.entity.TextDisplay;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;

/**
 * The Dungeon, under Box: an elevator by the spawn plaza takes you down. Rooms full of mobs that get tougher the
 * deeper you go, three bosses, and crate keys (Rare from mobs, Epic and Legendary from bosses). TrenchWar's wounds
 * and medics are on down here.
 *
 * The map is a real world ("dungeon") built once by the plugin and then left alone, so admins can rebuild it as
 * they like (in creative, with WorldEdit). Spawn points, boss spots and exits live in dungeon.yml and are edited in
 * game: /dungeon edit shows them, /dungeon addspawner|addboss|addexit|setentrance|remove changes them.
 */
final class Dungeon {

    static final String WORLD = "dungeon";
    static final int F = 80; // the floor of the built-in map
    static final double ELEVATOR_X = 16.5, ELEVATOR_Z = Spawn.SPAWN_Z + 0.5; // in Box, east of the plaza

    static final class Spawner {
        String id;
        Location at;
        EntityType type;
        int max, level;
        long next;
        final Set<UUID> alive = new HashSet<>();
    }

    private final BoxPlugin plugin;
    World world;
    Location entrance;
    Location rift; // where Rifts (procedural runs) start
    final List<Spawner> spawners = new ArrayList<>();
    final List<Location> exits = new ArrayList<>();
    final Set<UUID> editors = new HashSet<>();
    private final List<TextDisplay> markers = new ArrayList<>();
    private final Map<UUID, Integer> inElevator = new HashMap<>();
    private final Map<UUID, Long> arrivedAt = new HashMap<>();
    /** No dungeon mob may enter this radius around the entrance (and the exit and Rift next to it). */
    static final double SAFE = 10;
    /** At most this many dungeon mobs close to one player before the spawners nearby wait. */
    static final int CROWD = 5;
    private final Map<UUID, Long> graceUntil = new HashMap<>();
    /** TrenchWar medical (wounds, bleeding, downed) down here; admins switch it with /dungeon medical on|off. */
    boolean medical = true;
    private final Set<UUID> diedHere = new HashSet<>();
    private final File file;
    private int nextId = 1;

    Dungeon(BoxPlugin plugin) {
        this.plugin = plugin;
        file = new File(plugin.getDataFolder(), "dungeon.yml");
    }

    boolean isDungeon(World w) {
        return w != null && w.equals(world);
    }

    /** In the safe area round the entrance. */
    boolean inSafe(Location l) {
        if (!isDungeon(l.getWorld()) || entrance == null) return false;
        double dx = l.getX() - entrance.getX(), dz = l.getZ() - entrance.getZ();
        return dx * dx + dz * dz < SAFE * SAFE && Math.abs(l.getY() - entrance.getY()) < 8;
    }

    /** A few seconds where dungeon mobs leave you alone: after the elevator down and after respawning. */
    void protect(Player p, long ms) {
        graceUntil.put(p.getUniqueId(), System.currentTimeMillis() + ms);
    }

    /** Dungeon mobs can't target or hurt this player right now. */
    boolean shielded(Player p) {
        return isDungeon(p.getWorld()) && (inSafe(p.getLocation()) || System.currentTimeMillis() < graceUntil.getOrDefault(p.getUniqueId(), 0L));
    }

    /** The dungeon mob behind a hit: the mob itself or whoever shot the projectile. */
    Entity mobBehind(Entity damager) {
        if (damager instanceof org.bukkit.entity.Projectile pr && pr.getShooter() instanceof Entity sh) damager = sh;
        return damager != null && isMob(damager) ? damager : null;
    }

    boolean isMob(Entity e) {
        return e.getPersistentDataContainer().has(plugin.dmobKey);
    }

    Location entrance() {
        return entrance.clone();
    }

    // ---------------------------------------------------------------- world and map

    void load() {
        world = Bukkit.getWorld(WORLD);
        if (world == null) world = new WorldCreator(WORLD).generator(new Void()).createWorld();
        world.setDifficulty(Difficulty.NORMAL); // Hard made zombies call in reinforcements and hit much harder
        world.setGameRule(GameRule.DO_MOB_SPAWNING, false);
        world.setGameRule(GameRule.DO_DAYLIGHT_CYCLE, false);
        world.setGameRule(GameRule.DO_WEATHER_CYCLE, false);
        world.setGameRule(GameRule.KEEP_INVENTORY, true);
        world.setGameRule(GameRule.DO_FIRE_TICK, false);
        world.setGameRule(GameRule.MOB_GRIEFING, false);
        world.setGameRule(GameRule.ANNOUNCE_ADVANCEMENTS, false);
        world.setGameRule(GameRule.DO_IMMEDIATE_RESPAWN, true);
        world.setGameRule(GameRule.FALL_DAMAGE, true);
        world.setTime(18000);
        YamlConfiguration y = YamlConfiguration.loadConfiguration(file);
        if (!y.getBoolean("built")) {
            buildMap();
            save();
            plugin.getLogger().info("Built the dungeon map (admins can now edit it freely)");
        } else read(y);
        if (rift == null) { // older maps: put the Rift in the hall's far corner
            rift = new Location(world, -4.5, F + 1, -3.5);
            plugin.rifts.buildRift(rift);
            save();
        }
        keepLoaded(rift);
        plugin.rifts.labelRift(rift);
        for (Spawner s : spawners) keepLoaded(s.at);
        for (Location l : exits) keepLoaded(l);
        keepLoaded(entrance);
        for (Bosses.Spot b : plugin.bosses.spots) keepLoaded(b.at);
        for (Entity e : entrance.getWorld().getNearbyEntities(entrance, 12, 8, 12))
            if ("label".equals(e.getPersistentDataContainer().get(plugin.tag, PersistentDataType.STRING))) e.remove();
        plugin.spawn.label(entrance.clone().add(0, 3.5, -6), Component.text("THE DEEP DUNGEON", NamedTextColor.DARK_RED, TextDecoration.BOLD), 2.6f);
        plugin.spawn.label(entrance.clone().add(0, 2.4, -6), Component.text("Hits wound and bleed: bandages stop it, teammates revive you", NamedTextColor.WHITE)
                .appendNewline().append(Component.text("Mobs drop Rare keys • bosses drop Epic & Legendary • crates at Box spawn", NamedTextColor.GOLD)), 1f);
        for (Location x : exits) plugin.spawn.label(x.clone().add(0, 3.3, 0), Component.text("▲ ELEVATOR UP", NamedTextColor.AQUA, TextDecoration.BOLD), 1.2f);
    }

    private void keepLoaded(Location l) {
        if (l != null && l.getWorld() != null) l.getChunk().addPluginChunkTicket(plugin);
    }

    private void read(YamlConfiguration y) {
        spawners.clear();
        exits.clear();
        plugin.bosses.spots.clear();
        entrance = loc(y.getString("entrance", "0.5," + (F + 1) + ",2.5,180"));
        medical = y.getBoolean("medical", true);
        rift = y.contains("rift") ? loc(y.getString("rift")) : null;
        for (String line : y.getStringList("exits")) exits.add(loc(line));
        ConfigurationSection sp = y.getConfigurationSection("spawners");
        if (sp != null) for (String id : sp.getKeys(false)) {
            ConfigurationSection c = sp.getConfigurationSection(id);
            Spawner s = new Spawner();
            s.id = id;
            s.at = loc(c.getString("at"));
            try {
                s.type = EntityType.valueOf(c.getString("mob", "ZOMBIE").toUpperCase());
            } catch (IllegalArgumentException e) {
                s.type = EntityType.ZOMBIE;
            }
            s.max = c.getInt("max", 3);
            s.level = c.getInt("level", 1);
            spawners.add(s);
            nextId = Math.max(nextId, num(id) + 1);
        }
        ConfigurationSection bs = y.getConfigurationSection("bosses");
        if (bs != null) for (String id : bs.getKeys(false)) {
            ConfigurationSection c = bs.getConfigurationSection(id);
            Bosses.Type t;
            try {
                t = Bosses.Type.valueOf(c.getString("type", "BONE_KING").toUpperCase());
            } catch (IllegalArgumentException e) {
                continue;
            }
            plugin.bosses.spots.add(new Bosses.Spot(id, loc(c.getString("at")), t, c.getInt("respawn-minutes", 15)));
            nextId = Math.max(nextId, num(id) + 1);
        }
    }

    private static int num(String id) {
        try {
            return Integer.parseInt(id.replaceAll("\\D", ""));
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    void save() {
        YamlConfiguration y = new YamlConfiguration();
        y.set("built", true);
        y.set("medical", medical);
        y.set("entrance", str(entrance));
        if (rift != null) y.set("rift", str(rift));
        List<String> ex = new ArrayList<>();
        for (Location l : exits) ex.add(str(l));
        y.set("exits", ex);
        for (Spawner s : spawners) {
            y.set("spawners." + s.id + ".at", str(s.at));
            y.set("spawners." + s.id + ".mob", s.type.name());
            y.set("spawners." + s.id + ".max", s.max);
            y.set("spawners." + s.id + ".level", s.level);
        }
        for (Bosses.Spot b : plugin.bosses.spots) {
            y.set("bosses." + b.id + ".at", str(b.at));
            y.set("bosses." + b.id + ".type", b.type.name());
            y.set("bosses." + b.id + ".respawn-minutes", b.respawnMinutes);
        }
        try {
            y.save(file);
        } catch (IOException e) {
            plugin.getLogger().warning("Couldn't save dungeon.yml: " + e.getMessage());
        }
    }

    private Location loc(String s) {
        String[] p = s.split(",");
        Location l = new Location(world, Double.parseDouble(p[0]), Double.parseDouble(p[1]), Double.parseDouble(p[2]));
        if (p.length > 3) l.setYaw(Float.parseFloat(p[3]));
        return l;
    }

    private static String str(Location l) {
        return String.format(java.util.Locale.ROOT, "%.1f,%.1f,%.1f,%.0f", l.getX(), l.getY(), l.getZ(), l.getYaw());
    }

    // ------------------------------------------------------------ the built-in map

    private enum Theme {
        HALL(Material.POLISHED_ANDESITE, Material.STONE_BRICKS, Material.DEEPSLATE_TILES, Material.LANTERN),
        CRYPT(Material.POLISHED_DEEPSLATE, Material.DEEPSLATE_BRICKS, Material.DEEPSLATE_TILES, Material.SOUL_LANTERN),
        DEN(Material.MOSS_BLOCK, Material.MOSSY_COBBLESTONE, Material.MOSSY_STONE_BRICKS, Material.LANTERN),
        BARRACKS(Material.DARK_OAK_PLANKS, Material.SPRUCE_PLANKS, Material.DARK_OAK_PLANKS, Material.LANTERN),
        NETHER(Material.NETHER_BRICKS, Material.RED_NETHER_BRICKS, Material.BLACKSTONE, Material.SHROOMLIGHT),
        ARENA(Material.POLISHED_BLACKSTONE_BRICKS, Material.CHISELED_POLISHED_BLACKSTONE, Material.BLACKSTONE, Material.SOUL_LANTERN);

        final Material floor, wall, ceiling, light;

        Theme(Material floor, Material wall, Material ceiling, Material light) {
            this.floor = floor;
            this.wall = wall;
            this.ceiling = ceiling;
            this.light = light;
        }
    }

    private final Random rnd = new Random(42);

    private record Pos(int x, int y, int z) {
    }

    /** While not null, set() only records what the built-in map has at each spot (for /dungeon repair). */
    private Map<Pos, Material> plan;

    private void set(int x, int y, int z, Material m) {
        if (plan != null) plan.put(new Pos(x, y, z), m);
        else world.getBlockAt(x, y, z).setType(m, false);
    }

    private Material weathered(Material m) {
        if (m == Material.STONE_BRICKS) return rnd.nextInt(6) == 0 ? Material.MOSSY_STONE_BRICKS : rnd.nextInt(6) == 0 ? Material.CRACKED_STONE_BRICKS : m;
        if (m == Material.DEEPSLATE_BRICKS) return rnd.nextInt(5) == 0 ? Material.CRACKED_DEEPSLATE_BRICKS : m;
        if (m == Material.NETHER_BRICKS) return rnd.nextInt(7) == 0 ? Material.CRACKED_NETHER_BRICKS : m;
        return m;
    }

    /** A room: floor at F, walls, a ceiling `h` up; hollow inside. Doorways get cut by corridors. */
    private void room(int cx, int cz, int hw, int hd, int h, Theme t) {
        for (int x = cx - hw; x <= cx + hw; x++)
            for (int z = cz - hd; z <= cz + hd; z++) {
                boolean edge = x == cx - hw || x == cx + hw || z == cz - hd || z == cz + hd;
                set(x, F - 1, z, Material.STONE);
                set(x, F, z, edge ? weathered(t.wall) : weathered(t.floor));
                for (int y = F + 1; y <= F + h; y++) set(x, y, z, edge ? weathered(t.wall) : Material.AIR);
                set(x, F + h + 1, z, t.ceiling);
                if (!edge && (x - cx) % 5 == 0 && (z - cz) % 5 == 0) {
                    set(x, F + h + 1, z, Material.GLOWSTONE);
                    if (t.light == Material.LANTERN || t.light == Material.SOUL_LANTERN) set(x, F + h, z, t.light);
                    else set(x, F + h + 1, z, t.light);
                }
            }
        // pillars
        for (int x = cx - hw + 3; x <= cx + hw - 3; x += 6)
            for (int z = cz - hd + 3; z <= cz + hd - 3; z += 6)
                if (Math.abs(x - cx) > 2 || Math.abs(z - cz) > 2) for (int y = F + 1; y <= F + h; y++) set(x, y, z, weathered(t.wall));
    }

    /** A corridor 5 wide and 5 high between two points (one of x or z the same). */
    private void corridor(int x1, int z1, int x2, int z2) {
        int minX = Math.min(x1, x2), maxX = Math.max(x1, x2), minZ = Math.min(z1, z2), maxZ = Math.max(z1, z2);
        boolean alongX = z1 == z2;
        for (int x = minX - (alongX ? 0 : 3); x <= maxX + (alongX ? 0 : 3); x++)
            for (int z = minZ - (alongX ? 3 : 0); z <= maxZ + (alongX ? 3 : 0); z++) {
                int side = alongX ? Math.abs(z - z1) : Math.abs(x - x1);
                set(x, F - 1, z, Material.STONE);
                set(x, F, z, side == 3 ? weathered(Material.STONE_BRICKS) : Material.POLISHED_ANDESITE);
                for (int y = F + 1; y <= F + 5; y++) set(x, y, z, side == 3 ? weathered(Material.STONE_BRICKS) : Material.AIR);
                set(x, F + 6, z, Material.STONE_BRICKS);
                if (side == 0 && ((alongX ? x : z) % 6 == 0)) set(x, F + 5, z, Material.LANTERN);
            }
    }

    private void elevatorCabin(int cx, int cz, boolean openNorth) {
        for (int x = cx - 2; x <= cx + 2; x++)
            for (int z = cz - 2; z <= cz + 2; z++) {
                boolean edge = Math.abs(x - cx) == 2 || Math.abs(z - cz) == 2;
                set(x, F, z, edge ? Material.IRON_BLOCK : Material.POLISHED_BLACKSTONE);
                for (int y = F + 1; y <= F + 3; y++) {
                    boolean door = openNorth ? z == cz - 2 && Math.abs(x - cx) <= 1 : z == cz + 2 && Math.abs(x - cx) <= 1;
                    set(x, y, z, edge && !door ? (Math.abs(x - cx) == 2 && Math.abs(z - cz) == 2 ? Material.IRON_BLOCK : Material.GLASS) : Material.AIR);
                }
                set(x, F + 4, z, Material.IRON_BLOCK);
            }
        set(cx, F + 4, cz, Material.SEA_LANTERN);
    }

    void buildMap() {
        spawners.clear();
        exits.clear();
        plugin.bosses.spots.clear();
        // load the area first
        for (int cx = -4; cx <= 5; cx++) for (int cz = -10; cz <= 1; cz++) world.getChunkAt(cx, cz).load(true);
        shape(true);
        entrance = new Location(world, 0.5, F + 1, 1.5, 180, 0);
        rift = new Location(world, -4.5, F + 1, -3.5);
        plugin.rifts.buildRift(rift);
        exits.add(new Location(world, 0.5, F + 1, 5.5));
        exits.add(new Location(world, 52.5, F + 1, -117.5));
        // spawn points: rooms get harder further in
        sp(EntityType.ZOMBIE, 5, 1, -6, -30);
        sp(EntityType.SKELETON, 4, 1, 6, -38);
        sp(EntityType.ZOMBIE, 3, 1, 4, -26);
        sp(EntityType.SPIDER, 4, 2, -44, -30);
        sp(EntityType.CAVE_SPIDER, 4, 2, -36, -40);
        sp(EntityType.VINDICATOR, 3, 3, -46, -72);
        sp(EntityType.PILLAGER, 3, 3, -34, -80);
        sp(EntityType.HUSK, 3, 3, -40, -70);
        sp(EntityType.WITHER_SKELETON, 3, 4, -6, -114);
        sp(EntityType.BLAZE, 3, 4, 6, -122);
        sp(EntityType.MAGMA_CUBE, 2, 4, 0, -110);
        plugin.bosses.spots.add(new Bosses.Spot("b" + nextId++, new Location(world, -40.5, F + 1, -34.5), Bosses.Type.BROOD_MOTHER, 10));
        plugin.bosses.spots.add(new Bosses.Spot("b" + nextId++, new Location(world, 0.5, F + 1, -76.5), Bosses.Type.BONE_KING, 15));
        plugin.bosses.spots.add(new Bosses.Spot("b" + nextId++, new Location(world, 42.5, F + 1, -118.5), Bosses.Type.LICH, 20));
    }

    /** The rooms, corridors and fixed pieces of the built-in map (scatter = the random cobwebs, skulls and magma too). */
    private void shape(boolean scatter) {
        room(0, 0, 7, 7, 6, Theme.HALL);                  // entrance hall
        room(0, -34, 12, 12, 7, Theme.CRYPT);             // 1 Crypt
        room(-40, -34, 11, 11, 7, Theme.DEN);             // 2 Spider Den (Brood Mother)
        room(-40, -76, 12, 12, 7, Theme.BARRACKS);        // 3 Barracks
        room(0, -76, 12, 12, 9, Theme.ARENA);             // Bone King's hall
        room(0, -118, 12, 12, 8, Theme.NETHER);           // 4 Nether Halls
        room(42, -118, 15, 15, 11, Theme.ARENA);          // the Lich's throne room
        corridor(0, -7, 0, -22);
        corridor(-12, -34, -29, -34);
        corridor(-40, -45, -40, -64);
        corridor(-28, -76, -12, -76);
        corridor(0, -88, 0, -106);
        corridor(12, -118, 27, -118);
        for (int z = -86; z <= -66; z += 4) for (int x : new int[]{-50, -30}) set(x, F + 1, z, Material.BARREL);
        for (int x = 30; x <= 54; x += 4) for (int z : new int[]{-131, -105}) for (int y = F + 1; y <= F + 4; y++) set(x, y, z, Material.CRYING_OBSIDIAN);
        elevatorCabin(0, 5, true);
        elevatorCabin(52, -118, false);
        if (!scatter) return;
        // random decoration
        for (int i = 0; i < 40; i++) set(-40 + rnd.nextInt(21) - 10, F + 1 + rnd.nextInt(6), -34 + rnd.nextInt(21) - 10, Material.COBWEB);
        for (int i = 0; i < 10; i++) set(rnd.nextInt(21) - 10, F + 1, -34 + rnd.nextInt(21) - 10, Material.SKELETON_SKULL);
        for (int i = 0; i < 14; i++) set(rnd.nextInt(21) - 10, F, -118 + rnd.nextInt(21) - 10, Material.MAGMA_BLOCK);
    }

    /**
     * Holes in the built-in rooms: spots where the map has a block but the world now has air (dug out by players before
     * the Dungeon was protected). fill = put the blocks back. Blocks admins added are never touched; the random
     * cobwebs and skulls aren't put back.
     */
    List<int[]> holes(boolean fill) {
        Map<Pos, Material> want = new HashMap<>(); // later pieces win, as in a real build (corridors cut the doorways)
        plan = want;
        try {
            shape(false);
        } finally {
            plan = null;
        }
        List<int[]> out = new ArrayList<>();
        for (Map.Entry<Pos, Material> e : want.entrySet()) {
            if (e.getValue().isAir()) continue;
            Pos q = e.getKey();
            org.bukkit.block.Block b = world.getBlockAt(q.x(), q.y(), q.z());
            if (!b.getType().isAir()) continue;
            out.add(new int[]{q.x(), q.y(), q.z()});
            if (fill) b.setType(e.getValue(), false);
        }
        return out;
    }

    private void sp(EntityType t, int max, int level, int x, int z) {
        Spawner s = new Spawner();
        s.id = "s" + nextId++;
        s.at = new Location(world, x + 0.5, F + 1, z + 0.5);
        s.type = t;
        s.max = max;
        s.level = level;
        spawners.add(s);
    }

    // ---------------------------------------------------------------- mobs

    private boolean anyPlayerNear(Location l, double r) {
        for (Player p : world.getPlayers())
            if ((p.getGameMode() == GameMode.SURVIVAL || p.getGameMode() == GameMode.ADVENTURE) && p.getLocation().distanceSquared(l) < r * r) return true;
        return false;
    }

    /** The nearest player a spawner may spawn for: in survival, not shielded, within r. */
    private Player fighterNear(Location l, double r) {
        Player best = null;
        double bd = r * r;
        for (Player p : world.getPlayers()) {
            if (p.getGameMode() != GameMode.SURVIVAL && p.getGameMode() != GameMode.ADVENTURE) continue;
            if (shielded(p) || plugin.medical.isDowned(p)) continue;
            double d = p.getLocation().distanceSquared(l);
            if (d < bd) {
                bd = d;
                best = p;
            }
        }
        return best;
    }

    private int mobsNear(Location l, double r) {
        int n = 0;
        for (Entity e : l.getWorld().getNearbyEntities(l, r, 6, r)) if (isMob(e) && !e.isDead()) n++;
        return n;
    }

    /** Every second. */
    void second(int tick) {
        long now = System.currentTimeMillis();
        for (Spawner s : spawners) {
            s.alive.removeIf(id -> {
                Entity e = Bukkit.getEntity(id);
                return e == null || !e.isValid() || e.isDead();
            });
            if (s.alive.size() >= s.max || now < s.next) continue;
            Player near = fighterNear(s.at, 24);
            if (near == null || mobsNear(near.getLocation(), 12) >= CROWD) continue; // nobody to fight, or they're busy enough
            s.next = now + 3500;
            LivingEntity mob = spawnMob(s.type, s.at.clone().add(ThreadLocalRandom.current().nextDouble(-2.5, 2.5), 0, ThreadLocalRandom.current().nextDouble(-2.5, 2.5)),
                    s.level, s.id);
            if (mob != null) s.alive.add(mob.getUniqueId());
        }
        keepSafe();
        if (tick % 20 == 0) // mobs nobody is near any more go away (they come back when someone does)
            for (Entity e : world.getEntities())
                if (isMob(e) && !anyPlayerNear(e.getLocation(), 48)) e.remove();
        elevators();
    }

    /** Every second: dungeon mobs in the safe area go back to their spawner, and none chase a shielded player. */
    private void keepSafe() {
        if (entrance == null) return;
        for (Entity e : world.getNearbyEntities(entrance, SAFE + 2, 8, SAFE + 2)) {
            if (!isMob(e) || !inSafe(e.getLocation()) || plugin.bosses.isBoss(e)) continue;
            Location home = homeOf(e);
            if (e instanceof Mob m) m.setTarget(null);
            if (home != null) {
                world.spawnParticle(org.bukkit.Particle.SMOKE, e.getLocation().add(0, 1, 0), 10, 0.3, 0.5, 0.3, 0.02);
                e.teleport(home);
            } else e.remove();
        }
        for (Entity e : world.getEntities())
            if (e instanceof Mob m && isMob(e) && m.getTarget() instanceof Player p && shielded(p)) m.setTarget(null);
    }

    /** The spawner a dungeon mob came from. */
    private Location homeOf(Entity e) {
        String tag = e.getPersistentDataContainer().get(plugin.dmobKey, PersistentDataType.STRING);
        if (tag == null) return null;
        String id = tag.substring(0, Math.max(0, tag.indexOf(':')));
        for (Spawner s : spawners) if (s.id.equals(id)) return s.at.clone();
        return null;
    }

    LivingEntity spawnMob(EntityType type, Location at, int level, String spawner) {
        Entity e = world.spawnEntity(at, type);
        if (!(e instanceof LivingEntity le)) {
            e.remove();
            return null;
        }
        le.setPersistent(false);
        le.setRemoveWhenFarAway(false);
        le.getPersistentDataContainer().set(plugin.dmobKey, PersistentDataType.STRING, spawner + ":" + level);
        AttributeInstance hp = le.getAttribute(Attribute.MAX_HEALTH);
        if (hp != null) {
            hp.setBaseValue(hp.getBaseValue() * (1 + plugin.getConfig().getDouble("dungeon.mob-health-per-level", 0.25) * level));
            le.setHealth(hp.getValue());
        }
        AttributeInstance atk = le.getAttribute(Attribute.ATTACK_DAMAGE);
        if (atk != null) atk.setBaseValue(atk.getBaseValue() * (1 + plugin.getConfig().getDouble("dungeon.mob-damage-per-level", 0.1) * level));
        le.customName(Component.text("Lv " + level + " ", NamedTextColor.RED).append(Component.text(nice(type), NamedTextColor.WHITE)));
        le.setCustomNameVisible(false);
        if (le.getEquipment() != null && type == EntityType.ZOMBIE && level >= 2) {
            le.getEquipment().setItem(EquipmentSlot.HAND, new ItemStack(level >= 3 ? Material.IRON_SWORD : Material.STONE_SWORD));
            le.getEquipment().setItemInMainHandDropChance(0);
        }
        if (le instanceof Mob m) {
            Player near = null;
            double best = 24 * 24;
            for (Player p : world.getPlayers())
                if (p.getGameMode() == GameMode.SURVIVAL && !shielded(p) && p.getLocation().distanceSquared(at) < best) {
                    best = p.getLocation().distanceSquared(at);
                    near = p;
                }
            if (near != null) m.setTarget(near);
        }
        world.spawnParticle(org.bukkit.Particle.SMOKE, at.clone().add(0, 1, 0), 15, 0.3, 0.5, 0.3, 0.02);
        return le;
    }

    static String nice(EntityType t) {
        String s = t.name().toLowerCase().replace('_', ' ');
        StringBuilder b = new StringBuilder();
        for (String w : s.split(" ")) b.append(Character.toUpperCase(w.charAt(0))).append(w.substring(1)).append(' ');
        return b.toString().trim();
    }

    /** A dungeon mob died: the killer gets money, and with luck a key or a dressing. */
    void mobDied(EntityDeathEvent e) {
        String tag = e.getEntity().getPersistentDataContainer().get(plugin.dmobKey, PersistentDataType.STRING);
        e.getDrops().clear();
        e.setDroppedExp(0);
        if (tag == null) return;
        int level = 1;
        try {
            level = Integer.parseInt(tag.substring(tag.indexOf(':') + 1));
        } catch (RuntimeException ignored) {
        }
        Player killer = e.getEntity().getKiller();
        if (killer == null) return;
        Profile p = plugin.profiles.get(killer);
        p.mobKills++;
        double pay = Math.max(50, plugin.econ.rankCost(Math.min(plugin.econ.maxRank, p.rank + 1)) * 0.012 * (1 + level));
        p.add(pay);
        killer.sendActionBar(Component.text("+" + Econ.money(pay), NamedTextColor.GREEN));
        ThreadLocalRandom r = ThreadLocalRandom.current();
        Location at = e.getEntity().getLocation();
        if (r.nextDouble() < 0.02 + 0.005 * level) drop(killer, at, plugin.crates.key(Power.Rarity.RARE, 1), "a Rare Crate Key");
        if (r.nextDouble() < 0.003 * level) drop(killer, at, plugin.crates.key(Power.Rarity.EPIC, 1), "an Epic Crate Key");
        if (r.nextDouble() < 0.08) drop(killer, at, plugin.medical.item(Medical.Kind.BANDAGE, 1), null);
        if (r.nextDouble() < 0.06) drop(killer, at, plugin.guns.bullets(Math.min(5, level), 8), null);
        if (r.nextDouble() < 0.10) drop(killer, at, new ItemStack(r.nextBoolean() ? Material.COOKED_CHICKEN : Material.COOKED_PORKCHOP, 1), null);
    }

    void drop(Player to, Location at, ItemStack it, String announce) {
        if (announce != null) plugin.storage.give(to, it); // keys go to /storage if the inventory is full
        else for (ItemStack l : to.getInventory().addItem(it).values()) at.getWorld().dropItemNaturally(at, l);
        if (announce != null) {
            to.sendMessage(Component.text("You found " + announce + "!", NamedTextColor.GOLD, TextDecoration.BOLD));
            to.playSound(to.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, 0.7f, 1.4f);
        }
    }

    // ---------------------------------------------------------------- the elevators

    private boolean inCabin(Location p, double cx, double cz) {
        return Math.abs(p.getX() - cx) < 1.6 && Math.abs(p.getZ() - cz) < 1.6;
    }

    private void elevators() {
        for (Player p : Bukkit.getOnlinePlayers()) {
            Location l = p.getLocation();
            boolean in = false;
            boolean down = false;
            if (l.getWorld() == plugin.world && Math.abs(l.getY() - (BoxPlugin.GROUND + 1)) < 1.5 && inCabin(l, ELEVATOR_X, ELEVATOR_Z)) {
                in = true;
                down = true;
            } else if (isDungeon(l.getWorld()) && System.currentTimeMillis() - arrivedAt.getOrDefault(p.getUniqueId(), 0L) > 4000) {
                for (Location x : exits) if (Math.abs(l.getY() - x.getY()) < 1.5 && inCabin(l, x.getX(), x.getZ())) in = true;
            }
            if (!in || p.getGameMode() == GameMode.SPECTATOR || plugin.medical.isDowned(p)) {
                inElevator.remove(p.getUniqueId());
                continue;
            }
            int n = inElevator.merge(p.getUniqueId(), 1, Integer::sum);
            if (n < 3) {
                p.showTitle(Title.title(Component.text(down ? "▼ GOING DOWN" : "▲ GOING UP", NamedTextColor.GOLD, TextDecoration.BOLD),
                        Component.text(down ? "The Deep Dungeon in " + (3 - n) + "..." : "Back to Box in " + (3 - n) + "...", NamedTextColor.GRAY),
                        Title.Times.times(java.time.Duration.ZERO, java.time.Duration.ofMillis(1100), java.time.Duration.ofMillis(200))));
                p.playSound(l, Sound.BLOCK_PISTON_EXTEND, 0.6f, 0.6f);
                continue;
            }
            inElevator.remove(p.getUniqueId());
            p.addPotionEffect(new PotionEffect(PotionEffectType.BLINDNESS, 30, 0, true, false, false));
            p.playSound(l, Sound.BLOCK_BEACON_ACTIVATE, 0.8f, down ? 0.6f : 1.4f);
            plugin.antiCheat.exempt(p, 4000);
            if (down) enter(p);
            else leave(p);
        }
    }

    void enter(Player p) {
        arrivedAt.put(p.getUniqueId(), System.currentTimeMillis());
        protect(p, 8000);
        p.teleport(entrance());
        p.showTitle(Title.title(Component.text("THE DEEP DUNGEON", NamedTextColor.DARK_RED, TextDecoration.BOLD),
                Component.text("Mobs, bosses and crate keys. Stay together.", NamedTextColor.GRAY)));
        if (medical) p.sendMessage(Component.text("✚ Down here hits wound and bleed. Field Dressings stop bleeding, teammates can revive you when you're down.",
                NamedTextColor.RED));
        p.sendMessage(Component.text("⚷ Mobs drop Rare keys; bosses drop Epic and Legendary ones. Open crates at Box spawn.", NamedTextColor.GOLD));
        p.sendMessage(Component.text("⛨ The area round the elevator is safe: mobs can't follow you in.", NamedTextColor.GREEN));
        plugin.clones.online(p);
    }

    void leave(Player p) {
        plugin.medical.clear(p);
        p.teleport(plugin.spawn.spawn(plugin.world));
        plugin.clones.online(p);
    }

    /** Where to respawn: back at the entrance if you died down here. */
    Location respawn(Player p) {
        if (!diedHere.remove(p.getUniqueId())) return null;
        protect(p, 8000);
        return entrance();
    }

    void died(Player p) {
        if (isDungeon(p.getWorld())) {
            diedHere.add(p.getUniqueId());
            plugin.medical.clear(p);
        }
    }

    /** Builds the elevator at Box spawn (east of the plaza). */
    void buildBoxElevator(World w) {
        int g = BoxPlugin.GROUND, cx = (int) Math.floor(ELEVATOR_X), cz = (int) Math.floor(ELEVATOR_Z);
        for (int x = cx - 2; x <= cx + 2; x++)
            for (int z = cz - 2; z <= cz + 2; z++) {
                boolean edge = Math.abs(x - cx) == 2 || Math.abs(z - cz) == 2;
                w.getBlockAt(x, g, z).setType(edge ? Material.IRON_BLOCK : Material.POLISHED_BLACKSTONE, false);
                for (int y = g + 1; y <= g + 3; y++) {
                    boolean door = x == cx - 2 && Math.abs(z - cz) <= 1;
                    w.getBlockAt(x, y, z).setType(edge && !door ? (Math.abs(x - cx) == 2 && Math.abs(z - cz) == 2 ? Material.IRON_BLOCK : Material.GLASS) : Material.AIR, false);
                }
                w.getBlockAt(x, g + 4, z).setType(Material.IRON_BLOCK, false);
            }
        w.getBlockAt(cx, g + 4, cz).setType(Material.SEA_LANTERN, false);
        for (int x = cx - 5; x < cx - 2; x++) for (int z = cz - 1; z <= cz + 1; z++) w.getBlockAt(x, g, z).setType(Material.POLISHED_DEEPSLATE, false);
        plugin.spawn.label(new Location(w, ELEVATOR_X, g + 5.6, ELEVATOR_Z), Component.text("DUNGEON", NamedTextColor.DARK_RED, TextDecoration.BOLD), 2.6f);
        plugin.spawn.label(new Location(w, ELEVATOR_X, g + 4.7, ELEVATOR_Z), Component.text("Mobs • Bosses • Crate keys", NamedTextColor.WHITE)
                .appendNewline().append(Component.text("Step into the elevator", NamedTextColor.YELLOW)), 1.1f);
    }

    // ---------------------------------------------------------------- editing (admins)

    boolean command(CommandSender s, String[] a) {
        Player p = s instanceof Player pl ? pl : null;
        boolean admin = s.hasPermission("box.admin");
        if (a.length == 0 || !admin) {
            if (p != null && !admin) {
                s.sendMessage(Component.text("The Dungeon elevator is just east of the Box spawn plaza. Step in and wait 3 seconds!", NamedTextColor.GOLD));
                return true;
            }
            s.sendMessage(Component.text("/dungeon tp | edit | setentrance | addspawner <mob> <max> <level> | addboss <"
                    + java.util.Arrays.toString(Bosses.Type.values()) + "> [respawn-min] | addexit | setrift | remove | list | medical [on|off] | reload | repair [confirm] | rebuildmap confirm", NamedTextColor.GRAY));
            return true;
        }
        String sub = a[0].toLowerCase();
        if (p == null && !List.of("list", "reload", "medical", "repair").contains(sub)) {
            s.sendMessage("Players only.");
            return true;
        }
        switch (sub) {
            case "tp" -> {
                arrivedAt.put(p.getUniqueId(), System.currentTimeMillis());
                p.teleport(entrance());
            }
            case "edit" -> {
                if (editors.remove(p.getUniqueId())) {
                    p.setGameMode(GameMode.SURVIVAL);
                    s.sendMessage(Component.text("Edit mode off (back in survival).", NamedTextColor.GRAY));
                    if (editors.isEmpty()) hideMarkers();
                } else {
                    editors.add(p.getUniqueId());
                    if (!isDungeon(p.getWorld())) p.teleport(entrance());
                    p.setGameMode(GameMode.CREATIVE);
                    showMarkers();
                    s.sendMessage(Component.text("Edit mode on: you're in creative; build anything (WorldEdit works too). Markers show the spawn points, bosses and exits; "
                            + "stand where you want one and use /dungeon addspawner|addboss|addexit|setentrance, or /dungeon remove next to one. "
                            + "Mobs only spawn for players in survival.", NamedTextColor.GREEN));
                }
            }
            case "setrift" -> {
                if (!here(p)) return true;
                rift = p.getLocation().getBlock().getLocation().add(0.5, 0, 0.5);
                plugin.rifts.labelRift(rift);
                done(s, "The Rift is here now (decorate it however you like).");
            }
            case "setentrance" -> {
                if (!here(p)) return true;
                entrance = p.getLocation().clone();
                done(s, "Entrance set.");
            }
            case "addspawner" -> {
                if (!here(p) || a.length < 2) {
                    s.sendMessage("/dungeon addspawner <mob> [max] [level]");
                    return true;
                }
                Spawner sp = new Spawner();
                try {
                    sp.type = EntityType.valueOf(a[1].toUpperCase());
                } catch (IllegalArgumentException e) {
                    s.sendMessage("Unknown mob: " + a[1]);
                    return true;
                }
                sp.id = "s" + nextId++;
                sp.at = p.getLocation().getBlock().getLocation().add(0.5, 0, 0.5);
                sp.max = a.length > 2 ? Integer.parseInt(a[2]) : 3;
                sp.level = a.length > 3 ? Integer.parseInt(a[3]) : 1;
                spawners.add(sp);
                keepLoaded(sp.at);
                done(s, "Spawner " + sp.id + " added: up to " + sp.max + " Lv " + sp.level + " " + nice(sp.type));
            }
            case "addboss" -> {
                if (!here(p) || a.length < 2) {
                    s.sendMessage("/dungeon addboss <type> [respawn-minutes]");
                    return true;
                }
                Bosses.Type t;
                try {
                    t = Bosses.Type.valueOf(a[1].toUpperCase());
                } catch (IllegalArgumentException e) {
                    s.sendMessage("Boss types: " + java.util.Arrays.toString(Bosses.Type.values()));
                    return true;
                }
                Bosses.Spot b = new Bosses.Spot("b" + nextId++, p.getLocation().getBlock().getLocation().add(0.5, 0, 0.5), t, a.length > 2 ? Integer.parseInt(a[2]) : 15);
                plugin.bosses.spots.add(b);
                keepLoaded(b.at);
                done(s, "Boss " + b.id + " (" + t + ") added.");
            }
            case "addexit" -> {
                if (!here(p)) return true;
                exits.add(p.getLocation().getBlock().getLocation().add(0.5, 0, 0.5));
                done(s, "Exit added: standing here for 3 seconds takes players back up (build an elevator round it!).");
            }
            case "remove" -> {
                if (!here(p)) return true;
                Location l = p.getLocation();
                String what = null;
                for (var it = spawners.iterator(); it.hasNext() && what == null; ) {
                    Spawner sp = it.next();
                    if (sp.at.distanceSquared(l) < 16) {
                        it.remove();
                        what = "spawner " + sp.id;
                    }
                }
                for (var it = plugin.bosses.spots.iterator(); it.hasNext() && what == null; ) {
                    Bosses.Spot b = it.next();
                    if (b.at.distanceSquared(l) < 16) {
                        plugin.bosses.despawn(b);
                        it.remove();
                        what = "boss " + b.id;
                    }
                }
                for (var it = exits.iterator(); it.hasNext() && what == null; ) {
                    Location x = it.next();
                    if (x.distanceSquared(l) < 16) {
                        it.remove();
                        what = "exit";
                    }
                }
                if (what == null) s.sendMessage("Nothing within 4 blocks.");
                else done(s, "Removed " + what + ".");
            }
            case "list" -> {
                s.sendMessage("Entrance " + str(entrance));
                for (Spawner sp : spawners) s.sendMessage(sp.id + ": " + nice(sp.type) + " x" + sp.max + " Lv" + sp.level + " at " + str(sp.at));
                for (Bosses.Spot b : plugin.bosses.spots) {
                    long wait = Math.max(0, (b.nextAt - System.currentTimeMillis()) / 1000);
                    s.sendMessage(b.id + ": boss " + b.type + " every " + b.respawnMinutes + "m at " + str(b.at) + " - "
                            + (b.alive() ? "ALIVE " + (int) b.boss.getHealth() + " hp" : wait > 0 ? "back in " + wait + "s" : "waiting for a player"));
                }
                for (Location x : exits) s.sendMessage("exit at " + str(x));
            }
            case "reload" -> {
                read(YamlConfiguration.loadConfiguration(file));
                if (!editors.isEmpty()) showMarkers();
                s.sendMessage("dungeon.yml reloaded.");
            }
            case "medical" -> {
                if (a.length < 2 || !List.of("on", "off").contains(a[1].toLowerCase())) {
                    s.sendMessage(Component.text("Dungeon medical is " + (medical ? "ON" : "OFF") + ". /dungeon medical on|off", NamedTextColor.GRAY));
                    return true;
                }
                boolean on = a[1].equalsIgnoreCase("on");
                if (on == medical) {
                    s.sendMessage(Component.text("Dungeon medical is already " + (on ? "on" : "off") + ".", NamedTextColor.GRAY));
                    return true;
                }
                medical = on;
                save();
                for (Player x : world.getPlayers()) {
                    if (!on) plugin.medical.reset(x);
                    x.sendMessage(Component.text(on ? "✚ Medical is back on in the Dungeon: hits wound and bleed, and teammates can revive you when you're down."
                            : "✚ Medical is off in the Dungeon for now: no bleeding or downed state, you just take normal damage.", on ? NamedTextColor.RED : NamedTextColor.GREEN));
                }
                plugin.getLogger().info("Dungeon medical switched " + (on ? "on" : "off") + " by " + s.getName());
                s.sendMessage(Component.text("Dungeon medical is now " + (on ? "ON" : "OFF") + " (saved; stays like this after restarts).", NamedTextColor.GREEN));
            }
            case "repair" -> {
                boolean fill = a.length > 1 && a[1].equals("confirm");
                List<int[]> h = holes(fill);
                Map<String, Integer> where = new java.util.TreeMap<>(); // 8x8 columns, so a doorway an admin cut stands out
                for (int[] b : h) where.merge((b[0] >> 3 << 3) + "," + (b[2] >> 3 << 3), 1, Integer::sum);
                StringBuilder sb = new StringBuilder();
                where.entrySet().stream().sorted((x, y) -> y.getValue() - x.getValue()).limit(12)
                        .forEach(x -> sb.append(" [").append(x.getKey()).append("]x").append(x.getValue()));
                plugin.getLogger().info("Dungeon repair" + (fill ? "" : " (dry run)") + " by " + s.getName() + ": " + h.size() + " holes;" + sb);
                if (h.isEmpty()) s.sendMessage(Component.text("No holes in the built-in rooms.", NamedTextColor.GREEN));
                else if (fill) s.sendMessage(Component.text("Filled " + h.size() + " holes in the built-in rooms.", NamedTextColor.GREEN));
                else s.sendMessage(Component.text(h.size() + " holes in the built-in rooms (x,z of 8x8 areas:" + sb
                        + "). Anything an admin removed on purpose counts too. /dungeon repair confirm fills them all.", NamedTextColor.YELLOW));
            }
            case "rebuildmap" -> {
                if (a.length < 2 || !a[1].equals("confirm")) {
                    s.sendMessage(Component.text("This overwrites the built-in rooms (your edits there are lost) and resets every point. /dungeon rebuildmap confirm",
                            NamedTextColor.RED));
                    return true;
                }
                buildMap();
                done(s, "Map rebuilt.");
            }
            default -> s.sendMessage("Unknown. /dungeon for help");
        }
        return true;
    }

    private boolean here(Player p) {
        if (!isDungeon(p.getWorld())) {
            p.sendMessage(Component.text("Stand in the dungeon first (/dungeon tp).", NamedTextColor.RED));
            return false;
        }
        return true;
    }

    private void done(CommandSender s, String msg) {
        save();
        if (!editors.isEmpty()) showMarkers();
        s.sendMessage(Component.text(msg, NamedTextColor.GREEN));
    }

    private void showMarkers() {
        hideMarkers();
        markers.add(plugin.spawn.label(entrance.clone().add(0, 2.2, 0), Component.text("ENTRANCE", NamedTextColor.GREEN, TextDecoration.BOLD), 1));
        if (rift != null) markers.add(plugin.spawn.label(rift.clone().add(0, 3.6, 0), Component.text("RIFT START", NamedTextColor.LIGHT_PURPLE, TextDecoration.BOLD), 1));
        for (Spawner s : spawners)
            markers.add(plugin.spawn.label(s.at.clone().add(0, 2, 0), Component.text(s.id + ": " + nice(s.type) + " x" + s.max + " Lv" + s.level, NamedTextColor.YELLOW), 1));
        for (Bosses.Spot b : plugin.bosses.spots)
            markers.add(plugin.spawn.label(b.at.clone().add(0, 3, 0), Component.text(b.id + ": BOSS " + b.type, NamedTextColor.RED, TextDecoration.BOLD), 1.2f));
        for (Location x : exits) markers.add(plugin.spawn.label(x.clone().add(0, 2, 0), Component.text("EXIT (elevator up)", NamedTextColor.AQUA), 1));
    }

    private void hideMarkers() {
        for (TextDisplay t : markers) t.remove();
        markers.clear();
    }

    void quit(Player p) {
        inElevator.remove(p.getUniqueId());
        if (editors.remove(p.getUniqueId()) && editors.isEmpty()) hideMarkers();
    }

    void shutdown() {
        hideMarkers();
        if (world != null) for (Entity e : world.getEntities()) if (isMob(e)) e.remove();
        save();
    }

    static final class Void extends org.bukkit.generator.ChunkGenerator {
        @Override
        public boolean shouldGenerateNoise() {
            return false;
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

        @Override
        public Location getFixedSpawnLocation(World w, Random r) {
            return new Location(w, 0.5, F + 1, 1.5);
        }
    }
}
