package net.moddedrealms.city;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.Player;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.util.Transformation;
import org.joml.Quaternionf;
import org.joml.Vector3f;

/**
 * Traffic lights (1.19) at the big junctions: every point of the road network where signals.min-roads or more roads
 * meet (not roundabouts), plus signals.add-points, less signals.skip-points. The roads into a junction are split in
 * two by direction; each pair has green, amber, then red while the other pair goes (with a moment of all red between).
 * NPC cars, buses and the autopilot stop at red (Traffic.drive), and at amber if there is room to stop. A player who
 * drives over the line on red where the police can see gets pulled over for a ticket (Police.minor).
 *
 * Each road in gets a post on the pavement at its stop line (an arm over the road where the road is wide) and a
 * pedestrian signal beside it, facing across the road: walk while that road has red. Drawn while players are near.
 */
final class Signals {

    static final String KIND = "signal";

    static final class Approach {
        final Roads.Lane in;
        final int group;
        double px, pz, qx, qz; // the post, and the pedestrian signal
        float yaw, pedYaw;
        boolean arm;
        ItemDisplay light, ped;
        String shown, pedShown;

        Approach(Roads.Lane in, int group) {
            this.in = in;
            this.group = group;
        }
    }

    static final class Junction {
        int node;
        int offset;
        double x, y, z;
        final List<Approach> roads = new ArrayList<>();
    }

    private final CityPlugin plugin;
    private Object builtFor; // the graph's lane table the junctions were found from (a new one after any road edit)
    private String builtWorld;
    final Map<Integer, Junction> junctions = new HashMap<>();
    private final Map<String, Approach> byLane = new HashMap<>(); // "from>to" -> the signal on that road in
    private final Map<UUID, double[]> crossing = new HashMap<>(); // player -> {node, gap to the line last check}

    Signals(CityPlugin plugin) {
        this.plugin = plugin;
    }

    boolean enabled() {
        return plugin.getConfig().getBoolean("signals.enabled", true);
    }

    private int ticks(String key, double def) {
        return (int) Math.round(plugin.getConfig().getDouble("signals." + key, def) * 20);
    }

    private static String key(Roads.Lane l) {
        return l.from.id + ">" + l.to.id;
    }

    // ---------------------------------------------------------------------------------------------- the cycle

    /** "green", "amber" or "red" for a road into a junction with lights; null if it has none. */
    String state(Roads.Lane in) {
        if (!enabled() || in == null) return null;
        Approach a = byLane.get(key(in));
        if (a == null) return null;
        Junction j = junctions.get(in.to.id);
        return phase(j, a.group);
    }

    private String phase(Junction j, int group) {
        int g = ticks("green-seconds", 14), am = ticks("amber-seconds", 3), r = ticks("all-red-seconds", 1.5);
        int half = g + am + r, t = Math.floorMod(plugin.ticks() + j.offset - group * half, 2 * half);
        return t < g ? "green" : t < g + am ? "amber" : "red";
    }

    /** How long a road's light has been red (ticks), 0 if it isn't. */
    private int redFor(Junction j, int group) {
        int g = ticks("green-seconds", 14), am = ticks("amber-seconds", 3), r = ticks("all-red-seconds", 1.5);
        int half = g + am + r, t = Math.floorMod(plugin.ticks() + j.offset - group * half, 2 * half);
        return t < g + am ? 0 : t - g - am;
    }

    /** Should a car `gap` blocks short of the stop line, going at `v`, wait there? Red: yes, unless it is already over
     *  the line. Amber: if it can stop in time. */
    boolean stopFor(Roads.Lane in, double gap, double v) {
        String s = state(in);
        if (s == null || s.equals("green")) return false;
        if (s.equals("amber")) return gap > v * 10 + 1;
        return gap > -1.5;
    }

    // ---------------------------------------------------------------------------------------------- finding them

    private void build(World w, Roads.Graph g) {
        clear();
        junctions.clear();
        byLane.clear();
        builtFor = g.out;
        builtWorld = w.getName();
        int min = plugin.getConfig().getInt("signals.min-roads", 4);
        Set<Integer> add = new HashSet<>(plugin.getConfig().getIntegerList("signals.add-points"));
        Set<Integer> skip = new HashSet<>(plugin.getConfig().getIntegerList("signals.skip-points"));
        for (Roads.Node n : g.nodes.values()) {
            if (skip.contains(n.id) || g.ringNode(n.id) || g.degree(n.id) < 3 || g.degree(n.id) < min && !add.contains(n.id)) continue;
            List<Roads.Lane> in = g.into(n.id);
            if (in.size() < 2) continue;
            Junction j = new Junction();
            j.node = n.id;
            j.x = n.x;
            j.y = n.y;
            j.z = n.z;
            j.offset = Math.floorMod(n.id * 7919, 600);
            Roads.Lane ref = in.getFirst();
            boolean two = false;
            for (Roads.Lane l : in) {
                int group = Math.abs(l.dx * ref.dx + l.dz * ref.dz) > 0.5 ? 0 : 1;
                two |= group == 1;
                Approach a = new Approach(l, group);
                place(w, a, plugin.traffic.box(n));
                j.roads.add(a);
            }
            if (!two) continue; // every road runs the same way: nothing to take turns
            junctions.put(n.id, j);
            for (Approach a : j.roads) byLane.put(key(a.in), a);
        }
        plugin.getLogger().info("Traffic lights at " + junctions.size() + " junctions");
    }

    /** The post on the pavement to the right of the stop line, and the pedestrian signal a step back from it. */
    private void place(World w, Approach a, double box) {
        Roads.Lane l = a.in;
        double back = box + 1;
        double lx = l.bx - l.dx * back, lz = l.bz - l.dz * back, ly = l.to.y;
        double kerb = Buses.pavement(w, l, lx, ly + 1, lz);
        a.arm = kerb >= 3;
        a.px = lx - l.dz * (kerb + 0.3);
        a.pz = lz + l.dx * (kerb + 0.3);
        a.yaw = (float) l.yaw(); // facing the traffic coming (local +Z), yaw + 180 as the art wants
        a.qx = a.px - l.dx * 1.2;
        a.qz = a.pz - l.dz * 1.2;
        double fx = l.dz, fz = -l.dx; // across the road, towards people waiting on the other side
        a.pedYaw = (float) (Math.toDegrees(Math.atan2(-fx, fz)) + 180);
    }

    // ---------------------------------------------------------------------------------------------- every 2 ticks

    void tick(int now) {
        World w = plugin.city.world();
        if (w == null) return;
        Roads.Graph g = plugin.roads.graphIfAny(w);
        if (!enabled() || g == null) {
            if (!junctions.isEmpty()) {
                clear();
                junctions.clear();
                byLane.clear();
                builtFor = null;
            }
            return;
        }
        if (g.out == null) g.rebuild();
        if (builtFor != g.out || !w.getName().equals(builtWorld)) build(w, g);
        if (now % 10 == 0) draw(w, now);
        if (now % 4 == 0) redLights(w, g, now);
    }

    private void draw(World w, int now) {
        double range = plugin.getConfig().getDouble("signals.draw-distance", 96);
        for (Junction j : junctions.values()) {
            boolean near = plugin.cars.nearestPlayer(w, j.x, j.z) < range && w.isChunkLoaded((int) Math.floor(j.x) >> 4, (int) Math.floor(j.z) >> 4);
            for (Approach a : j.roads) {
                if (!near) {
                    remove(a);
                    continue;
                }
                String state = phase(j, a.group), ped = state.equals("red") && redFor(j, a.group) > 10 ? "walk" : "stop";
                String model = (a.arm ? "traffic_light_arm_" : "traffic_light_") + state;
                if (a.light == null || !a.light.isValid()) {
                    a.light = post(w, a.px, a.pz, j.y, a.yaw, model);
                    a.shown = model;
                } else if (!model.equals(a.shown)) {
                    a.light.setItemStack(Furniture.modelItem(model));
                    a.shown = model;
                }
                if (a.ped == null || !a.ped.isValid()) {
                    a.ped = post(w, a.qx, a.qz, j.y, a.pedYaw, "ped_signal_" + ped);
                    a.pedShown = ped;
                } else if (!ped.equals(a.pedShown)) {
                    a.ped.setItemStack(Furniture.modelItem("ped_signal_" + ped));
                    a.pedShown = ped;
                }
            }
        }
    }

    private ItemDisplay post(World w, double x, double z, double y, float yaw, String model) {
        double gy = Car.groundAt(w, x, z, y + 3);
        ItemDisplay d = Furniture.display(new Location(w, x, gy, z, yaw, 0), model, 2, false, 0);
        d.setTransformation(new Transformation(new Vector3f(0, 3, 0), new Quaternionf(), new Vector3f(2), new Quaternionf()));
        d.setViewRange(1.2f);
        d.getPersistentDataContainer().set(plugin.kKind, PersistentDataType.STRING, KIND);
        return d;
    }

    private static void remove(Approach a) {
        if (a.light != null) a.light.remove();
        if (a.ped != null) a.ped.remove();
        a.light = a.ped = null;
        a.shown = a.pedShown = null;
    }

    void clear() {
        for (Junction j : junctions.values()) for (Approach a : j.roads) remove(a);
    }

    // ---------------------------------------------------------------------------------------------- running a red

    /** A player at the wheel who crosses a stop line on red (red for a second or more) in sight of the police. */
    private void redLights(World w, Roads.Graph g, int now) {
        for (Player p : w.getPlayers()) {
            Car c = plugin.jobs.driving(p);
            if (c == null || c.autopilot || c.service != null || c.npc) {
                crossing.remove(p.getUniqueId());
                continue;
            }
            Roads.Lane l = plugin.traffic.laneNear(g, c.x, c.z, c.yaw, 5);
            Approach a = l == null ? null : byLane.get(key(l));
            if (a == null) {
                crossing.remove(p.getUniqueId());
                continue;
            }
            Junction j = junctions.get(l.to.id);
            double box = plugin.traffic.box(l.to);
            double gap = (1 - l.progress(c.x, c.z)) * l.length - box - c.halfLength(plugin.catalog);
            double[] was = crossing.put(p.getUniqueId(), new double[]{j.node, gap});
            if (was == null || was[0] != j.node || was[1] <= 0 || gap > 0) continue;
            if (redFor(j, a.group) < 20 || Math.abs(c.speed) < 0.05) continue;
            plugin.getLogger().info("Red light: " + p.getName() + " at junction " + j.node);
            if (plugin.police.policeNear(p.getLocation(), plugin.getConfig().getDouble("signals.seen-distance", 40)))
                plugin.police.minor(p, c, "running a red light", plugin.getConfig().getLong("police.fines.red-light", 200),
                        plugin.getConfig().getInt("police.points.red-light", 3), false);
        }
        crossing.keySet().removeIf(id -> plugin.getServer().getPlayer(id) == null);
    }
}
