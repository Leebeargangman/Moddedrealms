package net.moddedrealms.roles;

import java.time.LocalDate;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import org.bukkit.Material;

/**
 * Limited kits: unlocked by playing (never bought), copied from their barrel in the Kit Room. Dying with one puts it
 * on a cooldown (2 hours by default). While you wear one, kills still count but the kit stays the same; whoever kills
 * you can take the role it counts as (`tier`).
 */
enum LimitedKit {
    SANTA("Santa", TextColor.color(0xE53935), Role.UNDERBOSS, "Sleigh Ride", "Speed II and Jump Boost II for 6 s, and 4 health back", Material.BELL, 30,
            "Get 25 kills in December (only in December!)"),
    BOOTLEGGER("Bootlegger", TextColor.color(0xC68B4E), Role.HITMAN, "Moonshine", "Strength I and Regeneration I for 5 s", Material.HONEY_BOTTLE, 35,
            "Reach a kill streak of 8"),
    PHANTOM("Phantom", TextColor.color(0x9E9EFF), Role.HITMAN, "Vanish", "Blink 8 blocks the way you look and turn invisible for 3 s", Material.PHANTOM_MEMBRANE, 25,
            "Get 100 kills in all"),
    KINGPIN("Kingpin", TextColor.color(0xFFD54F), Role.GODFATHER, "Bribe", "Weakness II for 4 s on everyone within 8 blocks, and 6 health back", Material.EMERALD, 40,
            "Become the Godfather 3 times");

    final String label;
    final TextColor color;
    final Role tier;
    final String ability, abilityText, unlockText;
    final Material abilityItem;
    final int cooldown;

    LimitedKit(String label, TextColor color, Role tier, String ability, String abilityText, Material abilityItem, int cooldown, String unlockText) {
        this.label = label;
        this.color = color;
        this.tier = tier;
        this.ability = ability;
        this.abilityText = abilityText;
        this.abilityItem = abilityItem;
        this.cooldown = cooldown;
        this.unlockText = unlockText;
    }

    /** Has `e` earned this kit? */
    boolean earned(Stats.Entry e) {
        return switch (this) {
            case SANTA -> LocalDate.now().getMonthValue() == 12 && Stats.season().equals(e.season) && e.seasonKills >= 25;
            case BOOTLEGGER -> e.best >= 8;
            case PHANTOM -> e.kills + e.botKills >= 100;
            case KINGPIN -> e.godfathers >= 3;
        };
    }

    /** Progress towards unlocking, e.g. "12/25". */
    String progress(Stats.Entry e) {
        if (e == null) return "";
        return switch (this) {
            case SANTA -> (Stats.season().equals(e.season) ? e.seasonKills : 0) + "/25 December kills";
            case BOOTLEGGER -> e.best + "/8 best streak";
            case PHANTOM -> (e.kills + e.botKills) + "/100 kills";
            case KINGPIN -> e.godfathers + "/3 times Godfather";
        };
    }

    NamedTextColor named() {
        return NamedTextColor.nearestTo(color);
    }

    static LimitedKit byName(String s) {
        for (LimitedKit k : values()) if (k.name().equalsIgnoreCase(s) || k.label.equalsIgnoreCase(s)) return k;
        return null;
    }
}
