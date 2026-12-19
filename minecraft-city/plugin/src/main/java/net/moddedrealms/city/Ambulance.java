package net.moddedrealms.city;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Player;

/**
 * "Call an ambulance" (1.21), from the phone while you're down (Medical). A paramedic on shift takes the call if one is
 * free (Jobs.takeCall: they drive over and treat you on the spot). Otherwise an NPC ambulance comes by road, siren on,
 * like a taxi (Rides); when it pulls up the crew patch you up and take you to the hospital, and you pay the hospital
 * bill. Your bleed-out clock is paused while help is on the way (up to medical.ambulance.max-wait-seconds).
 */
final class Ambulance {
    private static final class Call {
        final UUID patient;
        UUID medic;   // a player paramedic answering, or null
        Car car;      // the NPC ambulance, or null

        Call(UUID patient) {
            this.patient = patient;
        }
    }

    private final CityPlugin plugin;
    private final Map<UUID, Call> calls = new HashMap<>();

    Ambulance(CityPlugin plugin) {
        this.plugin = plugin;
    }

    /** Help is on the way to this player (Medical holds their bleed-out clock meanwhile). */
    boolean coming(Player p) {
        Call c = calls.get(p.getUniqueId());
        return c != null && plugin.medical.canWaitForAmbulance(p);
    }

    boolean assigned(Player patient, Player medic) {
        Call c = calls.get(patient.getUniqueId());
        return c != null && medic.getUniqueId().equals(c.medic) && plugin.medical.canWaitForAmbulance(patient);
    }

    void cancel(Player p) {
        Call c = calls.get(p.getUniqueId());
        if (c != null) finish(c);
    }

    void call(Player p) {
        if (!plugin.medical.isDowned(p)) {
            plugin.deny(p, "You can only call an ambulance while you're down.");
            return;
        }
        if (calls.containsKey(p.getUniqueId())) {
            plugin.tell(p, "An ambulance is already on its way. Hold on.");
            return;
        }
        if (!plugin.medical.canWaitForAmbulance(p)) {
            plugin.deny(p, "The ambulance timed out. Someone nearby can still revive you with a dressing or kit.");
            return;
        }
        Call c = new Call(p.getUniqueId());
        Player medic = plugin.jobs.takeCall(p);
        if (medic != null) {
            c.medic = medic.getUniqueId();
            calls.put(c.patient, c);
            plugin.tell(p, "Paramedic " + medic.getName() + " is on the way (" + Math.round(medic.getLocation().distance(p.getLocation()))
                    + " m). Hold on: your clock is paused while help comes.");
            return;
        }
        if (!dispatch(p, c)) return;
        calls.put(c.patient, c);
    }

    /** An NPC ambulance up the road to the kerb by the patient. False (and the patient told) if none can come. */
    private boolean dispatch(Player p, Call c) {
        World w = p.getWorld();
        Roads.Graph g = plugin.roads.graphIfAny(w);
        Roads.Lane pick = g == null ? null : g.kerbLane(p.getX(), p.getZ(), 30);
        if (pick == null && g != null) pick = g.kerbLane(p.getX(), p.getZ(), 70);
        if (pick == null) {
            plugin.deny(p, "There's no road near you, so no ambulance can get here.");
            return false;
        }
        double ts = Math.max(0.3, Math.min(0.7, pick.progress(p.getX(), p.getZ())));
        double sx = pick.ax + pick.dx * pick.length * ts, sz = pick.az + pick.dz * pick.length * ts;
        Car car = plugin.traffic.spawnUpRoad(w, g, pick, ts, sx, sz, "white", "diesel", "ambulance");
        if (car == null) {
            plugin.deny(p, "No ambulance can get to you here right now.");
            return false;
        }
        car.siren = true;
        Traffic.Driver d = plugin.traffic.drivers.get(car.id);
        d.hiredBy = c.patient; // (hired cars are never tidied away)
        c.car = car;
        long secs = Math.round(d.routeLength / 2.5 + 5);
        plugin.getLogger().info("Ambulance " + car.id + " for " + p.getName() + ": from " + (int) car.x + " " + (int) car.z + " to "
                + (int) sx + " " + (int) sz + ", " + Math.round(d.routeLength) + " m by road");
        plugin.tell(p, "An ambulance is on its way (about " + secs + " s). Hold on: your clock is paused while it comes.");
        return true;
    }

    /** Every 10 ticks. */
    void tick() {
        if (calls.isEmpty()) return;
        for (Call c : new ArrayList<>(calls.values())) {
            Player p = plugin.getServer().getPlayer(c.patient);
            if (p == null || !plugin.medical.isDowned(p)) { // treated by someone, gave up, bled out or left
                finish(c);
                continue;
            }
            if (!plugin.medical.canWaitForAmbulance(p)) {
                plugin.deny(p, "The ambulance couldn't get through in time. Your clock is running again.");
                finish(c);
                continue;
            }
            if (c.medic != null) {
                if (plugin.jobs.answering(c.medic, c.patient)) continue;
                c.medic = null; // the paramedic ended their shift (or went down): an NPC crew instead
                if (!dispatch(p, c)) finish(c);
                continue;
            }
            Car car = c.car;
            Traffic.Driver d = car == null ? null : plugin.traffic.drivers.get(car.id);
            if (d == null || !plugin.cars.cars.containsKey(car.id)) {
                c.car = null;
                if (!dispatch(p, c)) finish(c);
                continue;
            }
            // pushed past the kerb by traffic: round the block and back
            if (!d.atStop && d.stopLane != null && d.route != null && d.route.isEmpty()
                    && d.lane != d.stopLane && d.next != d.stopLane && !d.later.contains(d.stopLane))
                plugin.traffic.sendTo(car, d.stopLane, d.stopX, d.stopZ);
            double dist = Math.hypot(car.x - p.getX(), car.z - p.getZ());
            if (d.atStop || Math.abs(car.speed) < 0.05 && dist < 8) {
                arrive(p, c);
                continue;
            }
            p.sendActionBar(Component.text("Ambulance: " + Math.round(dist) + " m away", NamedTextColor.RED));
        }
    }

    /** The crew patch them up and take them to the hospital, where the usual bill is paid. */
    private void arrive(Player p, Call c) {
        calls.remove(c.patient);
        Car car = c.car;
        car.sound(plugin, "car.horn", 0.6f, 1.2f);
        plugin.medical.revive(p, null, true);
        Location h = plugin.services.hospital();
        long bill = Math.min(plugin.getConfig().getLong("hospital.bill", 50), plugin.money.cash(p));
        if (bill > 0) plugin.money.take(p, bill);
        if (h != null && h.getWorld() == p.getWorld()) p.teleport(h);
        plugin.tell(p, "The paramedics patched you up and drove you to " + plugin.services.hospitalName()
                + (bill > 0 ? ". The bill was " + Money.fmt(bill) + "." : ", free of charge."));
        plugin.getLogger().info("Ambulance " + car.id + " picked up " + p.getName());
        release(car);
    }

    private void finish(Call c) {
        calls.remove(c.patient);
        if (c.car != null) release(c.car);
    }

    /** The ambulance goes back to driving round the city, siren off. */
    private void release(Car car) {
        if (!plugin.cars.cars.containsKey(car.id)) return;
        car.siren = false;
        plugin.traffic.unhire(car);
    }

    void shutdown() {
        for (Call c : new ArrayList<>(calls.values())) finish(c);
    }
}
