package net.moddedrealms.city;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.bukkit.Bukkit;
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
 * Builds the street plan into a world. Every street is a line of points in any direction: the road (grey, with a
 * dashed centre line and zebra crossings by junctions), kerbs and pavements; boulevards get a planted median with
 * palms, the ring road a middle barrier, two lanes each way and tall lamps; roundabouts get an island; bridges with
 * railings and pillars where a street crosses water, embankments over dips, lamp posts, a street-name sign at every
 * junction, and the spawn plaza with a fountain and its paving down to the river. Then it writes the NPC road
 * network, the building lots and the world spawn. Works a few chunks at a time so the server keeps running.
 *
 * A rebuild (/city rebuild) first takes down the buildings on the old plan's lots and grasses over the old plan's
 * streets where the new plan has none.
 */
final class CityBuilder {

    // column kinds, higher wins where two overlap (CLEAR: an old street to grass over; YARD: open ground downtown, paved)
    private static final byte CLEAR = 0, VERGE = 1, YARD = 2, PAVEMENT = 3, MEDIAN = 4, KERB = 5, ROAD = 6, DASH = 7, ZEBRA = 8,
            BARRIER = 9, PLAZA = 10, PLAZA_EDGE = 11, ISLAND_KERB = 12, ISLAND = 13;
    // FLAG_FILL: a yard that was a verge (built up like the street beside it); FLAG_CLEAR: clear it first
    private static final int FLAG_PILLAR = 1, FLAG_RAIL = 2, FLAG_FILL = 4, FLAG_CLEAR = 8;
    /** Districts whose open ground is paved, like a city centre. */
    private static final Set<String> PAVED = Set.of("Downtown", "The Docks");

    private record Col(int x, int z, byte kind, int flags) {}

    private record Feature(int x, int z, String what, String text, BlockFace face) {}

    private static final class Work {
        final Map<Long, Col> cols = new HashMap<>();
        final List<Feature> features = new ArrayList<>();
    }

    /** A junction: where three or more streets end (or a street meets a roundabout). */
    private static final class Junction {
        double x, z;
        int ends, maxHalf;
        boolean ring;
        final Set<String> names = new LinkedHashSet<>();
        final List<CityPlan.Street> streets = new ArrayList<>();

        /** Within this of the middle: no centre line, zebra crossings just past it. */
        double r() {
            return ring ? 6.5 : maxHalf + 1;
        }

        /** Medians and the highway barrier stop this far out, so cars can turn. */
        double stop() {
            return ring ? 12 : maxHalf + 1;
        }

        boolean real() {
            return ring || ends >= 3;
        }
    }

    private final CityPlugin plugin;
    private final CityPlan city;
    private boolean running;

    CityBuilder(CityPlugin plugin, CityPlan city) {
        this.plugin = plugin;
        this.city = city;
    }

    boolean running() {
        return running || waiting;
    }

    private static long key(int x, int z) {
        return ((long) x << 32) ^ (z & 0xffffffffL);
    }

    private static String nodeKey(double x, double z) {
        return Math.round(x * 4) + "," + Math.round(z * 4);
    }

    // ---------------------------------------------------------------------------------------------- the plan as blocks

    private final Map<Long, Work> chunks = new HashMap<>();
    private final Map<String, Junction> junctions = new HashMap<>();

    private Work work(int x, int z) {
        return chunks.computeIfAbsent(key(x >> 4, z >> 4), k -> new Work());
    }

    private Col colAt(int x, int z) {
        Work w = chunks.get(key(x >> 4, z >> 4));
        return w == null ? null : w.cols.get(key(x, z));
    }

    private void col(int x, int z, byte kind, int flags) {
        Work w = work(x, z);
        long k = key(x, z);
        Col old = w.cols.get(k);
        if (old == null || old.kind() < kind) w.cols.put(k, new Col(x, z, kind, old == null ? flags : old.flags() | flags));
        else if (flags != 0) w.cols.put(k, new Col(x, z, old.kind(), old.flags() | flags));
    }

    private final List<Feature> pending = new ArrayList<>();

    private void feature(int x, int z, String what, String text, BlockFace face) {
        pending.add(new Feature(x, z, what, text, face));
    }

    private void plan(boolean clearOld, List<int[]> clearBoxes) {
        CityPlan.Plan p = city.plan;
        chunks.clear();
        junctions.clear();
        pending.clear();
        for (CityPlan.Street s : p.streets) {
            for (double[] end : new double[][]{s.pts[0], s.pts[s.pts.length - 1]}) {
                Junction j = junctions.computeIfAbsent(nodeKey(end[0], end[1]), k -> new Junction());
                j.x = end[0];
                j.z = end[1];
                if (s.isRing()) {
                    j.ring = true;
                    continue;
                }
                j.ends++;
                j.maxHalf = Math.max(j.maxHalf, s.half);
                j.names.add(s.name);
                j.streets.add(s);
            }
        }
        for (CityPlan.Street s : p.streets) if (!s.isRing()) street(s);
        for (CityPlan.Roundabout r : p.roundabouts) roundabout(r);
        // junction signs on a corner of pavement
        for (Junction j : junctions.values()) {
            if (j.ring || j.ends < 3) continue;
            double r = j.r();
            int best = -1;
            double bestD = -1;
            int[] at = null;
            for (int x = (int) Math.floor(j.x - r - 3); x <= j.x + r + 3; x++)
                for (int z = (int) Math.floor(j.z - r - 3); z <= j.z + r + 3; z++) {
                    double d = Math.hypot(x - j.x, z - j.z);
                    if (d < r - 0.5 || d > r + 3) continue;
                    Col c = colAt(x, z);
                    if (c == null || c.kind() != PAVEMENT) continue;
                    double away = 1e9;
                    for (CityPlan.Street s : j.streets) away = Math.min(away, s.distance(x, z));
                    if (away > bestD) {
                        bestD = away;
                        at = new int[]{x, z};
                    }
                }
            if (at != null) feature(at[0], at[1], "sign", String.join("\n", j.names), faceToward(j.x - at[0], j.z - at[1]));
        }
        // the plaza, and its paving down to the river
        int[] pl = p.plaza;
        int cx = (pl[0] + pl[2]) / 2, cz = (pl[1] + pl[3]) / 2;
        for (int x = pl[0]; x <= pl[2]; x++)
            for (int z = pl[1]; z <= pl[3]; z++) {
                boolean edge = x == pl[0] || x == pl[2] || z == pl[1] || z == pl[3];
                boolean ring = Math.max(Math.abs(x - cx), Math.abs(z - cz)) % 6 == 0;
                col(x, z, edge || ring ? PLAZA_EDGE : PLAZA, 0);
            }
        for (int[] pr : p.promenade) {
            for (int z = pr[1]; z <= pr[2]; z++) col(pr[0], z, z == pr[2] ? PLAZA_EDGE : PLAZA, 0);
            feature(pr[0], pr[2], "rail", null, null);
        }
        feature(cx, cz, "fountain", null, null);
        for (int[] c : new int[][]{{pl[0] + 2, pl[1] + 2}, {pl[2] - 2, pl[1] + 2}, {pl[0] + 2, pl[3] - 2}, {pl[2] - 2, pl[3] - 2},
                {cx, pl[1] + 2}, {cx, pl[3] - 2}, {pl[0] + 2, cz}, {pl[2] - 2, cz}})
            feature(c[0], c[1], "lamp", null, null);
        int sx = (int) Math.floor(p.spawn[0]), sz = (int) Math.floor(p.spawn[1]);
        feature(sx, sz - 3, "welcome", "Welcome to\nRealm City\nCity Plaza", BlockFace.SOUTH);
        // downtown and the docks: the open ground between the streets is paved, not grass
        CityPlan.Grid g = p.district_grid;
        if (g != null && p.districts != null) for (int j = 0; j < g.rows.size(); j++) {
            String row = g.rows.get(j);
            for (int i = 0; i < row.length(); i++) {
                char ch = row.charAt(i);
                if (ch == '.' || ch - '0' >= p.districts.size() || !PAVED.contains(p.districts.get(ch - '0'))) continue;
                for (int x = g.x + i * g.cell; x < g.x + (i + 1) * g.cell; x++)
                    for (int z = g.z + j * g.cell; z < g.z + (j + 1) * g.cell; z++) {
                        Col c = colAt(x, z);
                        if (c == null) col(x, z, YARD, 0);
                        else if (c.kind() == VERGE) col(x, z, YARD, FLAG_FILL);
                    }
            }
        }
        // grass over what the old plan had and this one doesn't (and where old buildings stood)
        if (clearOld) {
            CityPlan.Plan old = city.resourcePlan("city/plan-1.json");
            if (old != null) for (CityPlan.Street s : old.streets) footprint(s, (x, z) -> col(x, z, CLEAR, FLAG_CLEAR));
        }
        for (int[] b : clearBoxes)
            for (int x = b[0]; x <= b[2]; x++) for (int z = b[1]; z <= b[3]; z++) col(x, z, CLEAR, FLAG_CLEAR);
        // features go only where their kind of ground ended up
        for (Feature f : pending) {
            Col c = colAt(f.x(), f.z());
            boolean ok = switch (f.what()) {
                case "palm" -> c != null && (c.kind() == MEDIAN || c.kind() == PAVEMENT || c.kind() == ISLAND || c.kind() == VERGE || c.kind() == YARD);
                case "lamp", "sign" -> c != null && (c.kind() == PAVEMENT || c.kind() == PLAZA || c.kind() == PLAZA_EDGE || c.kind() == MEDIAN);
                case "hlamp" -> c != null && c.kind() == BARRIER;
                default -> true;
            };
            if (ok) work(f.x(), f.z()).features.add(f);
        }
    }

    private interface ColSink {
        void at(int x, int z);
    }

    /** Every column a street covers (for clearing an old plan's streets). */
    private static void footprint(CityPlan.Street s, ColSink sink) {
        double half = s.half + 0.5;
        for (int i = 0; i + 1 < s.pts.length; i++) {
            double[] a = s.pts[i], b = s.pts[i + 1];
            for (int x = (int) Math.floor(Math.min(a[0], b[0]) - half); x <= Math.max(a[0], b[0]) + half; x++)
                for (int z = (int) Math.floor(Math.min(a[1], b[1]) - half); z <= Math.max(a[1], b[1]) + half; z++)
                    if (CityPlan.segDist(x, z, a, b) <= half) sink.at(x, z);
        }
    }

    /** One street: for each column near it, how far from the middle line it is decides road, kerb or pavement. */
    private void street(CityPlan.Street s) {
        int n = s.pts.length;
        double[] cum = new double[n];
        for (int i = 1; i < n; i++) cum[i] = cum[i - 1] + Math.hypot(s.pts[i][0] - s.pts[i - 1][0], s.pts[i][1] - s.pts[i - 1][1]);
        double total = cum[n - 1];
        Junction ja = junctions.get(nodeKey(s.pts[0][0], s.pts[0][1])), jb = junctions.get(nodeKey(s.pts[n - 1][0], s.pts[n - 1][1]));
        if (ja != null && !ja.real()) ja = null;
        if (jb != null && !jb.real()) jb = null;
        double half = s.half;
        Map<Long, double[]> best = new HashMap<>(); // column -> distance, side, along
        for (int i = 0; i + 1 < n; i++) {
            double[] p = s.pts[i], q = s.pts[i + 1];
            double dx = q[0] - p[0], dz = q[1] - p[1], L = Math.hypot(dx, dz), l2 = L * L;
            for (int x = (int) Math.floor(Math.min(p[0], q[0]) - half - 1); x <= Math.max(p[0], q[0]) + half + 1; x++)
                for (int z = (int) Math.floor(Math.min(p[1], q[1]) - half - 1); z <= Math.max(p[1], q[1]) + half + 1; z++) {
                    double t = l2 == 0 ? 0 : Math.max(0, Math.min(1, ((x - p[0]) * dx + (z - p[1]) * dz) / l2));
                    double d = Math.hypot(x - p[0] - dx * t, z - p[1] - dz * t);
                    if (d > half + 0.5) continue;
                    double side = L == 0 ? 0 : (dx * (z - p[1]) - dz * (x - p[0])) / L;
                    long k = key(x, z);
                    double[] b = best.get(k);
                    if (b == null || d < b[0]) best.put(k, new double[]{d, side, cum[i] + t * L});
                }
        }
        String kind = s.kind;
        for (var e : best.entrySet()) {
            int x = (int) (e.getKey() >> 32), z = (int) (long) e.getKey().intValue();
            double d = e.getValue()[0], side = e.getValue()[1], u = e.getValue()[2];
            double fromA = u, fromB = total - u;
            boolean inJ = (ja != null && fromA <= ja.r()) || (jb != null && fromB <= jb.r());
            boolean nearJ = (ja != null && fromA <= ja.stop()) || (jb != null && fromB <= jb.stop());
            boolean zebra = !kind.equals("highway") && ((ja != null && fromA > ja.r() + 0.5 && fromA <= ja.r() + 2.5)
                    || (jb != null && fromB > jb.r() + 0.5 && fromB <= jb.r() + 2.5));
            byte k;
            double roadEdge;
            int flags = 0;
            switch (kind) {
                case "boulevard" -> {
                    roadEdge = 5.5;
                    if (d <= 0.5) k = nearJ ? ROAD : MEDIAN;
                    else if (d <= 1.5) k = nearJ ? ROAD : KERB;
                    else if (d <= 5.5) k = ROAD;
                    else if (d <= 6.5) k = KERB;
                    else k = PAVEMENT;
                }
                case "highway" -> {
                    roadEdge = 7.5;
                    if (d <= 0.71) k = nearJ ? ROAD : BARRIER;
                    else if (d <= 7.5) k = !nearJ && Math.abs(d - 4) <= 0.5 && Math.floorMod((int) Math.floor(u), 8) < 4 ? DASH : ROAD;
                    else if (d <= 8.5) k = KERB;
                    else k = VERGE;
                    if (Math.abs(d - 7) <= 0.5 && Math.floorMod((int) Math.floor(u), 10) == 0) flags |= FLAG_PILLAR;
                }
                default -> {
                    roadEdge = 3.5;
                    if (d <= 3.5) k = d <= 0.5 && !inJ && !zebra && Math.floorMod((int) Math.floor(u), 6) < 3 ? DASH : ROAD;
                    else if (d <= 4.5) k = KERB;
                    else k = PAVEMENT;
                }
            }
            if (zebra && d <= roadEdge && (k == ROAD || k == DASH)) k = Math.floorMod((int) Math.floor(side + 0.5), 2) == 0 ? ZEBRA : ROAD;
            if (Math.abs(d - 3) <= 0.5 && Math.floorMod((int) Math.floor(u), 8) == 0) flags |= FLAG_PILLAR;
            if (d > half - 0.5) flags |= FLAG_RAIL;
            col(x, z, k, flags);
        }
        // lamps along the pavements, palms down boulevard medians, tall lamps on the ring road's barrier
        for (double u = 12; u < total - 6; u += 4) {
            double[] at = along(s, cum, u);
            double rx = -at[3], rz = at[2]; // right of the way the street runs
            double fromA = u, fromB = total - u;
            boolean clear = (ja == null || fromA > ja.stop() + 4) && (jb == null || fromB > jb.stop() + 4);
            if (!clear) continue;
            int step = (int) Math.round(u);
            switch (kind) {
                case "highway" -> {
                    if (step % 40 == 0) feature((int) Math.round(at[0]), (int) Math.round(at[1]), "hlamp", null, null);
                }
                case "boulevard" -> {
                    if (step % 32 == 8) feature((int) Math.round(at[0]), (int) Math.round(at[1]), "palm", null, null);
                    if (step % 32 == 24) feature((int) Math.round(at[0]), (int) Math.round(at[1]), "lamp", null, null);
                    if (step % 24 == 12) {
                        double side = (step % 48 == 12) ? half - 1 : -(half - 1);
                        feature((int) Math.round(at[0] + rx * side), (int) Math.round(at[1] + rz * side), "palm", null, null);
                    }
                }
                default -> {
                    if (step % 24 == 12) {
                        double side = (step % 48 == 12) ? half : -half;
                        feature((int) Math.round(at[0] + rx * side), (int) Math.round(at[1] + rz * side), "lamp", null, null);
                    }
                }
            }
        }
    }

    /** The point u blocks along a street and its direction: {x, z, dx, dz}. */
    private static double[] along(CityPlan.Street s, double[] cum, double u) {
        for (int i = 0; i + 1 < s.pts.length; i++) {
            if (u <= cum[i + 1] || i + 2 == s.pts.length) {
                double L = Math.max(1e-9, cum[i + 1] - cum[i]), f = Math.max(0, Math.min(1, (u - cum[i]) / L));
                double[] p = s.pts[i], q = s.pts[i + 1];
                return new double[]{p[0] + (q[0] - p[0]) * f, p[1] + (q[1] - p[1]) * f, (q[0] - p[0]) / L, (q[1] - p[1]) / L};
            }
        }
        return new double[]{s.pts[0][0], s.pts[0][1], 1, 0};
    }

    private void roundabout(CityPlan.Roundabout r) {
        double R = r.r;
        for (int x = (int) Math.floor(r.x - R - 7); x <= r.x + R + 7; x++)
            for (int z = (int) Math.floor(r.z - R - 7); z <= r.z + R + 7; z++) {
                double d = Math.hypot(x - r.x, z - r.z);
                if (d < R - 4.5) col(x, z, ISLAND, 0);
                else if (d < R - 3.5) col(x, z, ISLAND_KERB, 0);
                else if (d <= R + 3.5) col(x, z, ROAD, 0);
                else if (d <= R + 4.5) col(x, z, KERB, 0);
                else if (d <= R + 6.5) col(x, z, PAVEMENT, d > R + 5.5 ? FLAG_RAIL : 0);
            }
        int cx = (int) Math.round(r.x), cz = (int) Math.round(r.z);
        if (R >= 18) {
            feature(cx, cz, "fountain", null, null);
            for (int[] o : new int[][]{{1, 1}, {-1, 1}, {1, -1}, {-1, -1}}) feature(cx + o[0] * 7, cz + o[1] * 7, "palm", null, null);
        } else feature(cx, cz, "palm", null, null);
        feature(cx, (int) Math.round(r.z - R + 6), "sign", r.name, BlockFace.NORTH);
        feature(cx, (int) Math.round(r.z + R - 6), "sign", r.name, BlockFace.SOUTH);
    }

    private static final BlockFace[] FACES = {BlockFace.SOUTH, BlockFace.SOUTH_SOUTH_WEST, BlockFace.SOUTH_WEST, BlockFace.WEST_SOUTH_WEST,
            BlockFace.WEST, BlockFace.WEST_NORTH_WEST, BlockFace.NORTH_WEST, BlockFace.NORTH_NORTH_WEST, BlockFace.NORTH,
            BlockFace.NORTH_NORTH_EAST, BlockFace.NORTH_EAST, BlockFace.EAST_NORTH_EAST, BlockFace.EAST, BlockFace.EAST_SOUTH_EAST,
            BlockFace.SOUTH_EAST, BlockFace.SOUTH_SOUTH_EAST};

    /** The sign rotation whose front faces (dx, dz). */
    private static BlockFace faceToward(double dx, double dz) {
        double yaw = Math.toDegrees(Math.atan2(-dx, dz)); // 0 = south, 90 = west
        return FACES[(int) Math.floorMod(Math.round(yaw / 22.5), 16)];
    }

    // ---------------------------------------------------------------------------------------------- building

    private World world;
    private int roadY;
    private final ArrayDeque<Long> queue = new ArrayDeque<>();
    private int inFlight, done, total, lastPct;
    private CommandSender who;
    private boolean waiting; // for old buildings to come down first
    private final Map<String, BlockData> data = new HashMap<>();

    private BlockData bd(String s) {
        return data.computeIfAbsent(s, Bukkit::createBlockData);
    }

    String start(World w, CommandSender sender) {
        return start(w, sender, false, List.of());
    }

    /**
     * Rebuilds the city with this plan: takes down the buildings on the plan's lots (generated ones; staff lots
     * stay), grasses over the old plan's streets where the new plan has none, and builds the new streets.
     */
    String rebuild(World w, CommandSender sender) {
        if (city.plan == null) return "There is no street plan in the plugin.";
        if (running()) return "Already building.";
        List<int[]> boxes = new ArrayList<>();
        int down = 0;
        for (Lots.Lot l : new ArrayList<>(plugin.lots.lots)) {
            if (!l.plan || !l.world.equals(w.getName()) || plugin.lots.empty(l)) continue;
            Designs.Building b = plugin.designs.buildings.get(l.building);
            if (b == null || b.landmark) continue;
            boxes.add(new int[]{b.x, b.z, b.x + b.sizeX() - 1, b.z + b.sizeZ() - 1});
            plugin.designs.remove(b, true);
            l.building = -1;
            down++;
        }
        plugin.lots.save();
        String msg = start(w, sender, true, boxes);
        return "Taking down " + down + " buildings from the old lots first. " + msg;
    }

    private String start(World w, CommandSender sender, boolean clearOld, List<int[]> clearBoxes) {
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
        plan(clearOld, clearBoxes);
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
        waiting = plugin.designs.busy();
        return "Building Realm City's streets at ground level " + roadY + ": " + total + " chunks, " + city.plan.streets.size()
                + " street pieces, " + city.plan.roundabouts.size() + " roundabouts, " + city.plan.lots.size() + " lots. Nearest the plaza first.";
    }

    private static long dist(long k, int cx, int cz) {
        long x = (k >> 32) - cx, z = (int) k - cz;
        return x * x + z * z;
    }

    /** Every tick while building. */
    void tick() {
        if (!running) return;
        if (waiting) {
            if (plugin.designs.busy()) return;
            waiting = false;
        }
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

    private void set(int x, int y, int z, String block) {
        world.getBlockAt(x, y, z).setBlockData(bd(block), false);
    }

    private void apply(Work w) {
        int sea = world.getSeaLevel();
        for (Col c : w.cols.values()) {
            int x = c.x(), z = c.z();
            if (c.kind() == CLEAR) {
                clear(x, z, sea);
                continue;
            }
            if (c.kind() == YARD) {
                if ((c.flags() & FLAG_CLEAR) != 0) clear(x, z, sea);
                if ((c.flags() & FLAG_FILL) == 0) { // open ground: only grass and earth are paved, nothing standing goes
                    pave(x, z);
                    continue;
                }
            }
            // below: embankment or bridge
            int g = roadY - 1;
            while (g > roadY - 32 && !ground(world.getBlockAt(x, g, z).getType())) g--;
            boolean bridge = roadY - 1 - g > 4;
            boolean grass = c.kind() == VERGE || c.kind() == MEDIAN || c.kind() == ISLAND;
            if (!bridge) {
                for (int y = g + 1; y < roadY; y++) set(x, y, z, "minecraft:stone");
                if (grass) set(x, roadY - 1, z, "minecraft:dirt");
            } else {
                set(x, roadY - 1, z, "minecraft:stone_bricks");
                if ((c.flags() & FLAG_PILLAR) != 0)
                    for (int y = g + 1; y < roadY - 1; y++) set(x, y, z, "minecraft:stone_bricks");
            }
            String top = switch (c.kind()) {
                case PAVEMENT, PLAZA -> "minecraft:smooth_stone";
                case YARD -> paving(x, z);
                case KERB, PLAZA_EDGE, ISLAND_KERB -> "minecraft:polished_andesite";
                case DASH, ZEBRA -> "minecraft:white_concrete";
                case VERGE, MEDIAN, ISLAND -> bridge ? "minecraft:moss_block" : "minecraft:grass_block";
                default -> "minecraft:gray_concrete";
            };
            set(x, roadY, z, top);
            for (int y = roadY + 1; y <= roadY + 8; y++) {
                Block b = world.getBlockAt(x, y, z);
                if (!b.getType().isAir()) b.setBlockData(bd("minecraft:air"), false);
            }
            if (c.kind() == BARRIER) set(x, roadY + 1, z, "minecraft:andesite_wall");
            if (bridge && (c.flags() & FLAG_RAIL) != 0 && c.kind() <= KERB) set(x, roadY + 1, z, "minecraft:stone_brick_wall");
        }
        for (Feature f : w.features) feature(f);
    }

    private static String paving(int x, int z) {
        return Math.floorMod(x, 6) == 0 || Math.floorMod(z, 6) == 0 ? "minecraft:polished_andesite" : "minecraft:smooth_stone";
    }

    private static boolean earth(Material m) {
        return m == Material.GRASS_BLOCK || m == Material.DIRT || m == Material.COARSE_DIRT || m == Material.PODZOL
                || m == Material.ROOTED_DIRT || m == Material.MOSS_BLOCK || m == Material.DIRT_PATH;
    }

    private static boolean plant(Material m) {
        return m.isAir() || Tag.REPLACEABLE.isTagged(m) || Tag.FLOWERS.isTagged(m);
    }

    /** Paves a column of open ground at street level: grass a block above the street is taken down to it. Only grass
     *  and earth are touched (not a building's floor, water or a tree's roots). */
    private void pave(int x, int z) {
        Material t0 = world.getBlockAt(x, roadY, z).getType(), t1 = world.getBlockAt(x, roadY + 1, z).getType();
        int clearFrom;
        if (earth(t1) && (earth(t0) || t0 == Material.STONE)) {
            if (Tag.LOGS.isTagged(world.getBlockAt(x, roadY + 2, z).getType())) return; // a tree stands here
            set(x, roadY + 1, z, "minecraft:air");
            clearFrom = roadY + 2;
        } else if (earth(t0) && plant(t1)) {
            clearFrom = roadY + 1;
        } else return;
        set(x, roadY, z, paving(x, z));
        for (int y = clearFrom; y <= clearFrom + 1; y++) {
            Block b = world.getBlockAt(x, y, z);
            if (!b.getType().isAir() && plant(b.getType())) b.setBlockData(bd("minecraft:air"), false);
        }
    }

    /** An old street column with nothing new on it: grass, nothing standing on it; an old bridge deck goes. */
    private void clear(int x, int z, int sea) {
        Material below = world.getBlockAt(x, roadY - 1, z).getType();
        for (int y = roadY + 1; y <= roadY + 8; y++) {
            Block b = world.getBlockAt(x, y, z);
            if (!b.getType().isAir()) b.setBlockData(bd("minecraft:air"), false);
        }
        if (below == Material.STONE_BRICKS) { // a bridge: the deck, its railing and pillars
            set(x, roadY, z, "minecraft:air");
            for (int y = roadY - 1; y > roadY - 40 && world.getBlockAt(x, y, z).getType() == Material.STONE_BRICKS; y--)
                set(x, y, z, y <= sea ? "minecraft:water" : "minecraft:air");
            return;
        }
        Material top = world.getBlockAt(x, roadY, z).getType();
        if (top == Material.WATER || (top.isAir() && (below.isAir() || below == Material.WATER))) return;
        set(x, roadY, z, "minecraft:grass_block"); // (where an old building stood, its floor has gone: grass again)
        if (below == Material.STONE || below.isAir()) set(x, roadY - 1, z, "minecraft:dirt");
    }

    private void feature(Feature f) {
        int x = f.x(), z = f.z(), y = roadY + 1;
        switch (f.what()) {
            case "lamp" -> {
                for (int i = 0; i < 3; i++) set(x, y + i, z, "minecraft:dark_oak_fence");
                set(x, y + 3, z, "minecraft:lantern[hanging=false,waterlogged=false]");
            }
            case "hlamp" -> {
                for (int i = 0; i < 5; i++) set(x, y + i, z, "minecraft:andesite_wall");
                set(x, y + 5, z, "minecraft:lantern[hanging=false,waterlogged=false]");
            }
            case "rail" -> set(x, y, z, "minecraft:stone_brick_wall");
            case "palm" -> palm(x, y, z);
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
                        if (a == 3) set(x + dx, y, z + dz, "minecraft:stone_brick_slab[type=bottom,waterlogged=false]");
                        else {
                            set(x + dx, roadY - 1, z + dz, "minecraft:stone_bricks");
                            set(x + dx, roadY, z + dz, "minecraft:water");
                        }
                    }
                set(x, roadY, z, "minecraft:chiseled_stone_bricks");
                set(x, y, z, "minecraft:chiseled_stone_bricks");
                set(x, y + 1, z, "minecraft:sea_lantern");
            }
            default -> {}
        }
    }

    /** A palm: a jungle-log trunk 5 to 7 tall and a crown of fronds drooping at the ends. */
    private void palm(int x, int y, int z) {
        String log = "minecraft:jungle_log[axis=y]", leaf = "minecraft:jungle_leaves[distance=7,persistent=true,waterlogged=false]";
        int h = 5 + Math.floorMod(x * 31 + z * 17, 3);
        for (int i = 0; i < h; i++) set(x, y + i, z, log);
        int top = y + h;
        set(x, top, z, leaf);
        set(x, top + 1, z, leaf);
        for (int[] d : new int[][]{{1, 0}, {-1, 0}, {0, 1}, {0, -1}}) {
            set(x + d[0], top, z + d[1], leaf);
            set(x + 2 * d[0], top, z + 2 * d[1], leaf);
            set(x + 3 * d[0], top - 1, z + 3 * d[1], leaf);
        }
        for (int[] d : new int[][]{{1, 1}, {-1, 1}, {1, -1}, {-1, -1}}) {
            set(x + d[0], top, z + d[1], leaf);
            set(x + 2 * d[0], top - 1, z + 2 * d[1], leaf);
        }
    }

    private void finish() {
        running = false;
        // the NPC road network: a point at every bend, one-way links round the roundabouts
        Roads.Graph g = plugin.roads.graph(world);
        g.nodes.clear();
        g.edges.clear();
        g.nextId = 1;
        g.out = null;
        Map<String, Integer> ids = new HashMap<>();
        Set<String> linked = new HashSet<>();
        for (CityPlan.Street s : city.plan.streets) {
            int prev = -1;
            for (double[] pt : s.pts) {
                String k = nodeKey(pt[0], pt[1]);
                Integer id = ids.get(k);
                if (id == null) {
                    Roads.Node node = new Roads.Node();
                    node.id = g.nextId++;
                    node.x = pt[0] + 0.5;
                    node.y = roadY + 1;
                    node.z = pt[1] + 0.5;
                    Junction j = junctions.get(k);
                    if (j != null && j.real() && !j.ring) node.box = j.maxHalf + 1.5;
                    g.nodes.put(node.id, node);
                    id = node.id;
                    ids.put(k, id);
                }
                if (prev >= 0 && prev != id && linked.add(Math.min(prev, id) + ":" + Math.max(prev, id))) {
                    Roads.Edge e = new Roads.Edge();
                    e.a = prev;
                    e.b = id;
                    e.oneway = s.oneway;
                    e.speed = s.speed;
                    e.lane = s.oneway ? 0 : s.lane;
                    e.ring = s.ring;
                    g.edges.add(e);
                }
                prev = id;
            }
        }
        g.rebuild();
        plugin.roads.save();
        // lots from the plan (earlier plan lots are replaced; buildings stay)
        int lots = plugin.lots.replacePlanLots(world, city.plan.lots, roadY);
        // spawn
        CityPlan.Built b = new CityPlan.Built();
        b.world = world.getName();
        b.roadY = roadY;
        b.format = city.plan.format;
        city.built = b;
        city.live = city.plan;
        city.saveBuilt();
        var sp = city.spawn();
        world.setSpawnLocation(sp);
        world.setGameRule(org.bukkit.GameRule.SPAWN_RADIUS, 0);
        String msg = "Streets built: " + g.nodes.size() + " road points for NPC traffic, " + city.plan.roundabouts.size() + " roundabouts, "
                + lots + " lots, spawn at the plaza. Next: /design generate [type] [how many] fills the lots nearest the plaza.";
        plugin.getLogger().info(msg);
        if (who != null) plugin.tell(who, msg);
    }
}
