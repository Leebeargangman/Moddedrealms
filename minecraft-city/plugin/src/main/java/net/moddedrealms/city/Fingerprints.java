package net.moddedrealms.city;

import com.google.gson.Gson;
import com.google.gson.reflect.TypeToken;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Comparator;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.block.data.Bisected;
import org.bukkit.block.data.type.Door;
import org.bukkit.entity.Player;
import org.bukkit.event.Event;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.persistence.PersistentDataType;

/**
 * Latest touch per person per surface. Only a check or an arrest reveals the matches. A crime scene (1.17: a car
 * broken into, a robbery) is a surface named "scene|<crime>|<where>": prints there are evidence, so an arrest within
 * two hours adds that crime to the charges, and police on duty who take matching prints make the person wanted.
 */
final class Fingerprints implements Listener {
    private static final long LIFETIME = Duration.ofHours(2).toMillis();
    private final CityPlugin plugin;
    private final Path file;
    private final Gson gson = new Gson();
    private final Map<String, Map<UUID, Long>> surfaces = new HashMap<>();
    private boolean dirty;

    Fingerprints(CityPlugin plugin) {
        this.plugin = plugin;
        file = plugin.getDataFolder().toPath().resolve("fingerprints.json");
        if (Files.exists(file)) try {
            surfaces.putAll(gson.fromJson(Files.readString(file),
                    new TypeToken<Map<String, Map<UUID, Long>>>() {}.getType()));
            expire();
        } catch (Exception e) {
            plugin.getLogger().warning("Can't read fingerprints.json: " + e.getMessage());
        }
    }

    long price() {
        return Math.max(0, plugin.getConfig().getLong("fingerprints.gloves-price", 50));
    }

    void buy(Player p) {
        Location shop = plugin.services.get("guns");
        if (shop == null || shop.getWorld() != p.getWorld() || shop.distance(p.getLocation()) > 12) {
            plugin.deny(p, shop == null ? "No dealer has been marked yet." : "Visit the gun dealer to buy gloves. Check GPS.");
            return;
        }
        if (p.getInventory().firstEmpty() < 0) {
            plugin.deny(p, "Make room for the gloves first.");
            return;
        }
        if (!plugin.money.take(p, price())) {
            plugin.deny(p, "Gloves cost " + Money.fmt(price()) + ".");
            return;
        }
        var gloves = Phone.icon(Material.LEATHER, "Gloves", NamedTextColor.GOLD, "Hold in your off hand to leave no fingerprints.");
        gloves.editMeta(m -> m.getPersistentDataContainer().set(plugin.kKind, PersistentDataType.STRING, "gloves"));
        p.getInventory().addItem(gloves);
        plugin.tell(p, "Bought gloves for " + Money.fmt(price()) + ". Hold them in your off hand.");
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void door(PlayerInteractEvent event) {
        if (event.getAction() != Action.RIGHT_CLICK_BLOCK || event.useInteractedBlock() == Event.Result.DENY) return;
        Block b = event.getClickedBlock();
        if (b == null || !(b.getBlockData() instanceof Door door)) return;
        int y = b.getY() - (door.getHalf() == Bisected.Half.TOP ? 1 : 0);
        touch(event.getPlayer(), "door at " + b.getWorld().getName() + " " + b.getX() + " " + y + " " + b.getZ());
    }

    void car(Player p, Car c) {
        if (c.impoundFine == 0) touch(p, "car " + c.id);
    }

    /** Bare hands at a crime scene: evidence of that crime. */
    void scene(Player p, String crime, String where) {
        touch(p, SCENE + crime + "|" + where);
    }

    private static final String SCENE = "scene|";

    private void touch(Player p, String surface) {
        if (!plugin.police.enabled() || p.getWorld() != plugin.city.world() || plugin.police.isHeld(p)) return;
        if (gloved(p)) return;
        surfaces.computeIfAbsent(surface, k -> new HashMap<>()).put(p.getUniqueId(), System.currentTimeMillis());
        dirty = true;
    }

    boolean gloved(Player p) {
        var hand = p.getInventory().getItemInOffHand();
        return hand.getType() == Material.LEATHER && "gloves".equals(hand.getPersistentDataContainer()
                .get(plugin.kKind, PersistentDataType.STRING));
    }

    /** The crimes their prints were found at (last 2 hours), oldest first. */
    java.util.List<String> evidence(UUID id) {
        expire();
        return surfaces.entrySet().stream().filter(e -> e.getKey().startsWith(SCENE) && e.getValue().containsKey(id))
                .sorted(Comparator.comparingLong(e -> e.getValue().get(id)))
                .map(e -> e.getKey().split("\\|", 3)[1]).distinct().toList();
    }

    /** Charged: their prints at crime scenes are used up (not charged again next time). */
    private void spend(UUID id) {
        for (var e : surfaces.entrySet()) if (e.getKey().startsWith(SCENE)) dirty |= e.getValue().remove(id) != null;
    }

    private static String readable(String surface) {
        if (!surface.startsWith(SCENE)) return surface;
        String[] s = surface.split("\\|", 3);
        return s[1] + " (" + s[2] + ")";
    }

    void clear(Car c) {
        if (surfaces.remove("car " + c.id) != null) dirty = true;
    }

    void demand(Player officer, Player target) {
        if (!plugin.police.enabled() || !plugin.police.onDuty(officer) || plugin.police.isHeld(officer)) {
            plugin.deny(officer, "Only police on duty can take prints.");
            return;
        }
        if (target == null || target == officer || target.getWorld() != plugin.city.world()
                || target.getWorld() != officer.getWorld() || target.getLocation().distanceSquared(officer.getLocation()) > 16) {
            plugin.deny(officer, "Use /police prints <player> within four blocks of another player.");
            return;
        }
        plugin.tell(target, officer.getName() + " took your fingerprints.");
        plugin.tell(officer, report(target));
        // prints at a crime scene: wanted for it (once)
        if (plugin.police.isHeld(target)) return;
        for (String crime : evidence(target.getUniqueId())) {
            plugin.police.offence(target, crime + " (fingerprints)", 2, true);
            plugin.tell(officer, "Their prints put them at a crime scene: " + crime + ". They're wanted now.");
        }
        spend(target.getUniqueId());
    }

    /** Arrested: the matches are read out, and the crimes their prints were found at are returned (to be charged). */
    java.util.List<String> arrest(Player p) {
        if (!plugin.police.enabled()) return java.util.List.of();
        String report = report(p);
        plugin.tell(p, report);
        plugin.getLogger().info(report);
        for (Player officer : plugin.getServer().getOnlinePlayers())
            if (officer != p && plugin.police.onDuty(officer)) plugin.tell(officer, report);
        var crimes = evidence(p.getUniqueId());
        spend(p.getUniqueId());
        return crimes;
    }

    private String report(Player p) {
        expire();
        UUID id = p.getUniqueId();
        var matches = surfaces.entrySet().stream().filter(e -> e.getValue().containsKey(id))
                .sorted(Comparator.comparingLong(e -> -e.getValue().get(id))).toList();
        String prefix = "Fingerprint check for " + p.getName() + " (last 2 hours): ";
        if (matches.isEmpty()) return prefix + "no matches.";
        return prefix + matches.size() + " matched. Latest: " + matches.stream().limit(3)
                .map(e -> readable(e.getKey())).collect(Collectors.joining(", ")) + ".";
    }

    private void expire() {
        long cutoff = System.currentTimeMillis() - LIFETIME;
        for (var people : surfaces.values()) dirty |= people.values().removeIf(time -> time <= cutoff);
        dirty |= surfaces.entrySet().removeIf(e -> e.getValue().isEmpty()
                || (e.getKey().startsWith("car ") && !plugin.cars.cars.containsKey(e.getKey().substring(4))));
    }

    void save() {
        expire();
        if (!dirty) return;
        try {
            Files.writeString(file, gson.toJson(surfaces));
            dirty = false;
        } catch (Exception e) {
            plugin.getLogger().warning("Can't save fingerprints.json: " + e.getMessage());
        }
    }
}
