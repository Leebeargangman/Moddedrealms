package net.moddedrealms.box;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.ItemFlag;

/** Chest menus (they work the same for Bedrock players through Geyser). */
final class Menus {

    static final class Menu implements InventoryHolder {
        Inventory inv;
        final Map<Integer, Consumer<ClickType>> actions = new HashMap<>();

        @Override
        public Inventory getInventory() {
            return inv;
        }
    }

    private final BoxPlugin plugin;

    Menus(BoxPlugin plugin) {
        this.plugin = plugin;
    }

    static ItemStack item(Material m, Component name, List<Component> lore) {
        ItemStack it = new ItemStack(m);
        it.editMeta(meta -> {
            meta.displayName(name.decoration(TextDecoration.ITALIC, false));
            List<Component> l = new ArrayList<>();
            for (Component c : lore) l.add(c.decoration(TextDecoration.ITALIC, false));
            meta.lore(l);
            meta.addItemFlags(ItemFlag.values());
        });
        return it;
    }

    static Component t(String s, TextColor c) {
        return Component.text(s, c);
    }

    private Menu open(Player p, int rows, String title) {
        Menu m = new Menu();
        m.inv = Bukkit.createInventory(m, rows * 9, Component.text(title));
        ItemStack pane = item(Material.GRAY_STAINED_GLASS_PANE, Component.text(" "), List.of());
        for (int i = 0; i < rows * 9; i++) m.inv.setItem(i, pane);
        return m;
    }

    private void set(Menu m, int slot, ItemStack it, Consumer<ClickType> action) {
        m.inv.setItem(slot, it);
        if (action != null) m.actions.put(slot, action);
    }

    // ---------------------------------------------------------------- main

    void main(Player pl) {
        Profile p = plugin.profiles.get(pl);
        Menu m = open(pl, 3, "Box");
        set(m, 10, item(Material.DIAMOND_PICKAXE, t("Shop", NamedTextColor.AQUA).decorate(TextDecoration.BOLD),
                List.of(t("Pickaxe, gens, guns, Power Orbs", NamedTextColor.GRAY))), c -> shop(pl));
        set(m, 11, item(Material.NETHER_STAR, t("Rank Up", NamedTextColor.LIGHT_PURPLE).decorate(TextDecoration.BOLD),
                List.of(t("Rank " + p.rank + " → " + (p.rank + 1), NamedTextColor.GRAY))), c -> rankup(pl));
        set(m, 12, item(Material.IRON_PICKAXE, t("Workers & Clones", NamedTextColor.GREEN).decorate(TextDecoration.BOLD),
                List.of(t("Miners, a collector, and copies of you", NamedTextColor.GRAY))), c -> workers(pl));
        Power pw = Power.byId(p.power);
        set(m, 13, item(pw == null ? Material.ENDER_EYE : pw.icon, t("Powers", NamedTextColor.DARK_PURPLE).decorate(TextDecoration.BOLD),
                List.of(t(pw == null ? "No power yet" : pw.label + " (" + pw.rarity.label + ")", NamedTextColor.GRAY),
                        t("Power Orbs: " + p.orbs, NamedTextColor.LIGHT_PURPLE))), c -> powers(pl));
        set(m, 14, item(Material.FIREWORK_ROCKET, t("Cosmetics", NamedTextColor.LIGHT_PURPLE).decorate(TextDecoration.BOLD),
                List.of(t("Trails, auras, kill effects, titles", NamedTextColor.GRAY))), c -> cosmetics(pl, null));
        set(m, 15, item(Material.GOLD_BLOCK, t("My Plot", NamedTextColor.GOLD).decorate(TextDecoration.BOLD),
                List.of(t("Your gens and workers", NamedTextColor.GRAY))), c -> plugin.toPlot(pl));
        set(m, 16, item(Material.COMPASS, t("Spawn", NamedTextColor.YELLOW).decorate(TextDecoration.BOLD),
                List.of(t("The mines, the Ore Golem, the Battle Pit", NamedTextColor.GRAY))), c -> plugin.toSpawn(pl));
        set(m, 20, item(Material.MINECART, t("Garage", NamedTextColor.GOLD).decorate(TextDecoration.BOLD),
                List.of(t("Mining machines and vehicles", NamedTextColor.GRAY))), c -> garage(pl));
        set(m, 24, item(Material.GOLD_INGOT, t("Gen Bank", NamedTextColor.GOLD).decorate(TextDecoration.BOLD),
                List.of(t("In the bank: " + Econ.money(p.bank), NamedTextColor.GRAY), t(plugin.bank.open() ? "Visit the Bank Teller to deposit" : "Not open yet", NamedTextColor.DARK_GRAY))), null);
        set(m, 22, item(Material.ENDER_PEARL, t("Other games", NamedTextColor.WHITE).decorate(TextDecoration.BOLD),
                List.of(t("Back to the hub", NamedTextColor.GRAY))), c -> {
            pl.closeInventory();
            plugin.toHub(pl);
        });
        pl.openInventory(m.inv);
    }

    // ---------------------------------------------------------------- shop

    void shop(Player pl) {
        Profile p = plugin.profiles.get(pl);
        Econ e = plugin.econ;
        Menu m = open(pl, 6, "Shop - " + Econ.money(p.balance));
        // pickaxe
        if (p.eff < e.maxEff) {
            double cost = e.effCost(p.eff);
            set(m, 11, item(Material.GOLDEN_PICKAXE, t("Efficiency " + (p.eff + 1), NamedTextColor.AQUA),
                    List.of(t("Mine faster", NamedTextColor.GRAY), price(p, cost))), c -> {
                if (buy(pl, p, cost)) {
                    p.eff++;
                    plugin.givePickaxe(pl);
                }
                shop(pl);
            });
        } else set(m, 11, item(Material.GOLDEN_PICKAXE, t("Efficiency MAX", NamedTextColor.AQUA), List.of()), null);
        if (p.fortune < e.maxFortune) {
            double cost = e.fortuneCost(p.fortune);
            set(m, 12, item(Material.EMERALD, t("Fortune " + (p.fortune + 1), NamedTextColor.GREEN),
                    List.of(t("+20% money per block (now +" + p.fortune * 20 + "%)", NamedTextColor.GRAY), price(p, cost))), c -> {
                if (buy(pl, p, cost)) {
                    p.fortune++;
                    plugin.givePickaxe(pl);
                }
                shop(pl);
            });
        } else set(m, 12, item(Material.EMERALD, t("Fortune MAX", NamedTextColor.GREEN), List.of()), null);
        // gear for King of the Hill
        double sword = Math.max(500, e.rankCost(p.rank + 1) * 0.25);
        set(m, 14, item(Material.NETHERITE_SWORD, t("Fighter kit", NamedTextColor.RED),
                List.of(t("Sword + armour for King of the Hill", NamedTextColor.GRAY), t("Gets better with your rank", NamedTextColor.GRAY),
                        price(p, sword))), c -> {
            if (buy(pl, p, sword)) plugin.giveKit(pl, p);
            shop(pl);
        });
        set(m, 13, item(Material.BREAD, t("Bread x16", NamedTextColor.GOLD), List.of(t("Box has hunger: eat to heal", NamedTextColor.GRAY), price(p, 20))), c -> {
            if (buy(pl, p, 20)) pl.getInventory().addItem(new ItemStack(Material.BREAD, 16));
            shop(pl);
        });
        set(m, 17, item(Material.GOLDEN_CARROT, t("Golden Carrots x16", NamedTextColor.GOLD), List.of(t("Fills you up for longest", NamedTextColor.GRAY), price(p, 150))), c -> {
            if (buy(pl, p, 150)) pl.getInventory().addItem(new ItemStack(Material.GOLDEN_CARROT, 16));
            shop(pl);
        });
        set(m, 15, item(Material.COOKED_BEEF, t("Steak x16", NamedTextColor.GOLD), List.of(price(p, 50))), c -> {
            if (buy(pl, p, 50)) pl.getInventory().addItem(new ItemStack(Material.COOKED_BEEF, 16));
            shop(pl);
        });
        // gens
        for (int tier = 1; tier <= 8; tier++) {
            int slot = 27 + tier - 1 + (tier > 4 ? 1 : 0);
            int tt = tier;
            double cost = e.genCost(tier);
            boolean locked = p.rank < e.genRank(tier);
            List<Component> lore = new ArrayList<>();
            lore.add(t("Makes " + Econ.money(e.genRate(tier)) + " every 5 s", NamedTextColor.GREEN));
            lore.add(t("Gens: " + p.gens.size() + "/" + e.maxGens(p), NamedTextColor.GRAY));
            lore.add(locked ? t("Needs Rank " + e.genRank(tier), NamedTextColor.RED) : price(p, cost));
            set(m, slot, item(locked ? Material.BARRIER : Plots.GEN_BLOCKS[tier - 1],
                    t(Plots.GEN_NAMES[tier - 1] + " Gen", NamedTextColor.YELLOW).decorate(TextDecoration.BOLD), lore), c -> {
                if (locked) {
                    plugin.deny(pl, "That gen needs Rank " + e.genRank(tt) + ".");
                    return;
                }
                if (p.gens.size() + countGenItems(pl) >= e.maxGens(p)) {
                    plugin.deny(pl, "You can have " + e.maxGens(p) + " gens at your rank. Rank up for more!");
                    return;
                }
                if (buy(pl, p, cost)) {
                    pl.getInventory().addItem(plugin.plots.genItem(tt));
                    pl.sendMessage(t("Bought a " + Plots.GEN_NAMES[tt - 1] + " Gen! Place it on your plot: /plot", NamedTextColor.GREEN));
                }
                shop(pl);
            });
        }
        // medical supplies (they work in the Dungeon)
        double rc = Math.max(1, e.rankCost(Math.min(e.maxRank, p.rank + 1)));
        int ms = 19;
        for (Medical.Kind k : Medical.Kind.values()) {
            double cost = Math.max(60, rc * switch (k) {
                case BANDAGE, TOURNIQUET -> 0.01;
                case MORPHINE -> 0.02;
                case TRANSFUSION -> 0.04;
                case MEDKIT -> 0.05;
            });
            int amount = k == Medical.Kind.BANDAGE ? 4 : 1;
            set(m, ms++, item(k.material, t(k.label + (amount > 1 ? " x" + amount : ""), NamedTextColor.RED).decorate(TextDecoration.BOLD),
                    List.of(t(k.description, NamedTextColor.GRAY), t("For the Dungeon", NamedTextColor.DARK_GRAY), price(p, cost))), c -> {
                if (buy(pl, p, cost)) pl.getInventory().addItem(plugin.medical.item(k, amount));
                shop(pl);
            });
        }
        // power orbs
        double orb = Math.max(2500, e.rankCost(Math.min(e.maxRank, p.rank + 1)) * 0.35);
        set(m, 16, item(Material.ENDER_EYE, t("Power Orb", NamedTextColor.LIGHT_PURPLE).decorate(TextDecoration.BOLD),
                List.of(t("A random superpower: Common to Mythical", NamedTextColor.GRAY), t("Same power again = it levels up", NamedTextColor.GRAY),
                        t("You have " + p.orbs, NamedTextColor.LIGHT_PURPLE), price(p, orb))), c -> {
            if (buy(pl, p, orb)) {
                p.orbs++;
                pl.sendMessage(t("Bought a Power Orb! Open it in the Powers menu.", NamedTextColor.LIGHT_PURPLE));
            }
            shop(pl);
        });
        // guns and bullets
        for (int g = 0; g < Guns.TIERS.length; g++) {
            Guns.Tier tier = Guns.TIERS[g];
            int gg = g;
            boolean locked = p.rank < tier.rank();
            double gc = plugin.guns.gunCost(g), bc = plugin.guns.bulletCost(g);
            set(m, 37 + g + (g > 2 ? 1 : 0) - 1 + 1, item(locked ? Material.BARRIER : tier.gun(), t(tier.name() + " Gun", tier.color()).decorate(TextDecoration.BOLD),
                    List.of(t("Fires like a " + (plugin.guns.defs.containsKey(tier.twGun()) ? plugin.guns.defs.get(tier.twGun()).name : tier.twGun()), NamedTextColor.GRAY),
                            locked ? t("Needs Rank " + tier.rank(), NamedTextColor.RED) : price(p, gc),
                            t("Right-click: buy gun • Shift-click: 32 bullets (" + Econ.money(bc * 32) + ")", NamedTextColor.DARK_GRAY))), c -> {
                if (locked) {
                    plugin.deny(pl, "The " + tier.name() + " Gun needs Rank " + tier.rank());
                    return;
                }
                if (c.isShiftClick()) {
                    if (buy(pl, p, bc * 32)) pl.getInventory().addItem(plugin.guns.bullets(gg, 32));
                } else if (buy(pl, p, gc)) {
                    pl.getInventory().addItem(plugin.guns.gun(gg));
                    pl.getInventory().addItem(plugin.guns.bullets(gg, 32));
                    pl.sendMessage(t("Bought a " + tier.name() + " Gun (+32 bullets)! Q to load it, right-click to shoot, sneak to aim.", tier.color()));
                }
                shop(pl);
            });
        }
        set(m, 49, item(Material.ARROW, t("Back", NamedTextColor.GRAY), List.of()), c -> main(pl));
        pl.openInventory(m.inv);
    }

    // ---------------------------------------------------------------- the garage: machines and vehicles

    void garage(Player pl) {
        Profile p = plugin.profiles.get(pl);
        Menu m = open(pl, 4, "Garage - " + Econ.money(p.balance));
        set(m, 4, item(Material.BOOK, t("Machines & vehicles", NamedTextColor.GOLD).decorate(TextDecoration.BOLD),
                List.of(t("Machines go on your plot and mine for you", NamedTextColor.GRAY), t("Vehicles: buy once, spawn any time", NamedTextColor.GRAY),
                        t("Machines: " + p.machines.size() + "/" + plugin.machines.max(p), NamedTextColor.GRAY))), null);
        int slot = 10;
        for (Machines.Type mt : Machines.Type.values()) {
            double cost = plugin.machines.cost(mt);
            boolean locked = p.rank < mt.rank;
            set(m, slot, item(locked ? Material.BARRIER : mt.icon, t(mt.label, NamedTextColor.GOLD).decorate(TextDecoration.BOLD),
                    List.of(t("Mining machine for your plot", NamedTextColor.GRAY), t("Pays " + (int) mt.mult + "x a block of your best mine every 10 s", NamedTextColor.GRAY),
                            t("Right-click: collect • sneak + right-click: upgrade", NamedTextColor.DARK_GRAY), t("Sneak + left-click: pick it up", NamedTextColor.DARK_GRAY),
                            locked ? t("Needs Rank " + mt.rank, NamedTextColor.RED) : price(p, cost))), c -> {
                if (locked) {
                    plugin.deny(pl, "The " + mt.label + " needs Rank " + mt.rank);
                    return;
                }
                if (p.machines.size() >= plugin.machines.max(p)) {
                    plugin.deny(pl, "You can have " + plugin.machines.max(p) + " machines at your rank");
                    return;
                }
                if (buy(pl, p, cost)) {
                    pl.getInventory().addItem(plugin.machines.item(mt));
                    pl.sendMessage(t("Bought a " + mt.label + "! Place it on your plot (/plot).", NamedTextColor.GOLD));
                }
                garage(pl);
            });
            slot += 2;
        }
        slot = 19;
        for (Vehicles.Type vt : Vehicles.Type.values()) {
            boolean owned = p.vehicles.contains(vt.name());
            boolean locked = p.rank < vt.rank;
            double cost = plugin.vehicles.cost(vt);
            List<Component> lore = new ArrayList<>();
            lore.add(t(switch (vt) {
                case MINE_KART -> "Quick little kart";
                case QUAD_BIKE -> "Fast, and jumps (space)";
                case HOVER_DRILL -> "Hovers (space to climb) and drills through mines";
            }, NamedTextColor.GRAY));
            lore.add(owned ? t("Click to ride!", NamedTextColor.GREEN) : locked ? t("Needs Rank " + vt.rank, NamedTextColor.RED) : price(p, cost));
            set(m, slot, item(locked && !owned ? Material.BARRIER : vt.icon, t(vt.label, owned ? NamedTextColor.GREEN : NamedTextColor.YELLOW).decorate(TextDecoration.BOLD), lore), c -> {
                if (!owned) {
                    if (locked) {
                        plugin.deny(pl, "The " + vt.label + " needs Rank " + vt.rank);
                        return;
                    }
                    if (!buy(pl, p, cost)) return;
                    p.vehicles.add(vt.name());
                }
                pl.closeInventory();
                plugin.vehicles.spawn(pl, vt);
            });
            slot += 2;
        }
        set(m, 31, item(Material.ARROW, t("Back", NamedTextColor.GRAY), List.of()), c -> main(pl));
        pl.openInventory(m.inv);
    }

    // ---------------------------------------------------------------- Frostpeak's shop: the four best gens

    void frostShop(Player pl) {
        Profile p = plugin.profiles.get(pl);
        Econ e = plugin.econ;
        Menu m = open(pl, 3, "Frost Shop - " + Econ.money(p.balance));
        for (int tier = 9; tier <= 12; tier++) {
            int tt = tier;
            double cost = e.genCost(tier);
            boolean locked = p.rank < e.genRank(tier);
            List<Component> lore = new ArrayList<>();
            lore.add(t("Makes " + Econ.money(e.genRate(tier)) + " every 5 s", NamedTextColor.GREEN));
            lore.add(t("Gens: " + p.gens.size() + "/" + e.maxGens(p), NamedTextColor.GRAY));
            lore.add(locked ? t("Needs Rank " + e.genRank(tier), NamedTextColor.RED) : price(p, cost));
            set(m, 10 + (tier - 9) * 2, item(locked ? Material.BARRIER : Plots.GEN_BLOCKS[tier - 1],
                    t(Plots.GEN_NAMES[tier - 1] + " Gen", NamedTextColor.AQUA).decorate(TextDecoration.BOLD), lore), c -> {
                if (locked) {
                    plugin.deny(pl, "That gen needs Rank " + e.genRank(tt) + ".");
                    return;
                }
                if (p.gens.size() + countGenItems(pl) >= e.maxGens(p)) {
                    plugin.deny(pl, "You can have " + e.maxGens(p) + " gens at your rank. Rank up for more!");
                    return;
                }
                if (buy(pl, p, cost)) {
                    pl.getInventory().addItem(plugin.plots.genItem(tt));
                    pl.sendMessage(t("Bought a " + Plots.GEN_NAMES[tt - 1] + " Gen! Place it on your plot: /plot", NamedTextColor.AQUA));
                }
                frostShop(pl);
            });
        }
        set(m, 22, item(Material.ARROW, t("Back", NamedTextColor.GRAY), List.of()), c -> main(pl));
        pl.openInventory(m.inv);
    }

    // ---------------------------------------------------------------- powers

    void powers(Player pl) {
        Profile p = plugin.profiles.get(pl);
        Menu m = open(pl, 6, "Powers - " + p.orbs + " Power Orbs");
        int slot = 10;
        for (Power pw : Power.values()) {
            if (slot % 9 == 8) slot += 2;
            int lvl = p.powers.getOrDefault(pw.name(), 0);
            boolean active = pw.name().equals(p.power);
            List<Component> lore = new ArrayList<>();
            lore.add(t(pw.rarity.label, pw.rarity.color));
            for (int i = 0; i < 4; i++) lore.add(t("• " + pw.abilities[i] + " (" + pw.cooldowns[i] + "s)", NamedTextColor.GRAY));
            lore.add(t("Passive: " + pw.passive, NamedTextColor.GREEN));
            lore.add(lvl == 0 ? t("Not unlocked - roll Power Orbs!", NamedTextColor.RED)
                    : active ? t("EQUIPPED • Level " + lvl, NamedTextColor.GOLD) : t("Level " + lvl + " • Click to equip", NamedTextColor.YELLOW));
            ItemStack it = item(lvl == 0 ? Material.GRAY_DYE : pw.icon, t(pw.label, lvl == 0 ? NamedTextColor.DARK_GRAY : pw.color).decorate(TextDecoration.BOLD), lore);
            if (active) it.editMeta(mm -> mm.setEnchantmentGlintOverride(true));
            set(m, slot++, it, lvl == 0 ? null : c -> {
                plugin.powers.equip(pl, pw.name());
                powers(pl);
            });
        }
        set(m, 48, item(Material.ENDER_EYE, t("Open a Power Orb", NamedTextColor.LIGHT_PURPLE).decorate(TextDecoration.BOLD),
                List.of(t("You have " + p.orbs, NamedTextColor.GRAY), t("Common 50% • Rare 28% • Epic 15%", NamedTextColor.DARK_GRAY),
                        t("Legendary 5.5% • Mythical 1.5%", NamedTextColor.DARK_GRAY), t("Buy more in the Shop", NamedTextColor.DARK_GRAY))), c -> {
            pl.closeInventory();
            plugin.powers.openOrb(pl, false);
        });
        set(m, 50, item(Material.ARROW, t("Back", NamedTextColor.GRAY), List.of()), c -> main(pl));
        pl.openInventory(m.inv);
    }

    // ---------------------------------------------------------------- cosmetics

    void cosmetics(Player pl, Cosmetics.Type type) {
        Profile p = plugin.profiles.get(pl);
        if (type == null) {
            Menu m = open(pl, 3, "Cosmetics");
            int slot = 10;
            Material[] icons = {Material.BLAZE_POWDER, Material.GOLDEN_HELMET, Material.TNT, Material.NAME_TAG};
            for (Cosmetics.Type ty : Cosmetics.Type.values()) {
                Cosmetics.Cos eq = plugin.cosmetics.equipped(p, ty);
                set(m, slot, item(icons[ty.ordinal()], t(ty.label, NamedTextColor.LIGHT_PURPLE).decorate(TextDecoration.BOLD),
                        List.of(t(eq == null ? "None equipped" : "Equipped: " + eq.name(), NamedTextColor.GRAY))), c -> cosmetics(pl, ty));
                slot += 2;
            }
            set(m, 22, item(Material.ARROW, t("Back", NamedTextColor.GRAY), List.of()), c -> main(pl));
            pl.openInventory(m.inv);
            return;
        }
        Menu m = open(pl, 3, type.label + " - " + Econ.money(p.balance));
        int slot = 10;
        for (Cosmetics.Cos cos : Cosmetics.ALL.values()) {
            if (cos.type() != type) continue;
            if (slot % 9 == 8) slot += 2;
            boolean owned = p.cosmetics.contains(cos.id());
            boolean on = cos.equals(plugin.cosmetics.equipped(p, type));
            double price = plugin.cosmetics.price(cos);
            boolean earned = Cosmetics.earnedOnly(cos);
            ItemStack it = item(cos.icon(), t(cos.name(), cos.color()).decorate(TextDecoration.BOLD),
                    List.of(t(cos.rarity().label, cos.rarity().color),
                            owned ? t(on ? "EQUIPPED - click to take off" : "Click to equip", on ? NamedTextColor.GOLD : NamedTextColor.YELLOW)
                                    : earned ? t("Only for the best fighter against the Wither Storm", NamedTextColor.DARK_PURPLE) : price(p, price)));
            if (on) it.editMeta(mm -> mm.setEnchantmentGlintOverride(true));
            set(m, slot++, it, c -> {
                if (!owned && earned) return;
                if (!owned) {
                    if (!buy(pl, p, price)) return;
                    p.cosmetics.add(cos.id());
                }
                plugin.cosmetics.equip(p, cos, !on);
                plugin.listName(pl);
                cosmetics(pl, type);
            });
        }
        set(m, 22, item(Material.ARROW, t("Back", NamedTextColor.GRAY), List.of()), c -> cosmetics(pl, null));
        pl.openInventory(m.inv);
    }

    int countGenItems(Player pl) {
        int n = 0;
        for (ItemStack it : pl.getInventory().getContents())
            if (it != null && it.hasItemMeta() && it.getItemMeta().getPersistentDataContainer().has(plugin.genKey)) n += it.getAmount();
        return n;
    }

    private Component price(Profile p, double cost) {
        return t("Cost: " + Econ.money(cost), p.balance >= cost ? NamedTextColor.GREEN : NamedTextColor.RED);
    }

    private boolean buy(Player pl, Profile p, double cost) {
        if (!p.take(cost)) {
            plugin.deny(pl, "You need " + Econ.money(cost - p.balance) + " more.");
            return false;
        }
        pl.playSound(pl.getLocation(), Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 1, 1.2f);
        return true;
    }

    // ---------------------------------------------------------------- rank up

    void rankup(Player pl) {
        Profile p = plugin.profiles.get(pl);
        Econ e = plugin.econ;
        Menu m = open(pl, 3, "Rank Up");
        if (p.rank >= e.maxRank) {
            set(m, 13, item(Material.NETHER_STAR, t("MAX RANK!", NamedTextColor.LIGHT_PURPLE).decorate(TextDecoration.BOLD), List.of()), null);
        } else {
            double cost = e.rankCost(p.rank + 1);
            List<Component> lore = new ArrayList<>();
            lore.add(t("Rank " + p.rank + " → " + (p.rank + 1), NamedTextColor.GRAY));
            lore.add(t("+10% money from everything", NamedTextColor.GREEN));
            for (Mines.Mine mine : plugin.mines.list)
                if (Mines.rankFor(mine.n) == p.rank + 1) lore.add(t("Unlocks Mine #" + mine.n + " (" + mine.ore + ")", NamedTextColor.AQUA));
            for (int tier = 1; tier <= e.genTiers; tier++)
                if (e.genRank(tier) == p.rank + 1) lore.add(t("Unlocks the " + Plots.GEN_NAMES[tier - 1] + " Gen", NamedTextColor.YELLOW));
            if (e.maxMinersAt(p.rank + 1) > e.maxMiners(p)) lore.add(t("+1 miner slot", NamedTextColor.GREEN));
            lore.add(t("+1 gen slot", NamedTextColor.GREEN));
            lore.add(price(p, cost));
            lore.add(t("Shift-click: rank up as many times as you can", NamedTextColor.DARK_GRAY));
            set(m, 13, item(Material.NETHER_STAR, t("Rank Up!", NamedTextColor.LIGHT_PURPLE).decorate(TextDecoration.BOLD), lore), c -> {
                int n = 0;
                while (p.rank < e.maxRank && p.balance >= e.rankCost(p.rank + 1)) {
                    plugin.doRankup(pl, p);
                    n++;
                    if (!c.isShiftClick()) break;
                }
                if (n == 0) plugin.deny(pl, "You need " + Econ.money(e.rankCost(p.rank + 1) - p.balance) + " more.");
                rankup(pl);
            });
        }
        set(m, 22, item(Material.ARROW, t("Back", NamedTextColor.GRAY), List.of()), c -> main(pl));
        pl.openInventory(m.inv);
    }

    // ---------------------------------------------------------------- workers

    void workers(Player pl) {
        Profile p = plugin.profiles.get(pl);
        Econ e = plugin.econ;
        Menu m = open(pl, 4, "Workers & Clones - " + Econ.money(p.balance));
        int miners = p.count("miner");
        if (miners < e.maxMiners(p)) {
            double cost = e.minerHireCost(miners);
            set(m, 1, item(Material.DIAMOND_PICKAXE, t("Hire a Miner", NamedTextColor.GREEN).decorate(TextDecoration.BOLD),
                    List.of(t("Mines on your plot all by itself", NamedTextColor.GRAY), t("Pays like your best mine", NamedTextColor.GRAY),
                            t("Miners: " + miners + "/" + e.maxMiners(p), NamedTextColor.GRAY), price(p, cost))), c -> {
                if (buy(pl, p, cost)) {
                    p.workers.add(new Profile.Worker("miner", 1));
                    plugin.plots.respawnWorkers(pl.getWorld(), p);
                    pl.sendMessage(t("Hired a miner! Watch it work on your plot: /plot", NamedTextColor.GREEN));
                }
                workers(pl);
            });
        } else set(m, 1, item(Material.BARRIER, t("Miner slots full", NamedTextColor.RED),
                List.of(t("Miners: " + miners + "/" + e.maxMiners(p), NamedTextColor.GRAY), t("Rank up for more", NamedTextColor.GRAY))), null);
        if (p.count("collector") == 0) {
            double cost = e.collectorHire;
            set(m, 4, item(Material.HOPPER, t("Hire a Collector", NamedTextColor.GREEN).decorate(TextDecoration.BOLD),
                    List.of(t("Empties your gens into your balance", NamedTextColor.GRAY), t("so you never have to", NamedTextColor.GRAY),
                            price(p, cost))), c -> {
                if (buy(pl, p, cost)) {
                    p.workers.add(new Profile.Worker("collector", 1));
                    plugin.plots.respawnWorkers(pl.getWorld(), p);
                    pl.sendMessage(t("Hired a collector! Your gens empty themselves now.", NamedTextColor.GREEN));
                }
                workers(pl);
            });
        }
        int clones = p.clones, maxClones = plugin.clones.max(p);
        if (maxClones == 0) set(m, 7, item(Material.BARRIER, t("Clones", NamedTextColor.AQUA).decorate(TextDecoration.BOLD),
                List.of(t("Copies of you that mine and fight", NamedTextColor.GRAY), t("Unlocks at Rank 3", NamedTextColor.RED))), null);
        else if (clones < maxClones) {
            double cost = plugin.clones.cost(clones);
            set(m, 7, item(Material.PLAYER_HEAD, t("Make a Clone", NamedTextColor.AQUA).decorate(TextDecoration.BOLD),
                    List.of(t("A copy of you that follows you,", NamedTextColor.GRAY), t("mines the cube you're by (half pay),", NamedTextColor.GRAY),
                            t("fights the Ore Golem and in the Battle Pit", NamedTextColor.GRAY), t("Clones: " + clones + "/" + maxClones, NamedTextColor.GRAY),
                            price(p, cost))), c -> {
                if (buy(pl, p, cost)) {
                    p.clones++;
                    plugin.clones.online(pl);
                    pl.sendMessage(t("You made a clone! It follows you around.", NamedTextColor.AQUA));
                }
                workers(pl);
            });
        } else set(m, 7, item(Material.PLAYER_HEAD, t("Clones: " + clones + "/" + maxClones, NamedTextColor.AQUA),
                List.of(t("More clones at higher ranks (max 6)", NamedTextColor.GRAY))), null);
        int slot = 18;
        int idx = 0;
        for (Profile.Worker w : p.workers) {
            if (slot > 26) break;
            int i = idx++;
            boolean max = w.level >= e.workerMaxLevel;
            double cost = e.workerUpgradeCost(i, w.level);
            String what = w.type.equals("miner") ? "Miner" : "Collector";
            String speed = w.type.equals("miner") ? String.format("a block every %.1f s", e.minerSeconds(w.level))
                    : String.format("collects every %.0f s", e.collectorSeconds(w.level));
            set(m, slot++, item(w.type.equals("miner") ? Material.IRON_PICKAXE : Material.HOPPER,
                    t(what + " - Level " + w.level, NamedTextColor.YELLOW),
                    List.of(t(speed, NamedTextColor.GRAY), max ? t("MAX LEVEL", NamedTextColor.LIGHT_PURPLE) : t("Click to upgrade", NamedTextColor.GRAY),
                            max ? Component.empty() : price(p, cost))), c -> {
                if (!max && buy(pl, p, cost)) {
                    w.level++;
                    plugin.plots.respawnWorkers(pl.getWorld(), p);
                }
                workers(pl);
            });
        }
        set(m, 31, item(Material.ARROW, t("Back", NamedTextColor.GRAY), List.of()), c -> main(pl));
        pl.openInventory(m.inv);
    }
}
