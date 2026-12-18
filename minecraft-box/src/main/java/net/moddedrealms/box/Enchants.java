package net.moddedrealms.box;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.title.Title;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.util.Vector;

/**
 * Tokens, pickaxe enchants and rebirth. Tokens drop as you mine (and from quests, daily rewards and bosses) and buy
 * enchants that make mining explode, laser through the mine or wipe a whole layer, plus the Token Shop. Rebirth, from
 * Rank 15 (5 more each time), starts you over at Rank 1 with a permanent money and token boost.
 */
final class Enchants {

    enum Ench {
        EXPLOSIVE("Explosive", "Chance to blow up the blocks around", Material.TNT, NamedTextColor.RED, 5, 120, 1.9),
        LASER("Laser", "Chance to fire a laser through the mine", Material.END_ROD, NamedTextColor.LIGHT_PURPLE, 5, 150, 1.9),
        JACKHAMMER("Jackhammer", "Rare chance to break a whole layer", Material.ANVIL, NamedTextColor.GOLD, 3, 1500, 2.5),
        TOKEN_FINDER("Token Finder", "More tokens from every block", Material.PRISMARINE_CRYSTALS, NamedTextColor.AQUA, 10, 80, 1.55),
        KEY_FINDER("Key Finder", "Chance of a crate key from a block", Material.TRIAL_KEY, NamedTextColor.YELLOW, 5, 400, 1.9),
        GREED("Greed", "+5% money from mining a level", Material.GOLD_INGOT, NamedTextColor.GREEN, 20, 100, 1.35),
        HASTE("Haste", "Mine faster while holding the pickaxe", Material.GOLDEN_PICKAXE, NamedTextColor.YELLOW, 3, 250, 2.2),
        SPEED("Speed", "Run faster while holding the pickaxe", Material.SUGAR, NamedTextColor.WHITE, 3, 150, 2.0);

        final String label, what;
        final Material icon;
        final TextColor color;
        final int max;
        final double base, growth;

        Ench(String label, String what, Material icon, TextColor color, int max, double base, double growth) {
            this.label = label;
            this.what = what;
            this.icon = icon;
            this.color = color;
            this.max = max;
            this.base = base;
            this.growth = growth;
        }

        double cost(int level) {
            return Math.round(base * Math.pow(growth, level));
        }

        String effect(int level) {
            return switch (this) {
                case EXPLOSIVE -> pct(explosiveChance(level)) + " chance, radius " + explosiveRadius(level);
                case LASER -> pct(laserChance(level)) + " chance, " + laserLength(level) + " blocks long";
                case JACKHAMMER -> pct(jackChance(level)) + " chance";
                case TOKEN_FINDER -> pct(tokenChance(level)) + " token chance a block";
                case KEY_FINDER -> pct(keyChance(level)) + " key chance a block";
                case GREED -> "+" + level * 5 + "% money";
                case HASTE -> "Haste " + roman(level);
                case SPEED -> "Speed " + roman(level);
            };
        }
    }

    static double explosiveChance(int l) {
        return l == 0 ? 0 : 0.01 + 0.015 * l;
    }

    static double explosiveRadius(int l) {
        return l >= 5 ? 2.5 : l >= 3 ? 2 : 1.5;
    }

    static double laserChance(int l) {
        return l == 0 ? 0 : 0.015 + 0.012 * l;
    }

    static int laserLength(int l) {
        return 4 + 2 * l;
    }

    static double jackChance(int l) {
        return l == 0 ? 0 : 0.002 * l;
    }

    static double tokenChance(int l) {
        return 0.10 + 0.04 * l;
    }

    static double keyChance(int l) {
        return 0.0004 * l;
    }

    static String pct(double v) {
        double p = v * 100;
        return (p < 1 ? String.format(java.util.Locale.ROOT, "%.2f", p) : p < 10 ? String.format(java.util.Locale.ROOT, "%.1f", p) : String.valueOf(Math.round(p))) + "%";
    }

    static String roman(int n) {
        return switch (n) {
            case 1 -> "I";
            case 2 -> "II";
            case 3 -> "III";
            case 4 -> "IV";
            case 5 -> "V";
            default -> String.valueOf(n);
        };
    }

    static String tokens(double v) {
        return Econ.num(Math.floor(v));
    }

    private final BoxPlugin plugin;

    Enchants(BoxPlugin plugin) {
        this.plugin = plugin;
    }

    // ---------------------------------------------------------------- mining

    /** After a player breaks a mine block: tokens, keys, pet XP and the enchant procs. Returns the extra money made. */
    double afterBreak(Player pl, Profile p, Mines.Mine m, Block b, double[] tokensOut) {
        ThreadLocalRandom r = ThreadLocalRandom.current();
        double tokenMult = plugin.events.tokens(p);
        double tc = tokenChance(p.enchant("TOKEN_FINDER"));
        double tok = r.nextDouble() < tc ? tokenMult : 0;
        if (r.nextDouble() < keyChance(p.enchant("KEY_FINDER"))) key(pl, r.nextDouble() < 0.15 ? Power.Rarity.EPIC : Power.Rarity.RARE, "Key Finder");
        if (plugin.events.lucky(m) > 1 && r.nextDouble() < 0.004) key(pl, Power.Rarity.RARE, "the Lucky Mine");
        List<Block> extra = new ArrayList<>();
        int jack = p.enchant("JACKHAMMER"), exp = p.enchant("EXPLOSIVE"), las = p.enchant("LASER");
        if (jack > 0 && r.nextDouble() < jackChance(jack)) {
            jackhammer(m, b, extra);
            b.getWorld().playSound(b.getLocation(), Sound.BLOCK_ANVIL_LAND, 0.7f, 0.6f);
            pl.sendActionBar(Component.text("JACKHAMMER!", NamedTextColor.GOLD, TextDecoration.BOLD));
        } else if (exp > 0 && r.nextDouble() < explosiveChance(exp)) {
            sphere(m, b, explosiveRadius(exp), extra);
            b.getWorld().spawnParticle(Particle.EXPLOSION, b.getLocation().add(0.5, 0.5, 0.5), 2);
            b.getWorld().playSound(b.getLocation(), Sound.ENTITY_GENERIC_EXPLODE, 0.5f, 1.3f);
        } else if (las > 0 && r.nextDouble() < laserChance(las)) {
            laser(pl, m, b, laserLength(las), extra);
        }
        double money = 0;
        int n = 0;
        double strength = Toughness.power(p.rank) * 2; // blocks of high-rank mines take a couple of procs
        for (Block x : extra) {
            if (!m.isMineBlock(x.getType())) continue;
            if (!plugin.toughness.hit(x, m, strength)) continue;
            money += plugin.blockPay(pl, p, m, x.getType());
            x.setType(Material.AIR, false);
            n++;
        }
        if (n > 0) {
            p.add(money);
            p.blocks += n;
            p.mined += n;
            m.left -= n;
            tok += n * tc * 0.25 * tokenMult;
        }
        plugin.events.addTokens(p, tok);
        plugin.pets.mined(pl, p, 1 + n);
        tokensOut[0] = tok;
        return money;
    }

    private void key(Player pl, Power.Rarity r, String why) {
        plugin.storage.give(pl, plugin.crates.key(r, 1));
        pl.sendMessage(Component.text("🗝 " + why + " found you " + (r == Power.Rarity.EPIC ? "an Epic" : "a Rare") + " Crate Key!", r.color));
        pl.playSound(pl.getLocation(), Sound.BLOCK_TRIAL_SPAWNER_EJECT_ITEM, 0.8f, 1.2f);
    }

    private void sphere(Mines.Mine m, Block c, double rad, List<Block> out) {
        int r = (int) Math.ceil(rad);
        for (int x = -r; x <= r; x++)
            for (int y = -r; y <= r; y++)
                for (int z = -r; z <= r; z++) {
                    if (x * x + y * y + z * z > rad * rad || (x == 0 && y == 0 && z == 0)) continue;
                    Block b = c.getRelative(x, y, z);
                    if (m.contains(b.getX(), b.getY(), b.getZ())) out.add(b);
                }
    }

    private void jackhammer(Mines.Mine m, Block c, List<Block> out) {
        int h = m.size / 2;
        World w = c.getWorld();
        for (int x = m.cx - h; x <= m.cx + h; x++)
            for (int z = m.cz - h; z <= m.cz + h; z++) {
                Block b = w.getBlockAt(x, c.getY(), z);
                if (!b.equals(c)) out.add(b);
            }
        w.spawnParticle(Particle.BLOCK, new Location(w, m.cx + 0.5, c.getY() + 0.5, m.cz + 0.5), 80, h, 0.3, h, Material.STONE.createBlockData());
    }

    private void laser(Player pl, Mines.Mine m, Block c, int len, List<Block> out) {
        Vector d = pl.getEyeLocation().getDirection().normalize();
        Location at = c.getLocation().add(0.5, 0.5, 0.5);
        World w = c.getWorld();
        for (double s = 0.5; s <= len; s += 0.5) {
            Location p = at.clone().add(d.clone().multiply(s));
            w.spawnParticle(Particle.END_ROD, p, 1, 0, 0, 0, 0);
            Block b = p.getBlock();
            if (!b.equals(c) && m.contains(b.getX(), b.getY(), b.getZ()) && !out.contains(b)) out.add(b);
        }
        w.playSound(at, Sound.ENTITY_GUARDIAN_ATTACK, 0.5f, 1.8f);
    }

    /** Every second: Haste and Speed while the pickaxe is in hand. */
    void second() {
        for (Player pl : Bukkit.getOnlinePlayers()) {
            if (!plugin.isTagged(pl.getInventory().getItemInMainHand(), "pickaxe")) continue;
            Profile p = plugin.profiles.get(pl);
            int h = p.enchant("HASTE"), s = p.enchant("SPEED");
            if (h > 0) pl.addPotionEffect(new PotionEffect(PotionEffectType.HASTE, 50, h - 1, true, false, false));
            if (s > 0) pl.addPotionEffect(new PotionEffect(PotionEffectType.SPEED, 50, s - 1, true, false, false));
        }
    }

    List<Component> pickaxeLore(Profile p) {
        List<Component> l = new ArrayList<>();
        for (Ench e : Ench.values()) {
            int lv = p.enchant(e.name());
            if (lv > 0) l.add(Component.text(e.label + " " + (e.max > 5 ? String.valueOf(lv) : roman(lv)), e.color).decoration(TextDecoration.ITALIC, false));
        }
        return l;
    }

    // ---------------------------------------------------------------- the enchant menu

    void menu(Player pl) {
        Profile p = plugin.profiles.get(pl);
        Menus mm = plugin.menus;
        Menus.Menu m = mm.open(pl, 4, "Enchants - " + tokens(p.tokens) + " tokens");
        mm.set(m, 4, Menus.item(Material.PRISMARINE_CRYSTALS, Menus.t(tokens(p.tokens) + " tokens", NamedTextColor.AQUA).decorate(TextDecoration.BOLD),
                List.of(Menus.t("Tokens drop as you mine", NamedTextColor.GRAY), Menus.t("and come from quests, daily rewards and bosses", NamedTextColor.GRAY),
                        Menus.t("Token boost: x" + String.format(java.util.Locale.ROOT, "%.2f", plugin.events.tokens(p)), NamedTextColor.DARK_AQUA))), null);
        int[] slots = {10, 11, 12, 13, 14, 15, 16, 22};
        Ench[] all = Ench.values();
        for (int i = 0; i < all.length; i++) {
            Ench e = all[i];
            int lv = p.enchant(e.name());
            boolean max = lv >= e.max;
            double cost = e.cost(lv);
            List<Component> lore = new ArrayList<>();
            lore.add(Menus.t(e.what, NamedTextColor.GRAY));
            lore.add(Menus.t("Level " + lv + "/" + e.max + (lv > 0 ? ": " + e.effect(lv) : ""), NamedTextColor.WHITE));
            if (!max) {
                lore.add(Menus.t("Next: " + e.effect(lv + 1), NamedTextColor.GREEN));
                lore.add(Menus.t("Cost: " + tokens(cost) + " tokens", p.tokens >= cost ? NamedTextColor.AQUA : NamedTextColor.RED));
                lore.add(Menus.t("Tap to upgrade", NamedTextColor.YELLOW));
            } else lore.add(Menus.t("MAX LEVEL", NamedTextColor.LIGHT_PURPLE));
            ItemStack it = Menus.item(e.icon, Menus.t(e.label, e.color).decorate(TextDecoration.BOLD), lore);
            if (lv > 0) it.editMeta(x -> x.setEnchantmentGlintOverride(true));
            mm.set(m, slots[i], it, max ? null : c -> {
                if (p.tokens + 1e-6 < cost) {
                    plugin.deny(pl, "You need " + tokens(cost - p.tokens) + " more tokens. Keep mining!");
                    return;
                }
                p.tokens -= cost;
                p.enchants.put(e.name(), lv + 1);
                plugin.givePickaxe(pl);
                pl.playSound(pl.getLocation(), Sound.BLOCK_ENCHANTMENT_TABLE_USE, 0.8f, 1.2f);
                pl.sendActionBar(Component.text(e.label + " " + (lv + 1) + "!", e.color, TextDecoration.BOLD));
                menu(pl);
            });
        }
        mm.set(m, 31, Menus.item(Material.ARROW, Menus.t("Back", NamedTextColor.GRAY), List.of()), c -> mm.main(pl));
        pl.openInventory(m.inv);
    }

    // ---------------------------------------------------------------- the Token Shop

    void tokenShop(Player pl) {
        Profile p = plugin.profiles.get(pl);
        Menus mm = plugin.menus;
        Menus.Menu m = mm.open(pl, 3, "Token Shop - " + tokens(p.tokens) + " tokens");
        Object[][] wares = {
                {10, Material.TURTLE_EGG, "Pet Egg", "Hatch it in /pets", 750.0, "egg"},
                {11, Material.GOLD_BLOCK, "2x Money Booster", "30 minutes of double money", 400.0, "money"},
                {12, Material.PRISMARINE_CRYSTALS, "2x Token Booster", "30 minutes of double tokens", 600.0, "tokens"},
                {13, Material.BEACON, "Global Money Booster", "1.5x money for EVERYONE (20 min)", 3000.0, "global"},
                {14, Material.ENDER_EYE, "Power Orb", "A random superpower", 500.0, "orb"},
                {15, Material.TRIAL_KEY, "Rare Crate Key", "Open it at spawn", 300.0, "rare"},
                {16, Material.TRIAL_KEY, "Epic Crate Key", "Open it at spawn", 1200.0, "epic"},
        };
        for (Object[] w : wares) {
            double cost = (double) w[4];
            String what = (String) w[5];
            mm.set(m, (int) w[0], Menus.item((Material) w[1], Menus.t((String) w[2], NamedTextColor.AQUA).decorate(TextDecoration.BOLD),
                    List.of(Menus.t((String) w[3], NamedTextColor.GRAY), Menus.t("Cost: " + tokens(cost) + " tokens", p.tokens >= cost ? NamedTextColor.AQUA : NamedTextColor.RED))), c -> {
                if (p.tokens + 1e-6 < cost) {
                    plugin.deny(pl, "You need " + tokens(cost - p.tokens) + " more tokens.");
                    return;
                }
                p.tokens -= cost;
                switch (what) {
                    case "egg" -> p.petEggs++;
                    case "orb" -> p.orbs++;
                    case "rare", "epic" -> {
                        plugin.storage.give(pl, plugin.crates.key(what.equals("rare") ? Power.Rarity.RARE : Power.Rarity.EPIC, 1));
                    }
                    default -> plugin.events.giveBooster(p, what, 1);
                }
                pl.playSound(pl.getLocation(), Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 1, 1.2f);
                pl.sendActionBar(Component.text("Bought: " + w[2], NamedTextColor.AQUA));
                tokenShop(pl);
            });
        }
        mm.set(m, 22, Menus.item(Material.ARROW, Menus.t("Back", NamedTextColor.GRAY), List.of()), c -> mm.shop(pl));
        pl.openInventory(m.inv);
    }

    // ---------------------------------------------------------------- rebirth

    int rebirthRank(Profile p) {
        return Math.min(plugin.econ.maxRank, 15 + 5 * p.rebirths);
    }

    boolean canRebirth(Profile p) {
        return p.rank >= rebirthRank(p);
    }

    void rebirthMenu(Player pl) {
        Profile p = plugin.profiles.get(pl);
        Menus mm = plugin.menus;
        Menus.Menu m = mm.open(pl, 3, "Rebirth");
        int next = p.rebirths + 1;
        mm.set(m, 11, Menus.item(Material.BARRIER, Menus.t("Starts over", NamedTextColor.RED).decorate(TextDecoration.BOLD),
                List.of(Menus.t("Rank back to 1", NamedTextColor.GRAY), Menus.t("Money and the Gen Bank to $0", NamedTextColor.GRAY),
                        Menus.t("What you put in your gang bank" + (plugin.gangs.parked(p.id) > 0 ? " (" + Econ.money(plugin.gangs.parked(p.id)) + ")" : ""), NamedTextColor.GRAY),
                        Menus.t("Efficiency and Fortune back to the start", NamedTextColor.GRAY), Menus.t("Your gens (you get a new Coal Gen)", NamedTextColor.GRAY))), null);
        mm.set(m, 15, Menus.item(Material.CHEST, Menus.t("You keep", NamedTextColor.GREEN).decorate(TextDecoration.BOLD),
                List.of(Menus.t("Tokens and enchants, powers, pets", NamedTextColor.GRAY), Menus.t("Workers, clones, machines, vehicles", NamedTextColor.GRAY),
                        Menus.t("Cosmetics, keys and boosters", NamedTextColor.GRAY))), null);
        List<Component> lore = new ArrayList<>();
        lore.add(Menus.t("Rebirth " + next + ":", NamedTextColor.GOLD));
        lore.add(Menus.t("Money x" + fmt(1 + 0.5 * next) + " forever (now x" + fmt(1 + 0.5 * p.rebirths) + ")", NamedTextColor.GREEN));
        lore.add(Menus.t("Tokens x" + fmt(1 + 0.25 * next) + " forever", NamedTextColor.AQUA));
        lore.add(Menus.t("+" + (500 * next) + " tokens and an Epic Crate Key now", NamedTextColor.YELLOW));
        lore.add(Menus.t("✪" + next + " next to your name", NamedTextColor.GOLD));
        if (canRebirth(p)) lore.add(Menus.t("Tap to rebirth!", NamedTextColor.LIGHT_PURPLE));
        else lore.add(Menus.t("Needs Rank " + rebirthRank(p) + " (you're Rank " + p.rank + ")", NamedTextColor.RED));
        ItemStack star = Menus.item(Material.NETHER_STAR, Menus.t("REBIRTH", NamedTextColor.GOLD).decorate(TextDecoration.BOLD), lore);
        star.editMeta(x -> x.setEnchantmentGlintOverride(true));
        mm.set(m, 13, star, c -> {
            if (!canRebirth(p)) {
                plugin.deny(pl, "Rebirth needs Rank " + rebirthRank(p));
                return;
            }
            if (plugin.bounties.hasPlaced(p.id)) {
                plugin.deny(pl, "You have a bounty out. Rebirth once it's claimed or refunded (/bounty)");
                return;
            }
            confirm(pl);
        });
        mm.set(m, 22, Menus.item(Material.ARROW, Menus.t("Back", NamedTextColor.GRAY), List.of()), c -> mm.rankup(pl));
        pl.openInventory(m.inv);
    }

    private void confirm(Player pl) {
        Menus mm = plugin.menus;
        Menus.Menu m = mm.open(pl, 3, "Rebirth: are you sure?");
        mm.set(m, 11, Menus.item(Material.LIME_CONCRETE, Menus.t("YES, REBIRTH", NamedTextColor.GREEN).decorate(TextDecoration.BOLD),
                List.of(Menus.t("Back to Rank 1 with a permanent boost", NamedTextColor.GRAY))), c -> {
            pl.closeInventory();
            rebirth(pl);
        });
        mm.set(m, 15, Menus.item(Material.RED_CONCRETE, Menus.t("No, not yet", NamedTextColor.RED).decorate(TextDecoration.BOLD), List.of()), c -> rebirthMenu(pl));
        pl.openInventory(m.inv);
    }

    void rebirth(Player pl) {
        Profile p = plugin.profiles.get(pl);
        if (!canRebirth(p)) return;
        if (plugin.bounties.hasPlaced(p.id)) { // the refund would land after the reset and carry money through it
            plugin.deny(pl, "You have a bounty out. Rebirth once it's claimed or refunded (/bounty)");
            return;
        }
        plugin.gangs.reborn(p.id);
        plugin.bounties.reborn(p.id);
        World w = plugin.world;
        for (Profile.Gen g : new ArrayList<>(p.gens)) {
            plugin.plots.removeGenLabel(p, g);
            w.getBlockAt(g.x, g.y, g.z).setType(Material.AIR, false);
        }
        p.gens.clear();
        ItemStack[] inv = pl.getInventory().getContents();
        for (int i = 0; i < inv.length; i++)
            if (inv[i] != null && inv[i].hasItemMeta() && inv[i].getItemMeta().getPersistentDataContainer().has(plugin.genKey)) pl.getInventory().setItem(i, null);
        plugin.storage.removeGens(pl.getUniqueId());
        p.rebirths++;
        p.rank = 1;
        p.balance = 0;
        p.bank = 0;
        p.eff = 1;
        p.fortune = 0;
        plugin.events.addTokens(p, 500.0 * p.rebirths);
        plugin.storage.give(pl, plugin.plots.genItem(1));
        plugin.storage.give(pl, plugin.crates.key(Power.Rarity.EPIC, 1));
        plugin.plots.refreshPatch(w, p);
        plugin.givePickaxe(pl);
        plugin.listName(pl);
        plugin.clones.online(pl);
        pl.showTitle(Title.title(Component.text("REBIRTH " + p.rebirths + "!", NamedTextColor.GOLD, TextDecoration.BOLD),
                Component.text("Money x" + fmt(1 + 0.5 * p.rebirths) + " • Tokens x" + fmt(1 + 0.25 * p.rebirths), NamedTextColor.YELLOW)));
        pl.playSound(pl.getLocation(), Sound.UI_TOAST_CHALLENGE_COMPLETE, 1, 0.8f);
        pl.getWorld().spawnParticle(Particle.TOTEM_OF_UNDYING, pl.getLocation().add(0, 1, 0), 80, 0.5, 1, 0.5, 0.4);
        Bukkit.broadcast(Component.text("✪ " + pl.getName() + " was reborn! Rebirth " + p.rebirths + " - money x" + fmt(1 + 0.5 * p.rebirths) + " forever.",
                NamedTextColor.GOLD, TextDecoration.BOLD));
        pl.sendMessage(Component.text("Place your new Coal Gen on your plot (/plot). Rank up again - everything pays more now!", NamedTextColor.YELLOW));
    }

    static String fmt(double v) {
        return v == Math.floor(v) ? String.valueOf((long) v) : String.format(java.util.Locale.ROOT, "%.2f", v).replaceAll("0+$", "");
    }
}
