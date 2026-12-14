package net.moddedrealms.city;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.reflect.TypeToken;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;

/**
 * The road network NPC drivers follow: points on the middle of each road, joined by links. A link is two-way
 * unless made one-way; NPCs keep to the right of two-way roads. Points where three or more roads meet are
 * junctions, which NPCs take one car at a time.
 *
 * Admins draw roads with the Road tool (/roads tool): right-click along the middle of a road to add points (each
 * joins the last one), right-click an existing point to join it or carry on from it, sneak + right-click to pick a
 * point without joining, left-click a point to delete it. /roads stop ends the current road.
 */
final class Roads implements Listener {

    static final class Node {
        int id;
        double x, y, z;
        double box; // a junction's half size (where cars wait outside it); 0 = traffic.junction-half
    }

    static final class Edge {
        int a, b;
        boolean oneway; // only a -> b
        double speed;   // blocks per tick, 0 = the default
        double lane;    // how far right of the middle NPCs drive; 0 = 1.7 (two-way) or the middle (one-way)
        int ring;       // part of roundabout number ring (one-way, anticlockwise); 0 = not a roundabout
    }

    static final class Graph {
        int nextId = 1;
        Map<Integer, Node> nodes = new LinkedHashMap<>();
        List<Edge> edges = new ArrayList<>();
        transient Map<Integer, List<Lane>> out, in;
        transient Map<Integer, Integer> degrees;
        transient Set<Integer> ringNodes;

        void rebuild() {
            out = new HashMap<>();
            Map<Integer, Set<Integer>> near = new HashMap<>();
            ringNodes = new HashSet<>();
            for (Edge e : edges) {
                Node a = nodes.get(e.a), b = nodes.get(e.b);
                if (a == null || b == null) continue;
                double off = e.oneway ? e.lane : (e.lane > 0 ? e.lane : LANE_OFFSET);
                out.computeIfAbsent(e.a, k -> new ArrayList<>()).add(new Lane(a, b, e, off));
                if (!e.oneway) out.computeIfAbsent(e.b, k -> new ArrayList<>()).add(new Lane(b, a, e, off));
                near.computeIfAbsent(e.a, k -> new HashSet<>()).add(e.b);
                near.computeIfAbsent(e.b, k -> new HashSet<>()).add(e.a);
                if (e.ring > 0) {
                    ringNodes.add(e.a);
                    ringNodes.add(e.b);
                }
            }
            degrees = new HashMap<>();
            near.forEach((k, v) -> degrees.put(k, v.size()));
            in = new HashMap<>();
            for (List<Lane> x : out.values()) for (Lane ln : x) in.computeIfAbsent(ln.to.id, k -> new ArrayList<>()).add(ln);
        }

        List<Lane> from(int node) {
            if (out == null) rebuild();
            return out.getOrDefault(node, List.of());
        }

        int degree(int node) {
            if (out == null) rebuild();
            return degrees.getOrDefault(node, 0);
        }

        /** On a roundabout: cars there go round without stopping, and cars coming in give way to them. */
        boolean ringNode(int node) {
            if (out == null) rebuild();
            return ringNodes.contains(node);
        }

        /** The lanes into a node (for looking back up a roundabout). */
        List<Lane> into(int node) {
            if (out == null) rebuild();
            return in.getOrDefault(node, List.of());
        }

        List<Lane> lanes() {
            if (out == null) rebuild();
            List<Lane> l = new ArrayList<>();
            for (List<Lane> x : out.values()) l.addAll(x);
            return l;
        }

        /** The quickest way (by length, with a little extra for each junction) from the end of lane `from` to the
         *  end of lane `to`: the lanes to drive after `from`, ending with `to`. No U-turns except at dead ends.
         *  Null if there is none. */
        List<Lane> route(Lane from, Lane to) {
            if (out == null) rebuild();
            Map<Lane, Double> best = new HashMap<>();
            Map<Lane, Lane> prev = new HashMap<>();
            java.util.PriorityQueue<Object[]> q = new java.util.PriorityQueue<>((x, y) -> Double.compare((double) x[0], (double) y[0]));
            q.add(new Object[]{0.0, from});
            best.put(from, 0.0);
            while (!q.isEmpty()) {
                Object[] top = q.poll();
                double d = (double) top[0];
                Lane l = (Lane) top[1];
                if (d > best.getOrDefault(l, Double.MAX_VALUE)) continue;
                if (l == to && l != from) {
                    List<Lane> path = new ArrayList<>();
                    for (Lane x = l; x != null && x != from; x = prev.get(x)) path.add(0, x);
                    return path;
                }
                List<Lane> next = new ArrayList<>();
                for (Lane n : from(l.to.id)) if (n.to.id != l.from.id) next.add(n);
                if (next.isEmpty()) next.addAll(from(l.to.id)); // a dead end: turn round
                for (Lane n : next) {
                    double nd = d + n.length + (degree(l.to.id) >= 3 ? 4 : 0);
                    if (nd < best.getOrDefault(n, Double.MAX_VALUE)) {
                        best.put(n, nd);
                        prev.put(n, l);
                        q.add(new Object[]{nd, n});
                    }
                }
            }
            return null;
        }

        /** The lane to pull up on beside a spot: near it, long enough, not on a roundabout, with the spot on its
         *  right (the kerb side) if there is one, else across the road. Null if none within `max` blocks. */
        Lane kerbLane(double x, double z, double max) {
            Lane l = kerbLane(x, z, max, true);
            return l != null ? l : kerbLane(x, z, max, false);
        }

        private Lane kerbLane(double x, double z, double max, boolean rightSide) {
            if (out == null) rebuild();
            Lane best = null;
            double bd = max;
            for (Lane l : lanes()) {
                if (l.length < 10 || l.edge.ring > 0) continue;
                if (degree(l.to.id) >= 3 && l.length < 16) continue;
                double t = Math.max(0.3, Math.min(0.7, l.progress(x, z)));
                double px = l.ax + l.dx * l.length * t, pz = l.az + l.dz * l.length * t;
                double side = (x - px) * -l.dz + (z - pz) * l.dx; // + = on the right
                if (rightSide && side < -0.5) continue;
                double d = Math.hypot(x - px, z - pz);
                if (d < bd) {
                    bd = d;
                    best = l;
                }
            }
            return best;
        }
    }

    /** One direction of a link, moved over to the right-hand side of the road. */
    static final class Lane {
        final Node from, to;
        final Edge edge;
        final double ax, az, bx, bz, dx, dz, length;

        Lane(Node from, Node to, Edge edge, double offset) {
            this.from = from;
            this.to = to;
            this.edge = edge;
            double ex = to.x - from.x, ez = to.z - from.z, len = Math.max(0.01, Math.hypot(ex, ez));
            dx = ex / len;
            dz = ez / len;
            double rx = -dz, rz = dx; // the right-hand side, facing along the lane
            ax = from.x + rx * offset;
            az = from.z + rz * offset;
            bx = to.x + rx * offset;
            bz = to.z + rz * offset;
            length = len;
        }

        double yaw() {
            return Math.toDegrees(Math.atan2(-dx, dz));
        }

        /** How far along the lane (0..1) a point is. */
        double progress(double px, double pz) {
            return ((px - ax) * dx + (pz - az) * dz) / length;
        }

        double y(double t) {
            return from.y + (to.y - from.y) * Math.max(0, Math.min(1, t));
        }
    }

    static final double LANE_OFFSET = 1.7;

    private final CityPlugin plugin;
    private final File file;
    private final Gson gson = new GsonBuilder().setPrettyPrinting().create();
    final Map<String, Graph> graphs = new HashMap<>();
    private final Map<UUID, Integer> selected = new HashMap<>();
    private final Map<UUID, Edge> lastEdge = new HashMap<>();

    Roads(CityPlugin plugin) {
        this.plugin = plugin;
        file = new File(plugin.getDataFolder(), "roads.json");
        if (file.exists()) try {
            Map<String, Graph> m = gson.fromJson(Files.readString(file.toPath()), new TypeToken<Map<String, Graph>>() {}.getType());
            if (m != null) graphs.putAll(m);
        } catch (Exception e) {
            plugin.getLogger().warning("Can't read roads.json: " + e.getMessage());
        }
    }

    void save() {
        try {
            plugin.getDataFolder().mkdirs();
            Files.writeString(file.toPath(), gson.toJson(graphs), StandardCharsets.UTF_8);
        } catch (Exception e) {
            plugin.getLogger().warning("Can't save roads.json: " + e.getMessage());
        }
    }

    /** Replaces the road networks of the worlds in another file in the plugin folder (a road scan), keeping a copy of
     *  roads.json as it was. Returns what changed. */
    String importFile(String name) {
        if (name.contains("/") || name.contains("\\") || name.contains("..")) return "Just a file name in the plugin folder.";
        File f = new File(plugin.getDataFolder(), name);
        if (!f.isFile()) return "There is no " + name + " in plugins/" + plugin.getName() + ".";
        Map<String, Graph> m;
        try {
            m = gson.fromJson(Files.readString(f.toPath()), new TypeToken<Map<String, Graph>>() {}.getType());
        } catch (Exception e) {
            return "Can't read " + name + ": " + e.getMessage();
        }
        if (m == null || m.isEmpty()) return name + " has no roads in it.";
        String kept = "";
        if (file.exists()) try {
            File copy = new File(plugin.getDataFolder(), "roads-before-" + new SimpleDateFormat("yyyy-MM-dd-HHmmss").format(new Date()) + ".json");
            Files.copy(file.toPath(), copy.toPath(), StandardCopyOption.REPLACE_EXISTING);
            kept = " The old roads are kept in " + copy.getName() + ".";
        } catch (Exception e) {
            return "Can't keep a copy of roads.json, so nothing changed: " + e.getMessage();
        }
        StringBuilder sb = new StringBuilder();
        for (Map.Entry<String, Graph> e : m.entrySet()) {
            Graph g = e.getValue();
            if (g == null || g.nodes == null || g.edges == null) continue;
            for (Map.Entry<Integer, Node> n : g.nodes.entrySet()) n.getValue().id = n.getKey();
            g.out = null;
            Graph old = graphs.put(e.getKey(), g);
            long junctions = g.nodes.keySet().stream().filter(id -> g.degree(id) >= 3).count();
            sb.append(sb.length() == 0 ? "" : "; ").append(e.getKey()).append(": ")
                    .append(old == null ? 0 : old.nodes.size()).append(" -> ").append(g.nodes.size()).append(" road points, ")
                    .append(junctions).append(" junctions");
        }
        selected.clear();
        lastEdge.clear();
        save();
        return "Roads loaded from " + name + " (" + sb + ")." + kept;
    }

    Graph graph(World w) {
        return graphs.computeIfAbsent(w.getName(), k -> new Graph());
    }

    Graph graphIfAny(World w) {
        Graph g = graphs.get(w.getName());
        return g == null || g.nodes.isEmpty() ? null : g;
    }

    Node nearest(Graph g, double x, double y, double z, double max) {
        Node best = null;
        double bd = max * max;
        for (Node n : g.nodes.values()) {
            double d = (n.x - x) * (n.x - x) + (n.y - y) * (n.y - y) * 0.25 + (n.z - z) * (n.z - z);
            if (d < bd) {
                bd = d;
                best = n;
            }
        }
        return best;
    }

    Node add(World w, double x, double y, double z) {
        Graph g = graph(w);
        Node n = new Node();
        n.id = g.nextId++;
        n.x = x;
        n.y = y;
        n.z = z;
        g.nodes.put(n.id, n);
        g.out = null;
        return n;
    }

    Edge link(World w, int a, int b, boolean oneway) {
        Graph g = graph(w);
        if (a == b || !g.nodes.containsKey(a) || !g.nodes.containsKey(b)) return null;
        for (Edge e : g.edges) if ((e.a == a && e.b == b) || (e.a == b && e.b == a)) return e;
        Edge e = new Edge();
        e.a = a;
        e.b = b;
        e.oneway = oneway;
        g.edges.add(e);
        g.out = null;
        return e;
    }

    boolean unlink(World w, int a, int b) {
        Graph g = graph(w);
        boolean r = g.edges.removeIf(e -> (e.a == a && e.b == b) || (e.a == b && e.b == a));
        g.out = null;
        return r;
    }

    void delete(World w, int id) {
        Graph g = graph(w);
        g.nodes.remove(id);
        g.edges.removeIf(e -> e.a == id || e.b == id);
        g.out = null;
        selected.values().removeIf(v -> v == id);
    }

    void clear(World w) {
        graphs.remove(w.getName());
        selected.clear();
        save();
    }

    void stop(Player p) {
        selected.remove(p.getUniqueId());
    }

    Edge lastEdge(Player p) {
        return lastEdge.get(p.getUniqueId());
    }

    // ---------------------------------------------------------------------------------------------- the tool

    ItemStack tool() {
        ItemStack it = new ItemStack(Material.BLAZE_ROD);
        it.editMeta(m -> {
            m.displayName(Component.text("Road tool", NamedTextColor.GOLD).decoration(TextDecoration.ITALIC, false));
            m.lore(List.of(
                    Component.text("Right-click the middle of a road: add a point joined to the last", NamedTextColor.GRAY).decoration(TextDecoration.ITALIC, false),
                    Component.text("Right-click a point: join it / carry on from it", NamedTextColor.GRAY).decoration(TextDecoration.ITALIC, false),
                    Component.text("Sneak + right-click a point: pick it without joining", NamedTextColor.GRAY).decoration(TextDecoration.ITALIC, false),
                    Component.text("Left-click a point: delete it.  /roads stop ends a road", NamedTextColor.GRAY).decoration(TextDecoration.ITALIC, false)));
            m.getPersistentDataContainer().set(plugin.kTool, PersistentDataType.STRING, "roads");
        });
        return it;
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onUse(PlayerInteractEvent e) {
        if (e.getHand() != EquipmentSlot.HAND || e.getClickedBlock() == null) return;
        if (!"roads".equals(plugin.editor.toolOf(e.getItem())) || !e.getPlayer().hasPermission("realmcity.admin")) return;
        e.setCancelled(true);
        Player p = e.getPlayer();
        Block b = e.getClickedBlock();
        World w = b.getWorld();
        Graph g = graph(w);
        double x = b.getX() + 0.5, y = b.getBoundingBox().getMaxY(), z = b.getZ() + 0.5;
        Node near = nearest(g, x, y, z, 2.5);
        if (e.getAction() == Action.LEFT_CLICK_BLOCK) {
            if (near != null) {
                delete(w, near.id);
                save();
                p.sendActionBar(Component.text("Deleted point " + near.id, NamedTextColor.RED));
            }
            return;
        }
        if (e.getAction() != Action.RIGHT_CLICK_BLOCK) return;
        Integer last = selected.get(p.getUniqueId());
        Node lastNode = last == null ? null : g.nodes.get(last);
        if (p.isSneaking()) {
            if (near != null) {
                selected.put(p.getUniqueId(), near.id);
                p.sendActionBar(Component.text("Picked point " + near.id + "; the next point joins it", NamedTextColor.GOLD));
            }
            return;
        }
        Node n = near != null ? near : add(w, x, y, z);
        if (lastNode != null && lastNode != n && Math.hypot(lastNode.x - n.x, lastNode.z - n.z) < 96) {
            Edge ed = link(w, lastNode.id, n.id, false);
            lastEdge.put(p.getUniqueId(), ed);
        }
        selected.put(p.getUniqueId(), n.id);
        save();
        p.sendActionBar(Component.text((near != null ? "Joined point " : "Point ") + n.id
                + (g.degree(n.id) >= 3 ? " (a junction)" : ""), NamedTextColor.GOLD));
    }

    /** Admins holding the Road tool see the network. */
    void show() {
        for (Player p : plugin.getServer().getOnlinePlayers()) {
            if (!"roads".equals(plugin.editor.toolOf(p.getInventory().getItemInMainHand()))) continue;
            Graph g = graphs.get(p.getWorld().getName());
            if (g == null) continue;
            Location pl = p.getLocation();
            Integer sel = selected.get(p.getUniqueId());
            for (Node n : g.nodes.values()) {
                if (Math.abs(n.x - pl.getX()) > 64 || Math.abs(n.z - pl.getZ()) > 64) continue;
                Particle part = sel != null && sel == n.id ? Particle.FLAME : g.degree(n.id) >= 3 ? Particle.HAPPY_VILLAGER : Particle.END_ROD;
                p.spawnParticle(part, n.x, n.y + 0.4, n.z, 3, 0.05, 0.2, 0.05, 0);
            }
            for (Edge e : g.edges) {
                Node a = g.nodes.get(e.a), b = g.nodes.get(e.b);
                if (a == null || b == null) continue;
                if (Math.abs(a.x - pl.getX()) > 72 && Math.abs(b.x - pl.getX()) > 72) continue;
                if (Math.abs(a.z - pl.getZ()) > 72 && Math.abs(b.z - pl.getZ()) > 72) continue;
                double len = Math.hypot(b.x - a.x, b.z - a.z);
                Particle.DustOptions dust = new Particle.DustOptions(e.oneway ? Color.ORANGE : Color.LIME, 1.0f);
                for (double t = 0; t <= len; t += 1.0) {
                    double f = t / len;
                    p.spawnParticle(Particle.DUST, a.x + (b.x - a.x) * f, a.y + (b.y - a.y) * f + 0.25, a.z + (b.z - a.z) * f, 1, 0, 0, 0, 0, dust);
                }
                if (e.oneway) { // an arrow head two thirds along
                    double f = 0.66, mx = a.x + (b.x - a.x) * f, mz = a.z + (b.z - a.z) * f, dx = (b.x - a.x) / len, dz = (b.z - a.z) / len;
                    for (double s : new double[]{-0.5, 0.5})
                        p.spawnParticle(Particle.DUST, mx - dx * 0.6 + dz * s, a.y + 0.3, mz - dz * 0.6 - dx * s, 1, 0, 0, 0, 0, dust);
                }
            }
        }
    }
}
