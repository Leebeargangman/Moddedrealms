package net.moddedrealms.city;

import io.papermc.paper.datacomponent.item.ResolvableProfile;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Mannequin;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.profile.PlayerTextures;

/**
 * People on the pavements. Near players, NPCs walk along the pavement beside the roads of the traffic network,
 * turn at junctions and cross the road there (looking out for moving cars first; NPC cars stop for them). They
 * aren't kept: they come and go round the players (pedestrians.max in all, pedestrians.per-player near each).
 * Right-click one and they say hello.
 *
 * The pavement is found from the blocks: from the middle of the road, step sideways until the ground stops being
 * road (grey, black, white or yellow concrete), then one block on. Roads with no pavement (the highway, bridges,
 * roundabouts) are left alone.
 */
final class Pedestrians implements Listener {

    static final String KIND = "pedestrian";
    private static final Set<Material> ROAD = Set.of(Material.GRAY_CONCRETE, Material.BLACK_CONCRETE, Material.WHITE_CONCRETE,
            Material.YELLOW_CONCRETE, Material.GRAY_CONCRETE_POWDER, Material.BLACK_CONCRETE_POWDER, Material.LIGHT_GRAY_CONCRETE);
    private static final String[] HELLO = {"Lovely day, isn't it?", "Have you tried the new café downtown?", "Mind the traffic!",
            "I'm off to the shops.", "Taxis are quick if you call one with your phone.", "Busy streets today.",
            "Have you seen the sea front? Beautiful.", "I'm late for work!", "Hi there!", "The driving school is in your phone, you know."};

    private static final class Walker {
        Mannequin m;
        Roads.Edge edge;
        Roads.Node from, to;
        int side;              // +1: the right-hand pavement facing from -> to, -1: the left
        double x, y, z, speed;
        final List<double[]> way = new ArrayList<>();
        int pause;
    }

    private final CityPlugin plugin;
    private final Random random = new Random();
    private final List<Walker> walkers = new ArrayList<>();
    /** Pavement offset from the middle of each road, per side (+1 / -1); NaN = no pavement. */
    private final Map<Roads.Edge, double[]> pavement = new HashMap<>();

    Pedestrians(CityPlugin plugin) {
        this.plugin = plugin;
    }

    static boolean is(CityPlugin plugin, Entity e) {
        return KIND.equals(e.getPersistentDataContainer().get(plugin.kKind, PersistentDataType.STRING));
    }

    int count() {
        return walkers.size();
    }

    private boolean enabled() {
        return plugin.getConfig().getBoolean("pedestrians.enabled", true);
    }

    /** Every tick. */
    void tick(int now) {
        if (now % 20 == 0) manage();
        for (Walker k : new ArrayList<>(walkers)) step(k);
    }

    // ---------------------------------------------------------------------------------------------- coming and going

    private void manage() {
        // gone ones, and ones nobody is near
        for (Walker k : new ArrayList<>(walkers)) {
            World w = k.m.getWorld();
            if (!k.m.isValid() || plugin.cars.nearestPlayer(w, k.x, k.z) > 72) remove(k);
        }
        if (!enabled()) {
            for (Walker k : new ArrayList<>(walkers)) remove(k);
            return;
        }
        World w = plugin.city.world();
        Roads.Graph g = w == null ? null : plugin.roads.graphIfAny(w);
        if (g == null || w.getPlayers().isEmpty()) return;
        int max = plugin.getConfig().getInt("pedestrians.max", 24), per = plugin.getConfig().getInt("pedestrians.per-player", 8);
        for (Player p : w.getPlayers()) {
            if (walkers.size() >= max) return;
            if (p.getGameMode() == org.bukkit.GameMode.SPECTATOR) continue;
            int near = 0;
            for (Walker k : walkers) if (Math.hypot(k.x - p.getX(), k.z - p.getZ()) < 64) near++;
            if (near < per) spawn(w, g, p);
        }
    }

    private void spawn(World w, Roads.Graph g, Player p) {
        List<Roads.Edge> edges = new ArrayList<>();
        for (Roads.Edge e : g.edges) {
            Roads.Node a = g.nodes.get(e.a), b = g.nodes.get(e.b);
            if (a == null || b == null || !walkable(e)) continue;
            double mx = (a.x + b.x) / 2, mz = (a.z + b.z) / 2, half = Math.hypot(b.x - a.x, b.z - a.z) / 2;
            double d = Math.hypot(mx - p.getX(), mz - p.getZ());
            if (d - half < 52 && d + half > 14) edges.add(e);
        }
        if (edges.isEmpty()) return;
        for (int attempt = 0; attempt < 12; attempt++) {
            Roads.Edge e = edges.get(random.nextInt(edges.size()));
            Roads.Node a = g.nodes.get(e.a), b = g.nodes.get(e.b);
            double len = Math.hypot(b.x - a.x, b.z - a.z);
            if (len < 10) continue;
            double t = 0.2 + random.nextDouble() * 0.6;
            double mx = a.x + (b.x - a.x) * t, mz = a.z + (b.z - a.z) * t, d = Math.hypot(mx - p.getX(), mz - p.getZ());
            if (d < 14 || d > 52) continue;
            if (!w.isChunkLoaded((int) Math.floor(mx) >> 4, (int) Math.floor(mz) >> 4)) continue;
            int side = random.nextBoolean() ? 1 : -1;
            double off = offset(w, g, e, side);
            if (Double.isNaN(off)) continue;
            boolean forward = random.nextBoolean();
            Walker k = new Walker();
            k.edge = e;
            k.from = forward ? a : b;
            k.to = forward ? b : a;
            k.side = forward ? side : -side;
            double[] at = pavementPoint(k.from, k.to, k.side, off, forward ? t : 1 - t);
            k.x = at[0];
            k.z = at[1];
            k.y = Car.groundAt(w, k.x, k.z, a.y + 3);
            if (!standable(w, k.x, k.y, k.z)) continue;
            boolean crowded = false;
            for (Walker o : walkers) if (Math.hypot(o.x - k.x, o.z - k.z) < 3) crowded = true;
            if (crowded) continue;
            k.speed = 0.085 + random.nextDouble() * 0.05;
            plan(w, g, k, off, forward ? t : 1 - t);
            k.m = mannequin(w, k);
            walkers.add(k);
            return;
        }
    }

    private Mannequin mannequin(World w, Walker k) {
        String skin = Traffic.SKINS[random.nextInt(Traffic.SKINS.length)];
        boolean slim = random.nextBoolean();
        float yaw = (float) Math.toDegrees(Math.atan2(-(k.to.x - k.from.x), k.to.z - k.from.z));
        return w.spawn(new Location(w, k.x, k.y, k.z, yaw, 0), Mannequin.class, mm -> {
            mm.setProfile(ResolvableProfile.resolvableProfile().skinPatch(sp -> sp
                    .body(Key.key("minecraft", "entity/player/" + (slim ? "slim/" : "wide/") + skin))
                    .model(slim ? PlayerTextures.SkinModel.SLIM : PlayerTextures.SkinModel.CLASSIC)).build());
            mm.setDescription(null);
            mm.setImmovable(true);
            mm.setInvulnerable(true);
            mm.setSilent(true);
            mm.setPersistent(false);
            mm.setGravity(false);
            mm.getPersistentDataContainer().set(plugin.kKind, PersistentDataType.STRING, KIND);
        });
    }

    /** A walker within r blocks of l, or null. */
    Mannequin near(Location l, double r) {
        for (Walker k : walkers)
            if (k.m != null && k.m.isValid() && k.m.getWorld() == l.getWorld() && Math.hypot(k.x - l.getX(), k.z - l.getZ()) < r) return k.m;
        return null;
    }

    /** Stops walking this one about (they were hurt badly): the entity is left where it is. */
    void forget(Mannequin m) {
        walkers.removeIf(k -> k.m == m);
    }

        private void remove(Walker k) {
        walkers.remove(k);
        if (k.m != null) k.m.remove();
    }

    void clear() {
        for (Walker k : new ArrayList<>(walkers)) remove(k);
    }

    // ---------------------------------------------------------------------------------------------- the pavement

    private static boolean walkable(Roads.Edge e) {
        return e.ring == 0 && (e.speed == 0 || e.speed < 0.7);
    }

    /** How far from the middle of the road the pavement on one side is (NaN if there is none). */
    private double offset(World w, Roads.Graph g, Roads.Edge e, int side) {
        double[] v = pavement.computeIfAbsent(e, x -> new double[]{Double.NaN, Double.NaN, 0});
        int i = side > 0 ? 0 : 1;
        if (v[2] == 0) {
            v[0] = probe(w, g, e, 1);
            v[1] = probe(w, g, e, -1);
            v[2] = 1;
        }
        return v[i];
    }

    private double probe(World w, Roads.Graph g, Roads.Edge e, int side) {
        Roads.Node a = g.nodes.get(e.a), b = g.nodes.get(e.b);
        double len = Math.hypot(b.x - a.x, b.z - a.z);
        if (len < 6) return Double.NaN;
        double dx = (b.x - a.x) / len, dz = (b.z - a.z) / len, rx = -dz * side, rz = dx * side;
        int first = (int) Math.ceil((e.lane > 0 ? e.lane : Roads.LANE_OFFSET) + 1); // past the driving lane (and any middle strip)
        List<Double> found = new ArrayList<>();
        for (double t : new double[]{0.35, 0.5, 0.65}) {
            double cx = a.x + (b.x - a.x) * t, cz = a.z + (b.z - a.z) * t, cy = a.y + (b.y - a.y) * t;
            if (!w.isChunkLoaded((int) Math.floor(cx) >> 4, (int) Math.floor(cz) >> 4)) return Double.NaN;
            for (int k = first; k <= 16; k++) {
                double px = cx + rx * k, pz = cz + rz * k;
                Block top = top(w, px, cy, pz);
                if (top == null) break; // a drop (a bridge, the sea)
                if (ROAD.contains(top.getType())) continue;
                double off = k + 0.9;
                double sx = cx + rx * off, sz = cz + rz * off, sy = Car.groundAt(w, sx, sz, cy + 3);
                if (Math.abs(sy - cy) <= 2.2 && standable(w, sx, sy, sz)) found.add(off);
                break;
            }
        }
        if (found.size() < 2) return Double.NaN;
        found.sort(null);
        return found.get(found.size() / 2);
    }

    /** The highest solid block within 3 of road height, or null. */
    private static Block top(World w, double x, double y, double z) {
        int bx = (int) Math.floor(x), bz = (int) Math.floor(z);
        for (int by = (int) Math.floor(y) + 2; by >= (int) Math.floor(y) - 3; by--) {
            Block b = w.getBlockAt(bx, by, bz);
            if (b.getType().isSolid()) return b;
            if (b.isLiquid()) return null;
        }
        return null;
    }

    private static boolean standable(World w, double x, double y, double z) {
        Block feet = w.getBlockAt((int) Math.floor(x), (int) Math.floor(y + 0.05), (int) Math.floor(z));
        return feet.isPassable() && !feet.isLiquid() && feet.getRelative(0, 1, 0).isPassable();
    }

    /** A point `off` to one side of the line from -> to, `t` of the way along. */
    private static double[] pavementPoint(Roads.Node from, Roads.Node to, int side, double off, double t) {
        double len = Math.max(0.01, Math.hypot(to.x - from.x, to.z - from.z));
        double dx = (to.x - from.x) / len, dz = (to.z - from.z) / len;
        double rx = -dz * side, rz = dx * side;
        return new double[]{from.x + (to.x - from.x) * t + rx * off, from.z + (to.z - from.z) * t + rz * off};
    }

    /** Waypoints from here to the corner before `to`. */
    private void plan(World w, Roads.Graph g, Walker k, double off, double t) {
        k.way.clear();
        double len = Math.hypot(k.to.x - k.from.x, k.to.z - k.from.z);
        double stop = Math.max(t, 1 - Math.min(0.45, (corner(g, k.to) + 0.5) / len));
        k.way.add(pavementPoint(k.from, k.to, k.side, off, stop));
    }

    private double corner(Roads.Graph g, Roads.Node n) {
        if (g.degree(n.id) < 3) return 1.5;
        return (n.box > 0 ? n.box : plugin.getConfig().getDouble("traffic.junction-half", 7.5)) - 1;
    }

    /** At the corner: on to another road (crossing if need be), or back the way they came at a dead end. */
    private void turn(World w, Roads.Graph g, Walker k) {
        Roads.Node at = k.to;
        List<Roads.Edge> options = new ArrayList<>();
        for (Roads.Edge e : g.edges) {
            if (e == k.edge || !walkable(e) || (e.a != at.id && e.b != at.id)) continue;
            options.add(e);
        }
        Roads.Edge next = null;
        double off = Double.NaN;
        int side = k.side;
        java.util.Collections.shuffle(options, random);
        boolean cross = random.nextInt(4) == 0; // now and then over the road; otherwise round the corner on this side
        for (Roads.Edge e : options) {
            Roads.Node other = g.nodes.get(e.a == at.id ? e.b : e.a);
            if (other == null) continue;
            double len = Math.hypot(other.x - at.x, other.z - at.z), t0 = Math.min(0.5, (corner(g, at) + 0.5) / Math.max(1, len));
            double best = cross ? -1 : Double.MAX_VALUE;
            for (int s : new int[]{1, -1}) {
                double o = offset(w, g, e, e.a == at.id ? s : -s);
                if (Double.isNaN(o)) continue;
                double[] st = pavementPoint(at, other, s, o, t0);
                double d = Math.hypot(st[0] - k.x, st[1] - k.z);
                if (cross ? d > best : d < best) {
                    best = d;
                    side = s;
                    off = o;
                    next = e;
                }
            }
            if (next != null) break;
        }
        if (next == null) { // nowhere to go: turn round
            Roads.Node f = k.from;
            k.from = k.to;
            k.to = f;
            k.side = -k.side;
            double o = offset(w, g, k.edge, k.edge.a == k.from.id ? k.side : -k.side);
            if (Double.isNaN(o)) {
                k.side = -k.side;
                o = offset(w, g, k.edge, k.edge.a == k.from.id ? k.side : -k.side);
            }
            if (Double.isNaN(o)) {
                remove(k);
                return;
            }
            double len = Math.hypot(k.to.x - k.from.x, k.to.z - k.from.z);
            plan(w, g, k, o, Math.min(0.5, (corner(g, k.from) + 0.5) / len));
            return;
        }
        Roads.Node other = g.nodes.get(next.a == at.id ? next.b : next.a);
        k.edge = next;
        k.from = at;
        k.to = other;
        k.side = side;
        double len = Math.hypot(other.x - at.x, other.z - at.z);
        double t0 = Math.min(0.5, (corner(g, at) + 0.5) / len);
        // round the corner (or across the road) to the start of the next pavement, then along it
        double[] start = pavementPoint(at, other, side, off, t0);
        plan(w, g, k, off, t0);
        k.way.add(0, start);
    }

    // ---------------------------------------------------------------------------------------------- walking

    private void step(Walker k) {
        if (!k.m.isValid()) {
            walkers.remove(k);
            return;
        }
        if (k.pause > 0) {
            k.pause--;
            return;
        }
        World w = k.m.getWorld();
        Roads.Graph g = plugin.roads.graphIfAny(w);
        if (g == null) {
            remove(k);
            return;
        }
        if (k.way.isEmpty()) {
            turn(w, g, k);
            return;
        }
        double[] goal = k.way.getFirst();
        double dx = goal[0] - k.x, dz = goal[1] - k.z, dist = Math.hypot(dx, dz);
        if (dist < 0.3) {
            k.way.removeFirst();
            return;
        }
        double nx = k.x + dx / dist * Math.min(k.speed, dist), nz = k.z + dz / dist * Math.min(k.speed, dist);
        // look out for moving cars before stepping into their way
        for (Car c : plugin.cars.cars.values()) {
            if (!c.spawned() || Math.abs(c.speed) < 0.05 || !c.world.equals(w.getName())) continue;
            if (Math.abs(c.x - nx) > 8 || Math.abs(c.z - nz) > 8) continue;
            double[] f = c.forward();
            double ox = nx - c.x, oz = nz - c.z, along = ox * f[0] + oz * f[1], side = ox * -f[1] + oz * f[0];
            if (along > -2 && along < 7 + Math.abs(c.speed) * 20 && Math.abs(side) < 1.9) {
                k.pause = 10;
                return;
            }
        }
        double ny = Car.groundAt(w, nx, nz, k.y + 1.6);
        if (Math.abs(ny - k.y) > 1.1 || !standable(w, nx, ny, nz)) {
            // something in the way (a lamp, a tree, a wall): try a little to either side, else turn back
            double sx = -dz / dist * 0.6, sz = dx / dist * 0.6;
            boolean moved = false;
            for (int s : new int[]{1, -1}) {
                double ax = nx + sx * s, az = nz + sz * s, ay = Car.groundAt(w, ax, az, k.y + 1.6);
                if (Math.abs(ay - k.y) <= 1.1 && standable(w, ax, ay, az)) {
                    nx = ax;
                    nz = az;
                    ny = ay;
                    moved = true;
                    break;
                }
            }
            if (!moved) {
                k.way.clear();
                Roads.Node f = k.from;
                k.from = k.to;
                k.to = f;
                k.side = -k.side;
                double o = offset(w, g, k.edge, k.edge.a == k.from.id ? k.side : -k.side);
                if (Double.isNaN(o)) {
                    remove(k);
                    return;
                }
                double len = Math.hypot(k.to.x - k.from.x, k.to.z - k.from.z), t = 0;
                if (len > 0.01) {
                    double ddx = (k.to.x - k.from.x) / len, ddz = (k.to.z - k.from.z) / len;
                    t = Math.max(0, Math.min(1, ((k.x - k.from.x) * ddx + (k.z - k.from.z) * ddz) / len));
                }
                plan(w, g, k, o, t);
                return;
            }
        }
        k.x = nx;
        k.y = ny;
        k.z = nz;
        float yaw = (float) Math.toDegrees(Math.atan2(-dx, dz));
        k.m.teleport(new Location(w, nx, ny, nz, yaw, 0));
        k.m.setBodyYaw(yaw);
    }

    @EventHandler
    public void onTalk(PlayerInteractEntityEvent e) {
        if (e.getHand() != EquipmentSlot.HAND || !(e.getRightClicked() instanceof Mannequin m) || !is(plugin, m)) return;
        e.setCancelled(true);
        for (Walker k : walkers) if (k.m == m) {
            k.pause = 50;
            Location l = m.getLocation();
            double dx = e.getPlayer().getX() - l.getX(), dz = e.getPlayer().getZ() - l.getZ();
            float yaw = (float) Math.toDegrees(Math.atan2(-dx, dz));
            m.teleport(new Location(l.getWorld(), l.getX(), l.getY(), l.getZ(), yaw, 0));
            m.setBodyYaw(yaw);
        }
        e.getPlayer().sendMessage(Component.text("Passer-by: ", NamedTextColor.YELLOW)
                .append(Component.text(HELLO[random.nextInt(HELLO.length)], NamedTextColor.WHITE)));
    }
}
