package net.moddedrealms.city;

import io.papermc.paper.datacomponent.item.ResolvableProfile;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.title.Title;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.SoundCategory;
import org.bukkit.World;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Mannequin;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.profile.PlayerTextures;

/**
 * City jobs, the first way to earn city money. A shift lends you a work car parked at the nearest kerb, and the bar
 * at the top of the screen (the GPS) points at each stop.
 *
 * - Delivery driver: pick up a parcel at a shop, café, restaurant or bar and take it to a home, flats, office or
 *   hotel. Pay grows with the distance, plus a bonus for a fast delivery.
 * - Taxi driver: a passenger waits on the pavement; stop next to them and they get in the back. Drive them to their
 *   address and stop: the fare grows with the distance, and they tip a fast, smooth ride. Needs the taxi licence.
 * - Courier: deliveries on foot, shorter and for less pay, for players without a car licence.
 * - Ride-share driver: the taxi job in your own car (car licence, a car of your own); the app keeps a share.
 * - Paramedic (car licence): an ambulance, siren on, to someone who has fallen ill; they get in the back and you take
 *   them to the hospital (Services).
 * - Firefighter (car licence): the fire car, siren on, to a building on fire; get out and hold right-click with the
 *   fire hose at the flames until they are out.
 *
 * Stops are the pavement in front of the city's lots (built ones first), addressed "No. <lot> <street>".
 */
final class Jobs implements Listener {

    enum Kind {
        DELIVERY("delivery", "Delivery driver", "white", "diesel"),
        TAXI("taxi", "Taxi driver", "yellow", "i4"),
        COURIER("courier", "Courier", null, null),
        RIDE("ride", "Ride-share driver", null, null),
        PARAMEDIC("paramedic", "Paramedic", "white", "diesel"),
        FIREFIGHTER("firefighter", "Firefighter", "red", "diesel"),
        POLICE("police", "Police officer", "black", "v8"),
        BUS("bus", "Bus driver", "blue", "diesel"),
        TOW("tow", "Tow truck driver", "yellow", "diesel");

        final String id, title, colour, engine;

        Kind(String id, String title, String colour, String engine) {
            this.id = id;
            this.title = title;
            this.colour = colour;
            this.engine = engine;
        }

        static Kind of(String s) {
            for (Kind k : values()) if (k.id.equalsIgnoreCase(s) || k.name().equalsIgnoreCase(s)) return k;
            return null;
        }
    }

    /** A spot on the pavement in front of a lot. */
    record Stop(String place, String address, double x, double y, double z, float facing) {}

    static final class Shift {
        final UUID player;
        final Kind kind;
        Car car;              // the car lent for this shift
        Stop from, to;
        int stage;            // 0: on the way to the pick-up, 1: on the way to the drop-off
        int stageStart;       // plugin tick the stage started
        int nextAt;           // the next job is handed out at this tick (0 = not waiting)
        int bumps, warnedAt;
        Mannequin passenger;
        String passengerName;
        long done, earned;
        boolean ownCar;       // a ride-share shift in the player's own car: it stays when the shift ends
        int fire;             // a firefighter's fire: how much is left to put out (0 = none)
        double fx, fy, fz;    // where the flames are
        int busRoute, busNext; // a bus driver's route and the stop they are driving to (stage 1: doors open there)
        Car wreck;            // a tow truck driver's wreck (stage 1: on the hook)
        boolean madeWreck;    // a breakdown made for the job (taken away at the end), not someone's car
        UUID patient;         // (1.21) a paramedic's patient who is a real player, down and calling for an ambulance

        boolean parcels() {
            return kind == Kind.DELIVERY || kind == Kind.COURIER;
        }

        Shift(UUID player, Kind kind) {
            this.player = player;
            this.kind = kind;
        }
    }

    static final Set<String> BUSINESSES = Set.of("shop", "cafe", "restaurant", "bar");
    static final Set<String> DOORSTEPS = Set.of("home", "flats", "office", "hotel");
    static final String[] NAMES = {"Ari", "Mo", "Priya", "Jonas", "Lena", "Tomás", "Kemi", "Sam", "Yuki", "Dev",
            "Rosa", "Theo", "Nadia", "Felix", "Ines", "Omar", "Hana", "Luca", "Maya", "Bo"};
    private static final String[] PATIENTS = {"Ow, my ankle...", "I feel so dizzy.", "Thank you for coming so fast!",
            "I think I ate something bad.", "I fell off my bike.", "Is it far to the hospital?"};
    private static final String[] GREETINGS = {"Thanks for stopping!", "Finally, a taxi!", "I'm running late, step on it!",
            "Nice car.", "Take the scenic route, I'm in no hurry.", "Phew, my feet hurt."};

    private final CityPlugin plugin;
    final Map<UUID, Shift> shifts = new HashMap<>();
    private final Random random = new Random();

    Jobs(CityPlugin plugin) {
        this.plugin = plugin;
    }

    Shift of(Player p) {
        return shifts.get(p.getUniqueId());
    }

    private int pay(String key, int def) {
        return plugin.getConfig().getInt("jobs." + key, def);
    }

    private double payD(String key, double def) {
        return plugin.getConfig().getDouble("jobs." + key, def);
    }

    // ---------------------------------------------------------------------------------------------- shifts

    void start(Player p, Kind kind) {
        World w = plugin.city.world();
        if (w == null || p.getWorld() != w) {
            plugin.deny(p, "Jobs are in Realm City. /city spawn takes you there.");
            return;
        }
        if (kind != Kind.BUS && kind != Kind.TOW && plugin.lots.lots.stream().noneMatch(l -> l.world.equals(w.getName()))) {
            plugin.deny(p, "The city has no addresses yet (an admin runs /city build).");
            return;
        }
        Licences lic = plugin.licences;
        if (kind == Kind.DELIVERY && !lic.has(p, "B")) {
            plugin.tell(p, "Driving the van needs a car licence (B), so you'll deliver on foot as a courier for now. "
                    + "Get your licence at the driving school (phone, Licences).");
            kind = Kind.COURIER;
        }
        if (kind == Kind.TAXI && !lic.has(p, "TAXI")) {
            plugin.deny(p, "Taxi drivers need a taxi licence (and a car licence first). Get them at the driving school: phone, Licences.");
            return;
        }
        if (plugin.police.isHeld(p)) {
            plugin.deny(p, "Not while you're under arrest.");
            return;
        }
        if (kind == Kind.POLICE && plugin.police.level(p) > 0) {
            plugin.deny(p, "The police don't hire people they're looking for. Lose your wanted level first.");
            return;
        }
        if ((kind == Kind.BUS || kind == Kind.TOW) && !lic.has(p, "B")) {
            plugin.deny(p, (kind == Kind.BUS ? "Bus" : "Tow truck") + " drivers need a car licence (B). Get one at the driving school: phone, Licences.");
            return;
        }
        int busRoute = 0;
        if (kind == Kind.BUS) {
            busRoute = plugin.buses.routeFor(p);
            if (busRoute == 0) {
                plugin.deny(p, "Every bus route has a driver, or there are no bus stops yet.");
                return;
            }
        }
        if ((kind == Kind.PARAMEDIC || kind == Kind.FIREFIGHTER || kind == Kind.POLICE) && !lic.has(p, "B")) {
            plugin.deny(p, (kind == Kind.PARAMEDIC ? "Paramedics" : kind == Kind.POLICE ? "Police officers" : "Firefighters") + " drive to every call: you need a car licence (B) first. "
                    + "Get one at the driving school: phone, Licences.");
            return;
        }
        Car own = null;
        if (kind == Kind.RIDE) {
            if (!lic.has(p, "B")) {
                plugin.deny(p, "Ride-share drivers need a car licence (B). Get one at the driving school: phone, Licences.");
                return;
            }
            for (Car c : plugin.cars.ownedBy(p)) if (!c.work && c.world.equals(w.getName())) { own = c; break; }
            if (own == null) {
                plugin.deny(p, "Ride-share is driving people in your own car, and you don't have one yet. The car dealer is in your phone.");
                return;
            }
            if (own.occupied() && plugin.jobs.riding(p) != own) {
                plugin.deny(p, "Someone is sitting in your car.");
                return;
            }
        }
        Shift old = of(p);
        if (old != null) {
            if (old.kind == kind) {
                plugin.tell(p, "You're already on a " + kind.title.toLowerCase() + " shift. /job quit ends it.");
                return;
            }
            end(p, old, false);
        }
        Shift s = new Shift(p.getUniqueId(), kind);
        shifts.put(s.player, s);
        s.busRoute = busRoute;
        switch (kind) {
            case TAXI -> {
                s.car = lendCar(p, kind);
                plugin.tell(p, "You're a taxi driver. Your yellow taxi is waiting for you: walk to it (the bar leads you there) and right-click its driver's door. "
                        + "The bar at the top leads you to your fare; stop right next to them and they get in.");
            }
            case DELIVERY -> {
                s.car = lendCar(p, kind);
                plugin.tell(p, "You're a delivery driver. Your white van is waiting for you: walk to it (the bar leads you there) and right-click its driver's door. "
                        + "The bar at the top leads you to each pick-up and drop-off; pull up and stop there.");
            }
            case COURIER -> plugin.tell(p, "You're a courier. The bar at the top leads you to each pick-up and drop-off: walk or run there.");
            case PARAMEDIC -> {
                s.car = lendCar(p, kind);
                plugin.tell(p, "You're a paramedic. Your ambulance is waiting for you: walk to it (the bar leads you there) and right-click its driver's door. The bar at the top "
                        + "leads you to each patient, siren on (other cars pull over); stop right next to them and they get in, then take them to "
                        + plugin.services.hospitalName() + ".");
            }
            case FIREFIGHTER -> {
                s.car = lendCar(p, kind);
                giveHose(p);
                plugin.tell(p, "You're a firefighter. Your fire car is waiting at the fire station (the bar leads you there), and the fire hose is in your inventory. "
                        + "Drive to each fire (siren on), get out and hold right-click with the hose at the flames until they're out.");
            }
            case POLICE -> {
                s.car = lendCar(p, kind);
                plugin.police.giveGear(p);
                plugin.tell(p, "You're a police officer. Your police car is waiting at the police station (the bar leads you there); your pistol, carbine, taser and "
                        + "handcuffs are in your inventory. Calls come over the radio and the bar at the top leads you there. Shoot only "
                        + "at tyres and at people who are wanted: hitting a bystander is a warning, three and you're suspended.");
            }
            case BUS -> {
                plugin.buses.takeOver(s.busRoute);
                s.car = lendCar(p, kind);
                s.car.route = s.busRoute;
                if (s.car.spawned()) {
                    s.car.despawn();
                    s.car.spawn(plugin); // with the route board
                }
                s.busNext = plugin.buses.nearestIndex(s.busRoute, p.getLocation());
                uniform(p, "bus_driver_cap", org.bukkit.inventory.EquipmentSlot.HEAD, "Bus driver's cap");
                plugin.tell(p, "You're driving the " + Buses.routeName(s.busRoute) + " bus. It's waiting for you (the bar leads you there). Drive to each stop "
                        + "on the route, stop by the sign and the doors open; you're paid at every stop. The NPC bus on this route is off while you drive it.");
            }
            case TOW -> {
                s.car = lendCar(p, kind);
                uniform(p, "tow_vest", org.bukkit.inventory.EquipmentSlot.CHEST, "Hi-vis vest");
                plugin.tell(p, "You're a tow truck driver. Your truck is waiting for you (the bar leads you there). Drive to each wreck, stop "
                        + "right behind it to hook it on, and take it to the impound lot. Paid per tow.");
            }
            case RIDE -> {
                s.car = own;
                s.ownCar = true;
                if (riding(p) != own && Math.hypot(own.x - p.getX(), own.z - p.getZ()) > 40) {
                    Location at = kerbNear(p.getLocation());
                    plugin.cars.moveTo(own, at);
                    if (!own.spawned()) own.spawn(plugin);
                    plugin.tell(p, "Your car is parked at the kerb nearby.");
                }
                plugin.tell(p, "You're driving for the ride-share app in your own car. The bar at the top leads you to your rider; "
                        + "stop right next to them and they get in. The app keeps " + Math.round(payD("ride.app-fee", 0.25) * 100) + "% of each fare.");
            }
        }
        plugin.tell(p, (plugin.money.of(p).bank ? "Pay goes straight into your bank."
                : "Pay comes in cash notes until you open an account at the bank.") + " /money shows your funds. /job quit ends the shift.");
        p.playSound(p, Sound.BLOCK_NOTE_BLOCK_PLING, SoundCategory.PLAYERS, 0.7f, 1.4f);
        next(p, s);
    }

    void end(Player p, Shift s, boolean quiet) {
        shifts.remove(s.player);
        removePassenger(s, false);
        if (p != null) takeHose(p);
        if (p != null) takeUniform(p);
        if (s.kind == Kind.BUS) plugin.buses.giveBack(s.busRoute);
        if (s.kind == Kind.TOW) dropWreck(s, true);
        if (s.kind == Kind.POLICE) plugin.police.offDuty(p, s);
        if (s.car != null && plugin.cars.cars.containsKey(s.car.id) && !s.ownCar) {
            if (p != null && p.getVehicle() != null && s.car.id.equals(carId(p.getVehicle()))) p.leaveVehicle();
            plugin.cars.remove(s.car);
        }
        plugin.city.gps.remove(s.player);
        if (!quiet && p != null)
            plugin.tell(p, "Shift over: " + s.done + (s.done == 1 ? " job, " : " jobs, ") + Money.fmt(s.earned) + " earned. You have "
                    + Money.fmt(plugin.money.cash(p)) + "." + (s.car != null && !s.ownCar ? " The work car has gone back to the depot." : ""));
    }

    void shutdown() {
        for (Shift s : new ArrayList<>(shifts.values())) end(plugin.getServer().getPlayer(s.player), s, true);
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        Shift s = of(e.getPlayer());
        if (s != null) end(e.getPlayer(), s, true);
    }

    @EventHandler
    public void onWorld(PlayerChangedWorldEvent e) {
        Shift s = of(e.getPlayer());
        if (s != null) end(e.getPlayer(), s, false);
    }

    // ---------------------------------------------------------------------------------------------- the work car

    /** A car of the job's colour and engine, parked at the kerb of the nearest road and facing along it. */
    private Car lendCar(Player p, Kind kind) {
        // the car waits where the job keeps them (police station, hospital, fire station, vehicle depot); only with no
        // such place marked yet is it left by the player
        Location depot = plugin.services.get(switch (kind) {
            case POLICE -> "police";
            case PARAMEDIC -> "hospital";
            case FIREFIGHTER -> "fire";
            default -> "depot";
        });
        Location at = kerbNear(depot != null && depot.getWorld() == p.getWorld() ? depot : p.getLocation());
        // the delivery job gets the delivery van (1.16); the others keep the saloon (the taxi's riders sit in the back)
        String model = kind == Kind.DELIVERY && plugin.catalog.vehicles.containsKey("van") ? "van"
                : kind == Kind.BUS && plugin.catalog.vehicles.containsKey("bus") ? "bus"
                : kind == Kind.TOW && plugin.catalog.vehicles.containsKey("tow") ? "tow" : null;
        Car c = plugin.cars.add(p.getUniqueId().toString(), model, kind.colour, at, false);
        c.engine = plugin.catalog.engines.containsKey(kind.engine) ? kind.engine : null;
        c.work = true;
        if (kind == Kind.PARAMEDIC) c.service = "ambulance";
        if (kind == Kind.FIREFIGHTER) c.service = "fire";
        if (kind == Kind.POLICE) c.service = "police";
        plugin.cars.moveTo(c, at);
        if (!c.spawned() && at.getWorld().isChunkLoaded(at.getBlockX() >> 4, at.getBlockZ() >> 4)) c.spawn(plugin);
        return c;
    }

    Location kerbNear(Location l) {
        World w = l.getWorld();
        Roads.Graph g = plugin.roads.graphIfAny(w);
        Location best = null;
        double bd = 48 * 48;
        if (g != null) for (Roads.Lane ln : g.lanes()) {
            if (ln.length < 8) continue; // hand-built roads come in short pieces (most 8 to 12 blocks)
            double t = Math.max(0.25, Math.min(0.75, ln.progress(l.getX(), l.getZ())));
            double rx = -ln.dz, rz = ln.dx; // over to the kerb on the lane's right
            double px = ln.ax + ln.dx * ln.length * t + rx * 2.0, pz = ln.az + ln.dz * ln.length * t + rz * 2.0;
            double d = (px - l.getX()) * (px - l.getX()) + (pz - l.getZ()) * (pz - l.getZ());
            if (d >= bd || Math.abs(ln.y(t) - l.getY()) >= 12) continue;
            boolean inJunction = false; // never park in a junction (cars wait for the way through to clear)
            for (Roads.Node n : new Roads.Node[]{ln.from, ln.to})
                if (g.degree(n.id) >= 3 && Math.hypot(px - n.x, pz - n.z) < (n.box > 0 ? n.box : plugin.getConfig().getDouble("traffic.junction-half", 7.5)) + 4)
                    inJunction = true;
            if (!inJunction) {
                bd = d;
                best = new Location(w, px, ln.y(t), pz, (float) Math.toDegrees(Math.atan2(-ln.dx, ln.dz)), 0);
            }
        }
        if (best != null) return best;
        double yaw = Math.toRadians(l.getYaw());
        return new Location(w, l.getX() - Math.sin(yaw) * 4, l.getY(), l.getZ() + Math.cos(yaw) * 4, l.getYaw() + 90, 0);
    }

    private String carId(Entity seat) {
        if (!"carseat".equals(seat.getPersistentDataContainer().get(plugin.kKind, PersistentDataType.STRING))) return null;
        return seat.getPersistentDataContainer().get(plugin.kCar, PersistentDataType.STRING);
    }

    /** The car this player is driving, or null. */
    Car driving(Player p) {
        Entity v = p.getVehicle();
        if (v == null || carId(v) == null) return null;
        Integer idx = v.getPersistentDataContainer().get(plugin.kDoor, PersistentDataType.INTEGER);
        return idx != null && idx == 0 ? plugin.cars.carOf(v) : null;
    }

    /** The car this player sits in (any seat), or null. */
    Car riding(Player p) {
        Entity v = p.getVehicle();
        return v == null || carId(v) == null ? null : plugin.cars.carOf(v);
    }

    // ---------------------------------------------------------------------------------------------- stops

    static String typeName(String type) {
        if (type == null) return "Building site";
        return switch (type) {
            case "cafe" -> "Café";
            case "flats" -> "Block of flats";
            default -> Character.toUpperCase(type.charAt(0)) + type.substring(1);
        };
    }

    Stop stop(World w, Lots.Lot l) {
        double x = l.x + l.sx / 2.0, z = l.z + l.sz / 2.0, ox = 0, oz = 0;
        switch (l.front) {
            case 0 -> { z = l.z - 1.5; oz = -1; }
            case 1 -> { x = l.x + l.sx + 1.5; ox = 1; }
            case 2 -> { z = l.z + l.sz + 1.5; oz = 1; }
            default -> { x = l.x - 1.5; ox = -1; }
        }
        float facing = (float) Math.toDegrees(Math.atan2(-ox, oz));
        CityPlan.Street st = null;
        for (int out = 0; out <= 8 && st == null; out += 2) st = plugin.city.streetAt(x + ox * out, z + oz * out);
        String street = st != null ? st.name : l.district != null ? l.district : "Realm City";
        int roadY = plugin.city.built != null ? plugin.city.built.roadY : l.y - 1;
        double y = Car.groundAt(w, x, z, roadY + 3);
        if (y < roadY - 1) y = roadY + 1;
        String place = typeName(l.type);
        if (!plugin.lots.empty(l)) {
            Designs.Building b = plugin.designs.buildings.get(l.building);
            Designs.Design d = b == null ? null : plugin.designs.designs.get(b.design);
            if (d != null && d.name != null && !d.name.isBlank()) place = d.name;
        }
        return new Stop(place, "No. " + l.id + " " + street, x, y, z, facing);
    }

    /** A random stop between min and max blocks from (fx, fz), of one of the types, built lots first; widens if none. */
    Stop pick(World w, double fx, double fz, double min, double max, Set<String> types) {
        for (int attempt = 0; attempt < 3; attempt++) {
            List<Lots.Lot> built = new ArrayList<>(), any = new ArrayList<>();
            for (Lots.Lot l : plugin.lots.lots) {
                if (!l.world.equals(w.getName())) continue;
                if (attempt < 2 && types != null && (l.type == null || !types.contains(l.type))) continue;
                double d = Math.hypot(l.x + l.sx / 2.0 - fx, l.z + l.sz / 2.0 - fz);
                if (attempt == 0 && (d < min || d > max)) continue;
                if (d < 20) continue;
                any.add(l);
                if (!plugin.lots.empty(l)) built.add(l);
            }
            List<Lots.Lot> from = !built.isEmpty() ? built : any;
            if (!from.isEmpty()) return stop(w, from.get(random.nextInt(from.size())));
        }
        return null;
    }

    // ---------------------------------------------------------------------------------------------- the jobs

    private void next(Player p, Shift s) {
        World w = p.getWorld();
        removePassenger(s, false);
        s.stage = 0;
        s.stageStart = plugin.ticks();
        s.bumps = 0;
        if (s.kind == Kind.POLICE) {
            plugin.police.newCall(p, s);
            return;
        }
        if (s.kind == Kind.BUS) {
            Buses.Stop st = plugin.buses.stopOf(s.busRoute, s.busNext);
            s.from = s.to = st == null ? null : new Stop(st.name, Buses.routeName(s.busRoute), st.x, st.y, st.z, (float) st.yaw);
            if (s.from != null) {
                guide(p, s);
                plugin.tell(p, "Next stop: " + st.name + " (" + far(p, s.from) + " m). Follow the bar at the top.");
            } else {
                plugin.deny(p, "This route has no stops any more.");
                end(p, s, false);
            }
            return;
        } else if (s.kind == Kind.TOW) {
            if (!findWreck(p, s)) {
                plugin.deny(p, "No wrecks to tow right now. Try again in a minute.");
                end(p, s, false);
                return;
            }
            s.to = impoundStop(w);
            if (s.to == null) {
                plugin.deny(p, "There's no impound lot (or police station) marked yet, so there's nowhere to take wrecks.");
                end(p, s, false);
                return;
            }
            guide(p, s);
            plugin.tell(p, "Tow job: a wrecked " + s.wreck.lay(plugin.catalog).name.toLowerCase() + " at " + s.from.address() + " (" + far(p, s.from)
                    + " m). Stop right behind it to hook it on.");
            return;
        } else if (s.kind == Kind.DELIVERY) {
            s.from = pick(w, p.getX(), p.getZ(), 30, 300, BUSINESSES);
            s.to = s.from == null ? null : pick(w, s.from.x(), s.from.z(), 120, 500, DOORSTEPS);
        } else if (s.kind == Kind.COURIER) {
            s.from = pick(w, p.getX(), p.getZ(), 15, 120, BUSINESSES);
            s.to = s.from == null ? null : pick(w, s.from.x(), s.from.z(), 30, 150, DOORSTEPS);
        } else if (s.kind == Kind.PARAMEDIC) {
            s.from = pick(w, p.getX(), p.getZ(), 60, 350, null);
            s.to = hospitalStop(w);
            s.passengerName = NAMES[random.nextInt(NAMES.length)];
        } else if (s.kind == Kind.FIREFIGHTER) {
            s.from = s.to = pick(w, p.getX(), p.getZ(), 80, 400, null);
            if (s.from != null) {
                double a = Math.toRadians(s.from.facing()); // into the building, away from the street
                s.fx = s.from.x() + Math.sin(a) * 4;
                s.fz = s.from.z() - Math.cos(a) * 4;
                s.fy = s.from.y() + 2;
                s.fire = 100;
                plugin.getLogger().info("Fire call for " + p.getName() + " at " + (int) s.fx + " " + (int) s.fy + " " + (int) s.fz + " (" + s.from.address() + ")");
            }
        } else {
            s.from = pick(w, p.getX(), p.getZ(), 40, 220, null);
            s.to = s.from == null ? null : pick(w, s.from.x(), s.from.z(), 150, 600, null);
            s.passengerName = NAMES[random.nextInt(NAMES.length)];
        }
        if (s.from == null || s.to == null) {
            plugin.deny(p, "There are no addresses to work with yet.");
            end(p, s, true);
            return;
        }
        guide(p, s);
        if (s.car != null) s.car.siren = s.kind == Kind.PARAMEDIC || s.kind == Kind.FIREFIGHTER;
        if (s.kind == Kind.PARAMEDIC)
            plugin.tell(p, "Emergency call: " + s.passengerName + " has collapsed at " + s.from.address() + " (" + far(p, s.from) + " m). Siren on: follow the bar at the top.");
        else if (s.kind == Kind.FIREFIGHTER)
            plugin.tell(p, "Emergency call: fire at " + s.from.place() + ", " + s.from.address() + " (" + far(p, s.from) + " m). Siren on: follow the bar at the top.");
        else if (s.parcels())
            plugin.tell(p, "New pick-up: " + s.from.place() + ", " + s.from.address() + " (" + far(p, s.from) + " m). Follow the bar at the top.");
        else plugin.tell(p, "New fare: " + s.passengerName + " is waiting at " + s.from.address() + " (" + far(p, s.from) + " m). Follow the bar at the top.");
    }

    private long far(Player p, Stop t) {
        return Math.round(Math.hypot(t.x() - p.getX(), t.z() - p.getZ()));
    }

    static final String WORK_CAR = "Walk to your work car";

    private void guide(Player p, Shift s) {
        if (s.car != null && !s.ownCar && s.stage == 0 && riding(p) != s.car && Math.hypot(s.car.x - p.getX(), s.car.z - p.getZ()) > 6) {
            plugin.city.gps.put(p.getUniqueId(), new CityPlan.Target(WORK_CAR, s.car.x, s.car.y, s.car.z));
            return;
        }
        String label;
        Stop t = s.stage == 0 ? s.from : s.to;
        if (s.kind == Kind.PARAMEDIC) label = s.stage == 0 ? "Patient: " + s.passengerName + ", " + s.from.address() : "Hospital: " + s.to.place();
        else if (s.kind == Kind.FIREFIGHTER) label = (s.stage == 0 ? "Fire: " : "Put out the fire: ") + s.from.address() + (s.stage == 1 ? " · " + s.fire + "%" : "");
        else if (s.parcels()) label = s.stage == 0 ? "Pick up: " + s.from.place() : "Deliver: " + s.to.address();
        else if (s.kind == Kind.BUS) label = "Bus stop: " + s.from.place() + " (" + s.from.address() + ")";
        else if (s.kind == Kind.TOW) label = s.stage == 0 ? "Wreck to tow: " + s.from.address() : "Impound lot";
        else label = s.stage == 0 ? "Fare: " + s.passengerName + ", " + s.from.address() : "Drop " + s.passengerName + ": " + s.to.address();
        plugin.city.gps.put(p.getUniqueId(), new CityPlan.Target(label, t.x(), t.y(), t.z()));
    }

    /** Every 10 ticks. */
    void tick() {
        int now = plugin.ticks();
        World city = plugin.city.world();
        for (Shift s : new ArrayList<>(shifts.values())) {
            Player p = plugin.getServer().getPlayer(s.player);
            if (p == null) {
                end(null, s, true);
                continue;
            }
            if (p.getWorld() != city) {
                end(p, s, false);
                continue;
            }
            if (s.car != null && !plugin.cars.cars.containsKey(s.car.id)) s.car = null; // removed by an admin
            CityPlan.Target gt = plugin.city.gps.get(p.getUniqueId());
            if (gt != null && WORK_CAR.equals(gt.label()) && (s.car == null || riding(p) == s.car || s.stage != 0)) guide(p, s); // got to the car
            if (s.car != null && !s.car.spawned() && Math.hypot(s.car.x - p.getX(), s.car.z - p.getZ()) < 48
                    && p.getWorld().isChunkLoaded((int) Math.floor(s.car.x) >> 4, (int) Math.floor(s.car.z) >> 4)) s.car.spawn(plugin);
            if (s.nextAt > 0) {
                if (now >= s.nextAt) {
                    s.nextAt = 0;
                    next(p, s);
                }
                continue;
            }
            if (s.kind == Kind.POLICE) {
                plugin.police.duty(p, s, now);
                continue;
            }
            if (s.from == null) continue;
            if (s.kind == Kind.BUS) busStop(p, s, now);
            else if (s.kind == Kind.TOW) towing(p, s, now);
            else if (s.parcels()) delivery(p, s, now);
            else if (s.kind == Kind.FIREFIGHTER) fire(p, s, now);
            else taxi(p, s, now);
        }
    }

    private void delivery(Player p, Shift s, int now) {
        Stop t = s.stage == 0 ? s.from : s.to;
        Car c = riding(p);
        double x = c != null ? c.x : p.getX(), z = c != null ? c.z : p.getZ();
        if (Math.hypot(t.x() - x, t.z() - z) > 7) return;
        if (c != null && Math.abs(c.speed) > 0.12) {
            slowDown(p, s, now);
            return;
        }
        if (s.stage == 0) {
            s.stage = 1;
            s.stageStart = now;
            p.playSound(p, Sound.ENTITY_ITEM_PICKUP, SoundCategory.PLAYERS, 0.9f, 0.8f);
            plugin.tell(p, "Picked up a parcel from " + s.from.place() + ". Deliver it to " + s.to.address() + " ("
                    + Math.round(Math.hypot(s.to.x() - x, s.to.z() - z)) + " m).");
            guide(p, s);
            return;
        }
        double dist = Math.hypot(s.to.x() - s.from.x(), s.to.z() - s.from.z());
        boolean foot = s.kind == Kind.COURIER;
        long pay = foot ? Math.round(pay("courier.base", 10) + dist * payD("courier.per-block", 0.1))
                : Math.round(pay("delivery.base", 25) + dist * payD("delivery.per-block", 0.12));
        double secs = (now - s.stageStart) / 20.0, target = foot ? 15 + dist / 4 : 20 + dist / 6;
        long bonus = secs <= target ? (foot ? pay("courier.fast-bonus", 6) : pay("delivery.fast-bonus", 15)) : 0;
        paid(p, s, pay + bonus, "Parcel delivered to " + s.to.address() + ".", bonus > 0 ? "fast delivery +" + Money.fmt(bonus) : null);
    }

    private void taxi(Player p, Shift s, int now) {
        if (s.patient != null) {
            realPatient(p, s, now);
            return;
        }
        Car c = driving(p);
        if (s.stage == 0) {
            if (s.passenger == null || !s.passenger.isValid()) {
                s.passenger = null;
                if (Math.hypot(s.from.x() - p.getX(), s.from.z() - p.getZ()) < 80
                        && p.getWorld().isChunkLoaded((int) Math.floor(s.from.x()) >> 4, (int) Math.floor(s.from.z()) >> 4))
                    s.passenger = spawnPassenger(p.getWorld(), s);
            } else if ((now / 10) % 4 == 0) s.passenger.swingMainHand(); // waving
            if (now - s.stageStart > 20 * 60 * pay("taxi.wait-minutes", 5)) {
                plugin.tell(p, s.kind == Kind.PARAMEDIC ? "Another ambulance got to " + s.passengerName + " first."
                        : s.passengerName + " got tired of waiting and walked off.");
                s.nextAt = now + 40;
                removePassenger(s, true);
                return;
            }
            if (c == null || s.passenger == null) return;
            if (Math.hypot(s.passenger.getX() - c.x, s.passenger.getZ() - c.z) > 7) return;
            if (Math.abs(c.speed) > 0.05) {
                slowDown(p, s, now);
                return;
            }
            int seat = -1;
            for (int i : new int[]{2, 3, 1}) if (i < c.seats.length && c.rider(i) == null) { seat = i; break; }
            if (seat < 0) {
                if (now - s.warnedAt > 100) plugin.deny(p, "Your car is full: " + s.passengerName + " can't get in.");
                s.warnedAt = now;
                return;
            }
            board(c, seat, s.passenger);
            s.stage = 1;
            s.stageStart = now;
            s.bumps = 0;
            if (s.kind == Kind.PARAMEDIC)
                plugin.tell(p, "You help " + s.passengerName + " into the back: \"" + PATIENTS[random.nextInt(PATIENTS.length)] + "\" Take them to "
                        + s.to.place() + " (" + Math.round(Math.hypot(s.to.x() - c.x, s.to.z() - c.z)) + " m), quickly and smoothly.");
            else plugin.tell(p, s.passengerName + " gets in: \"" + GREETINGS[random.nextInt(GREETINGS.length)] + "\" Take them to "
                    + s.to.address() + " (" + Math.round(Math.hypot(s.to.x() - c.x, s.to.z() - c.z)) + " m).");
            guide(p, s);
            return;
        }
        // on the way: the passenger is in a car (normally the one the player drives)
        Mannequin m = s.passenger;
        Car rc = m == null || !m.isValid() || m.getVehicle() == null ? null : plugin.cars.carOf(m.getVehicle());
        if (rc == null) {
            plugin.tell(p, s.passengerName + " got out. Off to the next fare.");
            removePassenger(s, true);
            plugin.city.gps.remove(p.getUniqueId());
            s.nextAt = now + 60;
            return;
        }
        if (rc.crashCooldown > 0 && now - s.warnedAt > 30) {
            s.bumps++;
            s.warnedAt = now;
            p.sendMessage(Component.text(s.passengerName + ": ", NamedTextColor.YELLOW).append(Component.text(
                    s.bumps == 1 ? "Whoa, careful!" : s.bumps == 2 ? "Are you even looking at the road?" : "No tip for you.", NamedTextColor.WHITE)));
        }
        if (Math.hypot(s.to.x() - rc.x, s.to.z() - rc.z) > 8) return;
        if (Math.abs(rc.speed) > 0.05) {
            slowDown(p, s, now);
            return;
        }
        m.leaveVehicle(); // Cars puts them on the pavement beside their door
        m.setDescription(null);
        Mannequin leaving = m;
        s.passenger = null;
        plugin.getServer().getScheduler().runTaskLater(plugin, () -> vanish(leaving), 50);
        double dist = Math.hypot(s.to.x() - s.from.x(), s.to.z() - s.from.z());
        long fare = Math.round(pay("taxi.base", 20) + dist * payD("taxi.per-block", 0.15));
        double secs = (now - s.stageStart) / 20.0, target = 20 + dist / 6;
        int max = pay("taxi.max-tip", 20);
        long tip = s.bumps >= 3 ? 0 : secs <= target ? max : secs <= target * 1.5 ? max / 2 : 0;
        tip = Math.max(0, tip - s.bumps * (max / 4L));
        if (s.kind == Kind.PARAMEDIC) {
            long base = Math.round(pay("paramedic.base", 40) + dist * payD("paramedic.per-block", 0.15));
            long bonus = s.bumps >= 3 ? 0 : secs <= target ? pay("paramedic.fast-bonus", 20) : 0;
            paid(p, s, base + bonus, s.passengerName + " is in good hands at " + s.to.place() + ".", bonus > 0 ? "quick and smooth +" + Money.fmt(bonus) : null);
            return;
        }
        if (s.kind == Kind.RIDE) { // your own car: a little more a block, less the app's share
            long gross = Math.round(pay("ride.base", 22) + dist * payD("ride.per-block", 0.17));
            long keep = Math.round(gross * (1 - payD("ride.app-fee", 0.25)));
            paid(p, s, keep + tip, s.passengerName + " paid " + Money.fmt(gross) + " in the app at " + s.to.address() + " (you keep "
                    + Money.fmt(keep) + ").", tip > 0 ? "tip +" + Money.fmt(tip) : null);
            return;
        }
        paid(p, s, fare + tip, s.passengerName + " paid the fare at " + s.to.address() + ".", tip > 0 ? "tip +" + Money.fmt(tip) : null);
    }

    // ---------------------------------------------------------------------------------------------- bus driver

    private void busStop(Player p, Shift s, int now) {
        Car c = driving(p);
        if (c == null || c != s.car) return;
        if (s.stage == 0) {
            if (Math.hypot(s.from.x() - c.x, s.from.z() - c.z) > 7) return;
            if (Math.abs(c.speed) > 0.05) {
                slowDown(p, s, now);
                return;
            }
            s.stage = 1;
            s.stageStart = now;
            c.swing(plugin, 1, true);
            if (c.doorCloseAt != null && c.doorCloseAt.length > 1) c.doorCloseAt[1] = 0;
            c.sound(plugin, "bus.door_open", 1f, 1f);
            p.sendActionBar(Component.text(s.from.place() + ": doors open. Wait a moment...", NamedTextColor.YELLOW));
            return;
        }
        if (Math.abs(c.speed) > 0.08) { // drove off with the doors open: back to stage 0 for this stop
            s.stage = 0;
            c.swing(plugin, 1, false);
            plugin.deny(p, "Wait at the stop with the doors open until the passengers are on.");
            return;
        }
        if (now - s.stageStart < 20 * pay("bus.dwell-seconds", 5)) return;
        c.swing(plugin, 1, false);
        c.sound(plugin, "bus.door_close", 1f, 1f);
        int size = plugin.buses.routeSize(s.busRoute);
        Buses.Stop prev = plugin.buses.stopOf(s.busRoute, s.busNext);
        s.busNext = size == 0 ? 0 : (s.busNext + 1) % size;
        Buses.Stop nxt = plugin.buses.stopOf(s.busRoute, s.busNext);
        double dist = prev == null || nxt == null ? 0 : Math.hypot(nxt.x - prev.x, nxt.z - prev.z);
        int riders = 1 + random.nextInt(5);
        long amount = Math.round(pay("bus.per-stop", 30) + riders * pay("bus.per-passenger", 4) + dist * payD("bus.per-block", 0.05));
        paid(p, s, amount, riders + (riders == 1 ? " passenger" : " passengers") + " at " + s.from.place() + ".", null);
        s.nextAt = now + 10;
    }

    // ---------------------------------------------------------------------------------------------- tow truck driver

    private static final String[] WRECK_MODELS = {"hatch", "estate", "old", "pickup", "van", "sports"};

    /** A wreck for the job: someone's wrecked car waiting for a tow if there is one within reach, else a breakdown made at
     *  a kerb 80 to 350 blocks away. */
    private boolean findWreck(Player p, Shift s) {
        World w = p.getWorld();
        Car best = null;
        for (Car c : plugin.cars.cars.values()) {
            if (!c.wrecked() || c.npc || c.work && c.owner == null || c.occupied() || !c.world.equals(w.getName()) || plugin.wrecks.busy(c)) continue;
            double d = Math.hypot(c.x - p.getX(), c.z - p.getZ());
            if (d < 500 && (best == null || d < Math.hypot(best.x - p.getX(), best.z - p.getZ()))) best = c;
        }
        s.madeWreck = false;
        if (best == null) {
            Stop near = pick(w, p.getX(), p.getZ(), 80, 350, null);
            if (near == null) return false;
            Location at = kerbNear(new Location(w, near.x(), near.y(), near.z()));
            List<String> models = new ArrayList<>();
            for (String m : WRECK_MODELS) if (plugin.catalog.vehicles.containsKey(m)) models.add(m);
            String model = models.isEmpty() ? null : models.get(random.nextInt(models.size()));
            Catalog.Layout l = plugin.catalog.layout(model);
            best = plugin.cars.add(null, model, l.colours.get(random.nextInt(l.colours.size())), at, false);
            best.work = true; // not saved over a restart
            best.health = 0;
            best.wreckedAt = plugin.ticks();
            plugin.cars.moveTo(best, at);
            s.madeWreck = true;
        }
        s.wreck = best;
        plugin.wrecks.claim(best, true);
        CityPlan.Street st = plugin.city.streetAt(best.x, best.z);
        s.from = new Stop("Wreck", st != null ? st.name : "the road at " + (int) best.x + " " + (int) best.z, best.x, best.y, best.z, best.yaw);
        return true;
    }

    private Stop impoundStop(World w) {
        Location lot = plugin.services.get("impound");
        if (lot == null) lot = plugin.services.get("police");
        if (lot == null || lot.getWorld() != w) return null;
        Location k = kerbNear(lot);
        return new Stop("Impound lot", "Impound lot", k.getX(), k.getY(), k.getZ(), k.getYaw());
    }

    private void towing(Player p, Shift s, int now) {
        Car c = driving(p);
        Car wr = s.wreck;
        if (wr == null || !plugin.cars.cars.containsKey(wr.id) || !wr.wrecked()) { // fixed, towed or taken by its owner meanwhile
            dropWreck(s, false);
            plugin.tell(p, "That wreck has gone. Next job in a moment...");
            s.from = s.to = null;
            s.nextAt = now + 60;
            return;
        }
        if (plugin.getConfig().getBoolean("jobs.tow.debug", false) && plugin.ticks() % 40 == 0)
            plugin.getLogger().info("tow: driving " + (c == null ? "-" : c.id) + ", truck " + (s.car == null ? "-" : s.car.id) + ", stage " + s.stage);
        if (c == null || c != s.car) return;
        if (s.stage == 0) {
            s.from = new Stop(s.from.place(), s.from.address(), wr.x, wr.y, wr.z, wr.yaw);
            double[] f = c.forward();
            double behind = (wr.x - c.x) * -f[0] + (wr.z - c.z) * -f[1]; // the wreck behind the truck (the hook is at the back)
            double gap = Math.hypot(wr.x - c.x, wr.z - c.z);
            if (plugin.getConfig().getBoolean("jobs.tow.debug", false) && now % 40 == 0)
                plugin.getLogger().info(String.format("tow: wreck %s gap %.1f behind %.1f speed %.2f", wr.id, gap, behind, c.speed));
            if (gap > 12) return;
            if (Math.abs(c.speed) > 0.05) {
                slowDown(p, s, now);
                return;
            }
            if (behind < 1 && gap > 4) {
                if (now - s.warnedAt > 60) {
                    s.warnedAt = now;
                    p.sendActionBar(Component.text("Back up to it: the hook is on the back of the truck", NamedTextColor.GOLD));
                }
                return;
            }
            if (wr.occupied()) {
                p.sendActionBar(Component.text("Someone is sitting in the wreck", NamedTextColor.RED));
                return;
            }
            c.hitched = wr;
            wr.hitched = c;
            hitch(c);
            s.stage = 1;
            s.stageStart = now;
            c.bukkitWorld(plugin).playSound(c.body.getLocation(), org.bukkit.Sound.BLOCK_CHAIN_PLACE, org.bukkit.SoundCategory.NEUTRAL, 1f, 0.7f);
            plugin.tell(p, "Hooked on. Take it to the impound lot (" + far(p, s.to) + " m).");
            guide(p, s);
            return;
        }
        if (Math.hypot(s.to.x() - c.x, s.to.z() - c.z) > 12) return;
        if (Math.abs(c.speed) > 0.05) {
            slowDown(p, s, now);
            return;
        }
        double dist = Math.hypot(s.to.x() - s.from.x(), s.to.z() - s.from.z());
        Car towed = s.wreck;
        boolean someone = !s.madeWreck && towed.owner != null;
        dropWreck(s, true);
        if (someone) plugin.wrecks.impounded(towed, p);
        long amount = Math.round(pay("tow.base", 80) + dist * payD("tow.per-block", 0.12));
        paid(p, s, amount, "Wreck delivered to the impound lot.", someone ? "a player's car" : null);
    }

    /** Every tick: a hooked-on wreck follows on behind its truck. */
    void towTick() {
        for (Shift s : shifts.values()) if (s.kind == Kind.TOW && s.car != null && s.car.hitched != null) hitch(s.car);
    }

    private void hitch(Car truck) {
        Car wr = truck.hitched;
        if (wr == null || !truck.spawned()) return;
        double[] f = truck.forward();
        double back = truck.halfLength(plugin.catalog) + wr.halfLength(plugin.catalog) + 0.2;
        World w = truck.bukkitWorld(plugin);
        wr.world = truck.world;
        wr.x = truck.x - f[0] * back;
        wr.z = truck.z - f[1] * back;
        wr.yaw = truck.yaw;
        wr.y = Car.groundAt(w, wr.x, wr.z, truck.y + 1);
        wr.speed = 0;
        if (!wr.spawned() && w.isChunkLoaded((int) Math.floor(wr.x) >> 4, (int) Math.floor(wr.z) >> 4)) wr.spawn(plugin);
        if (wr.spawned()) wr.place(plugin);
    }

    /** Off the hook; a breakdown made for the job goes (at the lot, or at the end of the shift). */
    private void dropWreck(Shift s, boolean remove) {
        Car wr = s.wreck;
        if (s.car != null) s.car.hitched = null;
        s.wreck = null;
        if (wr == null) return;
        wr.hitched = null;
        plugin.wrecks.claim(wr, false);
        if (s.madeWreck && remove && plugin.cars.cars.containsKey(wr.id)) plugin.cars.remove(wr);
        plugin.cars.markDirty();
    }

    // ---------------------------------------------------------------------------------------------- uniforms

    private static final String UNIFORM = "uniform";

    /** The job's cap or vest, worn (only into an empty slot: nobody loses their own gear). */
    private void uniform(Player p, String model, org.bukkit.inventory.EquipmentSlot slot, String name) {
        if (p.getInventory().getItem(slot) != null && !p.getInventory().getItem(slot).getType().isAir()) return;
        org.bukkit.inventory.ItemStack it = new org.bukkit.inventory.ItemStack(slot == org.bukkit.inventory.EquipmentSlot.HEAD ? org.bukkit.Material.LEATHER_HELMET : org.bukkit.Material.LEATHER_CHESTPLATE);
        it.editMeta(m -> {
            org.bukkit.NamespacedKey key = new org.bukkit.NamespacedKey("realmcity", model);
            m.setItemModel(key);
            var eq = m.getEquippable();
            eq.setSlot(slot);
            eq.setModel(key);
            m.setEquippable(eq);
            m.itemName(Component.text(name, NamedTextColor.GOLD));
            m.getPersistentDataContainer().set(plugin.kKind, PersistentDataType.STRING, UNIFORM);
        });
        p.getInventory().setItem(slot, it);
    }

    private void takeUniform(Player p) {
        for (var slot : new org.bukkit.inventory.EquipmentSlot[]{org.bukkit.inventory.EquipmentSlot.HEAD, org.bukkit.inventory.EquipmentSlot.CHEST}) {
            org.bukkit.inventory.ItemStack it = p.getInventory().getItem(slot);
            if (it != null && it.hasItemMeta() && UNIFORM.equals(it.getItemMeta().getPersistentDataContainer().get(plugin.kKind, PersistentDataType.STRING)))
                p.getInventory().setItem(slot, null);
        }
        for (org.bukkit.inventory.ItemStack it : p.getInventory().getContents())
            if (it != null && it.hasItemMeta() && UNIFORM.equals(it.getItemMeta().getPersistentDataContainer().get(plugin.kKind, PersistentDataType.STRING)))
                p.getInventory().remove(it);
    }

    private void slowDown(Player p, Shift s, int now) {
        if (now - s.warnedAt < 60) return;
        s.warnedAt = now;
        p.showTitle(Title.title(Component.empty(), Component.text("Stop here", NamedTextColor.GOLD),
                Title.Times.times(Duration.ofMillis(100), Duration.ofMillis(1200), Duration.ofMillis(300))));
    }

    void paid(Player p, Shift s, long amount, String what, String extra) {
        if (s.car != null) s.car.siren = false;
        plugin.money.earn(p, amount);
        s.done++;
        s.earned += amount;
        s.from = s.to = null;
        s.nextAt = plugin.ticks() + 60;
        plugin.city.gps.remove(p.getUniqueId());
        p.playSound(p, Sound.ENTITY_EXPERIENCE_ORB_PICKUP, SoundCategory.PLAYERS, 0.8f, 1.2f);
        p.playSound(p, Sound.BLOCK_NOTE_BLOCK_BELL, SoundCategory.PLAYERS, 0.6f, 1.6f);
        Component msg = Component.text("[City] ", NamedTextColor.GOLD).append(Component.text(what + " ", NamedTextColor.YELLOW))
                .append(Component.text("+" + Money.fmt(amount), NamedTextColor.GREEN));
        if (extra != null) msg = msg.append(Component.text(" (" + extra + ")", NamedTextColor.GRAY));
        msg = msg.append(Component.text("  You have " + Money.fmt(plugin.money.cash(p)) + ". Next job in a moment...", NamedTextColor.YELLOW));
        p.sendMessage(msg);
        p.showTitle(Title.title(Component.empty(), Component.text("+" + Money.fmt(amount), NamedTextColor.GREEN),
                Title.Times.times(Duration.ofMillis(150), Duration.ofMillis(1500), Duration.ofMillis(400))));
    }

    // ---------------------------------------------------------------------------------------------- emergencies

    private boolean availableMedic(Player p) {
        return p != null && !p.isDead() && !plugin.medical.isDowned(p) && !plugin.police.isHeld(p)
                && p.getGameMode() != org.bukkit.GameMode.SPECTATOR;
    }

    /** (1.21) A downed player called an ambulance: the nearest paramedic on shift who isn't taking someone to the
     *  hospital (or already going to a real patient) drops their NPC call and takes this one. Null if none. */
    Player takeCall(Player patient) {
        Shift best = null;
        Player medic = null;
        double range = plugin.getConfig().getDouble("medical.ambulance.medic-range", 600), bestD = range;
        for (Shift s : shifts.values()) {
            if (s.kind != Kind.PARAMEDIC || s.patient != null || s.stage != 0 && s.nextAt == 0) continue;
            Player p = plugin.getServer().getPlayer(s.player);
            if (!availableMedic(p) || p == patient || p.getWorld() != patient.getWorld()) continue;
            double d = p.getLocation().distance(patient.getLocation());
            if (d < bestD) {
                bestD = d;
                best = s;
                medic = p;
            }
        }
        if (best == null) return null;
        removePassenger(best, true);
        best.nextAt = 0;
        best.stage = 0;
        best.stageStart = plugin.ticks();
        best.patient = patient.getUniqueId();
        best.passengerName = patient.getName();
        best.from = patientStop(patient);
        best.to = hospitalStop(patient.getWorld());
        if (best.car != null) best.car.siren = true;
        guide(medic, best);
        plugin.tell(medic, "Emergency call: " + patient.getName() + " is down at " + best.from.address() + " (" + Math.round(bestD)
                + " m). Get there fast, step out and walk up to them to treat them.");
        return medic;
    }

    /** True while this paramedic is still on their way to this patient. */
    boolean answering(UUID medic, UUID patient) {
        Shift s = shifts.get(medic);
        return s != null && patient.equals(s.patient) && availableMedic(plugin.getServer().getPlayer(medic));
    }

    private Stop patientStop(Player v) {
        Location l = v.getLocation();
        return new Stop(v.getName(), plugin.city.where(l).split(" \\| ")[0], l.getX(), l.getY(), l.getZ(), l.getYaw());
    }

    /** A paramedic on their way to a real downed player: on foot within reach, they treat them on the spot. */
    private void realPatient(Player p, Shift s, int now) {
        Player v = plugin.getServer().getPlayer(s.patient);
        if (v == null || v.getWorld() != p.getWorld() || !availableMedic(p) || !plugin.ambulance.assigned(v, p)) {
            plugin.tell(p, "The call for " + s.passengerName + " has ended. Off to the next call.");
            s.patient = null;
            s.from = s.to = null;
            if (s.car != null) s.car.siren = false;
            plugin.city.gps.remove(p.getUniqueId());
            s.nextAt = now + 40;
            return;
        }
        if (Math.hypot(v.getX() - s.from.x(), v.getZ() - s.from.z()) > 3) { // moved (carried, fell): the bar follows them
            s.from = patientStop(v);
            guide(p, s);
        }
        double d = p.getLocation().distance(v.getLocation());
        if (p.isInsideVehicle() || d > plugin.getConfig().getDouble("medical.treatment-reach", 3) + 0.5) {
            if (p.isInsideVehicle() && d < 12 && now - s.warnedAt > 100) {
                s.warnedAt = now;
                plugin.tell(p, "You're there: step out and walk up to " + s.passengerName + " to treat them.");
            }
            return;
        }
        plugin.medical.revive(v, p, true);
        long bill = Math.min(plugin.getConfig().getLong("hospital.bill", 50), plugin.money.cash(v));
        if (bill > 0 && !plugin.money.take(v, bill)) bill = 0;
        plugin.tell(v, p.getName() + " (paramedic) treated you on the spot" + (bill > 0 ? ": the bill was " + Money.fmt(bill) + "." : ", free of charge."));
        double secs = (now - s.stageStart) / 20.0;
        long base = pay("paramedic.base", 40) + pay("paramedic.player-bonus", 30);
        long bonus = secs <= plugin.getConfig().getInt("medical.ambulance.fast-seconds", 40) ? pay("paramedic.fast-bonus", 20) : 0;
        s.patient = null;
        // Repeated collapses next to a medic must not mint money, even after a shift change or reconnect.
        var lastRescue = new org.bukkit.NamespacedKey(plugin, "paid_rescue");
        var data = v.getPersistentDataContainer();
        long time = System.currentTimeMillis();
        long cooldown = 1000L * pay("paramedic.repeat-seconds", 120);
        boolean repeat = time - data.getOrDefault(lastRescue, PersistentDataType.LONG, 0L) < cooldown;
        if (!repeat) data.set(lastRescue, PersistentDataType.LONG, time);
        long reward = repeat ? Math.min(base + bonus, Math.max(0, bill)) : base + bonus;
        String extra = repeat ? "repeat call, up to the bill" : bonus > 0 ? "fast +" + Money.fmt(bonus) : null;
        paid(p, s, reward, "You saved " + v.getName() + ".", extra);
    }

    /** The kerb in front of the hospital (or the plaza first-aid post). */
    private Stop hospitalStop(World w) {
        Location h = plugin.services.hospital();
        if (h == null || h.getWorld() != w) return null;
        Location k = kerbNear(h);
        return new Stop(plugin.services.hospitalName(), plugin.services.hospitalName(), k.getX(), k.getY(), k.getZ(), k.getYaw());
    }

    /** Flames and smoke at the building until the firefighter has sprayed it out. */
    private void fire(Player p, Shift s, int now) {
        World w = p.getWorld();
        if (s.fire > 0 && w.isChunkLoaded((int) Math.floor(s.fx) >> 4, (int) Math.floor(s.fz) >> 4)) {
            double size = 0.6 + s.fire / 100.0 * 1.4;
            w.spawnParticle(Particle.FLAME, s.fx, s.fy, s.fz, (int) (6 + s.fire / 8), size, size * 0.8, size, 0.02);
            w.spawnParticle(Particle.LARGE_SMOKE, s.fx, s.fy + 1.5, s.fz, 4, size * 0.6, 0.6, size * 0.6, 0.02);
            w.spawnParticle(Particle.CAMPFIRE_COSY_SMOKE, s.fx, s.fy + 2, s.fz, 2, size * 0.5, 0.3, size * 0.5, 0.01);
            if (now % 40 < 10) w.playSound(new Location(w, s.fx, s.fy, s.fz), Sound.BLOCK_FIRE_AMBIENT, SoundCategory.BLOCKS, 1.5f, 1f);
        }
        if (now - s.stageStart > 20 * 60 * pay("firefighter.burn-minutes", 4)) {
            plugin.tell(p, "The fire at " + s.from.address() + " burnt itself out before you got it. On to the next call...");
            s.fire = 0;
            s.from = s.to = null;
            if (s.car != null) s.car.siren = false;
            plugin.city.gps.remove(p.getUniqueId());
            s.nextAt = now + 60;
            return;
        }
        double d = Math.hypot(s.fx - p.getX(), s.fz - p.getZ());
        if (s.stage == 0 && d < 16) {
            s.stage = 1;
            if (s.car != null) s.car.siren = false;
            guide(p, s);
            p.showTitle(Title.title(Component.empty(), Component.text("Hold right-click with the hose at the flames", NamedTextColor.GOLD),
                    Title.Times.times(Duration.ofMillis(150), Duration.ofMillis(2500), Duration.ofMillis(400))));
        }
        if (s.fire <= 0 && s.stage == 1) {
            long payOut = pay("firefighter.base", 60);
            double secs = (now - s.stageStart) / 20.0, dist = Math.hypot(s.fx - p.getX(), s.fz - p.getZ());
            long bonus = secs <= 60 + dist / 6 ? pay("firefighter.fast-bonus", 20) : 0;
            w.spawnParticle(Particle.CLOUD, s.fx, s.fy + 1, s.fz, 20, 1, 1, 1, 0.02);
            paid(p, s, payOut + bonus, "The fire at " + s.from.address() + " is out.", bonus > 0 ? "quick work +" + Money.fmt(bonus) : null);
        }
    }

    private static final String HOSE = "hose";

    private org.bukkit.inventory.ItemStack hose() {
        org.bukkit.inventory.ItemStack it = new org.bukkit.inventory.ItemStack(org.bukkit.Material.BREEZE_ROD);
        it.editMeta(m -> {
            m.itemName(Component.text("Fire hose", NamedTextColor.RED));
            m.lore(List.of(Component.text("Hold right-click at the flames", NamedTextColor.GRAY)));
            m.getPersistentDataContainer().set(plugin.kTool, PersistentDataType.STRING, HOSE);
        });
        return it;
    }

    private boolean isHose(org.bukkit.inventory.ItemStack it) {
        return it != null && it.hasItemMeta() && HOSE.equals(it.getItemMeta().getPersistentDataContainer().get(plugin.kTool, PersistentDataType.STRING));
    }

    private void giveHose(Player p) {
        for (org.bukkit.inventory.ItemStack it : p.getInventory().getContents()) if (isHose(it)) return;
        p.getInventory().addItem(hose());
    }

    private void takeHose(Player p) {
        org.bukkit.inventory.ItemStack[] c = p.getInventory().getContents();
        for (int i = 0; i < c.length; i++) if (isHose(c[i])) p.getInventory().setItem(i, null);
    }

    @EventHandler
    public void onHose(org.bukkit.event.player.PlayerInteractEvent e) {
        if (e.getHand() != org.bukkit.inventory.EquipmentSlot.HAND || !isHose(e.getItem())) return;
        if (e.getAction() != org.bukkit.event.block.Action.RIGHT_CLICK_AIR && e.getAction() != org.bukkit.event.block.Action.RIGHT_CLICK_BLOCK) return;
        e.setCancelled(true);
        Player p = e.getPlayer();
        if (plugin.medical.isDowned(p)) return;
        Shift s = of(p);
        Location eye = p.getEyeLocation();
        org.bukkit.util.Vector v = eye.getDirection();
        for (int i = 1; i <= 8; i++)
            p.getWorld().spawnParticle(Particle.SPLASH, eye.getX() + v.getX() * i, eye.getY() + v.getY() * i - 0.2, eye.getZ() + v.getZ() * i, 6, 0.15, 0.15, 0.15, 0.05);
        if (s == null || s.kind != Kind.FIREFIGHTER || s.fire <= 0 || s.stage != 1 || p.isInsideVehicle()) return;
        double dx = s.fx - eye.getX(), dy = s.fy + 0.5 - eye.getY(), dz = s.fz - eye.getZ(), d = Math.sqrt(dx * dx + dy * dy + dz * dz);
        if (d > 12) {
            p.sendActionBar(Component.text("Get closer to the fire", NamedTextColor.GOLD));
            return;
        }
        double aim = (dx * v.getX() + dy * v.getY() + dz * v.getZ()) / Math.max(0.1, d);
        if (aim < 0.85) {
            p.sendActionBar(Component.text("Aim at the flames", NamedTextColor.GOLD));
            return;
        }
        s.fire = Math.max(0, s.fire - 3);
        p.getWorld().spawnParticle(Particle.CLOUD, s.fx, s.fy + 0.5, s.fz, 3, 0.6, 0.4, 0.6, 0.01);
        if (s.fire % 15 == 1 || s.fire == 0) guide(p, s);
        p.sendActionBar(Component.text("Fire: " + s.fire + "% left", s.fire > 30 ? NamedTextColor.RED : NamedTextColor.YELLOW));
    }

    /** Admins, for testing: puts you (and the car you sit in, with everyone in it) at your job's next stop. */
    boolean skipTo(Player p) {
        Shift s = of(p);
        if (s != null && s.kind == Kind.POLICE) return plugin.police.skipTo(p);
        if (s == null || s.from == null) return false;
        Stop t = s.stage == 0 ? s.from : s.to;
        World w = p.getWorld();
        double fx = -Math.sin(Math.toRadians(t.facing())), fz = Math.cos(Math.toRadians(t.facing()));
        Car c = riding(p);
        if (c != null) {
            c.x = t.x() + fx * 3.5;
            c.z = t.z() + fz * 3.5;
            w.getChunkAt((int) Math.floor(c.x) >> 4, (int) Math.floor(c.z) >> 4);
            c.y = Car.groundAt(w, c.x, c.z, t.y() + 1);
            c.yaw = t.facing() + 90;
            c.speed = 0;
            c.place(plugin);
        } else p.teleport(new Location(w, t.x(), t.y(), t.z(), t.facing() + 180, 0));
        return true;
    }

    // ---------------------------------------------------------------------------------------------- taxi passengers

    private Mannequin spawnPassenger(World w, Shift s) {
        String skin = Traffic.SKINS[random.nextInt(Traffic.SKINS.length)];
        boolean slim = random.nextBoolean();
        Location at = new Location(w, s.from.x(), s.from.y(), s.from.z(), s.from.facing(), 0);
        return w.spawn(at, Mannequin.class, mm -> {
            mm.setProfile(ResolvableProfile.resolvableProfile().skinPatch(sp -> sp
                    .body(Key.key("minecraft", "entity/player/" + (slim ? "slim/" : "wide/") + skin))
                    .model(slim ? PlayerTextures.SkinModel.SLIM : PlayerTextures.SkinModel.CLASSIC)).build());
            mm.customName(Component.text(s.passengerName, NamedTextColor.YELLOW));
            mm.setCustomNameVisible(true);
            mm.setDescription(Component.text("Waiting for a taxi", NamedTextColor.GRAY));
            mm.setImmovable(true);
            mm.setInvulnerable(true);
            mm.setSilent(true);
            mm.setPersistent(false);
            mm.getPersistentDataContainer().set(plugin.kKind, PersistentDataType.STRING, "passenger");
            if (s.kind == Kind.PARAMEDIC) {
                mm.setDescription(Component.text("Needs an ambulance", NamedTextColor.RED));
                mm.setPose(org.bukkit.entity.Pose.SWIMMING, true); // lying on the pavement
            }
        });
    }

    private void board(Car c, int seat, Mannequin m) {
        int door = plugin.cars.doorOf(c, seat);
        c.swing(plugin, door, true);
        c.doorCloseAt[door] = plugin.ticks() + 16;
        m.setDescription(null);
        m.setPose(org.bukkit.entity.Pose.STANDING, false);
        plugin.getServer().getScheduler().runTaskLater(plugin, () -> {
            if (!m.isValid() || !c.spawned()) return;
            if (c.rider(seat) == null) c.seat(plugin, seat).addPassenger(m);
        }, 6);
    }

    private void removePassenger(Shift s, boolean puff) {
        if (s.passenger != null && s.passenger.isValid()) {
            if (puff) vanish(s.passenger);
            else s.passenger.remove();
        }
        s.passenger = null;
    }

    private void vanish(Mannequin m) {
        if (!m.isValid()) return;
        if (m.getVehicle() != null) m.leaveVehicle();
        m.getWorld().spawnParticle(Particle.POOF, m.getLocation().add(0, 1, 0), 8, 0.25, 0.5, 0.25, 0.01);
        m.remove();
    }
}
