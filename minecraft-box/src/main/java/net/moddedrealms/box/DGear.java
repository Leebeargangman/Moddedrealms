package net.moddedrealms.box;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.util.Vector;

/**
 * Depthforged gear: only found in Rifts (the procedural dungeons), better the deeper you go. Rare from floor 1,
 * Epic from floor 3, Legendary from floor 6.
 */
final class DGear {

    enum Type {
        ABYSSAL_BLADE("Abyssal Blade", Material.NETHERITE_SWORD, "Hits dungeon mobs and bosses %s harder, heals you a little"),
        DEPTH_HELMET("Depthforged Helmet", Material.NETHERITE_HELMET, "Takes %s off dungeon damage; full set: see in the dark"),
        DEPTH_CHEST("Depthforged Chestplate", Material.NETHERITE_CHESTPLATE, "Takes %s off dungeon damage"),
        DEPTH_LEGS("Depthforged Leggings", Material.NETHERITE_LEGGINGS, "Takes %s off dungeon damage"),
        DEPTH_BOOTS("Depthforged Boots", Material.NETHERITE_BOOTS, "Takes %s off dungeon damage"),
        RUNIC_PICKAXE("Runic Pickaxe", Material.NETHERITE_PICKAXE, "Box mines pay %s more"),
        GRAPPLE("Grappling Hook", Material.FISHING_ROD, "Cast and reel in to pull yourself to the hook"),
        RELIC("Relic of Return", Material.TOTEM_OF_UNDYING, "In your inventory: gets you up when you're downed in the dungeon"),
        LANTERN("Lantern of the Deep", Material.SOUL_LANTERN, "In your off hand: see in the dark, dungeon mobs near you glow");

        final String label, what;
        final Material material;

        Type(String label, Material material, String what) {
            this.label = label;
            this.material = material;
            this.what = what;
        }
    }

    private final BoxPlugin plugin;
    final NamespacedKey key;
    private final Map<UUID, Long> relicReady = new HashMap<>();
    private final Map<UUID, Long> grappleReady = new HashMap<>();

    DGear(BoxPlugin plugin) {
        this.plugin = plugin;
        key = new NamespacedKey(plugin, "dgear");
    }

    static double power(Power.Rarity r) {
        return switch (r) {
            case EPIC -> 2;
            case LEGENDARY, MYTHICAL -> 3;
            default -> 1;
        };
    }

    ItemStack make(Type t, Power.Rarity r) {
        ItemStack it = new ItemStack(t.material);
        double pw = power(r);
        String amount = switch (t) {
            case ABYSSAL_BLADE -> Math.round((0.2 + 0.2 * pw) * 100) + "%";
            case DEPTH_HELMET, DEPTH_CHEST, DEPTH_LEGS, DEPTH_BOOTS -> Math.round((0.02 + 0.02 * pw) * 100) + "%";
            case RUNIC_PICKAXE -> Math.round((0.1 + 0.15 * pw) * 100) + "%";
            default -> "";
        };
        it.editMeta(m -> {
            m.displayName(Component.text(t.label, r.color, TextDecoration.BOLD).decoration(TextDecoration.ITALIC, false));
            m.lore(List.of(Component.text(r.label + " Depthforged gear", r.color).decoration(TextDecoration.ITALIC, false),
                    Component.text(t.what.formatted(amount), NamedTextColor.GRAY).decoration(TextDecoration.ITALIC, false),
                    Component.text("Only found in Rifts", NamedTextColor.DARK_PURPLE).decoration(TextDecoration.ITALIC, false)));
            m.setUnbreakable(true);
            m.setEnchantmentGlintOverride(true);
            if (t == Type.RUNIC_PICKAXE) m.addEnchant(Enchantment.EFFICIENCY, 10, true);
            if (t == Type.ABYSSAL_BLADE) m.addEnchant(Enchantment.SHARPNESS, (int) (2 + pw), true);
            if (t.name().startsWith("DEPTH")) m.addEnchant(Enchantment.PROTECTION, (int) (1 + pw), true);
            m.getPersistentDataContainer().set(key, PersistentDataType.STRING, t.name() + ":" + r.name());
        });
        return it;
    }

    /** The gear type and rarity of an item, or null. */
    Object[] of(ItemStack it) {
        if (it == null || !it.hasItemMeta()) return null;
        String s = it.getItemMeta().getPersistentDataContainer().get(key, PersistentDataType.STRING);
        if (s == null) return null;
        String[] p = s.split(":");
        try {
            return new Object[]{Type.valueOf(p[0]), Power.Rarity.valueOf(p[1])};
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    ItemStack random(int floor) {
        Power.Rarity r = floor >= 6 && ThreadLocalRandom.current().nextDouble() < 0.4 ? Power.Rarity.LEGENDARY
                : floor >= 3 && ThreadLocalRandom.current().nextDouble() < 0.5 ? Power.Rarity.EPIC : Power.Rarity.RARE;
        Type[] all = Type.values();
        return make(all[ThreadLocalRandom.current().nextInt(all.length)], r);
    }

    /** How much harder an Abyssal Blade hits in the dungeon (1 for anything else). */
    double bladeMult(ItemStack it) {
        Object[] g = of(it);
        return g == null || g[0] != Type.ABYSSAL_BLADE ? 1 : 1.2 + 0.2 * power((Power.Rarity) g[1]);
    }

    /** Extra melee damage multiplier against a dungeon mob/boss, and the heal. */
    double blade(Player p, double damage) {
        Object[] g = of(p.getInventory().getItemInMainHand());
        if (g == null || g[0] != Type.ABYSSAL_BLADE) return damage;
        double out = damage * (1.2 + 0.2 * power((Power.Rarity) g[1]));
        p.setHealth(Math.min(p.getAttribute(org.bukkit.attribute.Attribute.MAX_HEALTH).getValue(), p.getHealth() + out * 0.1));
        return out;
    }

    /** Dungeon damage taken, after the Depthforged armour. */
    double armour(Player p, double damage) {
        double cut = 0;
        int pieces = 0;
        for (ItemStack it : p.getInventory().getArmorContents()) {
            Object[] g = of(it);
            if (g == null || !((Type) g[0]).name().startsWith("DEPTH")) continue;
            cut += 0.02 + 0.02 * power((Power.Rarity) g[1]);
            pieces++;
        }
        return damage * (1 - Math.min(0.5, cut));
    }

    double pickaxe(Player p) {
        Object[] g = of(p.getInventory().getItemInMainHand());
        return g != null && g[0] == Type.RUNIC_PICKAXE ? 1.1 + 0.15 * power((Power.Rarity) g[1]) : 1;
    }

    /** Every second, for players in the dungeon: set bonus and lantern. */
    void second(Player p) {
        int pieces = 0;
        for (ItemStack it : p.getInventory().getArmorContents()) {
            Object[] g = of(it);
            if (g != null && ((Type) g[0]).name().startsWith("DEPTH")) pieces++;
        }
        Object[] off = of(p.getInventory().getItemInOffHand());
        boolean lantern = off != null && off[0] == Type.LANTERN;
        if (pieces >= 4 || lantern) p.addPotionEffect(new PotionEffect(PotionEffectType.NIGHT_VISION, 400, 0, true, false, false));
        if (lantern) for (var e : p.getNearbyEntities(14, 8, 14)) if (plugin.dungeon.isMob(e) && e instanceof org.bukkit.entity.LivingEntity le)
            le.addPotionEffect(new PotionEffect(PotionEffectType.GLOWING, 40, 0, true, false, false));
    }

    /** Downed in the dungeon with a Relic: up again after 3 s (then it rests a while). */
    boolean relic(Player p) {
        for (ItemStack it : p.getInventory().getContents()) {
            Object[] g = of(it);
            if (g == null || g[0] != Type.RELIC) continue;
            long now = System.currentTimeMillis();
            if (relicReady.getOrDefault(p.getUniqueId(), 0L) > now) return false;
            relicReady.put(p.getUniqueId(), now + (long) (600_000 / power((Power.Rarity) g[1])));
            return true;
        }
        return false;
    }

    /** The grappling hook landed / was reeled in: pull the player to it. */
    void grapple(Player p, org.bukkit.entity.FishHook hook) {
        Object[] g = of(p.getInventory().getItemInMainHand());
        if (g == null || g[0] != Type.GRAPPLE) return;
        long now = System.currentTimeMillis();
        if (grappleReady.getOrDefault(p.getUniqueId(), 0L) > now) return;
        grappleReady.put(p.getUniqueId(), now + 1500);
        Vector to = hook.getLocation().toVector().subtract(p.getLocation().toVector());
        double d = to.length();
        if (d < 2) return;
        plugin.antiCheat.exempt(p, 3000);
        p.setVelocity(to.normalize().multiply(Math.min(2.4, 0.5 + d * 0.12)).setY(Math.min(1.2, 0.3 + to.getY() * 0.08)));
        p.getWorld().playSound(p.getLocation(), org.bukkit.Sound.ENTITY_FISHING_BOBBER_RETRIEVE, 1, 0.6f);
    }
}
