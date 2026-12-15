package net.moddedrealms.box;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import net.kyori.adventure.bossbar.BossBar;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.title.Title;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.util.Vector;

/**
 * Reasons to come back and something to do in your first minutes: a daily reward with a 7-day streak, three daily and
 * three weekly quests (one tap to claim), and the guide - a bar at the top of the screen that walks new players through
 * Box one step at a time, with a reward for each step.
 */
final class Quests {

    private final BoxPlugin plugin;
    private final Map<UUID, BossBar> guideBars = new HashMap<>();
    private final ZoneId zone = ZoneId.systemDefault();

    Quests(BoxPlugin plugin) {
        this.plugin = plugin;
    }

    long today() {
        return LocalDate.now(zone).toEpochDay();
    }

    long week() {
        return LocalDate.now(zone).with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)).toEpochDay();
    }

    static String until(LocalDateTime when, ZoneId zone) {
        long m = Math.max(0, ChronoUnit.MINUTES.between(LocalDateTime.now(zone), when));
        if (m >= 60 * 24) return (m / (60 * 24)) + "d " + (m / 60 % 24) + "h";
        return (m / 60) + "h " + (m % 60) + "m";
    }

    String untilTomorrow() {
        return until(LocalDate.now(zone).plusDays(1).atStartOfDay(), zone);
    }

    String untilNextWeek() {
        return until(LocalDate.now(zone).with(TemporalAdjusters.next(DayOfWeek.MONDAY)).atStartOfDay(), zone);
    }

    double scale(Profile p) {
        return plugin.econ.rankCost(Math.min(plugin.econ.maxRank, p.rank + 1));
    }

    // ---------------------------------------------------------------- daily reward

    boolean dailyReady(Profile p) {
        return p.dailyDay != today();
    }

    /** The streak day the next claim is (1-7). */
    int nextDay(Profile p) {
        int streak = p.dailyDay == today() - 1 ? p.dailyStreak : p.dailyDay == today() ? p.dailyStreak - 1 : 0;
        return streak % 7 + 1;
    }

    static String dailyText(int day) {
        return switch (day) {
            case 1 -> "Money + 50 tokens";
            case 2 -> "A Power Orb + 75 tokens";
            case 3 -> "A 2x Money Booster + 100 tokens";
            case 4 -> "2 Rare Crate Keys + 100 tokens";
            case 5 -> "A Pet Egg + 150 tokens";
            case 6 -> "An Epic Crate Key, a 2x Token Booster + 200 tokens";
            default -> "A Legendary Crate Key, a Global Booster, lots of money + 300 tokens";
        };
    }

    static Material dailyIcon(int day) {
        return switch (day) {
            case 1 -> Material.GOLD_INGOT;
            case 2 -> Material.ENDER_EYE;
            case 3 -> Material.GOLD_BLOCK;
            case 4 -> Material.TRIAL_KEY;
            case 5 -> Material.TURTLE_EGG;
            case 6 -> Material.PRISMARINE_CRYSTALS;
            default -> Material.OMINOUS_TRIAL_KEY;
        };
    }

    void claimDaily(Player pl) {
        Profile p = plugin.profiles.get(pl);
        if (!dailyReady(p)) {
            plugin.deny(pl, "You already got today's reward. Next one in " + untilTomorrow() + ".");
            return;
        }
        int day = nextDay(p);
        p.dailyStreak = p.dailyDay == today() - 1 ? p.dailyStreak + 1 : 1;
        p.dailyDay = today();
        double s = scale(p);
        switch (day) {
            case 1 -> {
                p.add(s * 0.6);
                plugin.events.addTokens(p, 50);
            }
            case 2 -> {
                p.orbs++;
                plugin.events.addTokens(p, 75);
            }
            case 3 -> {
                plugin.events.giveBooster(p, "money", 1);
                plugin.events.addTokens(p, 100);
            }
            case 4 -> {
                give(pl, plugin.crates.key(Power.Rarity.RARE, 2));
                plugin.events.addTokens(p, 100);
            }
            case 5 -> {
                p.petEggs++;
                plugin.events.addTokens(p, 150);
            }
            case 6 -> {
                give(pl, plugin.crates.key(Power.Rarity.EPIC, 1));
                plugin.events.giveBooster(p, "tokens", 1);
                plugin.events.addTokens(p, 200);
            }
            default -> {
                give(pl, plugin.crates.key(Power.Rarity.LEGENDARY, 1));
                plugin.events.giveBooster(p, "global", 1);
                p.add(s * 2);
                plugin.events.addTokens(p, 300);
            }
        }
        pl.showTitle(Title.title(Component.text("DAY " + day + " REWARD!", NamedTextColor.GOLD, TextDecoration.BOLD),
                Component.text(dailyText(day), NamedTextColor.YELLOW)));
        pl.playSound(pl.getLocation(), Sound.UI_TOAST_CHALLENGE_COMPLETE, 0.8f, 1.3f);
        pl.sendMessage(Component.text("Daily reward (day " + day + ", " + p.dailyStreak + "-day streak): " + dailyText(day) + ". Come back tomorrow for day "
                + (day % 7 + 1) + "!", NamedTextColor.GOLD));
    }

    void dailyMenu(Player pl) {
        Profile p = plugin.profiles.get(pl);
        Menus mm = plugin.menus;
        Menus.Menu m = mm.open(pl, 4, "Daily Reward");
        boolean ready = dailyReady(p);
        int next = nextDay(p);
        for (int d = 1; d <= 7; d++) {
            boolean done = ready ? d < next : d <= next;
            boolean now = ready && d == next;
            ItemStack it = Menus.item(done ? Material.LIME_STAINED_GLASS_PANE : dailyIcon(d),
                    Menus.t("Day " + d, now ? NamedTextColor.GOLD : done ? NamedTextColor.GREEN : NamedTextColor.GRAY).decorate(TextDecoration.BOLD),
                    List.of(Menus.t(dailyText(d), NamedTextColor.WHITE), Menus.t(done ? "Claimed ✔" : now ? "Ready - tap to claim!" : "Keep your streak going", done ? NamedTextColor.GREEN
                            : now ? NamedTextColor.YELLOW : NamedTextColor.DARK_GRAY)));
            if (now) it.editMeta(x -> x.setEnchantmentGlintOverride(true));
            mm.set(m, 9 + d, it, now ? c -> {
                claimDaily(pl);
                dailyMenu(pl);
            } : null);
        }
        ItemStack claim = Menus.item(ready ? Material.CHEST : Material.CLOCK, Menus.t(ready ? "CLAIM DAY " + next : "Come back tomorrow", ready ? NamedTextColor.GOLD : NamedTextColor.GRAY)
                .decorate(TextDecoration.BOLD), List.of(Menus.t(ready ? dailyText(next) : "Next reward in " + untilTomorrow(), NamedTextColor.WHITE),
                Menus.t("Streak: " + p.dailyStreak + " day" + (p.dailyStreak == 1 ? "" : "s") + " (miss a day and it starts over)", NamedTextColor.GRAY)));
        if (ready) claim.editMeta(x -> x.setEnchantmentGlintOverride(true));
        mm.set(m, 22, claim, ready ? c -> {
            claimDaily(pl);
            dailyMenu(pl);
        } : null);
        int claimable = claimable(p);
        mm.set(m, 30, Menus.item(Material.WRITABLE_BOOK, Menus.t("Quests", NamedTextColor.AQUA).decorate(TextDecoration.BOLD),
                List.of(Menus.t(claimable > 0 ? claimable + " ready to claim!" : "Daily and weekly tasks with rewards", claimable > 0 ? NamedTextColor.GREEN : NamedTextColor.GRAY))),
                c -> questMenu(pl));
        mm.set(m, 32, Menus.item(Material.ARROW, Menus.t("Back", NamedTextColor.GRAY), List.of()), c -> mm.main(pl));
        pl.openInventory(m.inv);
    }

    private void give(Player pl, ItemStack it) {
        plugin.storage.give(pl, it);
    }

    // ---------------------------------------------------------------- quests

    double counter(Profile p, String type) {
        return switch (type) {
            case "MINE" -> p.mined;
            case "EARN" -> p.earned;
            case "RANKUP" -> p.rankups;
            case "POWER" -> p.powerUses;
            case "GENS" -> p.genCollects;
            case "PLAY" -> p.playMinutes;
            case "MOBS" -> p.mobKills;
            case "GOLEM" -> p.golemFights;
            case "STORM" -> p.stormKills;
            case "CRATES" -> p.cratesOpened;
            case "TOKENS" -> p.tokensEarned;
            default -> 0;
        };
    }

    static String describe(Profile.Quest q) {
        long n = (long) q.target;
        return switch (q.type) {
            case "MINE" -> "Mine " + n + " blocks";
            case "EARN" -> "Earn " + Econ.money(q.target);
            case "RANKUP" -> "Rank up " + n + " time" + (n == 1 ? "" : "s");
            case "POWER" -> "Use your power " + n + " times";
            case "GENS" -> "Collect your gens " + n + " times";
            case "PLAY" -> "Play for " + n + " minutes";
            case "MOBS" -> "Defeat " + n + " dungeon mobs";
            case "GOLEM" -> "Help beat the Ore Golem" + (n > 1 ? " " + n + " times" : "");
            case "STORM" -> "Help beat the Wither Storm";
            case "CRATES" -> "Open " + n + " crates";
            case "TOKENS" -> "Earn " + n + " tokens";
            default -> q.type;
        };
    }

    static Material icon(String type) {
        return switch (type) {
            case "MINE" -> Material.IRON_PICKAXE;
            case "EARN" -> Material.GOLD_INGOT;
            case "RANKUP" -> Material.NETHER_STAR;
            case "POWER" -> Material.BLAZE_POWDER;
            case "GENS" -> Material.COAL_BLOCK;
            case "PLAY" -> Material.CLOCK;
            case "MOBS" -> Material.ZOMBIE_HEAD;
            case "GOLEM" -> Material.IRON_BLOCK;
            case "STORM" -> Material.WITHER_SKELETON_SKULL;
            case "CRATES" -> Material.TRIAL_KEY;
            default -> Material.PRISMARINE_CRYSTALS;
        };
    }

    double progress(Profile p, Profile.Quest q) {
        return Math.max(0, Math.min(q.target, counter(p, q.type) - q.base));
    }

    boolean done(Profile p, Profile.Quest q) {
        return progress(p, q) >= q.target;
    }

    int claimable(Profile p) {
        refresh(p);
        int n = 0;
        for (Profile.Quest q : p.quests) if (!q.claimed && done(p, q)) n++;
        if (!p.questBonus && allDaily(p)) n++;
        return n;
    }

    private boolean allDaily(Profile p) {
        int n = 0;
        for (Profile.Quest q : p.quests) if (!q.weekly && q.claimed) n++;
        return n >= 3;
    }

    /** New daily quests each day, new weekly quests each Monday. */
    void refresh(Profile p) {
        ThreadLocalRandom r = ThreadLocalRandom.current();
        double s = scale(p);
        if (p.questDay != today()) {
            p.quests.removeIf(q -> !q.weekly);
            p.questDay = today();
            p.questBonus = false;
            List<String> pool = new ArrayList<>(List.of("MINE", "EARN", "POWER", "GENS", "PLAY", "MOBS", "GOLEM"));
            if (p.rank < plugin.econ.maxRank) pool.add("RANKUP");
            java.util.Collections.shuffle(pool);
            if (!pool.subList(0, 3).contains("MINE")) pool.set(0, "MINE"); // always one mining quest: the easy one
            for (String t : pool.subList(0, 3)) {
                double target = switch (t) {
                    case "MINE" -> 150 + r.nextInt(6) * 50;
                    case "EARN" -> Math.max(500, Math.round(s * (0.6 + r.nextDouble() * 0.6)));
                    case "RANKUP" -> 1 + r.nextInt(2);
                    case "POWER" -> 10 + r.nextInt(3) * 5;
                    case "GENS" -> 8 + r.nextInt(3) * 4;
                    case "PLAY" -> 15 + r.nextInt(3) * 5;
                    case "MOBS" -> 10 + r.nextInt(3) * 5;
                    default -> 1;
                };
                p.quests.add(new Profile.Quest(t, false, target, counter(p, t), false));
            }
        }
        if (p.questWeek != week()) {
            p.quests.removeIf(q -> q.weekly);
            p.questWeek = week();
            List<String> pool = new ArrayList<>(List.of("MINE", "EARN", "PLAY", "MOBS", "STORM", "CRATES", "TOKENS", "GOLEM"));
            java.util.Collections.shuffle(pool);
            for (String t : pool.subList(0, 3)) {
                double target = switch (t) {
                    case "MINE" -> 2500 + r.nextInt(3) * 500;
                    case "EARN" -> Math.max(5000, Math.round(s * 5));
                    case "PLAY" -> 120 + r.nextInt(3) * 30;
                    case "MOBS" -> 75 + r.nextInt(3) * 25;
                    case "CRATES" -> 5;
                    case "TOKENS" -> 750 + r.nextInt(3) * 250;
                    case "GOLEM" -> 3;
                    default -> 1;
                };
                p.quests.add(new Profile.Quest(t, true, target, counter(p, t), false));
            }
        }
    }

    void claim(Player pl, Profile.Quest q) {
        Profile p = plugin.profiles.get(pl);
        if (q.claimed || !done(p, q)) return;
        q.claimed = true;
        double s = scale(p);
        String got;
        if (q.weekly) {
            p.add(s * 1.5);
            plugin.events.addTokens(p, 400);
            int pick = ThreadLocalRandom.current().nextInt(3);
            if (pick == 0) {
                p.petEggs++;
                got = Econ.money(s * 1.5) + ", 400 tokens and a Pet Egg";
            } else if (pick == 1) {
                give(pl, plugin.crates.key(Power.Rarity.EPIC, 1));
                got = Econ.money(s * 1.5) + ", 400 tokens and an Epic Crate Key";
            } else {
                plugin.events.giveBooster(p, "money", 1);
                got = Econ.money(s * 1.5) + ", 400 tokens and a 2x Money Booster";
            }
        } else {
            p.add(s * 0.3);
            plugin.events.addTokens(p, 60);
            got = Econ.money(s * 0.3) + " and 60 tokens";
        }
        pl.sendMessage(Component.text("✔ Quest done: " + describe(q) + " - you got " + got + "!", NamedTextColor.GREEN));
        pl.playSound(pl.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, 0.8f, 1.4f);
    }

    void claimBonus(Player pl) {
        Profile p = plugin.profiles.get(pl);
        if (p.questBonus || !allDaily(p)) return;
        p.questBonus = true;
        give(pl, plugin.crates.key(Power.Rarity.RARE, 1));
        plugin.events.addTokens(p, 100);
        pl.sendMessage(Component.text("★ All three daily quests done: a Rare Crate Key and 100 tokens!", NamedTextColor.GOLD));
        pl.playSound(pl.getLocation(), Sound.UI_TOAST_CHALLENGE_COMPLETE, 0.8f, 1.2f);
    }

    void questMenu(Player pl) {
        Profile p = plugin.profiles.get(pl);
        refresh(p);
        Menus mm = plugin.menus;
        Menus.Menu m = mm.open(pl, 5, "Quests");
        mm.set(m, 4, Menus.item(Material.CLOCK, Menus.t("Daily quests", NamedTextColor.AQUA).decorate(TextDecoration.BOLD),
                List.of(Menus.t("New ones in " + untilTomorrow(), NamedTextColor.GRAY), Menus.t("Each: money + 60 tokens", NamedTextColor.DARK_GRAY))), null);
        mm.set(m, 31, Menus.item(Material.CLOCK, Menus.t("Weekly quests", NamedTextColor.LIGHT_PURPLE).decorate(TextDecoration.BOLD),
                List.of(Menus.t("New ones in " + untilNextWeek(), NamedTextColor.GRAY), Menus.t("Each: lots of money, 400 tokens", NamedTextColor.DARK_GRAY),
                        Menus.t("+ a Pet Egg, Epic Key or booster", NamedTextColor.DARK_GRAY))), null);
        int di = 0, wi = 0;
        int[] daily = {10, 12, 14}, weekly = {19, 21, 23};
        for (Profile.Quest q : p.quests) {
            int slot;
            if (q.weekly) {
                if (wi >= 3) continue;
                slot = weekly[wi++] + 9;
            } else {
                if (di >= 3) continue;
                slot = daily[di++];
            }
            mm.set(m, slot, questItem(p, q), q.claimed || !done(p, q) ? null : c -> {
                claim(pl, q);
                questMenu(pl);
            });
        }
        boolean bonus = allDaily(p);
        ItemStack b = Menus.item(p.questBonus ? Material.LIME_STAINED_GLASS_PANE : Material.CHEST, Menus.t("All 3 daily quests", NamedTextColor.GOLD).decorate(TextDecoration.BOLD),
                List.of(Menus.t("Bonus: a Rare Crate Key + 100 tokens", NamedTextColor.WHITE), Menus.t(p.questBonus ? "Claimed ✔" : bonus ? "Tap to claim!" : "Finish and claim all three first",
                        p.questBonus ? NamedTextColor.GREEN : bonus ? NamedTextColor.YELLOW : NamedTextColor.DARK_GRAY)));
        if (bonus && !p.questBonus) b.editMeta(x -> x.setEnchantmentGlintOverride(true));
        mm.set(m, 16, b, bonus && !p.questBonus ? c -> {
            claimBonus(pl);
            questMenu(pl);
        } : null);
        mm.set(m, 40, Menus.item(Material.ARROW, Menus.t("Back", NamedTextColor.GRAY), List.of()), c -> dailyMenu(pl));
        pl.openInventory(m.inv);
    }

    private ItemStack questItem(Profile p, Profile.Quest q) {
        double prog = progress(p, q);
        boolean done = prog >= q.target;
        String bar = bar(prog / q.target);
        String num = q.type.equals("EARN") ? Econ.money(prog) + " / " + Econ.money(q.target) : Econ.num(Math.floor(prog)) + " / " + Econ.num(q.target);
        ItemStack it = Menus.item(q.claimed ? Material.LIME_STAINED_GLASS_PANE : icon(q.type), Menus.t(describe(q), q.claimed ? NamedTextColor.GREEN : done ? NamedTextColor.GOLD
                : NamedTextColor.WHITE).decorate(TextDecoration.BOLD), List.of(Menus.t(bar + " " + num, done ? NamedTextColor.GREEN : NamedTextColor.GRAY),
                Menus.t(q.claimed ? "Claimed ✔" : done ? "Tap to claim!" : q.weekly ? "Weekly quest" : "Daily quest", q.claimed ? NamedTextColor.GREEN
                        : done ? NamedTextColor.YELLOW : NamedTextColor.DARK_GRAY)));
        if (done && !q.claimed) it.editMeta(x -> x.setEnchantmentGlintOverride(true));
        return it;
    }

    static String bar(double f) {
        int n = (int) Math.round(Math.max(0, Math.min(1, f)) * 10);
        return "■".repeat(n) + "□".repeat(10 - n);
    }

    /** Every minute: playtime for quests, and a nudge when a quest is done. */
    void minute() {
        for (Player pl : Bukkit.getOnlinePlayers()) {
            Profile p = plugin.profiles.get(pl);
            p.playMinutes++;
            int c = claimable(p);
            if (c > 0 && p.playMinutes % 5 == 0)
                pl.sendMessage(Component.text("✔ You have " + c + " quest reward" + (c == 1 ? "" : "s") + " to claim: /quests", NamedTextColor.GREEN));
        }
    }

    // ---------------------------------------------------------------- the guide for new players

    record Step(String text, String counter, double need) {
    }

    static final Step[] STEPS = {
            new Step("Break 20 blocks in Mine #1 (follow the sparkles)", "MINE", 20),
            new Step("Rank up! Tap the Rank Up NPC or type /rankup", "RANK", 1),
            new Step("Claim your free daily reward at the Rewards NPC", "DAILY", 1),
            new Step("Use your superpower: hold the glowing item and tap", "POWER", 1),
            new Step("Buy a pickaxe enchant with tokens: /enchants", "ENCHANT", 1),
            new Step("Hatch your free Pet Egg: /pets", "PET", 1),
            new Step("Go to your plot (/plot) and tap your gen to collect it", "GENS", 1),
            new Step("Walk into the Box Portal by spawn: it goes to all 17 boxes", "PORTAL", 1),
    };

    private double guideCounter(Profile p, String c) {
        return switch (c) {
            case "MINE" -> p.mined;
            case "RANK" -> p.rankups;
            case "DAILY" -> p.dailyDay == today() ? 1 : 0;
            case "POWER" -> p.powerUses;
            case "ENCHANT" -> {
                int n = 0;
                for (int v : p.enchants.values()) n += v;
                yield n;
            }
            case "PET" -> p.pets.size();
            case "PORTAL" -> p.portalUses;
            default -> p.genCollects;
        };
    }

    void startGuide(Profile p, int step) {
        p.guide = step;
        if (step >= 0 && step < STEPS.length) {
            String c = STEPS[step].counter();
            p.guideBase = c.equals("DAILY") ? 0 : (int) guideCounter(p, c);
        }
    }

    void skipGuide(Player pl) {
        Profile p = plugin.profiles.get(pl);
        p.guide = -1;
        BossBar b = guideBars.remove(pl.getUniqueId());
        if (b != null) pl.hideBossBar(b);
    }

    /** Every second: move the guide on, reward each step, point the way. */
    void guideTick(int second) {
        for (Player pl : Bukkit.getOnlinePlayers()) {
            Profile p = plugin.profiles.get(pl);
            BossBar bar = guideBars.get(pl.getUniqueId());
            if (p.guide < 0 || p.guide >= STEPS.length) {
                if (bar != null) {
                    pl.hideBossBar(bar);
                    guideBars.remove(pl.getUniqueId());
                }
                continue;
            }
            Step st = STEPS[p.guide];
            double prog = st.counter().equals("DAILY") ? guideCounter(p, "DAILY") : guideCounter(p, st.counter()) - p.guideBase;
            if (prog >= st.need()) {
                reward(pl, p, p.guide);
                startGuide(p, p.guide + 1);
                if (p.guide >= STEPS.length) {
                    p.guide = -1;
                    pl.showTitle(Title.title(Component.text("GUIDE DONE!", NamedTextColor.GOLD, TextDecoration.BOLD),
                            Component.text("Now rank up, rebirth and collect them all", NamedTextColor.YELLOW)));
                    pl.sendMessage(Component.text("★ You finished the guide! Daily rewards and quests are in the Rewards menu: /daily", NamedTextColor.GOLD));
                    continue;
                }
                st = STEPS[p.guide];
                prog = 0;
            }
            if (bar == null) {
                bar = BossBar.bossBar(Component.empty(), 0, BossBar.Color.PINK, BossBar.Overlay.PROGRESS);
                guideBars.put(pl.getUniqueId(), bar);
                pl.showBossBar(bar);
            }
            String count = st.need() > 1 ? " (" + (int) Math.min(prog, st.need()) + "/" + (int) st.need() + ")" : "";
            bar.name(Component.text("GUIDE " + (p.guide + 1) + "/" + STEPS.length + ": ", NamedTextColor.LIGHT_PURPLE, TextDecoration.BOLD)
                    .append(Component.text(st.text() + count, NamedTextColor.WHITE)));
            bar.progress((float) Math.max(0, Math.min(1, prog / st.need())));
            Location to = switch (st.counter()) {
                case "MINE" -> {
                    Mines.Mine m = plugin.mines.list.get(0);
                    yield new Location(plugin.world, m.cx + 0.5, BoxPlugin.GROUND + 2, m.cz + 0.5);
                }
                case "RANK" -> new Location(plugin.world, 7.5, BoxPlugin.GROUND + 2, Spawn.SPAWN_Z - 4.5);
                case "DAILY" -> new Location(plugin.world, -8.5, BoxPlugin.GROUND + 2, Spawn.SPAWN_Z + 2.5);
                case "PORTAL" -> new Location(plugin.world, Portals.BOX1_X + 0.5, BoxPlugin.GROUND + 2, Portals.BOX1_Z + 0.5);
                default -> null;
            };
            if (to != null && pl.getWorld() == to.getWorld()) sparkles(pl, to);
        }
    }

    /** A short dotted line from the player toward where the step happens. */
    private void sparkles(Player pl, Location to) {
        Location from = pl.getLocation().add(0, 1.2, 0);
        Vector d = to.toVector().subtract(from.toVector());
        double len = d.length();
        if (len < 3) return;
        d.normalize();
        for (double s = 1.5; s < Math.min(len, 9); s += 1.2) pl.spawnParticle(Particle.HAPPY_VILLAGER, from.clone().add(d.clone().multiply(s)), 1, 0, 0, 0, 0);
    }

    private void reward(Player pl, Profile p, int step) {
        double s = scale(p);
        String got;
        switch (step) {
            case 0 -> {
                p.add(Math.max(300, s * 0.3));
                plugin.events.addTokens(p, 25);
                got = Econ.money(Math.max(300, s * 0.3)) + " and 25 tokens";
            }
            case 1, 2, 3 -> {
                plugin.events.addTokens(p, step == 3 ? 100 : 50);
                got = (step == 3 ? 100 : 50) + " tokens";
            }
            case 4 -> {
                p.petEggs++;
                got = "a Pet Egg";
            }
            case 5 -> {
                give(pl, plugin.crates.key(Power.Rarity.RARE, 1));
                got = "a Rare Crate Key";
            }
            default -> {
                p.add(s * 0.5);
                plugin.events.addTokens(p, 100);
                got = Econ.money(s * 0.5) + " and 100 tokens";
            }
        }
        pl.sendMessage(Component.text("✔ Guide step done! You got " + got + ".", NamedTextColor.LIGHT_PURPLE));
        pl.playSound(pl.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, 0.7f, 1.6f);
    }

    void quit(Player pl) {
        BossBar b = guideBars.remove(pl.getUniqueId());
        if (b != null) pl.hideBossBar(b);
    }
}
