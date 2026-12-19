package net.moddedrealms.city;

import io.papermc.paper.datacomponent.item.ResolvableProfile;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import net.kyori.adventure.key.Key;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.SoundCategory;
import org.bukkit.World;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Mannequin;
import org.bukkit.entity.Player;
import org.bukkit.profile.PlayerTextures;

/**
 * NPC traffic. NPC drivers (mannequins with the default player skins) drive cars along the road network: they keep
 * to the right, slow down for bends, follow the car in front at a safe gap, stop for people in the road (and honk
 * if they stay there, and shoo animals off the road), and share a junction only with cars whose way through it
 * doesn't cross theirs. At a roundabout, cars on it go round without stopping and cars coming in give way to them.
 * They drive round parked cars and buses at their stops, and overtake slow vehicles (scooters, a slow driver) when
 * the other side of the road is clear, or change into the inside lane on roads with two lanes each way. Cars appear on roads out of sight of players and go away when nobody is near.
 */
final class Traffic {

    static final class Driver {
        Roads.Lane lane, next;
        final List<Roads.Lane> later = new ArrayList<>(); // the lanes after next, so the car can look round bends
        Integer holding; // the junction this driver has claimed
        boolean holdPassed; // and has driven through its middle
        int holdSince;
        int waiting, honkCooldown, slowTicks, reverseTicks, faceOff;
        int laneTicks; // since it last reached a point of the road
        double reverseSteer;
        boolean turning; // a three-point turn at a dead end, onto `lane`
        boolean handbrakeTurn; // (a police car turning round at speed: the tail swung round)
        int leg = 1, legTicks, legs, stuckTicks; // leg: 1 forward, -1 backward
        String passing; // the parked car being driven round
        int passTicks;
        boolean overtaking; // (1.20) and it is moving: a slow car, a scooter, a bus pulling away; passed at speed
        double shift, shiftTarget; // how far left of the lane line the driver aims (to pass a parked car)
        int blockedTicks, animalTicks;
        String why = ""; // why the car is stopped, for /traffic
        // a hired taxi (Rides): the lanes still to follow, and where to pull up
        java.util.ArrayDeque<Roads.Lane> route;
        Roads.Lane stopLane;
        double stopX, stopZ, routeLength;
        boolean atStop;
        java.util.UUID hiredBy;
        // police business (Police): a suspect fleeing (fast, through junctions), a police car chasing a car or a
        // player, a roadblock or stopped police car that stays put, and cars that are never tidied away
        boolean flee, parked, keep;
        Car chaseCar;
        java.util.UUID chasePlayer;
        double[] chaseSpot; // after someone on foot: where they are
        int rerouteAt, uturnAt;
        boolean targetOffRoad;
        int moves, lastMove; // jumps to a quiet road after getting stuck, and when the last one was
        double anchorX, anchorZ; // where the car was when it last got 3 blocks anywhere, and when (stuck check)
        int anchorTick;
        boolean auto;     // a player's car on autopilot (Autopilot): no NPC at the wheel, never tidied away
        boolean pullOver; // a police car pulling someone over for a ticket: it follows them, no PIT
    }

    static final String[] SKINS = {"alex", "ari", "efe", "kai", "makena", "noor", "steve", "sunny", "zuri"};

    private final CityPlugin plugin;
    private final Random random = new Random();
    final Map<String, Driver> drivers = new HashMap<>();
    // world -> junction point -> the cars in it, each with its path through it
    private final Map<String, Map<Integer, Map<String, double[][]>>> junctions = new HashMap<>();
    int stuckRemoved, stuckMoved; // NPC cars taken away / moved to a quiet road because they were stuck (since the start), for /traffic

    Traffic(CityPlugin plugin) {
        this.plugin = plugin;
    }

    boolean enabled() {
        return plugin.getConfig().getBoolean("traffic.enabled", true);
    }

    // ---------------------------------------------------------------------------------------------- spawning

    void tick(int now) {
        if (now % 2 == 0) lights(now);
        if (now % 40 != 0) return;
        if (!enabled()) return;
        int max = plugin.getConfig().getInt("traffic.max-cars", 14);
        for (World w : plugin.getServer().getWorlds()) {
            Roads.Graph g = plugin.roads.graphIfAny(w);
            if (g == null || w.getPlayers().isEmpty()) continue;
            int count = 0;
            for (Car c : plugin.cars.cars.values()) if (c.npc && c.world.equals(w.getName())) count++;
            for (int tries = 0; tries < 2 && count < max; tries++) if (spawnNear(w, g, null) != null) count++;
            // now and then an emergency car on a call, siren on
            double every = plugin.getConfig().getDouble("traffic.emergency-every", 150);
            if (every > 0 && random.nextDouble() < 40.0 / (every * 20) && emergencies(w) == 0) spawnEmergency(w, g, null, null);
        }
        // stuck NPC cars jump to a quiet road nearby (or go, if there is none); orphaned or far-off ones go
        int stillLimit = (int) (plugin.getConfig().getDouble("traffic.stuck-seconds", 20) * 20);
        int nearLimit = (int) (plugin.getConfig().getDouble("traffic.stuck-seconds-near-player", 45) * 20);
        double despawn = plugin.getConfig().getDouble("traffic.despawn-distance", 128);
        boolean log = plugin.getConfig().getBoolean("traffic.log-stuck", false);
        for (Car c : new ArrayList<>(plugin.cars.cars.values())) {
            if (!c.npc) continue;
            World w = c.bukkitWorld(plugin);
            double far = plugin.cars.nearestPlayer(w, c.x, c.z);
            Driver d = drivers.get(c.id);
            if (d != null && (d.anchorTick == 0 || Math.hypot(c.x - d.anchorX, c.z - d.anchorZ) > 3)) {
                d.anchorX = c.x;
                d.anchorZ = c.z;
                d.anchorTick = now;
            }
            if (d != null && (d.hiredBy != null || held(d))) continue; // (police business stays put)
            // stuck: not 3 blocks further on in 20 s out of a player's way (45 s next to one; creeping or rocking
            // counts as stuck too), or a minute on one stretch of road without getting to its end (two next to a player)
            int stillFor = d == null ? 0 : now - d.anchorTick;
            boolean stuck = d != null && ((stillFor > stillLimit && far > 24) || stillFor > nearLimit
                    || (d.laneTicks > 1200 && far > 24) || d.laneTicks > 2400);
            if (stuck) {
                String was = log ? "stuck NPC car " + c.id + " at " + (int) c.x + " " + (int) c.z + " heading for point "
                        + (d.lane == null ? "-" : d.lane.to.id) + ": " + d.why + describe(d.why) + (c.bump != null ? " / " + c.bump : "")
                        + (d.turning ? " / turning round" : "") + (d.passing != null ? " / passing " + d.passing : "") : null;
                double[] to = relocate(c, d, w, w == null ? null : plugin.roads.graphIfAny(w), now);
                if (to != null) {
                    stuckMoved++;
                    if (log) plugin.getLogger().info(was + " -> moved to " + (int) to[0] + " " + (int) to[1] + " (" + (int) to[2] + " cars within 40)");
                } else {
                    stuckRemoved++;
                    if (log) plugin.getLogger().info(was + " -> taken away (nowhere quiet nearby)");
                    remove(c);
                }
                continue;
            }
            if (d == null || far > despawn) remove(c);
        }
    }

    /**
     * A stuck NPC car jumps to a quiet stretch of road near where it was: 30 to 120 blocks away, 32 or more from every
     * player (so nobody sees it appear) but close enough to one to stay, and with as few cars about as possible. It
     * drives on from there. Returns {x, z, cars within 40 blocks}, or null if there is nowhere good or the car has
     * already been moved three times in two minutes (then it goes instead).
     */
    double[] relocate(Car c, Driver d, World w, Roads.Graph g, int now) {
        if (w == null || g == null || d == null || d.hiredBy != null || d.stopLane != null || held(d) || d.parked || !c.spawned()) return null;
        if (now - d.lastMove > 2400) d.moves = 0;
        if (d.moves >= 3) return null;
        double min = plugin.getConfig().getDouble("traffic.unstick-min", 30), max = plugin.getConfig().getDouble("traffic.unstick-max", 120);
        double keep = plugin.getConfig().getDouble("traffic.despawn-distance", 128) - 16;
        List<Car> others = new ArrayList<>();
        for (Car o : plugin.cars.cars.values()) if (o != c && o.world.equals(c.world)) others.add(o);
        List<Roads.Lane> lanes = g.lanes();
        List<double[]> spots = new ArrayList<>(); // x, z, score, lane, cars within 40
        for (int i = 0; i < lanes.size(); i++) {
            Roads.Lane lane = lanes.get(i);
            if (lane.length < 16 || lane.edge.ring > 0) continue;
            double x = (lane.ax + lane.bx) / 2, z = (lane.az + lane.bz) / 2;
            double dist = Math.hypot(x - c.x, z - c.z);
            if (dist < min || dist > max) continue;
            double player = plugin.cars.nearestPlayer(w, x, z);
            if (player < 32 || player > keep) continue;
            if (!w.isChunkLoaded((int) Math.floor(x) >> 4, (int) Math.floor(z) >> 4)) continue;
            int near = 0;
            double closest = Double.MAX_VALUE;
            for (Car o : others) {
                double od = Math.hypot(o.x - x, o.z - z);
                if (od < 40) near++;
                closest = Math.min(closest, od);
            }
            if (closest < 14) continue;
            spots.add(new double[]{x, z, near * 40 + dist * 0.25 + random.nextDouble() * 8, i, near});
        }
        spots.sort(Comparator.comparingDouble(s -> s[2]));
        for (int k = 0; k < Math.min(6, spots.size()); k++) {
            double[] s = spots.get(k);
            Roads.Lane lane = lanes.get((int) s[3]);
            double y = Car.groundAt(w, s[0], s[1], lane.y(0.5) + 1);
            if (Math.abs(y - lane.y(0.5)) > 2) continue;
            release(c, d);
            d.lane = lane;
            d.later.clear();
            d.next = choose(g, lane);
            plan(g, d);
            d.holdPassed = false;
            d.waiting = d.slowTicks = d.reverseTicks = d.faceOff = d.laneTicks = d.passTicks = d.blockedTicks = d.animalTicks = 0;
            d.turning = false;
            d.leg = 1;
            d.legTicks = d.legs = d.stuckTicks = 0;
            endPass(d);
            d.shift = 0;
            d.why = "";
            d.moves++;
            d.lastMove = now;
            d.anchorX = s[0];
            d.anchorZ = s[1];
            d.anchorTick = now;
            c.x = s[0];
            c.y = y;
            c.z = s[1];
            c.yaw = (float) lane.yaw();
            c.speed = c.vy = c.steer = 0;
            c.stillTicks = 0;
            c.bump = null;
            c.place(plugin);
            return new double[]{s[0], s[1], s[4]};
        }
        return null;
    }

    /** Puts one NPC car on a lane near a player (out of sight), or near a spot. */
    static final String[] SERVICES = {"police", "ambulance", "fire"};

    private int emergencies(World w) {
        int n = 0;
        for (Car c : plugin.cars.cars.values()) if (c.service != null && c.world.equals(w.getName())) n++;
        return n;
    }

    /** An emergency car (police, ambulance or fire, random if null) on a road 40 to 90 blocks from a player (or
     *  `near`), siren on. */
    Car spawnEmergency(World w, Roads.Graph g, Location near, String service) {
        if (service == null) service = SERVICES[random.nextInt(SERVICES.length)];
        List<Player> players = w.getPlayers();
        if (players.isEmpty() && near == null) return null;
        Location ref = near != null ? near : players.get(random.nextInt(players.size())).getLocation();
        List<Roads.Lane> lanes = new ArrayList<>();
        for (Roads.Lane lane : g.lanes()) {
            if (lane.length < 12 || lane.edge.ring > 0) continue;
            double d = Math.hypot(ref.getX() - (lane.ax + lane.bx) / 2, ref.getZ() - (lane.az + lane.bz) / 2);
            if (d >= (near != null ? 12 : 40) && d <= (near != null ? 75 : 90)) lanes.add(lane);
        }
        if (lanes.isEmpty()) return null;
        for (int attempt = 0; attempt < 30; attempt++) {
            Roads.Lane lane = lanes.get(random.nextInt(lanes.size()));
            double x = (lane.ax + lane.bx) / 2, z = (lane.az + lane.bz) / 2;
            if (!w.isChunkLoaded((int) Math.floor(x) >> 4, (int) Math.floor(z) >> 4)) continue;
            if (plugin.cars.nearest(new Location(w, x, lane.y(0.5), z), 9) != null) continue;
            String colour = switch (service) {
                case "police" -> "black";
                case "fire" -> "red";
                default -> "white";
            };
            Car c = spawnOn(w, g, lane, 0.5, colour, service.equals("police") ? "v8" : "diesel", service);
            if (c != null) return c;
        }
        return null;
    }

    /** An NPC car 20 to 80 blocks back up the road from (sx, sz) on `pick` (`ts` of the way along it), already sent
     *  there to pull up (a taxi, an ambulance). Null if there is no room on a loaded road. */
    Car spawnUpRoad(World w, Roads.Graph g, Roads.Lane pick, double ts, double sx, double sz, String colour, String engine, String service) {
        Map<Integer, List<Roads.Lane>> into = new HashMap<>();
        for (Roads.Lane l : g.lanes()) into.computeIfAbsent(l.to.id, k -> new ArrayList<>()).add(l);
        for (int attempt = 0; attempt < 40; attempt++) {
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
            Car c = spawnOn(w, g, l, 0.4, colour, engine, service);
            if (c == null) continue;
            if (!sendTo(c, pick, sx, sz)) {
                remove(c);
                continue;
            }
            return c;
        }
        return null;
    }

    /** Flashing roof lights and the siren: police wail fast, ambulances and fire cars a slower two-tone. */
    private void lights(int now) {
        for (Car c : plugin.cars.cars.values()) {
            if (c.service == null || !c.spawned()) continue;
            boolean police = c.service.equals("police");
            int period = police ? 6 : 10;
            boolean a = (now / period) % 2 == 0;
            if (c.beacon != null && now % period < 2) c.beacon.setBlock((a ? (police ? Material.RED_CONCRETE : Material.BLUE_CONCRETE)
                    : (police ? Material.BLUE_CONCRETE : Material.LIGHT_BLUE_CONCRETE)).createBlockData());
            if (!c.siren || c.body == null) continue;
            if (plugin.getConfig().getString("traffic.siren", "pack").equals("noteblock")) {
                if (now % period < 2) {
                    float pitch = c.service.equals("fire") ? (a ? 0.9f : 0.75f) : police ? (a ? 1.5f : 1.2f) : (a ? 1.26f : 1.0f);
                    c.body.getWorld().playSound(c.body.getLocation(), Sound.BLOCK_NOTE_BLOCK_BIT, SoundCategory.NEUTRAL, 1.6f, pitch);
                }
            } else if (now >= c.sirenAt) { // the pack's sirens, each piece one whole cycle, played back to back
                String kind = c.service.equals("ambulance") ? "hilo" : police && c.pursuit ? "yelp" : "wail";
                c.body.getWorld().playSound(c.body, "realmcity:siren." + kind, SoundCategory.NEUTRAL, 2.5f, 1f);
                c.sirenAt = now + (kind.equals("wail") ? 40 : 20);
            }
        }
    }

    /** An emergency car with its siren on coming up behind on this car's road, within 35 blocks. */
    private Car sirenBehind(Car c) {
        double[] f = c.forward();
        for (Car o : plugin.cars.cars.values()) {
            if (o == c || !(o.siren || o.fleeing) || !o.spawned() || !o.world.equals(c.world) || Math.abs(o.speed) < 0.06) continue;
            double dx = o.x - c.x, dz = o.z - c.z;
            double along = dx * f[0] + dz * f[1], side = dx * -f[1] + dz * f[0];
            double[] of = o.forward();
            if (along < -35 || along > -2 || Math.abs(side) > 4 || of[0] * f[0] + of[1] * f[1] < 0.6) continue;
            return o;
        }
        return null;
    }

    Car spawnNear(World w, Roads.Graph g, Location near) {
        List<Roads.Lane> lanes = g.lanes();
        if (lanes.isEmpty()) return null;
        List<Player> players = w.getPlayers();
        double min = near != null ? 0 : plugin.getConfig().getDouble("traffic.spawn-min", 32);
        double max = near != null ? 48 : plugin.getConfig().getDouble("traffic.spawn-max", 90);
        for (int attempt = 0; attempt < 24; attempt++) {
            Roads.Lane lane = lanes.get(random.nextInt(lanes.size()));
            if (lane.length < 6 || lane.edge.ring > 0) continue;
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
            String model = randomModel();
            List<String> colours = plugin.catalog.layout(model).colours;
            Car c = plugin.cars.add(null, model, colours.get(random.nextInt(colours.size())), new Location(w, x, y, z, (float) lane.yaw(), 0), true);
            c.locked = true;
            c.spawn(plugin);
            c.engineOn = true;
            String own = c.lay(plugin.catalog).engine;
            c.engine = model == null ? randomEngine() : plugin.catalog.engines.containsKey(own) ? own : null;
            c.rpm = plugin.catalog.engine(c.engine).idle;
            c.speed = 0.2;
            Driver dr = new Driver();
            dr.lane = lane;
            dr.next = choose(g, lane);
            plan(g, dr);
            drivers.put(c.id, dr);
            seatDriver(c);
            return c;
        }
        return null;
    }

    /** What NPCs drive: mostly saloons and everyday cars, now and then something special (traffic.mix.<id> weights). */
    private String randomModel() {
        String[] ids = {"saloon", "hatch", "estate", "suv", "old", "pickup", "van", "electric", "coupe", "sports", "bike", "limo"};
        double[] weight = {0.34, 0.14, 0.1, 0.1, 0.06, 0.06, 0.05, 0.05, 0.04, 0.03, 0.02, 0.01};
        double total = 0;
        double[] wt = new double[ids.length];
        for (int i = 0; i < ids.length; i++) {
            boolean known = i == 0 || plugin.catalog.vehicles.containsKey(ids[i]);
            wt[i] = known ? plugin.getConfig().getDouble("traffic.mix." + ids[i], weight[i]) : 0;
            total += wt[i];
        }
        double x = random.nextDouble() * total;
        for (int i = 0; i < ids.length; i++) if ((x -= wt[i]) < 0) return i == 0 ? null : ids[i];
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

    /** On to the next lane, keeping three more planned. */
    private void advance(Roads.Graph g, Driver d) {
        d.laneTicks = 0;
        d.lane = d.next;
        if (d.holding != null && d.lane.from.id == d.holding) d.holdPassed = true;
        d.next = d.later.isEmpty() ? next(g, d, d.lane) : d.later.remove(0);
        plan(g, d);
    }

    private void plan(Roads.Graph g, Driver d) {
        Roads.Lane last = d.later.isEmpty() ? d.next : d.later.get(d.later.size() - 1);
        while (d.later.size() < 3 && last != null) {
            last = next(g, d, last);
            if (last != null) d.later.add(last);
        }
    }

    /** The lane after `from`: the hired route's next one, or a random way on. */
    private Roads.Lane next(Roads.Graph g, Driver d, Roads.Lane from) {
        if (d.route != null && !d.route.isEmpty()) return d.route.poll();
        return choose(g, from);
    }

    /** Sends a car along a route (the lanes after the one it is on) and has it pull up at (sx, sz) on the last
     *  lane. False if there is no way there. */
    boolean sendTo(Car c, Roads.Lane stopLane, double sx, double sz) {
        Driver d = drivers.get(c.id);
        World w = c.bukkitWorld(plugin);
        Roads.Graph g = w == null ? null : plugin.roads.graphIfAny(w);
        if (d == null || g == null || d.lane == null) return false;
        List<Roads.Lane> way;
        if (d.lane == stopLane && d.lane.progress(c.x, c.z) < stopLane.progress(sx, sz) - 0.05) way = new ArrayList<>();
        else way = g.route(d.lane, stopLane);
        if (way == null) return false;
        double len = Math.max(0, 1 - d.lane.progress(c.x, c.z)) * d.lane.length;
        for (Roads.Lane l : way) len += l.length;
        len -= Math.max(0, 1 - stopLane.progress(sx, sz)) * stopLane.length;
        if (way.isEmpty()) len = (stopLane.progress(sx, sz) - d.lane.progress(c.x, c.z)) * d.lane.length;
        d.routeLength = Math.max(0, len);
        d.route = new java.util.ArrayDeque<>(way);
        d.stopLane = stopLane;
        d.stopX = sx;
        d.stopZ = sz;
        d.atStop = false;
        d.later.clear();
        d.next = d.route.isEmpty() ? choose(g, d.lane) : d.route.poll();
        plan(g, d);
        return true;
    }

    /** Back to wandering the city. */
    void unhire(Car c) {
        Driver d = drivers.get(c.id);
        if (d == null) return;
        d.route = null;
        d.stopLane = null;
        d.atStop = false;
        d.hiredBy = null;
    }

    /** An NPC car of a given colour and engine on a lane, `t` of the way along. */
    Car spawnOn(World w, Roads.Graph g, Roads.Lane lane, double t, String colour, String engine) {
        return spawnOn(w, g, lane, t, colour, engine, null);
    }

    Car spawnOn(World w, Roads.Graph g, Roads.Lane lane, double t, String colour, String engine, String service) {
        return spawnOn(w, g, lane, t, colour, engine, service, null);
    }

    Car spawnOn(World w, Roads.Graph g, Roads.Lane lane, double t, String colour, String engine, String service, String kind) {
        return spawnOn(w, g, lane, t, null, colour, engine, service, kind, 0);
    }

    /** As above, for a vehicle model (null: the saloon) and, for a city bus, its route number (0: none). */
    Car spawnOn(World w, Roads.Graph g, Roads.Lane lane, double t, String model, String colour, String engine, String service, String kind, int route) {
        double x = lane.ax + (lane.bx - lane.ax) * t, z = lane.az + (lane.bz - lane.az) * t;
        double y = Car.groundAt(w, x, z, lane.y(t) + 1);
        if (Math.abs(y - lane.y(t)) > 2) return null;
        Car c = plugin.cars.add(null, model, colour, new Location(w, x, y, z, (float) lane.yaw(), 0), true);
        c.route = route;
        c.locked = true;
        c.service = service;
        c.kind = kind;
        c.swat = "swat".equals(kind);
        if (c.swat) c.kind = "van";
        c.siren = service != null;
        c.spawn(plugin);
        c.engineOn = true;
        String own = model == null ? null : c.lay(plugin.catalog).engine;
        c.engine = engine != null && plugin.catalog.engines.containsKey(engine) ? engine
                : own != null && plugin.catalog.engines.containsKey(own) ? own : randomEngine();
        c.rpm = plugin.catalog.engine(c.engine).idle;
        c.speed = 0.1;
        Driver dr = new Driver();
        dr.lane = lane;
        dr.next = choose(g, lane);
        plan(g, dr);
        drivers.put(c.id, dr);
        seatDriver(c);
        return c;
    }

    private Roads.Lane choose(Roads.Graph g, Roads.Lane from) {
        List<Roads.Lane> options = new ArrayList<>(), sharp = new ArrayList<>();
        for (Roads.Lane l : g.from(from.to.id)) {
            if (l.to.id == from.from.id) continue;
            // a turn of more than 110 degrees (a hairpin onto a street meeting at a slant) swings the car wide over the
            // corner: only when there is no other way
            (from.dx * l.dx + from.dz * l.dz < -0.34 ? sharp : options).add(l);
        }
        if (options.isEmpty()) options.addAll(sharp);
        if (options.isEmpty()) options.addAll(g.from(from.to.id)); // a dead end: turn round
        return options.isEmpty() ? null : options.get(random.nextInt(options.size()));
    }

    /** The next junction (three or more roads) or way onto a roundabout on a driver's planned route: the lanes in
     *  and out of it and how far its middle is along the route. Streets bend through points that aren't junctions,
     *  so the lane a car is on often ends short of it. */
    record Ahead(Roads.Lane in, Roads.Lane out, double dist, boolean ring) {}

    static Ahead ahead(Roads.Graph g, Driver d, double toNode, double within) {
        Roads.Lane in = d.lane, out = d.next;
        double dist = toNode;
        for (int i = 0; out != null && dist <= within; i++) {
            int node = in.to.id;
            if (g.ringNode(node)) {
                if (in.edge.ring == 0 && out.edge.ring > 0) return new Ahead(in, out, dist, true);
            } else if (g.degree(node) >= 3) return new Ahead(in, out, dist, false);
            dist += out.length;
            in = out;
            out = i < d.later.size() ? d.later.get(i) : null;
        }
        return null;
    }

    // ---------------------------------------------------------------------------------------------- driving

    /** Sets an NPC car's controls for this tick. */
    void drive(Car c, int now) {
        Driver d = drivers.get(c.id);
        World w = c.bukkitWorld(plugin);
        Roads.Graph g = w == null ? null : plugin.roads.graphIfAny(w);
        Car.Controls k = c.controls;
        k.clear();
        if (d != null && d.parked) {
            k.brake = 1;
            k.handbrake = Math.abs(c.speed) < 0.05;
            return;
        }
        if (d == null || g == null || d.lane == null || !d.auto && (c.npcDriver == null || !c.npcDriver.isValid())) {
            k.brake = 1;
            return;
        }
        if (c.autopilot && c.usesFuel(plugin) && c.fuel <= 0) { // a flat battery: nothing to drive with
            k.brake = 1;
            return;
        }
        if (g.out == null) g.rebuild();
        d.laneTicks++;
        double[] chaseAt = chaseTarget(d);
        if (chaseAt != null && !d.turning) {
            double cd = Math.hypot(chaseAt[0] - c.x, chaseAt[1] - c.z);
            double[] cf = c.forward();
            double behind = (chaseAt[0] - c.x) * cf[0] + (chaseAt[1] - c.z) * cf[1];
            if (behind < -6 && cd < 70 && now >= d.uturnAt && shorterBack(d, g, chaseAt) && uTurn(c, d, g)) {
                // gone past them (or they came the other way): spin round here, not round the block
                d.uturnAt = now + 100;
                d.rerouteAt = now + 20;
            } else if (now >= d.rerouteAt) {
                d.rerouteAt = now + (cd < 80 ? 10 : 30);
                // where they will be in a second or so, on the lane that runs the way they're heading
                double ty = Math.toRadians(chaseAt[3]), lead = Math.min(25, chaseAt[2] * 25);
                routeToward(c, d, g, chaseAt[0] - Math.sin(ty) * lead, chaseAt[1] + Math.cos(ty) * lead, chaseAt[3], chaseAt[2]);
            }
        }
        if (chaseAt != null && now % 20 == 0 && plugin.getConfig().getBoolean("police.debug-chase", false)) {
            double[] cf = c.forward();
            plugin.getLogger().info(String.format("chase %s at %.1f %.1f yaw %.0f v %.2f | target %.1f %.1f v %.2f yaw %.0f dist %.1f ahead %.1f | %s | lane %d>%d next %s turning %s leg %d legs %d rev %d slow %d",
                    c.id.substring(0, 4), c.x, c.z, c.yaw, c.speed, chaseAt[0], chaseAt[1], chaseAt[2], chaseAt[3], Math.hypot(chaseAt[0] - c.x, chaseAt[1] - c.z),
                    (chaseAt[0] - c.x) * cf[0] + (chaseAt[1] - c.z) * cf[1], why(c), d.lane.from.id, d.lane.to.id, d.next == null ? "-" : d.next.to.id + "",
                    d.turning, d.leg, d.legs, d.reverseTicks, d.slowTicks));
        }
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
        // on a roundabout, about to leave it by a road that is blocked just past the ring (a parked car, a queue
        // from the next junction): go round again instead of stopping on the ring and blocking everyone
        double t = d.lane.progress(c.x, c.z);
        if (d.lane.edge.ring > 0 && d.next != null && d.next.edge.ring == 0 && d.hiredBy == null && d.stopLane == null
                && (d.route == null || d.route.isEmpty()) && Math.hypot(d.lane.to.x - c.x, d.lane.to.z - c.z) < 16
                && (cornerAt(d.lane, d.next) - t) * d.lane.length > 1.0 && exitBlocked(c, d.next)) {
            Roads.Lane round = null;
            for (Roads.Lane l : g.from(d.lane.to.id)) if (l.edge.ring > 0) round = l;
            if (round != null) {
                d.next = round;
                d.later.clear();
                plan(g, d);
            }
        }
        // move on to the next lane once past the end of this one, or round the corner onto it
        double toEnd = Math.hypot(d.lane.bx - c.x, d.lane.bz - c.z);
        double[] cn = corner(d.lane, d.next);
        boolean rounded = cn != null && ((c.x - cn[0]) * d.next.dx + (c.z - cn[1]) * d.next.dz > 0.3
                && (c.x - cn[0]) * d.lane.dx + (c.z - cn[1]) * d.lane.dz > -3 || Math.hypot(c.x - cn[0], c.z - cn[1]) < 1.2);
        if ((t >= 1 || toEnd < 2.0 || rounded) && d.next != null) {
            boolean back = d.next.from == d.lane.to && d.next.to == d.lane.from;
            boolean gentle = d.lane.dx * d.next.dx + d.lane.dz * d.next.dz > 0.95; // a bend in the road, not a turn
            advance(g, d);
            t = d.lane.progress(c.x, c.z);
            if (!(d.overtaking && gentle)) endPass(d); // an overtake carries on round a gentle bend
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
        double wheelbase = c.lay(cat).wheelbase;
        // steering: aim at a point a little way down the road (pure pursuit)
        double look = 3.5 + v * 8;
        if (d.next != null && d.lane.dx * d.next.dx + d.lane.dz * d.next.dz < 0.34
                && Math.hypot(d.lane.to.x - c.x, d.lane.to.z - c.z) < 8 + v * 16) look = 2.5 + v * 6; // a sharp bend: hug the lane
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

        // speed: the road's limit, less for bends, stops for what is ahead. A police car on a chase drives as fast as
        // it can, still slowing for the bends (a little less than everyone else, with the handbrake for the sharp
        // ones): flat out into a corner it would miss the turn and have to find another way round
        double want = d.lane.edge.speed > 0 ? d.lane.edge.speed : plugin.getConfig().getDouble("traffic.speed", 0.5);
        if (chaseAt != null) want = chaseTop(c);
        double hold = 1e9; // (1.20.1) the slowest a junction lets us go (red light, giving way, queue): passing never goes faster
        double tk = chaseAt != null ? ("van".equals(c.kind) ? 1.3 : 1.55) : 1;
        double toNode = Math.hypot(d.lane.to.x - c.x, d.lane.to.z - c.z);
        double sharp = 0;
        if (d.next != null) {
            double turn = Math.toDegrees(Math.acos(Math.max(-1, Math.min(1, d.lane.dx * d.next.dx + d.lane.dz * d.next.dz))));
            if (toNode < 6 + v * 16) {
                want = Math.min(want, turnCap(turn) * tk);
                sharp = turn;
            }
        }
        Ahead J = ahead(g, d, toNode, 60);
        if (J != null && J.in() != d.lane && J.dist() < 6 + v * 16) {
            double turn = Math.toDegrees(Math.acos(Math.max(-1, Math.min(1, J.in().dx * J.out().dx + J.in().dz * J.out().dz))));
            want = Math.min(want, turnCap(turn) * tk);
        }
        if (Math.abs(alpha) > 0.6) want = Math.min(want, 0.2 * tk);
        if (chaseAt != null && sharp > 60 && v > 0.3 && Math.abs(alpha) > 0.35) k.handbrake = true;
        // junctions. Wait with the nose out of the junction and go in only when (1) no car already in it is on a
        // path that crosses or merges with ours (two cars going straight from opposite sides, or a right turn beside
        // oncoming traffic, can share it) and (2) the road out has room for the whole car, so nobody stops inside a
        // junction and blocks the cross traffic.
        Map<Integer, Map<String, double[][]>> held = junctions.computeIfAbsent(c.world, x -> new HashMap<>());
        double hl = c.halfLength(cat), box = box(J != null ? J.in().to : d.lane.to);
        if (d.holding != null) { // through the junction held: let go once out of it (or if it never got there)
            Roads.Node n = g.nodes.get(d.holding);
            double from = n == null ? 1e9 : Math.hypot(n.x - c.x, n.z - c.z);
            boolean onWay = n != null && (d.lane.from == n || d.lane.to == n || d.next != null && d.next.to == n);
            for (Roads.Lane ll : d.later) onWay |= ll.to == n;
            if (n == null || ((d.holdPassed || !onWay) && from > box(n) + hl + 0.5) || from > box(n) + 40) release(c, d);
        }
        double stopAt = box + hl + 0.8; // where the middle of a waiting car stands
        int node = J == null ? -1 : J.in().to.id;
        double toJ = J == null ? 1e9 : J.dist();
        if (J != null && J.ring() && !d.flee && chaseAt == null) {
            // coming into a roundabout: wait with the nose outside the ring until nobody on it is coming
            double stopRing = 4.2 + hl;
            Car coming = toJ < stopRing + 10 ? giveWayTo(c, J.in().to, J.out(), g) : null;
            if (coming != null) {
                d.waiting++;
                hold = Math.min(hold, Math.max(0, (toJ - stopRing) * 0.07));
                want = Math.min(want, hold);
                d.why = "giving way at a roundabout to car " + coming.id;
            }
        } else if (J != null && !Integer.valueOf(node).equals(d.holding) && !d.flee && chaseAt == null && !c.siren
                && plugin.signals.stopFor(J.in(), toJ - stopAt, v)) {
            // traffic lights: wait at the line on red (and on amber if there is room to stop)
            d.waiting++;
            hold = Math.min(hold, Math.max(0, (toJ - stopAt) * 0.07));
            want = Math.min(want, hold);
            d.why = "red light";
        } else if (J != null && toJ < stopAt + 10 && !Integer.valueOf(node).equals(d.holding) && !d.flee && chaseAt == null) {
            double[][] mine = junctionPath(J.in(), J.out(), box);
            Map<String, double[][]> in = held.computeIfAbsent(node, x -> new HashMap<>());
            boolean free = true;
            String waitFor = null;
            for (var it = in.entrySet().iterator(); it.hasNext(); ) {
                var e = it.next();
                Car other = plugin.cars.cars.get(e.getKey());
                Driver od = other == null ? null : drivers.get(other.id);
                if (other == null || !other.spawned() || od == null || !Integer.valueOf(node).equals(od.holding)) {
                    it.remove(); // gone, or no longer in this junction
                    continue;
                }
                if (Math.hypot(other.x - J.in().to.x, other.z - J.in().to.z) > box + 40) { // long gone without letting go
                    it.remove();
                    od.holding = null;
                    continue;
                }
                if (!crosses(mine, e.getValue())) continue;
                free = false;
                waitFor = other.id;
                // a car that has sat in the junction for 10 s: move it to a quiet road nearby (or take it away) if
                // nobody is watching
                boolean longHeld = now - od.holdSince > 400; // 20 s in one junction is stuck, still or rocking
                if ((other.stillTicks > 200 || longHeld) && now - od.holdSince > 200 && !held(od) && plugin.cars.nearestPlayer(w, other.x, other.z) > 24) {
                    String was = "stuck in junction " + node + ": NPC car " + other.id + " at " + String.format("%.1f %.1f yaw %.0f", other.x, other.z, other.yaw)
                            + " lane " + (od.lane == null ? "-" : od.lane.from.id + ">" + od.lane.to.id) + (od.next == null ? "" : ">" + od.next.to.id) + " " + od.why
                            + (other.bump != null ? " / " + other.bump : "") + describe(od.why);
                    it.remove();
                    double[] to = relocate(other, od, w, g, now);
                    if (to != null) stuckMoved++;
                    else {
                        remove(other);
                        stuckRemoved++;
                    }
                    if (plugin.getConfig().getBoolean("traffic.log-stuck", false))
                        plugin.getLogger().info(was + (to != null ? " -> moved to " + (int) to[0] + " " + (int) to[1] + " (" + (int) to[2] + " cars within 40)" : " -> taken away"));
                    free = true; // checked again next tick against the rest
                    break;
                }
            }
            boolean exit = exitClear(c, J.out(), box, cat);
            if (free && exit) {
                // claim it only when about to go in (so it is held as briefly as possible), and only the first car of
                // the queue: one further back mustn't hold it while the car in front can't move
                if (toJ < stopAt + 2 + v * 12 && !queuedAhead(c, d, t, toJ - box, cat)) {
                    in.put(c.id, mine);
                    d.holding = node;
                    d.holdPassed = false;
                    d.holdSince = now;
                    d.waiting = 0;
                }
            } else {
                d.waiting++;
                hold = Math.min(hold, Math.max(0, (toJ - stopAt) * 0.07));
                want = Math.min(want, hold);
                d.why = free ? "road out of the junction is full" : "waiting at a junction for car " + waitFor;
            }
        }
        // the car or person in front: cars on the road this car is about to drive (along its lanes, round the turn),
        // not just straight ahead of the bonnet, so a car turning across a junction doesn't stop for cars waiting on
        // the other side of the road, and they don't stop for it
        double check = 5 + v * 18;
        boolean person = false;
        Car blocker = null;
        double blockerGap = 1e9;
        int steps = (int) Math.ceil(check + 4.5);
        double[][] path = new double[steps][];
        for (int i = 0; i < steps; i++) {
            path[i] = pointAhead(d, t, i + 1);
            if (d.overtaking) { // out on the other side of the road: what matters is in front of us there
                path[i][0] += d.lane.dz * d.shift;
                path[i][1] -= d.lane.dx * d.shift;
            }
        }
        for (Car o : plugin.cars.cars.values()) {
            if (o == c || !o.spawned() || !o.world.equals(c.world) || o.id.equals(d.passing) || o == d.chaseCar) continue;
            if (d.chasePlayer != null && o.rider(0) instanceof Player rp && rp.getUniqueId().equals(d.chasePlayer)) continue;
            double ox = o.x - c.x, oz = o.z - c.z;
            if (Math.abs(ox) > check + 6 || Math.abs(oz) > check + 6 || Math.abs(o.y - c.y) > 2.5) continue;
            if (ox * f[0] + oz * f[1] <= 0) continue; // behind us
            double[] of = o.forward();
            for (int i = 0; i < steps; i++) {
                double[] p = path[i], q = i + 1 < steps ? path[i + 1] : null;
                double px = q == null ? p[0] - path[Math.max(0, i - 1)][0] : q[0] - p[0], pz = q == null ? p[1] - path[Math.max(0, i - 1)][1] : q[1] - p[1];
                double pl = Math.max(1e-6, Math.hypot(px, pz));
                double cross = Math.abs((px * of[1] - pz * of[0]) / pl); // 0 when the other car runs along our path, 1 across it
                double thr = 1.45 + cross * (o.halfLength(cat) - o.halfWidth(cat));
                if (Math.hypot(o.x - p[0], o.z - p[1]) > thr) continue;
                double gap = (i + 1) - c.halfLength(cat) * 2;
                want = Math.min(want, Math.max(0, (gap - 1.2) * 0.06));
                if (gap < blockerGap) {
                    blockerGap = gap;
                    blocker = o;
                }
                break;
            }
        }
        if (blocker != null && want < 0.02) {
            d.why = "behind car " + blocker.id;
            // nose to nose (each waiting for the other, or facing each other on a corner): after 3 s the one with the
            // lower id backs up a little
            Driver bd = drivers.get(blocker.id);
            double[] bf = blocker.forward();
            boolean facing = bf[0] * f[0] + bf[1] * f[1] < -0.3 && Math.hypot(blocker.x - c.x, blocker.z - c.z) < 5;
            if (bd != null && (bd.why.equals("behind car " + c.id) || facing) && v < 0.02 && Math.abs(blocker.speed) < 0.02
                    && c.id.compareTo(blocker.id) < 0) {
                if (++d.faceOff > 60) {
                    d.faceOff = 0;
                    d.reverseTicks = 30;
                    d.reverseSteer = 0;
                }
            } else d.faceOff = 0;
        } else d.faceOff = 0;
        want = pass(c, d, J, blocker, blockerGap, want, hold, cat);
        if (want < 0) { // a parked car blocks the way to a dead end: turn round here instead of squeezing past
            advance(g, d);
            endPass(d);
            d.turning = true;
            d.leg = 1;
            d.legTicks = d.legs = d.stuckTicks = 0;
            k.brake = 1;
            return;
        }
        for (Entity e : w.getNearbyEntities(new Location(w, c.x + f[0] * check / 2, c.y + 1, c.z + f[1] * check / 2), check / 2 + 1, 2, check / 2 + 1)) {
            if (!(e instanceof LivingEntity) || (e instanceof Mannequin && !Police.onFoot(plugin, e)) || e instanceof org.bukkit.entity.ArmorStand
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
                if (want < 0.02) d.why = e instanceof Player || e instanceof Mannequin ? "someone in the road" : "an animal in the road";
            }
            // animals and other mobs get a honk and then a nudge off the road; one that won't move is shooed onto
            // the verge (cows wander back onto junctions all day)
            if (e instanceof Mannequin) continue; // a pedestrian crossing: just wait
            if (!(e instanceof Player) && gap < 2.5 && d.honkCooldown > 30)
                e.setVelocity(new org.bukkit.util.Vector(l[0], 0.25, l[1]).multiply(s >= 0 ? 0.45 : -0.45));
            if (!(e instanceof Player) && gap < 3 && v < 0.03 && ++d.animalTicks > 60) {
                d.animalTicks = 0;
                double away = s >= 0 ? 1 : -1;
                boolean moved = false;
                for (double out = 7; out <= 13 && !moved; out += 2) {
                    double nx = e.getX() + l[0] * away * out, nz = e.getZ() + l[1] * away * out;
                    double ny = Car.groundAt(w, nx, nz, e.getY() + 3);
                    var feet = w.getBlockAt((int) Math.floor(nx), (int) Math.floor(ny + 0.01), (int) Math.floor(nz));
                    if (Math.abs(ny - e.getY()) > 3 || !feet.isPassable() || !feet.getRelative(0, 1, 0).isPassable()) continue;
                    w.spawnParticle(org.bukkit.Particle.POOF, e.getLocation().add(0, 0.6, 0), 6, 0.3, 0.3, 0.3, 0.01);
                    e.teleport(new Location(w, nx, ny, nz, e.getLocation().getYaw(), 0));
                    moved = true;
                }
                // nowhere to put it (penned in by kerbs, lamps and palms): a stray with no owner, name or lead goes
                LivingEntity le = (LivingEntity) e;
                if (!moved && e instanceof org.bukkit.entity.Animals && e.customName() == null && !le.isLeashed()
                        && !(e instanceof org.bukkit.entity.Tameable tm && tm.isTamed())) {
                    w.spawnParticle(org.bukkit.Particle.POOF, e.getLocation().add(0, 0.6, 0), 10, 0.4, 0.4, 0.4, 0.02);
                    e.remove();
                }
            }
        }
        if (!person) d.animalTicks = 0;
        if (person && want == 0 && v < 0.02) {
            if (++d.honkCooldown > 50) {
                c.sound(plugin, "car.horn", 1f, 1f);
                d.honkCooldown = 0;
            }
        } else d.honkCooldown = Math.max(0, d.honkCooldown - 1);

        // a suspect on the run takes every corner too fast; police on a chase keep up and, close behind, go for the
        // back corner of the car they chase (a PIT) or pull up beside someone on foot
        // (but never into a player's parked car, so they go round it instead of pushing it for ever)
        boolean parkedAhead = blocker != null && !blocker.npc && blocker.rider(0) == null && Math.abs(blocker.speed) < 0.02;
        double clear = parkedAhead ? want : Double.MAX_VALUE;
        if (d.flee) want = Math.min(want * 1.8, Math.max(want, plugin.getConfig().getDouble("police.flee-speed", 0.95)));
        if (chaseAt != null) want = pursue(c, d, k, want, chaseAt, cat, wheelbase, f, l);
        want = Math.min(want, clear);

        // a hired taxi (or a bus, or the autopilot) pulls up at its stop. Worked out before the stuck check below: creeping
        // up to the stop is not being stuck (it used to back up and go again, over and over, at the stop)
        if (d.stopLane != null && d.route != null && d.route.isEmpty()
                && (d.lane == d.stopLane || d.next == d.stopLane)) {
            double ts = d.stopLane.progress(d.stopX, d.stopZ);
            double togo = d.lane == d.stopLane ? (ts - t) * d.lane.length : (1 - t) * d.lane.length + ts * d.stopLane.length;
            if (togo < 30) want = Math.min(want, Math.max(0, (togo - 0.6) * 0.05));
            if (togo < 1.2) {
                want = 0;
                if (v < 0.03) d.atStop = true;
                d.why = "pulled up for a passenger";
            }
        }

        // can't make the turn (a dead end, a tight corner, a kerb in the way): back up with the wheels the other way.
        // (Checked after the chase: a police car pulled up by the suspect means to stand still.)
        if (want > 0.1 && v < 0.06 && !d.atStop) d.slowTicks++;
        else d.slowTicks = 0;
        if (d.slowTicks > 20) {
            d.slowTicks = 0;
            d.reverseTicks = 28;
            d.reverseSteer = -Math.signum(k.steer == 0 ? 1 : k.steer);
        }
        // an emergency car on a call goes a little faster; others pull over to the kerb and let it by
        if (c.siren && chaseAt == null) want = Math.min(want * 1.3, Math.max(want, 0.8));
        else if (d.passing == null && !d.turning && !d.flee && chaseAt == null) { // a fleeing car (or one chasing) never pulls over
            Car em = sirenBehind(c);
            if (em != null) {
                d.shiftTarget = -0.7;
                want = Math.min(want, 0.1);
                d.why = "pulling over for the " + (em.service != null ? em.service : "car racing up behind");
            } else if (d.shiftTarget < 0) d.shiftTarget = 0;
        }

        double diff = want - c.speed;
        if (diff > 0.01) k.throttle = Math.max(0.15, Math.min(1, diff * 12));
        else if (diff < -0.01) k.brake = Math.max(0.1, Math.min(1, -diff * 10));
        if (want == 0 && v < 0.03) k.brake = 1;
    }

    // ---------------------------------------------------------------------------------------------- police

    private static double turnCap(double turn) {
        return turn > 120 ? 0.15 : turn > 70 ? 0.17 : turn > 60 ? 0.24 : turn > 25 ? 0.34 : 9;
    }

    /** How fast a police car on a chase goes on the straight: an interceptor faster than anything else in town. */
    static double chaseTop(Car c) {
        return "interceptor".equals(c.kind) ? 1.45 : "van".equals(c.kind) ? 1.0 : 1.15;
    }

    /** Where a chasing police car is going: x, z and the target's speed, or null. */
    private double[] chaseTarget(Driver d) {
        if (d.chaseCar != null) {
            Car t = d.chaseCar;
            if (!plugin.cars.cars.containsKey(t.id) || !t.spawned()) return null;
            return new double[]{t.x, t.z, Math.abs(t.speed), t.yaw};
        }
        if (d.chasePlayer != null) {
            Player p = plugin.getServer().getPlayer(d.chasePlayer);
            if (p == null) return null;
            Car in = p.getVehicle() == null ? null : plugin.cars.carOf(p.getVehicle());
            if (in != null) return new double[]{in.x, in.z, Math.abs(in.speed), in.yaw};
            return new double[]{p.getX(), p.getZ(), 0, p.getYaw()};
        }
        if (d.chaseSpot != null) return new double[]{d.chaseSpot[0], d.chaseSpot[1], 0, 0};
        return null;
    }

    /** A police car drives to where someone on foot is. */
    void chaseSpot(Car c, double x, double z) {
        Driver d = drivers.get(c.id);
        if (d == null) return;
        d.chaseCar = null;
        d.chasePlayer = null;
        d.chaseSpot = new double[]{x, z};
    }

    /** A new NPC driver behind the wheel (after the car was redrawn). */
    void reseat(Car c) {
        Driver d = drivers.get(c.id);
        if (d != null && !d.parked && c.spawned() && c.rider(0) == null) seatDriver(c);
    }

    /** Puts a player's car on autopilot: a driver with no NPC behind the wheel, on `lane`. */
    Driver autopilot(Car c, Roads.Graph g, Roads.Lane lane) {
        Driver d = new Driver();
        d.auto = true;
        d.keep = true;
        d.lane = lane;
        d.next = choose(g, lane);
        plan(g, d);
        drivers.put(c.id, d);
        return d;
    }

    /** Takes the autopilot's driver off a player's car (the car stays). */
    void dropAutopilot(Car c) {
        Driver d = drivers.get(c.id);
        if (d == null || !d.auto) return;
        drivers.remove(c.id);
        release(c, d);
        c.controls.clear();
    }

    /** A car that stays where it is (a roadblock): never driven, never tidied away. */
    void park(Car c) {
        Driver d = new Driver();
        d.parked = true;
        d.keep = true;
        drivers.put(c.id, d);
    }

    /** Plans the lanes from here to the lane nearest (x, z) (facing roughly `yaw`), unless already on it. */
    private void routeToward(Car c, Driver d, Roads.Graph g, double x, double z, double yaw, double speed) {
        Roads.Lane goal = laneNear(g, x, z, yaw, 40);
        if (goal != null) { // someone well off the roads (a plaza, a park): driven at across the open ground when close
            double t = Math.max(0, Math.min(1, goal.progress(x, z)));
            d.targetOffRoad = Math.hypot(x - (goal.ax + goal.dx * goal.length * t), z - (goal.az + goal.dz * goal.length * t)) > 6;
        } else d.targetOffRoad = true;
        if (goal == null || goal == d.lane) return;
        List<Roads.Lane> way = g.route(d.lane, goal);
        // or the other side of the same road, if that is much quicker to get to (always, for someone who has stopped:
        // which way they face doesn't matter then)
        Roads.Lane other = null;
        if (!goal.edge.oneway && goal.edge.ring == 0)
            for (Roads.Lane l : g.from(goal.to.id)) if (l.edge == goal.edge && l.to == goal.from) other = l;
        if (other != null) {
            List<Roads.Lane> alt = other == d.lane ? List.of() : g.route(d.lane, other);
            if (length(alt) + (speed > 0.15 ? 40 : 0) < length(way)) {
                way = alt;
                goal = other;
            }
            if (goal == d.lane) return;
        }
        if (way == null) return;
        d.route = new java.util.ArrayDeque<>(way); // ends with the goal lane; after it the car wanders on
        d.stopLane = null;
        d.later.clear();
        d.next = d.route.isEmpty() ? choose(g, d.lane) : d.route.poll();
        plan(g, d);
    }

    /** Whether turning round here gets a police car to them sooner than driving on (round the block). */
    private boolean shorterBack(Driver d, Roads.Graph g, double[] at) {
        if (d.lane.edge.oneway || d.lane.edge.ring > 0) return false;
        Roads.Lane back = null;
        for (Roads.Lane l : g.from(d.lane.to.id)) if (l.edge == d.lane.edge && l.to == d.lane.from) back = l;
        if (back == null) return false;
        Roads.Lane goal = laneNear(g, at[0], at[1], at[3], 40);
        if (goal == null || goal == back) return true; // off the roads behind us, or just behind on the other side
        double on = goal == d.lane ? 1e9 : length(g.route(d.lane, goal)); // behind us on our own side: all the way round
        return length(g.route(back, goal)) + 20 < on;
    }

    private static double length(List<Roads.Lane> route) {
        if (route == null) return 1e9;
        double n = 0;
        for (Roads.Lane l : route) n += l.length;
        return n;
    }

    /** A police car turns round where it is, onto the other side of a two-way road (a handbrake turn at speed, a
     *  three-point turn if it has to). False on a one-way road or a roundabout. */
    private boolean uTurn(Car c, Driver d, Roads.Graph g) {
        if (d.lane.edge.oneway || d.lane.edge.ring > 0) return false;
        Roads.Lane back = null;
        for (Roads.Lane l : g.from(d.lane.to.id)) if (l.edge == d.lane.edge && l.to == d.lane.from) back = l;
        if (back == null) return false;
        release(c, d);
        d.lane = back;
        d.route = null;
        d.stopLane = null;
        d.later.clear();
        d.next = choose(g, back);
        plan(g, d);
        endPass(d);
        d.turning = true;
        d.leg = 1;
        d.legTicks = d.legs = d.stuckTicks = 0;
        return true;
    }

    /** The lane nearest a point, preferring ones that run the way `yaw` faces. */
    Roads.Lane laneNear(Roads.Graph g, double x, double z, double yaw, double max) {
        Roads.Lane best = null;
        double bd = max;
        double fx = -Math.sin(Math.toRadians(yaw)), fz = Math.cos(Math.toRadians(yaw));
        for (Roads.Lane l : g.lanes()) {
            double t = Math.max(0, Math.min(1, l.progress(x, z)));
            double px = l.ax + l.dx * l.length * t, pz = l.az + l.dz * l.length * t;
            double dist = Math.hypot(x - px, z - pz) + (l.dx * fx + l.dz * fz < 0 ? 3 : 0);
            if (dist < bd) {
                bd = dist;
                best = l;
            }
        }
        return best;
    }

    /**
     * Close pursuit. Someone on foot, or a car that has stopped: pull up beside them. A car on the move gets a PIT:
     * come up beside it with our front bumper level with its back wheel, match its speed, then turn in on its back
     * corner, which pushes its tail out and spins it (Car.impact, Police.collision). Someone who has left the roads
     * (a plaza, a park) is driven at straight across the open ground.
     */
    private double pursue(Car c, Driver d, Car.Controls k, double want, double[] at, Catalog cat, double wheelbase, double[] f, double[] l) {
        double tx = at[0], tz = at[1], dist = Math.hypot(tx - c.x, tz - c.z);
        boolean onFoot = d.chaseCar == null && (d.chaseSpot != null || !(d.chasePlayer != null && plugin.getServer().getPlayer(d.chasePlayer) != null
                && plugin.getServer().getPlayer(d.chasePlayer).getVehicle() != null));
        c.pursuit = true;
        if (d.targetOffRoad && !onFoot && dist < 45 && dist > 7) { // a car across the open ground: straight at it
            steerAt(c, k, tx, tz, cat, wheelbase, f, l);
            return Math.min(chaseTop(c) * 0.6, at[2] >= 0.05 ? Math.max(0.2, dist * 0.03) : Math.max(0.1, (dist - 6) * 0.05));
        }
        if (dist > 26) return want; // on the roads, as fast as the bends allow
        double ahead = (tx - c.x) * f[0] + (tz - c.z) * f[1];
        if (ahead < -2) return Math.min(want, 0.5); // gone past: turning round
        if (d.pullOver) { // a traffic stop: stay on the road a few car lengths behind them
            d.why = "pulling someone over";
            return Math.max(0, Math.min(want, at[2] + (dist - 9) * 0.06));
        }
        if (onFoot || at[2] < 0.05) { // pull up beside them
            return Math.max(0, Math.min(want, (dist - 6) * 0.06));
        }
        double tyaw = Math.toRadians(at[3]);
        double[] tf = {-Math.sin(tyaw), Math.cos(tyaw)}, tl = {Math.cos(tyaw), Math.sin(tyaw)};
        if (f[0] * tf[0] + f[1] * tf[1] < -0.3) { // coming the other way: keep to our side, turn round once they're past
            d.why = "oncoming";
            return want;
        }
        double rx = c.x - tx, rz = c.z - tz;
        double rel = rx * tf[0] + rz * tf[1], lat = rx * tl[0] + rz * tl[1];
        double side = lat >= 0 ? 1 : -1;
        double hl = c.halfLength(cat), hw = c.halfWidth(cat);
        // where our middle should be: nose level with their back wheel, a little out from their side
        double wantRel = -hl * 0.55 - hl, wantLat = side * (hw * 2 + 0.5);
        double eRel = wantRel - rel, eLat = wantLat - lat;
        boolean sameWay = f[0] * tf[0] + f[1] * tf[1] > 0.7;
        double ax, az, sp;
        if (sameWay && Math.abs(eRel) < 1.4 && Math.abs(eLat) < 1.6 && at[2] > 0.2) {
            // level with them: turn in hard on their back corner
            ax = tx - tf[0] * hl * 0.5 - tl[0] * side * hw * 2;
            az = tz - tf[1] * hl * 0.5 - tl[1] * side * hw * 2;
            sp = at[2] + 0.1;
            d.why = "PIT: turning in";
        } else if (rel > wantRel - 3) {
            // close behind but not beside them (no room, or they swerve): straight for their back corner on our side,
            // a little out from it, so the push bar takes it at an angle
            ax = tx - tf[0] * hl * 0.9 + tl[0] * side * hw * 0.8;
            az = tz - tf[1] * hl * 0.9 + tl[1] * side * hw * 0.8;
            sp = at[2] + (dist > 8 ? 0.25 : 0.12);
            d.why = "PIT: going for the corner";
        } else {
            // coming up from behind: aim a little ahead of the spot beside them, speed up or ease off to get level
            double look = 5 + at[2] * 6;
            ax = tx + tf[0] * (wantRel + look) + tl[0] * wantLat;
            az = tz + tf[1] * (wantRel + look) + tl[1] * wantLat;
            sp = at[2] + Math.max(-0.15, Math.min(0.3, eRel * 0.06 + (dist > 10 ? 0.1 : 0)));
            d.why = "PIT: lining up";
        }
        if (dist < 20) steerAt(c, k, ax, az, cat, wheelbase, f, l);
        return Math.max(0, Math.min(chaseTop(c) + 0.1, sp));
    }

    /** Pure pursuit straight at a point. */
    private void steerAt(Car c, Car.Controls k, double ax, double az, Catalog cat, double wheelbase, double[] f, double[] l) {
        double rx = ax - c.x, rz = az - c.z;
        double along = rx * f[0] + rz * f[1], sd = rx * l[0] + rz * l[1];
        double alpha = Math.atan2(-sd, Math.max(0.1, along));
        double delta = Math.toDegrees(Math.atan(2 * wheelbase * Math.sin(alpha) / Math.max(2, Math.hypot(rx, rz))));
        k.steer = Math.max(-1, Math.min(1, delta / c.maxSteer(cat)));
        if (along < 0) k.steer = Math.signum(-sd + 0.001);
    }

    /** Police business that stays where it is (a roadblock, a parked police car, a car on the run): never moved or
     *  tidied away when it looks stuck. A police car on a chase is moved like any other stuck car (out of sight). */
    private static boolean held(Driver d) {
        return d.keep && (d.parked || d.flee || d.chaseCar == null && d.chasePlayer == null && d.chaseSpot == null);
    }

    /** What an NPC driver is doing, for /police units. */
    String why(Car c) {
        Driver d = drivers.get(c.id);
        return d == null ? "no driver" : (d.why.isEmpty() ? "driving" : d.why) + (c.bump != null ? " / " + c.bump : "")
                + (d.route != null ? ", route " + d.route.size() : "") + (d.leg < 0 ? ", reversing" : "");
    }

    /** An NPC drives these lanes after the ones it has planned (a fleeing car heading into a roadblock). */
    void extendRoute(Car c, List<Roads.Lane> lanes) {
        Driver d = drivers.get(c.id);
        if (d == null) return;
        if (d.route == null) d.route = new java.util.ArrayDeque<>();
        d.route.addAll(lanes);
    }

    /** The lanes a car will drive next (an NPC's plan), for setting up a roadblock ahead of it. */
    List<Roads.Lane> plannedLanes(Car c) {
        Driver d = drivers.get(c.id);
        List<Roads.Lane> out = new ArrayList<>();
        if (d == null || d.lane == null) return out;
        out.add(d.lane);
        if (d.next != null) out.add(d.next);
        out.addAll(d.later);
        if (d.route != null) out.addAll(d.route);
        return out;
    }

    /** A police car on a road `min` to `max` blocks from a spot, siren on. */
    Car spawnPolice(World w, Roads.Graph g, Location near, double min, double max) {
        return spawnPolice(w, g, near, min, max, null, null, 0);
    }

    /** A police vehicle of a kind: null (a black patrol car), "interceptor" (blue, fast), "van" (white), "swat" (the
     *  black armed response van). */
    Car spawnPolice(World w, Roads.Graph g, Location near, double min, double max, String kind, Location avoid, double avoidR) {
        String colour = kind == null ? "black" : switch (kind) {
            case "interceptor" -> "blue";
            case "van" -> "white";
            case "swat" -> "black";
            default -> "black";
        };
        return spawnAt(w, g, near, min, max, colour, "v8", "police", kind, avoid, avoidR);
    }

    /** An NPC car of a colour (random if null) on a road `min` to `max` blocks from a spot; kept until let go. */
    Car spawnAt(World w, Roads.Graph g, Location near, double min, double max, String colour, String engine, String service) {
        return spawnAt(w, g, near, min, max, colour, engine, service, null, null, 0);
    }

    /** ...of a kind (police: Car.kind), never within `avoidR` of `avoid` (so it doesn't appear in front of someone). */
    Car spawnAt(World w, Roads.Graph g, Location near, double min, double max, String colour, String engine, String service, String kind,
                Location avoid, double avoidR) {
        List<Roads.Lane> lanes = new ArrayList<>();
        for (Roads.Lane lane : g.lanes()) {
            if (lane.length < 8 || lane.edge.ring > 0) continue; // hand-built roads come in short pieces
            double mx = (lane.ax + lane.bx) / 2, mz = (lane.az + lane.bz) / 2;
            double dd = Math.hypot(near.getX() - mx, near.getZ() - mz);
            if (avoid != null && Math.hypot(avoid.getX() - mx, avoid.getZ() - mz) < avoidR) continue;
            if (dd >= min && dd <= max) lanes.add(lane);
        }
        if ("police".equals(service)) { // police come facing the way they're going, not away from it
            List<Roads.Lane> toward = new ArrayList<>();
            for (Roads.Lane lane : lanes) {
                double mx = (lane.ax + lane.bx) / 2, mz = (lane.az + lane.bz) / 2;
                if ((near.getX() - mx) * lane.dx + (near.getZ() - mz) * lane.dz > 0) toward.add(lane);
            }
            if (!toward.isEmpty()) lanes = toward;
        }
        for (int attempt = 0; attempt < 30 && !lanes.isEmpty(); attempt++) {
            Roads.Lane lane = lanes.get(random.nextInt(lanes.size()));
            double x = (lane.ax + lane.bx) / 2, z = (lane.az + lane.bz) / 2;
            if (!w.isChunkLoaded((int) Math.floor(x) >> 4, (int) Math.floor(z) >> 4)) continue;
            if (plugin.cars.nearest(new Location(w, x, lane.y(0.5), z), 8) != null) continue;
            String col = colour != null ? colour : plugin.catalog.colours.get(random.nextInt(plugin.catalog.colours.size()));
            Car c = spawnOn(w, g, lane, 0.5, col, engine, service, kind);
            if (c != null) {
                drivers.get(c.id).keep = true;
                return c;
            }
        }
        return null;
    }

    Driver driver(Car c) {
        return drivers.get(c.id);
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
            d.turning = d.handbrakeTurn = false;
            d.leg = 1;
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
        boolean police = d.chaseCar != null || d.chasePlayer != null || d.chaseSpot != null; // (on a chase: only people)
        for (Entity e : w.getNearbyEntities(new Location(w, px, c.y + 1, pz), 1.8, 2, 1.8))
            if (e instanceof LivingEntity && !(e instanceof Mannequin) && !(e instanceof org.bukkit.entity.ArmorStand) && e.getVehicle() == null
                    && !(e instanceof Player pl && pl.getGameMode() == org.bukkit.GameMode.SPECTATOR) && (!police || e instanceof Player)) someone = true;
        double v = Math.abs(c.speed);
        if (d.legs == 0 && d.leg > 0 && c.speed > 0.3 && (d.chaseCar != null || d.chasePlayer != null || d.chaseSpot != null))
            d.handbrakeTurn = true;
        if (d.handbrakeTurn && (Math.abs(c.speed) > 0.08 || Math.abs(c.spinVel) > 1)) {
            // a police car at speed: a handbrake turn, the tail swinging round (then a burst of throttle out of it)
            d.why = "handbrake turn";
            k.steer = -1;
            k.handbrake = heading > 70;
            k.throttle = heading > 70 ? 0 : 1;
            k.brake = heading > 70 ? 0.2 : 0;
            return;
        }
        d.handbrakeTurn = false;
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
        boolean chasing = d.chaseCar != null || d.chasePlayer != null || d.chaseSpot != null; // police: a quick turn
        k.throttle = v < (chasing ? 0.18 : 0.1) ? (chasing ? 0.95 : 0.55) : 0;
    }

    /**
     * Driving round a parked car: after waiting a moment behind a car that isn't going anywhere (a parked player car,
     * a bus at its stop, or an NPC car stuck for a long time; never a queue), pull out to the left far enough to clear
     * it, once nothing is coming the other way, and pull back in once past it. Overtaking (1.20): stuck for a couple of
     * seconds behind something going well under the limit (a scooter, a slow driver, a bus), pull out and pass it at
     * speed if the other side of the road is clear for the whole pass; on a road with two lanes each way, change into
     * the inside lane once it is free beside and behind. Returns the speed to aim for.
     */
    private double pass(Car c, Driver d, Ahead J, Car blocker, double blockerGap, double want, double hold, Catalog cat) {
        Roads.Lane L = d.lane;
        double leftX = L.dz, leftZ = -L.dx;
        boolean wide = !L.edge.oneway && L.edge.ring == 0 && L.edge.lane >= 4.5; // two lanes each way
        double limit = L.edge.speed > 0 ? L.edge.speed : plugin.getConfig().getDouble("traffic.speed", 0.5);
        if (d.passing != null) {
            Car p = plugin.cars.cars.get(d.passing);
            double behind = p == null ? 1e9 : -((p.x - c.x) * L.dx + (p.z - c.z) * L.dz);
            double clearOf = d.overtaking && p != null ? c.halfLength(cat) + p.halfLength(cat) + 3 + Math.abs(p.speed) * 10 : c.halfLength(cat) * 2 + 1.5;
            if (p == null || !p.spawned() || behind > clearOf) { // past it: back into the lane
                if (!d.overtaking && p != null && plugin.getConfig().getBoolean("traffic.log-overtakes", false))
                    plugin.getLogger().info("Back in lane: car " + c.id + " past " + p.id + " at " + (int) c.x + " " + (int) c.z);
                endPass(d);
            } else if (++d.passTicks > (d.overtaking ? 300 : 240)) { // taking too long: something else is in the way
                if (plugin.getConfig().getBoolean("traffic.log-overtakes", false))
                    plugin.getLogger().info("Gave up passing: car " + c.id + " round " + p.id + " (behind " + String.format("%.1f", behind) + ", shift "
                            + String.format("%.1f", d.shift) + ", " + d.why + ") at " + (int) c.x + " " + (int) c.z);
                endPass(d);
            } else if (d.overtaking) {
                // still behind it and the way out is no longer clear: drop back in behind it
                if (behind < -c.halfLength(cat) && (wide ? !insideFree(c, d, d.shiftTarget, p, cat) : oncoming(c, d, overtakeReach(c, d, p, cat, limit)))) {
                    endPass(d);
                    return Math.min(want, Math.abs(p.speed));
                }
                // (1.20.1) a junction coming up before the pass is done (the car we're passing sped up, say): drop back.
                // Still behind it: back into the lane now. Alongside but not yet past its middle: ease off and stay out
                // until it is ahead again, then pull in behind it (the branch above). Past its middle: finish.
                double left = clearOf - behind;
                if (J != null && J.dist() < box(J.in().to) + 8 + left) {
                    if (behind < -c.halfLength(cat)) {
                        endPass(d);
                        return Math.min(want, Math.abs(p.speed) * 0.8);
                    }
                    if (behind < 0) {
                        d.why = "dropping back behind car " + d.passing;
                        return Math.min(want, Math.abs(p.speed) * 0.7);
                    }
                }
                d.why = "overtaking car " + d.passing;
                // (1.20.1) any cap below the limit (a red light, a turn, something in the way out there) wins over the
                // passing speed: only a car free to do the limit gets the extra
                if (want < limit - 1e-6) return want;
                return Math.max(Math.min(want, limit), Math.min(limit * 1.1, Math.abs(p.speed) + 0.18));
            } else if (d.shift < 0.8 && oncoming(c, d)) {
                d.why = "waiting to pass car " + d.passing;
                return 0;
            } else {
                d.why = "passing car " + d.passing;
                boolean chasing = d.chaseCar != null || d.chasePlayer != null || d.chaseSpot != null;
                return Math.min(Math.min(Math.max(want, 0.12), chasing ? 0.35 : 0.2), hold); // creep round it, but not through a red light
            }
            return want;
        }
        double[] cf = c.forward();
        boolean lined = cf[0] * L.dx + cf[1] * L.dz > 0.9; // only pass once lined up with the lane (not mid-turn)
        Driver bd = blocker == null ? null : drivers.get(blocker.id);
        boolean queueing = bd != null && (bd.why.startsWith("waiting") || bd.why.startsWith("behind") || bd.why.startsWith("giving way")
                || bd.why.startsWith("road out") || bd.why.equals("red light") || bd.why.startsWith("someone in the road")
                || bd.why.startsWith("an animal") || bd.why.equals("oncoming") || bd.why.startsWith("turning round"));
        boolean chasing = d.chaseCar != null || d.chasePlayer != null || d.chaseSpot != null;
        // a bus at its stop (an NPC one, or a player's on the bus job, stopped a few seconds) is driven round too
        boolean atStop = blocker != null && Math.abs(blocker.speed) < 0.02
                && (bd != null && bd.atStop || blocker.route > 0 && blocker.rider(0) != null && blocker.stillTicks > 60);
        // (1.20.1) anything stopped in the road for a few seconds that isn't waiting its turn: an NPC car that broke
        // down, ran out of fuel or was pulled over, a wreck, a player sitting still at the wheel, a parked car
        int stoppedFor = plugin.getConfig().getInt("traffic.pass-stopped-after", 80);
        boolean parked = lined && blocker != null && Math.abs(blocker.speed) < 0.02 && !queueing
                && (blocker.wrecked() || atStop || blocker.rider(0) == null && !blocker.npc
                || blocker.stillTicks > (blocker.npc ? stoppedFor : stoppedFor + 40));
        // police on a chase go round anything stopped (or a parked car they are shoving along)
        // (lined up with the lane or not: one that stopped at an angle steers out round it all the same)
        parked |= chasing && blocker != null && (Math.abs(blocker.speed) < 0.05 || !blocker.npc && blocker.rider(0) == null);
        boolean emergency = (c.siren || c.fleeing) && lined && bd != null && bd.why.startsWith("pulling over"); // (a car fleeing the police too)
        parked |= emergency;
        // something slow in front, going our way, that isn't in a queue: overtake it (never a bus, a car on a chase or
        // one being chased; not when about to pull up at our own stop)
        double[] bf = blocker == null ? null : blocker.forward();
        boolean slow = !parked && lined && blocker != null && !queueing && !chasing && !d.flee && !c.siren && c.route == 0
                && d.stopLane == null && plugin.getConfig().getBoolean("traffic.overtaking", true)
                && bf[0] * L.dx + bf[1] * L.dz > 0.8 && blockerGap < 8 && Math.abs(blocker.speed) > 0.1
                && Math.abs(blocker.speed) < limit * 0.75 && (bd == null || bd.why.isEmpty() || bd.why.startsWith("passing"))
                && !blocker.siren && !blocker.fleeing && !followed(c, blocker, L, cat);
        // near a junction, or one the pass wouldn't be over before reaching (an overtake: the distance we cover while
        // gaining two car lengths and the gap on it)
        double passLength = slow ? overtakeLength(c, blocker, blockerGap, cat, limit)
                : blockerGap + c.halfLength(cat) * 2 + (blocker == null ? c.halfLength(cat) * 2 : blocker.halfLength(cat) * 2) + 4;
        boolean nearJunction = L.edge.ring > 0
                || (J != null && J.dist() < box(J.in().to) + (J.ring() ? 24 : slow ? 14 : 5) + passLength)
                || (plugin.roads.graphIfAny(c.bukkitWorld(plugin)) instanceof Roads.Graph g
                && g.degree(L.from.id) >= 3 && Math.hypot(L.from.x - c.x, L.from.z - c.z) < box(L.from) + (blocker != null && !blocker.npc ? 0.5 : 4));
        if (slow) {
            // (1.20.1) junctions are only looked for 60 blocks ahead, so a pass must be over well inside that
            if (nearJunction || passLength > 45 || straightAhead(c, d) < passLength + 10) {
                d.blockedTicks = 0;
                return want;
            }
            if (++d.blockedTicks < 40) return want;
            double out = wide ? Math.max(3.0, Math.min(3.8, L.edge.lane - 2.0)) : Math.max(3.0, Math.min(3.8, (blocker.x - L.ax) * leftX + (blocker.z - L.az) * leftZ + c.halfWidth(cat) * 2 + 0.8));
            if (wide ? !insideFree(c, d, out, blocker, cat) : oncoming(c, d, overtakeReach(c, d, blocker, cat, limit))) return want; // try again next tick
            d.blockedTicks = 0;
            d.shiftTarget = out;
            d.passing = blocker.id;
            d.passTicks = 0;
            d.overtaking = true;
            if (plugin.getConfig().getBoolean("traffic.log-overtakes", false))
                plugin.getLogger().info("Overtake: car " + c.id + " passing " + blocker.id + " (" + String.format("%.2f", Math.abs(blocker.speed)) + " b/t, limit "
                        + limit + (wide ? ", inside lane" : "") + ") at " + (int) c.x + " " + (int) c.z);
            return want;
        }
        if (!parked || (want > 0.02 && !emergency) || (nearJunction && !(chasing && L.edge.ring == 0))) {
            d.blockedTicks = 0;
            return want;
        }
        if (++d.blockedTicks < (emergency || chasing ? 4 : atStop ? 20 : 30)) return want;
        d.blockedTicks = 0;
        // nothing to pass into when the road ends just past it: turn round (the caller does)
        boolean deadEnd = d.next != null && d.next.from == L.to && d.next.to == L.from;
        double toEnd = Math.hypot(L.bx - c.x, L.bz - c.z);
        if (deadEnd && toEnd < blockerGap + c.halfLength(cat) * 4 + 6) return -1;
        // how far left the blocker sits from our lane line, and how far left we need to be to clear it
        double bs = (blocker.x - L.ax) * leftX + (blocker.z - L.az) * leftZ;
        // (1.20.1) how far it sticks out across our lane: a wreck or a car left at an angle sticks out further
        double[] bfw = blocker.forward();
        double along = Math.abs(bfw[0] * L.dx + bfw[1] * L.dz), across = Math.abs(bfw[0] * L.dz - bfw[1] * L.dx);
        double extent = blocker.halfWidth(cat) * along + blocker.halfLength(cat) * across;
        d.shiftTarget = Math.max(1.0, Math.min(3.8, bs + extent + c.halfWidth(cat) + 0.5));
        d.passing = blocker.id;
        d.passTicks = 0;
        d.overtaking = false;
        if (plugin.getConfig().getBoolean("traffic.log-overtakes", false))
            plugin.getLogger().info("Going round: car " + c.id + " round stopped " + blocker.id + " (still " + blocker.stillTicks + " ticks"
                    + (blocker.rider(0) instanceof Player rp ? ", driver " + rp.getName() : "") + ") at " + (int) c.x + " " + (int) c.z);
        if (blockerGap < 3) { // too close to steer out: back up a little first
            d.reverseTicks = 14;
            d.reverseSteer = 0;
        }
        return want;
    }

    /** Another car close in front of `slow` (it's in a queue, or slowing for someone: no point passing it). */
    private boolean followed(Car c, Car slow, Roads.Lane L, Catalog cat) {
        for (Car o : plugin.cars.cars.values()) {
            if (o == c || o == slow || !o.spawned() || !o.world.equals(c.world) || Math.abs(o.y - c.y) > 2.5) continue;
            double ox = o.x - slow.x, oz = o.z - slow.z;
            double a = ox * L.dx + oz * L.dz, s = ox * L.dz - oz * L.dx;
            if (a > 0 && a < 20 + slow.halfLength(cat) && Math.abs(s) < 1.8) return true;
        }
        return false;
    }

    /** How far the road runs on more or less straight (within 25 degrees of this lane) from here, along our lanes. */
    private static double straightAhead(Car c, Driver d) {
        Roads.Lane L = d.lane;
        double run = (1 - L.progress(c.x, c.z)) * L.length;
        Roads.Lane prev = L;
        for (int i = -1; i < d.later.size() && run < 120; i++) {
            Roads.Lane n = i < 0 ? d.next : d.later.get(i);
            if (n == null || n.dx * L.dx + n.dz * L.dz < 0.9 || n.dx * prev.dx + n.dz * prev.dz < 0.95) break;
            run += n.length;
            prev = n;
        }
        return run;
    }

    private static void endPass(Driver d) {
        d.passing = null;
        d.shiftTarget = 0;
        d.overtaking = false;
    }

    /** How far we drive to overtake a slow car: gaining the gap, our length and its length and a safe gap, at the
     *  speed we pass at. */
    private static double overtakeLength(Car c, Car slow, double gap, Catalog cat, double limit) {
        double vs = Math.abs(slow.speed), vp = Math.min(limit * 1.1, Math.max(limit, vs + 0.18));
        double gain = gap + c.halfLength(cat) * 2 + slow.halfLength(cat) * 2 + 4;
        return gain * vp / Math.max(0.05, vp - vs);
    }

    /** How far up the other side of the road it must be clear: the rest of the pass, plus as far as a car coming the
     *  other way at the limit drives meanwhile. */
    private double overtakeReach(Car c, Driver d, Car slow, Catalog cat, double limit) {
        double ahead = Math.max(0, (slow.x - c.x) * d.lane.dx + (slow.z - c.z) * d.lane.dz) + slow.halfLength(cat) + c.halfLength(cat) * 2 + 4;
        double vs = Math.abs(slow.speed), vp = Math.min(limit * 1.1, Math.max(limit, vs + 0.18));
        double ticks = ahead / Math.max(0.05, vp - vs);
        return Math.min(90, ticks * vp + ticks * limit + 8);
    }

    /** The inside lane (`out` blocks left of ours, on a road with two lanes each way) is free: nothing from 10 blocks
     *  behind us to the far end of the pass, apart from the car being passed. */
    private boolean insideFree(Car c, Driver d, double out, Car passing, Catalog cat) {
        Roads.Lane L = d.lane;
        for (Car o : plugin.cars.cars.values()) {
            if (o == c || o == passing || !o.spawned() || !o.world.equals(c.world) || Math.abs(o.y - c.y) > 2.5) continue;
            double ox = o.x - c.x, oz = o.z - c.z;
            double a = ox * L.dx + oz * L.dz, s = ox * L.dz - oz * L.dx;
            if (a < -10 || a > 30 || Math.abs(s - (out - d.shift)) > 2.2) continue;
            return false;
        }
        return true;
    }

    /** Another car on our way in the next `dist` blocks (waiting in the queue in front of us). */
    private boolean queuedAhead(Car c, Driver d, double t, double dist, Catalog cat) {
        if (dist <= 0) return false;
        List<double[]> pts = new ArrayList<>();
        for (double s = c.halfLength(cat) + 0.5; s <= dist; s += 1.0) pts.add(pointAhead(d, t, s));
        for (Car o : plugin.cars.cars.values()) {
            if (o == c || !o.spawned() || !o.world.equals(c.world) || Math.abs(o.y - c.y) > 2.5) continue;
            if (Math.abs(o.x - c.x) > dist + 3 || Math.abs(o.z - c.z) > dist + 3) continue;
            for (double[] p : pts) if (Math.hypot(o.x - p[0], o.z - p[1]) < 1.45) return true;
        }
        return false;
    }

    /** Room for the whole car on the road out of the junction: no slow car in its first few blocks. */
    private boolean exitClear(Car c, Roads.Lane n, double box, Catalog cat) {
        if (n == null) return true;
        double need = box + c.halfLength(cat) * 2 + 3;
        for (Car o : plugin.cars.cars.values()) {
            if (o == c || !o.spawned() || !o.world.equals(c.world) || Math.abs(o.y - c.y) > 2.5) continue;
            double ox = o.x - n.ax, oz = o.z - n.az;
            double a = ox * n.dx + oz * n.dz, s = ox * n.dz - oz * n.dx;
            if (a < box - 1 || a > need || Math.abs(s) > 1.8) continue;
            if (Math.abs(o.speed) < 0.1) return false;
        }
        return true;
    }

    /** A car coming the other way on our left within the next 30 blocks, or one standing in the gap we'd use. */
    private boolean oncoming(Car c, Driver d) {
        return oncoming(c, d, 30);
    }

    /** The same, `reach` blocks up the road. */
    private boolean oncoming(Car c, Driver d, double reach) {
        Roads.Lane L = d.lane;
        for (Car o : plugin.cars.cars.values()) {
            if (o == c || !o.spawned() || !o.world.equals(c.world) || o.id.equals(d.passing) || Math.abs(o.y - c.y) > 2.5) continue;
            double ox = o.x - c.x, oz = o.z - c.z;
            double a = ox * L.dx + oz * L.dz, s = ox * L.dz - oz * L.dx;
            if (a < -2 || a > reach || s < 0.6 || s > 6) continue;
            double[] of = o.forward();
            if (Math.abs(o.speed) < 0.02 ? a < 12 : of[0] * L.dx + of[1] * L.dz < -0.3) return true; // moving towards us, or parked in the gap
        }
        return false;
    }

    /** The point `dist` blocks ahead along the lanes, from progress t on the current lane. */
    private static double[] pointAhead(Driver d, double t, double dist) {
        Roads.Lane l = d.lane, n = d.next;
        double from = Math.max(0, t);
        for (int i = 0; ; i++) {
            double[] k = corner(l, n);
            double end = k != null ? k[2] : 1; // where this lane is left for the next
            double left = l.length * (end - from);
            if (dist <= left || n == null) {
                double f = Math.min(end, from + Math.max(0, dist) / l.length);
                return new double[]{l.ax + (l.bx - l.ax) * f, l.az + (l.bz - l.az) * f};
            }
            dist -= Math.max(0, left);
            from = k != null ? k[3] : 0;
            l = n;
            n = i < d.later.size() ? d.later.get(i) : null;
        }
    }

    /**
     * Turning right (or leaving a roundabout), the next lane's line starts behind the end of this one: it lies to the
     * right of the road ahead, which is the corner to drive round. Cars that drove to the end of the lane and then
     * back to the start of the next one swung out wide, across the other lane of the road they turned into, into
     * the cars waiting there. Returns the point where the two lane lines cross, with how far along this lane (0..1)
     * and the next (may be a little below 0) it is; null when the next lane starts at or past the end of this one
     * (straight on, a left turn) or the lines don't cross near the end.
     */
    static double[] corner(Roads.Lane a, Roads.Lane b) {
        if (b == null) return null;
        if ((b.ax - a.bx) * a.dx + (b.az - a.bz) * a.dz > -0.3) return null;
        double cross = a.dx * b.dz - a.dz * b.dx;
        if (Math.abs(cross) < 0.35) return null; // nearly straight on, or turning right round
        double s = ((b.ax - a.ax) * b.dz - (b.az - a.az) * b.dx) / cross;
        double cx = a.ax + a.dx * s, cz = a.az + a.dz * s;
        double u = (cx - b.ax) * b.dx + (cz - b.az) * b.dz;
        if (s > a.length + 0.01 || s < 0 || a.length - s > 7 || u < -2.5 || u > 7 || u > b.length - 1) return null;
        return new double[]{cx, cz, s / a.length, u / b.length};
    }

    /** Where (0..1) a car leaves lane a for lane b: the end, or the corner it cuts. */
    static double cornerAt(Roads.Lane a, Roads.Lane b) {
        double[] k = corner(a, b);
        return k == null ? 1 : k[2];
    }

    /** A car stopped in the first few blocks of a road out of a roundabout (no room to get off the ring). */
    private boolean exitBlocked(Car c, Roads.Lane n) {
        Catalog cat = plugin.catalog;
        double need = c.halfLength(cat) * 2 + 4;
        for (Car o : plugin.cars.cars.values()) {
            if (o == c || !o.spawned() || !o.world.equals(c.world) || Math.abs(o.y - c.y) > 2.5) continue;
            double ox = o.x - n.ax, oz = o.z - n.az;
            double a = ox * n.dx + oz * n.dz, s = ox * n.dz - oz * n.dx;
            if (a < -1 || a > need || Math.abs(s) > 1.8) continue;
            if (Math.abs(o.speed) < 0.06) return true;
        }
        return false;
    }

    /** How far out from a junction's middle cars wait (its own size, or traffic.junction-half). */
    double box(Roads.Node n) {
        return (n != null && n.box > 0 ? n.box : plugin.getConfig().getDouble("traffic.junction-half", 7.5));
    }

    /** The roundabout lane coming into a point of the ring, or null. */
    private static Roads.Lane ringInto(Roads.Graph g, int node) {
        for (Roads.Lane l : g.into(node)) if (l.edge.ring > 0) return l;
        return null;
    }

    /**
     * Nobody on the roundabout coming towards the way in (the 24 blocks of ring before it) and nobody just past it,
     * so a car can pull onto the ring.
     */
    private Car giveWayTo(Car c, Roads.Node n, Roads.Lane fwd, Roads.Graph g) {
        List<double[]> pts = new ArrayList<>();
        Roads.Lane back = ringInto(g, n.id);
        double left = 24;
        for (int guard = 0; back != null && left > 0 && guard < 12; guard++) {
            for (double s = 0; s <= back.length && s <= left; s += 1.0) {
                double f = 1 - s / back.length;
                pts.add(new double[]{back.ax + (back.bx - back.ax) * f, back.az + (back.bz - back.az) * f});
            }
            left -= back.length;
            back = ringInto(g, back.from.id);
        }
        for (double s = 0; s <= Math.min(fwd.length, 8); s += 1.0) {
            double f = s / fwd.length;
            pts.add(new double[]{fwd.ax + (fwd.bx - fwd.ax) * f, fwd.az + (fwd.bz - fwd.az) * f});
        }
        for (Car o : plugin.cars.cars.values()) {
            if (o == c || !o.spawned() || !o.world.equals(c.world) || Math.abs(o.y - c.y) > 3) continue;
            if (Math.abs(o.x - n.x) > 40 || Math.abs(o.z - n.z) > 40) continue;
            for (double[] p : pts) if (Math.hypot(o.x - p[0], o.z - p[1]) < 2.3) return o;
        }
        return null;
    }

    private void release(Car c, Driver d) {
        if (d.holding == null) return;
        var held = junctions.get(c.world);
        var in = held == null ? null : held.get(d.holding);
        if (in != null) in.remove(c.id);
        d.holding = null;
    }

    /** For the stuck log: where the car a driver is waiting behind is, and what it is doing. */
    private String describe(String why) {
        int at = why == null ? -1 : why.lastIndexOf(" car ");
        if (at < 0 || !(why.startsWith("behind car ") || why.startsWith("waiting at a junction") || why.startsWith("giving way"))) return "";
        Car o = plugin.cars.cars.get(why.substring(at + 5).trim());
        if (o == null) return " (gone)";
        Driver od = drivers.get(o.id);
        return " (that car at " + String.format("%.1f %.1f yaw %.0f", o.x, o.z, o.yaw) + ", " + Math.round(Math.abs(o.speed) * 72) + " km/h, "
                + (od == null ? "no driver" : "lane " + (od.lane == null ? "-" : od.lane.from.id + ">" + od.lane.to.id) + ", holding " + od.holding + (od.holdPassed ? " (through it)" : "") + ", " + od.why) + ")";
    }

    /** Points every 0.75 blocks along a car's way through a junction: in along one lane, out along the next. */
    static double[][] junctionPath(Roads.Lane in, Roads.Lane out, double box) {
        double[][] corners = {
                {in.bx - in.dx * (box + 1), in.bz - in.dz * (box + 1)}, {in.bx, in.bz},
                {out.ax, out.az}, {out.ax + out.dx * (box + 1), out.az + out.dz * (box + 1)}};
        java.util.List<double[]> pts = new java.util.ArrayList<>();
        for (int i = 0; i < 3; i++) {
            double[] p = corners[i], q = corners[i + 1];
            int n = Math.max(1, (int) Math.ceil(Math.hypot(q[0] - p[0], q[1] - p[1]) / 0.75));
            for (int k = 0; k < n; k++) pts.add(new double[]{p[0] + (q[0] - p[0]) * k / n, p[1] + (q[1] - p[1]) * k / n});
        }
        pts.add(corners[3]);
        return pts.toArray(new double[0][]);
    }

    /**
     * Two ways through a junction that can't be driven at the same time. Only two cars going straight on from
     * opposite sides share a junction (their lanes stay apart); turning cars cut the corner, so they go alone.
     */
    static boolean crosses(double[][] a, double[][] b) {
        double[] da = dir(a), db = dir(b);
        boolean straightA = da[0] * da[2] + da[1] * da[3] > 0.95, straightB = db[0] * db[2] + db[1] * db[3] > 0.95;
        boolean opposite = da[0] * db[0] + da[1] * db[1] < -0.95;
        if (straightA && straightB && opposite) {
            for (double[] p : a) for (double[] q : b) if (Math.hypot(p[0] - q[0], p[1] - q[1]) < 2.6) return true;
            return false;
        }
        return true;
    }

    /** The direction a junction path comes in and the direction it goes out (unit x, z each). */
    private static double[] dir(double[][] p) {
        int n = p.length;
        double ix = p[1][0] - p[0][0], iz = p[1][1] - p[0][1], ox = p[n - 1][0] - p[n - 2][0], oz = p[n - 1][1] - p[n - 2][1];
        double il = Math.max(1e-6, Math.hypot(ix, iz)), ol = Math.max(1e-6, Math.hypot(ox, oz));
        return new double[]{ix / il, iz / il, ox / ol, oz / ol};
    }
}
