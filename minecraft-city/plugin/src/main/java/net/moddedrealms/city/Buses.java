package net.moddedrealms.city;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.reflect.TypeToken;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Sound;
import org.bukkit.SoundCategory;
import org.bukkit.World;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.entity.Display;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.Player;
import org.bukkit.entity.TextDisplay;
import org.bukkit.event.Listener;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;

/**
 * City buses (1.18): four numbered routes, each a loop of stops on the kerb. One NPC-driven city bus runs each route
 * while a player is near one of its stops; it pulls up at every stop, opens its door for buses.dwell-seconds and
 * drives on to the next. Get on by right-clicking its door while it waits (buses.fare, or free with a day pass from
 * the phone or /bus pass), sneak to get off. Stops are planned from buses.routes (places: City Plaza, the districts,
 * the marked services) into buses.json; staff move them with /bus stop add|remove and /bus replan.
 */
final class Buses implements Listener, TabExecutor {

    static final String KIND = "busstop";
    static final String PASS = "travel_card";
    static final String[] COLOURS = {"Amber", "Mint", "Coral", "Violet"};
    static final NamedTextColor[] TEXT = {NamedTextColor.GOLD, NamedTextColor.GREEN, NamedTextColor.RED, NamedTextColor.LIGHT_PURPLE};
    private static final Material[] ICONS = {Material.ORANGE_CONCRETE, Material.LIME_CONCRETE, Material.PINK_CONCRETE, Material.PURPLE_CONCRETE};

    static final class Stop {
        int route;
        String name, world;
        double x, y, z;       // the kerb point on the lane where the bus pulls up
        double sx, sz, yaw;   // the sign on the pavement beside it
        transient ItemDisplay sign;
        transient TextDisplay label;

        double distanceTo(Player p) {
            return Math.hypot(sx - p.getX(), sz - p.getZ());
        }
    }

    static final class Run {
        final int route;
        Car bus;
        int next;       // the stop it is driving to or waiting at
        int stage;      // 0 driving to `next`, 1 waiting at it with the door open
        int since, retryAt;
        boolean bell;

        Run(int route) {
            this.route = route;
        }
    }

    private final CityPlugin plugin;
    private final File file;
    private final Gson gson = new GsonBuilder().setPrettyPrinting().create();
    private final Random random = new Random();
    private final NamespacedKey kUntil;
    final List<Stop> stops = new ArrayList<>();
    final Map<Integer, Run> runs = new LinkedHashMap<>();
    private boolean planned;
    final java.util.Set<Integer> driven = new java.util.HashSet<>(); // routes a player drives (the bus driver job): no NPC bus

    Buses(CityPlugin plugin) {
        this.plugin = plugin;
        file = new File(plugin.getDataFolder(), "buses.json");
        kUntil = new NamespacedKey(plugin, "pass_until");
        for (int r = 1; r <= 4; r++) runs.put(r, new Run(r));
        if (file.exists()) try {
            List<Stop> l = gson.fromJson(Files.readString(file.toPath(), StandardCharsets.UTF_8), new TypeToken<List<Stop>>() {}.getType());
            if (l != null) stops.addAll(l);
        } catch (Exception e) {
            plugin.getLogger().warning("buses.json: " + e.getMessage());
        }
    }

    private boolean enabled() {
        return plugin.getConfig().getBoolean("buses.enabled", true);
    }

    long fare() {
        return plugin.getConfig().getLong("buses.fare", 3);
    }

    long passPrice() {
        return plugin.getConfig().getLong("buses.day-pass-price", 25);
    }

    private void save() {
        try {
            Files.writeString(file.toPath(), gson.toJson(stops), StandardCharsets.UTF_8);
        } catch (Exception e) {
            plugin.getLogger().warning("buses.json: " + e.getMessage());
        }
    }

    List<Stop> route(int r) {
        List<Stop> out = new ArrayList<>();
        for (Stop s : stops) if (s.route == r) out.add(s);
        return out;
    }

    static String routeName(int r) {
        return "Route " + r + " (" + COLOURS[r - 1] + ")";
    }

    // ---------------------------------------------------------------------------------------------- planning stops

    /** The named places a route can stop at: City Plaza, the districts and the marked services. */
    private Map<String, double[]> places(World w) {
        Map<String, double[]> out = new LinkedHashMap<>();
        Location spawn = plugin.city.spawn();
        if (spawn != null) out.put("city plaza", new double[]{spawn.getX(), spawn.getZ()});
        CityPlan.Plan plan = plugin.city.live;
        Map<String, double[]> sums = new LinkedHashMap<>();
        if (plan != null && plan.lots != null) for (CityPlan.Lot l : plan.lots) {
            if (l.district == null) continue;
            double[] v = sums.computeIfAbsent(l.district, k -> new double[3]);
            v[0] += l.x + l.sx / 2.0;
            v[1] += l.z + l.sz / 2.0;
            v[2]++;
        }
        for (var e : sums.entrySet()) out.put(e.getKey().toLowerCase(), new double[]{e.getValue()[0] / e.getValue()[2], e.getValue()[1] / e.getValue()[2]});
        for (var e : Services.NAMES.entrySet()) {
            Location l = plugin.services.get(e.getKey());
            if (l == null || l.getWorld() != w) continue;
            out.put(e.getKey().toLowerCase(), new double[]{l.getX(), l.getZ()});
            out.put(e.getValue().toLowerCase(), new double[]{l.getX(), l.getZ()});
        }
        return out;
    }

    private static final Map<String, List<String>> DEFAULT_ROUTES = Map.of(
            "1", List.of("City Plaza", "Downtown", "Palm Heights", "Ironworks"),
            "2", List.of("City Plaza", "Bank", "The Docks", "Downtown"),
            "3", List.of("City Plaza", "Neon Beach", "Old Town"),
            "4", List.of("City Plaza", "Vista Hills", "Old Town"));

    /** Plans every route's stops from buses.routes (place names). Returns what it did, for the command. */
    String replan() {
        World w = plugin.city.world();
        Roads.Graph g = w == null ? null : plugin.roads.graphIfAny(w);
        if (w == null || g == null) return "No city world or roads yet.";
        for (Run r : runs.values()) stopBus(r, null);
        clearSigns();
        stops.clear();
        Map<String, double[]> places = places(w);
        List<String> missing = new ArrayList<>();
        for (int r = 1; r <= 4; r++) {
            List<String> names = plugin.getConfig().isList("buses.routes." + r) ? plugin.getConfig().getStringList("buses.routes." + r)
                    : DEFAULT_ROUTES.getOrDefault(String.valueOf(r), List.of());
            for (String n : names) {
                double[] at = places.get(n.toLowerCase());
                Stop s = at == null ? null : stopAt(w, g, r, n, at[0], at[1], 60);
                if (s == null) missing.add(r + ": " + n);
                else stops.add(s);
            }
        }
        save();
        plugin.getLogger().info("Bus stops planned: " + stops.size() + (missing.isEmpty() ? "" : ", not found: " + missing));
        return stops.size() + " stops on 4 routes." + (missing.isEmpty() ? "" : " Not found: " + String.join(", ", missing) + ".");
    }

    /** A stop on the kerb lane nearest (x, z), with its sign on the pavement beside the bus's door. */
    private Stop stopAt(World w, Roads.Graph g, int route, String name, double x, double z, double max) {
        // another route already stops here: pull up on a different stretch of kerb, so the buses don't queue
        List<Stop> taken = new ArrayList<>();
        for (Stop o : stops) if (o.route != route && Math.hypot(o.x - x, o.z - z) < max + 10) taken.add(o);
        Roads.Lane lane = taken.isEmpty() ? null : freeKerb(g, x, z, max + 30, taken);
        if (lane == null) lane = g.kerbLane(x, z, max);
        if (lane == null) return null;
        double t = Math.max(0.3, Math.min(0.7, lane.progress(x, z)));
        Stop s = new Stop();
        s.route = route;
        s.name = name;
        s.world = w.getName();
        s.x = lane.ax + lane.dx * lane.length * t;
        s.z = lane.az + lane.dz * lane.length * t;
        s.y = lane.y(t);
        // several routes at one place: their signs stand in a row along the pavement
        int shared = 0;
        for (Stop o : stops) if (o.route != route && Math.hypot(o.x - s.x, o.z - s.z) < 6) shared++;
        double along = 2.5 - shared * 1.6, out = pavement(w, lane, s.x, s.y, s.z);
        s.sx = s.x - lane.dz * out + lane.dx * along;
        s.sz = s.z + lane.dx * out + lane.dz * along;
        s.yaw = lane.yaw();
        return s;
    }

    /** Like Roads.Graph.kerbLane (spot on the right, long enough, no roundabout), but at least 12 blocks of kerb from
     *  every stop in `taken`. */
    private static Roads.Lane freeKerb(Roads.Graph g, double x, double z, double max, List<Stop> taken) {
        Roads.Lane best = null;
        double bd = max;
        for (Roads.Lane l : g.lanes()) {
            if (l.length < 14 || l.edge.ring > 0) continue;
            double t = Math.max(0.3, Math.min(0.7, l.progress(x, z)));
            double px = l.ax + l.dx * l.length * t, pz = l.az + l.dz * l.length * t;
            if ((x - px) * -l.dz + (z - pz) * l.dx < -0.5) continue;
            boolean clear = true;
            for (Stop o : taken) if (Math.hypot(o.x - px, o.z - pz) < 12) clear = false;
            double d = Math.hypot(x - px, z - pz);
            if (clear && d < bd) {
                bd = d;
                best = l;
            }
        }
        return best;
    }

    /** How far right of the lane line the pavement starts: the first spot that is raised or not road. */
    static double pavement(World w, Roads.Lane lane, double x, double y, double z) {
        var road = w.getBlockAt((int) Math.floor(x), (int) Math.floor(y) - 1, (int) Math.floor(z)).getType();
        for (double d = 2.5; d <= 8; d += 0.5) {
            double px = x - lane.dz * d, pz = z + lane.dx * d;
            double gy = Car.groundAt(w, px, pz, y + 2);
            var top = w.getBlockAt((int) Math.floor(px), (int) Math.floor(gy - 0.01), (int) Math.floor(pz)).getType();
            if (gy > y + 0.3 || top != road && !top.isAir()) return d + 0.5;
        }
        return 4;
    }

    // ---------------------------------------------------------------------------------------------- signs

    private void clearSigns() {
        for (Stop s : stops) {
            if (s.sign != null) s.sign.remove();
            if (s.label != null) s.label.remove();
            s.sign = null;
            s.label = null;
        }
    }

    private void signs() {
        World w = plugin.city.world();
        if (w == null || w.getPlayers().isEmpty()) return;
        for (Stop s : stops) {
            if (!s.world.equals(w.getName()) || !w.isChunkLoaded((int) Math.floor(s.sx) >> 4, (int) Math.floor(s.sz) >> 4)) continue;
            if (s.sign != null && s.sign.isValid() && s.label != null && s.label.isValid()) continue;
            if (s.sign != null) s.sign.remove();
            if (s.label != null) s.label.remove();
            double gy = Car.groundAt(w, s.sx, s.sz, s.y + 3);
            Location at = new Location(w, s.sx, gy, s.sz, (float) s.yaw + 180, 0);
            s.sign = Furniture.display(at, "bus_stop_sign_" + s.route, 1.5, false, 0);
            s.sign.setViewRange(1.2f);
            s.sign.getPersistentDataContainer().set(plugin.kKind, PersistentDataType.STRING, KIND);
            List<Stop> r = route(s.route);
            int i = r.indexOf(s);
            String next = r.size() > 1 ? r.get((i + 1) % r.size()).name : "";
            s.label = w.spawn(at.clone().add(0, 3.35, 0), TextDisplay.class, t -> {
                t.text(Component.text(s.name, NamedTextColor.WHITE).append(Component.newline())
                        .append(Component.text(routeName(s.route), TEXT[s.route - 1]))
                        .append(next.isEmpty() ? Component.empty() : Component.text("\nnext: " + next, NamedTextColor.GRAY)));
                t.setBillboard(Display.Billboard.CENTER);
                t.setBackgroundColor(org.bukkit.Color.fromARGB(110, 0, 0, 0));
                t.setViewRange(0.5f);
                t.setPersistent(false);
                t.getPersistentDataContainer().set(plugin.kKind, PersistentDataType.STRING, KIND);
            });
        }
    }

    // ---------------------------------------------------------------------------------------------- the buses

    boolean isBus(Car c) {
        return c != null && c.route > 0 && runs.containsKey(c.route) && runs.get(c.route).bus == c;
    }

    private Run runOf(Car c) {
        return isBus(c) ? runs.get(c.route) : null;
    }

    private List<Player> riders(Car c) {
        List<Player> out = new ArrayList<>();
        if (c.seats != null) for (int i = 0; i < c.seats.length; i++) if (c.rider(i) instanceof Player p) out.add(p);
        return out;
    }

    /** Every 10 ticks. */
    void tick() {
        int now = plugin.ticks();
        World w = plugin.city.world();
        if (!planned && w != null && now > 200) { // the first start: plan the stops from buses.routes
            planned = true;
            if (stops.isEmpty() && enabled() && plugin.roads.graphIfAny(w) != null) replan();
        }
        if (now % 100 == 3) signs();
        if (!enabled() || w == null || w.getPlayers().isEmpty()) return;
        Roads.Graph g = plugin.roads.graphIfAny(w);
        if (g == null) return;
        for (Run r : runs.values()) {
            List<Stop> route = route(r.route);
            if (route.size() < 2 || driven.contains(r.route)) continue;
            if (r.bus != null && (!plugin.cars.cars.containsKey(r.bus.id) || plugin.traffic.driver(r.bus) == null || r.bus.wrecked())) {
                plugin.getLogger().info("Bus on route " + r.route + " gone" + (r.bus.wrecked() ? " (wrecked)" : ""));
                stopBus(r, "The bus can't go on, sorry. Sneak to get off.");
            }
            if (r.bus == null) {
                if (now >= r.retryAt) spawn(r, w, g, route, now);
                continue;
            }
            drive(r, g, route, now);
        }
    }

    /** A bus for this route, coming up the road to the route's stop nearest a player. */
    private void spawn(Run r, World w, Roads.Graph g, List<Stop> route, int now) {
        r.retryAt = now + 20 * 15;
        double range = plugin.getConfig().getDouble("buses.spawn-range", 140);
        int best = -1;
        double bd = range;
        for (int i = 0; i < route.size(); i++) {
            Stop s = route.get(i);
            double d = plugin.cars.nearestPlayer(w, s.x, s.z);
            if (d < bd) {
                bd = d;
                best = i;
            }
        }
        if (best < 0) return;
        Stop s = route.get(best);
        Roads.Lane stopLane = g.kerbLane(s.x, s.z, 6);
        if (stopLane == null) return;
        Map<Integer, List<Roads.Lane>> into = new HashMap<>();
        for (Roads.Lane l : g.lanes()) into.computeIfAbsent(l.to.id, k -> new ArrayList<>()).add(l);
        double ts = stopLane.progress(s.x, s.z);
        for (int attempt = 0; attempt < 30; attempt++) {
            double want = 50 + random.nextDouble() * 50;
            Roads.Lane l = stopLane;
            double back = ts * stopLane.length;
            for (int i = 0; i < 12 && back < want; i++) {
                List<Roads.Lane> in = new ArrayList<>(into.getOrDefault(l.from.id, List.of()));
                Roads.Lane cur = l;
                in.removeIf(x -> x.from.id == cur.to.id);
                if (in.isEmpty()) break;
                l = in.get(random.nextInt(in.size()));
                back += l.length;
            }
            if (l == stopLane || l.length < 12 || l.edge.ring > 0) continue;
            double mx = (l.ax + l.bx) / 2, mz = (l.az + l.bz) / 2;
            if (!w.isChunkLoaded((int) Math.floor(mx) >> 4, (int) Math.floor(mz) >> 4)) continue;
            if (plugin.cars.nearestPlayer(w, mx, mz) < 24) continue; // nobody sees it appear
            if (plugin.cars.nearest(new Location(w, mx, l.y(0.5), mz), 12) != null) continue;
            Car c = plugin.traffic.spawnOn(w, g, l, 0.5, "bus", "blue", null, null, null, r.route);
            if (c == null) continue;
            if (!plugin.traffic.sendTo(c, stopLane, s.x, s.z)) {
                plugin.traffic.remove(c);
                continue;
            }
            r.bus = c;
            r.next = best;
            r.stage = 0;
            r.since = now;
            r.bell = false;
            plugin.getLogger().info("Bus " + c.id + " on route " + r.route + " heading for " + s.name + " (" + Math.round(plugin.traffic.driver(c).routeLength) + " m)");
            return;
        }
    }

    private void drive(Run r, Roads.Graph g, List<Stop> route, int now) {
        Car c = r.bus;
        Traffic.Driver d = plugin.traffic.driver(c);
        List<Player> riders = riders(c);
        d.hiredBy = riders.isEmpty() ? null : riders.getFirst().getUniqueId(); // not moved away as "stuck" with people on board
        if (r.next >= route.size()) r.next = 0;
        Stop s = route.get(r.next);
        if (r.stage == 0) {
            // pushed past the stop, or moved off its way: round the block and back
            if (!d.atStop && (d.stopLane == null || d.route == null || d.route.isEmpty() && d.lane != d.stopLane && d.next != d.stopLane && !d.later.contains(d.stopLane))) {
                Roads.Lane sl = g.kerbLane(s.x, s.z, 6);
                if (sl != null) plugin.traffic.sendTo(c, sl, s.x, s.z);
            }
            if (!r.bell && !riders.isEmpty() && Math.hypot(c.x - s.x, c.z - s.z) < 30) {
                r.bell = true;
                for (Player p : riders) p.playSound(p, "realmcity:bus.bell", SoundCategory.NEUTRAL, 0.9f, 1f);
            }
            if (d.atStop) {
                plugin.getLogger().info("Bus " + c.id + " on route " + r.route + " at " + s.name + " after " + (now - r.since) / 20 + " s"
                        + (riders.isEmpty() ? "" : ", " + riders.size() + " on board"));
                r.stage = 1;
                r.since = now;
                c.swing(plugin, 1, true);
                if (c.doorCloseAt != null && c.doorCloseAt.length > 1) c.doorCloseAt[1] = 0;
                c.sound(plugin, "bus.door_open", 1f, 1f);
                for (Player p : riders) p.sendActionBar(Component.text(s.name + ". Sneak to get off here.", NamedTextColor.YELLOW));
                for (Player p : c.bukkitWorld(plugin).getPlayers())
                    if (!riders.contains(p) && p.getLocation().distance(c.body.getLocation()) < 16)
                        p.sendActionBar(Component.text(routeName(r.route) + " to " + route.get((r.next + 1) % route.size()).name
                                + ": right-click the door to get on (" + Money.fmt(fare()) + ")", TEXT[r.route - 1]));
            } else if (now - r.since > 20 * plugin.getConfig().getInt("buses.stuck-seconds", 240)) {
                plugin.getLogger().info("Bus " + c.id + " on route " + r.route + " stuck on the way to " + s.name + " at " + (int) c.x + " " + (int) c.z
                        + ": " + plugin.traffic.why(c));
                stopBus(r, "The bus is stuck in traffic, sorry. Sneak to get off.");
            }
            return;
        }
        int dwell = 20 * plugin.getConfig().getInt("buses.dwell-seconds", 12);
        if (now - r.since < dwell) return;
        // anyone still walking up to the door gets a few more seconds
        boolean coming = false;
        for (Player p : c.bukkitWorld(plugin).getPlayers())
            if (!p.isInsideVehicle() && p.getLocation().distance(c.body.getLocation()) < 5) coming = true;
        if (coming && now - r.since < dwell + 20 * 8) return;
        c.swing(plugin, 1, false);
        c.sound(plugin, "bus.door_close", 1f, 1f);
        for (int tries = 0; tries < route.size(); tries++) {
            r.next = (r.next + 1) % route.size();
            Stop n = route.get(r.next);
            Roads.Lane sl = g.kerbLane(n.x, n.z, 6);
            if (sl != null && plugin.traffic.sendTo(c, sl, n.x, n.z)) {
                r.stage = 0;
                r.since = now;
                r.bell = false;
                for (Player p : riders(c)) {
                    p.playSound(p, "realmcity:bus.next_stop", SoundCategory.NEUTRAL, 0.9f, 1f);
                    p.sendActionBar(Component.text("Next stop: " + n.name, TEXT[r.route - 1]));
                }
                return;
            }
        }
        stopBus(r, "The bus can't find its way, sorry. Sneak to get off.");
    }

    // ---------------------------------------------------------------------------------------------- the bus driver job

    /** The route a new bus driver gets: the one with a stop nearest them that nobody drives yet (0: none). */
    int routeFor(Player p) {
        int best = 0;
        double bd = Double.MAX_VALUE;
        for (int r = 1; r <= 4; r++) {
            if (driven.contains(r) || route(r).size() < 2) continue;
            Stop s = nearest(p.getLocation(), r);
            double d = s == null ? Double.MAX_VALUE / 2 : s.distanceTo(p);
            if (d < bd) {
                bd = d;
                best = r;
            }
        }
        return best;
    }

    /** A player drives this route now: the NPC bus goes (anyone on it gets off). */
    void takeOver(int route) {
        driven.add(route);
        Run r = runs.get(route);
        if (r != null && r.bus != null) stopBus(r, "This bus is going out of service, sorry.");
    }

    void giveBack(int route) {
        driven.remove(route);
    }

    int routeSize(int route) {
        return route(route).size();
    }

    Stop stopOf(int route, int i) {
        List<Stop> r = route(route);
        return r.isEmpty() ? null : r.get(Math.floorMod(i, r.size()));
    }

    /** The index on a route of its stop nearest a spot. */
    int nearestIndex(int route, Location at) {
        List<Stop> r = route(route);
        int best = 0;
        for (int i = 0; i < r.size(); i++)
            if (Math.hypot(r.get(i).x - at.getX(), r.get(i).z - at.getZ()) < Math.hypot(r.get(best).x - at.getX(), r.get(best).z - at.getZ())) best = i;
        return best;
    }

    /** Takes a route's bus away (telling anyone on it), so a new one comes later. */
    private void stopBus(Run r, String why) {
        Car c = r.bus;
        r.bus = null;
        r.retryAt = plugin.ticks() + 20 * 20;
        if (c == null) return;
        for (Player p : riders(c)) {
            p.leaveVehicle();
            if (why != null) plugin.deny(p, why.replace(" Sneak to get off.", ""));
        }
        if (plugin.cars.cars.containsKey(c.id)) plugin.traffic.remove(c);
    }

    void shutdown() {
        for (Run r : runs.values()) stopBus(r, null);
        clearSigns();
    }

    // ---------------------------------------------------------------------------------------------- getting on

    /** Null if this player may get on this bus now, else why not. */
    String cantBoard(Player p, Car c) {
        Run r = runOf(c);
        if (r == null) return "That bus isn't in service";
        if (r.stage != 1) return "Wait for the bus to stop at a bus stop" + (plugin.getConfig().getBoolean("buses.debug", false) ? " (stage " + r.stage + ", " + (plugin.ticks() - r.since) / 20 + " s)" : "");
        if (!hasPass(p) && plugin.money.cash(p) < fare())
            return "The fare is " + Money.fmt(fare()) + " and you have " + Money.fmt(plugin.money.cash(p)) + ".";
        return null;
    }

    /** Just sat down: pay the fare (or show the day pass). */
    void boarded(Player p, Car c) {
        Run r = runOf(c);
        if (r == null) return;
        List<Stop> route = route(r.route);
        String next = route.isEmpty() ? "" : route.get((r.next + 1) % route.size()).name;
        if (hasPass(p)) plugin.tell(p, routeName(r.route) + ": day pass OK. Next stop: " + next + ". Sneak to get off.");
        else {
            plugin.money.take(p, fare());
            p.playSound(p, Sound.ENTITY_EXPERIENCE_ORB_PICKUP, SoundCategory.PLAYERS, 0.5f, 1.2f);
            plugin.tell(p, routeName(r.route) + ": fare " + Money.fmt(fare()) + ". Next stop: " + next + ". Sneak to get off. A day pass ("
                    + Money.fmt(passPrice()) + ", phone or /bus pass) rides free all day.");
        }
        plugin.getLogger().info(p.getName() + " got on the route " + r.route + " bus at " + (route.isEmpty() ? "?" : route.get(r.next).name));
        if (now() - r.since > 20 * plugin.getConfig().getInt("buses.dwell-seconds", 12) - 60) r.since = now() - 20 * plugin.getConfig().getInt("buses.dwell-seconds", 12) + 60;
    }

    private int now() {
        return plugin.ticks();
    }

    // ---------------------------------------------------------------------------------------------- the day pass

    boolean hasPass(Player p) {
        long t = System.currentTimeMillis();
        for (ItemStack it : p.getInventory().getContents()) {
            if (it == null || !it.hasItemMeta()) continue;
            Long until = it.getPersistentDataContainer().get(kUntil, PersistentDataType.LONG);
            if (until != null && until > t) return true;
        }
        return false;
    }

    void buyPass(Player p) {
        p.closeInventory();
        if (hasPass(p)) {
            plugin.deny(p, "You already have a day pass.");
            return;
        }
        if (p.getInventory().firstEmpty() < 0) {
            plugin.deny(p, "Make room for the pass first.");
            return;
        }
        if (!plugin.money.take(p, passPrice())) {
            plugin.deny(p, "A day pass is " + Money.fmt(passPrice()) + " and you have " + Money.fmt(plugin.money.cash(p)) + ".");
            return;
        }
        long until = System.currentTimeMillis() + Math.round(plugin.getConfig().getDouble("buses.day-pass-hours", 24) * 3600_000);
        String when = new SimpleDateFormat("d MMM HH:mm").format(new Date(until));
        ItemStack it = Phone.icon(Material.PAPER, "Bus day pass", NamedTextColor.AQUA, "Free rides on every city bus.", "Valid until " + when + ".");
        it.editMeta(m -> {
            m.setItemModel(new NamespacedKey("realmcity", PASS));
            m.setMaxStackSize(1);
            m.getPersistentDataContainer().set(plugin.kKind, PersistentDataType.STRING, PASS);
            m.getPersistentDataContainer().set(kUntil, PersistentDataType.LONG, until);
        });
        p.getInventory().addItem(it);
        p.playSound(p, Sound.ENTITY_EXPERIENCE_ORB_PICKUP, SoundCategory.PLAYERS, 0.6f, 1.4f);
        plugin.tell(p, "Day pass bought: free bus rides until " + when + ". Keep it in your inventory.");
    }

    // ---------------------------------------------------------------------------------------------- phone and info

    Stop nearest(Location at, int routeOnly) {
        Stop best = null;
        double bd = Double.MAX_VALUE;
        for (Stop s : stops) {
            if (routeOnly > 0 && s.route != routeOnly || !s.world.equals(at.getWorld().getName())) continue;
            double d = Math.hypot(s.x - at.getX(), s.z - at.getZ());
            if (d < bd) {
                bd = d;
                best = s;
            }
        }
        return best;
    }

    private String where(Run r) {
        List<Stop> route = route(r.route);
        if (route.size() < 2) return "Not running.";
        if (r.bus == null) return "Comes when someone is near a stop.";
        String n = route.get(Math.min(r.next, route.size() - 1)).name;
        return r.stage == 1 ? "At " + n + " now." : "On its way to " + n + ".";
    }

    private void gps(Player p, Stop s) {
        p.closeInventory();
        if (plugin.jobs.of(p) != null) {
            plugin.tell(p, "Nearest stop: " + s.name + " (" + routeName(s.route) + "), " + Math.round(s.distanceTo(p)) + " m.");
            return;
        }
        plugin.city.gps.put(p.getUniqueId(), new CityPlan.Target("Bus stop: " + s.name, s.sx, s.y + 1, s.sz));
        plugin.tell(p, "GPS set: the " + routeName(s.route) + " stop at " + s.name + ", " + Math.round(s.distanceTo(p)) + " m.");
    }

    /** The phone's Buses screen: the four routes (click: GPS to its nearest stop) and the day pass. */
    void open(Player p) {
        Phone.Screen s = plugin.phone.screen("City buses", 3);
        for (int r = 1; r <= 4; r++) {
            List<String> lore = new ArrayList<>();
            List<Stop> route = route(r);
            StringBuilder line = new StringBuilder();
            for (Stop st : route) {
                if (line.length() > 30) {
                    lore.add(line.toString());
                    line = new StringBuilder();
                }
                line.append(line.isEmpty() && lore.isEmpty() ? "" : line.isEmpty() ? "> " : " > ").append(st.name);
            }
            if (!line.isEmpty()) lore.add(line.toString());
            lore.add(where(runs.get(r)));
            Stop n = nearest(p.getLocation(), r);
            if (n != null) lore.add("Nearest stop: " + n.name + ", " + Math.round(n.distanceTo(p)) + " m. Click for GPS.");
            int rr = r;
            plugin.phone.set(s, 10 + r, Phone.icon(ICONS[r - 1], routeName(r), TEXT[r - 1], lore.toArray(String[]::new)), () -> {
                Stop st = nearest(p.getLocation(), rr);
                if (st != null) gps(p, st);
            });
        }
        ItemStack pass = Phone.icon(Material.PAPER, "Day pass   " + Money.fmt(passPrice()), NamedTextColor.AQUA,
                "Free rides on every bus for " + Math.round(plugin.getConfig().getDouble("buses.day-pass-hours", 24)) + " h.",
                "Without one a ride is " + Money.fmt(fare()) + ".", hasPass(p) ? "You have one." : "Click to buy.");
        pass.editMeta(m -> m.setItemModel(new NamespacedKey("realmcity", PASS)));
        plugin.phone.set(s, 16, pass, () -> buyPass(p));
        plugin.phone.set(s, 22, Phone.icon(Material.ARROW, "Back", NamedTextColor.WHITE), () -> plugin.phone.open(p));
        p.openInventory(s.inv);
    }

    // ---------------------------------------------------------------------------------------------- /bus

    @Override
    public boolean onCommand(CommandSender s, Command cmd, String label, String[] a) {
        String sub = a.length == 0 ? "" : a[0].toLowerCase();
        boolean admin = s.hasPermission("realmcity.admin");
        switch (sub) {
            case "pass", "card", "ticket" -> {
                if (s instanceof Player p) buyPass(p);
            }
            case "routes", "list" -> {
                for (int r = 1; r <= 4; r++) {
                    List<String> names = new ArrayList<>();
                    for (Stop st : route(r)) names.add(st.name + (admin ? " (" + Math.round(st.x) + " " + Math.round(st.z) + ")" : ""));
                    s.sendMessage(Component.text(routeName(r) + ": ", TEXT[r - 1]).append(Component.text(String.join(" > ", names)
                            + ". " + where(runs.get(r)) + (admin && runs.get(r).bus != null ? " Bus " + runs.get(r).bus.id + " at " + (int) runs.get(r).bus.x
                            + " " + (int) runs.get(r).bus.z + ": " + plugin.traffic.why(runs.get(r).bus) : ""), NamedTextColor.GRAY)));
                }
            }
            case "replan" -> {
                if (!admin) return deny(s);
                plugin.tell(s, replan());
            }
            case "reset" -> {
                if (!admin) return deny(s);
                for (Run r : runs.values()) stopBus(r, "The buses are being reset. Sneak to get off.");
                plugin.tell(s, "Buses taken away; new ones come in about 20 s.");
            }
            case "stop" -> {
                if (!admin) return deny(s);
                if (!(s instanceof Player p)) return deny(s);
                String op = a.length > 1 ? a[1].toLowerCase() : "";
                if (op.equals("remove")) {
                    Stop st = nearest(p.getLocation(), 0);
                    if (st == null || st.distanceTo(p) > 12) {
                        plugin.deny(p, "No bus stop within 12 blocks.");
                        return true;
                    }
                    removeStop(st);
                    plugin.tell(p, "Removed the " + routeName(st.route) + " stop " + st.name + ".");
                } else if (op.equals("add") && a.length > 3) {
                    int r = route(a[2]);
                    World w = p.getWorld();
                    Roads.Graph g = plugin.roads.graphIfAny(w);
                    String name = String.join(" ", java.util.Arrays.copyOfRange(a, 3, a.length));
                    Stop st = r < 1 || g == null ? null : stopAt(w, g, r, name, p.getX(), p.getZ(), 20);
                    if (st == null) {
                        plugin.deny(p, r < 1 ? "Route 1 to 4." : "Stand on the pavement by a straight bit of road (no road within 20 blocks).");
                        return true;
                    }
                    // in the loop between the two stops it fits best (the shortest detour)
                    List<Stop> route = route(r);
                    int at = route.size();
                    double best = Double.MAX_VALUE;
                    for (int i = 0; i < route.size(); i++) {
                        Stop x = route.get(i), y = route.get((i + 1) % route.size());
                        double detour = Math.hypot(x.x - st.x, x.z - st.z) + Math.hypot(y.x - st.x, y.z - st.z) - Math.hypot(x.x - y.x, x.z - y.z);
                        if (detour < best) {
                            best = detour;
                            at = i + 1;
                        }
                    }
                    int index = at < route.size() ? stops.indexOf(route.get(at)) : route.isEmpty() ? stops.size() : stops.indexOf(route.getLast()) + 1;
                    stops.add(index, st);
                    save();
                    clearSigns();
                    plugin.tell(p, "Added " + name + " to " + routeName(r) + " (stop " + (at + 1) + " of " + (route.size() + 1) + ").");
                } else plugin.tell(p, "/bus stop add <route 1-4> <name> (stand by the road), /bus stop remove (the nearest)");
            }
            default -> {
                if (!(s instanceof Player p)) {
                    plugin.tell(s, "/bus routes, /bus replan, /bus reset");
                    return true;
                }
                Stop st = nearest(p.getLocation(), 0);
                if (st == null) {
                    plugin.deny(p, "There are no bus stops yet.");
                    return true;
                }
                gps(p, st);
                plugin.tell(p, "Wait by the sign; the bus stops and opens its door. Fare " + Money.fmt(fare()) + ", or a day pass: /bus pass ("
                        + Money.fmt(passPrice()) + "). /bus routes lists the stops." + (admin ? " Staff: /bus stop add|remove, /bus replan, /bus reset" : ""));
            }
        }
        return true;
    }

    private void removeStop(Stop st) {
        clearSigns();
        stops.remove(st);
        save();
        Run r = runs.get(st.route);
        if (r != null && r.next >= route(st.route).size()) r.next = 0;
    }

    private static int route(String s) {
        try {
            int r = Integer.parseInt(s);
            return r >= 1 && r <= 4 ? r : -1;
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    private boolean deny(CommandSender s) {
        plugin.deny(s, "Staff only (in game).");
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender s, Command cmd, String label, String[] a) {
        List<String> opts = a.length == 1 ? new ArrayList<>(List.of("pass", "routes"))
                : a.length == 2 && a[0].equalsIgnoreCase("stop") ? List.of("add", "remove")
                : a.length == 3 && a[0].equalsIgnoreCase("stop") && a[1].equalsIgnoreCase("add") ? List.of("1", "2", "3", "4") : List.of();
        if (a.length == 1 && s.hasPermission("realmcity.admin")) opts.addAll(List.of("stop", "replan", "reset"));
        List<String> out = new ArrayList<>();
        for (String o : opts) if (o.startsWith(a[a.length - 1].toLowerCase())) out.add(o);
        return out;
    }
}
