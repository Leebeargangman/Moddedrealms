package net.moddedrealms.city;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.bukkit.Bukkit;
import org.bukkit.Chunk;
import org.bukkit.HeightMap;
import org.bukkit.Material;
import org.bukkit.Tag;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.Sign;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.Rotatable;
import org.bukkit.block.sign.Side;
import org.bukkit.command.CommandSender;
import net.kyori.adventure.text.Component;

/**
 * Builds the street plan into a world: roads (grey, with a dashed centre line and zebra crossings), pavements with
 * a kerb, bridges with railings and pillars where a street crosses water, embankments over dips, lamp posts, a
 * street-name sign at every junction, and the spawn plaza with a fountain. Then it writes the NPC road network,
 * the building lots and the world spawn. Works a few chunks at a time so the server keeps running.
 */
final class CityBuilder {

    // column kinds, higher wins where two overlap
    private static final byte PAVEMENT = 1, KERB = 2, ROAD = 3, DASH = 4, ZEBRA = 5, PLAZA = 6, PLAZA_EDGE = 7, JUNCTION = 8;
    private static final int FLAG_PILLAR = 1, FLAG_RAIL = 2;

    private record Col(int x, int z, byte kind, int flags) {}

    private record Feature(int x, int z, String what, String text, BlockFace face) {}

    private static final class Work {
        final Map<Long, Col> cols = new HashMap<>();
        final List<Feature> features = new ArrayList<>();
    }

    private final CityPlugin plugin;
    private final CityPlan city;
    private boolean running;

    CityBuilder(CityPlugin plugin, CityPlan city) {
        this.plugin = plugin;
        this.city = city;
    }

    boolean running() {
        return running;
    }

    private static long key(int x, int z) {
        return ((long) x << 32) ^ (z & 0xffffffffL);
    }

    // ---------------------------------------------------------------------------------------------- the plan as blocks

    private final Map<Long, Work> chunks = new HashMap<>();

    private Work work(int x, int z) {
        return chunks.computeIfAbsent(key(x >> 4, z >> 4), k -> new Work());
    }

    private void col(int x, int z, byte kind, int flags) {
        Work w = work(x, z);
        long k = key(x, z);
        Col old = w.cols.get(k);
        if (old == null || old.kind() < kind) w.cols.put(k, new Col(x, z, kind, old == null ? flags : old.flags() | flags));
        else if (flags != 0) w.cols.put(k, new Col(x, z, old.kind(), old.flags() | flags));
    }

    private void feature(int x, int z, String what, String text, BlockFace face) {
        work(x, z).features.add(new Feature(x, z, what, text, face));
    }

    private void plan() {
        CityPlan.Plan p = city.plan;
        chunks.clear();
        // junctions: the widest street meeting there and the names
        Map<Long, Integer> nodeHalf = new HashMap<>();
        Map<Long, Set<String>> nodeNames = new HashMap<>();
        for (CityPlan.Street s : p.streets)
            for (int[] n : new int[][]{s.a, s.b}) {
                nodeHalf.merge(key(n[0], n[1]), city.half(s), Math::max);
                nodeNames.computeIfAbsent(key(n[0], n[1]), k -> new LinkedHashSet<>()).add(s.name);
            }
        for (CityPlan.Street s : p.streets) {
            int h = city.half(s);
            boolean v = s.vertical();
            int u0 = v ? Math.min(s.a[1], s.b[1]) : Math.min(s.a[0], s.b[0]);
            int u1 = v ? Math.max(s.a[1], s.b[1]) : Math.max(s.a[0], s.b[0]);
            int line = v ? s.a[0] : s.a[1];
            int h0 = nodeHalf.get(key(v ? line : u0, v ? u0 : line)), h1 = nodeHalf.get(key(v ? line : u1, v ? u1 : line));
            for (int u = u0; u <= u1; u++) {
                int fromStart = u - u0, fromEnd = u1 - u;
                boolean inJunction = fromStart <= h0 || fromEnd <= h1;
                boolean zebra = fromStart == h0 + 1 || fromStart == h0 + 2 || fromEnd == h1 + 1 || fromEnd == h1 + 2;
                for (int lat = -h; lat <= h; lat++) {
                    int a = Math.abs(lat);
                    byte kind;
                    if (a <= 3) {
                        if (zebra) kind = (lat & 1) == 0 ? ZEBRA : ROAD;
                        else if (lat == 0 && !inJunction && Math.floorMod(u, 6) < 3) kind = DASH;
                        else kind = ROAD;
                    } else kind = a == 4 ? KERB : PAVEMENT;
                    int flags = (a == 3 && Math.floorMod(u, 8) == 0 ? FLAG_PILLAR : 0) | (a == h ? FLAG_RAIL : 0);
                    col(v ? line + lat : u, v ? u : line + lat, kind, flags);
                }
                // lamps every 24 blocks on alternate sides, not at junctions
                if (!inJunction && fromStart > h0 + 4 && fromEnd > h1 + 4 && Math.floorMod(u - u0, 24) == 12) {
                    int side = (Math.floorMod(u - u0, 48) == 12) ? h : -h;
                    feature(v ? line + side : u, v ? u : line + side, "lamp", null, null);
                }
            }
        }
        // junction squares: carriageway crossing, no centre line
        for (var e : nodeHalf.entrySet()) {
            int nx = (int) (e.getKey() >> 32), nz = (int) (long) e.getKey().intValue(), h = e.getValue();
            for (int dx = -h; dx <= h; dx++)
                for (int dz = -h; dz <= h; dz++)
                    if (Math.abs(dx) <= 3 || Math.abs(dz) <= 3) {
                        Work w = work(nx + dx, nz + dz);
                        Col c = w.cols.get(key(nx + dx, nz + dz));
                        if (c != null && c.kind() >= ROAD) w.cols.put(key(nx + dx, nz + dz), new Col(nx + dx, nz + dz, JUNCTION, 0));
                    }
            // a street sign on the first corner that is pavement
            List<String> names = new ArrayList<>(nodeNames.get(e.getKey()));
            int[][] corners = {{1, 1}, {-1, -1}, {1, -1}, {-1, 1}};
            for (int[] c : corners) {
                int sx = nx + c[0] * h, sz = nz + c[1] * h;
                Col col = work(sx, sz).cols.get(key(sx, sz));
                if (col != null && col.kind() <= KERB) {
                    BlockFace face = c[0] > 0 ? (c[1] > 0 ? BlockFace.NORTH_WEST : BlockFace.SOUTH_WEST) : (c[1] > 0 ? BlockFace.NORTH_EAST : BlockFace.SOUTH_EAST);
                    feature(sx, sz, "sign", String.join("\n", names), face);
                    break;
                }
            }
        }
        // the plaza
        int[] pl = p.plaza;
        int cx = (pl[0] + pl[2]) / 2, cz = (pl[1] + pl[3]) / 2;
        for (int x = pl[0]; x <= pl[2]; x++)
            for (int z = pl[1]; z <= pl[3]; z++) {
                boolean edge = x == pl[0] || x == pl[2] || z == pl[1] || z == pl[3];
                boolean ring = Math.max(Math.abs(x - cx), Math.abs(z - cz)) % 6 == 0;
                col(x, z, edge || ring ? PLAZA_EDGE : PLAZA, 0);
            }
        feature(cx, cz, "fountain", null, null);
        for (int[] c : new int[][]{{pl[0] + 2, pl[1] + 2}, {pl[2] - 2, pl[1] + 2}, {pl[0] + 2, pl[3] - 2}, {pl[2] - 2, pl[3] - 2},
                {cx, pl[1] + 2}, {cx, pl[3] - 2}, {pl[0] + 2, cz}, {pl[2] - 2, cz}})
            feature(c[0], c[1], "lamp", null, null);
        int sx = (int) Math.floor(p.spawn[0]), sz = (int) Math.floor(p.spawn[1]);
        feature(sx, sz - 3, "welcome", "Welcome to\nRealm City\nCity Plaza", BlockFace.SOUTH);
    }

    // ---------------------------------------------------------------------------------------------- building

    private World world;
    private int roadY;
    private final ArrayDeque<Long> queue = new ArrayDeque<>();
    private int inFlight, done, total, lastPct;
    private CommandSender who;
    private final Map<String, BlockData> data = new HashMap<>();

    private BlockData bd(String s) {
        return data.computeIfAbsent(s, Bukkit::createBlockData);
    }

    String start(World w, CommandSender sender) {
        if (city.plan == null) return "There is no street plan in the plugin.";
        if (running) return "Already building.";
        world = w;
        who = sender;
        // the ground level from the plaza (once built, from city.json so a rebuild matches)
        if (city.built != null && city.built.world.equals(w.getName())) roadY = city.built.roadY;
        else {
            int[] pl = city.plan.plaza;
            int cx = (pl[0] + pl[2]) / 2, cz = (pl[1] + pl[3]) / 2;
            w.getChunkAt(cx >> 4, cz >> 4);
            roadY = w.getHighestBlockYAt(cx, cz, HeightMap.MOTION_BLOCKING_NO_LEAVES);
        }
        plan();
        // nearest the plaza first, so spawn is ready soonest
        int[] pl = city.plan.plaza;
        int pcx = ((pl[0] + pl[2]) / 2) >> 4, pcz = ((pl[1] + pl[3]) / 2) >> 4;
        List<Long> keys = new ArrayList<>(chunks.keySet());
        keys.sort((a, b) -> Long.compare(dist(a, pcx, pcz), dist(b, pcx, pcz)));
        queue.clear();
        queue.addAll(keys);
        total = keys.size();
        done = inFlight = lastPct = 0;
        running = true;
        return "Building Realm City's streets at ground level " + roadY + ": " + total + " chunks, " + city.plan.streets.size()
                + " street pieces, " + city.plan.lots.size() + " lots. Nearest the plaza first.";
    }

    private static long dist(long k, int cx, int cz) {
        long x = (k >> 32) - cx, z = (int) k - cz;
        return x * x + z * z;
    }

    /** Every tick while building. */
    void tick() {
        if (!running) return;
        while (inFlight < 4 && !queue.isEmpty()) {
            long k = queue.poll();
            Work w = chunks.get(k);
            inFlight++;
            world.getChunkAtAsync((int) (k >> 32), (int) k).thenAccept(ch -> {
                try {
                    apply(w);
                } catch (Exception e) {
                    plugin.getLogger().warning("City build: " + e);
                }
                inFlight--;
                done++;
            });
        }
        int pct = total == 0 ? 100 : done * 100 / total;
        if (pct / 10 > lastPct / 10) {
            lastPct = pct;
            plugin.getLogger().info("City build " + pct + "%");
            if (who instanceof org.bukkit.entity.Player pl && pl.isOnline()) plugin.tell(pl, "City build " + pct + "%");
        }
        if (queue.isEmpty() && inFlight == 0) finish();
    }

    private static boolean ground(Material m) {
        return m.isSolid() && !Tag.LEAVES.isTagged(m) && !Tag.LOGS.isTagged(m);
    }

    private void apply(Work w) {
        for (Col c : w.cols.values()) {
            int x = c.x(), z = c.z();
            // below: embankment or bridge
            int g = roadY - 1;
            while (g > roadY - 32 && !ground(world.getBlockAt(x, g, z).getType())) g--;
            boolean bridge = roadY - 1 - g > 4;
            if (!bridge) for (int y = g + 1; y < roadY; y++) world.getBlockAt(x, y, z).setBlockData(bd("minecraft:stone"), false);
            else {
                world.getBlockAt(x, roadY - 1, z).setBlockData(bd("minecraft:stone_bricks"), false);
                if ((c.flags() & FLAG_PILLAR) != 0)
                    for (int y = g + 1; y < roadY - 1; y++) world.getBlockAt(x, y, z).setBlockData(bd("minecraft:stone_bricks"), false);
            }
            String top = switch (c.kind()) {
                case PAVEMENT -> "minecraft:smooth_stone";
                case KERB -> "minecraft:polished_andesite";
                case DASH, ZEBRA -> "minecraft:white_concrete";
                case PLAZA -> "minecraft:smooth_stone";
                case PLAZA_EDGE -> "minecraft:polished_andesite";
                default -> "minecraft:gray_concrete";
            };
            world.getBlockAt(x, roadY, z).setBlockData(bd(top), false);
            for (int y = roadY + 1; y <= roadY + 8; y++) {
                Block b = world.getBlockAt(x, y, z);
                if (!b.getType().isAir()) b.setBlockData(bd("minecraft:air"), false);
            }
            if (bridge && (c.flags() & FLAG_RAIL) != 0 && c.kind() <= KERB) world.getBlockAt(x, roadY + 1, z).setBlockData(bd("minecraft:stone_brick_wall"), false);
        }
        for (Feature f : w.features) {
            int x = f.x(), z = f.z(), y = roadY + 1;
            switch (f.what()) {
                case "lamp" -> {
                    for (int i = 0; i < 3; i++) world.getBlockAt(x, y + i, z).setBlockData(bd("minecraft:dark_oak_fence"), false);
                    world.getBlockAt(x, y + 3, z).setBlockData(bd("minecraft:lantern[hanging=false,waterlogged=false]"), false);
                }
                case "sign", "welcome" -> {
                    Block b = world.getBlockAt(x, y, z);
                    b.setBlockData(bd(f.what().equals("welcome") ? "minecraft:dark_oak_sign" : "minecraft:oak_sign"), false);
                    if (b.getBlockData() instanceof Rotatable r) {
                        r.setRotation(f.face());
                        b.setBlockData(r, false);
                    }
                    if (b.getState() instanceof Sign s) {
                        String[] lines = f.text().split("\n");
                        for (int i = 0; i < Math.min(4, lines.length); i++) s.getSide(Side.FRONT).line(i, Component.text(lines[i]));
                        s.setWaxed(true);
                        s.update(true, false);
                    }
                }
                case "fountain" -> {
                    for (int dx = -3; dx <= 3; dx++)
                        for (int dz = -3; dz <= 3; dz++) {
                            int a = Math.max(Math.abs(dx), Math.abs(dz));
                            if (a == 3) world.getBlockAt(x + dx, y, z + dz).setBlockData(bd("minecraft:stone_brick_slab[type=bottom,waterlogged=false]"), false);
                            else {
                                world.getBlockAt(x + dx, roadY - 1, z + dz).setBlockData(bd("minecraft:stone_bricks"), false);
                                world.getBlockAt(x + dx, roadY, z + dz).setBlockData(bd("minecraft:water"), false);
                            }
                        }
                    world.getBlockAt(x, roadY, z).setBlockData(bd("minecraft:chiseled_stone_bricks"), false);
                    world.getBlockAt(x, y, z).setBlockData(bd("minecraft:chiseled_stone_bricks"), false);
                    world.getBlockAt(x, y + 1, z).setBlockData(bd("minecraft:sea_lantern"), false);
                }
                default -> {}
            }
        }
    }

    private void finish() {
        running = false;
        // the NPC road network
        Roads.Graph g = plugin.roads.graph(world);
        g.nodes.clear();
        g.edges.clear();
        g.nextId = 1;
        Map<Long, Integer> ids = new HashMap<>();
        for (CityPlan.Street s : city.plan.streets) {
            int[] ab = new int[2];
            int i = 0;
            for (int[] n : new int[][]{s.a, s.b}) {
                Integer id = ids.get(key(n[0], n[1]));
                if (id == null) {
                    Roads.Node node = new Roads.Node();
                    node.id = g.nextId++;
                    node.x = n[0] + 0.5;
                    node.y = roadY + 1;
                    node.z = n[1] + 0.5;
                    g.nodes.put(node.id, node);
                    id = node.id;
                    ids.put(key(n[0], n[1]), id);
                }
                ab[i++] = id;
            }
            Roads.Edge e = new Roads.Edge();
            e.a = ab[0];
            e.b = ab[1];
            e.speed = s.avenue ? 0.6 : 0;
            g.edges.add(e);
        }
        g.rebuild();
        plugin.roads.save();
        // lots from the plan (earlier plan lots are replaced; buildings stay)
        int lots = plugin.lots.replacePlanLots(world, city.plan.lots, roadY);
        // spawn
        CityPlan.Built b = new CityPlan.Built();
        b.world = world.getName();
        b.roadY = roadY;
        city.built = b;
        city.saveBuilt();
        var sp = city.spawn();
        world.setSpawnLocation(sp);
        world.setGameRule(org.bukkit.GameRule.SPAWN_RADIUS, 0);
        String msg = "Streets built: " + g.nodes.size() + " road points for NPC traffic, " + lots + " lots, spawn at the plaza. Next: /design generate [type] [how many] fills the lots nearest the plaza.";
        plugin.getLogger().info(msg);
        if (who != null) plugin.tell(who, msg);
    }
}
