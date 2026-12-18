package net.moddedrealms.roles;

import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Material;

/**
 * The role ladder. Everyone starts as Mafia; each role has a kit and one ability (the item in the last hotbar slot).
 * Bots climb the same ladder.
 */
enum Role {
    MAFIA("Mafia", NamedTextColor.GRAY, "Getaway", "Speed II for 5 seconds", Material.SUGAR, 25,
            Material.STONE_SWORD, 5, 1.0),
    THUG("Thug", NamedTextColor.WHITE, "Brass Knuckles", "Your next hit (within 6 s) does +4 damage and sends them flying", Material.IRON_NUGGET, 20,
            Material.IRON_SWORD, 6, 0.85),
    SMUGGLER("Smuggler", NamedTextColor.GREEN, "Smoke Bomb", "Blinds everyone within 5 blocks and turns you invisible for 3 s", Material.GUNPOWDER, 30,
            Material.IRON_SWORD, 6, 0.8),
    HITMAN("Hitman", NamedTextColor.AQUA, "Mark", "Look at someone: they glow for 8 s and take +35% damage from you", Material.BLACK_DYE, 30,
            Material.DIAMOND_SWORD, 7, 0.7),
    ENFORCER("Enforcer", NamedTextColor.BLUE, "Shakedown", "Slam the ground: 4 damage, knockback and slowness to everyone within 5 blocks", Material.ANVIL, 25,
            Material.DIAMOND_AXE, 7.5, 0.62),
    UNDERBOSS("Underboss", NamedTextColor.LIGHT_PURPLE, "Goons", "Two goon wolves fight for you for 15 seconds", Material.BONE, 45,
            Material.DIAMOND_SWORD, 8, 0.55),
    GODFATHER("Godfather", NamedTextColor.GOLD, "The Offer", "Pulls everyone within 10 blocks to you, with weakness and slowness", Material.GOLD_INGOT, 35,
            Material.NETHERITE_SWORD, 9, 0.48);

    final String label;
    final NamedTextColor color;
    final String ability, abilityText;
    final Material abilityItem;
    final int cooldown;
    /** The main weapon (what a bot holds) and the damage a bot of this role hits for. */
    final Material weapon;
    final double botDamage;
    /** Damage a bot of this role takes, as a share of the hit (its "armour"). */
    final double botArmour;

    Role(String label, NamedTextColor color, String ability, String abilityText, Material abilityItem, int cooldown,
         Material weapon, double botDamage, double botArmour) {
        this.label = label;
        this.color = color;
        this.ability = ability;
        this.abilityText = abilityText;
        this.abilityItem = abilityItem;
        this.cooldown = cooldown;
        this.weapon = weapon;
        this.botDamage = botDamage;
        this.botArmour = botArmour;
    }

    Role next() {
        return this == GODFATHER ? GODFATHER : values()[ordinal() + 1];
    }

    boolean above(Role o) {
        return ordinal() > o.ordinal();
    }

    static Role max(Role a, Role b) {
        return a.ordinal() >= b.ordinal() ? a : b;
    }

    static Role byName(String s) {
        for (Role r : values()) if (r.name().equalsIgnoreCase(s) || r.label.equalsIgnoreCase(s)) return r;
        return null;
    }
}
