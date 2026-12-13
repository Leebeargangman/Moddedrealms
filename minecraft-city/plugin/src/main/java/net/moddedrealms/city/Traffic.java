package net.moddedrealms.city;

import io.papermc.paper.datacomponent.item.ResolvableProfile;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import net.kyori.adventure.key.Key;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Mannequin;
import org.bukkit.entity.Player;
import org.bukkit.profile.PlayerTextures;

/**
 * NPC traffic. NPC drivers (mannequins with the default player skins) drive cars along the road network: they keep
 * to the right, slow down for bends, follow the car in front at a safe gap, stop for people in the road (and honk
 * if they stay there), and take junctions one car at a time. Cars appear on roads out of sight of players and go
 * away when nobody is near.
 */
final class Traffic {

    static final class Driver {
        Roads.Lane lane, next;
        Integer holding; // the junction this driver has claimed
        int waiting, honkCooldown, slowTicks, reverseTicks;
        double reverseSteer;
        boolean turning; // a three-point turn at a dead end, onto `lane`
        int leg = 1, legTicks, legs, stuckTicks; // leg: 1 forward, -1 backward
        String passing; // the parked car being driven round
        int passTicks;
        double shift, shiftTarget; // how far left of the lane line the driver aims (to pass a parked car)
        int blockedTicks;
        String why = ""; // why the car is stopped, for /traffic
    }

    private static final String[] SKINS = {"alex", "ari", "efe", "kai", "makena", "noor", "steve", "sunny", "zuri"};

    private final CityPlugin plugin;
    private final Random random = new Random();
    final Map<String, Driver> drivers = new HashMap<>();
    private final Map<String, Map<Integer, String>> junctions = new HashMap<>(); // world -> node -> car id

    Traffic(CityPlugin plugin) {
        this.plugin = plugin;
    }

    boolean enabled() {
        return plugin.getConfig().getBoolean("traffic.enabled", true);
    }

    // ---------------------------------------------------------------------------------------------- spawning

    void tick(int now) {
        if (now % 40 != 0) return;
        if (!enabled()) return;
        int max = plugin.getConfig().getInt("traffic.max-cars", 14);
        for (World w : plugin.getServer().getWorlds()) {
            Roads.Graph g = plugin.roads.graphIfAny(w);
            if (g == null || w.getPlayers().isEmpty()) continue;
            int count = 0;
            for (Car c : plugin.cars.cars.values()) if (c.npc && c.world.equals(w.getName())) count++;
            for (int tries = 0; tries < 2 && count < max; tries++) if (spawnNear(w, g, null) != null) count++;
        }
        // stuck or orphaned NPC cars go
        for (Car c : new ArrayList<>(plugin.cars.cars.values())) {
            if (!c.npc) continue;
            World w = c.bukkitWorld(plugin);
            // stuck: gone after 30 s out of a player's way, or after 90 s regardless
            double far = plugin.cars.nearestPlayer(w, c.x, c.z);
            if (!drivers.containsKey(c.id) || (c.stillTicks > 600 && far > 24) || c.stillTicks > 1800
                    || far > plugin.getConfig().getDouble("traffic.despawn-distance", 128)) remove(c);
        }
    }

    /** Puts one NPC car on a lane near a player (out of sight), or near a spot. */
    Car spawnNear(World w, Roads.Graph g, Location near) {
        List<Roads.Lane> lanes = g.lanes();
        if (lanes.isEmpty()) return null;
        List<Player> players = w.getPlayers();
        double min = near != null ? 0 : plugin.getConfig().getDouble("traffic.spawn-min", 32);
        double max = near != null ? 48 : plugin.getConfig().getDouble("traffic.spawn-max", 90);
        for (int attempt = 0; attempt < 24; attempt++) {
            Roads.Lane lane = lanes.get(random.nextInt(lanes.size()));
            if (lane.length < 6) continue;
            double t = 0.25 + random.nextDouble() * 0.5;
            double x = lane.ax + (lane.bx - lane.ax) * t, z = lane.az + (lane.bz - lane.az) * t;
            Location ref = near != null ? near : players.get(random.nextInt(players.size())).getLocation();
            double d = Math.hypot(ref.getX() - x, ref.getZ() - z);
            if (d < min || d > max) continue;
            if (near == null && plugin.cars.nearestPlayer(w, x, z) < min) continue;
            if (!w.isChunkLoaded((int) Math.floor(x) >> 4, (int) Math.floor(z) >> 4)) continue;
            Car close = plugin.cars.nearest(new Location(w, x, lane.y(t), z), 9);
            if (close != null) continue;
            double y = Car.groundAt(w, x, z, lane.y(t) + 1);
            if (Math.abs(y - lane.y(t)) > 2) continue;
            List<String> colours = plugin.catalog.colours;
            Car c = plugin.cars.add(null, colours.get(random.nextInt(colours.size())), new Location(w, x, y, z, (float) lane.yaw(), 0), true);
            c.locked = true;
            c.spawn(plugin);
            c.engineOn = true;
            c.engine = randomEngine();
            c.rpm = plugin.catalog.engine(c.engine).idle;
            c.speed = 0.2;
            Driver dr = new Driver();
            dr.lane = lane;
            dr.next = choose(g, lane);
            drivers.put(c.id, dr);
            seatDriver(c);
            return c;
        }
        return null;
    }

    /** NPC traffic is mostly everyday cars, with the odd diesel, V8 or sports car. */
    private String randomEngine() {
        String[] kinds = {"i4", "i3", "diesel", "v8", "flat6"};
        double[] weight = {0.45, 0.2, 0.15, 0.12, 0.08};
        double x = random.nextDouble();
        for (int i = 0; i < kinds.length; i++) {
            if ((x -= weight[i]) < 0 && plugin.catalog.engines.containsKey(kinds[i])) return kinds[i];
        }
        return plugin.catalog.defaultEngine;
    }

    private void seatDriver(Car c) {
        var seat = c.seat(plugin, 0);
        String skin = SKINS[random.nextInt(SKINS.length)];
        boolean slim = random.nextBoolean();
        Mannequin m = seat.getWorld().spawn(seat.getLocation(), Mannequin.class, mm -> {
            mm.setProfile(ResolvableProfile.resolvableProfile().skinPatch(sp -> sp
                    .body(Key.key("minecraft", "entity/player/" + (slim ? "slim/" : "wide/") + skin))
                    .model(slim ? PlayerTextures.SkinModel.SLIM : PlayerTextures.SkinModel.CLASSIC)).build());
            mm.setDescription(null);
            mm.setImmovable(true);
            mm.setInvulnerable(true);
            mm.setSilent(true);
            mm.setPersistent(false);
            mm.setGravity(false);
            mm.getPersistentDataContainer().set(plugin.kKind, org.bukkit.persistence.PersistentDataType.STRING, "driver");
        });
        seat.addPassenger(m);
        c.npcDriver = m;
    }

    void remove(Car c) {
        Driver d = drivers.remove(c.id);
        if (d != null) release(c, d);
        plugin.cars.remove(c);
    }

    void clear() {
        for (Car c : new ArrayList<>(plugin.cars.cars.values())) if (c.npc) remove(c);
        junctions.clear();
    }

    private Roads.Lane choose(Roads.Graph g, Roads.Lane from) {
        List<Roads.Lane> options = new ArrayList<>();
        for (Roads.Lane l : g.from(from.to.id)) if (l.to.id != from.from.id) options.add(l);
        if (options.isEmpty()) options.addAll(g.from(from.to.id)); // a dead end: turn round
        return options.isEmpty() ? null : options.get(random.nextInt(options.size()));
    }

    // ---------------------------------------------------------------------------------------------- driving

    /** Sets an NPC car's controls for this tick. */
    void drive(Car c, int now) {
        Driver d = drivers.get(c.id);
        World w = c.bukkitWorld(plugin);
        Roads.Graph g = w == null ? null : plugin.roads.graphIfAny(w);
        Car.Controls k = c.controls;
        k.clear();
        if (d == null || g == null || d.lane == null || c.npcDriver == null || !c.npcDriver.isValid()) {
            k.brake = 1;
            return;
        }
        if (g.out == null) g.rebuild();
        if (d.reverseTicks > 0) { // backing up to get round something
            d.reverseTicks--;
            if (c.speed > 0.02) k.brake = 1;
            else {
                k.reverse = true;
                k.throttle = 0.7;
                k.steer = d.reverseSteer;
            }
            return;
        }
        // move on to the next lane once past the end of this one
        double t = d.lane.progress(c.x, c.z);
        double toEnd = Math.hypot(d.lane.bx - c.x, d.lane.bz - c.z);
        if ((t >= 1 || toEnd < 2.0) && d.next != null) {
            boolean back = d.next.from == d.lane.to && d.next.to == d.lane.from;
            d.lane = d.next;
            d.next = choose(g, d.lane);
            t = d.lane.progress(c.x, c.z);
            d.passing = null;
            d.shiftTarget = 0;
            if (back) { // a dead end: turn round onto the other side of the road
                d.turning = true;
                d.leg = 1;
                d.legTicks = d.legs = d.stuckTicks = 0;
            }
        }
        if (d.turning) {
            turnRound(c, d, w);
            return;
        } else if (t >= 1 && d.next == null) {
            k.brake = 1;
            return;
        }
        double v = Math.abs(c.speed);
        Catalog cat = plugin.catalog;
        double wheelbase = (cat.wheels.get(2)[2] - cat.wheels.get(0)[2]) / 16 * cat.carScale;
        // steering: aim at a point a little way down the road (pure pursuit)
        double look = 3.5 + v * 8;
        double[] target = pointAhead(d, t, look);
        // passing a parked car: aim to the left of the lane line
        d.shift += Math.max(-0.06, Math.min(0.06, d.shiftTarget - d.shift));
        target[0] += d.lane.dz * d.shift;
        target[1] -= d.lane.dx * d.shift;
        d.why = "";
        double rx = target[0] - c.x, rz = target[1] - c.z;
        double[] f = c.forward(), l = c.left();
        double along = rx * f[0] + rz * f[1], side = rx * l[0] + rz * l[1];
        double alpha = Math.atan2(-side, Math.max(0.1, along)); // + = to the right
        double delta = Math.toDegrees(Math.atan(2 * wheelbase * Math.sin(alpha) / Math.max(2, Math.hypot(rx, rz))));
        k.steer = Math.max(-1, Math.min(1, delta / c.maxSteer(cat)));
        if (along < 0) k.steer = Math.signum(-side + 0.001); // facing away: full lock round

        // speed: the road's limit, less for bends, stops for what is ahead
        double want = d.lane.edge.speed > 0 ? d.lane.edge.speed : plugin.getConfig().getDouble("traffic.speed", 0.5);
        double toNode = Math.hypot(d.lane.to.x - c.x, d.lane.to.z - c.z);
        if (d.next != null) {
            double turn = Math.toDegrees(Math.acos(Math.max(-1, Math.min(1, d.lane.dx * d.next.dx + d.lane.dz * d.next.dz))));
            if (toNode < 6 + v * 16) {
                if (turn > 120) want = Math.min(want, 0.15);
                else if (turn > 60) want = Math.min(want, 0.24);
                else if (turn > 25) want = Math.min(want, 0.34);
            }
        }
        if (Math.abs(alpha) > 0.6) want = Math.min(want, 0.2);
        // junctions: one car at a time
        Map<Integer, String> held = junctions.computeIfAbsent(c.world, x -> new HashMap<>());
        if (d.holding != null && d.holding != d.lane.to.id) {
            Roads.Node n = g.nodes.get(d.holding);
            if (n == null || Math.hypot(n.x - c.x, n.z - c.z) > 7) release(c, d);
        }
        if (g.degree(d.lane.to.id) >= 3 && toNode < 10) {
            String holder = held.get(d.lane.to.id);
            Car other = holder == null ? null : plugin.cars.cars.get(holder);
            boolean free = holder == null || holder.equals(c.id) || other == null || !other.spawned()
                    || Math.hypot(other.x - d.lane.to.x, other.z - d.lane.to.z) > 14;
            if (free || d.waiting > 140) {
                held.put(d.lane.to.id, c.id);
                d.holding = d.lane.to.id;
                d.waiting = 0;
            } else {
                d.waiting++;
                want = Math.min(want, toNode < 7.5 ? 0 : 0.15);
                d.why = "waiting at a junction";
            }
        }
        // the car or person in front
        double check = 5 + v * 18;
        boolean person = false;
        Car blocker = null;
        double blockerGap = 1e9;
        for (Car o : plugin.cars.cars.values()) {
            if (o == c || !o.spawned() || !o.world.equals(c.world) || o.id.equals(d.passing)) continue;
            double ox = o.x - c.x, oz = o.z - c.z;
            if (Math.abs(ox) > check + 5 || Math.abs(oz) > check + 5) continue;
            double a = ox * f[0] + oz * f[1], s = ox * l[0] + oz * l[1];
            if (a <= 0 || a > check + 4.5 || Math.abs(s) > 1.5) continue;
            double gap = a - c.halfLength(cat) * 2;
            want = Math.min(want, Math.max(0, (gap - 1.2) * 0.06));
            if (gap < blockerGap) {
                blockerGap = gap;
                blocker = o;
            }
        }
        if (blocker != null && want < 0.02) d.why = "behind car " + blocker.id;
        want = pass(c, d, blocker, blockerGap, want, cat);
        if (want < 0) { // a parked car blocks the way to a dead end: turn round here instead of squeezing past
            d.lane = d.next;
            d.next = choose(g, d.lane);
            d.passing = null;
            d.shiftTarget = 0;
            d.turning = true;
            d.leg = 1;
            d.legTicks = d.legs = d.stuckTicks = 0;
            k.brake = 1;
            return;
        }
        for (Entity e : w.getNearbyEntities(new Location(w, c.x + f[0] * check / 2, c.y + 1, c.z + f[1] * check / 2), check / 2 + 1, 2, check / 2 + 1)) {
            if (!(e instanceof LivingEntity) || e instanceof Mannequin || e instanceof org.bukkit.entity.ArmorStand
                    || (e instanceof Player pl && pl.getGameMode() == org.bukkit.GameMode.SPECTATOR)) continue;
            if (e.getVehicle() != null) continue;
            double ox = e.getX() - c.x, oz = e.getZ() - c.z;
            double a = ox * f[0] + oz * f[1], s = ox * l[0] + oz * l[1];
            if (a <= 0 || Math.abs(s) > 1.6) continue;
            double gap = a - c.halfLength(cat) - 0.6;
            double limit = Math.max(0, (gap - 1.0) * 0.06);
            if (limit < want) {
                want = limit;
                person = true;
                if (want < 0.02) d.why = e instanceof Player ? "someone in the road" : "an animal in the road";
            }
            // animals and other mobs get a honk and then a nudge off the road
            if (!(e instanceof Player) && gap < 2.5 && d.honkCooldown > 30)
                e.setVelocity(new org.bukkit.util.Vector(l[0], 0.25, l[1]).multiply(s >= 0 ? 0.45 : -0.45));
        }
        if (person && want == 0 && v < 0.02) {
            if (++d.honkCooldown > 50) {
                c.sound(plugin, "car.horn", 1f, 1f);
                d.honkCooldown = 0;
            }
        } else d.honkCooldown = Math.max(0, d.honkCooldown - 1);

        // can't make the turn (a dead end, a tight corner, a kerb in the way): back up with the wheels the other way
        if (want > 0.1 && v < 0.06) d.slowTicks++;
        else d.slowTicks = 0;
        if (d.slowTicks > 20) {
            d.slowTicks = 0;
            d.reverseTicks = 28;
            d.reverseSteer = -Math.signum(k.steer == 0 ? 1 : k.steer);
        }

        double diff = want - c.speed;
        if (diff > 0.01) k.throttle = Math.max(0.15, Math.min(1, diff * 12));
        else if (diff < -0.01) k.brake = Math.max(0.1, Math.min(1, -diff * 10));
        if (want == 0 && v < 0.03) k.brake = 1;
    }

    /**
     * A three-point turn onto d.lane, which runs back the way the car came on the other side of the road: forward
     * with full left lock until the nose reaches the far kerb, back with full right lock until the tail reaches the
     * near kerb, and again until the car points down the lane. Gives up after eight legs (the car is then removed as
     * stuck if it can't move on).
     */
    private void turnRound(Car c, Driver d, World w) {
        Car.Controls k = c.controls;
        Catalog cat = plugin.catalog;
        Roads.Lane L = d.lane;
        double[] f = c.forward();
        double heading = Math.toDegrees(Math.acos(Math.max(-1, Math.min(1, f[0] * L.dx + f[1] * L.dz))));
        if (heading < 30 || d.legs >= 8) {
            d.turning = false;
            return;
        }
        double hl = c.halfLength(cat);
        double px = c.x + f[0] * hl * d.leg, pz = c.z + f[1] * hl * d.leg; // the end of the car that leads
        double right = (px - L.ax) * -L.dz + (pz - L.az) * L.dx; // how far right of the lane it is
        double along = (px - L.ax) * L.dx + (pz - L.az) * L.dz; // how far down the lane (behind the dead end < 0)
        double gap = Roads.LANE_OFFSET * 2;
        boolean atKerb = d.leg > 0 ? (right > 1.4 || along < -2.5) : right < -(gap + 1.4);
        // someone at the end that leads: wait
        boolean someone = false;
        for (Entity e : w.getNearbyEntities(new Location(w, px, c.y + 1, pz), 1.8, 2, 1.8))
            if (e instanceof LivingEntity && !(e instanceof Mannequin) && !(e instanceof org.bukkit.entity.ArmorStand) && e.getVehicle() == null
                    && !(e instanceof Player pl && pl.getGameMode() == org.bukkit.GameMode.SPECTATOR)) someone = true;
        double v = Math.abs(c.speed);
        d.why = "turning round (" + (d.legs + 1) + (d.leg > 0 ? ", forward)" : ", back)");
        d.legTicks++;
        if (d.legTicks > 8 && v < 0.01) d.stuckTicks++;
        else d.stuckTicks = 0;
        if (!someone && (atKerb || d.legTicks > 70 || d.stuckTicks > 10)) {
            d.leg = -d.leg;
            d.legTicks = d.stuckTicks = 0;
            d.legs++;
        }
        k.steer = d.leg > 0 ? -1 : 1; // left going forward, right going back
        boolean wrongWay = d.leg > 0 ? c.speed < -0.01 : c.speed > 0.01;
        if (someone || wrongWay) {
            k.brake = 1;
            d.stuckTicks = 0;
            return;
        }
        k.reverse = d.leg < 0;
        k.throttle = v < 0.1 ? 0.55 : 0;
    }

    /**
     * Driving round a parked car: after waiting a moment behind a car that isn't going anywhere (a parked player car,
     * or an NPC car stuck for a long time; never a queue), pull out to the left far enough to clear it, once nothing
     * is coming the other way, and pull back in once past it. Returns the speed to aim for.
     */
    private double pass(Car c, Driver d, Car blocker, double blockerGap, double want, Catalog cat) {
        Roads.Lane L = d.lane;
        double leftX = L.dz, leftZ = -L.dx;
        if (d.passing != null) {
            Car p = plugin.cars.cars.get(d.passing);
            double behind = p == null ? 1e9 : -((p.x - c.x) * L.dx + (p.z - c.z) * L.dz);
            if (p == null || !p.spawned() || behind > c.halfLength(cat) * 2 + 1.5) { // past it: back into the lane
                d.passing = null;
                d.shiftTarget = 0;
            } else if (++d.passTicks > 240) { // taking too long: something else is in the way
                d.passing = null;
                d.shiftTarget = 0;
            } else if (d.shift < 0.8 && oncoming(c, d)) {
                d.why = "waiting to pass car " + d.passing;
                return 0;
            } else {
                d.why = "passing car " + d.passing;
                return Math.min(Math.max(want, 0.12), 0.2);
            }
            return want;
        }
        double[] cf = c.forward();
        boolean lined = cf[0] * L.dx + cf[1] * L.dz > 0.9; // only pass once lined up with the lane (not mid-turn)
        boolean parked = lined && blocker != null && Math.abs(blocker.speed) < 0.02
                && (blocker.npc ? blocker.stillTicks > 300 : blocker.rider(0) == null);
        if (!parked || want > 0.02) {
            d.blockedTicks = 0;
            return want;
        }
        if (++d.blockedTicks < 30) return want;
        d.blockedTicks = 0;
        // nothing to pass into when the road ends just past it: turn round (the caller does)
        boolean deadEnd = d.next != null && d.next.from == L.to && d.next.to == L.from;
        double toEnd = Math.hypot(L.bx - c.x, L.bz - c.z);
        if (deadEnd && toEnd < blockerGap + c.halfLength(cat) * 4 + 6) return -1;
        // how far left the blocker sits from our lane line, and how far left we need to be to clear it
        double bs = (blocker.x - L.ax) * leftX + (blocker.z - L.az) * leftZ;
        d.shiftTarget = Math.max(1.0, Math.min(3.6, bs + c.halfWidth(cat) * 2 + 0.45));
        d.passing = blocker.id;
        d.passTicks = 0;
        if (blockerGap < 3) { // too close to steer out: back up a little first
            d.reverseTicks = 14;
            d.reverseSteer = 0;
        }
        return want;
    }

    /** A car coming the other way on our left within the next 30 blocks, or one standing in the gap we'd use. */
    private boolean oncoming(Car c, Driver d) {
        Roads.Lane L = d.lane;
        for (Car o : plugin.cars.cars.values()) {
            if (o == c || !o.spawned() || !o.world.equals(c.world) || o.id.equals(d.passing)) continue;
            double ox = o.x - c.x, oz = o.z - c.z;
            double a = ox * L.dx + oz * L.dz, s = ox * L.dz - oz * L.dx;
            if (a < -2 || a > 30 || s < 0.6 || s > 6) continue;
            double[] of = o.forward();
            if (Math.abs(o.speed) < 0.02 ? a < 12 : of[0] * L.dx + of[1] * L.dz < -0.3) return true; // moving towards us, or parked in the gap
        }
        return false;
    }

    /** The point `dist` blocks ahead along the lanes, from progress t on the current lane. */
    private static double[] pointAhead(Driver d, double t, double dist) {
        Roads.Lane l = d.lane;
        double left = l.length * (1 - Math.max(0, t));
        if (dist <= left || d.next == null) {
            double f = Math.min(1, Math.max(0, t) + dist / l.length);
            return new double[]{l.ax + (l.bx - l.ax) * f, l.az + (l.bz - l.az) * f};
        }
        Roads.Lane n = d.next;
        double f = Math.min(1, (dist - left) / n.length);
        return new double[]{n.ax + (n.bx - n.ax) * f, n.az + (n.bz - n.az) * f};
    }

    private void release(Car c, Driver d) {
        if (d.holding == null) return;
        Map<Integer, String> held = junctions.get(c.world);
        if (held != null && c.id.equals(held.get(d.holding))) held.remove(d.holding);
        d.holding = null;
    }
}
