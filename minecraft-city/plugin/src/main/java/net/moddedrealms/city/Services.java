package net.moddedrealms.city;

import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerRespawnEvent;

/**
 * The city's public services: where the hospital, police station and fire station are. Staff build them by hand and
 * mark each one with /city service <name> here (stored in config.yml under services:). The GPS lists the ones set.
 * The hospital: a player who dies in the city wakes up there and pays a bill (hospital.bill, never more than they
 * have). Paramedics bring their patients to it (the plaza first-aid post stands in until it is set).
 */
final class Services implements Listener {

    static final Map<String, String> NAMES = new LinkedHashMap<>();
    static {
        NAMES.put("hospital", "City Hospital");
        NAMES.put("police", "Police station");
        NAMES.put("fire", "Fire station");
        NAMES.put("jail", "Jail (cells)");
        NAMES.put("court", "Court");
        NAMES.put("prison", "Prison");
        NAMES.put("impound", "Impound lot");
        NAMES.put("guns", "Gun dealer");
        NAMES.put("depot", "Vehicle depot (vans and taxis)");
        NAMES.put("bank", "Bank");
        for (int i = 1; i <= 4; i++) NAMES.put(i == 1 ? "petrol" : "petrol" + i, "Petrol station" + (i == 1 ? "" : " " + i));
        for (int i = 1; i <= 4; i++) NAMES.put(i == 1 ? "scooters" : "scooters" + i, "Scooter stand" + (i == 1 ? "" : " " + i));
    }

    private final CityPlugin plugin;
    private final Set<UUID> diedInCity = new HashSet<>();

    Services(CityPlugin plugin) {
        this.plugin = plugin;
    }

    /** Where a service is, or null if staff haven't marked it. */
    Location get(String name) {
        String v = plugin.getConfig().getString("services." + name);
        if (v == null || v.isBlank()) return null;
        String[] p = v.trim().split("\\s+");
        if (p.length < 4) return null;
        World w = plugin.getServer().getWorld(p[0]);
        if (w == null) return null;
        try {
            return new Location(w, Double.parseDouble(p[1]), Double.parseDouble(p[2]), Double.parseDouble(p[3]),
                    p.length > 4 ? Float.parseFloat(p[4]) : 0, 0);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    void set(String name, Location l) {
        plugin.getConfig().set("services." + name, l == null ? null
                : l.getWorld().getName() + " " + Math.round(l.getX() * 10) / 10.0 + " " + Math.round(l.getY() * 10) / 10.0 + " "
                + Math.round(l.getZ() * 10) / 10.0 + " " + Math.round(l.getYaw()));
        plugin.saveConfig();
    }

    /** The hospital, or the plaza as a first-aid post until staff mark it. */
    Location hospital() {
        Location h = get("hospital");
        return h != null ? h : plugin.city.spawn();
    }

    String hospitalName() {
        return get("hospital") != null ? NAMES.get("hospital") : "City Plaza first-aid post";
    }

    @EventHandler
    public void onDeath(PlayerDeathEvent e) {
        World city = plugin.city.world();
        if (city != null && e.getPlayer().getWorld() == city) diedInCity.add(e.getPlayer().getUniqueId());
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onRespawn(PlayerRespawnEvent e) {
        Player p = e.getPlayer();
        if (!diedInCity.remove(p.getUniqueId())) return;
        Location h = get("hospital");
        if (h == null) return;
        e.setRespawnLocation(h);
        long bill = Math.min(plugin.getConfig().getLong("hospital.bill", 50), plugin.money.cash(p));
        if (bill > 0) plugin.money.take(p, bill);
        plugin.getServer().getScheduler().runTaskLater(plugin, () -> {
            if (p.isOnline()) plugin.tell(p, "You woke up in " + NAMES.get("hospital") + ". The doctors patched you up"
                    + (bill > 0 ? ": the bill was " + Money.fmt(bill) + ". You have " + Money.fmt(plugin.money.cash(p)) + "." : ", free of charge."));
        }, 20);
    }
}
