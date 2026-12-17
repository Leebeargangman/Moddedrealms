package net.moddedrealms.city;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Material;
import org.bukkit.SoundCategory;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;

/**
 * Phone 2 (1.19): the upgraded phone, sold at the car dealer. With it, the GPS bar gives turn-by-turn directions on the
 * roads ("turn left in 40 m onto Harbour Road", with an arrow from the realmcity:gps font) instead of a straight-line
 * arrow, and pings before each turn. The way is the quickest by road (Roads.Graph.route), worked out again when you
 * leave it.
 */
final class Navigation {

    static final String PHONE2 = "phone2";
    // the realmcity:gps glyphs: straight, left, right, slight left, slight right, U-turn, arrive
    static final char STRAIGHT = (char) 0xE100, LEFT = (char) 0xE101, RIGHT = (char) 0xE102, SLIGHT_LEFT = (char) 0xE103, SLIGHT_RIGHT = (char) 0xE104, UTURN = (char) 0xE105, ARRIVE = (char) 0xE106;

    static final class Way {
        CityPlan.Target target;
        List<Roads.Lane> lanes = new ArrayList<>(); // from the lane they are on to the one by the target
        int at;
        int pinged = -1; // the junction last pinged for
    }

    private final CityPlugin plugin;
    private final Map<UUID, Way> ways = new HashMap<>();

    Navigation(CityPlugin plugin) {
        this.plugin = plugin;
    }

    long price() {
        return plugin.getConfig().getLong("phone2.price", 1500);
    }

    // ---------------------------------------------------------------------------------------------- the phone

    boolean has(Player p) {
        for (ItemStack it : p.getInventory().getContents())
            if (plugin.phone.isPhone(it) && PHONE2.equals(it.getItemMeta().getPersistentDataContainer().get(plugin.kKind, PersistentDataType.STRING))) return true;
        return false;
    }

    ItemStack item() {
        ItemStack it = plugin.phone.item();
        it.editMeta(m -> {
            m.itemName(Component.text("Phone 2", NamedTextColor.AQUA));
            m.setItemModel(new org.bukkit.NamespacedKey("realmcity", PHONE2));
            m.lore(List.of(Phone.plain("Right-click: jobs, bank, GPS, cars, taxis", NamedTextColor.GRAY),
                    Phone.plain("Turn-by-turn directions on the GPS", NamedTextColor.GRAY)));
            m.getPersistentDataContainer().set(plugin.kKind, PersistentDataType.STRING, PHONE2);
        });
        return it;
    }

    /** Buys the upgrade: the old phone is swapped for the new one. */
    void buy(Player p) {
        p.closeInventory();
        if (has(p)) {
            plugin.deny(p, "You already have Phone 2.");
            return;
        }
        if (!plugin.money.take(p, price())) {
            plugin.deny(p, "Phone 2 is " + Money.fmt(price()) + " and you have " + Money.fmt(plugin.money.cash(p)) + ".");
            return;
        }
        ItemStack[] inv = p.getInventory().getContents();
        boolean swapped = false;
        for (int i = 0; i < inv.length && !swapped; i++)
            if (plugin.phone.isPhone(inv[i])) {
                p.getInventory().setItem(i, item());
                swapped = true;
            }
        if (!swapped) p.getInventory().addItem(item());
        p.playSound(p, org.bukkit.Sound.ENTITY_EXPERIENCE_ORB_PICKUP, SoundCategory.PLAYERS, 0.6f, 1.4f);
        plugin.tell(p, "Phone 2 bought for " + Money.fmt(price()) + ". Set the GPS (phone, GPS) and the bar at the top gives you directions road by road.");
        plugin.getLogger().info(p.getName() + " bought Phone 2");
    }

    ItemStack icon(Player p) {
        ItemStack it = Phone.icon(Material.ECHO_SHARD, has(p) ? "Phone 2" : "Phone 2   " + Money.fmt(price()), NamedTextColor.AQUA,
                "Turn-by-turn GPS: \"turn left in 40 m\",", "on the roads, with a ping before each turn.",
                has(p) ? "You have it. Set a place: phone, GPS." : "Click to buy (the old phone is traded in).");
        it.editMeta(m -> m.setItemModel(new org.bukkit.NamespacedKey("realmcity", PHONE2)));
        return it;
    }

    // ---------------------------------------------------------------------------------------------- directions

    /** The GPS bar's directions to `t`, or null (no Phone 2, or off the roads: the plain arrow then). Every 10 ticks. */
    Component bar(Player p, CityPlan.Target t) {
        if (t == null || !has(p)) {
            ways.remove(p.getUniqueId());
            return null;
        }
        World w = p.getWorld();
        Roads.Graph g = plugin.roads.graphIfAny(w);
        if (g == null) return null;
        Car c = plugin.jobs.riding(p);
        double x = c != null ? c.x : p.getX(), z = c != null ? c.z : p.getZ();
        float yaw = c != null ? c.yaw : p.getYaw();
        double left = Math.hypot(t.x() - x, t.z() - z);
        if (left < 15) return Component.textOfChildren(glyph(ARRIVE), Component.text(" " + t.label() + "  (here)", NamedTextColor.WHITE));
        Roads.Lane on = plugin.traffic.laneNear(g, x, z, yaw, 10);
        if (on == null) return null;
        Way way = ways.get(p.getUniqueId());
        int idx = way == null || !t.equals(way.target) ? -1 : way.lanes.indexOf(on);
        if (idx < 0) { // new, or off the way: work it out again
            Roads.Lane goal = g.kerbLane(t.x(), t.z(), 60);
            if (goal == null) return null;
            List<Roads.Lane> route = on == goal ? List.of() : g.route(on, goal);
            if (route == null) return null;
            way = new Way();
            way.target = t;
            way.lanes.add(on);
            way.lanes.addAll(route);
            ways.put(p.getUniqueId(), way);
            idx = 0;
        }
        way.at = idx;
        // the first junction or bend on the way where they must turn
        double dist = Math.max(0, 1 - on.progress(x, z)) * on.length;
        Roads.Lane prev = on;
        for (int i = idx + 1; i < way.lanes.size(); i++) {
            Roads.Lane l = way.lanes.get(i);
            double dot = prev.dx * l.dx + prev.dz * l.dz, cross = prev.dx * l.dz - prev.dz * l.dx; // cross > 0: to the right
            double turn = Math.toDegrees(Math.acos(Math.max(-1, Math.min(1, dot))));
            boolean junction = g.degree(prev.to.id) >= 3;
            if (turn > 150 || junction && turn > 20 || turn > 50) {
                char gl = turn > 150 ? UTURN : turn < 50 ? (cross > 0 ? SLIGHT_RIGHT : SLIGHT_LEFT) : cross > 0 ? RIGHT : LEFT;
                String what = turn > 150 ? "Turn round" : turn < 50 ? (cross > 0 ? "Bear right" : "Bear left") : cross > 0 ? "Turn right" : "Turn left";
                CityPlan.Street st = plugin.city.streetAt((l.ax + l.bx) / 2, (l.az + l.bz) / 2);
                if (dist < 45 && way.pinged != prev.to.id) {
                    way.pinged = prev.to.id;
                    p.playSound(p, "realmcity:gps.turn", SoundCategory.NEUTRAL, 1f, 1f);
                }
                return Component.textOfChildren(glyph(gl), Component.text(" " + what + (dist < 8 ? " now" : " in " + round(dist) + " m")
                        + (st != null ? " onto " + st.name : ""), NamedTextColor.WHITE),
                        Component.text("   |   " + t.label() + " " + round(left) + " m", NamedTextColor.GRAY));
            }
            dist += l.length;
            prev = l;
        }
        return Component.textOfChildren(glyph(dist < 40 ? ARRIVE : STRAIGHT),
                Component.text(dist < 40 ? " " + t.label() + " ahead" : " Straight on for " + round(dist) + " m", NamedTextColor.WHITE),
                Component.text("   |   " + t.label() + " " + round(left) + " m", NamedTextColor.GRAY));
    }

    private static long round(double m) {
        return m < 100 ? Math.round(m / 5) * 5 : Math.round(m / 10) * 10;
    }

    private static Component glyph(char c) {
        return Component.text(String.valueOf(c), NamedTextColor.AQUA).font(Key.key("realmcity", "gps"));
    }

    void forget(UUID id) {
        ways.remove(id);
    }
}
