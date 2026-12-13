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

    static final class Street {
        String name;
        boolean avenue;
        int[] a, b;

        boolean vertical() {
            return a[0] == b[0];
        }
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
        int street_half, avenue_half;
        double[] spawn;
        int[] plaza;
        List<String> districts;
        Grid district_grid;
        List<Street> streets;
        List<Lot> lots;
    }

    /** Where the plan was built. */
    static final class Built {
        String world;
        int roadY;
    }

    private final CityPlugin plugin;
    final Plan plan;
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
        plan = p;
        builtFile = new File(plugin.getDataFolder(), "city.json");
        if (builtFile.exists()) try {
            built = gson.fromJson(Files.readString(builtFile.toPath()), Built.class);
        } catch (Exception e) {
            plugin.getLogger().warning("Can't read city.json: " + e.getMessage());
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
        return s.avenue ? plan.avenue_half : plan.street_half;
    }

    World world() {
        return built == null ? null : plugin.getServer().getWorld(built.world);
    }

    Location spawn() {
        World w = world();
        if (w == null) return null;
        return new Location(w, plan.spawn[0], built.roadY + 1, plan.spawn[1], (float) plan.spawn[2], 0);
    }

    String district(double x, double z) {
        if (plan == null) return null;
        Grid g = plan.district_grid;
        int i = (int) Math.floor((x - g.x) / g.cell), j = (int) Math.floor((z - g.z) / g.cell);
        if (j < 0 || j >= g.rows.size() || i < 0 || i >= g.rows.get(j).length()) return null;
        char c = g.rows.get(j).charAt(i);
        return c == '.' ? null : plan.districts.get(c - '0');
    }

    /** The street a point is on (or beside, on its pavement), or null. */
    Street streetAt(double x, double z) {
        if (plan == null) return null;
        Street best = null;
        double bestD = 1e9;
        for (Street s : plan.streets) {
            int h = half(s) + 1;
            double lateral, along, lo, hi;
            if (s.vertical()) {
                lateral = Math.abs(x - (s.a[0] + 0.5));
                along = z;
                lo = Math.min(s.a[1], s.b[1]) - h;
                hi = Math.max(s.a[1], s.b[1]) + h + 1;
            } else {
                lateral = Math.abs(z - (s.a[1] + 0.5));
                along = x;
                lo = Math.min(s.a[0], s.b[0]) - h;
                hi = Math.max(s.a[0], s.b[0]) + h + 1;
            }
            if (lateral <= h && along >= lo && along <= hi && lateral < bestD) {
                bestD = lateral;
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
            String text = where(p.getLocation(), t);
            if (t != null) beacon(p, t);
            if (bar == null) {
                bar = BossBar.bossBar(Component.text(text, NamedTextColor.WHITE), 1f, colour(district(p.getX(), p.getZ())), BossBar.Overlay.PROGRESS);
                bars.put(p.getUniqueId(), bar);
                p.showBossBar(bar);
            } else if (!text.equals(shown.get(p.getUniqueId()))) {
                bar.name(Component.text(text, NamedTextColor.WHITE));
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
