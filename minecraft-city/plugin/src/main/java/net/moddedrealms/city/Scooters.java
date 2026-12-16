package net.moddedrealms.city;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.bukkit.Location;
import org.bukkit.Sound;
import org.bukkit.SoundCategory;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerQuitEvent;

/**
 * Rentable e-scooters: at a scooter stand (service spots scooters, scooters2 ... scooters4) a player hires one from
 * the phone or with /scooter. It costs an unlock fee and then so much a minute while they ride. No licence needed.
 * Get off and walk away and the hire ends after scooters.park-seconds (the scooter goes back to the operator);
 * /scooter end ends it at once.
 */
final class Scooters implements Listener, CommandExecutor, TabCompleter {

    static final String[] STANDS = {"scooters", "scooters2", "scooters3", "scooters4"};

    private static final class Hire {
        final UUID player;
        final Car car;
        int ridden; // seconds with the rider on board
        int parked; // seconds since the rider got off
        long paid;

        Hire(UUID player, Car car) {
            this.player = player;
            this.car = car;
        }
    }

    private final CityPlugin plugin;
    private final Map<UUID, Hire> hires = new HashMap<>();

    Scooters(CityPlugin plugin) {
        this.plugin = plugin;
    }

    long unlockFee() {
        return plugin.getConfig().getLong("scooters.unlock", 5);
    }

    long perMinute() {
        return plugin.getConfig().getLong("scooters.per-minute", 2);
    }

    Location nearestStand(Location at) {
        Location best = null;
        for (String s : STANDS) {
            Location l = plugin.services.get(s);
            if (l != null && l.getWorld() == at.getWorld() && (best == null || l.distanceSquared(at) < best.distanceSquared(at))) best = l;
        }
        return best;
    }

    boolean hiring(Player p) {
        return hires.containsKey(p.getUniqueId());
    }

    void rent(Player p) {
        if (!plugin.catalog.vehicles.containsKey("scooter")) {
            plugin.deny(p, "No scooters in this city yet.");
            return;
        }
        if (hiring(p)) {
            plugin.deny(p, "You already have a scooter. /scooter end hands it back.");
            return;
        }
        if (p.isInsideVehicle()) {
            plugin.deny(p, "Get out first.");
            return;
        }
        Location stand = nearestStand(p.getLocation());
        double r = plugin.getConfig().getDouble("scooters.stand-radius", 12);
        if (stand == null) {
            plugin.deny(p, "No scooter stands have opened yet.");
            return;
        }
        if (stand.distance(p.getLocation()) > r) {
            plugin.city.gps.put(p.getUniqueId(), new CityPlan.Target("Scooter stand", stand.getX(), stand.getY(), stand.getZ()));
            plugin.deny(p, "Hire a scooter at a scooter stand. The GPS points to the nearest one.");
            return;
        }
        long fee = unlockFee();
        if (!plugin.money.take(p, fee)) {
            plugin.deny(p, "Unlocking a scooter costs " + Money.fmt(fee) + " and you have " + Money.fmt(plugin.money.cash(p)) + ".");
            return;
        }
        Location at = p.getLocation().clone();
        double yaw = Math.toRadians(at.getYaw());
        at.add(-Math.sin(yaw) * 1.5, 0, Math.cos(yaw) * 1.5);
        at.setYaw(p.getLocation().getYaw());
        List<String> colours = plugin.catalog.layout("scooter").colours;
        Car c = plugin.cars.add(p.getUniqueId().toString(), "scooter", colours.get((int) (Math.random() * colours.size())), at, false);
        c.work = true; // not saved over a restart, not one of the player's own cars
        c.rental = true;
        c.locked = false;
        plugin.cars.moveTo(c, at);
        if (!c.spawned()) c.spawn(plugin);
        Hire h = new Hire(p.getUniqueId(), c);
        h.paid = fee;
        hires.put(p.getUniqueId(), h);
        p.playSound(p, Sound.BLOCK_NOTE_BLOCK_PLING, SoundCategory.PLAYERS, 0.6f, 1.6f);
        plugin.tell(p, "Scooter unlocked (" + Money.fmt(fee) + ", then " + Money.fmt(perMinute()) + " a minute). Right-click it to ride. "
                + "Get off and walk away to end the hire, or /scooter end.");
        plugin.getLogger().info(p.getName() + " hired a scooter");
    }

    /** Once a second (CityPlugin): charge riders by the minute, hand back scooters left parked. */
    void tick() {
        for (Hire h : List.copyOf(hires.values())) {
            Player p = plugin.getServer().getPlayer(h.player);
            if (p == null || !plugin.cars.cars.containsKey(h.car.id)) {
                end(h, p == null ? null : "");
                continue;
            }
            if (h.car.rider(0) == p) {
                h.parked = 0;
                if (++h.ridden % 60 == 0) {
                    if (!plugin.money.take(p, perMinute())) {
                        end(h, "You've run out of money: the scooter locks.");
                        continue;
                    }
                    h.paid += perMinute();
                }
            } else if (++h.parked >= plugin.getConfig().getInt("scooters.park-seconds", 30)) end(h, "Scooter handed back.");
        }
    }

    void gotOff(Player p, Car c) {
        Hire h = hires.get(p.getUniqueId());
        if (h == null || h.car != c) return;
        int s = plugin.getConfig().getInt("scooters.park-seconds", 30);
        p.sendActionBar(net.kyori.adventure.text.Component.text("Parked. The hire ends in " + s + " s unless you get back on.",
                net.kyori.adventure.text.format.NamedTextColor.YELLOW));
    }

    private void end(Hire h, String why) {
        hires.remove(h.player);
        Player p = plugin.getServer().getPlayer(h.player);
        if (h.car.rider(0) instanceof Player r) r.leaveVehicle();
        plugin.cars.remove(h.car);
        if (p != null && why != null) plugin.tell(p, (why.isEmpty() ? "Scooter handed back." : why) + " " + h.ridden / 60 + " min "
                + h.ridden % 60 + " s, " + Money.fmt(h.paid) + " in all.");
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        Hire h = hires.get(e.getPlayer().getUniqueId());
        if (h != null) end(h, null);
    }

    void shutdown() {
        for (Hire h : List.copyOf(hires.values())) end(h, null);
    }

    @Override
    public boolean onCommand(CommandSender s, Command cmd, String label, String[] a) {
        if (!(s instanceof Player p)) {
            s.sendMessage("Players only");
            return true;
        }
        if (a.length > 0 && (a[0].equalsIgnoreCase("end") || a[0].equalsIgnoreCase("stop"))) {
            Hire h = hires.get(p.getUniqueId());
            if (h == null) plugin.deny(p, "You aren't hiring a scooter.");
            else end(h, "");
            return true;
        }
        if (a.length > 0 && a[0].equalsIgnoreCase("find")) {
            Location l = nearestStand(p.getLocation());
            if (l == null) plugin.deny(p, "No scooter stands have opened yet.");
            else {
                plugin.city.gps.put(p.getUniqueId(), new CityPlan.Target("Scooter stand", l.getX(), l.getY(), l.getZ()));
                plugin.tell(p, "The GPS points to the nearest scooter stand.");
            }
            return true;
        }
        rent(p);
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender s, Command cmd, String label, String[] a) {
        return a.length == 1 ? List.of("end", "find").stream().filter(o -> o.startsWith(a[0].toLowerCase())).toList() : List.of();
    }
}
