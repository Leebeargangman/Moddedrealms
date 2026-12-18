package net.moddedrealms.city;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Sound;
import org.bukkit.SoundCategory;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;

/**
 * Car theft (1.17). Sneak and click a door of someone else's locked car: an old banger's lock is forced by hand
 * (6 s); anything newer needs the hacking device from the gun dealer (4 s, a few uses). Stay crouched by the door
 * until it gives. Bare hands leave prints on the car and at the scene (Fingerprints). The owner is told and can
 * report it stolen (phone, My car, or /car report): from then on whoever drives it is wanted. When the thief is
 * caught the car goes back to the owner (the impound lot, no fine). The police smashing a locked car's window to
 * pull someone out is Police (police.window-seconds).
 */
final class Theft {

    static final String DEVICE = "hacking_device";

    private static final class Job {
        Car car;
        int start, length;
        boolean hack;
    }

    private final CityPlugin plugin;
    private final Map<UUID, Job> jobs = new HashMap<>();
    private final NamespacedKey kUses;

    Theft(CityPlugin plugin) {
        this.plugin = plugin;
        kUses = new NamespacedKey(plugin, "uses");
    }

    private double cfg(String k, double d) {
        return plugin.getConfig().getDouble("theft." + k, d);
    }

    boolean enabled() {
        return plugin.getConfig().getBoolean("theft.enabled", true) && plugin.police.enabled();
    }

    /** An old car: its lock can be forced by hand. */
    static boolean old(Car c) {
        return "old".equals(c.model);
    }

    // ---------------------------------------------------------------------------------------------- the device

    long price() {
        return Math.round(cfg("device-price", 3000));
    }

    int uses() {
        return (int) cfg("device-uses", 3);
    }

    ItemStack device(int uses) {
        ItemStack it = Phone.icon(Material.PAPER, "Hacking device", NamedTextColor.AQUA,
                "Hold it, sneak and click a locked", "car's door to unlock it.", "Uses left: " + uses);
        it.editMeta(m -> {
            m.setItemModel(new NamespacedKey("realmcity", DEVICE));
            m.setMaxStackSize(1);
            m.getPersistentDataContainer().set(plugin.kKind, PersistentDataType.STRING, DEVICE);
            m.getPersistentDataContainer().set(kUses, PersistentDataType.INTEGER, uses);
        });
        return it;
    }

    boolean isDevice(ItemStack it) {
        return it != null && it.hasItemMeta() && DEVICE.equals(it.getPersistentDataContainer().get(plugin.kKind, PersistentDataType.STRING));
    }

    void buy(Player p) {
        Location shop = plugin.services.get("guns");
        if (shop == null || shop.getWorld() != p.getWorld() || shop.distance(p.getLocation()) > 12) {
            plugin.deny(p, shop == null ? "No dealer has been marked yet." : "The hacking device is sold in person at the gun dealer. Check GPS.");
            return;
        }
        if (p.getInventory().firstEmpty() < 0) {
            plugin.deny(p, "Make room for it first.");
            return;
        }
        if (!plugin.money.take(p, price())) {
            plugin.deny(p, "The hacking device costs " + Money.fmt(price()) + ".");
            return;
        }
        p.getInventory().addItem(device(uses()));
        plugin.tell(p, "Bought a hacking device for " + Money.fmt(price()) + " (" + uses() + " uses). Hold it, sneak and click a locked car's door.");
    }

    /** One use of the device in their main hand; it falls apart after the last. */
    private void useDevice(Player p) {
        ItemStack it = p.getInventory().getItemInMainHand();
        if (!isDevice(it)) return;
        int left = it.getPersistentDataContainer().getOrDefault(kUses, PersistentDataType.INTEGER, 1) - 1;
        if (left <= 0) {
            p.getInventory().setItemInMainHand(null);
            p.playSound(p, Sound.ENTITY_ITEM_BREAK, SoundCategory.PLAYERS, 0.8f, 1f);
            plugin.tell(p, "The hacking device burnt out.");
        } else p.getInventory().setItemInMainHand(device(left));
    }

    // ---------------------------------------------------------------------------------------------- breaking in

    /** Cars.enter: someone sneaking clicked a door of a locked car that isn't theirs. True if this dealt with it. */
    boolean breakIn(Player p, Car c) {
        if (!enabled() || !p.isSneaking()) return false;
        if (c.npc || c.owner == null || c.service != null || c.work || c.rental) {
            plugin.deny(p, "You can't break into that one.");
            return true;
        }
        boolean device = isDevice(p.getInventory().getItemInMainHand());
        if (!old(c) && !device) {
            plugin.deny(p, "This " + c.lay(plugin.catalog).name.toLowerCase() + " is too new to force open by hand. It'd take a hacking device.");
            return true;
        }
        if (jobs.containsKey(p.getUniqueId())) return true;
        Job j = new Job();
        j.car = c;
        j.hack = device;
        j.start = plugin.ticks();
        j.length = (int) (20 * (device ? cfg("hack-seconds", 4) : cfg("force-seconds", 6)));
        jobs.put(p.getUniqueId(), j);
        p.sendActionBar(Component.text(device ? "Hacking the lock... stay crouched" : "Forcing the lock... stay crouched", NamedTextColor.GOLD));
        return true;
    }

    /** Every 5 ticks: break-ins in progress. */
    void tick(int now) {
        for (var it = jobs.entrySet().iterator(); it.hasNext(); ) {
            var e = it.next();
            Player p = plugin.getServer().getPlayer(e.getKey());
            Job j = e.getValue();
            Car c = j.car;
            boolean ok = p != null && p.isSneaking() && c.spawned() && c.locked && !plugin.police.isHeld(p) && plugin.cars.cars.get(c.id) == c
                    && p.getWorld() == c.bukkitWorld(plugin) && Math.hypot(p.getX() - c.x, p.getZ() - c.z) < c.halfLength(plugin.catalog) + 2.5
                    && (!j.hack || isDevice(p.getInventory().getItemInMainHand()));
            if (!ok) {
                it.remove();
                if (p != null && c.locked) p.sendActionBar(Component.text("You stopped", NamedTextColor.GRAY));
                continue;
            }
            double done = (now - j.start) / (double) j.length;
            if (done < 1) {
                int bars = (int) (done * 10);
                p.sendActionBar(Component.text((j.hack ? "Hacking " : "Forcing the lock ") + "[" + "|".repeat(bars) + " ".repeat(10 - bars) + "]", NamedTextColor.GOLD));
                if (j.hack) p.getWorld().playSound(p.getLocation(), Sound.BLOCK_NOTE_BLOCK_BIT, SoundCategory.PLAYERS, 0.4f, 1.2f + (float) done);
                else if ((now / 5) % 2 == 0) p.getWorld().playSound(p.getLocation(), Sound.BLOCK_IRON_TRAPDOOR_CLOSE, SoundCategory.PLAYERS, 0.5f, 1.4f);
                continue;
            }
            it.remove();
            stolen(p, c, j.hack);
        }
    }

    private void stolen(Player p, Car c, boolean hack) {
        c.locked = false;
        if (!p.getUniqueId().toString().equals(c.owner)) c.stolenBy = p.getUniqueId().toString();
        plugin.cars.markDirty();
        if (hack) useDevice(p);
        c.sound(plugin, "car.lock", 0.9f, 1.15f);
        String what = c.lay(plugin.catalog).name.toLowerCase();
        p.sendActionBar(Component.text("Unlocked!", NamedTextColor.GREEN));
        plugin.prints.scene(p, "stealing a car", "a " + c.colour + " " + what + " at " + (int) c.x + " " + (int) c.z);
        Player o = owner(c);
        if (o != null && o != p) plugin.deny(o, "Someone broke into your " + what + " at " + (int) c.x + " " + (int) c.z
                + "! Report it stolen (phone, My car, or /car report) and the police go after whoever drives it.");
        plugin.getLogger().info("Break-in: " + p.getName() + " opened car " + c.id + " of " + c.owner + (hack ? " (hacked)" : " (forced)"));
    }

    private Player owner(Car c) {
        try {
            return c.owner == null ? null : plugin.getServer().getPlayer(UUID.fromString(c.owner));
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    /** Cars.enter: someone took the driver's seat. The owner back in their car ends it; a thief in a car reported
     *  stolen is wanted. */
    void driving(Player p, Car c) {
        if (p.getUniqueId().toString().equals(c.owner)) {
            if (c.stolenBy != null) {
                c.stolenBy = null;
                c.reported = false;
                plugin.cars.markDirty();
            }
            return;
        }
        if (c.reported) {
            c.stolenBy = p.getUniqueId().toString();
            plugin.police.offence(p, "stealing a car", 2, true);
        }
    }

    /** /car report (phone, My car): the owner reports a car that was broken into. */
    void report(Player owner) {
        Car c = null;
        for (Car x : plugin.cars.ownedBy(owner)) if (x.stolenBy != null) c = x;
        if (c == null) {
            plugin.deny(owner, "None of your cars has been broken into.");
            return;
        }
        if (c.reported) {
            plugin.tell(owner, "You already reported it. The police are on the lookout.");
            return;
        }
        c.reported = true;
        plugin.insurance.reported(c);
        plugin.cars.markDirty();
        if (c.rider(0) instanceof Player thief && thief != owner) {
            c.stolenBy = thief.getUniqueId().toString();
            plugin.police.offence(thief, "stealing a car", 2, true);
        }
        plugin.tell(owner, "Reported stolen. Whoever drives it is wanted; when they're caught your car is brought "
                + (plugin.services.get("impound") != null ? "to the impound lot (no fine)." : "back to you.")
                + (plugin.insurance.comprehensive(c) ? " If it isn't found in " + Math.round(plugin.getConfig().getDouble("insurance.theft-payout-minutes", 30))
                        + " minutes, your insurance pays out." : ""));
        plugin.getLogger().info("Reported stolen: car " + c.id + " of " + owner.getName());
    }

    /** Police.hold: the thief was caught: the cars they broke into go back to their owners. */
    void arrested(Player p) {
        String id = p.getUniqueId().toString();
        for (Car c : new ArrayList<>(plugin.cars.cars.values())) {
            if (!id.equals(c.stolenBy)) continue;
            c.stolenBy = null;
            c.reported = false;
            c.locked = true;
            plugin.cars.markDirty();
            Location lot = plugin.services.get("impound");
            if (lot != null && !c.occupied() && c.impoundFine == 0) plugin.getServer().getScheduler().runTaskLater(plugin, () -> {
                if (!c.occupied()) plugin.cars.moveTo(c, lot);
            }, 60);
            Player o = owner(c);
            if (o != null) plugin.tell(o, "The police caught the thief who took your " + c.lay(plugin.catalog).name.toLowerCase() + ". "
                    + (lot != null ? "Pick it up at the impound lot (no fine)." : "It's locked where they left it."));
        }
    }

    /** For /car list and the phone. */
    List<String> notes(Car c) {
        List<String> out = new ArrayList<>();
        if (c.stolenBy != null) out.add(c.reported ? "Reported stolen" : "Broken into! Report it: /car report");
        return out;
    }
}
