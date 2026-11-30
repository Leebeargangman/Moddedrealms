package net.moddedrealms.box;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.title.Title;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.FaceAttachable;
import org.bukkit.block.data.Lightable;
import org.bukkit.block.data.Powerable;
import org.bukkit.block.data.type.Switch;
import org.bukkit.entity.AbstractArrow;
import org.bukkit.entity.Arrow;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.Entity;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.util.Transformation;
import org.bukkit.util.Vector;
import org.joml.AxisAngle4f;
import org.joml.Vector3f;

/**
 * Rifts: procedural dungeons, entered from the Rift in the dungeon's entrance hall (stand in it with your party for
 * 3 seconds). Every floor is built fresh: a chain of rooms in random order - fights, traps (arrow walls, spike
 * floors, sweeping fire), puzzles (lights-out levers, a colour pattern to repeat), a treasure room - and a boss at
 * the end. A room's way on stays barred until it's cleared. After the boss: Descend to a harder floor (higher mob
 * levels, more mobs, a tougher boss, better loot) or Leave. Depthforged gear only drops here.
 */
final class Rifts {

    static final int HALF = 8, SPACING = 24, FY = 120, REGION = 600, BASE_X = 10000, MAX_PARTY = 4;

    enum Kind { START, COMBAT, TRAP, PUZZLE, TREASURE, BOSS }

    static final class Room {
        final Kind kind;
        final int cx, cz;
        String variant = "";
        boolean entered, cleared;
        int waves;
        final Set<UUID> alive = new HashSet<>();
        boolean[] lamps;
        final List<Integer> seq = new ArrayList<>();
        int seqPos, showStep = -1;
        long showAt;
        final Map<UUID, Integer> onPad = new HashMap<>();
        final Set<UUID> looted = new HashSet<>();
        Bosses.Spot boss;
        final Set<Long> spikeCells = new HashSet<>();
        long spikeAt;
        double beam;
        final Map<UUID, Long> burnt = new HashMap<>();

        Room(Kind kind, int cx, int cz) {
            this.kind = kind;
            this.cx = cx;
            this.cz = cz;
        }
    }

    static final class Run {
        final int slot;
        int floor = 1;
        final List<UUID> party = new ArrayList<>();
        final List<Room> rooms = new ArrayList<>();
        Material[] theme;
        int x0;
        boolean padsUp;
        final Map<UUID, Integer> padTime = new HashMap<>();

        Run(int slot) {
            this.slot = slot;
            this.x0 = BASE_X + slot * REGION;
        }
    }

    private static final Material[][] THEMES = {
            {Material.STONE_BRICKS, Material.POLISHED_ANDESITE, Material.STONE_BRICKS, Material.LANTERN},
            {Material.DEEPSLATE_BRICKS, Material.POLISHED_DEEPSLATE, Material.DEEPSLATE_TILES, Material.SOUL_LANTERN},
            {Material.NETHER_BRICKS, Material.RED_NETHER_BRICKS, Material.BLACKSTONE, Material.SHROOMLIGHT},
            {Material.PRISMARINE_BRICKS, Material.DARK_PRISMARINE, Material.PRISMARINE, Material.SEA_LANTERN},
            {Material.MUD_BRICKS, Material.PACKED_MUD, Material.MUD_BRICKS, Material.LANTERN},
            {Material.END_STONE_BRICKS, Material.PURPUR_BLOCK, Material.END_STONE_BRICKS, Material.SEA_LANTERN},
    };
    private static final Material[] PADS = {Material.RED_WOOL, Material.BLUE_WOOL, Material.LIME_WOOL, Material.YELLOW_WOOL};

    private final BoxPlugin plugin;
    private final Map<Integer, Run> runs = new HashMap<>();
    private final Map<UUID, Run> byPlayer = new HashMap<>();
    private final Map<UUID, Integer> atRift = new HashMap<>();
    private int tick;

    Rifts(BoxPlugin plugin) {
        this.plugin = plugin;
    }

    private World w() {
        return plugin.dungeon.world;
    }

    Run runOf(Player p) {
        return byPlayer.get(p.getUniqueId());
    }

    private boolean alive(Player p) {
        return p != null && p.isOnline() && !p.isDead() && (p.getGameMode() == GameMode.SURVIVAL || p.getGameMode() == GameMode.ADVENTURE);
    }

    private List<Player> members(Run r) {
        List<Player> out = new ArrayList<>();
        for (UUID id : r.party) {
            Player p = Bukkit.getPlayer(id);
            if (alive(p) && p.getWorld() == w()) out.add(p);
        }
        return out;
    }

    // ---------------------------------------------------------------- the rift in the hall

    /** Builds the rift marker in the hall if it's new (only the floor tiles; admins can move it with /dungeon setrift). */
    void buildRift(Location at) {
        for (int dx = -1; dx <= 1; dx++)
            for (int dz = -1; dz <= 1; dz++) at.clone().add(dx, -1, dz).getBlock().setType(dx == 0 && dz == 0 ? Material.CRYING_OBSIDIAN : Material.OBSIDIAN, false);
    }

    void labelRift(Location at) {
        plugin.spawn.label(at.clone().add(0, 2.8, 0), Component.text("RIFT", NamedTextColor.LIGHT_PURPLE, TextDecoration.BOLD), 2.2f);
        plugin.spawn.label(at.clone().add(0, 1.9, 0), Component.text("A new dungeon every time • gets harder every floor", NamedTextColor.WHITE)
                .appendNewline().append(Component.text("Stand here with your party (up to 4) for 3 seconds", NamedTextColor.YELLOW)), 0.9f);
    }

    /** Every second. */
    void second() {
        Location rift = plugin.dungeon.rift;
        if (rift != null) {
            w().spawnParticle(Particle.PORTAL, rift.clone().add(0, 1, 0), 40, 0.6, 1, 0.6, 0.3);
            for (Player p : w().getPlayers()) {
                if (!alive(p) || byPlayer.containsKey(p.getUniqueId()) || p.getLocation().distanceSquared(rift) > 2.5) {
                    atRift.remove(p.getUniqueId());
                    continue;
                }
                int n = atRift.merge(p.getUniqueId(), 1, Integer::sum);
                if (n < 3) {
                    p.showTitle(Title.title(Component.text("RIFT", NamedTextColor.LIGHT_PURPLE, TextDecoration.BOLD),
                            Component.text("Opening in " + (3 - n) + "...", NamedTextColor.GRAY), Title.Times.times(java.time.Duration.ZERO,
                                    java.time.Duration.ofMillis(1100), java.time.Duration.ofMillis(200))));
                    continue;
                }
                atRift.remove(p.getUniqueId());
                List<Player> party = new ArrayList<>();
                party.add(p);
                for (Player o : w().getPlayers())
                    if (o != p && party.size() < MAX_PARTY && alive(o) && !byPlayer.containsKey(o.getUniqueId()) && o.getLocation().distanceSquared(rift) < 16) party.add(o);
                start(party);
            }
        }
        for (Run r : new ArrayList<>(runs.values())) runSecond(r);
    }

    // ---------------------------------------------------------------- building a floor

    private void start(List<Player> party) {
        int slot = 0;
        while (runs.containsKey(slot)) slot++;
        Run r = new Run(slot);
        runs.put(slot, r);
        for (Player p : party) {
            r.party.add(p.getUniqueId());
            byPlayer.put(p.getUniqueId(), r);
        }
        build(r);
        enterFloor(r);
    }

    private void enterFloor(Run r) {
        Location s = new Location(w(), r.x0 + 0.5, FY + 1, 0.5, 180, 0);
        for (Player p : members(r)) {
            plugin.antiCheat.exempt(p, 4000);
            p.teleport(s);
            p.showTitle(Title.title(Component.text("RIFT • FLOOR " + r.floor, NamedTextColor.LIGHT_PURPLE, TextDecoration.BOLD),
                    Component.text(r.rooms.size() - 2 + " rooms, then a boss", NamedTextColor.GRAY)));
            p.playSound(p.getLocation(), Sound.BLOCK_END_PORTAL_SPAWN, 0.6f, 1.2f);
            plugin.clones.online(p);
        }
    }

    private void build(Run r) {
        clearRegion(r);
        r.rooms.clear();
        r.padsUp = false;
        ThreadLocalRandom rnd = ThreadLocalRandom.current();
        r.theme = THEMES[rnd.nextInt(THEMES.length)];
        int n = 5 + Math.min(3, r.floor / 2);
        List<Kind> mid = new ArrayList<>(List.of(Kind.TRAP, Kind.PUZZLE));
        if (rnd.nextDouble() < 0.7) mid.add(Kind.TREASURE);
        while (mid.size() < n - 2) mid.add(rnd.nextDouble() < 0.25 ? (rnd.nextBoolean() ? Kind.TRAP : Kind.PUZZLE) : Kind.COMBAT);
        Collections.shuffle(mid);
        List<Kind> kinds = new ArrayList<>();
        kinds.add(Kind.START);
        kinds.addAll(mid.subList(0, n - 2));
        kinds.add(Kind.BOSS);
        for (int cx = (r.x0 - HALF - 2) >> 4; cx <= (r.x0 + HALF + 2) >> 4; cx++)
            for (int cz = (-(n - 1) * SPACING - HALF - 2) >> 4; cz <= (HALF + 2) >> 4; cz++) w().getChunkAt(cx, cz).addPluginChunkTicket(plugin);
        for (int k = 0; k < kinds.size(); k++) {
            Room room = new Room(kinds.get(k), r.x0, -k * SPACING);
            r.rooms.add(room);
            buildRoom(r, room, k == 0, k == kinds.size() - 1);
            if (k > 0) corridor(r, r.rooms.get(k - 1), room);
        }
        r.rooms.get(0).cleared = true;
        openGate(r, r.rooms.get(0));
        StringBuilder log = new StringBuilder("Rift " + r.slot + " floor " + r.floor + ":");
        for (Room room : r.rooms) log.append(' ').append(room.kind).append(room.variant.isEmpty() ? "" : "/" + room.variant);
        plugin.getLogger().info(log.toString());
    }

    private void set(int x, int y, int z, Material m) {
        w().getBlockAt(x, y, z).setType(m, false);
    }

    private void buildRoom(Run r, Room room, boolean first, boolean last) {
        Material wall = r.theme[0], floor = r.theme[1], ceil = r.theme[2], light = r.theme[3];
        int h = room.kind == Kind.BOSS ? 9 : 7;
        ThreadLocalRandom rnd = ThreadLocalRandom.current();
        for (int x = room.cx - HALF; x <= room.cx + HALF; x++)
            for (int z = room.cz - HALF; z <= room.cz + HALF; z++) {
                boolean edge = Math.abs(x - room.cx) == HALF || Math.abs(z - room.cz) == HALF;
                set(x, FY - 1, z, Material.BEDROCK);
                set(x, FY, z, edge ? wall : floor);
                for (int y = FY + 1; y <= FY + h; y++) set(x, y, z, edge ? wall : Material.AIR);
                set(x, FY + h + 1, z, ceil);
                if (!edge && (x - room.cx) % 4 == 0 && (z - room.cz) % 4 == 0) {
                    if (light == Material.LANTERN || light == Material.SOUL_LANTERN) set(x, FY + h, z, light);
                    else set(x, FY + h + 1, z, light);
                }
            }
        // doorways: back (+z) unless first, on (-z) unless last; the way on starts barred
        for (int dx = -2; dx <= 2; dx++)
            for (int y = FY + 1; y <= FY + 5; y++) {
                if (!first) set(room.cx + dx, y, room.cz + HALF, Material.AIR);
                if (!last) set(room.cx + dx, y, room.cz - HALF, Material.IRON_BARS);
            }
        switch (room.kind) {
            case COMBAT -> {
                for (int i = 0; i < 4; i++) { // some cover
                    int x = room.cx + rnd.nextInt(-5, 6), z = room.cz + rnd.nextInt(-5, 6);
                    if (Math.abs(x - room.cx) < 2 && Math.abs(z - room.cz) < 2) continue;
                    for (int y = FY + 1; y <= FY + 1 + rnd.nextInt(2); y++) set(x, y, z, rnd.nextBoolean() ? Material.BARREL : wall);
                }
                room.waves = r.floor >= 3 ? 2 : 1;
            }
            case TRAP -> {
                room.variant = List.of("arrows", "spikes", "flames").get(rnd.nextInt(3));
                for (int dx = -HALF + 1; dx <= HALF - 1; dx++) set(room.cx + dx, FY, room.cz - HALF + 1, Material.GOLD_BLOCK); // the finish line
                if (room.variant.equals("spikes"))
                    for (int x = room.cx - HALF + 1; x <= room.cx + HALF - 1; x++)
                        for (int z = room.cz - HALF + 2; z <= room.cz + HALF - 1; z++) set(x, FY, z, ((x + z) & 1) == 0 ? Material.POLISHED_BLACKSTONE : Material.CHISELED_POLISHED_BLACKSTONE);
            }
            case PUZZLE -> {
                room.variant = rnd.nextBoolean() ? "lights" : "simon";
                if (room.variant.equals("lights")) {
                    room.lamps = new boolean[]{true, true, true, true};
                    int presses = 2 + rnd.nextInt(3);
                    for (int i = 0; i < presses; i++) toggle(room.lamps, rnd.nextInt(4));
                    if (allOn(room.lamps)) toggle(room.lamps, 1);
                    for (int i = 0; i < 4; i++) {
                        int x = room.cx - 3 + i * 2;
                        Block lever = w().getBlockAt(x, FY + 1, room.cz - 3);
                        lever.setType(Material.LEVER, false);
                        if (lever.getBlockData() instanceof Switch sw) {
                            sw.setAttachedFace(FaceAttachable.AttachedFace.FLOOR);
                            sw.setFacing(BlockFace.NORTH);
                            lever.setBlockData(sw, false);
                        }
                        set(x, FY, room.cz - 3, Material.POLISHED_ANDESITE);
                    }
                    showLamps(room);
                } else {
                    int len = 3 + Math.min(5, r.floor / 2);
                    for (int i = 0; i < len; i++) room.seq.add(rnd.nextInt(4));
                    for (int i = 0; i < 4; i++) paintPad(room, i, PADS[i]);
                }
            }
            case TREASURE -> set(room.cx, FY + 1, room.cz, Material.VAULT);
            default -> {
            }
        }
        String what = switch (room.kind) {
            case START -> "Floor " + r.floor;
            case COMBAT -> "Fight!";
            case TRAP -> room.variant.equals("arrows") ? "Arrow trap: get to the gold line" : room.variant.equals("spikes") ? "Spike floor: watch for the red, cross to the gold line"
                    : "Fire: dodge the beam, cross to the gold line";
            case PUZZLE -> room.variant.equals("lights") ? "Light every lamp: each lever flips itself and its neighbours" : "Watch the pads light up, then step on them in that order";
            case TREASURE -> "Treasure: right-click the vault";
            case BOSS -> "Boss";
        };
        plugin.spawn.label(new Location(w(), room.cx + 0.5, FY + 4, room.cz + HALF - 1.5), Component.text(what, NamedTextColor.LIGHT_PURPLE), 0.9f);
    }

    private void corridor(Run r, Room a, Room b) {
        for (int z = b.cz + HALF + 1; z <= a.cz - HALF - 1; z++)
            for (int dx = -3; dx <= 3; dx++) {
                int x = a.cx + dx;
                boolean side = Math.abs(dx) == 3;
                set(x, FY - 1, z, Material.BEDROCK);
                set(x, FY, z, side ? r.theme[0] : r.theme[1]);
                for (int y = FY + 1; y <= FY + 5; y++) set(x, y, z, side ? r.theme[0] : Material.AIR);
                set(x, FY + 6, z, r.theme[2]);
            }
    }

    private void openGate(Run r, Room room) {
        for (int dx = -2; dx <= 2; dx++) for (int y = FY + 1; y <= FY + 5; y++) {
            Block b = w().getBlockAt(room.cx + dx, y, room.cz - HALF);
            if (b.getType() == Material.IRON_BARS) b.setType(Material.AIR, false);
        }
    }

    private void clearRegion(Run r) {
        int maxRooms = 9;
        for (Entity e : w().getEntities()) {
            Location l = e.getLocation();
            if (e instanceof Player || Math.abs(l.getX() - r.x0) > HALF + 4 || l.getZ() > HALF + 4 || l.getZ() < -maxRooms * SPACING) continue;
            if (l.getY() < FY - 4 || l.getY() > FY + 14) continue;
            e.remove();
        }
        for (int x = r.x0 - HALF - 1; x <= r.x0 + HALF + 1; x++)
            for (int z = -maxRooms * SPACING; z <= HALF + 1; z++) {
                for (int y = FY - 1; y <= FY + 11; y++) {
                    Block b = w().getBlockAt(x, y, z);
                    if (!b.getType().isAir()) b.setType(Material.AIR, false);
                }
            }
        for (Room room : r.rooms) if (room.boss != null) {
            plugin.bosses.despawn(room.boss);
            plugin.bosses.spots.remove(room.boss);
        }
    }

    // ---------------------------------------------------------------- playing a floor

    private boolean inRoom(Location l, Room room) {
        return Math.abs(l.getX() - (room.cx + 0.5)) < HALF - 0.5 && Math.abs(l.getZ() - (room.cz + 0.5)) < HALF - 0.5 && Math.abs(l.getY() - FY - 1) < 6;
    }

    private void runSecond(Run r) {
        List<Player> ms = members(r);
        r.party.removeIf(id -> {
            Player p = Bukkit.getPlayer(id);
            boolean gone = p == null || !p.isOnline() || (p.getWorld() == w() && Math.abs(p.getLocation().getX() - r.x0) > REGION / 2.0) || p.getWorld() != w();
            if (gone) byPlayer.remove(id);
            return gone;
        });
        if (r.party.isEmpty()) {
            end(r);
            return;
        }
        for (Room room : r.rooms) {
            if (room.cleared && room.kind != Kind.BOSS) continue;
            boolean someone = false;
            for (Player p : ms) if (inRoom(p.getLocation(), room)) someone = true;
            if (!someone && !room.entered) continue;
            if (!room.entered) {
                room.entered = true;
                enter(r, room);
            }
            progress(r, room, ms);
        }
        if (r.padsUp) pads(r, ms);
    }

    private void enter(Run r, Room room) {
        switch (room.kind) {
            case COMBAT -> wave(r, room);
            case TREASURE -> clear(r, room);
            case BOSS -> {
                Bosses.Type[] types = Bosses.Type.values();
                Bosses.Type t = types[Math.min(types.length - 1, ThreadLocalRandom.current().nextInt(Math.min(types.length, 1 + r.floor / 2)))];
                Bosses.Spot s = new Bosses.Spot("rift" + r.slot, new Location(w(), room.cx + 0.5, FY + 1, room.cz + 0.5), t, 100000);
                s.hpMult = 0.6 + 0.25 * r.floor;
                room.boss = s;
                plugin.bosses.spots.add(s);
            }
            case PUZZLE -> {
                if (room.variant.equals("simon")) {
                    room.showStep = 0;
                    room.showAt = 0;
                }
            }
            default -> {
            }
        }
    }

    private void wave(Run r, Room room) {
        EntityType[] pool = switch (Math.min(5, r.floor)) {
            case 1 -> new EntityType[]{EntityType.ZOMBIE, EntityType.SKELETON, EntityType.SPIDER};
            case 2 -> new EntityType[]{EntityType.ZOMBIE, EntityType.SKELETON, EntityType.HUSK, EntityType.STRAY, EntityType.CAVE_SPIDER};
            case 3 -> new EntityType[]{EntityType.HUSK, EntityType.STRAY, EntityType.VINDICATOR, EntityType.PILLAGER, EntityType.SPIDER};
            case 4 -> new EntityType[]{EntityType.VINDICATOR, EntityType.PILLAGER, EntityType.WITHER_SKELETON, EntityType.BLAZE};
            default -> new EntityType[]{EntityType.WITHER_SKELETON, EntityType.BLAZE, EntityType.PIGLIN_BRUTE, EntityType.VINDICATOR, EntityType.EVOKER};
        };
        int count = 2 + r.floor + r.party.size();
        int level = Math.min(12, 1 + r.floor);
        ThreadLocalRandom rnd = ThreadLocalRandom.current();
        for (int i = 0; i < count; i++) {
            Location at = new Location(w(), room.cx + 0.5 + rnd.nextInt(-5, 6), FY + 1, room.cz + 0.5 + rnd.nextInt(-5, 3));
            if (!at.getBlock().isPassable()) at.add(0, 1, 0);
            LivingEntity m = plugin.dungeon.spawnMob(pool[rnd.nextInt(pool.length)], at, level, "rift");
            if (m != null) room.alive.add(m.getUniqueId());
        }
        room.waves--;
    }

    private void progress(Run r, Room room, List<Player> ms) {
        switch (room.kind) {
            case COMBAT -> {
                room.alive.removeIf(id -> {
                    Entity e = Bukkit.getEntity(id);
                    return e == null || e.isDead() || !e.isValid();
                });
                if (room.alive.isEmpty()) {
                    if (room.waves > 0) {
                        for (Player p : ms) p.sendActionBar(Component.text("Another wave!", NamedTextColor.RED));
                        wave(r, room);
                    } else clear(r, room);
                }
            }
            case TRAP -> {
                for (Player p : ms) if (inRoom(p.getLocation(), room) && p.getLocation().getZ() < room.cz - HALF + 2.6) clear(r, room);
            }
            case BOSS -> {
                if (room.boss != null && !room.boss.alive() && room.boss.nextAt > System.currentTimeMillis()) { // it died
                    plugin.bosses.spots.remove(room.boss);
                    room.boss = null;
                    room.cleared = true;
                    floorCleared(r, room);
                }
            }
            default -> {
            }
        }
    }

    private void clear(Run r, Room room) {
        if (room.cleared) return;
        room.cleared = true;
        openGate(r, room);
        for (Player p : members(r)) {
            p.sendActionBar(Component.text("Room cleared - the way on is open", NamedTextColor.GREEN));
            p.playSound(p.getLocation(), Sound.BLOCK_IRON_DOOR_OPEN, 0.8f, 1.2f);
        }
    }

    /** Every tick: traps and the colour pattern. */
    void tick() {
        tick++;
        for (Run r : runs.values()) {
            List<Player> ms = members(r);
            for (Room room : r.rooms) {
                if (!room.entered || room.cleared) continue;
                if (room.kind == Kind.TRAP) trap(r, room, ms);
                if (room.kind == Kind.PUZZLE && room.variant.equals("simon")) simon(r, room, ms);
            }
        }
    }

    private void trap(Run r, Room room, List<Player> ms) {
        ThreadLocalRandom rnd = ThreadLocalRandom.current();
        double dmg = 2 + r.floor * 0.6;
        switch (room.variant) {
            case "arrows" -> {
                if (tick % 15 != 0) return;
                for (int i = 0; i < 3 + r.floor / 2; i++) {
                    boolean left = rnd.nextBoolean();
                    Location from = new Location(w(), room.cx + 0.5 + (left ? -(HALF - 1.2) : HALF - 1.2), FY + 1.2 + rnd.nextDouble(), room.cz + 0.5 + rnd.nextInt(-HALF + 3, HALF - 1));
                    Arrow a = w().spawnArrow(from, new Vector(left ? 1 : -1, 0, 0), 1.6f, 1.5f);
                    a.setDamage(dmg);
                    a.setPickupStatus(AbstractArrow.PickupStatus.DISALLOWED);
                    Bukkit.getScheduler().runTaskLater(plugin, () -> {
                        if (a.isValid()) a.remove();
                    }, 40);
                }
                w().playSound(new Location(w(), room.cx, FY + 2, room.cz), Sound.BLOCK_DISPENSER_LAUNCH, 1, 1);
            }
            case "spikes" -> {
                long now = tick;
                if (room.spikeCells.isEmpty() && now >= room.spikeAt) {
                    for (int x = room.cx - HALF + 1; x <= room.cx + HALF - 1; x++)
                        for (int z = room.cz - HALF + 2; z <= room.cz + HALF - 1; z++) if (rnd.nextDouble() < 0.35) room.spikeCells.add(((long) x << 32) | (z & 0xffffffffL));
                    room.spikeAt = now + 25;
                }
                if (!room.spikeCells.isEmpty()) {
                    if (now < room.spikeAt) {
                        if (now % 5 == 0) for (long c : room.spikeCells)
                            w().spawnParticle(Particle.DUST, (int) (c >> 32) + 0.5, FY + 1.05, (int) c + 0.5, 1, 0.25, 0, 0.25, new Particle.DustOptions(Color.RED, 1.2f));
                    } else {
                        for (long c : room.spikeCells) {
                            Location at = new Location(w(), (int) (c >> 32), FY + 1, (int) c);
                            BlockDisplay d = w().spawn(at.clone().add(0.3, 0, 0.3), BlockDisplay.class, b -> {
                                b.setPersistent(false);
                                b.setBlock(Material.POINTED_DRIPSTONE.createBlockData());
                                b.setTransformation(new Transformation(new Vector3f(), new AxisAngle4f(), new Vector3f(0.4f, 1.1f, 0.4f), new AxisAngle4f()));
                            });
                            Bukkit.getScheduler().runTaskLater(plugin, d::remove, 12);
                            for (Player p : ms)
                                if (p.getLocation().getBlockX() == at.getBlockX() && p.getLocation().getBlockZ() == at.getBlockZ() && p.getLocation().getY() < FY + 1.6) p.damage(dmg + 1);
                        }
                        w().playSound(new Location(w(), room.cx, FY + 1, room.cz), Sound.BLOCK_POINTED_DRIPSTONE_LAND, 1, 0.8f);
                        room.spikeCells.clear();
                        room.spikeAt = now + 30;
                    }
                }
            }
            default -> { // flames: a beam sweeping round the middle
                room.beam += Math.toRadians(4 + r.floor * 0.6);
                if (tick % 2 != 0) return;
                for (int arm = 0; arm < (r.floor >= 4 ? 2 : 1); arm++) {
                    double a = room.beam + arm * Math.PI;
                    for (double d = 0.5; d < HALF - 1; d += 0.6) {
                        double x = room.cx + 0.5 + Math.cos(a) * d, z = room.cz + 0.5 + Math.sin(a) * d;
                        w().spawnParticle(Particle.FLAME, x, FY + 1.3, z, 1, 0.05, 0.1, 0.05, 0.01);
                        for (Player p : ms) {
                            if (Math.abs(p.getLocation().getX() - x) > 0.7 || Math.abs(p.getLocation().getZ() - z) > 0.7) continue;
                            if (tick - room.burnt.getOrDefault(p.getUniqueId(), 0L) < 10) continue;
                            room.burnt.put(p.getUniqueId(), (long) tick);
                            p.setFireTicks(40);
                            p.damage(dmg * 0.6);
                        }
                    }
                }
            }
        }
    }

    // ---- lights-out levers

    private static void toggle(boolean[] lamps, int i) {
        for (int j = i - 1; j <= i + 1; j++) if (j >= 0 && j < lamps.length) lamps[j] = !lamps[j];
    }

    private static boolean allOn(boolean[] lamps) {
        for (boolean b : lamps) if (!b) return false;
        return true;
    }

    private void showLamps(Room room) {
        for (int i = 0; i < 4; i++) {
            Block b = w().getBlockAt(room.cx - 3 + i * 2, FY + 4, room.cz - HALF);
            b.setType(Material.REDSTONE_LAMP, false);
            if (b.getBlockData() instanceof Lightable l) {
                l.setLit(room.lamps[i]);
                b.setBlockData(l, false);
            }
        }
    }

    /** A lever in a Rift: true if it was one of ours (then the click is handled here). */
    boolean lever(Player p, Block b) {
        Run r = runOf(p);
        if (r == null) return false;
        for (Room room : r.rooms) {
            if (room.kind != Kind.PUZZLE || !room.variant.equals("lights") || room.cleared || b.getY() != FY + 1 || b.getZ() != room.cz - 3) continue;
            int i = (b.getX() - (room.cx - 3)) / 2;
            if ((b.getX() - (room.cx - 3)) % 2 != 0 || i < 0 || i > 3) continue;
            toggle(room.lamps, i);
            if (b.getBlockData() instanceof Powerable pw) {
                pw.setPowered(!pw.isPowered());
                b.setBlockData(pw, false);
            }
            showLamps(room);
            p.playSound(b.getLocation(), Sound.BLOCK_LEVER_CLICK, 1, 1);
            if (allOn(room.lamps)) clear(r, room);
            return true;
        }
        return false;
    }

    // ---- the colour pattern

    private Location padCentre(Room room, int i) {
        int dx = i % 2 == 0 ? -3 : 3, dz = i < 2 ? -3 : 3;
        return new Location(w(), room.cx + dx, FY, room.cz + dz);
    }

    private void paintPad(Room room, int i, Material m) {
        Location c = padCentre(room, i);
        for (int dx = -1; dx <= 1; dx++) for (int dz = -1; dz <= 1; dz++) w().getBlockAt(c.getBlockX() + dx, FY, c.getBlockZ() + dz).setType(m, false);
    }

    private void flash(Room room, int i) {
        paintPad(room, i, Material.GLOWSTONE);
        Location c = padCentre(room, i).add(0.5, 1, 0.5);
        w().playSound(c, Sound.BLOCK_NOTE_BLOCK_BELL, 1, 0.7f + i * 0.25f);
        w().spawnParticle(Particle.END_ROD, c, 15, 0.8, 0.3, 0.8, 0.02);
        Bukkit.getScheduler().runTaskLater(plugin, () -> paintPad(room, i, PADS[i]), 10);
    }

    private int padUnder(Room room, Location l) {
        for (int i = 0; i < 4; i++) {
            Location c = padCentre(room, i);
            if (Math.abs(l.getBlockX() - c.getBlockX()) <= 1 && Math.abs(l.getBlockZ() - c.getBlockZ()) <= 1 && l.getY() < FY + 1.6) return i;
        }
        return -1;
    }

    private void simon(Run r, Room room, List<Player> ms) {
        if (room.showStep >= 0) { // showing the pattern
            if (tick < room.showAt) return;
            if (room.showStep < room.seq.size()) {
                flash(room, room.seq.get(room.showStep++));
                room.showAt = tick + 16;
            } else {
                room.showStep = -1;
                room.seqPos = 0;
                room.onPad.clear();
                for (Player p : ms) if (inRoom(p.getLocation(), room)) p.sendActionBar(Component.text("Your turn: step on the pads in that order", NamedTextColor.YELLOW));
            }
            return;
        }
        for (Player p : ms) {
            if (!inRoom(p.getLocation(), room)) continue;
            int pad = padUnder(room, p.getLocation());
            Integer was = room.onPad.put(p.getUniqueId(), pad);
            if (pad < 0 || (was != null && was == pad)) continue;
            if (pad == room.seq.get(room.seqPos)) {
                flash(room, pad);
                if (++room.seqPos >= room.seq.size()) {
                    clear(r, room);
                    return;
                }
            } else {
                w().playSound(p.getLocation(), Sound.BLOCK_NOTE_BLOCK_BASS, 1, 0.5f);
                p.damage(2);
                for (Player o : ms) o.sendActionBar(Component.text("Wrong pad! Watch again...", NamedTextColor.RED));
                room.showStep = 0;
                room.showAt = tick + 40;
                return;
            }
        }
    }

    // ---------------------------------------------------------------- treasure and rewards

    /** Right-click the treasure vault: each party member loots it once. */
    boolean treasure(Player p, Block b) {
        Run r = runOf(p);
        if (r == null || b.getType() != Material.VAULT) return false;
        for (Room room : r.rooms) {
            if (room.kind != Kind.TREASURE || b.getX() != room.cx || b.getZ() != room.cz) continue;
            if (!room.looted.add(p.getUniqueId())) {
                plugin.deny(p, "You've already taken your share");
                return true;
            }
            ThreadLocalRandom rnd = ThreadLocalRandom.current();
            List<String> got = new ArrayList<>();
            if (rnd.nextDouble() < 0.5) {
                ItemStack g = plugin.dgear.random(r.floor);
                give(p, g);
                got.add(net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText().serialize(g.getItemMeta().displayName()));
            }
            give(p, plugin.medical.item(Medical.Kind.BANDAGE, 3));
            give(p, plugin.medical.item(Medical.Kind.MEDKIT, 1));
            got.add("medical supplies");
            Profile pr = plugin.profiles.get(p);
            double money = plugin.econ.rankCost(Math.min(plugin.econ.maxRank, pr.rank + 1)) * 0.1 * r.floor;
            pr.add(money);
            got.add(Econ.money(money));
            if (rnd.nextDouble() < 0.25) {
                give(p, plugin.crates.key(Power.Rarity.RARE, 1));
                got.add("a Rare Crate Key");
            }
            p.sendMessage(Component.text("Treasure: " + String.join(", ", got), NamedTextColor.GOLD));
            p.playSound(p.getLocation(), Sound.BLOCK_VAULT_OPEN_SHUTTER, 1, 1);
            return true;
        }
        return false;
    }

    private void give(Player p, org.bukkit.inventory.ItemStack it) {
        for (var left : p.getInventory().addItem(it).values()) p.getWorld().dropItemNaturally(p.getLocation(), left);
    }

    private void floorCleared(Run r, Room room) {
        ThreadLocalRandom rnd = ThreadLocalRandom.current();
        int f = r.floor;
        for (Player p : members(r)) {
            Profile pr = plugin.profiles.get(p);
            List<String> got = new ArrayList<>();
            double money = plugin.econ.rankCost(Math.min(plugin.econ.maxRank, pr.rank + 1)) * 0.15 * f;
            pr.add(money);
            got.add(Econ.money(money));
            if (rnd.nextDouble() < 0.3 + 0.05 * f) {
                give(p, plugin.crates.key(Power.Rarity.RARE, 1));
                got.add("a Rare Key");
            }
            if (f >= 3 && rnd.nextDouble() < 0.15 + 0.03 * f) {
                give(p, plugin.crates.key(Power.Rarity.EPIC, 1));
                got.add("an Epic Key");
            }
            if (f >= 6 && rnd.nextDouble() < 0.08 + 0.02 * (f - 6)) {
                give(p, plugin.crates.key(Power.Rarity.LEGENDARY, 1));
                got.add("a Legendary Key");
            }
            if (rnd.nextDouble() < 0.35 + 0.05 * f) {
                var g = plugin.dgear.random(f);
                give(p, g);
                got.add(net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText().serialize(g.getItemMeta().displayName()));
            }
            p.sendMessage(Component.text("Floor " + f + " cleared! " + String.join(", ", got), NamedTextColor.LIGHT_PURPLE, TextDecoration.BOLD));
            p.showTitle(Title.title(Component.text("FLOOR " + f + " CLEARED", NamedTextColor.LIGHT_PURPLE, TextDecoration.BOLD),
                    Component.text("Green: go deeper • Red: leave", NamedTextColor.GRAY)));
        }
        if (f >= 5) Bukkit.broadcast(Component.text(names(r) + " cleared Rift floor " + f + "!", NamedTextColor.LIGHT_PURPLE));
        // the two pads
        for (int dx = -1; dx <= 1; dx++)
            for (int dz = -1; dz <= 1; dz++) {
                set(room.cx - 4 + dx, FY, room.cz + dz, Material.EMERALD_BLOCK);
                set(room.cx + 4 + dx, FY, room.cz + dz, Material.REDSTONE_BLOCK);
            }
        plugin.spawn.label(new Location(w(), room.cx - 3.5, FY + 2.5, room.cz + 0.5), Component.text("DESCEND", NamedTextColor.GREEN, TextDecoration.BOLD)
                .appendNewline().append(Component.text("Floor " + (f + 1) + " (harder)", NamedTextColor.WHITE)), 1.2f);
        plugin.spawn.label(new Location(w(), room.cx + 4.5, FY + 2.5, room.cz + 0.5), Component.text("LEAVE", NamedTextColor.RED, TextDecoration.BOLD)
                .appendNewline().append(Component.text("Back to the hall", NamedTextColor.WHITE)), 1.2f);
        r.padsUp = true;
    }

    private String names(Run r) {
        List<String> n = new ArrayList<>();
        for (UUID id : r.party) {
            Player p = Bukkit.getPlayer(id);
            if (p != null) n.add(p.getName());
        }
        return String.join(", ", n);
    }

    private void pads(Run r, List<Player> ms) {
        Room boss = r.rooms.get(r.rooms.size() - 1);
        for (Player p : ms) {
            Location l = p.getLocation();
            int which = 0;
            if (Math.abs(l.getBlockZ() - boss.cz) <= 1 && l.getY() < FY + 1.6) {
                if (Math.abs(l.getBlockX() - (boss.cx - 4)) <= 1) which = 1;
                else if (Math.abs(l.getBlockX() - (boss.cx + 4)) <= 1) which = 2;
            }
            if (which == 0) {
                r.padTime.remove(p.getUniqueId());
                continue;
            }
            int n = r.padTime.merge(p.getUniqueId(), 1, Integer::sum);
            if (n < 3) {
                p.sendActionBar(Component.text(which == 1 ? "Descending in " + (3 - n) + "..." : "Leaving in " + (3 - n) + "...", which == 1 ? NamedTextColor.GREEN : NamedTextColor.RED));
                continue;
            }
            r.padTime.remove(p.getUniqueId());
            if (which == 2) {
                leave(p, r);
            } else {
                r.floor++;
                build(r);
                enterFloor(r);
                return;
            }
        }
    }

    private void leave(Player p, Run r) {
        r.party.remove(p.getUniqueId());
        byPlayer.remove(p.getUniqueId());
        plugin.antiCheat.exempt(p, 4000);
        p.teleport(plugin.dungeon.entrance());
        p.sendMessage(Component.text("You made it out of the Rift (floor " + r.floor + ").", NamedTextColor.LIGHT_PURPLE));
        plugin.clones.online(p);
        if (r.party.isEmpty()) end(r);
    }

    /** A party member died: they're out of the run (they wake up in the hall). */
    void died(Player p) {
        Run r = byPlayer.remove(p.getUniqueId());
        if (r == null) return;
        r.party.remove(p.getUniqueId());
        p.sendMessage(Component.text("You fell on Rift floor " + r.floor + ".", NamedTextColor.RED));
        if (r.party.isEmpty()) end(r);
    }

    void quit(Player p) {
        died(p);
    }

    private void end(Run r) {
        runs.remove(r.slot);
        clearRegion(r);
        for (UUID id : r.party) byPlayer.remove(id);
        for (int cx = (r.x0 - HALF - 2) >> 4; cx <= (r.x0 + HALF + 2) >> 4; cx++)
            for (int cz = (-9 * SPACING - HALF - 2) >> 4; cz <= (HALF + 2) >> 4; cz++) w().getChunkAt(cx, cz).removePluginChunkTicket(plugin);
    }

    void shutdown() {
        for (Run r : new ArrayList<>(runs.values())) {
            for (Player p : members(r)) p.teleport(plugin.dungeon.entrance());
            end(r);
        }
    }

    int active() {
        return runs.size();
    }
}
