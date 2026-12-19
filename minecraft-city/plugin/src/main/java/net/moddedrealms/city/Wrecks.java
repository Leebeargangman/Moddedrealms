package net.moddedrealms.city;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.SoundCategory;
import org.bukkit.World;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.Player;
import org.bukkit.persistence.PersistentDataType;

/**
 * Crash damage (1.17). A crash above walking pace costs a vehicle health by how fast it was going (and, car on car,
 * by how heavy the other one is). Under half it smokes; a hard hit (or a badly hurt car) loses a door, which lies in
 * the road; at nothing it is a wreck: the wrecked body, and the engine won't start. A wreck is towed (phone, My car,
 * or /car tow; or by itself after a while) to the impound lot and fixed there, and the owner pays the bill to get it
 * back. Smaller damage is fixed at a petrol station (/car repair). NPC wrecks are towed away for good. Police, fire,
 * ambulance, job cars and hired scooters take no damage, so calls and shifts carry on as before.
 */
final class Wrecks {

    private final CityPlugin plugin;
    private final Set<String> towing = new HashSet<>();
    private final Set<String> claimed = new HashSet<>(); // wrecks a tow truck driver (the job) is coming for

    Wrecks(CityPlugin plugin) {
        this.plugin = plugin;
    }

    private double cfg(String k, double d) {
        return plugin.getConfig().getDouble("damage." + k, d);
    }

    boolean takesDamage(Car c) {
        return plugin.getConfig().getBoolean("damage.enabled", true) && c.service == null && !c.work && !c.rental;
    }

    /** Car `a` hit something at speed `v` (blocks a tick): a wall (b null) or car b (then what counts is how fast they
     *  were closing, so running into the back of a slower car is a small knock). NPC traffic bumping into NPC traffic
     *  does no harm, so queues don't wreck themselves. */
    void crash(Car a, Car b, double v) {
        if (b != null) {
            if (a.npc && b.npc && !(a.rider(0) instanceof Player) && !(b.rider(0) instanceof Player)) return;
            double[] fa = a.forward(), fb = b.forward();
            v = Math.abs(a.speed - ((fb[0] * b.speed + b.slideX) * fa[0] + (fb[1] * b.speed + b.slideZ) * fa[1]));
        }
        double base = Math.max(0, v - cfg("min-speed", 0.22)) * cfg("per-speed", 120);
        if (base <= 0) return;
        if (b == null) {
            hurt(a, base);
            injureRiders(a, base);
            return;
        }
        double ma = a.mass(), mb = b.mass();
        hurt(a, base * Math.max(0.4, Math.min(2, mb / ma)));
        hurt(b, base * Math.max(0.4, Math.min(2, ma / mb)));
        injureRiders(a, base * Math.max(0.4, Math.min(2, mb / ma)));
        injureRiders(b, base * Math.max(0.4, Math.min(2, ma / mb)));
        b.crashCooldown = 10;
    }

    /** (1.21 medical) A hard crash hurts the players inside: chest on the wheel or belt, or a leg. Below
     *  medical.crash-wound (the car's damage) nobody is hurt. */
    private void injureRiders(Car c, double dmg) {
        double min = plugin.getConfig().getDouble("medical.crash-wound", 30);
        if (!plugin.medical.enabled() || c.seats == null || min <= 0 || dmg < min) return;
        for (int i = 0; i < c.seats.length; i++)
            if (c.rider(i) instanceof Player p) {
                double r = Math.random();
                plugin.police.injure(p, Math.min(8, dmg / 10), null, r < 0.4 ? "torso" : r < 0.7 ? "left_leg" : "right_leg", "crash");
            }
    }

    void hurt(Car c, double dmg) {
        if (!takesDamage(c) || c.wrecked() || dmg < 1) return;
        double before = c.health;
        c.health = Math.max(0, c.health - dmg);
        plugin.cars.markDirty();
        if (dmg >= cfg("door-hit", 18) || (c.health < 30 && Math.random() < 0.5)) loseDoor(c);
        if (c.wrecked()) {
            wreck(c);
            return;
        }
        if (c.rider(0) instanceof Player p) {
            p.sendActionBar(Component.text("Crash! Damage " + Math.round(100 - c.health) + "%", NamedTextColor.RED));
            if (before >= 50 && c.health < 50)
                plugin.deny(p, "The engine is smoking. Get it fixed at a petrol station (/car repair) before it gives up.");
        }
    }

    /** A door comes off and lies in the road beside the car (gone once the car is fixed or put away). */
    void loseDoor(Car c) {
        if (!c.spawned() || c.doors == null) return;
        Catalog.Layout L = c.lay(plugin.catalog);
        List<Integer> on = new ArrayList<>();
        for (int i = 0; i < c.doors.length; i++) if (c.doors[i] != null && (c.lostDoors & 1 << i) == 0) on.add(i);
        if (on.isEmpty()) return;
        int i = on.get((int) (Math.random() * on.size()));
        Catalog.Door d = L.doors.get(i);
        c.lostDoors |= 1 << i;
        c.doors[i].remove();
        c.doors[i] = null;
        World w = c.bukkitWorld(plugin);
        double[] p = c.at(plugin.catalog, d.hingeX + d.side * 22, 0, d.hingeZ - d.length / 2);
        double gy = Car.groundAt(w, p[0], p[2], c.y + 1);
        String model = d.model + "_" + c.colour + "_loose";
        ItemDisplay piece = Furniture.display(new Location(w, p[0], gy, p[2], c.yaw + 180 + (float) (Math.random() * 80 - 40), 0), model, L.scale, false, 0);
        piece.getPersistentDataContainer().set(plugin.kKind, PersistentDataType.STRING, "cardebris");
        if (c.debris == null) c.debris = new ArrayList<>();
        c.debris.add(piece);
        w.playSound(piece.getLocation(), Sound.BLOCK_ANVIL_LAND, SoundCategory.NEUTRAL, 0.6f, 1.5f);
        w.spawnParticle(Particle.CRIT, p[0], gy + 0.5, p[2], 10, 0.3, 0.3, 0.3, 0.1);
        plugin.cars.markDirty();
    }

    /** Health gone: the wrecked body, the engine dies, the owner is told how to get it back. */
    void wreck(Car c) {
        c.wreckedAt = plugin.ticks();
        c.engineOn = false;
        c.startTicks = 0;
        c.speed *= 0.3;
        if (c.spawned()) {
            c.body.setItemStack(Furniture.modelItem(c.bodyModel(plugin.catalog)));
            if (c.kit != null) {
                c.kit.remove();
                c.kit = null;
            }
            World w = c.bukkitWorld(plugin);
            w.playSound(c.body.getLocation(), Sound.ENTITY_GENERIC_EXPLODE, SoundCategory.NEUTRAL, 0.5f, 1.4f);
            w.spawnParticle(Particle.LARGE_SMOKE, c.x, c.y + 1, c.z, 20, 0.6, 0.4, 0.6, 0.03);
        }
        for (int i = 0; c.seats != null && i < c.seats.length; i++)
            if (c.rider(i) instanceof Player p) p.showTitle(net.kyori.adventure.title.Title.title(Component.text("Wrecked!", NamedTextColor.RED),
                    Component.text("This vehicle won't go any further", NamedTextColor.GRAY)));
        Player o = owner(c);
        if (o != null && !c.npc) plugin.deny(o, "Your " + c.lay(plugin.catalog).name.toLowerCase() + " is a wreck. Call a tow truck (phone, My car, or /car tow): "
                + "it's fixed at the garage and you pay " + Money.fmt(bill(c) + towFee()) + " to get it back"
                + (plugin.insurance.comprehensive(c) ? " (your insurance pays all but the " + Money.fmt(Math.min(bill(c) + towFee(), plugin.insurance.excess())) + " excess)." : "."));
        plugin.getLogger().info("Wrecked: car " + c.id + (c.npc ? " (NPC)" : " of " + c.owner) + " at " + (int) c.x + " " + (int) c.z);
    }

    private Player owner(Car c) {
        if (c.owner == null) return null;
        try {
            return plugin.getServer().getPlayer(java.util.UUID.fromString(c.owner));
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    long towFee() {
        return Math.round(cfg("tow-fee", 250));
    }

    /** What fixing it costs: by the damage, and each lost door. */
    long bill(Car c) {
        return Math.round((100 - c.health) * cfg("repair-per-point", 12) + Integer.bitCount(c.lostDoors) * cfg("door-price", 150));
    }

    String status(Car c) {
        if (c.wrecked()) return "Wrecked";
        if (c.health >= 100 && c.lostDoors == 0) return "No damage";
        return "Damage " + Math.round(100 - c.health) + "%" + (c.lostDoors != 0 ? ", " + Integer.bitCount(c.lostDoors) + " door(s) off" : "");
    }

    /** Every 5 ticks: smoke from hurt cars; wrecks nobody deals with are towed. */
    void tick(int now) {
        for (Car c : new ArrayList<>(plugin.cars.cars.values())) {
            if (c.health >= 50) continue;
            if (c.wrecked() && c.wreckedAt == 0) c.wreckedAt = now; // a wreck from before a restart
            if (c.spawned()) {
                Catalog.Layout L = c.lay(plugin.catalog);
                double[] b = c.at(plugin.catalog, 8, L.height * 0.8, 8 + L.length * 0.35);
                c.bukkitWorld(plugin).spawnParticle(c.health < 20 ? Particle.LARGE_SMOKE : Particle.SMOKE, b[0], b[1], b[2], c.health < 20 ? 2 : 1, 0.15, 0.05, 0.15, 0.01);
            }
            if (!c.wrecked() || towing.contains(c.id) || claimed.contains(c.id) || c.occupied()) continue;
            int wait = (int) (20 * (c.npc ? cfg("npc-wreck-seconds", 30) : cfg("abandoned-wreck-seconds", 600)));
            if (now - c.wreckedAt > wait) tow(c, null);
        }
    }

    /** A tow truck comes for a wreck: it pulls up, and a few seconds later both are gone. A player's car is fixed at
     *  the impound lot (or where it stands, if none is marked) and the owner pays the bill to drive it away. */
    void tow(Car c, Player by) {
        if (towing.contains(c.id) || claimed.contains(c.id)) {
            if (by != null) plugin.deny(by, "The tow truck is already on its way.");
            return;
        }
        if (!c.wrecked()) {
            if (by != null) plugin.deny(by, "Only wrecks get towed. For damage, drive it to a petrol station: /car repair.");
            return;
        }
        if (c.occupied()) {
            if (by != null) plugin.deny(by, "Everyone has to get out of it first.");
            return;
        }
        towing.add(c.id);
        ItemDisplay truck = null;
        Catalog.Layout tow = plugin.catalog.vehicles.get("tow");
        if (c.spawned() && tow != null) {
            double[] f = c.forward();
            double back = c.halfLength(plugin.catalog) + tow.length / 2 / 16 * tow.scale + 0.6;
            World w = c.bukkitWorld(plugin);
            double tx = c.x + f[0] * back, tz = c.z + f[1] * back;
            truck = Furniture.display(new Location(w, tx, Car.groundAt(w, tx, tz, c.y + 1), tz, c.yaw, 0), tow.body(tow.colours.getFirst()), tow.scale, false, 0);
            truck.getPersistentDataContainer().set(plugin.kKind, PersistentDataType.STRING, "cartow");
            w.playSound(truck.getLocation(), Sound.BLOCK_CHAIN_PLACE, SoundCategory.NEUTRAL, 1f, 0.7f);
        }
        if (by != null) plugin.tell(by, "A tow truck is coming for your " + c.lay(plugin.catalog).name.toLowerCase() + ".");
        final ItemDisplay t = truck;
        plugin.getServer().getScheduler().runTaskLater(plugin, () -> {
            if (t != null) t.remove();
            towing.remove(c.id);
            if (plugin.cars.cars.get(c.id) != c) return;
            if (c.npc) {
                plugin.cars.remove(c);
                return;
            }
            if (c.occupied()) return; // someone got back in: try again later
            impounded(c, null);
        }, 100);
    }

    /** A tow truck driver (the job) is on the way to this wreck (or no longer is). */
    void claim(Car c, boolean on) {
        if (on) claimed.add(c.id);
        else claimed.remove(c.id);
    }

    /** Being towed or claimed for a tow. */
    boolean busy(Car c) {
        return towing.contains(c.id) || claimed.contains(c.id);
    }

    /** A player's wreck at the impound lot: fixed, and the owner pays the bill (and the tow) to drive it away. */
    void impounded(Car c, Player by) {
        long fee = plugin.insurance.claim(c, bill(c) + towFee(), "tow and repair bill");
        fix(c);
        c.stolenBy = null;
        c.reported = false;
        c.locked = true;
        c.impoundFine += fee;
        Location lot = plugin.services.get("impound");
        if (lot != null) plugin.cars.moveTo(c, lot);
        plugin.cars.markDirty();
        Player o = owner(c);
        if (o != null) plugin.tell(o, "Your " + c.lay(plugin.catalog).name.toLowerCase() + " was towed " + (lot != null ? "to the impound lot " : "")
                + (by != null ? "by " + by.getName() + " " : "") + "and fixed. Pay the " + Money.fmt(fee) + " bill in your phone (My car) to drive it away.");
        plugin.getLogger().info("Towed and fixed: car " + c.id + " of " + c.owner + ", bill " + fee + (by != null ? " (tow job: " + by.getName() + ")" : ""));
    }

    /** Good as new: full health, every door back on, the debris swept up (redrawn if it is out). */
    void fix(Car c) {
        c.health = 100;
        c.lostDoors = 0;
        c.wreckedAt = 0;
        if (c.spawned() && !c.occupied()) {
            c.despawn();
            c.spawn(plugin);
        } else if (c.debris != null) {
            for (ItemDisplay d : c.debris) d.remove();
            c.debris = null;
        }
        plugin.cars.markDirty();
    }

    /** /car repair: a damaged (not wrecked) car of yours, parked at a petrol station, fixed for the bill. */
    void repair(Player p) {
        Car c = plugin.fuel.carFor(p);
        if (c == null) {
            plugin.deny(p, "Stand by your car (or sit in it) at a petrol station.");
            return;
        }
        if (c.wrecked()) {
            plugin.deny(p, "It's a wreck: call a tow truck (phone, My car, or /car tow).");
            return;
        }
        if (c.health >= 100 && c.lostDoors == 0) {
            plugin.tell(p, "Your " + c.lay(plugin.catalog).name.toLowerCase() + " has no damage.");
            return;
        }
        if (!plugin.fuel.atStation(c)) {
            Location s = plugin.fuel.nearest(p.getLocation());
            if (s != null) plugin.city.gps.put(p.getUniqueId(), new CityPlan.Target("Petrol station", s.getX(), s.getY(), s.getZ()));
            plugin.deny(p, s == null ? "No petrol station has been marked yet, so nobody can fix it." : "Repairs are done at petrol stations: follow the GPS.");
            return;
        }
        if (c.occupied()) {
            plugin.deny(p, "Get out of the car first.");
            return;
        }
        long cost = plugin.insurance.comprehensive(c) ? Math.min(bill(c), plugin.insurance.excess()) : bill(c);
        if (!plugin.money.take(p, cost)) {
            plugin.deny(p, "The repair costs " + Money.fmt(cost) + " and you have " + Money.fmt(plugin.money.cash(p)) + ".");
            return;
        }
        if (cost < bill(c)) plugin.insurance.claim(c, bill(c), "repair bill");
        fix(c);
        p.playSound(p, Sound.BLOCK_ANVIL_USE, SoundCategory.NEUTRAL, 0.7f, 1.2f);
        plugin.tell(p, "Fixed for " + Money.fmt(cost) + ". Good as new.");
    }

    /** /car tow: your wreck nearest you. */
    void towMine(Player p) {
        Car best = null;
        for (Car c : plugin.cars.ownedBy(p)) if (c.wrecked() && (best == null || dist(p, c) < dist(p, best))) best = c;
        if (best == null) {
            plugin.deny(p, "None of your vehicles is a wreck. For damage: /car repair at a petrol station.");
            return;
        }
        tow(best, p);
    }

    private static double dist(Player p, Car c) {
        return c.world.equals(p.getWorld().getName()) ? Math.hypot(c.x - p.getX(), c.z - p.getZ()) : 1e9;
    }
}
