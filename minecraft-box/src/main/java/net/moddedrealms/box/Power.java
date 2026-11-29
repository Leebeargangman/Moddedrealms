package net.moddedrealms.box;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import org.bukkit.Material;

/** The superpowers: who they are, how rare, and what their four abilities and passive are called. */
enum Power {
    PYROMANCER("Pyromancer", Rarity.RARE, NamedTextColor.GOLD, Material.BLAZE_POWDER,
            new String[]{"Fireball", "Flame Dash", "Fire Tornado", "Inferno"}, new int[]{3, 8, 14, 45}, "Fire immunity"),
    CRYOMANCER("Cryomancer", Rarity.RARE, NamedTextColor.AQUA, Material.PACKED_ICE,
            new String[]{"Freeze Ray", "Ice Wall", "Ice Spikes", "Frost Armour"}, new int[]{4, 12, 10, 40}, "Attackers get chilled"),
    THUNDER_GOD("Thunder God", Rarity.EPIC, NamedTextColor.YELLOW, Material.LIGHTNING_ROD,
            new String[]{"Lightning Strike", "Electric Dash", "Thunderstorm", "Electric Shield"}, new int[]{5, 8, 25, 40}, "Hits sometimes shock"),
    VOID_WALKER("Void Walker", Rarity.LEGENDARY, NamedTextColor.DARK_PURPLE, Material.ENDER_EYE,
            new String[]{"Teleport", "Invisibility", "Shadow Clones", "Void Trap"}, new int[]{5, 25, 30, 20}, "Immune to blindness and darkness"),
    NATURE_GUARDIAN("Nature Guardian", Rarity.COMMON, NamedTextColor.GREEN, Material.VINE,
            new String[]{"Vines", "Regeneration", "Wolves", "Rooting"}, new int[]{6, 20, 35, 30}, "Slowly heals"),
    GRAVITY_MASTER("Gravity Master", Rarity.EPIC, NamedTextColor.LIGHT_PURPLE, Material.HEAVY_CORE,
            new String[]{"Pull", "Launch", "Gravity Field", "Meteor Shower"}, new int[]{6, 8, 20, 45}, "Light on your feet"),
    TIME_LORD("Time Lord", Rarity.MYTHICAL, NamedTextColor.DARK_AQUA, Material.CLOCK,
            new String[]{"Slow Time", "Rewind", "Accelerate", "Time Stop"}, new int[]{12, 20, 25, 60}, "Cooldowns tick faster"),
    VAMPIRE("Vampire", Rarity.EPIC, NamedTextColor.DARK_RED, Material.REDSTONE,
            new String[]{"Blood Bolt", "Bat Dash", "Blood Drain", "Blood Moon"}, new int[]{4, 10, 18, 45}, "Lifesteal on every hit"),
    SHAPESHIFTER("Shapeshifter", Rarity.EPIC, NamedTextColor.DARK_GREEN, Material.SLIME_BALL,
            new String[]{"Wolf Form", "Golem Form", "Spider Form", "Creeper Form"}, new int[]{20, 25, 20, 30}, "Become a mob"),
    TITAN("Titan", Rarity.LEGENDARY, NamedTextColor.GRAY, Material.IRON_BLOCK,
            new String[]{"Grow", "Ground Slam", "Boulder Throw", "Colossus"}, new int[]{20, 10, 8, 60}, "+2 hearts, hard to knock back"),
    PHOENIX("Phoenix", Rarity.LEGENDARY, NamedTextColor.RED, Material.FIRE_CHARGE,
            new String[]{"Flame Wings", "Rebirth Flames", "Phoenix Dive", "Sun Burst"}, new int[]{10, 20, 12, 50}, "Revive once every 2 minutes"),
    MIMIC("Mimic", Rarity.LEGENDARY, NamedTextColor.WHITE, Material.PLAYER_HEAD,
            new String[]{"Copy Power", "Mirror Shield", "Steal Buffs", "Mass Mimic"}, new int[]{40, 20, 25, 90}, "Copies another player's power"),
    ENGINEER("Engineer", Rarity.RARE, NamedTextColor.BLUE, Material.DISPENSER,
            new String[]{"Turret", "Landmine", "Jump Pad", "Mech Suit"}, new int[]{25, 12, 15, 50}, "Builds machines"),
    BERSERKER("Berserker", Rarity.COMMON, NamedTextColor.DARK_RED, Material.IRON_AXE,
            new String[]{"Rage", "Leap", "War Cry", "Bloodlust"}, new int[]{15, 8, 20, 45}, "Stronger the lower your health"),
    PHANTOM("Phantom", Rarity.RARE, NamedTextColor.DARK_GRAY, Material.PHANTOM_MEMBRANE,
            new String[]{"Ghost Form", "Phase Dash", "Haunt", "Wraith"}, new int[]{20, 8, 12, 50}, "Nobody hears you"),
    LUCK("Luck", Rarity.COMMON, NamedTextColor.GREEN, Material.RABBIT_FOOT,
            new String[]{"Lucky Roll", "Coin Rain", "Fortune Burst", "Jackpot"}, new int[]{20, 120, 90, 600}, "5% of blocks pay 5x");

    enum Rarity {
        COMMON("Common", NamedTextColor.WHITE, 50), RARE("Rare", NamedTextColor.BLUE, 28), EPIC("Epic", NamedTextColor.DARK_PURPLE, 15),
        LEGENDARY("Legendary", NamedTextColor.GOLD, 5.5), MYTHICAL("Mythical", NamedTextColor.LIGHT_PURPLE, 1.5);

        final String label;
        final TextColor color;
        final double weight;

        Rarity(String label, TextColor color, double weight) {
            this.label = label;
            this.color = color;
            this.weight = weight;
        }

        static Rarity roll() {
            double sum = 0;
            for (Rarity r : values()) sum += r.weight;
            double x = ThreadLocalRandom.current().nextDouble(sum);
            for (Rarity r : values()) {
                x -= r.weight;
                if (x < 0) return r;
            }
            return COMMON;
        }
    }

    final String label;
    final Rarity rarity;
    final TextColor color;
    final Material icon;
    final String[] abilities;
    final int[] cooldowns; // seconds
    final String passive;

    Power(String label, Rarity rarity, TextColor color, Material icon, String[] abilities, int[] cooldowns, String passive) {
        this.label = label;
        this.rarity = rarity;
        this.color = color;
        this.icon = icon;
        this.abilities = abilities;
        this.cooldowns = cooldowns;
        this.passive = passive;
    }

    static Power byId(String id) {
        if (id == null) return null;
        try {
            return valueOf(id);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    static Power roll() {
        Rarity r = Rarity.roll();
        List<Power> of = new ArrayList<>();
        for (Power p : values()) if (p.rarity == r) of.add(p);
        return of.get(ThreadLocalRandom.current().nextInt(of.size()));
    }
}
