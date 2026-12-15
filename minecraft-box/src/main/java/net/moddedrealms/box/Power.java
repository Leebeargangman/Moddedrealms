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
            new String[]{"Lucky Roll", "Coin Rain", "Fortune Burst", "Jackpot"}, new int[]{20, 120, 90, 600}, "5% of blocks pay 5x"),
    // the strong ones: only from the bigger boxes' orbs, and they only work in those boxes (see Realms.powerTier)
    BLACK_HOLE("Black Hole", Rarity.COSMIC, TextColor.color(0x7B68EE), Material.ECHO_SHARD,
            new String[]{"Singularity", "Event Horizon", "Gravity Well", "Collapse"}, new int[]{6, 9, 18, 50}, "Mining pays +25%"),
    METEOR_LORD("Meteor Lord", Rarity.COSMIC, NamedTextColor.GOLD, Material.MAGMA_CREAM,
            new String[]{"Meteor", "Comet Dash", "Meteor Shower", "Extinction"}, new int[]{5, 8, 20, 55}, "Meteors that land on a mine mine it for you"),
    STAR_FORGER("Star Forger", Rarity.GODLY, NamedTextColor.YELLOW, Material.GLOWSTONE_DUST,
            new String[]{"Star Bolt", "Nova Ring", "Solar Beam", "Starfall"}, new int[]{4, 10, 16, 50}, "+40% damage to bosses"),
    REALITY_WARPER("Reality Warper", Rarity.GODLY, NamedTextColor.LIGHT_PURPLE, Material.CHORUS_FRUIT,
            new String[]{"Blink", "Fracture", "Mirror World", "Rewrite"}, new int[]{5, 12, 25, 60}, "Mining pays +40%"),
    WORLD_EATER("World Eater", Rarity.OMEGA, NamedTextColor.DARK_RED, Material.DRAGON_BREATH,
            new String[]{"Devour", "Maw", "Earthquake", "Consume"}, new int[]{4, 9, 18, 45}, "Every block you mine pays double"),
    INFINITY("Infinity", Rarity.OMEGA, TextColor.color(0xFFF2A8), Material.END_CRYSTAL,
            new String[]{"Infinity Beam", "Flight", "Time Freeze", "Big Bang"}, new int[]{4, 30, 30, 60}, "Cooldowns 25% faster, +5 hearts");

    enum Rarity {
        COMMON("Common", NamedTextColor.WHITE, 50), RARE("Rare", NamedTextColor.BLUE, 28), EPIC("Epic", NamedTextColor.DARK_PURPLE, 15),
        LEGENDARY("Legendary", NamedTextColor.GOLD, 5.5), MYTHICAL("Mythical", NamedTextColor.LIGHT_PURPLE, 1.5),
        // never from a Power Orb: Cosmic, Godly and Omega Orbs (bigger boxes' shops and bosses) roll these
        COSMIC("Cosmic", TextColor.color(0x7B68EE), 0), GODLY("Godly", TextColor.color(0xFFD700), 0), OMEGA("Omega", TextColor.color(0xFF2D55), 0);

        final String label;
        final TextColor color;
        final double weight;

        Rarity(String label, TextColor color, double weight) {
            this.label = label;
            this.color = color;
            this.weight = weight;
        }

        /** One of the strong rarities that only work in the bigger boxes. */
        boolean op() {
            return ordinal() > MYTHICAL.ordinal();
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

    /** A power of exactly this rarity. */
    static Power roll(Rarity r) {
        List<Power> of = new ArrayList<>();
        for (Power p : values()) if (p.rarity == r) of.add(p);
        return of.get(ThreadLocalRandom.current().nextInt(of.size()));
    }

    static Power roll() {
        Rarity r = Rarity.roll();
        List<Power> of = new ArrayList<>();
        for (Power p : values()) if (p.rarity == r) of.add(p);
        return of.get(ThreadLocalRandom.current().nextInt(of.size()));
    }
}
