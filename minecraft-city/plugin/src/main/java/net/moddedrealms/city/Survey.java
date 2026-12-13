package net.moddedrealms.city;

import java.io.File;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.Tag;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.Openable;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;

/**
 * Maps out what is in a design: its rooms (spaces closed in by walls, windows, doors and a roof), what each room has
 * (seats, tables, a cooker, a bed... from types.yml), the doors that lead outside, and the side its front door is on.
 * Then checks it against its building type: a restaurant needs tables, seats, a kitchen and a toilet, and so on.
 * NPC builders and the city generator only use designs that pass.
 */
final class Survey {

    /** Something useful in a building, where it is (design blocks, rotation 0). */
    static final class Spot {
        final String feature, what;
        final double x, y, z;
        final int room; // index into rooms, or -1 when outside

        Spot(String feature, String what, double x, double y, double z, int room) {
            this.feature = feature;
            this.what = what;
            this.x = x;
            this.y = y;
            this.z = z;
            this.room = room;
        }
    }

    static final class Room {
        String name;
        int floor; // floor area in blocks
        int minY;
        final Map<String, Integer> has = new TreeMap<>();
    }

    static final class Result {
        final List<Room> rooms = new ArrayList<>();
        final Map<String, Integer> features = new TreeMap<>();
        final List<Spot> spots = new ArrayList<>();
        int entrances;
        int front = -1; // side the entrances are on: 0 north (-z), 1 east (+x), 2 south (+z), 3 west (-x)
        int floorArea;

        int count(String feature) {
            return features.getOrDefault(feature, 0);
        }

        boolean hasRoom(String name) {
            for (Room r : rooms) if (r.name.equals(name)) return true;
            return false;
        }
    }

    static final class Type {
        final String id, name;
        final Map<String, Integer> needs = new LinkedHashMap<>();
        final List<String> rooms = new ArrayList<>();

        Type(String id, String name) {
            this.id = id;
            this.name = name;
        }
    }

    private record RoomRule(String name, List<String> any, List<String> all) {}

    private final CityPlugin plugin;
    private final Map<String, List<String>> features = new LinkedHashMap<>();
    private final List<RoomRule> roomRules = new ArrayList<>();
    final Map<String, Type> types = new LinkedHashMap<>();
    private final Map<String, Result> cache = new HashMap<>();
    private final Map<String, String> matchCache = new HashMap<>();

    Survey(CityPlugin plugin) {
        this.plugin = plugin;
        load();
    }

    void load() {
        File f = new File(plugin.getDataFolder(), "types.yml");
        if (!f.exists()) plugin.saveResource("types.yml", false);
        YamlConfiguration y = YamlConfiguration.loadConfiguration(f);
        features.clear();
        roomRules.clear();
        types.clear();
        cache.clear();
        matchCache.clear();
        ConfigurationSection fs = y.getConfigurationSection("features");
        if (fs != null) for (String k : fs.getKeys(false)) features.put(k, fs.getStringList(k));
        for (Map<?, ?> m : y.getMapList("rooms"))
            roomRules.add(new RoomRule(String.valueOf(m.get("name")), strings(m.get("any")), strings(m.get("all"))));
        ConfigurationSection ts = y.getConfigurationSection("types");
        if (ts != null) for (String k : ts.getKeys(false)) {
            ConfigurationSection t = ts.getConfigurationSection(k);
            if (t == null) continue;
            Type type = new Type(k, t.getString("name", k));
            ConfigurationSection n = t.getConfigurationSection("needs");
            if (n != null) for (String f2 : n.getKeys(false)) type.needs.put(f2, n.getInt(f2));
            type.rooms.addAll(t.getStringList("rooms"));
            types.put(k, type);
        }
    }

    private static List<String> strings(Object o) {
        List<String> l = new ArrayList<>();
        if (o instanceof List<?> list) for (Object x : list) l.add(String.valueOf(x));
        return l;
    }

    // ---------------------------------------------------------------------------------------------- what is what

    /** The features a furniture model ("sofa") or block ("block:red_bed") counts as. */
    private List<String> featuresOf(String what) {
        List<String> out = new ArrayList<>();
        for (var e : features.entrySet())
            for (String pat : e.getValue())
                if (matches(pat, what)) {
                    out.add(e.getKey());
                    break;
                }
        return out;
    }

    private boolean matches(String pattern, String what) {
        if (!pattern.contains("*")) return pattern.equals(what);
        String key = pattern + "|" + what;
        String hit = matchCache.get(key);
        if (hit == null) {
            hit = what.matches(("\\Q" + pattern + "\\E").replace("*", "\\E.*\\Q")) ? "y" : "n";
            matchCache.put(key, hit);
        }
        return hit.equals("y");
    }

    /** Air and things you walk through. Doors are walls here: they split rooms. */
    private static boolean open(Material m) {
        if (m.isAir()) return true;
        if (Tag.DOORS.isTagged(m) || Tag.FENCE_GATES.isTagged(m)) return false;
        if (Tag.WOOL_CARPETS.isTagged(m) || m == Material.MOSS_CARPET || m == Material.PALE_MOSS_CARPET) return true;
        return !m.isCollidable();
    }

    // ---------------------------------------------------------------------------------------------- the survey

    Result of(String design, Designs.Version v) {
        String key = design + "#" + v.number;
        Result r = cache.get(key);
        if (r == null) {
            r = survey(v);
            cache.put(key, r);
        }
        return r;
    }

    void forget(String design) {
        cache.keySet().removeIf(k -> k.startsWith(design + "#"));
    }

    Result survey(Designs.Version v) {
        int w = v.w, h = v.h, d = v.d, n = w * h * d;
        List<BlockData> pal = new ArrayList<>();
        List<String> names = new ArrayList<>();
        for (String s : v.palette) {
            BlockData data;
            try {
                data = Bukkit.createBlockData(s);
            } catch (IllegalArgumentException e) {
                data = Material.AIR.createBlockData();
            }
            pal.add(data);
            names.add("block:" + data.getMaterial().getKey().getKey());
        }
        boolean[] isOpen = new boolean[n];
        for (int i = 0; i < n; i++) isOpen[i] = open(pal.get(v.cells[i]).getMaterial());

        // outside: open cells reachable from the sides and top of the box
        int[] comp = new int[n];
        java.util.Arrays.fill(comp, -2); // -2 not open, -1 outside, >= 0 room
        for (int i = 0; i < n; i++) if (isOpen[i]) comp[i] = -3; // open, not yet visited
        ArrayDeque<Integer> q = new ArrayDeque<>();
        for (int y = 0; y < h; y++)
            for (int z = 0; z < d; z++)
                for (int x = 0; x < w; x++) {
                    if (x != 0 && z != 0 && x != w - 1 && z != d - 1 && y != h - 1) continue;
                    int i = v.index(x, y, z);
                    if (comp[i] == -3) {
                        comp[i] = -1;
                        q.add(i);
                    }
                }
        flood(v, comp, q, -1);

        // rooms: the remaining open spaces
        Result r = new Result();
        List<int[]> roomCells = new ArrayList<>(); // per room: cell count, floor cells, min y
        for (int i = 0; i < n; i++) {
            if (comp[i] != -3) continue;
            int id = roomCells.size();
            comp[i] = id;
            q.add(i);
            int[] stats = flood(v, comp, q, id);
            roomCells.add(stats);
        }
        // tiny gaps in walls aren't rooms
        int[] roomIndex = new int[roomCells.size()];
        for (int k = 0; k < roomCells.size(); k++) {
            int[] s = roomCells.get(k);
            if (s[0] < 6 || s[1] < 2) {
                roomIndex[k] = -1;
                continue;
            }
            roomIndex[k] = r.rooms.size();
            Room room = new Room();
            room.floor = s[1];
            room.minY = s[2];
            r.rooms.add(room);
            r.floorArea += s[1];
        }

        // furniture
        for (Designs.Piece p : v.furniture) {
            int room = roomAt(v, comp, roomIndex, (int) Math.floor(p.x), (int) Math.floor(p.y + 0.05), (int) Math.floor(p.z));
            for (String f : featuresOf(p.model)) add(r, f, p.model, p.x, p.y, p.z, room);
        }
        // blocks: doors and beds once, the rest each
        int[] sideDoors = new int[4];
        for (int y = 0; y < h; y++)
            for (int z = 0; z < d; z++)
                for (int x = 0; x < w; x++) {
                    int i = v.index(x, y, z);
                    if (isOpen[i]) continue;
                    BlockData data = pal.get(v.cells[i]);
                    String s = v.palette.get(v.cells[i]);
                    if (s.contains("half=upper") || s.contains("part=foot")) continue;
                    List<String> fs = featuresOf(names.get(v.cells[i]));
                    if (fs.isEmpty() && !(data instanceof Openable)) continue;
                    int room = -1;
                    for (int[] o : NEAR) {
                        room = roomAt(v, comp, roomIndex, x + o[0], y + o[1], z + o[2]);
                        if (room >= 0) break;
                    }
                    for (String f : fs) add(r, f, names.get(v.cells[i]), x + 0.5, y, z + 0.5, room);
                    if (Tag.DOORS.isTagged(data.getMaterial())) {
                        // a door with outside on one side and a room on the other is an entrance
                        boolean out = false, in = false;
                        for (int[] o : FLAT) {
                            int c = cell(v, comp, x + o[0], y, z + o[2]);
                            if (c == -1 || c == -4) out = true;
                            else if (c >= 0 && roomIndex[c] >= 0) in = true;
                        }
                        if (out && in) {
                            r.entrances++;
                            int dn = z, de = w - 1 - x, ds = d - 1 - z, dw = x;
                            int best = Math.min(Math.min(dn, de), Math.min(ds, dw));
                            sideDoors[best == dn ? 0 : best == ds ? 2 : best == de ? 1 : 3]++;
                        }
                    }
                }
        int most = 0;
        for (int k = 0; k < 4; k++) if (sideDoors[k] > most) {
            most = sideDoors[k];
            r.front = k;
        }

        // name the rooms
        for (Room room : r.rooms) {
            room.name = "hall";
            for (RoomRule rule : roomRules) {
                boolean ok = rule.all().isEmpty() || rule.all().stream().allMatch(room.has::containsKey);
                boolean any = rule.any().isEmpty() || rule.any().stream().anyMatch(room.has::containsKey);
                if (ok && any) {
                    room.name = rule.name();
                    break;
                }
            }
        }
        return r;
    }

    private static final int[][] FLAT = {{1, 0, 0}, {-1, 0, 0}, {0, 0, 1}, {0, 0, -1}};
    private static final int[][] NEAR = {{0, 1, 0}, {1, 0, 0}, {-1, 0, 0}, {0, 0, 1}, {0, 0, -1}, {0, -1, 0}, {1, 1, 0}, {-1, 1, 0}, {0, 1, 1}, {0, 1, -1}};

    private static void add(Result r, String feature, String what, double x, double y, double z, int room) {
        r.features.merge(feature, 1, Integer::sum);
        r.spots.add(new Spot(feature, what, x, y, z, room));
        if (room >= 0) r.rooms.get(room).has.merge(feature, 1, Integer::sum);
    }

    /** The component at a cell: -4 beyond the box (outside), -2 solid, -1 outside, >= 0 raw room id. */
    private static int cell(Designs.Version v, int[] comp, int x, int y, int z) {
        if (x < 0 || z < 0 || y < 0 || x >= v.w || z >= v.d || y >= v.h) return -4;
        return comp[v.index(x, y, z)];
    }

    private static int roomAt(Designs.Version v, int[] comp, int[] roomIndex, int x, int y, int z) {
        int c = cell(v, comp, x, y, z);
        return c >= 0 ? roomIndex[c] : -1;
    }

    /** Floods open cells from the queue with id; returns {cells, floor cells (solid below), lowest y}. */
    private static int[] flood(Designs.Version v, int[] comp, ArrayDeque<Integer> q, int id) {
        int cells = 0, floor = 0, minY = Integer.MAX_VALUE;
        int wd = v.w * v.d;
        while (!q.isEmpty()) {
            int i = q.poll();
            cells++;
            int y = i / wd, rem = i % wd, z = rem / v.w, x = rem % v.w;
            minY = Math.min(minY, y);
            if (y > 0 && comp[i - wd] == -2) floor++;
            if (x > 0) visit(comp, q, i - 1, id);
            if (x < v.w - 1) visit(comp, q, i + 1, id);
            if (z > 0) visit(comp, q, i - v.w, id);
            if (z < v.d - 1) visit(comp, q, i + v.w, id);
            if (y > 0) visit(comp, q, i - wd, id);
            if (y < v.h - 1) visit(comp, q, i + wd, id);
        }
        return new int[]{cells, floor, minY};
    }

    private static void visit(int[] comp, ArrayDeque<Integer> q, int i, int id) {
        if (comp[i] == -3) {
            comp[i] = id;
            q.add(i);
        }
    }

    // ---------------------------------------------------------------------------------------------- types

    /** What a building of this type still lacks; empty when it has everything. */
    List<String> missing(Type t, Result r) {
        List<String> out = new ArrayList<>();
        for (var e : t.needs.entrySet()) {
            int have = r.count(e.getKey()), want = e.getValue();
            if (have < want) out.add((want - have) + " more " + e.getKey() + (want - have == 1 ? "" : "s") + " (has " + have + " of " + want + ")");
        }
        for (String room : t.rooms) if (!r.hasRoom(room)) out.add("a " + room);
        if (r.entrances == 0) out.add("a door to the outside (a door with a room on one side and outdoors on the other)");
        return out;
    }

    /** The type this design fits best (fewest things missing), for a hint. */
    Type guess(Result r) {
        Type best = null;
        int bestMissing = Integer.MAX_VALUE;
        for (Type t : types.values()) {
            int m = missing(t, r).size();
            if (m < bestMissing) {
                bestMissing = m;
                best = t;
            }
        }
        return best;
    }

    boolean ready(Designs.Design d) {
        Type t = d.type == null ? null : types.get(d.type);
        Designs.Version v = plugin.designs.current(d);
        return t != null && v != null && missing(t, of(d.id, v)).isEmpty();
    }

    static final String[] SIDES = {"north", "east", "south", "west"};

    /** Lines for chat: the rooms, what is in them, and the type check. */
    List<String> report(Designs.Design d) {
        Designs.Version v = plugin.designs.current(d);
        Result r = of(d.id, v);
        List<String> out = new ArrayList<>();
        out.add(d.name + " (" + d.id + " v" + v.number + "), " + v.w + " x " + v.h + " x " + v.d + ": " + r.rooms.size() + " room(s), "
                + r.floorArea + " blocks of floor, " + r.entrances + " door(s) to the outside" + (r.front >= 0 ? " (front: " + SIDES[r.front] + ")" : ""));
        int k = 1;
        for (Room room : r.rooms) {
            StringBuilder sb = new StringBuilder("  " + (k++) + ". " + room.name + ", " + room.floor + " blocks, floor " + room.minY + ": ");
            if (room.has.isEmpty()) sb.append("empty");
            else room.has.forEach((f, c) -> sb.append(c).append(' ').append(f).append(", "));
            out.add(sb.toString().replaceAll(", $", ""));
        }
        Type t = d.type == null ? null : types.get(d.type);
        if (t == null) {
            Type g = guess(r);
            out.add("No building type set. " + (g != null ? "It looks most like a " + g.name.toLowerCase() + ": /design type " + g.id : "/design type <type>"));
        } else {
            List<String> m = missing(t, r);
            out.add(m.isEmpty() ? t.name + ": ready. NPC builders and /design generate can use it."
                    : t.name + ": not ready yet, it needs " + String.join(", ", m) + ".");
        }
        return out;
    }
}
