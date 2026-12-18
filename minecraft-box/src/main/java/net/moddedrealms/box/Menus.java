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

    Menu open(Player p, int rows, String title) {
        Menu m = new Menu();
        m.inv = Bukkit.createInventory(m, rows * 9, Component.text(title));
        ItemStack pane = item(Material.GRAY_STAINED_GLASS_PANE, Component.text(" "), List.of());
        for (int i = 0; i < rows * 9; i++) m.inv.setItem(i, pane);
        return m;
    }

    void set(Menu m, int slot, ItemStack it, Consumer<ClickType> action) {
        m.inv.setItem(slot, it);
        if (action != null) m.actions.put(slot, action);
    }

    // ---------------------------------------------------------------- main

    /** The one menu everything is in: big tiles in rows, so it's easy to tap on a phone. */
    void main(Player pl) {
        Profile p = plugin.profiles.get(pl);
        Menu m = open(pl, 5, "Box");
        ItemStack head = item(Material.PLAYER_HEAD, t(pl.getName(), NamedTextColor.GOLD).decorate(TextDecoration.BOLD),
                List.of(t("Money: " + Econ.money(p.balance), NamedTextColor.GREEN), t("Tokens: " + Enchants.tokens(p.tokens), NamedTextColor.AQUA),
                        t("Rank " + p.rank + (p.rebirths > 0 ? " • Rebirth " + p.rebirths : ""), NamedTextColor.LIGHT_PURPLE),
                        t("Blocks mined: " + Econ.num(p.mined), NamedTextColor.GRAY)));
        head.editMeta(org.bukkit.inventory.meta.SkullMeta.class, sm -> sm.setOwningPlayer(pl));
        set(m, 4, head, null);
        int unlocked = Realms.highestTier(p.rank);
        set(m, 8, item(Material.ENDER_EYE, t("All Boxes", NamedTextColor.GOLD).decorate(TextDecoration.BOLD),
                List.of(t("17 boxes, each bigger than the last", NamedTextColor.GRAY), t("You've unlocked " + unlocked + "/" + Realms.tiers(), NamedTextColor.GREEN),
                        t("/boxes", NamedTextColor.DARK_GRAY))), c -> plugin.realms.menu(pl));
        boolean daily = plugin.quests.dailyReady(p);
        int claim = plugin.quests.claimable(p);
        set(m, 10, glow(item(Material.CHEST, t("Daily Reward", NamedTextColor.GOLD).decorate(TextDecoration.BOLD),
                List.of(t(daily ? "Ready to claim!" : "Claimed today ✔", daily ? NamedTextColor.GREEN : NamedTextColor.GRAY),
                        t("Streak: " + p.dailyStreak + " day" + (p.dailyStreak == 1 ? "" : "s"), NamedTextColor.GRAY))), daily), c -> plugin.quests.dailyMenu(pl));
        set(m, 12, glow(item(Material.WRITABLE_BOOK, t("Quests", NamedTextColor.AQUA).decorate(TextDecoration.BOLD),
                List.of(t(claim > 0 ? claim + " ready to claim!" : "Daily and weekly tasks", claim > 0 ? NamedTextColor.GREEN : NamedTextColor.GRAY))), claim > 0),
                c -> plugin.quests.questMenu(pl));
        Pets.Pet pet = Pets.Pet.byId(p.pet);
        set(m, 14, glow(item(pet == null ? Material.TURTLE_EGG : pet.icon, t("Pets", NamedTextColor.GREEN).decorate(TextDecoration.BOLD),
                List.of(t(pet == null ? "No pet out" : "Out: " + pet.label, NamedTextColor.GRAY), t("Pet Eggs: " + p.petEggs, NamedTextColor.GRAY))), p.petEggs > 0),
                c -> plugin.pets.menu(pl));
        int boosts = p.boosters("money") + p.boosters("tokens") + p.boosters("global");
        set(m, 16, item(Material.BEACON, t("Boosters & Events", NamedTextColor.YELLOW).decorate(TextDecoration.BOLD),
                List.of(t("Boosters: " + boosts, NamedTextColor.GRAY), t("Next event " + plugin.events.sidebar(), NamedTextColor.GRAY))), c -> boosters(pl));
        set(m, 19, item(Material.DIAMOND_PICKAXE, t("Shop", NamedTextColor.AQUA).decorate(TextDecoration.BOLD),
                List.of(t("Pickaxe, gens, gear, food, Token Shop", NamedTextColor.GRAY))), c -> shop(pl));
        boolean reb = plugin.enchants.canRebirth(p);
        set(m, 21, glow(item(Material.NETHER_STAR, t(reb ? "Rank Up / REBIRTH" : "Rank Up", NamedTextColor.LIGHT_PURPLE).decorate(TextDecoration.BOLD),
                List.of(t(p.rank >= plugin.econ.maxRank ? "Max rank!" : "Rank " + p.rank + " → " + (p.rank + 1) + ": " + Econ.money(plugin.econ.rankCost(p.rank + 1)), NamedTextColor.GRAY),
                        t(reb ? "You can rebirth!" : "Rebirth at Rank " + plugin.enchants.rebirthRank(p), reb ? NamedTextColor.GOLD : NamedTextColor.DARK_GRAY))), reb), c -> rankup(pl));
        set(m, 23, item(Material.ENCHANTED_BOOK, t("Enchants", NamedTextColor.DARK_AQUA).decorate(TextDecoration.BOLD),
                List.of(t("Explosive, Laser, Jackhammer...", NamedTextColor.GRAY), t("Tokens: " + Enchants.tokens(p.tokens), NamedTextColor.AQUA))), c -> plugin.enchants.menu(pl));
        Power pw = Power.byId(p.power);
        set(m, 25, item(pw == null ? Material.ENDER_EYE : pw.icon, t("Powers", NamedTextColor.DARK_PURPLE).decorate(TextDecoration.BOLD),
                List.of(t(pw == null ? "No power yet" : pw.label + " (" + pw.rarity.label + ")", NamedTextColor.GRAY), t("Power Orbs: " + p.orbs, NamedTextColor.LIGHT_PURPLE))),
                c -> powers(pl));
        set(m, 28, item(Material.IRON_PICKAXE, t("Workers & Clones", NamedTextColor.GREEN).decorate(TextDecoration.BOLD),
                List.of(t("Miners, a collector, copies of you", NamedTextColor.GRAY))), c -> workers(pl));
        set(m, 30, item(Material.COMPASS, t("Travel", NamedTextColor.YELLOW).decorate(TextDecoration.BOLD),
                List.of(t("Spawn, your plot, mines, the Dungeon...", NamedTextColor.GRAY))), c -> travel(pl));
        set(m, 32, item(Material.MINECART, t("Garage", NamedTextColor.GOLD).decorate(TextDecoration.BOLD),
                List.of(t("Mining machines and vehicles", NamedTextColor.GRAY))), c -> garage(pl));
        set(m, 34, item(Material.FIREWORK_ROCKET, t("Cosmetics", NamedTextColor.LIGHT_PURPLE).decorate(TextDecoration.BOLD),
                List.of(t("Trails, auras, kill effects, titles", NamedTextColor.GRAY))), c -> cosmetics(pl, null));
        Storage.Bag bag = plugin.storage.bag(pl.getUniqueId());
        set(m, 36, item(Material.CHEST, t("Storage", NamedTextColor.GOLD).decorate(TextDecoration.BOLD),
                List.of(t("Extra space for gens, keys, guns...", NamedTextColor.GRAY),
                        t(plugin.storage.used(bag) + "/" + bag.owned * Storage.SLOTS + " slots used", NamedTextColor.GRAY), t("/storage", NamedTextColor.DARK_GRAY))),
                c -> plugin.storage.open(pl, pl.getUniqueId(), 0));
        set(m, 38, item(Material.COMPARATOR, t("Settings", NamedTextColor.WHITE).decorate(TextDecoration.BOLD),
                List.of(t("Controls, PvP, the guide", NamedTextColor.GRAY))), c -> settings(pl));
        set(m, 40, item(Material.TNT, t("Minigames", NamedTextColor.RED).decorate(TextDecoration.BOLD),
                List.of(t("TNT Run, Murder Mystery,", NamedTextColor.GRAY), t("Hide and Seek, Sky Islands", NamedTextColor.GRAY))), c -> {
            pl.closeInventory();
            plugin.toServer(pl, "minigames");
        });
        set(m, 42, item(Material.ENDER_PEARL, t("Other games", NamedTextColor.WHITE).decorate(TextDecoration.BOLD),
                List.of(t("Back to the hub", NamedTextColor.GRAY))), c -> {
            pl.closeInventory();
            plugin.toHub(pl);
        });
        pl.openInventory(m.inv);
    }

    static ItemStack glow(ItemStack it, boolean on) {
        if (on) it.editMeta(x -> x.setEnchantmentGlintOverride(true));
        return it;
    }

    // ---------------------------------------------------------------- travel

    void travel(Player pl) {
        Profile p = plugin.profiles.get(pl);
        Menu m = open(pl, 3, "Travel");
        set(m, 4, item(Material.ENDER_EYE, t("All Boxes", NamedTextColor.GOLD).decorate(TextDecoration.BOLD),
                List.of(t("Ember Canyon, Verdant Vault... Omega Core", NamedTextColor.GRAY), t("Bigger boxes, better mines, stronger bosses", NamedTextColor.GRAY))), c -> plugin.realms.menu(pl));
        set(m, 10, item(Material.GRASS_BLOCK, t("Spawn", NamedTextColor.YELLOW).decorate(TextDecoration.BOLD),
                List.of(t("NPCs, crates, the Ore Golem", NamedTextColor.GRAY))), c -> plugin.toSpawn(pl));
        set(m, 11, item(Material.GOLD_BLOCK, t("My Plot", NamedTextColor.GOLD).decorate(TextDecoration.BOLD),
                List.of(t("Your gens and workers", NamedTextColor.GRAY))), c -> plugin.toPlot(pl));
        Mines.Mine best = plugin.mines.best(p.rank);
        set(m, 12, item(Material.DIAMOND_ORE, t("My best mine: #" + best.n, best.color).decorate(TextDecoration.BOLD),
                List.of(t(best.ore, NamedTextColor.GRAY), t("On top of the cube", NamedTextColor.DARK_GRAY))), c -> {
            pl.closeInventory();
            plugin.vehicles.despawn(pl);
            pl.teleport(new org.bukkit.Location(plugin.world, best.cx + 0.5, best.y + best.height + 0.1, best.cz + 0.5));
        });
        set(m, 13, item(Material.CHISELED_STONE_BRICKS, t("The Dungeon", NamedTextColor.DARK_RED).decorate(TextDecoration.BOLD),
                List.of(t("Mobs, bosses, crate keys, Rifts", NamedTextColor.GRAY))), c -> {
            pl.closeInventory();
            plugin.vehicles.despawn(pl);
            plugin.dungeon.enter(pl);
        });
        boolean frost = p.rank >= Train.RANK;
        set(m, 14, item(frost ? Material.PACKED_ICE : Material.BARRIER, t("Frostpeak", NamedTextColor.AQUA).decorate(TextDecoration.BOLD),
                List.of(t("Mines #11-15 and the Frost Shop", NamedTextColor.GRAY), frost ? t("Rank 20+ ✔", NamedTextColor.GREEN) : t("Needs Rank " + Train.RANK, NamedTextColor.RED))), c -> {
            if (!frost) {
                plugin.deny(pl, "Frostpeak opens at Rank " + Train.RANK);
                return;
            }
            pl.closeInventory();
            plugin.vehicles.despawn(pl);
            pl.teleport(plugin.train.frostSpawn());
        });
        set(m, 15, item(Material.RED_NETHER_BRICKS, t("Battle Pit", NamedTextColor.RED).decorate(TextDecoration.BOLD),
                List.of(t("The PvP arena", NamedTextColor.GRAY))), c -> {
            pl.closeInventory();
            plugin.vehicles.despawn(pl);
            pl.teleport(new org.bukkit.Location(plugin.world, Spawn.PIT_X + 0.5, BoxPlugin.GROUND + 1, Spawn.PIT_Z + Spawn.PIT_R + 2.5, 180, 0));
        });
        set(m, 16, item(Material.GOLD_INGOT, t("Gen Bank", NamedTextColor.GOLD).decorate(TextDecoration.BOLD),
                List.of(t("In the bank: " + Econ.money(p.bank), NamedTextColor.GRAY), t(plugin.bank.open() ? "Visit the Bank Teller to deposit" : "Not open yet", NamedTextColor.DARK_GRAY))), null);
        set(m, 22, item(Material.ARROW, t("Back", NamedTextColor.GRAY), List.of()), c -> main(pl));
        pl.openInventory(m.inv);
    }

    // ---------------------------------------------------------------- settings

    void settings(Player pl) {
        Profile p = plugin.profiles.get(pl);
        Menu m = open(pl, 3, "Settings");
        boolean simple = p.simple();
        set(m, 11, item(simple ? Material.LIME_DYE : Material.GRAY_DYE, t("Power controls: " + (simple ? "SIMPLE" : "CLASSIC"), NamedTextColor.WHITE).decorate(TextDecoration.BOLD),
                List.of(t("Simple: tap or hold with your power to use", NamedTextColor.GRAY), t("your abilities one after another (phones!)", NamedTextColor.GRAY),
                        t("Classic: right/left click, with or without sneak,", NamedTextColor.GRAY), t("picks the ability (PC)", NamedTextColor.GRAY), t("Tap to switch", NamedTextColor.YELLOW))), c -> {
            p.controls = simple ? "classic" : "simple";
            plugin.powers.givePowerItem(pl);
            settings(pl);
        });
        set(m, 13, item(p.pvp ? Material.IRON_SWORD : Material.SHIELD, t("PvP: " + (p.pvp ? "ON" : "OFF"), p.pvp ? NamedTextColor.RED : NamedTextColor.GREEN).decorate(TextDecoration.BOLD),
                List.of(t("ON: fight other PvP players anywhere in Box", NamedTextColor.GRAY), t("OFF: nobody can hurt you outside the Battle Pit", NamedTextColor.GRAY),
                        t("Tap to switch", NamedTextColor.YELLOW))), c -> {
            pl.performCommand("pvp");
            settings(pl);
        });
        boolean guide = p.guide >= 0;
        set(m, 15, item(guide ? Material.MAP : Material.FILLED_MAP, t("The guide: " + (guide ? "ON" : "OFF"), NamedTextColor.LIGHT_PURPLE).decorate(TextDecoration.BOLD),
                List.of(t("The steps at the top of the screen for new players", NamedTextColor.GRAY), t(guide ? "Tap to hide it" : "Tap to start it again", NamedTextColor.YELLOW))), c -> {
            if (guide) plugin.quests.skipGuide(pl);
            else plugin.quests.startGuide(p, 0);
            settings(pl);
        });
        set(m, 22, item(Material.ARROW, t("Back", NamedTextColor.GRAY), List.of()), c -> main(pl));
        pl.openInventory(m.inv);
    }

    // ---------------------------------------------------------------- boosters and events

    void boosters(Player pl) {
        Profile p = plugin.profiles.get(pl);
        Menu m = open(pl, 4, "Boosters & Events");
        long now = System.currentTimeMillis();
        int slot = 11;
        for (String kind : new String[]{"money", "tokens", "global"}) {
            int n = p.boosters(kind);
            long until = kind.equals("money") ? p.moneyBoostUntil : kind.equals("tokens") ? p.tokenBoostUntil : plugin.events.globalOn() ? plugin.events.globalUntil : 0;
            List<Component> lore = new ArrayList<>();
            lore.add(t("You have " + n, NamedTextColor.GRAY));
            if (until > now) lore.add(t("ON: " + Events.mins(until) + " left", NamedTextColor.GREEN));
            lore.add(n > 0 ? t("Tap to start one", NamedTextColor.YELLOW) : t("From daily rewards, quests and the Token Shop", NamedTextColor.DARK_GRAY));
            set(m, slot, glow(item(Events.icon(kind), t(Events.boosterLabel(kind), NamedTextColor.GREEN).decorate(TextDecoration.BOLD), lore), until > now), n <= 0 ? null : c -> {
                plugin.events.activate(pl, kind);
                boosters(pl);
            });
            slot += 2;
        }
        List<Component> ev = new ArrayList<>();
        if (plugin.events.event != null) ev.add(t("ON NOW: " + plugin.events.event.label + " (" + Events.mins(plugin.events.eventUntil) + ")", NamedTextColor.GREEN));
        else ev.add(t("Next event in " + Events.mins(plugin.events.nextEventAt()), NamedTextColor.GRAY));
        for (Events.Kind k : Events.Kind.values()) ev.add(t("• " + k.label + ": " + k.what, NamedTextColor.DARK_GRAY));
        set(m, 22, item(Material.CLOCK, t("Events", NamedTextColor.GOLD).decorate(TextDecoration.BOLD), ev), null);
        set(m, 31, item(Material.ARROW, t("Back", NamedTextColor.GRAY), List.of()), c -> main(pl));
        pl.openInventory(m.inv);
    }

    // ---------------------------------------------------------------- shop

    /** The shop's front page: one tile per kind of thing, each its own page. */
    void shop(Player pl) {
        Profile p = plugin.profiles.get(pl);
        Econ e = plugin.econ;
        Menu m = open(pl, 4, "Shop - " + Econ.money(p.balance));
        if (p.eff < e.maxEff) {
            double cost = e.effCost(p.eff);
            set(m, 10, item(Material.GOLDEN_PICKAXE, t("Efficiency " + (p.eff + 1), NamedTextColor.AQUA).decorate(TextDecoration.BOLD),
                    List.of(t("Mine faster", NamedTextColor.GRAY), price(p, cost))), c -> {
                if (buy(pl, p, cost)) {
                    p.eff++;
                    plugin.givePickaxe(pl);
                }
                shop(pl);
            });
        } else set(m, 10, item(Material.GOLDEN_PICKAXE, t("Efficiency MAX", NamedTextColor.AQUA), List.of()), null);
        if (p.fortune < e.maxFortune) {
            double cost = e.fortuneCost(p.fortune);
            set(m, 11, item(Material.EMERALD, t("Fortune " + (p.fortune + 1), NamedTextColor.GREEN).decorate(TextDecoration.BOLD),
                    List.of(t("+20% money per block (now +" + p.fortune * 20 + "%)", NamedTextColor.GRAY), price(p, cost))), c -> {
                if (buy(pl, p, cost)) {
                    p.fortune++;
                    plugin.givePickaxe(pl);
                }
                shop(pl);
            });
        } else set(m, 11, item(Material.EMERALD, t("Fortune MAX", NamedTextColor.GREEN), List.of()), null);
        set(m, 12, item(Material.ENCHANTED_BOOK, t("Enchants", NamedTextColor.DARK_AQUA).decorate(TextDecoration.BOLD),
                List.of(t("Pickaxe enchants for tokens", NamedTextColor.GRAY), t("You have " + Enchants.tokens(p.tokens) + " tokens", NamedTextColor.AQUA))), c -> plugin.enchants.menu(pl));
        double orb = Math.max(2500, e.rankCost(Math.min(e.maxRank, p.rank + 1)) * 0.35);
        set(m, 13, item(Material.ELYTRA, t("Elytra", NamedTextColor.WHITE).decorate(TextDecoration.BOLD),
                List.of(t("9 elytra: Wood to Obsidian", NamedTextColor.GRAY), t("Light ones glide longest, heavy ones go fastest", NamedTextColor.GRAY),
                        t("NEW! Also flight rockets and repairs", NamedTextColor.GOLD))), c -> plugin.elytras.menu(pl));
        set(m, 14, item(Material.ENDER_EYE, t("Power Orb", NamedTextColor.LIGHT_PURPLE).decorate(TextDecoration.BOLD),
                List.of(t("A random superpower: Common to Mythical", NamedTextColor.GRAY), t("Same power again = it levels up", NamedTextColor.GRAY),
                        t("You have " + p.orbs, NamedTextColor.LIGHT_PURPLE), price(p, orb))), c -> {
            if (buy(pl, p, orb)) {
                p.orbs++;
                pl.sendMessage(t("Bought a Power Orb! Open it in the Powers menu.", NamedTextColor.LIGHT_PURPLE));
            }
            shop(pl);
        });
        set(m, 15, item(Material.PRISMARINE_CRYSTALS, t("Token Shop", NamedTextColor.AQUA).decorate(TextDecoration.BOLD),
                List.of(t("Pet Eggs, boosters, keys, orbs", NamedTextColor.GRAY), t("You have " + Enchants.tokens(p.tokens) + " tokens", NamedTextColor.AQUA))), c -> plugin.enchants.tokenShop(pl));
        set(m, 16, item(Material.BREAD, t("Food", NamedTextColor.GOLD).decorate(TextDecoration.BOLD),
                List.of(t("Box has hunger: eat to heal", NamedTextColor.GRAY))), c -> food(pl));
        set(m, 20, item(Material.COAL_BLOCK, t("Gens", NamedTextColor.YELLOW).decorate(TextDecoration.BOLD),
                List.of(t("Money makers for your plot", NamedTextColor.GRAY), t("Gens: " + p.gens.size() + "/" + e.maxGens(p), NamedTextColor.GRAY))), c -> gens(pl));
        set(m, 22, item(Material.IRON_HOE, t("Guns & Launchers", NamedTextColor.RED).decorate(TextDecoration.BOLD),
                List.of(t("TrenchWar guns and bullets", NamedTextColor.GRAY), t("NEW: RPG, Grenade Launcher, grenades", NamedTextColor.GOLD))), c -> guns(pl));
        set(m, 24, item(Material.NETHERITE_SWORD, t("Fighter kit & medical", NamedTextColor.RED).decorate(TextDecoration.BOLD),
                List.of(t("Sword, armour, Dungeon medical supplies", NamedTextColor.GRAY))), c -> gear(pl));
        set(m, 31, item(Material.ARROW, t("Back", NamedTextColor.GRAY), List.of()), c -> main(pl));
        pl.openInventory(m.inv);
    }

    void food(Player pl) {
        Profile p = plugin.profiles.get(pl);
        Menu m = open(pl, 3, "Food - " + Econ.money(p.balance));
        Object[][] food = {{11, Material.BREAD, "Bread x16", "Cheap and filling", 20.0}, {13, Material.COOKED_BEEF, "Steak x16", "Fills you up well", 50.0},
                {15, Material.GOLDEN_CARROT, "Golden Carrots x16", "Fills you up for longest", 150.0}};
        for (Object[] f : food) {
            double cost = (double) f[4];
            set(m, (int) f[0], item((Material) f[1], t((String) f[2], NamedTextColor.GOLD).decorate(TextDecoration.BOLD), List.of(t((String) f[3], NamedTextColor.GRAY), price(p, cost))), c -> {
                if (buy(pl, p, cost)) plugin.storage.give(pl, new ItemStack((Material) f[1], 16));
                food(pl);
            });
        }
        set(m, 22, item(Material.ARROW, t("Back", NamedTextColor.GRAY), List.of()), c -> shop(pl));
        pl.openInventory(m.inv);
    }

    void gens(Player pl) {
        Profile p = plugin.profiles.get(pl);
        Econ e = plugin.econ;
        Menu m = open(pl, 3, "Gens - " + Econ.money(p.balance));
        for (int tier = 1; tier <= 8; tier++) {
            int slot = 9 + tier;
            if (tier > 4) slot += 1;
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
                    plugin.storage.give(pl, plugin.plots.genItem(tt));
                    pl.sendMessage(t("Bought a " + Plots.GEN_NAMES[tt - 1] + " Gen! Place it on your plot: /plot", NamedTextColor.GREEN));
                }
                gens(pl);
            });
        }
        set(m, 22, item(Material.ARROW, t("Back", NamedTextColor.GRAY), List.of()), c -> shop(pl));
        pl.openInventory(m.inv);
    }

    void guns(Player pl) {
        Profile p = plugin.profiles.get(pl);
        Menu m = open(pl, 4, "Guns & Launchers - " + Econ.money(p.balance));
        for (int g = 0; g < Guns.TIERS.length; g++) {
            Guns.Tier tier = Guns.TIERS[g];
            int gg = g;
            boolean locked = p.rank < tier.rank();
            double gc = plugin.guns.gunCost(g), bc = plugin.guns.bulletCost(g);
            set(m, 10 + g + (g > 2 ? 1 : 0), item(locked ? Material.BARRIER : tier.gun(), t(tier.name() + " Gun", tier.color()).decorate(TextDecoration.BOLD),
                    List.of(t("Fires like a " + (plugin.guns.defs.containsKey(tier.twGun()) ? plugin.guns.defs.get(tier.twGun()).name : tier.twGun()), NamedTextColor.GRAY),
                            locked ? t("Needs Rank " + tier.rank(), NamedTextColor.RED) : price(p, gc),
                            t("Tap: buy gun • Shift-tap: 32 bullets (" + Econ.money(bc * 32) + ")", NamedTextColor.DARK_GRAY))), c -> {
                if (locked) {
                    plugin.deny(pl, "The " + tier.name() + " Gun needs Rank " + tier.rank());
                    return;
                }
                if (c.isShiftClick()) {
                    if (buy(pl, p, bc * 32)) plugin.storage.give(pl, plugin.guns.bullets(gg, 32));
                } else if (buy(pl, p, gc)) {
                    plugin.storage.give(pl, plugin.guns.gun(gg));
                    plugin.storage.give(pl, plugin.guns.bullets(gg, 32));
                    pl.sendMessage(t("Bought a " + tier.name() + " Gun (+32 bullets)! Q to load it, right-click to shoot, sneak to aim.", tier.color()));
                }
                guns(pl);
            });
        }
        launchers(pl, p, m);
        set(m, 31, item(Material.ARROW, t("Back", NamedTextColor.GRAY), List.of()), c -> shop(pl));
        pl.openInventory(m.inv);
    }

        /** The bottom row of the gun shop: launchers, their ammo and hand grenades. */
    private void launchers(Player pl, Profile p, Menu m) {
        Launchers L = plugin.launchers;
        int slot = 19;
        for (Launchers.Kind k : Launchers.Kind.values()) {
            boolean locked = p.rank < k.rank;
            double cost = L.launcherCost(k), ammo = L.ammoCost(p, k.ammo);
            int pack = k.ammo == Launchers.Ammo.ROCKET ? 8 : 12;
            set(m, slot, item(locked ? Material.BARRIER : k == Launchers.Kind.SWARM ? Material.FIREWORK_ROCKET : Material.CROSSBOW, t(k.label, k.color).decorate(TextDecoration.BOLD),
                    List.of(t(k.blurb, NamedTextColor.GRAY), t("Blast " + k.blast.radius() + " blocks • digs out mine blocks", NamedTextColor.GOLD),
                            locked ? t("Needs Rank " + k.rank, NamedTextColor.RED) : price(p, cost),
                            t("Tap: buy • Shift-tap: " + pack + " " + k.ammo.label.toLowerCase() + "s (" + Econ.money(ammo * pack) + ")", NamedTextColor.DARK_GRAY))), c -> {
                if (locked) {
                    plugin.deny(pl, "The " + k.label + " needs Rank " + k.rank);
                    return;
                }
                if (c.isShiftClick()) {
                    if (buy(pl, p, ammo * pack)) plugin.storage.give(pl, L.ammo(k.ammo, pack));
                } else if (buy(pl, p, cost)) {
                    plugin.storage.give(pl, L.launcher(k));
                    plugin.storage.give(pl, L.ammo(k.ammo, pack));
                    pl.sendMessage(t("Bought the " + k.label + " (+" + pack + " " + k.ammo.label.toLowerCase() + "s)! Q loads it, right-click fires. "
                            + "Shoot a mine you've unlocked to blast it out, or your feet for a rocket jump.", k.color));
                }
                guns(pl);
            });
            slot += 2;
        }
        boolean locked = p.rank < Launchers.GRENADE_RANK;
        double gc = L.grenadeCost(p);
        set(m, 25, item(locked ? Material.BARRIER : Material.FIREWORK_STAR, t("Hand Grenades x4", NamedTextColor.DARK_GREEN).decorate(TextDecoration.BOLD),
                List.of(t("Throw (right-click): bounces, then blows", NamedTextColor.GRAY), locked ? t("Needs Rank " + Launchers.GRENADE_RANK, NamedTextColor.RED) : price(p, gc * 4))), c -> {
            if (locked) {
                plugin.deny(pl, "Hand grenades need Rank " + Launchers.GRENADE_RANK);
                return;
            }
            if (buy(pl, p, gc * 4)) plugin.storage.give(pl, L.grenade(4));
            guns(pl);
        });
    }

void gear(Player pl) {
        Profile p = plugin.profiles.get(pl);
        Econ e = plugin.econ;
        Menu m = open(pl, 3, "Kit & medical - " + Econ.money(p.balance));
        double sword = Math.max(500, e.rankCost(p.rank + 1) * 0.25);
        set(m, 10, item(Material.NETHERITE_SWORD, t("Fighter kit", NamedTextColor.RED).decorate(TextDecoration.BOLD),
                List.of(t("Sword + armour for the Battle Pit", NamedTextColor.GRAY), t("Gets better with your rank", NamedTextColor.GRAY), price(p, sword))), c -> {
            if (buy(pl, p, sword)) plugin.giveKit(pl, p);
            gear(pl);
        });
        double rc = Math.max(1, e.rankCost(Math.min(e.maxRank, p.rank + 1)));
        int ms = 12;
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
                if (buy(pl, p, cost)) plugin.storage.give(pl, plugin.medical.item(k, amount));
                gear(pl);
            });
        }
        set(m, 22, item(Material.ARROW, t("Back", NamedTextColor.GRAY), List.of()), c -> shop(pl));
        pl.openInventory(m.inv);
    }

    // ---------------------------------------------------------------- the garage: machines and vehicles

    void garage(Player pl) {
        Profile p = plugin.profiles.get(pl);
        Menu m = open(pl, 5, "Garage - " + Econ.money(p.balance));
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
                    plugin.storage.give(pl, plugin.machines.item(mt));
                    pl.sendMessage(t("Bought a " + mt.label + "! Place it on your plot (/plot).", NamedTextColor.GOLD));
                }
                garage(pl);
            });
            slot += 2;
        }
        int[] vslots = {19, 20, 21, 22, 23, 24, 25, 28, 29, 30, 31, 32, 33, 34};
        int hereTier = plugin.realms.tierOf(pl);
        slot = 0;
        for (Vehicles.Type vt : Vehicles.Type.values()) {
            boolean owned = p.vehicles.contains(vt.name());
            boolean locked = p.rank < vt.rank;
            double cost = plugin.vehicles.cost(vt);
            List<Component> lore = new ArrayList<>();
            lore.add(t(vt.blurb, NamedTextColor.GRAY));
            if (vt.tier > 1) lore.add(t("Only in " + Realms.tierName(vt.tier) + " (Box " + vt.tier + ") and bigger boxes", vt.tier > hereTier ? NamedTextColor.RED : NamedTextColor.DARK_GRAY));
            else lore.add(t("Works in every box", NamedTextColor.DARK_GRAY));
            if (vt.digs()) lore.add(t("Digs a " + vt.digW + "x" + vt.digH + " tunnel • look down to drill down", NamedTextColor.GOLD));
            lore.add(owned ? t("Click to ride!", NamedTextColor.GREEN) : locked ? t("Needs Rank " + vt.rank, NamedTextColor.RED) : price(p, cost));
            set(m, vslots[slot], item(locked && !owned ? Material.BARRIER : vt.icon, t(vt.label, owned ? NamedTextColor.GREEN : NamedTextColor.YELLOW).decorate(TextDecoration.BOLD), lore), c -> {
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
            slot++;
        }
        set(m, 40, item(Material.ARROW, t("Back", NamedTextColor.GRAY), List.of()), c -> main(pl));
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
                    plugin.storage.give(pl, plugin.plots.genItem(tt));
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
            if (pw.rarity.op()) lore.add(t("Only works in Box " + Realms.powerTier(pw.rarity) + " (" + Realms.tierName(Realms.powerTier(pw.rarity)) + ") and up", NamedTextColor.DARK_RED));
            lore.add(lvl == 0 ? t(pw.rarity.op() ? "Not unlocked - from " + pw.rarity.label + " Orbs (box shops, box bosses)" : "Not unlocked - roll Power Orbs!", NamedTextColor.RED)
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
        Power.Rarity[] ops = {Power.Rarity.COSMIC, Power.Rarity.GODLY, Power.Rarity.OMEGA};
        for (int i = 0; i < ops.length; i++) {
            Power.Rarity r = ops[i];
            int have = p.opOrbs(r);
            set(m, 45 + i, glow(item(have > 0 ? Material.HEART_OF_THE_SEA : Material.GRAY_DYE, t("Open a " + r.label + " Orb", r.color).decorate(TextDecoration.BOLD),
                    List.of(t("You have " + have, NamedTextColor.GRAY), t("Rolls a " + r.label + " power (or levels one up)", NamedTextColor.GRAY),
                            t(r.label + " powers only work in Box " + Realms.powerTier(r) + " and up", NamedTextColor.DARK_GRAY),
                            t("From box shops and box bosses", NamedTextColor.DARK_GRAY))), have > 0), have <= 0 ? null : c -> {
                pl.closeInventory();
                plugin.powers.openOpOrb(pl, r);
            });
        }
        set(m, 50, item(Material.ARROW, t("Back", NamedTextColor.GRAY), List.of()), c -> main(pl));
        pl.openInventory(m.inv);
    }

    // ---------------------------------------------------------------- cosmetics

    void cosmetics(Player pl, Cosmetics.Type type) {
        Profile p = plugin.profiles.get(pl);
        if (type == null) {
            Menu m = open(pl, 3, "Cosmetics");
            int slot = 9;
            Material[] icons = {Material.BLAZE_POWDER, Material.GOLDEN_HELMET, Material.TNT, Material.NAME_TAG, Material.LEATHER_HELMET};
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
            if (type == Cosmetics.Type.HAT) it.editMeta(mm -> mm.setItemModel(new org.bukkit.NamespacedKey("moddedrealms", cos.id()))); // pack preview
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

    Component price(Profile p, double cost) {
        return t("Cost: " + Econ.money(cost), p.balance >= cost ? NamedTextColor.GREEN : NamedTextColor.RED);
    }

    boolean buy(Player pl, Profile p, double cost) {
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
        boolean reb = plugin.enchants.canRebirth(p);
        set(m, 16, glow(item(Material.TOTEM_OF_UNDYING, t("Rebirth", NamedTextColor.GOLD).decorate(TextDecoration.BOLD),
                List.of(t("Start over with x" + Enchants.fmt(1 + 0.5 * (p.rebirths + 1)) + " money forever", NamedTextColor.GRAY),
                        reb ? t("You can rebirth! Tap", NamedTextColor.GREEN) : t("Needs Rank " + plugin.enchants.rebirthRank(p), NamedTextColor.RED))), reb), c -> plugin.enchants.rebirthMenu(pl));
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
                            t("fights bosses, dungeon mobs and the Ore Golem", NamedTextColor.GRAY), t("Clones: " + clones + "/" + maxClones, NamedTextColor.GRAY),
                            price(p, cost))), c -> {
                if (buy(pl, p, cost)) {
                    p.clones++;
                    plugin.clones.online(pl);
                    pl.sendMessage(t("You made a clone! It follows you around.", NamedTextColor.AQUA));
                }
                workers(pl);
            });
        } else set(m, 7, item(Material.PLAYER_HEAD, t("Clones: " + clones + "/" + maxClones, NamedTextColor.AQUA),
                List.of(t("More clones with every bigger box you unlock", NamedTextColor.GRAY), t("(up to 30; each box lets out its own number)", NamedTextColor.DARK_GRAY))), null);
        if (clones > 0) set(m, 8, item(Material.DIAMOND_SWORD, t("Clone Orders & Weapons", NamedTextColor.AQUA).decorate(TextDecoration.BOLD),
                List.of(t("Pick a formation, give each clone", NamedTextColor.GRAY), t("a job and a weapon, and say when", NamedTextColor.GRAY),
                        t("it should pull back to heal", NamedTextColor.GRAY),
                        t("Also: right-click a clone", NamedTextColor.DARK_GRAY), t("/clones", NamedTextColor.DARK_GRAY))), c -> plugin.clones.menu(pl));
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
