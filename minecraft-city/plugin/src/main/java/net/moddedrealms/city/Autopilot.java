package net.moddedrealms.city;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Input;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.SoundCategory;
import org.bukkit.World;
import org.bukkit.entity.Player;

/**
 * The autopilot (1.19) on the electric car ("Autopilot" at the dealer). From the phone's Autopilot app, sitting at the
 * wheel: pick a place, the GPS target, the nearest bus stop or one of your cars, and the car drives itself there on
 * the roads the NPC cars use (Traffic: lanes, junctions, traffic lights, people in the road) and pulls up at the kerb.
 * W or S takes over; getting out stops it. Away from the car: Summon brings it, empty, to the kerb nearest you.
 *
 * A dashboard screen shows "off", "on" (driving) and "arrive" (Car.screen).
 */
final class Autopilot {

    static final String MODEL = "electric";

    static final class Trip {
        final Car car;
        final UUID player;
        final String label;
        final boolean summon;
        double ax, az;
        int anchorAt, arrivedAt, jumps;

        Trip(Car car, UUID player, String label, boolean summon) {
            this.car = car;
            this.player = player;
            this.label = label;
            this.summon = summon;
        }
    }

    private final CityPlugin plugin;
    final Map<String, Trip> trips = new HashMap<>(); // car id -> where it is going

    Autopilot(CityPlugin plugin) {
        this.plugin = plugin;
    }

    boolean enabled() {
        return plugin.getConfig().getBoolean("autopilot.enabled", true);
    }

    /** Their own autopilot car nearest them (in the city, not impounded or wrecked), or null. */
    Car nearestOwn(Player p) {
        Car best = null;
        for (Car c : plugin.cars.ownedBy(p))
            if (MODEL.equals(c.model) && !c.work && c.world.equals(p.getWorld().getName())
                    && (best == null || Math.hypot(c.x - p.getX(), c.z - p.getZ()) < Math.hypot(best.x - p.getX(), best.z - p.getZ()))) best = c;
        return best;
    }

    /** Why this car can't drive itself for this player now, or null. */
    private String cant(Player p, Car c) {
        if (!enabled()) return "The autopilot is switched off in this city.";
        if (!MODEL.equals(c.model)) return "Only the Autopilot car (car dealer) drives itself.";
        if (!p.getUniqueId().toString().equals(c.owner)) return "It isn't your car.";
        if (c.wrecked()) return "It's a wreck: call a tow truck (phone, My car).";
        if (c.impoundFine != 0) return "It's at the impound lot: pay the bill first (phone, My car).";
        if (c.stolenBy != null) return "It was broken into: the autopilot is locked until it's back with you.";
        if (c.usesFuel(plugin) && c.fuel <= 0) return "The battery is flat. Call roadside rescue: phone, Fuel.";
        if (plugin.police.level(p) > 0) return "The autopilot won't drive for someone the police are after.";
        if (plugin.police.isHeld(p)) return "Not while you're under arrest.";
        return null;
    }

    // ---------------------------------------------------------------------------------------------- starting a trip

    /** Sitting at the wheel: drive to (x, z). */
    void go(Player p, Car c, String label, double x, double z) {
        p.closeInventory();
        String why = cant(p, c);
        if (why == null && c.rider(0) != p) why = "Sit in the driver's seat first (or use Summon to bring the car to you).";
        if (why == null && !plugin.licences.has(p, "B")) why = "You still need a car licence (B) to sit at the wheel of a car on autopilot.";
        if (why != null) {
            plugin.deny(p, why);
            return;
        }
        if (start(p, c, label, x, z, false)) {
            plugin.tell(p, "Autopilot on: driving to " + label + ". Press W or S to take over; it pulls up at the kerb when it gets there.");
        }
    }

    /** Away from the car: it drives itself, empty, to the kerb nearest the player. */
    void summon(Player p, Car c) {
        p.closeInventory();
        String why = cant(p, c);
        if (why == null && c.occupied()) why = "Someone is sitting in it.";
        if (why == null && Math.hypot(c.x - p.getX(), c.z - p.getZ()) > plugin.getConfig().getDouble("autopilot.summon-range", 500))
            why = "It's too far away to come by itself (" + (int) Math.hypot(c.x - p.getX(), c.z - p.getZ()) + " m). The GPS can take you to it: phone, My car.";
        if (why != null) {
            plugin.deny(p, why);
            return;
        }
        if (!c.spawned() && !bringNear(p, c)) {
            plugin.deny(p, "It can't find a road to you from where it is. Walk to it: phone, My car.");
            return;
        }
        Location kerb = plugin.jobs.kerbNear(p.getLocation());
        if (start(p, c, "you", kerb.getX(), kerb.getZ(), true)) {
            plugin.tell(p, "Your car is on its way to the kerb by you (" + (int) Math.hypot(c.x - p.getX(), c.z - p.getZ()) + " m). Wait by the road.");
        }
    }

    /** A car parked far off (not drawn), or one that went out of the loaded part of the city: it comes up a road 30 to
     *  70 blocks from them, out of sight, the one with the shortest drive to the kerb by them. */
    private boolean bringNear(Player p, Car c) {
        World w = p.getWorld();
        Roads.Graph g = plugin.roads.graphIfAny(w);
        Location kerb = plugin.jobs.kerbNear(p.getLocation());
        Roads.Lane goal = g == null ? null : g.kerbLane(kerb.getX(), kerb.getZ(), 60);
        if (goal == null) return false;
        Roads.Lane best = null;
        double bestLen = Double.MAX_VALUE;
        for (Roads.Lane l : g.lanes()) {
            if (l.length < 12 || l.edge.ring > 0) continue;
            double mx = (l.ax + l.bx) / 2, mz = (l.az + l.bz) / 2, d = Math.hypot(mx - p.getX(), mz - p.getZ());
            if (d < 30 || d > 70 || !w.isChunkLoaded((int) Math.floor(mx) >> 4, (int) Math.floor(mz) >> 4)) continue;
            if (plugin.cars.nearestPlayer(w, mx, mz) < 25 || plugin.cars.nearest(new Location(w, mx, l.y(0.5), mz), 8) != null) continue;
            List<Roads.Lane> way = l == goal ? List.of() : g.route(l, goal);
            if (way == null) continue;
            double len = l.length / 2;
            for (Roads.Lane x : way) len += x.length;
            if (len < bestLen) {
                bestLen = len;
                best = l;
            }
        }
        if (best == null) return false;
        double mx = (best.ax + best.bx) / 2, mz = (best.az + best.bz) / 2;
        if (c.spawned()) c.despawn();
        plugin.cars.moveTo(c, new Location(w, mx, best.y(0.5), mz, (float) best.yaw(), 0));
        c.spawn(plugin);
        return c.spawned();
    }

    private boolean start(Player p, Car c, String label, double x, double z, boolean summon) {
        World w = c.bukkitWorld(plugin);
        Roads.Graph g = w == null ? null : plugin.roads.graphIfAny(w);
        if (g == null || !c.spawned()) {
            plugin.deny(p, "There are no roads here for the autopilot.");
            return false;
        }
        Roads.Lane on = plugin.traffic.laneNear(g, c.x, c.z, c.yaw, 6);
        if (on == null) {
            plugin.deny(p, "Get the car onto a road first: the autopilot only drives on the city's roads.");
            return false;
        }
        Roads.Lane to = g.kerbLane(x, z, 60);
        if (to == null) {
            plugin.deny(p, "There's no road near " + label + " for the autopilot to stop on.");
            return false;
        }
        double t = Math.max(0.2, Math.min(0.8, to.progress(x, z)));
        double sx = to.ax + to.dx * to.length * t, sz = to.az + to.dz * to.length * t;
        stop(c, null);
        plugin.traffic.autopilot(c, g, on);
        if (!plugin.traffic.sendTo(c, to, sx, sz)) {
            plugin.traffic.dropAutopilot(c);
            plugin.deny(p, "The autopilot can't find a way there by road.");
            return false;
        }
        c.autopilot = true;
        c.engineOn = true;
        c.startTicks = 0;
        c.stopTicks = 0;
        c.screen("on");
        Trip trip = new Trip(c, p.getUniqueId(), label, summon);
        trip.ax = c.x;
        trip.az = c.z;
        trip.anchorAt = plugin.ticks();
        trips.put(c.id, trip);
        p.playSound(p, "realmcity:autopilot.on", SoundCategory.NEUTRAL, 1f, 1f);
        plugin.getLogger().info("Autopilot: " + p.getName() + "'s car " + c.id + (summon ? " summoned" : " to " + label) + " ("
                + Math.round(plugin.traffic.driver(c).routeLength) + " m)");
        return true;
    }

    // ---------------------------------------------------------------------------------------------- on the way

    /** Every tick, from Cars.tick: the driver pressed W or S. True if they took the wheel back. */
    boolean takeOver(Car c, Player driver) {
        Input in = driver.getCurrentInput();
        if (!in.isForward() && !in.isBackward()) return false;
        stop(c, "You took the wheel: autopilot off.");
        return true;
    }

    /** Ends a trip (a message for the owner, or null); the car is the player's again, stopped where it is. */
    void stop(Car c, String why) {
        Trip t = trips.remove(c.id);
        boolean was = c.autopilot;
        c.autopilot = false;
        plugin.traffic.dropAutopilot(c);
        if (!was) return;
        c.screen("off");
        Player p = t == null ? null : plugin.getServer().getPlayer(t.player);
        if (p != null && why != null) {
            p.playSound(p, "realmcity:autopilot.off", SoundCategory.NEUTRAL, 1f, 1f);
            plugin.tell(p, why);
        }
    }

    /** Every 5 ticks: arrivals, trips that can't go on. */
    void tick(int now) {
        for (Trip t : new java.util.ArrayList<>(trips.values())) {
            Car c = t.car;
            Traffic.Driver d = plugin.traffic.driver(c);
            Player p = plugin.getServer().getPlayer(t.player);
            if (t.arrivedAt > 0) {
                if (now - t.arrivedAt > 100) {
                    trips.remove(c.id);
                    c.screen("off");
                }
                continue;
            }
            if (t.summon && !c.spawned() && p != null && t.jumps < 2 && plugin.cars.cars.containsKey(c.id)) {
                // it went the long way round, out of the loaded part of the city: it comes up a road near them instead
                trips.remove(c.id);
                c.autopilot = false;
                plugin.traffic.dropAutopilot(c);
                Location kerb = plugin.jobs.kerbNear(p.getLocation());
                if (bringNear(p, c) && start(p, c, "you", kerb.getX(), kerb.getZ(), true)) trips.get(c.id).jumps = t.jumps + 1;
                else plugin.deny(p, "Your car can't find a way to you. Walk to it: phone, My car.");
                continue;
            }
            if (!plugin.cars.cars.containsKey(c.id) || !c.spawned() || c.wrecked() || d == null || !d.auto) {
                plugin.getLogger().info("Autopilot: car " + c.id + " stopped (" + (!plugin.cars.cars.containsKey(c.id) ? "gone" : !c.spawned() ? "not drawn"
                        : c.wrecked() ? "wrecked" : "no driver") + ")");
                stop(c, "The autopilot stopped.");
                continue;
            }
            if (p == null || p.getWorld() != c.bukkitWorld(plugin) || plugin.police.level(p) > 0) {
                stop(c, "Autopilot off.");
                continue;
            }
            if (c.usesFuel(plugin) && c.fuel <= 0) {
                stop(c, "The battery went flat on the way. Call roadside rescue: phone, Fuel.");
                continue;
            }
            if (d.atStop || t.summon && Math.abs(c.speed) < 0.03 && Math.hypot(c.x - p.getX(), c.z - p.getZ()) < 7) { // (or beside them)
                arrive(t, p, now);
                continue;
            }
            if (Math.hypot(c.x - t.ax, c.z - t.az) > 3) {
                t.ax = c.x;
                t.az = c.z;
                t.anchorAt = now;
            } else if (now - t.anchorAt > 20 * plugin.getConfig().getInt("autopilot.stuck-seconds", 40)) {
                plugin.getLogger().info("Autopilot: car " + c.id + " stuck at " + (int) c.x + " " + (int) c.z + ": " + plugin.traffic.why(c));
                stop(c, t.summon ? "Your car got stuck on its way to you, at " + (int) c.x + " " + (int) c.z + ". Walk to it: phone, My car."
                        : "The autopilot can't get through here. Take the wheel (W).");
            }
        }
    }

    private void arrive(Trip t, Player p, int now) {
        Car c = t.car;
        c.autopilot = false;
        plugin.traffic.dropAutopilot(c);
        c.screen("arrive");
        t.arrivedAt = now;
        p.playSound(p, "realmcity:autopilot.arrive", SoundCategory.NEUTRAL, 1f, 1f);
        if (t.summon) plugin.tell(p, "Your car has pulled up at the kerb, " + (int) Math.hypot(c.x - p.getX(), c.z - p.getZ()) + " m from you.");
        else plugin.tell(p, "You've arrived: " + t.label + ". The autopilot is off.");
        plugin.getLogger().info("Autopilot: car " + c.id + " arrived" + (t.summon ? " (summoned)" : " at " + t.label));
    }

    /** The action bar for someone sitting in a car on autopilot. */
    Component hud(Car c) {
        Trip t = trips.get(c.id);
        Traffic.Driver d = plugin.traffic.driver(c);
        String why = d == null || d.why.isEmpty() ? "" : "   (" + d.why.replaceAll(" [0-9a-f]{8}.*$", "").replaceAll(" car [0-9a-f-]+", "") + ")";
        return Component.text("AUTOPILOT", NamedTextColor.AQUA).append(Component.text(" to " + (t == null ? "?" : t.label) + "   "
                + (int) Math.round(Math.abs(c.speed) * 72) + " km/h" + (c.usesFuel(plugin) ? "   battery " + (int) Math.ceil(c.fuel) + "%" : "") + why, NamedTextColor.WHITE))
                .append(Component.text("   W or S to take over", NamedTextColor.DARK_GRAY));
    }

    void shutdown() {
        for (Trip t : new java.util.ArrayList<>(trips.values())) stop(t.car, null);
    }

    // ---------------------------------------------------------------------------------------------- the phone app

    void open(Player p) {
        Car in = plugin.jobs.riding(p);
        Car own = in != null && MODEL.equals(in.model) && p.getUniqueId().toString().equals(in.owner) ? in : null;
        if (own != null && own.autopilot) {
            stop(own, "Autopilot off.");
            p.closeInventory();
            return;
        }
        if (own != null && own.rider(0) == p) {
            Car car = own;
            plugin.phone.choosePlace(p, "Autopilot: where to?", (name, at) -> go(p, car, name, at[0], at[2]), () -> plugin.phone.open(p));
            Phone.Screen s = p.getOpenInventory().getTopInventory().getHolder(false) instanceof Phone.Screen sc ? sc : null;
            Buses.Stop stop = plugin.buses.nearest(p.getLocation(), 0);
            if (s != null && stop != null) plugin.phone.set(s, 4, Phone.icon(Material.PAPER, "Nearest bus stop", NamedTextColor.AQUA, stop.name,
                    (int) stop.distanceTo(p) + " m"), () -> go(p, car, "the " + stop.name + " bus stop", stop.x, stop.z));
            return;
        }
        Car mine = nearestOwn(p);
        if (mine == null) {
            plugin.deny(p, "The autopilot comes with the Autopilot car. Buy one at the car dealer (phone, Car dealer).");
            return;
        }
        summon(p, mine);
    }
}
