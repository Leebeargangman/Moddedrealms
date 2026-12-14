package net.moddedrealms.city;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.UUID;
import org.bukkit.Location;
import org.bukkit.Sound;
import org.bukkit.SoundCategory;
import org.bukkit.World;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerQuitEvent;

/**
 * Calling an NPC taxi (phone, "Call a taxi", or /taxi): a yellow taxi with an NPC driver sets off from a little way
 * off, drives the roads to the kerb nearest you and waits. Get in the back and pick where to go (the plaza, a
 * district, where your GPS points, your car); it drives you there and you pay the fare at the end: rides.taxi.base
 * plus rides.taxi.per-block for the length of the drive. Get out early and you pay for the way so far.
 */
final class Rides implements Listener, TabExecutor {

    static final class Hire {
        final UUID player;
        Car car;
        int stage;          // 0 on its way, 1 waiting at the kerb, 2 waiting for a destination, 3 driving, 4 arrived
        int since;          // tick the stage started
        String dest;
        double lastX, lastZ, length, driven;
        long fare;

        Hire(UUID player) {
            this.player = player;
        }
    }

    private final CityPlugin plugin;
    private final Random random = new Random();
    final Map<UUID, Hire> hires = new HashMap<>();

    Rides(CityPlugin plugin) {
        this.plugin = plugin;
    }

    private long base() {
        return plugin.getConfig().getLong("rides.taxi.base", 8);
    }

    private double perBlock() {
        return plugin.getConfig().getDouble("rides.taxi.per-block", 0.08);
    }

    /** True if this player has hired this NPC car (so they may get in the back). */
    boolean hiredBy(Player p, Car c) {
        Hire h = hires.get(p.getUniqueId());
        return h != null && h.car == c;
    }

    void call(Player p) {
        p.closeInventory();
        World w = plugin.city.world();
        Roads.Graph g = w == null ? null : plugin.roads.graphIfAny(w);
        if (w == null || p.getWorld() != w || g == null) {
            plugin.deny(p, "Taxis only run in Realm City.");
            return;
        }
        if (hires.containsKey(p.getUniqueId())) {
            plugin.deny(p, "Your taxi is already on its way. /taxi cancel calls it off.");
            return;
        }
        if (p.isInsideVehicle()) {
            plugin.deny(p, "Get out of the car first.");
            return;
        }
        if (plugin.money.cash(p) < base()) {
            plugin.deny(p, "A taxi starts at " + Money.fmt(base()) + " and you have " + Money.fmt(plugin.money.cash(p)) + ".");
            return;
        }
        Roads.Lane pick = g.kerbLane(p.getX(), p.getZ(), 30);
        if (pick == null) pick = g.kerbLane(p.getX(), p.getZ(), 70);
        if (pick == null) {
            plugin.deny(p, "Stand by a road so the taxi can pull up next to you.");
            return;
        }
        double ts = Math.max(0.3, Math.min(0.7, pick.progress(p.getX(), p.getZ())));
        double sx = pick.ax + pick.dx * pick.length * ts, sz = pick.az + pick.dz * pick.length * ts;
        // a taxi a little way back up the road, so it drives up to the kerb (and stays where chunks are loaded)
        Map<Integer, List<Roads.Lane>> into = new HashMap<>();
        for (Roads.Lane l : g.lanes()) into.computeIfAbsent(l.to.id, k -> new ArrayList<>()).add(l);
        Car taxi = null;
        for (int attempt = 0; attempt < 40 && taxi == null; attempt++) {
            double want = attempt < 25 ? 40 + random.nextDouble() * 40 : 20 + random.nextDouble() * 20;
            Roads.Lane l = pick;
            double back = ts * pick.length;
            for (int i = 0; i < 12 && back < want; i++) {
                List<Roads.Lane> in = new ArrayList<>(into.getOrDefault(l.from.id, List.of()));
                Roads.Lane cur = l;
                in.removeIf(x -> x.from.id == cur.to.id); // not a U-turn
                if (in.isEmpty()) break;
                l = in.get(random.nextInt(in.size()));
                back += l.length;
            }
            if (l == pick || l.length < 8 || l.edge.ring > 0) continue;
            double mx = (l.ax + l.bx) / 2, mz = (l.az + l.bz) / 2;
            if (!w.isChunkLoaded((int) Math.floor(mx) >> 4, (int) Math.floor(mz) >> 4)) continue;
            if (plugin.cars.nearest(new Location(w, mx, l.y(0.5), mz), 8) != null) continue;
            Car c = plugin.traffic.spawnOn(w, g, l, 0.4, "yellow", "i4");
            if (c == null) continue;
            if (!plugin.traffic.sendTo(c, pick, sx, sz)) {
                plugin.traffic.remove(c);
                continue;
            }
            taxi = c;
        }
        if (taxi == null) {
            plugin.deny(p, "No taxi can get to you here right now. Try from another street.");
            return;
        }
        Hire h = new Hire(p.getUniqueId());
        h.car = taxi;
        h.since = plugin.ticks();
        hires.put(h.player, h);
        plugin.traffic.drivers.get(taxi.id).hiredBy = h.player;
        plugin.city.gps.put(p.getUniqueId(), new CityPlan.Target("Your taxi", sx, pick.y(ts), sz));
        long secs = Math.round(plugin.traffic.drivers.get(taxi.id).routeLength / 2.5 + 10);
        plugin.getLogger().info("Taxi " + taxi.id + " for " + p.getName() + ": from " + (int) taxi.x + " " + (int) taxi.z + " to "
                + (int) sx + " " + (int) sz + ", " + Math.round(plugin.traffic.drivers.get(taxi.id).routeLength) + " m by road");
        plugin.tell(p, "A taxi is on its way (about " + secs + " s). It pulls up at the kerb by you: get in the back. Fares from "
                + Money.fmt(base()) + ". /taxi cancel calls it off.");
        p.playSound(p, Sound.BLOCK_NOTE_BLOCK_PLING, SoundCategory.PLAYERS, 0.6f, 1.6f);
    }

    /** Every 10 ticks. */
    void tick() {
        int now = plugin.ticks();
        for (Hire h : new ArrayList<>(hires.values())) {
            Player p = plugin.getServer().getPlayer(h.player);
            Car c = h.car;
            Traffic.Driver d = c == null ? null : plugin.traffic.drivers.get(c.id);
            if (p == null || p.getWorld() != plugin.city.world()) {
                finish(p, h, false);
                continue;
            }
            if (d == null || !plugin.cars.cars.containsKey(c.id)) {
                hires.remove(h.player);
                plugin.city.gps.remove(h.player);
                if (h.stage == 3) charge(p, h, h.driven);
                plugin.tell(p, "Your taxi had to go. " + (h.stage < 3 ? "Call another from the phone." : ""));
                continue;
            }
            boolean in = plugin.jobs.riding(p) == c;
            // went past the stop (pushed on by traffic): round the block and back
            if ((h.stage == 0 || h.stage == 3) && !d.atStop && d.stopLane != null && d.route != null && d.route.isEmpty()
                    && d.lane != d.stopLane && d.next != d.stopLane && !d.later.contains(d.stopLane))
                plugin.traffic.sendTo(c, d.stopLane, d.stopX, d.stopZ);
            switch (h.stage) {
                case 0 -> {
                    if (in) h.stage = 2;
                    else if (d.atStop) {
                        plugin.getLogger().info("Taxi " + c.id + " pulled up for " + p.getName() + " at " + (int) c.x + " " + (int) c.z
                                + " after " + (now - h.since) / 20 + " s");
                        h.stage = 1;
                        h.since = now;
                        c.sound(plugin, "car.horn", 0.7f, 1.1f);
                        plugin.tell(p, "Your taxi is here: get in the back (right-click a back door).");
                    } else if (now - h.since > 20 * 120) {
                        plugin.tell(p, "Your taxi got stuck in traffic. Sorry! Call another from the phone.");
                        finish(p, h, false);
                    }
                }
                case 1 -> {
                    if (in) {
                        h.stage = 2;
                        h.since = now;
                        choose(p, h);
                    } else if (now - h.since > 20 * 90) {
                        plugin.tell(p, "Your taxi waited 90 s and left.");
                        finish(p, h, false);
                    }
                }
                case 2 -> {
                    if (!in && now - h.since > 40) {
                        plugin.tell(p, "You got out, so the taxi has gone.");
                        finish(p, h, false);
                    } else if (in && now - h.since > 20 * 20 && (now - h.since) % (20 * 20) < 10)
                        plugin.tell(p, "Where to? /taxi opens the list again.");
                }
                case 3 -> {
                    h.driven += Math.hypot(c.x - h.lastX, c.z - h.lastZ);
                    h.lastX = c.x;
                    h.lastZ = c.z;
                    if (!in) {
                        charge(p, h, h.driven);
                        plugin.tell(p, "You got out early.");
                        finish(p, h, false);
                    } else if (d.atStop) {
                        plugin.getLogger().info("Taxi " + c.id + " dropped " + p.getName() + " at " + h.dest + " after " + (now - h.since) / 20 + " s, "
                                + Math.round(h.driven) + " m");
                        h.stage = 4;
                        h.since = now;
                        charge(p, h, h.driven);
                        plugin.tell(p, "We're here: " + h.dest + ". Sneak to get out. Thanks for riding!");
                    }
                }
                default -> {
                    if (!in || now - h.since > 20 * 30) {
                        if (in) p.leaveVehicle();
                        finish(p, h, false);
                    }
                }
            }
        }
    }

    private void choose(Player p, Hire h) {
        plugin.phone.choosePlace(p, "Taxi: where to?", (name, at) -> go(p, h, name, at), null);
    }

    private void go(Player p, Hire h, String name, double[] at) {
        p.closeInventory();
        if (hires.get(p.getUniqueId()) != h || h.stage != 2) return;
        World w = p.getWorld();
        Roads.Graph g = plugin.roads.graphIfAny(w);
        Roads.Lane drop = g == null ? null : g.kerbLane(at[0], at[2], 60);
        if (drop == null) {
            plugin.deny(p, "The taxi can't get near there. Pick somewhere else: /taxi");
            return;
        }
        double ts = Math.max(0.3, Math.min(0.7, drop.progress(at[0], at[2])));
        double sx = drop.ax + drop.dx * drop.length * ts, sz = drop.az + drop.dz * drop.length * ts;
        Traffic.Driver d = plugin.traffic.drivers.get(h.car.id);
        if (Math.hypot(sx - h.car.x, sz - h.car.z) < 25) {
            plugin.deny(p, "You're nearly there already: it's just up the road. Pick somewhere else, or sneak to get out.");
            return;
        }
        if (d == null || !plugin.traffic.sendTo(h.car, drop, sx, sz)) {
            plugin.deny(p, "The taxi can't find a way there. Pick somewhere else: /taxi");
            return;
        }
        h.length = d.routeLength;
        long estimate = base() + Math.round(h.length * perBlock());
        if (plugin.money.cash(p) < estimate) {
            plugin.traffic.sendTo(h.car, d.lane, h.car.x + d.lane.dx * 2, h.car.z + d.lane.dz * 2); // stay put
            plugin.deny(p, "That's about " + Money.fmt(estimate) + " and you have " + Money.fmt(plugin.money.cash(p)) + ". Pick somewhere nearer: /taxi");
            return;
        }
        h.dest = name;
        h.stage = 3;
        h.since = plugin.ticks();
        h.lastX = h.car.x;
        h.lastZ = h.car.z;
        h.driven = 0;
        plugin.city.gps.put(p.getUniqueId(), new CityPlan.Target("Taxi to " + name, sx, drop.y(ts), sz));
        plugin.tell(p, "To " + name + ": about " + Math.round(h.length) + " m, " + Money.fmt(estimate) + ". Sit back and enjoy the ride.");
    }

    private void charge(Player p, Hire h, double driven) {
        if (h.fare > 0) return;
        long fare = base() + Math.round(Math.max(0, driven) * perBlock());
        fare = Math.min(fare, plugin.money.cash(p));
        h.fare = Math.max(1, fare);
        plugin.money.take(p, h.fare);
        p.playSound(p, Sound.ENTITY_EXPERIENCE_ORB_PICKUP, SoundCategory.PLAYERS, 0.6f, 0.9f);
        plugin.tell(p, "Taxi fare: " + Money.fmt(h.fare) + ". You have " + Money.fmt(plugin.money.cash(p)) + ".");
    }

    private void finish(Player p, Hire h, boolean quiet) {
        hires.remove(h.player);
        plugin.city.gps.remove(h.player);
        if (h.car != null && plugin.cars.cars.containsKey(h.car.id)) plugin.traffic.unhire(h.car);
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        Hire h = hires.get(e.getPlayer().getUniqueId());
        if (h != null) finish(e.getPlayer(), h, true);
    }

    void shutdown() {
        for (Hire h : new ArrayList<>(hires.values())) finish(null, h, true);
    }

    @Override
    public boolean onCommand(CommandSender s, Command cmd, String label, String[] a) {
        if (!(s instanceof Player p)) return true;
        Hire h = hires.get(p.getUniqueId());
        if (a.length > 0 && a[0].equalsIgnoreCase("cancel")) {
            if (h == null) plugin.deny(p, "You haven't called a taxi.");
            else if (h.stage >= 3) plugin.deny(p, "You're on your way: sneak to get out (you pay for the way so far).");
            else {
                finish(p, h, false);
                plugin.tell(p, "Taxi called off.");
            }
            return true;
        }
        if (h != null && h.stage == 2 && plugin.jobs.riding(p) == h.car) choose(p, h);
        else if (h != null) {
            long m = Math.round(Math.hypot(h.car.x - p.getX(), h.car.z - p.getZ()));
            plugin.tell(p, h.stage == 0 ? "Your taxi is " + m + " m away. /taxi cancel calls it off."
                    : h.stage == 1 ? "Your taxi is waiting at the kerb, " + m + " m away: get in the back." : "You're on your way to " + h.dest + ".");
        }
        else call(p);
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender s, Command cmd, String label, String[] a) {
        return a.length == 1 && "cancel".startsWith(a[0].toLowerCase()) ? List.of("cancel") : List.of();
    }
}
