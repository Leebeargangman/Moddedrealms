package net.moddedrealms.city;

import java.util.ArrayList;
import java.util.List;
import org.bukkit.Location;
import org.bukkit.Sound;
import org.bukkit.SoundCategory;
import org.bukkit.entity.Player;

/**
 * Fuel: players' own vehicles have a tank (or a battery) that runs down as they drive (Car.tick, config fuel.range).
 * Petrol stations are service spots staff mark (petrol, petrol2 ... petrol4; each has chargers too). Parked at one,
 * the owner fills up from the phone or with /car refuel and pays per percent. Until a station is marked nothing runs
 * out, so nobody gets stuck on update day.
 */
final class Fuel {

    static final String[] STATIONS = {"petrol", "petrol2", "petrol3", "petrol4"};

    private final CityPlugin plugin;

    Fuel(CityPlugin plugin) {
        this.plugin = plugin;
    }

    private boolean on;
    private int checkedAt = -1000;

    boolean enabled() { // asked every tick by every moving car: looked up once a second
        if (plugin.ticks() - checkedAt >= 20) {
            checkedAt = plugin.ticks();
            on = plugin.getConfig().getBoolean("fuel.enabled", true) && !stations().isEmpty();
        }
        return on;
    }

    List<Location> stations() {
        List<Location> out = new ArrayList<>();
        for (String s : STATIONS) {
            Location l = plugin.services.get(s);
            if (l != null) out.add(l);
        }
        return out;
    }

    /** The nearest petrol station to a spot (any distance), or null if none is marked in that world. */
    Location nearest(Location at) {
        Location best = null;
        for (Location l : stations())
            if (l.getWorld() == at.getWorld() && (best == null || l.distanceSquared(at) < best.distanceSquared(at))) best = l;
        return best;
    }

    private boolean atStation(Car c) {
        Location s = nearest(new Location(c.bukkitWorld(plugin), c.x, c.y, c.z));
        double r = plugin.getConfig().getDouble("fuel.station-radius", 16);
        return s != null && Math.hypot(s.getX() - c.x, s.getZ() - c.z) <= r && Math.abs(s.getY() - c.y) < 8;
    }

    /** Price of one percent of a tank (or a battery). */
    double perPercent(Car c) {
        return c.lay(plugin.catalog).electric() ? plugin.getConfig().getDouble("fuel.charge-price", 0.6)
                : plugin.getConfig().getDouble("fuel.petrol-price", 1.2) * (c.lay(plugin.catalog).twoWheeler() ? 0.5 : 1);
    }

    /** The car the player is filling: the one they sit in, else their own car nearest them (within 12 blocks). */
    private Car carFor(Player p) {
        Car in = plugin.jobs.riding(p);
        if (in != null && p.getUniqueId().toString().equals(in.owner)) return in;
        Car best = null;
        double bd = 144;
        for (Car c : plugin.cars.ownedBy(p)) {
            if (c.work || !c.world.equals(p.getWorld().getName())) continue;
            double d = (c.x - p.getX()) * (c.x - p.getX()) + (c.z - p.getZ()) * (c.z - p.getZ());
            if (d < bd) {
                bd = d;
                best = c;
            }
        }
        return best;
    }

    void refuel(Player p) {
        if (!enabled()) {
            plugin.tell(p, "Fuel is free for now: no petrol station has opened yet.");
            return;
        }
        Car c = carFor(p);
        if (c == null) {
            plugin.deny(p, "Bring your own car to a petrol station first (GPS, Petrol station).");
            return;
        }
        boolean electric = c.lay(plugin.catalog).electric();
        if (!atStation(c) && c.fuel < 10) { // stranded: roadside rescue brings a can (or a portable charger)
            long cost = plugin.getConfig().getLong("fuel.rescue-price", 60);
            if (!plugin.money.take(p, cost)) {
                plugin.deny(p, "Roadside rescue costs " + Money.fmt(cost) + " and you have " + Money.fmt(plugin.money.cash(p)) + ".");
                return;
            }
            c.fuel = Math.max(c.fuel, 20);
            plugin.cars.markDirty();
            Location s = nearest(p.getLocation());
            if (s != null) plugin.city.gps.put(p.getUniqueId(), new CityPlan.Target("Petrol station", s.getX(), s.getY(), s.getZ()));
            plugin.tell(p, "Roadside rescue: " + (electric ? "a quick charge" : "a can of fuel") + " to 20% for " + Money.fmt(cost)
                    + ". The GPS points to the nearest petrol station.");
            return;
        }
        if (!atStation(c)) {
            Location s = nearest(p.getLocation());
            if (s != null) plugin.city.gps.put(p.getUniqueId(), new CityPlan.Target("Petrol station", s.getX(), s.getY(), s.getZ()));
            plugin.deny(p, "Your car isn't at a petrol station. The GPS points to the nearest one.");
            return;
        }
        if (Math.abs(c.speed) > 0.02) {
            plugin.deny(p, "Stop the car first.");
            return;
        }
        double want = 100 - c.fuel;
        if (want < 1) {
            plugin.tell(p, electric ? "The battery is already full." : "The tank is already full.");
            return;
        }
        long cost = Math.max(1, Math.round(want * perPercent(c)));
        long have = plugin.money.cash(p);
        if (have < cost) { // fill what they can pay for
            want = Math.floor(have / perPercent(c));
            if (want < 1) {
                plugin.deny(p, "You can't pay for any " + (electric ? "charge" : "fuel") + ". " + Money.fmt(Math.round(perPercent(c) * 10)) + " buys 10%.");
                return;
            }
            cost = Math.round(want * perPercent(c));
        }
        if (!plugin.money.take(p, cost)) {
            plugin.deny(p, "Payment failed.");
            return;
        }
        c.fuel = Math.min(100, c.fuel + want);
        plugin.cars.markDirty();
        c.sound(plugin, "car.lock", 0.5f, 0.7f);
        p.playSound(p, electric ? Sound.BLOCK_BEACON_POWER_SELECT : Sound.ITEM_BUCKET_FILL, SoundCategory.PLAYERS, 0.7f, 1.1f);
        plugin.tell(p, (electric ? "Charged to " : "Filled up to ") + (int) Math.floor(c.fuel) + "% for " + Money.fmt(cost) + ".");
    }

    /** A line for the phone: how full the player's car is. */
    String status(Car c) {
        if (!c.usesFuel(plugin)) return "";
        return (c.lay(plugin.catalog).electric() ? "Battery " : "Fuel ") + (int) Math.ceil(c.fuel) + "%";
    }
}
