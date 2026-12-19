package net.moddedrealms.roles;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Color;
import org.bukkit.Material;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemFlag;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.inventory.meta.LeatherArmorMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;

/**
 * What each role and limited kit gets. A kit is built as a {@link Kit} first (so the Kit Room can show it), then put
 * on the player. Every kit item is unbreakable and tagged, so it can't be dropped or kept.
 */
final class Kits {

    /** Armour (head, chest, legs, feet), off hand, hotbar/inventory slots, and lasting effects. */
    static final class Kit {
        final ItemStack[] armour = new ItemStack[4];
        ItemStack offhand;
        final Map<Integer, ItemStack> slots = new LinkedHashMap<>();
        final List<PotionEffect> effects = new ArrayList<>();
        boolean glow;
    }

    private final RolesPlugin plugin;

    Kits(RolesPlugin plugin) {
        this.plugin = plugin;
    }

    static Component plain(String s, TextColor c) {
        return Component.text(s, c).decoration(TextDecoration.ITALIC, false);
    }

    ItemStack item(Material m, int amount, Component name, List<Component> lore, String tag) {
        ItemStack it = new ItemStack(m, amount);
        it.editMeta(meta -> {
            if (name != null) meta.displayName(name);
            if (lore != null && !lore.isEmpty()) meta.lore(lore);
            meta.setUnbreakable(true);
            meta.addItemFlags(ItemFlag.HIDE_UNBREAKABLE);
            meta.getPersistentDataContainer().set(plugin.tagKey, PersistentDataType.STRING, tag);
        });
        return it;
    }

    private ItemStack gear(Material m, Color dye, Object... enchants) {
        ItemStack it = item(m, 1, null, null, "kit");
        it.editMeta(meta -> {
            if (dye != null && meta instanceof LeatherArmorMeta lm) lm.setColor(dye);
            for (int i = 0; i + 1 < enchants.length; i += 2) meta.addEnchant((Enchantment) enchants[i], (Integer) enchants[i + 1], true);
        });
        return it;
    }

    private ItemStack named(ItemStack it, TextColor c, String name) {
        it.editMeta(m -> m.displayName(plain(name, c)));
        return it;
    }

    private ItemStack named(Material m, TextColor c, String name, Object... enchants) {
        return named(gear(m, null, enchants), c, name);
    }

    private ItemStack stack(Material m, int n) {
        return item(m, n, null, null, "kit");
    }

    ItemStack abilityItem(String ability, String text, Material icon, int cooldown, TextColor color) {
        return item(icon, 1, plain(ability + " (right-click)", color).decoration(TextDecoration.BOLD, true),
                List.of(plain(text, NamedTextColor.GRAY), plain("Cooldown " + cooldown + " s", NamedTextColor.DARK_GRAY)), "ability");
    }

    private static void armour(Kit k, ItemStack h, ItemStack c, ItemStack l, ItemStack b) {
        k.armour[0] = h;
        k.armour[1] = c;
        k.armour[2] = l;
        k.armour[3] = b;
    }

    Kit build(Role r) {
        Kit k = new Kit();
        Color black = Color.fromRGB(0x1d1d21), pin = Color.fromRGB(0x3a3a44);
        TextColor c = r.color;
        switch (r) {
            case MAFIA -> {
                armour(k, gear(Material.LEATHER_HELMET, black), gear(Material.LEATHER_CHESTPLATE, pin), gear(Material.LEATHER_LEGGINGS, black), gear(Material.LEATHER_BOOTS, black));
                k.slots.put(0, named(r.weapon, c, "Switchblade"));
            }
            case THUG -> {
                armour(k, gear(Material.CHAINMAIL_HELMET, null), gear(Material.CHAINMAIL_CHESTPLATE, null), gear(Material.LEATHER_LEGGINGS, black), gear(Material.CHAINMAIL_BOOTS, null));
                k.slots.put(0, named(r.weapon, c, "Thug's Blade"));
                k.slots.put(2, stack(Material.GOLDEN_APPLE, 1));
            }
            case SMUGGLER -> {
                armour(k, gear(Material.CHAINMAIL_HELMET, null), gear(Material.CHAINMAIL_CHESTPLATE, null), gear(Material.CHAINMAIL_LEGGINGS, null), gear(Material.IRON_BOOTS, null));
                k.slots.put(0, named(r.weapon, c, "Smuggler's Blade"));
                k.slots.put(1, named(Material.BOW, c, "Contraband Bow", Enchantment.INFINITY, 1));
                k.slots.put(2, stack(Material.GOLDEN_APPLE, 1));
                k.slots.put(9, stack(Material.ARROW, 1));
                k.effects.add(new PotionEffect(PotionEffectType.SPEED, PotionEffect.INFINITE_DURATION, 0, false, false, true));
            }
            case HITMAN -> {
                armour(k, gear(Material.IRON_HELMET, null), gear(Material.IRON_CHESTPLATE, null), gear(Material.IRON_LEGGINGS, null), gear(Material.IRON_BOOTS, null));
                k.slots.put(0, named(r.weapon, c, "Hitman's Blade"));
                k.slots.put(1, named(Material.CROSSBOW, c, "Silenced Crossbow", Enchantment.QUICK_CHARGE, 1));
                k.slots.put(2, stack(Material.GOLDEN_APPLE, 2));
                k.slots.put(9, stack(Material.ARROW, 16));
            }
            case ENFORCER -> {
                armour(k, gear(Material.IRON_HELMET, null), gear(Material.DIAMOND_CHESTPLATE, null), gear(Material.IRON_LEGGINGS, null), gear(Material.DIAMOND_BOOTS, null));
                k.slots.put(0, named(r.weapon, c, "Enforcer's Axe"));
                k.offhand = gear(Material.SHIELD, null);
                k.slots.put(2, stack(Material.GOLDEN_APPLE, 2));
            }
            case UNDERBOSS -> {
                armour(k, gear(Material.DIAMOND_HELMET, null), gear(Material.DIAMOND_CHESTPLATE, null), gear(Material.DIAMOND_LEGGINGS, null), gear(Material.DIAMOND_BOOTS, null));
                k.slots.put(0, named(r.weapon, c, "Underboss's Blade", Enchantment.SHARPNESS, 1));
                k.slots.put(1, named(Material.BOW, c, "Family Bow", Enchantment.INFINITY, 1, Enchantment.POWER, 1));
                k.slots.put(2, stack(Material.GOLDEN_APPLE, 3));
                k.slots.put(9, stack(Material.ARROW, 1));
            }
            case GODFATHER -> {
                armour(k, gear(Material.DIAMOND_HELMET, null, Enchantment.PROTECTION, 2), gear(Material.NETHERITE_CHESTPLATE, null, Enchantment.PROTECTION, 1),
                        gear(Material.DIAMOND_LEGGINGS, null, Enchantment.PROTECTION, 2), gear(Material.DIAMOND_BOOTS, null, Enchantment.PROTECTION, 2));
                k.slots.put(0, named(r.weapon, c, "The Godfather's Blade", Enchantment.SHARPNESS, 2));
                k.slots.put(1, named(Material.BOW, c, "Golden Bow", Enchantment.INFINITY, 1, Enchantment.POWER, 2));
                k.slots.put(2, stack(Material.GOLDEN_APPLE, 3));
                k.slots.put(9, stack(Material.ARROW, 1));
                k.glow = true;
            }
        }
        k.slots.put(8, abilityItem(r.ability, r.abilityText, r.abilityItem, r.cooldown, r.color));
        return k;
    }

    Kit build(LimitedKit l) {
        Kit k = new Kit();
        TextColor c = l.color;
        switch (l) {
            case SANTA -> {
                Color red = Color.fromRGB(0xC62828), white = Color.fromRGB(0xF5F5F5);
                armour(k, named(gear(Material.LEATHER_HELMET, red, Enchantment.PROTECTION, 4), c, "Santa Hat"),
                        named(gear(Material.LEATHER_CHESTPLATE, red, Enchantment.PROTECTION, 4), c, "Santa Coat"),
                        named(gear(Material.LEATHER_LEGGINGS, red, Enchantment.PROTECTION, 4), c, "Santa Trousers"),
                        named(gear(Material.LEATHER_BOOTS, white, Enchantment.PROTECTION, 4, Enchantment.FROST_WALKER, 1), c, "Snow Boots"));
                k.slots.put(0, named(Material.DIAMOND_SWORD, c, "Candy Cane", Enchantment.SHARPNESS, 1, Enchantment.KNOCKBACK, 1));
                k.slots.put(1, item(Material.SNOWBALL, 16, plain("Snowballs (2 damage + slow)", NamedTextColor.WHITE), null, "kit"));
                k.slots.put(2, stack(Material.GOLDEN_APPLE, 3));
            }
            case BOOTLEGGER -> {
                Color brown = Color.fromRGB(0x6D4C41);
                armour(k, named(gear(Material.LEATHER_HELMET, brown, Enchantment.PROTECTION, 3), c, "Flat Cap"),
                        gear(Material.IRON_CHESTPLATE, null), gear(Material.IRON_LEGGINGS, null), gear(Material.IRON_BOOTS, null));
                k.slots.put(0, named(Material.IRON_SWORD, c, "Bootlegger's Blade", Enchantment.SHARPNESS, 2));
                k.slots.put(1, named(Material.CROSSBOW, c, "Barrel Crossbow", Enchantment.MULTISHOT, 1));
                k.slots.put(2, stack(Material.GOLDEN_APPLE, 2));
                k.slots.put(9, stack(Material.ARROW, 12));
            }
            case PHANTOM -> {
                Color ink = Color.fromRGB(0x16161D);
                armour(k, named(gear(Material.LEATHER_HELMET, ink, Enchantment.PROTECTION, 3), c, "Phantom Hood"),
                        named(gear(Material.LEATHER_CHESTPLATE, ink, Enchantment.PROTECTION, 3), c, "Phantom Cloak"),
                        named(gear(Material.LEATHER_LEGGINGS, ink, Enchantment.PROTECTION, 3), c, "Phantom Trousers"),
                        named(gear(Material.LEATHER_BOOTS, ink, Enchantment.PROTECTION, 3, Enchantment.FEATHER_FALLING, 4), c, "Silent Boots"));
                k.slots.put(0, named(Material.DIAMOND_SWORD, c, "Phantom Blade"));
                k.slots.put(2, stack(Material.GOLDEN_APPLE, 2));
            }
            case KINGPIN -> {
                armour(k, named(gear(Material.GOLDEN_HELMET, null, Enchantment.PROTECTION, 4), c, "The Crown"), gear(Material.DIAMOND_CHESTPLATE, null, Enchantment.PROTECTION, 2),
                        gear(Material.DIAMOND_LEGGINGS, null, Enchantment.PROTECTION, 2), gear(Material.DIAMOND_BOOTS, null, Enchantment.PROTECTION, 1));
                k.slots.put(0, named(Material.NETHERITE_SWORD, c, "Kingpin's Blade", Enchantment.SHARPNESS, 1));
                k.slots.put(1, named(Material.BOW, c, "Gold-Plated Bow", Enchantment.INFINITY, 1, Enchantment.POWER, 1));
                k.slots.put(2, stack(Material.GOLDEN_APPLE, 3));
                k.slots.put(9, stack(Material.ARROW, 1));
            }
        }
        k.slots.put(8, abilityItem(l.ability, l.abilityText, l.abilityItem, l.cooldown, l.color));
        return k;
    }

    /** Clears the inventory and effects and puts the kit on, full health. */
    void apply(Player p, Kit k) {
        PlayerInventory inv = p.getInventory();
        inv.clear();
        for (PotionEffect e : p.getActivePotionEffects()) p.removePotionEffect(e.getType());
        inv.setHelmet(k.armour[0] == null ? null : k.armour[0].clone());
        inv.setChestplate(k.armour[1] == null ? null : k.armour[1].clone());
        inv.setLeggings(k.armour[2] == null ? null : k.armour[2].clone());
        inv.setBoots(k.armour[3] == null ? null : k.armour[3].clone());
        if (k.offhand != null) inv.setItemInOffHand(k.offhand.clone());
        for (Map.Entry<Integer, ItemStack> en : k.slots.entrySet()) inv.setItem(en.getKey(), en.getValue().clone());
        for (PotionEffect e : k.effects) p.addPotionEffect(e);
        p.setGlowing(k.glow);
        heal(p);
        inv.setHeldItemSlot(0);
    }

    void give(Player p, Role r) {
        apply(p, build(r));
    }

    static void heal(Player p) {
        var max = p.getAttribute(org.bukkit.attribute.Attribute.MAX_HEALTH);
        p.setHealth(max == null ? 20 : max.getValue());
        p.setFoodLevel(20);
        p.setFireTicks(0);
    }

    /** After a kill that didn't change the kit: health back, ammo, apples and snowballs topped up. */
    void refill(Player p, Kit k) {
        heal(p);
        PlayerInventory inv = p.getInventory();
        for (ItemStack want : k.slots.values()) {
            Material m = want.getType();
            if (m != Material.ARROW && m != Material.GOLDEN_APPLE && m != Material.SNOWBALL) continue;
            if (m == Material.ARROW && want.getAmount() <= 1) continue; // infinity bows
            int have = 0;
            for (ItemStack it : inv.getContents()) if (it != null && it.getType() == m) have += it.getAmount();
            if (have < want.getAmount()) {
                ItemStack top = want.clone();
                top.setAmount(want.getAmount() - have);
                inv.addItem(top);
            }
        }
    }

    /** Short kit list for menus. */
    static List<String> describe(Role r) {
        return switch (r) {
            case MAFIA -> List.of("Stone sword", "Black leather suit");
            case THUG -> List.of("Iron sword", "Chainmail", "1 golden apple");
            case SMUGGLER -> List.of("Iron sword", "Bow (infinite arrows)", "Chainmail + iron boots", "Always Speed I", "1 golden apple");
            case HITMAN -> List.of("Diamond sword", "Quick crossbow + 16 arrows", "Full iron", "2 golden apples");
            case ENFORCER -> List.of("Diamond axe + shield", "Iron + diamond armour", "2 golden apples");
            case UNDERBOSS -> List.of("Diamond sword (Sharpness I)", "Bow (Power I)", "Full diamond", "3 golden apples");
            case GODFATHER -> List.of("Netherite sword (Sharpness II)", "Bow (Power II)", "Diamond + netherite (Protection)", "3 golden apples", "Glows: everyone hunts you");
        };
    }

    static List<String> describe(LimitedKit l) {
        return switch (l) {
            case SANTA -> List.of("Candy Cane (diamond, Sharpness I, Knockback I)", "16 snowballs: 2 damage + slow", "Red suit (Protection IV)", "3 golden apples");
            case BOOTLEGGER -> List.of("Iron sword (Sharpness II)", "Multishot crossbow + 12 arrows", "Iron + flat cap", "2 golden apples");
            case PHANTOM -> List.of("Diamond sword", "Black cloak (Protection III)", "2 golden apples");
            case KINGPIN -> List.of("Netherite sword (Sharpness I)", "Bow (Power I)", "Gold crown + diamond (Protection)", "3 golden apples");
        };
    }
}
