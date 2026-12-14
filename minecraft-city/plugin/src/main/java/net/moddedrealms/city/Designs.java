package net.moddedrealms.city;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.reflect.TypeToken;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import org.bukkit.Bukkit;
import org.bukkit.Chunk;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.structure.StructureRotation;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Interaction;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.inventory.ItemStack;
import org.bukkit.util.BoundingBox;

/**
 * Building designs. Every auto-generated or NPC-built building is a copy of a design from the catalogue. When one
 * looks wrong, an admin fixes the design once (/design edit inside any building of it, then /design save) and every
 * building of that design is rebuilt to the new version: the ones already built and the ones still to come.
 * Blocks an owner changed by hand in their own building are kept. Every version is kept, so a bad fix can be
 * rolled back.
 *
 * A design is stored the way it faces at rotation 0: blocks in a w x h x d box plus furniture (model, position in
 * blocks from the box's corner, yaw). A building is a design placed at a corner, turned 0-3 quarter turns clockwise.
 */
final class Designs {

    static final class Piece {
        String model;
        double x, y, z;
        float yaw;

        Piece(String model, double x, double y, double z, float yaw) {
            this.model = model;
            this.x = x;
            this.y = y;
            this.z = z;
            this.yaw = yaw;
        }
    }

    static final class Version {
        int number, basedOn;
        String author, note;
        long time;
        int w, h, d;
        List<String> palette = new ArrayList<>();
        int[] cells;
        List<Piece> furniture = new ArrayList<>();

        int index(int x, int y, int z) {
            return (y * d + z) * w + x;
        }
    }

    static final class Entry {
        int number, basedOn;
        String author, note;
        long time;
    }

    static final class Design {
        String id, name;
        String type; // a building type from types.yml (restaurant, shop, home...), or null
        int current;
        boolean landmark;
        List<Entry> history = new ArrayList<>();
    }

    static final class Building {
        int id;
        String design, world;
        int version, x, y, z, rot;
        String owner; // a player's UUID, or null for an NPC-owned building
        boolean landmark;
        Set<Integer> edits = new HashSet<>(); // cells the owner changed by hand (design cell index)
        transient int w, h, d; // design size

        int sizeX() {
            return rot % 2 == 0 ? w : d;
        }

        int sizeZ() {
            return rot % 2 == 0 ? d : w;
        }

        BoundingBox box() {
            return new BoundingBox(x, y, z, x + sizeX(), y + h, z + sizeZ());
        }

        boolean contains(int bx, int by, int bz) {
            return bx >= x && by >= y && bz >= z && bx < x + sizeX() && by < y + h && bz < z + sizeZ();
        }

        /** Design cell (lx, ly, lz) to world block. */
        int[] toWorld(int lx, int ly, int lz) {
            int wx, wz;
            switch (rot) {
                case 1 -> { wx = d - 1 - lz; wz = lx; }
                case 2 -> { wx = w - 1 - lx; wz = d - 1 - lz; }
                case 3 -> { wx = lz; wz = w - 1 - lx; }
                default -> { wx = lx; wz = lz; }
            }
            return new int[]{x + wx, y + ly, z + wz};
        }

        /** World block to design cell. */
        int[] toLocal(int bx, int by, int bz) {
            int wx = bx - x, wz = bz - z, lx, lz;
            switch (rot) {
                case 1 -> { lx = wz; lz = d - 1 - wx; }
                case 2 -> { lx = w - 1 - wx; lz = d - 1 - wz; }
                case 3 -> { lx = w - 1 - wz; lz = wx; }
                default -> { lx = wx; lz = wz; }
            }
            return new int[]{lx, by - y, lz};
        }

        /** A furniture position in the design (blocks from its corner) to the world. */
        double[] toWorld(double px, double py, double pz) {
            double wx, wz;
            switch (rot) {
                case 1 -> { wx = d - pz; wz = px; }
                case 2 -> { wx = w - px; wz = d - pz; }
                case 3 -> { wx = pz; wz = w - px; }
                default -> { wx = px; wz = pz; }
            }
            return new double[]{x + wx, y + py, z + wz};
        }

        double[] toLocal(double bx, double by, double bz) {
            double wx = bx - x, wz = bz - z, px, pz;
            switch (rot) {
                case 1 -> { px = wz; pz = d - wx; }
                case 2 -> { px = w - wx; pz = d - wz; }
                case 3 -> { px = w - wz; pz = wx; }
                default -> { px = wx; pz = wz; }
            }
            return new double[]{px, by - y, pz};
        }

        int cell(int lx, int ly, int lz) {
            return (ly * d + lz) * w + lx;
        }
    }

    private record Change(Block block, BlockData data) {}

    private static final class Job {
        final Deque<Change> changes = new ArrayDeque<>();
        final Runnable done;

        Job(Runnable done) {
            this.done = done;
        }
    }

    private final CityPlugin plugin;
    private final Gson gson = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();
    private final Gson compact = new GsonBuilder().disableHtmlEscaping().create();
    private final File dir, buildingsFile;
    final Map<String, Design> designs = new LinkedHashMap<>();
    private final Map<String, Version> versions = new HashMap<>(); // "id#n"
    final Map<Integer, Building> buildings = new LinkedHashMap<>();
    // buildings.json was read and had buildings in it; and buildings in it whose design is missing (not loaded, so
    // nobody can tell whether furniture marked with their number is theirs)
    boolean buildingsRead;
    final Set<Integer> unknown = new HashSet<>();
    private final Map<String, Map<Long, List<Building>>> byChunk = new HashMap<>();
    private final Deque<Job> jobs = new ArrayDeque<>();
    private int nextId = 1;
    private boolean dirty;

    Designs(CityPlugin plugin) {
        this.plugin = plugin;
        dir = new File(plugin.getDataFolder(), "designs");
        buildingsFile = new File(plugin.getDataFolder(), "buildings.json");
        load();
    }

    // ---------------------------------------------------------------------------------------------- storage

    private void load() {
        dir.mkdirs();
        installStarters();
        File[] subs = dir.listFiles(File::isDirectory);
        if (subs != null) for (File f : subs) {
            File meta = new File(f, "design.json");
            if (!meta.exists()) continue;
            try {
                Design d = gson.fromJson(Files.readString(meta.toPath()), Design.class);
                designs.put(d.id, d);
            } catch (Exception e) {
                plugin.getLogger().warning("Can't read design " + f.getName() + ": " + e.getMessage());
            }
        }
        if (buildingsFile.exists()) try {
            List<Building> list = gson.fromJson(Files.readString(buildingsFile.toPath()), new TypeToken<List<Building>>() {}.getType());
            for (Building b : list) {
                Version v = version(b.design, b.version);
                if (v == null) {
                    plugin.getLogger().warning("Building " + b.id + " uses a design that is missing: " + b.design);
                    unknown.add(b.id);
                    continue;
                }
                if (b.edits == null) b.edits = new HashSet<>();
                b.w = v.w;
                b.h = v.h;
                b.d = v.d;
                buildings.put(b.id, b);
                index(b);
                nextId = Math.max(nextId, b.id + 1);
            }
            buildingsRead = !buildings.isEmpty();
        } catch (Exception e) {
            plugin.getLogger().warning("Can't read buildings.json: " + e.getMessage());
        }
        plugin.getLogger().info(designs.size() + " designs, " + buildings.size() + " buildings");
    }

    /** The starter designs in the jar (a café, a restaurant, a shop, a home) go into the designs folder once each,
     *  so staff can place and adjust them. One that was installed before is not put back if staff deleted it. */
    private void installStarters() {
        File done = new File(dir, ".starters");
        Set<String> had = new HashSet<>();
        try {
            if (done.exists()) had.addAll(Files.readAllLines(done.toPath()));
            var in = plugin.getResource("starter/index.txt");
            if (in == null) return;
            List<String> ids = new String(in.readAllBytes(), StandardCharsets.UTF_8).lines().filter(l -> !l.isBlank()).toList();
            for (String id : ids) {
                if (had.contains(id) || new File(dir, id).exists()) continue;
                for (String f : new String[]{"design.json", "v1.json"}) {
                    var r = plugin.getResource("starter/" + id + "/" + f);
                    if (r == null) continue;
                    File to = new File(new File(dir, id), f);
                    to.getParentFile().mkdirs();
                    Files.write(to.toPath(), r.readAllBytes());
                }
                had.add(id);
                plugin.getLogger().info("Installed starter design " + id);
            }
            Files.write(done.toPath(), had);
        } catch (IOException e) {
            plugin.getLogger().warning("Can't install the starter designs: " + e.getMessage());
        }
    }

    Version version(String id, int n) {
        String key = id + "#" + n;
        Version v = versions.get(key);
        if (v != null) return v;
        File f = new File(new File(dir, id), "v" + n + ".json");
        if (!f.exists()) return null;
        try {
            v = compact.fromJson(Files.readString(f.toPath()), Version.class);
            versions.put(key, v);
            return v;
        } catch (IOException e) {
            plugin.getLogger().warning("Can't read " + f + ": " + e.getMessage());
            return null;
        }
    }

    Version current(Design d) {
        return version(d.id, d.current);
    }

    void write(Design d) {
        try {
            File f = new File(dir, d.id);
            f.mkdirs();
            Files.writeString(new File(f, "design.json").toPath(), gson.toJson(d), StandardCharsets.UTF_8);
        } catch (IOException e) {
            plugin.getLogger().warning("Can't save design " + d.id + ": " + e.getMessage());
        }
    }

    private void write(String id, Version v) {
        try {
            File f = new File(dir, id);
            f.mkdirs();
            Files.writeString(new File(f, "v" + v.number + ".json").toPath(), compact.toJson(v), StandardCharsets.UTF_8);
            versions.put(id + "#" + v.number, v);
            if (plugin.survey != null) plugin.survey.forget(id);
        } catch (IOException e) {
            plugin.getLogger().warning("Can't save design " + id + " v" + v.number + ": " + e.getMessage());
        }
    }

    void markDirty() {
        dirty = true;
    }

    void saveBuildings() {
        if (!dirty) return;
        try {
            plugin.getDataFolder().mkdirs();
            File tmp = new File(plugin.getDataFolder(), "buildings.json.tmp");
            Files.writeString(tmp.toPath(), gson.toJson(new ArrayList<>(buildings.values())), StandardCharsets.UTF_8);
            Files.move(tmp.toPath(), buildingsFile.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            dirty = false;
        } catch (IOException e) {
            plugin.getLogger().warning("Can't save buildings.json: " + e.getMessage());
        }
    }

    // ---------------------------------------------------------------------------------------------- lookup

    private void index(Building b) {
        var m = byChunk.computeIfAbsent(b.world, k -> new HashMap<>());
        for (int cx = b.x >> 4; cx <= (b.x + b.sizeX() - 1) >> 4; cx++)
            for (int cz = b.z >> 4; cz <= (b.z + b.sizeZ() - 1) >> 4; cz++)
                m.computeIfAbsent(Chunk.getChunkKey(cx, cz), k -> new ArrayList<>()).add(b);
    }

    private void unindex(Building b) {
        var m = byChunk.get(b.world);
        if (m != null) for (List<Building> l : m.values()) l.remove(b);
    }

    Building at(Location l) {
        return at(l.getWorld(), l.getBlockX(), l.getBlockY(), l.getBlockZ());
    }

    Building at(World w, int x, int y, int z) {
        var m = byChunk.get(w.getName());
        if (m == null) return null;
        List<Building> l = m.get(Chunk.getChunkKey(x >> 4, z >> 4));
        if (l != null) for (Building b : l) if (b.contains(x, y, z)) return b;
        return null;
    }

    List<Building> ofDesign(String id) {
        List<Building> out = new ArrayList<>();
        for (Building b : buildings.values()) if (b.design.equals(id)) out.add(b);
        return out;
    }

    World world(Building b) {
        return Bukkit.getWorld(b.world);
    }

    boolean loaded(Building b) {
        World w = world(b);
        if (w == null) return false;
        for (int cx = b.x >> 4; cx <= (b.x + b.sizeX() - 1) >> 4; cx++)
            for (int cz = b.z >> 4; cz <= (b.z + b.sizeZ() - 1) >> 4; cz++)
                if (!w.isChunkLoaded(cx, cz)) return false;
        return true;
    }

    // ---------------------------------------------------------------------------------------------- reading the world

    /** Reads a box of the world as a design version (blocks turned back to rotation 0, furniture included). */
    Version capture(Building b, String author, String note) {
        World w = world(b);
        Version v = new Version();
        v.w = b.w;
        v.h = b.h;
        v.d = b.d;
        v.cells = new int[b.w * b.h * b.d];
        Map<String, Integer> pal = new HashMap<>();
        StructureRotation back = StructureRotation.values()[(4 - b.rot) % 4];
        for (int ly = 0; ly < b.h; ly++)
            for (int lz = 0; lz < b.d; lz++)
                for (int lx = 0; lx < b.w; lx++) {
                    int[] p = b.toWorld(lx, ly, lz);
                    BlockData data = w.getBlockAt(p[0], p[1], p[2]).getBlockData().clone();
                    if (b.rot != 0) data.rotate(back);
                    String s = data.getAsString();
                    Integer i = pal.get(s);
                    if (i == null) {
                        i = v.palette.size();
                        v.palette.add(s);
                        pal.put(s, i);
                    }
                    v.cells[v.index(lx, ly, lz)] = i;
                }
        for (Entity e : plugin.furniture.ofBuilding(w, b.box(), b.id)) {
            if (!(e instanceof ItemDisplay d) || !Furniture.KIND_FURNITURE.equals(plugin.furniture.kind(e))) continue;
            Location bc = plugin.furniture.bottomCentre(d);
            double[] p = b.toLocal(bc.getX(), bc.getY(), bc.getZ());
            v.furniture.add(new Piece(plugin.furniture.model(d), round(p[0]), round(p[1]), round(p[2]),
                    (float) (((bc.getYaw() - 90 * b.rot) % 360 + 360) % 360)));
        }
        v.author = author;
        v.note = note;
        v.time = System.currentTimeMillis();
        return v;
    }

    private static double round(double v) {
        return Math.round(v * 1000) / 1000.0;
    }

    // ---------------------------------------------------------------------------------------------- building

    /** Rebuilds a building to a design version: every block that differs (except the owner's hand edits), then the
     *  furniture. Done a few thousand blocks per tick; then runs done. */
    void build(Building b, Version v, boolean keepEdits, Runnable done) {
        World w = world(b);
        Job job = new Job(() -> {
            respawnFurniture(b, v);
            if (done != null) done.run();
        });
        StructureRotation turn = StructureRotation.values()[b.rot];
        List<BlockData> pal = new ArrayList<>();
        for (String s : v.palette) {
            BlockData data;
            try {
                data = Bukkit.createBlockData(s);
            } catch (IllegalArgumentException e) {
                data = Material.AIR.createBlockData();
            }
            if (b.rot != 0) data.rotate(turn);
            pal.add(data);
        }
        List<Change> late = new ArrayList<>(); // doors, beds and the like after what they stand on
        for (int ly = 0; ly < v.h; ly++)
            for (int lz = 0; lz < v.d; lz++)
                for (int lx = 0; lx < v.w; lx++) {
                    int c = v.index(lx, ly, lz);
                    if (keepEdits && b.edits.contains(c)) continue;
                    int[] p = b.toWorld(lx, ly, lz);
                    Block block = w.getBlockAt(p[0], p[1], p[2]);
                    BlockData want = pal.get(v.cells[c]);
                    if (same(block.getBlockData(), want)) continue;
                    (want.getMaterial().isSolid() ? job.changes : late).add(new Change(block, want));
                }
        job.changes.addAll(late);
        jobs.add(job);
    }

    private void respawnFurniture(Building b, Version v) {
        respawnFurniture(b, v.furniture);
    }

    void respawnFurniture(Building b, List<Piece> furniture) {
        World w = world(b);
        for (Entity e : plugin.furniture.ofBuilding(w, b.box(), b.id)) {
            String k = plugin.furniture.kind(e);
            if (Furniture.KIND_FURNITURE.equals(k) || Furniture.KIND_SEAT.equals(k) || Furniture.KIND_EDIT_HIT.equals(k)) e.remove();
        }
        for (Piece p : furniture) {
            double[] at = b.toWorld(p.x, p.y, p.z);
            plugin.furniture.spawn(new Location(w, at[0], at[1], at[2]), p.model, p.yaw + 90 * b.rot, b.id);
        }
    }

    /** Every tick: works through queued rebuilds. */
    void tick() {
        int budget = plugin.getConfig().getInt("designs.blocks-per-tick", 4000);
        while (budget > 0 && !jobs.isEmpty()) {
            Job j = jobs.peek();
            while (budget-- > 0 && !j.changes.isEmpty()) {
                Change c = j.changes.poll();
                c.block().setBlockData(c.data(), false);
            }
            if (j.changes.isEmpty()) {
                jobs.poll();
                j.done.run();
            }
        }
    }

    boolean busy() {
        return !jobs.isEmpty();
    }

    /** Brings one building up to its design's current version (now if it is loaded, else when it next loads). */
    void update(Building b) {
        Design d = designs.get(b.design);
        if (d == null || plugin.editor.editing(b) != null) return;
        Version v = current(d);
        if (v == null) return;
        if (v.w != b.w || v.h != b.h || v.d != b.d) return; // a design keeps the box it was made with
        b.version = d.current;
        markDirty();
        if (loaded(b)) build(b, v, true, null);
        else pendingLoad.add(b.id);
    }

    private final Set<Integer> pendingLoad = new HashSet<>();

    /** A chunk loaded: buildings waiting for it are rebuilt once all their chunks are in. */
    void chunkLoaded(Chunk c) {
        if (pendingLoad.isEmpty()) return;
        var m = byChunk.get(c.getWorld().getName());
        if (m == null) return;
        List<Building> l = m.get(c.getChunkKey());
        if (l == null) return;
        for (Building b : new ArrayList<>(l)) {
            if (pendingLoad.contains(b.id) && loaded(b)) {
                pendingLoad.remove(b.id);
                Version v = version(b.design, b.version);
                if (v != null) Bukkit.getScheduler().runTask(plugin, () -> build(b, v, true, null));
            }
        }
    }

    /** After a restart, buildings that are behind their design are queued for when they load. */
    void queueOutdated() {
        for (Building b : buildings.values()) {
            Design d = designs.get(b.design);
            if (d != null && b.version != d.current) update(b);
        }
    }

    // ---------------------------------------------------------------------------------------------- admin actions

    /** Blocks that change by themselves (grass under a floor turns to dirt, leaves, crops, farmland, snowy grass)
     *  count as unchanged, so rebuilds leave them alone and checks don't call them wrong. */
    static boolean same(BlockData have, BlockData want) {
        if (have.equals(want)) return true;
        Material a = have.getMaterial(), b = want.getMaterial();
        if ((a == Material.GRASS_BLOCK || a == Material.DIRT) && (b == Material.GRASS_BLOCK || b == Material.DIRT)) return true;
        if (a != b) return false;
        return org.bukkit.Tag.LEAVES.isTagged(a) || a == Material.FARMLAND || have instanceof org.bukkit.block.data.Ageable
                || have instanceof org.bukkit.block.data.Snowable;
    }

    static boolean validId(String id) {
        return id.matches("[a-z0-9_]{1,32}");
    }

    /** A new design from a box of the world; the box becomes the design's first building. Realm City item displays
     *  inside it (from the test-set commands) become its furniture. */
    Building create(String id, String name, World w, int x0, int y0, int z0, int x1, int y1, int z1, String author, String owner) {
        Building b = new Building();
        b.id = nextId++;
        b.design = id;
        b.world = w.getName();
        b.x = Math.min(x0, x1);
        b.y = Math.min(y0, y1);
        b.z = Math.min(z0, z1);
        b.w = Math.abs(x1 - x0) + 1;
        b.h = Math.abs(y1 - y0) + 1;
        b.d = Math.abs(z1 - z0) + 1;
        b.owner = owner;
        adoptDisplays(b);
        Version v = capture(b, author, "First version");
        v.number = 1;
        write(id, v);
        Design d = new Design();
        d.id = id;
        d.name = name;
        d.current = 1;
        d.history.add(entry(v));
        designs.put(id, d);
        write(d);
        b.version = 1;
        buildings.put(b.id, b);
        index(b);
        markDirty();
        respawnFurniture(b, v);
        return b;
    }

    /** Item displays showing realmcity:* models inside a new building become its furniture (and old seat boxes go). */
    private void adoptDisplays(Building b) {
        World w = world(b);
        for (Entity e : w.getNearbyEntities(b.box())) {
            if (e instanceof ItemDisplay d && plugin.furniture.kind(e) == null) {
                ItemStack it = d.getItemStack();
                var key = it.hasItemMeta() && it.getItemMeta().hasItemModel() ? it.getItemMeta().getItemModel() : null;
                if (key == null || !key.getNamespace().equals("realmcity") || !plugin.catalog.models.containsKey(key.getKey())) continue;
                Catalog.Model m = plugin.catalog.models.get(key.getKey());
                Location l = d.getLocation();
                plugin.furniture.spawn(new Location(w, l.getX(), l.getY() + m.base, l.getZ()), key.getKey(), l.getYaw() - 180, b.id);
                d.remove();
            } else if (e instanceof Interaction && plugin.furniture.kind(e) == null && e.getScoreboardTags().contains("rc_seat")) {
                e.remove();
            }
        }
    }

    /** Places a new building of a design (what the NPC builders will call). */
    Building place(Design d, World w, int x, int y, int z, int rot, String owner) {
        Version v = current(d);
        Building b = new Building();
        b.id = nextId++;
        b.design = d.id;
        b.world = w.getName();
        b.x = x;
        b.y = y;
        b.z = z;
        b.rot = ((rot % 4) + 4) % 4;
        b.w = v.w;
        b.h = v.h;
        b.d = v.d;
        b.version = d.current;
        b.owner = owner;
        b.landmark = d.landmark;
        buildings.put(b.id, b);
        index(b);
        markDirty();
        build(b, v, false, null);
        return b;
    }

    /** Saves what is in the building now as the design's next version, and rebuilds every other building of it. */
    Version saveVersion(Building edited, String author, String note) {
        Design d = designs.get(edited.design);
        Version v = capture(edited, author, note);
        v.number = d.current + 1;
        while (new File(new File(dir, d.id), "v" + v.number + ".json").exists()) v.number++;
        v.basedOn = d.current;
        write(d.id, v);
        d.current = v.number;
        d.history.add(entry(v));
        write(d);
        edited.version = v.number;
        markDirty();
        for (Building b : ofDesign(d.id)) if (b != edited) update(b);
        return v;
    }

    /** Makes an old version the newest one again (history keeps both) and rebuilds every building of the design. */
    Version rollback(Design d, int to, String author) {
        Version old = version(d.id, to);
        if (old == null) return null;
        Version v = compact.fromJson(compact.toJson(old), Version.class);
        v.number = d.current + 1;
        while (new File(new File(dir, d.id), "v" + v.number + ".json").exists()) v.number++;
        v.basedOn = to;
        v.author = author;
        v.note = "Rolled back to version " + to;
        v.time = System.currentTimeMillis();
        write(d.id, v);
        d.current = v.number;
        d.history.add(entry(v));
        write(d);
        for (Building b : ofDesign(d.id)) update(b);
        return v;
    }

    private static Entry entry(Version v) {
        Entry e = new Entry();
        e.number = v.number;
        e.basedOn = v.basedOn;
        e.author = v.author;
        e.note = v.note;
        e.time = v.time;
        return e;
    }

    void remove(Building b, boolean demolish) {
        World w = world(b);
        if (w != null) {
            for (Entity e : plugin.furniture.ofBuilding(w, b.box(), b.id)) e.remove();
            if (demolish) {
                Job job = new Job(() -> {});
                for (int x = b.x; x < b.x + b.sizeX(); x++)
                    for (int y = b.y + b.h - 1; y >= b.y; y--)
                        for (int z = b.z; z < b.z + b.sizeZ(); z++) {
                            Block bl = w.getBlockAt(x, y, z);
                            if (!bl.getType().isAir()) job.changes.add(new Change(bl, Material.AIR.createBlockData()));
                        }
                jobs.add(job);
            }
        }
        buildings.remove(b.id);
        unindex(b);
        pendingLoad.remove(b.id);
        markDirty();
    }

    /** A block the owner changed by hand in their own building is theirs from now on (design updates skip it). */
    void handEdit(Building b, int x, int y, int z) {
        int[] l = b.toLocal(x, y, z);
        if (b.edits.add(b.cell(l[0], l[1], l[2]))) markDirty();
    }

    /** Snapshot of a building's blocks (world order) for undoing an edit. */
    BlockData[] snapshot(Building b) {
        World w = world(b);
        BlockData[] s = new BlockData[b.sizeX() * b.h * b.sizeZ()];
        int i = 0;
        for (int x = b.x; x < b.x + b.sizeX(); x++)
            for (int y = b.y; y < b.y + b.h; y++)
                for (int z = b.z; z < b.z + b.sizeZ(); z++) s[i++] = w.getBlockAt(x, y, z).getBlockData();
        return s;
    }

    void restore(Building b, BlockData[] s) {
        World w = world(b);
        int i = 0;
        for (int x = b.x; x < b.x + b.sizeX(); x++)
            for (int y = b.y; y < b.y + b.h; y++)
                for (int z = b.z; z < b.z + b.sizeZ(); z++) {
                    Block bl = w.getBlockAt(x, y, z);
                    if (!bl.getBlockData().equals(s[i])) bl.setBlockData(s[i], false);
                    i++;
                }
    }

    /** Puts the owner's hand-edited blocks back after an admin edit (data in world order, as snapshot()). */
    void restoreEdits(Building b, BlockData[] s) {
        World w = world(b);
        for (int cell : b.edits) {
            int lx = cell % b.w, lz = (cell / b.w) % b.d, ly = cell / (b.w * b.d);
            int[] p = b.toWorld(lx, ly, lz);
            int i = ((p[0] - b.x) * b.h + (p[1] - b.y)) * b.sizeZ() + (p[2] - b.z);
            w.getBlockAt(p[0], p[1], p[2]).setBlockData(s[i], false);
        }
    }

    final List<String> examples = new ArrayList<>();

    /** How many blocks of a building differ from its design version (the owner's hand edits don't count), and how
     *  many pieces of furniture it has against the design's count. */
    int[] differences(Building b) {
        Version v = version(b.design, b.version);
        World w = world(b);
        StructureRotation turn = StructureRotation.values()[b.rot];
        List<BlockData> pal = new ArrayList<>();
        for (String s : v.palette) {
            BlockData data = Bukkit.createBlockData(s);
            if (b.rot != 0) data.rotate(turn);
            pal.add(data);
        }
        int diff = 0;
        examples.clear();
        for (int ly = 0; ly < v.h; ly++)
            for (int lz = 0; lz < v.d; lz++)
                for (int lx = 0; lx < v.w; lx++) {
                    int c = v.index(lx, ly, lz);
                    if (b.edits.contains(c)) continue;
                    int[] p = b.toWorld(lx, ly, lz);
                    BlockData have = w.getBlockAt(p[0], p[1], p[2]).getBlockData();
                    if (!same(have, pal.get(v.cells[c]))) {
                        diff++;
                        if (examples.size() < 4) examples.add(p[0] + " " + p[1] + " " + p[2] + ": " + have.getAsString() + " (design: " + pal.get(v.cells[c]).getAsString() + ")");
                    }
                }
        int furniture = 0;
        for (Entity e : plugin.furniture.ofBuilding(w, b.box(), b.id))
            if (Furniture.KIND_FURNITURE.equals(plugin.furniture.kind(e))) furniture++;
        return new int[]{diff, furniture, v.furniture.size()};
    }

    void forEachLoaded(Consumer<Building> c) {
        for (Building b : buildings.values()) if (loaded(b)) c.accept(b);
    }

    static String ago(long t) {
        long m = (System.currentTimeMillis() - t) / 60000;
        if (m < 1) return "just now";
        if (m < 60) return m + " min ago";
        if (m < 48 * 60) return (m / 60) + " h ago";
        return (m / 1440) + " days ago";
    }

    static UUID uuid(String s) {
        try {
            return s == null ? null : UUID.fromString(s);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }
}
