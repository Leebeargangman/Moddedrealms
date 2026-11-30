package net.moddedrealms.box;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.entity.TextDisplay;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;

/**
 * Mining machines on your plot: a Drill Rig, an Excavator and a Quarry. Place one on your plot's grass; it digs
 * away (animated) and fills up with money every 10 seconds, paid like your best mine. Right-click to collect,
 * sneak + right-click to upgrade, break it to pick it up. Your Collector empties machines too, and they keep
 * going (at half speed, up to 2 hours) while you're offline. Drawn as resource-pack models with fallbacks.
 */
final class Machines {

    enum Type {
        DRILL_RIG("Drill Rig", "drill_rig", Material.LIGHTNING_ROD, 6, 30),
        EXCAVATOR("Excavator", "excavator", Material.PISTON, 14, 120),
        QUARRY("Quarry", "quarry", Material.CONDUIT, 24, 500);

        final String label, model;
        final Material icon;
        final int rank;
        final double mult;

        Type(String label, String model, Material icon, int rank, double mult) {
            this.label = label;
            this.model = model;
            this.icon = icon;
            this.rank = rank;
            this.mult = mult;
        }
    }

    private final BoxPlugin plugin;
    final NamespacedKey itemKey;
    private final Map<UUID, Map<Profile.Machine, Object[]>> live = new HashMap<>(); // {Models.Instance, TextDisplay}
    private int tick;

    Machines(BoxPlugin plugin) {
        this.plugin = plugin;
        itemKey = new NamespacedKey(plugin, "machine");
    }

    static Type type(String s) {
        try {
            return Type.valueOf(s);
        } catch (RuntimeException e) {
            return Type.DRILL_RIG;
        }
    }

    int max(Profile p) {
        return p.rank < Type.DRILL_RIG.rank ? 0 : Math.min(4, 1 + p.rank / 8);
    }

    double cost(Type t) {
        return plugin.econ.rankCost(t.rank) * 1.5;
    }

    double rate(Profile p, Profile.Machine m) {
        Mines.Mine best = plugin.mines.best(p.rank);
        return plugin.econ.blockValue(best.n) * type(m.type).mult * (1 + 0.25 * (m.level - 1)) * plugin.econ.sellMult(p);
    }

    double upgradeCost(Profile.Machine m) {
        return cost(type(m.type)) * 0.6 * m.level;
    }

    ItemStack item(Type t) {
        ItemStack it = new ItemStack(t.icon);
        it.editMeta(m -> {
            m.displayName(Component.text(t.label, NamedTextColor.GOLD, TextDecoration.BOLD).decoration(TextDecoration.ITALIC, false));
            m.lore(List.of(Component.text("A mining machine for your plot", NamedTextColor.GRAY).decoration(TextDecoration.ITALIC, false),
                    Component.text("Right-click the grass of your plot to place it", NamedTextColor.DARK_GRAY).decoration(TextDecoration.ITALIC, false)));
            m.getPersistentDataContainer().set(itemKey, PersistentDataType.STRING, t.name());
            m.setEnchantmentGlintOverride(true);
        });
        return it;
    }

    Type itemType(ItemStack it) {
        if (it == null || !it.hasItemMeta()) return null;
        String s = it.getItemMeta().getPersistentDataContainer().get(itemKey, PersistentDataType.STRING);
        return s == null ? null : type(s);
    }

    /** Right-click with a machine item on a block. */
    boolean place(Player pl, ItemStack hand, Block clicked) {
        Type t = itemType(hand);
        if (t == null) return false;
        Profile p = plugin.profiles.get(pl);
        Block at = clicked.getRelative(0, 1, 0);
        if (clicked.getWorld() != plugin.world || p.plot < 0 || Plots.plotAt(at.getX(), at.getZ()) != p.plot || !Plots.inGenArea(p.plot, at.getX(), at.getZ())
                || at.getY() != BoxPlugin.GROUND + 1 || !at.getType().isAir()) {
            plugin.deny(pl, "Place machines on the grass of your own plot - /plot");
            return true;
        }
        if (p.machines.size() >= max(p)) {
            plugin.deny(pl, "You can have " + max(p) + " machines at your rank");
            return true;
        }
        for (Profile.Machine o : p.machines)
            if (Math.abs(o.x - at.getX()) < 3 && Math.abs(o.z - at.getZ()) < 3) {
                plugin.deny(pl, "Too close to your other machine");
                return true;
            }
        float yaw = Math.round(pl.getLocation().getYaw() / 90f) * 90f + 180;
        Profile.Machine m = new Profile.Machine(at.getX(), at.getY(), at.getZ(), t.name(), 1, 0, yaw);
        p.machines.add(m);
        at.setType(Material.BARRIER, false); // what you click and bump into
        ItemStack held = pl.getInventory().getItemInMainHand(); // the real stack (the event's item is a copy)
        held.setAmount(held.getAmount() - 1);
        pl.getInventory().setItemInMainHand(held.getAmount() <= 0 ? null : held);
        show(pl, p, m);
        pl.playSound(at.getLocation(), Sound.BLOCK_ANVIL_PLACE, 0.8f, 1.2f);
        pl.sendActionBar(Component.text(t.label + " placed! Right-click to collect, sneak + right-click to upgrade", NamedTextColor.GREEN));
        return true;
    }

    private void show(Player pl, Profile p, Profile.Machine m) {
        World w = plugin.world;
        Block b = w.getBlockAt(m.x, m.y, m.z);
        if (b.getType() != Material.BARRIER) b.setType(Material.BARRIER, false);
        Location origin = new Location(w, m.x + 0.5, m.y, m.z + 0.5, m.yaw, 0);
        Models.Instance in = plugin.models.spawn(type(m.type).model, origin, false);
        TextDisplay label = plugin.spawn.label(origin.clone().add(0, 3.7, 0), Component.empty(), 0.9f);
        live.computeIfAbsent(p.id, k -> new HashMap<>()).put(m, new Object[]{in, label});
        relabel(p, m);
    }

    private void relabel(Profile p, Profile.Machine m) {
        Map<Profile.Machine, Object[]> l = live.get(p.id);
        Object[] o = l == null ? null : l.get(m);
        if (o == null || !((TextDisplay) o[1]).isValid()) return;
        ((TextDisplay) o[1]).text(Component.text(type(m.type).label + " Lv " + m.level, NamedTextColor.GOLD, TextDecoration.BOLD).appendNewline()
                .append(Component.text(Econ.money(m.stored), NamedTextColor.GREEN)).appendNewline()
                .append(Component.text("Click to collect", NamedTextColor.GRAY)));
    }

    void online(Player pl, Profile p) {
        offline(p);
        for (Profile.Machine m : p.machines) show(pl, p, m);
    }

    void offline(Profile p) {
        Map<Profile.Machine, Object[]> l = live.remove(p.id);
        if (l == null) return;
        for (Object[] o : l.values()) {
            plugin.models.remove((Models.Instance) o[0]);
            ((TextDisplay) o[1]).remove();
        }
    }

    /** Every tick. */
    void tick() {
        tick++;
        if (tick % 2 == 0)
            for (Map<Profile.Machine, Object[]> l : live.values()) for (Object[] o : l.values()) plugin.models.animate((Models.Instance) o[0], 2);
        if (tick % 200 != 0) return;
        for (Player pl : plugin.world.getPlayers()) {
            Profile p = plugin.profiles.get(pl);
            for (Profile.Machine m : p.machines) {
                double r = rate(p, m);
                m.stored = Math.min(m.stored + r, r * 720);
                relabel(p, m);
                plugin.world.spawnParticle(Particle.BLOCK, m.x + 0.5, m.y + 0.3, m.z + 0.5, 12, 0.6, 0.2, 0.6,
                        plugin.mines.best(p.rank).blocks[0].createBlockData());
            }
        }
    }

    /** Right-click a machine: collect (or upgrade when sneaking). True if it was a machine. */
    boolean click(Player pl, Block b) {
        Profile p = plugin.profiles.get(pl);
        Profile.Machine m = p.machineAt(b.getX(), b.getY(), b.getZ());
        if (m == null) return b.getType() == Material.BARRIER && Plots.plotAt(b.getX(), b.getZ()) >= 0;
        if (pl.isSneaking()) {
            if (m.level >= 10) {
                plugin.deny(pl, "That machine is maxed out");
                return true;
            }
            double cost = upgradeCost(m);
            if (!p.take(cost)) {
                plugin.deny(pl, "Upgrade costs " + Econ.money(cost) + " (you need " + Econ.money(cost - p.balance) + " more)");
                return true;
            }
            m.level++;
            pl.playSound(pl.getLocation(), Sound.BLOCK_ANVIL_USE, 0.6f, 1.4f);
            pl.sendActionBar(Component.text(type(m.type).label + " is now level " + m.level, NamedTextColor.GOLD));
        } else collect(pl, p, m);
        relabel(p, m);
        return true;
    }

    void collect(Player pl, Profile p, Profile.Machine m) {
        if (m.stored <= 0) return;
        double v = m.stored;
        m.stored = 0;
        plugin.bank.income(p, v);
        relabel(p, m);
        if (pl != null) {
            pl.playSound(pl.getLocation(), Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 0.8f, 1.2f);
            pl.sendActionBar(Component.text("+" + Econ.money(v), NamedTextColor.GREEN));
        }
    }

    /** The owner broke their machine: back into their inventory. */
    boolean pickUp(Player pl, Block b) {
        Profile p = plugin.profiles.get(pl);
        Profile.Machine m = p.machineAt(b.getX(), b.getY(), b.getZ());
        if (m == null) return false;
        collect(pl, p, m);
        Map<Profile.Machine, Object[]> l = live.get(p.id);
        Object[] o = l == null ? null : l.remove(m);
        if (o != null) {
            plugin.models.remove((Models.Instance) o[0]);
            ((TextDisplay) o[1]).remove();
        }
        p.machines.remove(m);
        b.setType(Material.AIR, false);
        ItemStack it = item(type(m.type));
        for (ItemStack left : pl.getInventory().addItem(it).values()) pl.getWorld().dropItemNaturally(pl.getLocation(), left);
        pl.sendActionBar(Component.text("Picked up your " + type(m.type).label + " (its level resets)", NamedTextColor.YELLOW));
        return true;
    }

    /** Collector workers empty machines too. */
    double collectAll(Profile p) {
        double sum = 0;
        for (Profile.Machine m : p.machines) {
            sum += m.stored;
            m.stored = 0;
            relabel(p, m);
        }
        return sum;
    }

    /** Offline share, like gens. */
    double offline(Profile p, double minutes, double share) {
        double sum = 0;
        for (Profile.Machine m : p.machines) {
            double r = rate(p, m);
            double before = m.stored;
            m.stored = Math.min(r * 720, m.stored + r * 6 * minutes * share);
            sum += m.stored - before;
        }
        return sum;
    }

    void shutdown() {
        for (UUID id : new ArrayList<>(live.keySet())) {
            Profile p = null;
            for (Profile x : plugin.profiles.all()) if (x.id.equals(id)) p = x;
            if (p != null) offline(p);
        }
    }
}
