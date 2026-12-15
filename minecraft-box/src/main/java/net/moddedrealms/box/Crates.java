package net.moddedrealms.box;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.data.type.Vault;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.scheduler.BukkitRunnable;

/**
 * Crates at Box spawn, opened with keys from the Dungeon: Rare, Epic and Legendary. Right-click a crate holding its
 * key to spin it; left-click to see what's inside. Rewards: money, Power Orbs, TrenchWar guns, bullets, medical
 * supplies and cosmetics, better the rarer the crate.
 */
final class Crates {

    static final Power.Rarity[] TIERS = {Power.Rarity.RARE, Power.Rarity.EPIC, Power.Rarity.LEGENDARY};
    static final int CRATE_Z = Spawn.SPAWN_Z + 6;
    static final int[] CRATE_X = {-3, 0, 3};

    record Reward(String kind, double weight, String label, Material icon) {
    }

    private final BoxPlugin plugin;
    final NamespacedKey keyKey;
    private final Map<UUID, Boolean> spinning = new HashMap<>();

    Crates(BoxPlugin plugin) {
        this.plugin = plugin;
        keyKey = new NamespacedKey(plugin, "cratekey");
    }

    static List<Reward> rewards(Power.Rarity r) {
        return switch (r) {
            case RARE -> List.of(new Reward("money:0.4", 30, "Money", Material.GOLD_INGOT), new Reward("orb:1", 15, "Power Orb", Material.ENDER_EYE),
                    new Reward("med:small", 20, "Medical supplies", Material.PAPER), new Reward("ammo:64", 15, "64 bullets", Material.IRON_NUGGET),
                    new Reward("gun", 12, "A TrenchWar sidearm or SMG", Material.IRON_HOE), new Reward("cos:RARE", 8, "A Rare cosmetic", Material.FIREWORK_ROCKET),
                    new Reward("boom:grenades", 10, "6 Hand Grenades", Material.FIREWORK_STAR));
            case EPIC -> List.of(new Reward("money:1.5", 25, "Lots of money", Material.GOLD_BLOCK), new Reward("orb:1", 20, "Power Orb", Material.ENDER_EYE),
                    new Reward("orb:2", 5, "2 Power Orbs", Material.ENDER_EYE), new Reward("gun", 20, "A TrenchWar rifle or shotgun", Material.DIAMOND_HOE),
                    new Reward("med:big", 10, "A field hospital", Material.LEATHER), new Reward("cos:EPIC", 10, "An Epic cosmetic", Material.FIREWORK_ROCKET),
                    new Reward("ammo:128", 10, "128 bullets", Material.GOLD_NUGGET),
                    new Reward("boom:rpg", 8, "An RPG + 6 rockets", Material.CROSSBOW));
            default -> List.of(new Reward("money:5", 20, "A fortune", Material.EMERALD_BLOCK), new Reward("orb:2", 20, "2 Power Orbs", Material.ENDER_EYE),
                    new Reward("orb:3", 5, "3 Power Orbs", Material.ENDER_EYE), new Reward("gun", 25, "A TrenchWar machine gun or sniper", Material.NETHERITE_HOE),
                    new Reward("cos:LEGENDARY", 15, "A Legendary cosmetic", Material.NETHER_STAR), new Reward("cos:MYTHICAL", 3, "A Mythical cosmetic", Material.DRAGON_EGG),
                    new Reward("ammo:256", 12, "256 netherite bullets", Material.NETHERITE_SCRAP),
                    new Reward("boom:swarm", 8, "A Swarm Launcher + 12 rockets", Material.FIREWORK_ROCKET));
        };
    }

    // ---------------------------------------------------------------- keys

    ItemStack key(Power.Rarity r, int amount) {
        ItemStack it = new ItemStack(r == Power.Rarity.LEGENDARY ? Material.OMINOUS_TRIAL_KEY : Material.TRIAL_KEY, amount);
        it.editMeta(m -> {
            m.displayName(Component.text(r.label + " Crate Key", r.color, TextDecoration.BOLD).decoration(TextDecoration.ITALIC, false));
            m.lore(List.of(Component.text("Opens the " + r.label + " Crate at Box spawn", NamedTextColor.GRAY).decoration(TextDecoration.ITALIC, false),
                    Component.text("Right-click the crate holding this", NamedTextColor.DARK_GRAY).decoration(TextDecoration.ITALIC, false)));
            m.getPersistentDataContainer().set(keyKey, PersistentDataType.STRING, r.name());
            m.setEnchantmentGlintOverride(true);
        });
        return it;
    }

    Power.Rarity keyOf(ItemStack it) {
        if (it == null || !it.hasItemMeta()) return null;
        String s = it.getItemMeta().getPersistentDataContainer().get(keyKey, PersistentDataType.STRING);
        try {
            return s == null ? null : Power.Rarity.valueOf(s);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    // ---------------------------------------------------------------- the crates

    void build(World w) {
        int g = BoxPlugin.GROUND;
        for (int i = 0; i < 3; i++) {
            Block b = w.getBlockAt(CRATE_X[i], g + 1, CRATE_Z);
            b.setType(Material.VAULT, false);
            if (b.getBlockData() instanceof Vault v) {
                v.setOminous(i == 2);
                b.setBlockData(v, false);
            }
            w.getBlockAt(CRATE_X[i], g, CRATE_Z).setType(i == 0 ? Material.LAPIS_BLOCK : i == 1 ? Material.AMETHYST_BLOCK : Material.GOLD_BLOCK, false);
            Power.Rarity r = TIERS[i];
            plugin.spawn.label(new Location(w, CRATE_X[i] + 0.5, g + 2.6, CRATE_Z + 0.5), Component.text(r.label.toUpperCase() + " CRATE", r.color, TextDecoration.BOLD), 1.1f);
        }
        plugin.spawn.label(new Location(w, 0.5, g + 3.4, CRATE_Z + 0.5), Component.text("Keys: Dungeon, daily rewards, quests, events • tap with a key to open",
                NamedTextColor.GRAY), 0.8f);
    }

    /** Which crate this block is, or null. */
    Power.Rarity crateAt(Block b) {
        if (b == null || b.getWorld() != plugin.world || b.getY() != BoxPlugin.GROUND + 1 || b.getZ() != CRATE_Z) return null;
        for (int i = 0; i < 3; i++) if (b.getX() == CRATE_X[i]) return TIERS[i];
        return null;
    }

    void preview(Player p, Power.Rarity r) {
        Inventory inv = Bukkit.createInventory(new Menus.Menu(), 27, Component.text(r.label + " Crate rewards"));
        List<Reward> list = rewards(r);
        double sum = 0;
        for (Reward x : list) sum += x.weight();
        int slot = 10;
        for (Reward x : list) {
            inv.setItem(slot++, Menus.item(x.icon(), Component.text(x.label(), r.color),
                    List.of(Component.text(Math.round(x.weight() / sum * 100) + "% chance", NamedTextColor.GRAY))));
        }
        p.openInventory(inv);
    }

    void open(Player p, Power.Rarity r) {
        if (spinning.containsKey(p.getUniqueId())) return;
        ItemStack hand = p.getInventory().getItemInMainHand();
        if (keyOf(hand) != r) {
            plugin.deny(p, "You need a " + r.label + " Crate Key - they drop in the Dungeon (elevator east of the plaza)");
            return;
        }
        hand.setAmount(hand.getAmount() - 1);
        List<Reward> list = rewards(r);
        double sum = 0;
        for (Reward x : list) sum += x.weight();
        double roll = ThreadLocalRandom.current().nextDouble(sum);
        Reward won = list.get(0);
        for (Reward x : list) {
            roll -= x.weight();
            if (roll < 0) {
                won = x;
                break;
            }
        }
        Reward prize = won;
        Inventory inv = Bukkit.createInventory(new Menus.Menu(), 27, Component.text("Opening a " + r.label + " Crate..."));
        ItemStack pane = Menus.item(Material.BLACK_STAINED_GLASS_PANE, Component.text(" "), List.of());
        for (int i = 0; i < 27; i++) inv.setItem(i, pane);
        inv.setItem(4, Menus.item(Material.HOPPER, Component.text("▼", r.color), List.of()));
        p.openInventory(inv);
        spinning.put(p.getUniqueId(), true);
        new BukkitRunnable() {
            int step = 0, wait = 0, delay = 1;

            @Override
            public void run() {
                if (!p.isOnline()) {
                    cancel();
                    spinning.remove(p.getUniqueId());
                    grant(p, r, prize);
                    return;
                }
                if (++wait < delay) return;
                wait = 0;
                step++;
                for (int i = 9; i < 17; i++) inv.setItem(i, inv.getItem(i + 1));
                // the prize comes in on the right at step 28 and stops in the middle (under the arrow) at step 32
                Reward show = step == 28 ? prize : list.get(ThreadLocalRandom.current().nextInt(list.size()));
                inv.setItem(17, Menus.item(show.icon(), Component.text(show.label(), r.color), List.of()));
                p.playSound(p.getLocation(), Sound.BLOCK_NOTE_BLOCK_HAT, 0.6f, 1.0f + step * 0.02f);
                if (step > 14) delay = 2;
                if (step > 22) delay = 3;
                if (step >= 32) {
                    cancel();
                    spinning.remove(p.getUniqueId());
                    Bukkit.getScheduler().runTaskLater(plugin, () -> {
                        if (p.getOpenInventory().getTopInventory() == inv) p.closeInventory();
                    }, 30);
                    grant(p, r, prize);
                }
            }
        }.runTaskTimer(plugin, 2, 1);
    }

    private void grant(Player p, Power.Rarity r, Reward x) {
        Profile pr = plugin.profiles.get(p);
        pr.cratesOpened++;
        String[] k = x.kind().split(":");
        String what;
        switch (k[0]) {
            case "money" -> {
                double v = plugin.econ.rankCost(Math.min(plugin.econ.maxRank, pr.rank + 1)) * Double.parseDouble(k[1]) * (0.8 + ThreadLocalRandom.current().nextDouble() * 0.4);
                pr.add(v);
                what = Econ.money(v);
            }
            case "orb" -> {
                int n = Integer.parseInt(k[1]);
                pr.orbs += n;
                what = n + " Power Orb" + (n > 1 ? "s" : "") + " (/powers)";
            }
            case "med" -> {
                give(p, plugin.medical.item(Medical.Kind.BANDAGE, k[1].equals("big") ? 12 : 6));
                give(p, plugin.medical.item(Medical.Kind.TOURNIQUET, k[1].equals("big") ? 4 : 2));
                give(p, plugin.medical.item(Medical.Kind.MEDKIT, k[1].equals("big") ? 3 : 1));
                if (k[1].equals("big")) {
                    give(p, plugin.medical.item(Medical.Kind.MORPHINE, 3));
                    give(p, plugin.medical.item(Medical.Kind.TRANSFUSION, 2));
                }
                what = k[1].equals("big") ? "a field hospital's worth of medical supplies" : "medical supplies";
            }
            case "ammo" -> {
                int tier = r == Power.Rarity.LEGENDARY ? 5 : bestTier(pr);
                give(p, plugin.guns.bullets(tier, Integer.parseInt(k[1])));
                what = k[1] + " " + Guns.TIERS[tier].name().toLowerCase() + " bullets";
            }
            case "gun" -> {
                TwGun g = plugin.guns.randomLoot(r);
                give(p, plugin.guns.lootGun(g));
                give(p, plugin.guns.bullets(g.bulletTier(), 64));
                what = "a " + g.name + " (+64 " + Guns.TIERS[g.bulletTier()].name().toLowerCase() + " bullets)";
            }
            case "boom" -> {
                Launchers L = plugin.launchers;
                switch (k[1]) {
                    case "rpg" -> {
                        give(p, L.launcher(Launchers.Kind.RPG));
                        give(p, L.ammo(Launchers.Ammo.ROCKET, 6));
                        what = "an RPG (+6 rockets)";
                    }
                    case "swarm" -> {
                        give(p, L.launcher(Launchers.Kind.SWARM));
                        give(p, L.ammo(Launchers.Ammo.ROCKET, 12));
                        what = "a Swarm Launcher (+12 rockets)";
                    }
                    default -> {
                        give(p, L.grenade(6));
                        what = "6 Hand Grenades";
                    }
                }
            }
            default -> {
                Power.Rarity want = Power.Rarity.valueOf(k[1]);
                List<Cosmetics.Cos> pool = new ArrayList<>();
                for (Cosmetics.Cos c : Cosmetics.ALL.values()) if (c.rarity() == want && !pr.cosmetics.contains(c.id()) && !Cosmetics.earnedOnly(c)) pool.add(c);
                if (pool.isEmpty()) {
                    double v = plugin.econ.rankCost(Math.min(plugin.econ.maxRank, pr.rank + 1));
                    pr.add(v);
                    what = Econ.money(v) + " (you have every " + want.label + " cosmetic)";
                } else {
                    Cosmetics.Cos c = pool.get(ThreadLocalRandom.current().nextInt(pool.size()));
                    pr.cosmetics.add(c.id());
                    what = "the " + c.name() + " cosmetic (/cosmetics)";
                }
            }
        }
        p.sendMessage(Component.text(r.label + " Crate: ", r.color, TextDecoration.BOLD).append(Component.text("you got " + what + "!", NamedTextColor.WHITE)));
        p.playSound(p.getLocation(), r == Power.Rarity.LEGENDARY ? Sound.UI_TOAST_CHALLENGE_COMPLETE : Sound.ENTITY_PLAYER_LEVELUP, 0.8f, 1.2f);
        Location at = new Location(plugin.world, CRATE_X[r.ordinal() - 1] + 0.5, BoxPlugin.GROUND + 2, CRATE_Z + 0.5);
        plugin.world.spawnParticle(r == Power.Rarity.LEGENDARY ? Particle.TOTEM_OF_UNDYING : Particle.HAPPY_VILLAGER, at, 40, 0.4, 0.4, 0.4, 0.2);
        if (r == Power.Rarity.LEGENDARY)
            Bukkit.broadcast(Component.text(p.getName() + " opened a Legendary Crate and got " + what + "!", NamedTextColor.GOLD, TextDecoration.BOLD));
    }

    private int bestTier(Profile pr) {
        int t = 0;
        for (int i = 0; i < Guns.TIERS.length; i++) if (pr.rank >= Guns.TIERS[i].rank()) t = i;
        return t;
    }

    private void give(Player p, ItemStack it) {
        plugin.storage.give(p, it);
    }
}
