package net.moddedrealms.city;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import java.io.File;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.kyori.adventure.bossbar.BossBar;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Player;

/**
 * The city's street plan (made by city-map/streets.py): streets, districts, lots and the spawn plaza. Once it has
 * been built in a world (/city build), every player there gets a bar at the top of the screen saying where they are
 * (district and street) and which way the plaza is.
 */
final class CityPlan {

    /**
     * A street between two junctions: a line of points (x, z on block centres) any direction. Kinds: street,
     * avenue, boulevard (planted median), highway (barrier, two lanes each way) and ring (a roundabout's one-way
     * carriageway). Plan 1 streets were straight lines from a to b, read into points.
     */
    static final class Street {
        String name, kind;
        boolean avenue; // plan 1
        int[] a, b;     // plan 1
        int half;
        double lane, speed;
        boolean oneway;
        int ring;
        double[][] pts;
        transient double minX, minZ, maxX, maxZ;

        boolean isRing() {
            return ring > 0;
        }

        /** Distance from (x, z) (block centres) to the street's middle line. */
        double distance(double x, double z) {
            double best = 1e18;
            for (int i = 0; i + 1 < pts.length; i++) best = Math.min(best, segDist(x, z, pts[i], pts[i + 1]));
            return best;
        }
    }

    static double segDist(double x, double z, double[] p, double[] q) {
        double dx = q[0] - p[0], dz = q[1] - p[1], l2 = dx * dx + dz * dz;
        double t = l2 == 0 ? 0 : Math.max(0, Math.min(1, ((x - p[0]) * dx + (z - p[1]) * dz) / l2));
        return Math.hypot(x - p[0] - dx * t, z - p[1] - dz * t);
    }

    /** A roundabout: the ring's middle line is r from (x, z); the island is inside it. */
    static final class Roundabout {
        String name;
        double x, z;
        int r;
    }

    static final class Lot {
        int x, z, sx, sz, front;
        String type, district;
    }

    static final class Grid {
        int x, z, cell;
        List<String> rows;
    }

    static final class Plan {
        int format;
        int street_half, avenue_half; // plan 1
        double[] spawn;
        int[] plaza;
        List<int[]> promenade; // x, z0, z1: paving from the plaza down to the river
        List<String> districts;
        Grid district_grid;
        List<Street> streets;
        List<Roundabout> roundabouts;
        List<Lot> lots;

        /** Plan 1 into the plan 2 shape (lines of points with kinds), and the bounds of every street. */
        Plan normalise() {
            if (streets == null) streets = new java.util.ArrayList<>();
            if (roundabouts == null) roundabouts = new java.util.ArrayList<>();
            if (promenade == null) promenade = new java.util.ArrayList<>();
            if (lots == null) lots = new java.util.ArrayList<>();
            for (Street s : streets) {
                if (s.pts == null) {
                    s.pts = new double[][]{{s.a[0], s.a[1]}, {s.b[0], s.b[1]}};
                    s.kind = s.avenue ? "avenue" : "street";
                    s.half = s.avenue ? (avenue_half > 0 ? avenue_half : 6) : (street_half > 0 ? street_half : 5);
                    s.lane = Roads.LANE_OFFSET;
                    s.speed = s.avenue ? 0.6 : 0;
                }
                if (s.kind == null) s.kind = "street";
                s.minX = s.minZ = 1e18;
                s.maxX = s.maxZ = -1e18;
                for (double[] p : s.pts) {
                    s.minX = Math.min(s.minX, p[0]);
                    s.maxX = Math.max(s.maxX, p[0]);
                    s.minZ = Math.min(s.minZ, p[1]);
                    s.maxZ = Math.max(s.maxZ, p[1]);
                }
            }
            return this;
        }
    }

    /** Where the plan was built. */
    static final class Built {
        String world;
        int roadY;
        int format; // the plan format the streets were built from (0: before 1.4, plan 1)
    }

    private final CityPlugin plugin;
    final Plan plan;
    /** The plan the world's streets were built from: until /city rebuild, an older one than the plugin carries, so the
     *  bar names the streets that are really there. */
    Plan live;
    Built built;
    private final File builtFile;
    private final Gson gson = new GsonBuilder().setPrettyPrinting().create();
    private final Map<UUID, BossBar> bars = new HashMap<>();
    private final Map<UUID, String> shown = new HashMap<>();
    /** A player's GPS: where the arrow on their bar points instead of the plaza (set by jobs and the phone). */
    record Target(String label, double x, double y, double z) {}
    final Map<UUID, Target> gps = new HashMap<>();

    CityPlan(CityPlugin plugin) {
        this.plugin = plugin;
        Plan p = null;
        try {
            File own = new File(plugin.getDataFolder(), "city-plan.json");
            if (own.exists()) p = gson.fromJson(Files.readString(own.toPath()), Plan.class);
            else {
                var in = plugin.getResource("city/plan.json");
                if (in != null) p = gson.fromJson(new InputStreamReader(in, StandardCharsets.UTF_8), Plan.class);
            }
        } catch (Exception e) {
            plugin.getLogger().warning("Can't read the city plan: " + e.getMessage());
        }
        plan = p == null ? null : p.normalise();
        builtFile = new File(plugin.getDataFolder(), "city.json");
        if (builtFile.exists()) try {
            built = gson.fromJson(Files.readString(builtFile.toPath()), Built.class);
        } catch (Exception e) {
            plugin.getLogger().warning("Can't read city.json: " + e.getMessage());
        }
        live = plan;
        if (built != null && plan != null && built.format < plan.format) {
            Plan old = resourcePlan("city/plan-" + Math.max(1, built.format) + ".json");
            if (old != null) {
                live = old;
                plugin.getLogger().info("The streets in " + built.world + " are from an older plan: /city rebuild changes them to this one ("
                        + plan.streets.size() + " street pieces, " + plan.roundabouts.size() + " roundabouts, " + plan.lots.size() + " lots).");
            }
        }
    }

    void saveBuilt() {
        try {
            Files.writeString(builtFile.toPath(), gson.toJson(built), StandardCharsets.UTF_8);
        } catch (Exception e) {
            plugin.getLogger().warning("Can't save city.json: " + e.getMessage());
        }
    }

    int half(Street s) {
        return s.half;
    }

    /** A plan shipped in the jar (an older one, to clear its streets away when the new plan is built). */
    Plan resourcePlan(String path) {
        try (var in = plugin.getResource(path)) {
            if (in == null) return null;
            return gson.fromJson(new InputStreamReader(in, StandardCharsets.UTF_8), Plan.class).normalise();
        } catch (Exception e) {
            plugin.getLogger().warning("Can't read " + path + ": " + e.getMessage());
            return null;
        }
    }

    World world() {
        return built == null ? null : plugin.getServer().getWorld(built.world);
    }

    Location spawn() {
        World w = world();
        if (w == null) return null;
        return new Location(w, live.spawn[0], built.roadY + 1, live.spawn[1], (float) live.spawn[2], 0);
    }

    String district(double x, double z) {
        if (live == null) return null;
        Grid g = live.district_grid;
        int i = (int) Math.floor((x - g.x) / g.cell), j = (int) Math.floor((z - g.z) / g.cell);
        if (j < 0 || j >= g.rows.size() || i < 0 || i >= g.rows.get(j).length()) return null;
        char c = g.rows.get(j).charAt(i);
        return c == '.' ? null : live.districts.get(c - '0');
    }

    /** The street a point is on (or beside, on its pavement), or null. A roundabout counts as a street. */
    Street streetAt(double x, double z) {
        if (live == null) return null;
        double bx = x - 0.5, bz = z - 0.5; // block centres are whole numbers in the plan
        for (Roundabout r : live.roundabouts) {
            if (Math.hypot(bx - r.x, bz - r.z) <= r.r + 7) {
                Street s = new Street();
                s.name = r.name;
                s.kind = "ring";
                return s;
            }
        }
        Street best = null;
        double bestD = 1e9;
        for (Street s : live.streets) {
            int h = s.half + 1;
            if (bx < s.minX - h || bx > s.maxX + h || bz < s.minZ - h || bz > s.maxZ + h) continue;
            double d = s.distance(bx, bz);
            if (d <= h && d < bestD) {
                bestD = d;
                best = s;
            }
        }
        return best;
    }

    // ---------------------------------------------------------------------------------------------- where am I

    private static final String[] ARROWS = {"↑", "↗", "→", "↘", "↓", "↙", "←", "↖"};

    static BossBar.Color colour(String district) {
        if (district == null) return BossBar.Color.WHITE;
        return switch (district) {
            case "Downtown" -> BossBar.Color.RED;
            case "The Docks" -> BossBar.Color.BLUE;
            case "Old Town" -> BossBar.Color.YELLOW;
            case "Neon Beach" -> BossBar.Color.PINK;
            case "Palm Heights" -> BossBar.Color.GREEN;
            case "Vista Hills" -> BossBar.Color.PURPLE;
            default -> BossBar.Color.WHITE;
        };
    }

    String where(Location l) {
        return where(l, null);
    }

    /** "District · Street | Plaza ↗ 210 m", or with a GPS target "District · Street | Pick up: ... ↗ 120 m". */
    String where(Location l, Target t) {
        String d = district(l.getX(), l.getZ());
        Street s = streetAt(l.getX(), l.getZ());
        Location sp = spawn();
        StringBuilder sb = new StringBuilder(d == null ? "Outside the city" : d);
        if (s != null) sb.append("  ·  ").append(s.name);
        if (t != null) {
            double dx = t.x() - l.getX(), dz = t.z() - l.getZ(), dist = Math.hypot(dx, dz);
            sb.append("   |   ").append(t.label());
            if (dist > 6) sb.append(' ').append(arrow(l, dx, dz)).append(' ').append(Math.round(dist)).append(" m");
            else sb.append("  (here)");
        } else if (sp != null) {
            double dx = sp.getX() - l.getX(), dz = sp.getZ() - l.getZ(), dist = Math.hypot(dx, dz);
            if (dist > 12) {
                sb.append("   |   Plaza ").append(arrow(l, dx, dz)).append(' ').append(Math.round(dist)).append(" m");
            } else sb.append("   |   City Plaza");
        }
        return sb.toString();
    }

    /** An arrow from where someone looks towards (dx, dz). */
    static String arrow(Location l, double dx, double dz) {
        double to = Math.toDegrees(Math.atan2(-dx, dz)); // Minecraft yaw towards the target
        double rel = ((to - l.getYaw()) % 360 + 360 + 22.5) % 360;
        return ARROWS[(int) (rel / 45) % 8];
    }

    /** Every 10 ticks: the bar for each player in the city's world. */
    void tick() {
        World w = world();
        for (Player p : plugin.getServer().getOnlinePlayers()) {
            BossBar bar = bars.get(p.getUniqueId());
            if (w == null || p.getWorld() != w) {
                if (bar != null) {
                    p.hideBossBar(bar);
                    bars.remove(p.getUniqueId());
                    shown.remove(p.getUniqueId());
                }
                continue;
            }
            Target t = gps.get(p.getUniqueId());
            Component nav = plugin.navigation.bar(p, t); // Phone 2: turn by turn
            String text = nav != null ? net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText().serialize(nav) : where(p.getLocation(), t);
            Component name = nav != null ? nav : Component.text(text, NamedTextColor.WHITE);
            if (t != null) beacon(p, t);
            if (bar == null) {
                bar = BossBar.bossBar(name, 1f, colour(district(p.getX(), p.getZ())), BossBar.Overlay.PROGRESS);
                bars.put(p.getUniqueId(), bar);
                p.showBossBar(bar);
            } else if (!text.equals(shown.get(p.getUniqueId()))) {
                bar.name(name);
                bar.color(colour(district(p.getX(), p.getZ())));
            }
            shown.put(p.getUniqueId(), text);
        }
        bars.keySet().removeIf(id -> plugin.getServer().getPlayer(id) == null);
        gps.keySet().removeIf(id -> plugin.getServer().getPlayer(id) == null);
    }

    /** A column of sparks over a GPS target, seen only by that player, once they are close enough to look for it. */
    private void beacon(Player p, Target t) {
        double d = Math.hypot(t.x() - p.getX(), t.z() - p.getZ());
        if (d > 96 || d < 2) return;
        for (double y = 0; y < 12; y += 0.75)
            p.spawnParticle(org.bukkit.Particle.END_ROD, t.x(), t.y() + y, t.z(), 1, 0.08, 0.1, 0.08, 0.0);
    }
}
