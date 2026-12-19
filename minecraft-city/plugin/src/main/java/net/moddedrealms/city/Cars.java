package net.moddedrealms.city;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.reflect.TypeToken;
import io.papermc.paper.event.player.PrePlayerAttackEntityEvent;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Input;
import org.bukkit.Location;
import org.bukkit.Sound;
import org.bukkit.SoundCategory;
import org.bukkit.World;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Interaction;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDismountEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.persistence.PersistentDataType;

/**
 * Every car in the city: players' own cars (saved, parked where they were left) and NPC traffic (not saved).
 * Cars are drawn only while a player is near. Right-click a door to get in (it opens, you sit, it shuts), sneak
 * to get out; owners left-click a door to lock or unlock. Driving: W/S, A/D to steer, space for the handbrake,
 * sprint (Ctrl) for the horn.
 */
final class Cars implements Listener {

    static final double FADE = 0.06; // engine pieces overlap by this much (sounds.py)
    // each vehicle's top speed and pull next to the saloon's (config vehicles.<id>.speed / .pull overrides these)
    static final Map<String, Double> SPEED = Map.ofEntries(Map.entry("scooter", 0.36), Map.entry("bike", 1.1),
            Map.entry("police_bike", 1.15), Map.entry("bus", 0.7), Map.entry("tow", 0.85), Map.entry("van", 0.85),
            Map.entry("limo", 0.95), Map.entry("old", 0.85), Map.entry("pickup", 0.95), Map.entry("sports", 1.18),
            Map.entry("coupe", 1.08), Map.entry("hatch", 0.95), Map.entry("police_suv", 1.1), Map.entry("police_saloon", 1.1));
    static final Map<String, Double> PULL = Map.ofEntries(Map.entry("scooter", 0.55), Map.entry("bike", 1.45),
            Map.entry("police_bike", 1.5), Map.entry("bus", 0.55), Map.entry("tow", 0.75), Map.entry("van", 0.8),
            Map.entry("limo", 0.85), Map.entry("old", 0.8), Map.entry("electric", 1.3), Map.entry("sports", 1.2));

    private final CityPlugin plugin;
    private final File file;
    private final Gson gson = new GsonBuilder().setPrettyPrinting().create();
    final Map<String, Car> cars = new LinkedHashMap<>();
    private boolean dirty;

    Cars(CityPlugin plugin) {
        this.plugin = plugin;
        file = new File(plugin.getDataFolder(), "cars.json");
        if (file.exists()) try {
            List<Car> list = gson.fromJson(Files.readString(file.toPath()), new TypeToken<List<Car>>() {}.getType());
            for (Car c : list) if (!c.work) cars.put(c.id, c); // a shift's car left over from a restart
        } catch (Exception e) {
            plugin.getLogger().warning("Can't read cars.json: " + e.getMessage());
        }
    }

    void save() {
        if (!dirty) return;
        try {
            List<Car> list = new ArrayList<>();
            for (Car c : cars.values()) if (!c.npc) list.add(c);
            plugin.getDataFolder().mkdirs();
            Files.writeString(file.toPath(), gson.toJson(list), StandardCharsets.UTF_8);
            dirty = false;
        } catch (Exception e) {
            plugin.getLogger().warning("Can't save cars.json: " + e.getMessage());
        }
    }

    Car carOf(Entity e) {
        String id = e.getPersistentDataContainer().get(plugin.kCar, PersistentDataType.STRING);
        return id == null ? null : cars.get(id);
    }

    Car add(String owner, String colour, Location at, boolean npc) {
        return add(owner, null, colour, at, npc);
    }

    /** A new vehicle (model: a Catalog.vehicles id, or null for the saloon) in one of its colours. */
    Car add(String owner, String model, String colour, Location at, boolean npc) {
        Car c = new Car();
        c.id = Car.newId();
        c.owner = owner;
        Catalog.Layout l = plugin.catalog.layout(model);
        c.model = l == plugin.catalog.car ? null : l.id;
        c.colour = l.colours.contains(colour) ? colour : l.colours.getFirst();
        c.world = at.getWorld().getName();
        c.x = at.getX();
        c.y = at.getY();
        c.z = at.getZ();
        c.yaw = at.getYaw();
        c.npc = npc;
        c.locked = true;
        cars.put(c.id, c);
        if (!npc) dirty = true;
        return c;
    }

    void remove(Car c) {
        c.despawn();
        plugin.prints.clear(c);
        cars.remove(c.id);
        if (!c.npc) dirty = true;
    }

    List<Car> ownedBy(Player p) {
        List<Car> out = new ArrayList<>();
        String id = p.getUniqueId().toString();
        for (Car c : cars.values()) if (id.equals(c.owner)) out.add(c);
        return out;
    }

    Car nearest(Location l, double max) {
        Car best = null;
        double bd = max * max;
        for (Car c : cars.values()) {
            if (!c.world.equals(l.getWorld().getName())) continue;
            double d = (c.x - l.getX()) * (c.x - l.getX()) + (c.z - l.getZ()) * (c.z - l.getZ());
            if (d < bd) {
                bd = d;
                best = c;
            }
        }
        return best;
    }

    /** Another car in the way of this one moving to (nx, nz, yaw). */
    Car blocking(Car self, double nx, double nz, float yaw) {
        for (Car o : cars.values()) {
            if (o == self || !o.spawned() || !o.world.equals(self.world) || o == self.hitched || o.hitched == self) continue;
            if (Math.abs(o.x - nx) > 7 || Math.abs(o.z - nz) > 7 || Math.abs(o.y - self.y) > 2) continue;
            if (self.overlaps(plugin.catalog, nx, nz, yaw, o) && !self.overlaps(plugin.catalog, self.x, self.z, self.yaw, o)) return o;
        }
        return null;
    }

    /** Puts a car on the ground at a spot (snaps it to the ground there). */
    void moveTo(Car c, Location l) {
        boolean was = c.spawned();
        c.despawn();
        if (c.impoundFine != 0) plugin.prints.clear(c);
        c.world = l.getWorld().getName();
        c.x = l.getX();
        c.z = l.getZ();
        c.yaw = l.getYaw();
        c.y = Car.groundAt(l.getWorld(), c.x, c.z, l.getY() + 1);
        if (was) c.spawn(plugin);
        dirty = true;
    }

    // ---------------------------------------------------------------------------------------------- every tick

    void tick(int now) {
        if (now % 20 == 0) proximity();
        for (Car c : new ArrayList<>(cars.values())) {
            if (!c.spawned()) {
                if (c.body != null) c.despawn(); // its chunk unloaded
                continue;
            }
            Player driver = c.rider(0) instanceof Player p ? p : null;
            if (c.autopilot && driver != null && plugin.medical.isDowned(driver)) plugin.autopilot.stop(c, "Autopilot off.");
            if (c.autopilot && !(driver != null && plugin.autopilot.takeOver(c, driver))) plugin.traffic.drive(c, now);
            else if (driver != null) controls(c, driver);
            else if (c.npc) plugin.traffic.drive(c, now);
            // doors that should shut by now
            for (int i = 0; i < c.doorCloseAt.length; i++)
                if (c.doorCloseAt[i] > 0 && now >= c.doorCloseAt[i]) {
                    c.doorCloseAt[i] = 0;
                    c.swing(plugin, i, false);
                }
            boolean moved = c.tick(plugin, now);
            if (moved) {
                c.afterTick(plugin, now);
                if (!c.npc) dirty = true;
            }
                if (driver != null && now % 5 == 0 && !plugin.guns.holding(driver)) hud(c, driver);
        }
        if (now % 1200 == 0) save();
    }

    private void controls(Car c, Player p) {
        Input in = p.getCurrentInput();
        Car.Controls k = c.controls;
        k.clear();
        if (plugin.medical.isDowned(p)) { // (1.21) gone down at the wheel: the foot comes off and the car rolls to a stop
            k.brake = 1;
            return;
        }
        if (in.isForward()) {
            if (c.speed < -0.02) k.brake = 1;
            else k.throttle = 1;
        }
        if (in.isBackward()) {
            if (c.speed > 0.02) k.brake = 1;
            else {
                k.reverse = true;
                k.throttle = 1;
            }
        }
        if (in.isLeft()) k.steer -= 1;
        if (in.isRight()) k.steer += 1;
        k.handbrake = in.isJump();
        k.horn = in.isSprint();
        plugin.guard(p);
    }

    private void hud(Car c, Player p) {
        if (c.autopilot) {
            p.sendActionBar(plugin.autopilot.hud(c));
            return;
        }
        int kmh = (int) Math.round(Math.abs(c.speed) * 72);
        Catalog.Layout l = c.lay(plugin.catalog);
        String g = !c.engineOn ? (c.startTicks > 0 ? "starting" : "off") : c.gear == 0 ? "R" : String.valueOf(c.gear);
        Component bar = Component.text(kmh + " km/h", NamedTextColor.WHITE);
        if (l.electric()) bar = bar.append(Component.text("   electric", NamedTextColor.DARK_AQUA))
                .append(Component.text(c.engineOn ? (c.gear == 0 ? "   R" : "   D") : "   off", NamedTextColor.GRAY));
        else bar = bar.append(Component.text("   " + plugin.catalog.engine(c.engine).name, NamedTextColor.DARK_AQUA))
                .append(Component.text("   gear " + g + "   " + Math.round(c.rpm / 100) * 100 + " rpm", NamedTextColor.GRAY));
        if (c.usesFuel(plugin)) {
            int f = (int) Math.ceil(c.fuel);
            bar = bar.append(Component.text("   " + (l.electric() ? "battery " : "fuel ") + f + "%",
                    f <= 10 ? NamedTextColor.RED : f <= 25 ? NamedTextColor.GOLD : NamedTextColor.GREEN));
        }
        if (c.health < 100) bar = bar.append(Component.text("   damage " + Math.round(100 - c.health) + "%", c.health < 50 ? NamedTextColor.RED : NamedTextColor.GOLD));
        p.sendActionBar(bar.append(Component.text("   sneak to get out, Ctrl horn, space handbrake", NamedTextColor.DARK_GRAY)));
    }

    /** Draws cars near players and tidies away the rest. */
    private void proximity() {
        double near = plugin.getConfig().getDouble("cars.spawn-distance", 80), far = plugin.getConfig().getDouble("cars.despawn-distance", 112);
        for (Car c : new ArrayList<>(cars.values())) {
            World w = c.bukkitWorld(plugin);
            if (w == null) continue;
            double d = nearestPlayer(w, c.x, c.z);
            if (!c.spawned() && d < near && w.isChunkLoaded((int) Math.floor(c.x) >> 4, (int) Math.floor(c.z) >> 4)) {
                c.spawn(plugin);
                if (c.npc) plugin.traffic.reseat(c); // its driver went when it was put away
            }
            else if (c.spawned() && d > far && !c.occupied() && !c.autopilot) { // (a summoned car drives here from far off)
                if (c.npc) remove(c);
                else {
                    c.despawn();
                    c.flat = null; // shot-out tyres are fixed while nobody's looking
                }
            }
        }
    }

    double nearestPlayer(World w, double x, double z) {
        double best = Double.MAX_VALUE;
        for (Player p : w.getPlayers()) {
            double dx = p.getX() - x, dz = p.getZ() - z;
            best = Math.min(best, Math.sqrt(dx * dx + dz * dz));
        }
        return best;
    }

    void shutdown() {
        for (Car c : new ArrayList<>(cars.values())) {
            c.despawn();
            if (c.npc) cars.remove(c.id);
        }
        dirty = true;
        save();
    }

    // ---------------------------------------------------------------------------------------------- getting in and out

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onDoor(PlayerInteractEntityEvent e) {
        if (e.getHand() != EquipmentSlot.HAND || !(e.getRightClicked() instanceof Interaction box)) return;
        if (!"cardoor".equals(box.getPersistentDataContainer().get(plugin.kKind, PersistentDataType.STRING))) return;
        e.setCancelled(true);
        Car c = carOf(box);
        Integer door = box.getPersistentDataContainer().get(plugin.kDoor, PersistentDataType.INTEGER);
        if (c != null && door != null) enter(e.getPlayer(), c, door);
    }

    void enter(Player p, Car c, int door) {
        if (p.isInsideVehicle() || !c.spawned()) return;
        if (plugin.police.isHeld(p)) {
            plugin.deny(p, "You're under arrest.");
            return;
        }
        plugin.prints.car(p, c);
        // a police officer leading someone cuffed: the first click puts them in the back
        if (plugin.police.load(p, c, true)) return;
        boolean bus = c.npc && plugin.buses.isBus(c);
        if (bus) {
            String why = plugin.buses.cantBoard(p, c);
            if (why != null) {
                plugin.deny(p, why);
                return;
            }
        }
        boolean hired = c.npc && (bus || plugin.rides.hiredBy(p, c));
        if (c.npc && !hired) {
            plugin.deny(p, "That car belongs to an NPC");
            return;
        }
        boolean mine = p.getUniqueId().toString().equals(c.owner);
        if (c.impoundFine < 0) {
            plugin.deny(p, "This car was reported stolen: the police are still checking it over.");
            return;
        }
        if (c.impoundFine > 0) {
            plugin.deny(p, mine ? "Your car is impounded. Pay the " + Money.fmt(c.impoundFine) + " fine in your phone (My car) first." : "This car is impounded.");
            return;
        }
        if (c.locked && !mine && !hired) {
            if (plugin.theft.breakIn(p, c)) return;
            plugin.deny(p, "This car is locked");
            p.playSound(c.body.getLocation(), Sound.BLOCK_IRON_DOOR_CLOSE, SoundCategory.NEUTRAL, 0.5f, 1.6f);
            return;
        }
        if (Math.abs(c.speed) > 0.08 && !bus) { // (a bus waiting at a stop may still be creeping up to the kerb)
            plugin.deny(p, "Wait for the car to stop");
            return;
        }
        Catalog.Layout lay = c.lay(plugin.catalog);
        Catalog.Door d = lay.doors.isEmpty() ? null : lay.doors.get(Math.min(door, lay.doors.size() - 1));
        int seat = d == null ? 0 : d.seat;
        if (d == null && c.rider(0) != null) seat = 1; // a bike's pillion
        if (bus) { // a city bus: any passenger seat
            seat = -1;
            for (int i = 1; i < c.seats.length; i++) if (c.rider(i) == null) { seat = i; break; }
            if (seat < 0) {
                plugin.deny(p, "The bus is full");
                return;
            }
        }
        else if (hired && seat <= 1) { // a hired taxi: the back seats
            seat = -1;
            for (int i : new int[]{2, 3, 1}) if (i < c.seats.length && c.rider(i) == null) { seat = i; break; }
            if (seat < 0) {
                plugin.deny(p, "The taxi is full");
                return;
            }
        }
        if (seat >= c.seats.length || c.rider(seat) != null) { // that seat is taken: the other seat on this side, or any free one
            seat = -1;
            for (int i = 0; i < c.seats.length; i++) if (c.rider(i) == null && (seat < 0 || d == null || sideOf(c, i) == d.side)) seat = i;
            if (seat < 0) {
                plugin.deny(p, "The car is full");
                return;
            }
        }
        if (seat == 0) {
            String why = plugin.licences.cantDrive(p, c);
            if (why != null) {
                plugin.deny(p, why);
                return;
            }
            if (c.wrecked()) plugin.deny(p, "It's a wreck: it won't start." + (mine ? " Call a tow truck: phone, My car (or /car tow)." : ""));
        }
        if (c.rental && seat == 0 && !mine) {
            plugin.deny(p, "Someone else has hired this scooter");
            return;
        }
        final int s = seat, useDoor = doorOf(c, seat);
        c.swing(plugin, useDoor, true);
        int now = plugin.ticks();
        c.doorCloseAt[useDoor] = now + 16;
        plugin.getServer().getScheduler().runTaskLater(plugin, () -> {
            if (!c.spawned() || !p.isOnline() || p.isInsideVehicle() || c.rider(s) != null) return;
            if (p.getLocation().distanceSquared(c.body.getLocation()) > (bus ? 100 : 36)) return; // (a bus's door is well forward of its middle)
            c.seat(plugin, s).addPassenger(p);
            if (bus) plugin.buses.boarded(p, c);
            if (s == 0) {
                plugin.theft.driving(p, c);
                c.startEngine(plugin);
                plugin.tell(p, "W/S drive, A/D steer, space handbrake, Ctrl horn, sneak to get out.");
                if (c.usesFuel(plugin) && c.fuel <= 0)
                    plugin.deny(p, (c.lay(plugin.catalog).electric() ? "The battery is flat." : "The tank is empty.") + " Phone, Fuel (or /car refuel).");
            }
        }, lay.doors.isEmpty() ? 2 : 6);
    }

    /** Which side of the vehicle a seat is on (1: the driver's side, model +x; -1: the other). */
    int sideOf(Car c, int seat) {
        return c.lay(plugin.catalog).seats.get(seat)[0] >= 8 ? 1 : -1;
    }

    /** The door that leads to a seat: its own, or (a bus, a limo's middle seats) the nearest door on its side. 0 if
     *  the vehicle has no doors (Car keeps one harmless door slot for that). */
    int doorOf(Car c, int seat) {
        Catalog.Layout l = c.lay(plugin.catalog);
        if (l.doors.isEmpty()) return 0;
        for (int i = 0; i < l.doors.size(); i++) if (l.doors.get(i).seat == seat) return i;
        if (seat < 0 || seat >= l.seats.size()) return 0;
        double[] st = l.seats.get(seat);
        int best = 0, side = sideOf(c, seat);
        double bd = Double.MAX_VALUE;
        for (int i = 0; i < l.doors.size(); i++) {
            Catalog.Door d = l.doors.get(i);
            double dist = Math.abs(d.hingeZ - d.length / 2 - st[2]) + (d.side == side ? 0 : 1000);
            if (dist < bd) {
                bd = dist;
                best = i;
            }
        }
        return best;
    }

    @EventHandler
    public void onDismount(EntityDismountEvent e) {
        if (plugin.police.lockedIn(e.getEntity())) { // prisoners can't open the doors (no-op when forced off)
            e.setCancelled(true);
            if (e.isCancelled()) {
                if (e.getEntity() instanceof Player p) p.sendActionBar(Component.text("The doors are locked", NamedTextColor.RED));
                return;
            }
        }
        Entity seat = e.getDismounted();
        if (!"carseat".equals(seat.getPersistentDataContainer().get(plugin.kKind, PersistentDataType.STRING))) {
            plugin.furniture.stoodUp(seat);
            return;
        }
        Car c = carOf(seat);
        Integer idx = seat.getPersistentDataContainer().get(plugin.kDoor, PersistentDataType.INTEGER);
        if (c == null || idx == null || !c.spawned()) return;
        Entity who = e.getEntity();
        if (who instanceof Player p) plugin.prints.car(p, c);
        int door = doorOf(c, idx);
        Catalog.Layout lay = c.lay(plugin.catalog);
        int side = lay.doors.isEmpty() ? 1 : lay.doors.get(door).side;
        c.swing(plugin, door, true);
        // police in a rush leave their door open
        c.doorCloseAt[door] = plugin.police.leaveDoorOpen(c, idx) ? 0 : plugin.ticks() + 14;
        if (idx == 0) c.controls.clear();
        if (idx == 0 && c.autopilot && who instanceof Player) plugin.autopilot.stop(c, null); // got out on the way: it pulls up
        // step out beside the door (or the other side if that is blocked)
        plugin.getServer().getScheduler().runTask(plugin, () -> {
            if (!who.isValid() || !c.spawned()) return;
            Location out = exitSpot(c, side, idx);
            if (out == null) out = exitSpot(c, -side, idx);
            if (out == null) out = c.body.getLocation().add(0, 2, 0);
            out.setYaw(who.getLocation().getYaw());
            out.setPitch(who.getLocation().getPitch());
            who.teleport(out);
            dirty = true;
            if (c.rental && idx == 0 && who instanceof Player p) plugin.scooters.gotOff(p, c);
        });
    }

    private Location exitSpot(Car c, int side, int seat) {
        Catalog cat = plugin.catalog;
        Catalog.Layout l = c.lay(cat);
        double[] st = l.seats.get(seat);
        double[] p = c.at(cat, 8 + side * (l.width / 2 + 8 / l.scale * 1.5), 0, st[2]);
        World w = c.bukkitWorld(plugin);
        double gy = Car.groundAt(w, p[0], p[2], c.y + 1);
        if (Math.abs(gy - c.y) > 1.2) return null;
        var feet = w.getBlockAt((int) Math.floor(p[0]), (int) Math.floor(gy + 0.01), (int) Math.floor(p[2]));
        if (!feet.isPassable() || !feet.getRelative(0, 1, 0).isPassable()) return null;
        return new Location(w, p[0], gy, p[2]);
    }

    /** Owners lock and unlock their car by punching a door. */
    @EventHandler(priority = EventPriority.HIGH)
    public void onPunchDoor(PrePlayerAttackEntityEvent e) {
        if (!(e.getAttacked() instanceof Interaction box)) return;
        if (!"cardoor".equals(box.getPersistentDataContainer().get(plugin.kKind, PersistentDataType.STRING))) return;
        e.setCancelled(true);
        Car c = carOf(box);
        Player p = e.getPlayer();
        if (!plugin.medical.canFight(p)) return; // down, or both arms hit
        if (c == null) return;
        plugin.prints.car(p, c);
        if (!p.getUniqueId().toString().equals(c.owner)) {
            if (!c.npc) p.sendActionBar(Component.text("Not your car", NamedTextColor.RED));
            return;
        }
        toggleLock(p, c);
    }

    void toggleLock(Player p, Car c) {
        if (c.windowSmashed && !c.locked) {
            p.sendActionBar(Component.text("The window is smashed: it won't lock", NamedTextColor.RED));
            return;
        }
        c.locked = !c.locked;
        dirty = true;
        c.sound(plugin, "car.lock", 0.9f, c.locked ? 1f : 1.15f);
        p.sendActionBar(Component.text(c.locked ? "Locked" : "Unlocked", c.locked ? NamedTextColor.GOLD : NamedTextColor.GREEN));
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        Entity v = e.getPlayer().getVehicle();
        if (v != null && carOf(v) != null) e.getPlayer().leaveVehicle();
    }

    void markDirty() {
        dirty = true;
    }
}
