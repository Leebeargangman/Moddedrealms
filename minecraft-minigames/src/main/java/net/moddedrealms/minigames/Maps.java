package net.moddedrealms.minigames;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.UUID;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Tag;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockState;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.Openable;
import org.bukkit.block.structure.Mirror;
import org.bukkit.block.structure.StructureRotation;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.structure.Structure;
import org.bukkit.util.BlockVector;
import org.bukkit.util.BoundingBox;

/**
 * Maps staff can fix up. Every game has a spare copy of its map, the template, where no match ever runs: operators
 * build there in creative, and /mg map save writes it to plugins/ModdedrealmsMinigames/maps/&lt;game&gt;.nbt and copies it
 * into every arena (an arena in use gets it when its match ends). Without a saved map the built-in design is used.
 * Saved maps are read back for the game logic too: Murder Mystery bots walk on the saved floor, and TNT Run puts the
 * saved floors back after every match.
 */
final class Maps {

    static final int TEMPLATE = -1;
    private static final int KEEP_OLD = 10;

    private final MinigamesPlugin plugin;
    private final File dir, oldDir, stateFile;
    private final YamlConfiguration state;
    private final Map<GameType, Structure> saved = new EnumMap<>(GameType.class);
    /** Whether the saved structure has every block of the region, air included (else pasting clears first). */
    private final Map<GameType, Boolean> complete = new EnumMap<>(GameType.class);
    /** TNT Run: the floor blocks of the saved map (packed offsets in the region, and what goes there). */
    private int[] floorAt = new int[0];
    private BlockData[] floorData = new BlockData[0];
    private Mansion.Nav nav = Mansion.Nav.fromPlan();
    private final Map<UUID, String> editing = new HashMap<>();

    Maps(MinigamesPlugin plugin) {
        this.plugin = plugin;
        dir = new File(plugin.getDataFolder(), "maps");
        oldDir = new File(dir, "old");
        stateFile = new File(dir, "state.yml");
        state = YamlConfiguration.loadConfiguration(stateFile);
    }

    // ------------------------------------------------------------ where the maps are

    /** The corner of the part of the world that counts as the map, relative to the arena origin. */
    static int[] offset(GameType t) {
        return switch (t) {
            case TNTRUN -> new int[] {-TntRun.RADIUS - 6, TntRun.DEATH - 4, -TntRun.RADIUS - 6};
            case MURDER -> new int[] {-4, -2, -4};
            case HIDE -> new int[] {-2, -2, -2};
            case SKY -> new int[] {-SkyIslands.BOUND, SkyIslands.DEATH - 2, -SkyIslands.BOUND};
        };
    }

    static int[] size(GameType t) {
        return switch (t) {
            case TNTRUN -> new int[] {2 * TntRun.RADIUS + 13, TntRun.LAYERS[0] + 14 - (TntRun.DEATH - 4) + 1, 2 * TntRun.RADIUS + 13};
            case MURDER -> new int[] {Mansion.W + 8, 13, Mansion.H + 8};
            case HIDE -> new int[] {HideSeek.SIZE + 4, 12, HideSeek.SIZE + 4};
            case SKY -> new int[] {2 * SkyIslands.BOUND + 1, SkyIslands.LOBBY + 3 - (SkyIslands.DEATH - 2) + 1, 2 * SkyIslands.BOUND + 1};
        };
    }

    Location corner(GameType t, int slot) {
        int[] o = offset(t);
        return t.origin(plugin, slot).add(o[0], o[1], o[2]);
    }

    private BoundingBox box(GameType t, int slot) {
        Location c = corner(t, slot);
        int[] s = size(t);
        return new BoundingBox(c.getX(), c.getY(), c.getZ(), c.getX() + s[0], c.getY() + s[1], c.getZ() + s[2]);
    }

    /** The game whose template this spot is in, or null. */
    GameType templateAt(Location l) {
        if (l == null || l.getWorld() != plugin.world()) return null;
        for (GameType t : GameType.values()) if (box(t, TEMPLATE).contains(l.toVector())) return t;
        return null;
    }

    /** Where Murder Mystery bots can walk: the saved map's floor, or the built-in plan's. */
    Mansion.Nav nav() {
        return nav;
    }

    private File file(GameType t) {
        return new File(dir, t.id + ".nbt");
    }

    private int version(GameType t) {
        return state.getInt("versions." + t.id, 0);
    }

    private static String arenaKey(GameType t, int slot) {
        return "arenas." + t.id + "." + slot;
    }

    // ------------------------------------------------------------ start-up

    /** Load the saved maps, build the templates the first time, and bring every arena up to its newest saved map. */
    void init(boolean arenasBuiltFromCode) {
        dir.mkdirs();
        for (GameType t : GameType.values()) {
            File f = file(t);
            if (!f.isFile()) continue;
            try {
                use(t, Bukkit.getStructureManager().loadStructure(f));
            } catch (IOException | RuntimeException e) {
                plugin.getLogger().warning("Couldn't load the saved " + t.title + " map (" + f.getName() + "), using the built-in one: " + e);
            }
        }
        if (arenasBuiltFromCode) state.set("arenas", null);
        for (GameType t : GameType.values()) {
            if (state.getBoolean("templates." + t.id)) continue;
            putInTemplate(t, saved.get(t));
            state.set("templates." + t.id, true);
        }
        int pasted = 0;
        for (GameType t : GameType.values()) {
            Structure s = saved.get(t);
            if (s == null) continue;
            for (int slot = 0; slot < t.arenas(plugin); slot++) {
                if (state.getInt(arenaKey(t, slot), -1) == version(t)) continue;
                paste(s, t, slot);
                state.set(arenaKey(t, slot), version(t));
                pasted++;
            }
        }
        saveState();
        if (pasted > 0) plugin.getLogger().info("Copied the saved maps into " + pasted + " arena(s).");
    }

    private void use(GameType t, Structure s) {
        List<BlockState> blocks = blocks(s);
        int[] sz = size(t);
        saved.put(t, s);
        complete.put(t, blocks.size() >= sz[0] * sz[1] * sz[2]);
        if (t == GameType.TNTRUN) indexFloors(blocks);
        else if (t == GameType.MURDER) nav = navOf(blocks);
    }

    private static List<BlockState> blocks(Structure s) {
        return s.getPalettes().isEmpty() ? List.of() : s.getPalettes().get(0).getBlocks();
    }

    // ------------------------------------------------------------ copying maps around

    private void paste(Structure s, GameType t, int slot) {
        clearEntities(t, slot);
        if (!complete.getOrDefault(t, false)) clearBlocks(t, slot);
        s.place(corner(t, slot), true, StructureRotation.NONE, Mirror.NONE, 0, 1.0f, new Random());
    }

    /** Decorations (item frames, armour stands, paintings) are part of the map: take the old ones away first. */
    private void clearEntities(GameType t, int slot) {
        BoundingBox b = box(t, slot);
        World w = plugin.world();
        for (int cx = (int) Math.floor(b.getMinX()) >> 4; cx <= (int) Math.floor(b.getMaxX()) >> 4; cx++) {
            for (int cz = (int) Math.floor(b.getMinZ()) >> 4; cz <= (int) Math.floor(b.getMaxZ()) >> 4; cz++) {
                for (Entity e : w.getChunkAt(cx, cz).getEntities()) {
                    if (!(e instanceof Player) && b.contains(e.getLocation().toVector())) e.remove();
                }
            }
        }
    }

    private void clearBlocks(GameType t, int slot) {
        Location c = corner(t, slot);
        int[] s = size(t);
        World w = plugin.world();
        for (int x = 0; x < s[0]; x++) {
            for (int y = 0; y < s[1]; y++) {
                for (int z = 0; z < s[2]; z++) {
                    Block b = w.getBlockAt(c.getBlockX() + x, c.getBlockY() + y, c.getBlockZ() + z);
                    if (b.getType() != Material.AIR) b.setType(Material.AIR, false);
                }
            }
        }
    }

    /** Put a map in a game's template: a saved one, or the built-in design when s is null. */
    private void putInTemplate(GameType t, Structure s) {
        if (s != null) {
            paste(s, t, TEMPLATE);
        } else {
            clearEntities(t, TEMPLATE);
            clearBlocks(t, TEMPLATE);
            t.buildArena(plugin, TEMPLATE);
        }
        // Whoever is standing in it might be inside a wall now.
        BoundingBox b = box(t, TEMPLATE);
        for (Player p : plugin.world().getPlayers()) if (b.contains(p.getLocation().toVector())) p.teleport(editSpot(t.id));
    }

    /** /mg rebuild: an arena back to its map (the saved one, or the built-in design). Call saveState() after. */
    void rebuildArena(GameType t, int slot) {
        Structure s = saved.get(t);
        if (s != null) {
            paste(s, t, slot);
            state.set(arenaKey(t, slot), version(t));
        } else {
            clearEntities(t, slot);
            clearBlocks(t, slot);
            t.buildArena(plugin, slot);
        }
    }

    /** A match has ended: if staff saved a new map while it ran, the arena gets it now. */
    void released(GameType t, int slot) {
        Structure s = saved.get(t);
        if (s == null || !plugin.isEnabled() || state.getInt(arenaKey(t, slot), -1) == version(t)) return;
        paste(s, t, slot);
        state.set(arenaKey(t, slot), version(t));
        saveState();
    }

    void saveState() {
        try {
            state.save(stateFile);
        } catch (IOException e) {
            plugin.getLogger().warning("Couldn't save maps/state.yml: " + e.getMessage());
        }
    }

    // ------------------------------------------------------------ staff commands

    /** Save a game's template as its map and copy it into the arenas. Returns what to tell the staff member. */
    List<Component> save(GameType t, String by) {
        List<Component> out = new ArrayList<>();
        long started = System.currentTimeMillis();
        Structure s = Bukkit.getStructureManager().createStructure();
        int[] sz = size(t);
        s.fill(corner(t, TEMPLATE), new BlockVector(sz[0], sz[1], sz[2]), true);
        List<BlockState> blocks = blocks(s);
        String problem = check(t, blocks);
        if (problem != null) {
            out.add(Component.text("Not saved: " + problem, NamedTextColor.RED));
            return out;
        }
        File f = file(t);
        try {
            dir.mkdirs();
            if (f.isFile()) backup(t, f);
            Bukkit.getStructureManager().saveStructure(f, s);
        } catch (IOException e) {
            out.add(Component.text("Couldn't write " + f.getName() + ": " + e.getMessage(), NamedTextColor.RED));
            return out;
        }
        use(t, s);
        int v = version(t) + 1;
        state.set("versions." + t.id, v);
        state.set("saved." + t.id + ".by", by);
        state.set("saved." + t.id + ".at", LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")));
        int copied = 0, waiting = 0;
        for (int slot = 0; slot < t.arenas(plugin); slot++) {
            if (plugin.manager().slotBusy(t, slot)) {
                waiting++;
                continue;
            }
            paste(s, t, slot);
            state.set(arenaKey(t, slot), v);
            copied++;
        }
        saveState();
        plugin.getLogger().info(by + " saved the " + t.title + " map (version " + v + ", " + copied + " arenas now, " + waiting + " after their match, "
                + (System.currentTimeMillis() - started) + " ms).");
        out.add(Component.text("Saved the " + t.title + " map and copied it into " + copied + " arena" + (copied == 1 ? "" : "s") + ".", NamedTextColor.GREEN));
        if (waiting > 0) {
            out.add(Component.text(waiting + (waiting == 1 ? " arena is" : " arenas are") + " in use and will get it when the match ends.", NamedTextColor.YELLOW));
        }
        return out;
    }

    /** What would make a map unplayable, or null if it's fine. */
    private String check(GameType t, List<BlockState> blocks) {
        if (t == GameType.TNTRUN) {
            int top = TntRun.LAYERS[0] - offset(t)[1];
            int n = 0;
            for (BlockState b : blocks) if (b.getY() == top && TntRun.isTop(b.getType())) n++;
            if (n < 30) {
                return "the top floor (y " + (t.origin(plugin, TEMPLATE).getBlockY() + TntRun.LAYERS[0]) + ") has only " + n
                        + " floor blocks (sand, red sand, gravel or white concrete powder), and that's where everyone starts.";
            }
            return null;
        }
        if (t == GameType.HIDE) {
            int floor = 0, y = -offset(t)[1];
            for (BlockState b : blocks) if (b.getY() == y && b.getType().isSolid()) floor++;
            return floor < 200 ? "there are only " + floor + " floor blocks at y " + t.origin(plugin, TEMPLATE).getBlockY() + " (the ground everyone walks on)." : null;
        }
        if (t == GameType.SKY) {
            int chests = 0;
            for (BlockState b : blocks) if (b.getType() == Material.CHEST) chests++;
            return chests == 0 ? "there are no chests: put at least one on every island." : null;
        }
        int cells = navOf(blocks).cells();
        if (cells < 60) {
            return "bots would only have " + cells + " blocks of floor to walk on. Keep the floor at y "
                    + t.origin(plugin, TEMPLATE).getBlockY() + " with two blocks of room above it.";
        }
        return null;
    }

    private void backup(GameType t, File f) throws IOException {
        oldDir.mkdirs();
        File to = new File(oldDir, t.id + "-" + LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss")) + ".nbt");
        Files.copy(f.toPath(), to.toPath(), StandardCopyOption.REPLACE_EXISTING);
        File[] old = oldDir.listFiles((d, n) -> n.startsWith(t.id + "-") && n.endsWith(".nbt"));
        if (old == null || old.length <= KEEP_OLD) return;
        Arrays.sort(old, (a, b) -> a.getName().compareTo(b.getName()));
        for (int i = 0; i < old.length - KEEP_OLD; i++) old[i].delete();
    }

    /** Throw away unsaved changes: the template gets the map the arenas use. */
    void discard(GameType t) {
        putInTemplate(t, saved.get(t));
    }

    /** The built-in design in the template (the arenas keep theirs until it's saved). */
    void builtIn(GameType t) {
        putInTemplate(t, null);
    }

    /** The map saved before the current one in the template. Returns its file name, or null if there is none. */
    String previous(GameType t) {
        File[] old = oldDir.listFiles((d, n) -> n.startsWith(t.id + "-") && n.endsWith(".nbt"));
        if (old == null || old.length == 0) return null;
        Arrays.sort(old, (a, b) -> b.getName().compareTo(a.getName()));
        try {
            putInTemplate(t, Bukkit.getStructureManager().loadStructure(old[0]));
            return old[0].getName();
        } catch (IOException | RuntimeException e) {
            plugin.getLogger().warning("Couldn't load " + old[0].getName() + ": " + e);
            return null;
        }
    }

    /** One line per game: built-in or saved, by whom and when. */
    List<Component> status() {
        List<Component> out = new ArrayList<>();
        for (GameType t : GameType.values()) {
            Component line = Component.text(t.title + ": ", t.color);
            if (saved.containsKey(t)) {
                line = line.append(Component.text("saved map v" + version(t) + " by " + state.getString("saved." + t.id + ".by", "?")
                        + " (" + state.getString("saved." + t.id + ".at", "?") + ")", NamedTextColor.WHITE));
            } else {
                line = line.append(Component.text("built-in map", NamedTextColor.WHITE));
            }
            if (t == GameType.MURDER) line = line.append(Component.text(", bots walk on " + nav.cells() + " blocks of floor", NamedTextColor.GRAY));
            out.add(line);
        }
        return out;
    }

    // ------------------------------------------------------------ edit mode

    void edit(Player p, String what) {
        if (plugin.manager().matchOf(p) != null) plugin.manager().leave(p, false, false);
        p.getInventory().clear();
        p.setGameMode(GameMode.CREATIVE);
        p.teleport(editSpot(what));
        editing.put(p.getUniqueId(), what);
        GameType t = GameType.parse(what);
        if (t == null) {
            tell(p, "You're editing the hub itself: what you build is live straight away. Move the NPCs, signs and spawn with "
                    + "/mg map set <spawn|tntrun|murder|hide|sky|back|title|top> where you stand. /mg map done when you're finished.");
            return;
        }
        int oy = t.origin(plugin, TEMPLATE).getBlockY();
        tell(p, "You're in the spare copy of the " + t.title + " map: no games run here, so build freely. "
                + "/mg map save puts it in every arena, /mg map discard throws your changes away, /mg map done takes you back.");
        if (t == GameType.HIDE) {
            tell(p, "The village floor is at y " + oy + ": bots walk where there's a solid block there with two free blocks above. "
                    + "Hiders can copy any whole block (barrels, hay, pumpkins...), so props make good hiding spots. Keep the outer wall closed.");
        } else if (t == GameType.SKY) {
            tell(p, "Islands sit at y " + oy + " round the middle; players start at the 8 spawn spots on the ring (keep an island there). "
                    + "Every chest in the map is filled with loot each match (middle ones better). Anyone below y " + (oy + SkyIslands.DEATH) + " is out.");
        } else if (t == GameType.TNTRUN) {
            StringBuilder ys = new StringBuilder();
            for (int i = 0; i < TntRun.LAYERS.length; i++) ys.append(i == 0 ? "" : ", ").append(oy + TntRun.LAYERS[i]);
            tell(p, "The floors are sand, red sand, gravel or white concrete powder (TNT under it) at y " + ys
                    + ": those blocks vanish when someone steps on them. Keep the floors at those heights; everyone starts on the top one, "
                    + "and anyone below y " + (oy + TntRun.DEATH) + " is out.");
        } else {
            tell(p, "Bots walk on the floor at y " + oy + " and need two blocks of room above it: anything you put at y " + (oy + 1)
                    + " or " + (oy + 2) + " (walls, furniture, closed doors) is something they walk around. Carpet, flowers and open doors are fine. "
                    + "Keep the mansion inside its outer walls.");
        }
    }

    Location editSpot(String what) {
        GameType t = GameType.parse(what);
        if (t == null) return plugin.hub().spawn();
        Location o = t.origin(plugin, TEMPLATE);
        if (t == GameType.TNTRUN) return o.clone().add(0.5, TntRun.LAYERS[0] + 1, 0.5);
        if (t == GameType.HIDE) return o.clone().add(20.5, 1, 24.5);
        if (t == GameType.SKY) return o.clone().add(0.5, 4, 0.5);
        int[] c = nav.spotNear(22, 13);
        return Mansion.center(o, c[0], c[1]);
    }

    void done(Player p) {
        plugin.hub().send(p);
    }

    /** Called when someone is sent to the hub: they're not editing any more. */
    void forget(Player p) {
        editing.remove(p.getUniqueId());
    }

    /** What this player is editing (a game id or "hub"), or null. */
    String editing(Player p) {
        return editing.get(p.getUniqueId());
    }

    void tick() {
        editing.keySet().removeIf(u -> Bukkit.getPlayer(u) == null);
        for (Map.Entry<UUID, String> en : editing.entrySet()) {
            Player p = Bukkit.getPlayer(en.getKey());
            GameType t = GameType.parse(en.getValue());
            p.sendActionBar(Component.text(t == null ? "Editing the hub · /mg map done when finished"
                    : "Editing the " + t.title + " map · /mg map save to use it in the arenas", NamedTextColor.GOLD));
        }
    }

    private static void tell(Player p, String s) {
        p.sendMessage(Component.text("» ", NamedTextColor.GOLD).append(Component.text(s, NamedTextColor.YELLOW)));
    }

    // ------------------------------------------------------------ reading saved maps

    private void indexFloors(List<BlockState> blocks) {
        int[] sz = size(GameType.TNTRUN);
        List<Integer> at = new ArrayList<>();
        List<BlockData> data = new ArrayList<>();
        for (BlockState b : blocks) {
            Material m = b.getType();
            if (!TntRun.isTop(m) && m != Material.TNT) continue;
            if (b.getX() < 0 || b.getY() < 0 || b.getZ() < 0 || b.getX() >= sz[0] || b.getY() >= sz[1] || b.getZ() >= sz[2]) continue;
            at.add(b.getX() + sz[0] * (b.getY() + sz[1] * b.getZ()));
            data.add(b.getBlockData());
        }
        floorAt = at.stream().mapToInt(Integer::intValue).toArray();
        floorData = data.toArray(new BlockData[0]);
    }

    /** TNT Run: put the saved map's floors back. False when there's no saved map (the built-in floors are used). */
    boolean restoreTnt(Location origin) {
        if (!saved.containsKey(GameType.TNTRUN)) return false;
        int[] o = offset(GameType.TNTRUN), sz = size(GameType.TNTRUN);
        World w = origin.getWorld();
        int cx = origin.getBlockX() + o[0], cy = origin.getBlockY() + o[1], cz = origin.getBlockZ() + o[2];
        for (int i = 0; i < floorAt.length; i++) {
            int p = floorAt[i];
            int x = p % sz[0], y = (p / sz[0]) % sz[1], z = p / (sz[0] * sz[1]);
            Block b = w.getBlockAt(cx + x, cy + y, cz + z);
            if (b.getType() != floorData[i].getMaterial()) b.setBlockData(floorData[i], false);
        }
        return true;
    }

    /** Where bots can walk in a saved mansion: solid floor at the floor height and room for a body above it. */
    private static Mansion.Nav navOf(List<BlockState> blocks) {
        int[] o = offset(GameType.MURDER), sz = size(GameType.MURDER);
        BlockData[] d = new BlockData[sz[0] * sz[1] * sz[2]];
        for (BlockState b : blocks) {
            int x = b.getX(), y = b.getY(), z = b.getZ();
            if (x < 0 || y < 0 || z < 0 || x >= sz[0] || y >= sz[1] || z >= sz[2]) continue;
            d[x + sz[0] * (y + sz[1] * z)] = b.getBlockData();
        }
        int fy = -o[1];
        boolean[][] g = new boolean[Mansion.W][Mansion.H];
        for (int x = 0; x < Mansion.W; x++) {
            for (int z = 0; z < Mansion.H; z++) {
                int bx = x - o[0], bz = z - o[2];
                BlockData floor = d[bx + sz[0] * (fy + sz[1] * bz)];
                BlockData feet = d[bx + sz[0] * (fy + 1 + sz[1] * bz)];
                BlockData head = d[bx + sz[0] * (fy + 2 + sz[1] * bz)];
                g[x][z] = solid(floor) && (open(feet) || thin(feet)) && open(head);
            }
        }
        return new Mansion.Nav(g);
    }

    private static boolean solid(BlockData d) {
        return d != null && d.getMaterial().isCollidable();
    }

    private static boolean open(BlockData d) {
        if (d == null || !d.getMaterial().isCollidable()) return true;
        Material m = d.getMaterial();
        return (Tag.DOORS.isTagged(m) || Tag.FENCE_GATES.isTagged(m)) && d instanceof Openable o && o.isOpen();
    }

    /** Things a player just walks over. */
    private static boolean thin(BlockData d) {
        if (d == null) return false;
        Material m = d.getMaterial();
        return Tag.WOOL_CARPETS.isTagged(m) || m == Material.MOSS_CARPET || m == Material.PALE_MOSS_CARPET;
    }
}
