package net.moddedrealms.box;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import net.kyori.adventure.bossbar.BossBar;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.title.Title;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.entity.Player;

/**
 * Short timed events for everyone (Money Rush, Token Storm, Key All, Lucky Mine), boosters (your own 2x money or
 * tokens, and global ones that boost the whole server and can be thanked), and every money/token multiplier in one
 * place so the numbers in the menus match what you get.
 */
final class Events {

    enum Kind {
        MONEY_RUSH("Money Rush", "2x money from mining", NamedTextColor.GREEN, 300),
        TOKEN_STORM("Token Storm", "3x tokens from mining", NamedTextColor.AQUA, 300),
        KEY_ALL("Key All", "a crate key for everyone online", NamedTextColor.GOLD, 0),
        LUCKY_MINE("Lucky Mine", "one mine pays 4x and drops keys", NamedTextColor.YELLOW, 240);

        final String label, what;
        final NamedTextColor color;
        final int seconds;

        Kind(String label, String what, NamedTextColor color, int seconds) {
            this.label = label;
            this.what = what;
            this.color = color;
            this.seconds = seconds;
        }
    }

    static final long BOOST_MS = 30 * 60_000L, GLOBAL_MS = 20 * 60_000L;

    private final BoxPlugin plugin;
    Kind event;
    long eventUntil;
    int luckyMine;
    private long nextEventAt;
    UUID globalBy;
    String globalName;
    long globalUntil;
    private final Set<UUID> thanked = new HashSet<>();
    private final BossBar eventBar = BossBar.bossBar(Component.empty(), 1f, BossBar.Color.YELLOW, BossBar.Overlay.PROGRESS);
    private final BossBar globalBar = BossBar.bossBar(Component.empty(), 1f, BossBar.Color.GREEN, BossBar.Overlay.PROGRESS);

    Events(BoxPlugin plugin) {
        this.plugin = plugin;
        nextEventAt = System.currentTimeMillis() + everyMs() / 3;
    }

    private long everyMs() {
        return Math.max(5, plugin.getConfig().getInt("events.every-minutes", 20)) * 60_000L;
    }

    // ---------------------------------------------------------------- multipliers

    boolean active(Kind k) {
        return event == k && System.currentTimeMillis() < eventUntil;
    }

    boolean globalOn() {
        return globalBy != null && System.currentTimeMillis() < globalUntil;
    }

    /** Money from mining: pet, your booster, the global booster, Money Rush. (Rank, fortune, rebirths are in Econ.) */
    double money(Player pl) {
        Profile p = plugin.profiles.get(pl);
        double m = 1 + plugin.pets.bonus(p, Pets.Stat.MONEY);
        if (System.currentTimeMillis() < p.moneyBoostUntil) m *= 2;
        if (globalOn()) m *= 1.5;
        if (active(Kind.MONEY_RUSH)) m *= 2;
        m *= 1 + 0.05 * p.enchant("GREED");
        return m;
    }

    /** Tokens: rebirths, pet, your booster, Token Storm. */
    double tokens(Profile p) {
        double m = (1 + 0.25 * p.rebirths) * (1 + plugin.pets.bonus(p, Pets.Stat.TOKENS));
        if (System.currentTimeMillis() < p.tokenBoostUntil) m *= 2;
        if (active(Kind.TOKEN_STORM)) m *= 3;
        return m;
    }

    /** Gens and machines: pet, the global booster. */
    double gens(Profile p) {
        return (1 + plugin.pets.bonus(p, Pets.Stat.GENS)) * (globalOn() ? 1.5 : 1);
    }

    double lucky(Mines.Mine m) {
        return active(Kind.LUCKY_MINE) && m.n == luckyMine ? 4 : 1;
    }

    void addTokens(Profile p, double amount) {
        if (amount <= 0) return;
        p.tokens += amount;
        p.tokensEarned += amount;
    }

    // ---------------------------------------------------------------- boosters

    static String boosterLabel(String kind) {
        return switch (kind) {
            case "money" -> "2x Money Booster (30 min)";
            case "tokens" -> "2x Token Booster (30 min)";
            default -> "Global Money Booster (1.5x for everyone, 20 min)";
        };
    }

    void giveBooster(Profile p, String kind, int n) {
        p.boosters.merge(kind, n, Integer::sum);
    }

    void activate(Player pl, String kind) {
        Profile p = plugin.profiles.get(pl);
        if (p.boosters(kind) <= 0) {
            plugin.deny(pl, "You don't have that booster. Get them from daily rewards, quests and the Token Shop.");
            return;
        }
        long now = System.currentTimeMillis();
        switch (kind) {
            case "money" -> p.moneyBoostUntil = Math.max(now, p.moneyBoostUntil) + BOOST_MS;
            case "tokens" -> p.tokenBoostUntil = Math.max(now, p.tokenBoostUntil) + BOOST_MS;
            default -> {
                if (globalOn()) {
                    plugin.deny(pl, globalName + "'s global booster is still on - wait till it ends.");
                    return;
                }
                globalBy = pl.getUniqueId();
                globalName = pl.getName();
                globalUntil = now + GLOBAL_MS;
                thanked.clear();
                Bukkit.broadcast(Component.text("⚡ " + pl.getName() + " started a Global Money Booster: 1.5x money for everyone for 20 minutes! ",
                        NamedTextColor.GREEN, TextDecoration.BOLD).append(Component.text("Type /thanks", NamedTextColor.YELLOW)));
                for (Player o : Bukkit.getOnlinePlayers()) o.playSound(o.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, 0.7f, 1.5f);
            }
        }
        p.boosters.merge(kind, -1, Integer::sum);
        if (!kind.equals("global")) {
            pl.sendMessage(Component.text("⚡ " + boosterLabel(kind) + " is on! (" + mins(kind.equals("money") ? p.moneyBoostUntil : p.tokenBoostUntil) + " left)",
                    NamedTextColor.GREEN));
            pl.playSound(pl.getLocation(), Sound.BLOCK_BEACON_POWER_SELECT, 0.8f, 1.4f);
        }
    }

    void thanks(Player pl) {
        if (!globalOn()) {
            plugin.deny(pl, "There's no global booster on right now.");
            return;
        }
        if (pl.getUniqueId().equals(globalBy)) {
            plugin.deny(pl, "You can't thank yourself!");
            return;
        }
        if (!thanked.add(pl.getUniqueId())) {
            plugin.deny(pl, "You already thanked " + globalName + ".");
            return;
        }
        addTokens(plugin.profiles.get(pl), 10);
        Player by = Bukkit.getPlayer(globalBy);
        if (by != null) {
            addTokens(plugin.profiles.get(by), 25);
            by.sendMessage(Component.text(pl.getName() + " thanked you for the booster! +25 tokens", NamedTextColor.GREEN));
        }
        Bukkit.broadcast(Component.text(pl.getName() + " thanked " + globalName + " for the booster! ", NamedTextColor.GREEN)
                .append(Component.text("(+10 tokens - /thanks)", NamedTextColor.GRAY)));
    }

    static String mins(long until) {
        long s = Math.max(0, (until - System.currentTimeMillis()) / 1000);
        return s / 60 + ":" + String.format("%02d", s % 60);
    }

    // ---------------------------------------------------------------- events

    void start(Kind k) {
        long now = System.currentTimeMillis();
        nextEventAt = now + everyMs();
        if (k == Kind.KEY_ALL) {
            for (Player p : Bukkit.getOnlinePlayers()) {
                Power.Rarity r = ThreadLocalRandom.current().nextDouble() < 0.25 ? Power.Rarity.EPIC : Power.Rarity.RARE;
                for (org.bukkit.inventory.ItemStack left : p.getInventory().addItem(plugin.crates.key(r, 1)).values())
                    p.getWorld().dropItemNaturally(p.getLocation(), left);
                p.sendMessage(Component.text("🗝 KEY ALL! You got " + (r == Power.Rarity.EPIC ? "an Epic" : "a Rare") + " Crate Key - open it at the crates by spawn.", NamedTextColor.GOLD));
                p.showTitle(Title.title(Component.text("KEY ALL!", NamedTextColor.GOLD, TextDecoration.BOLD), Component.text("A free crate key for everyone", NamedTextColor.YELLOW)));
                p.playSound(p.getLocation(), Sound.UI_TOAST_CHALLENGE_COMPLETE, 0.8f, 1.2f);
            }
            return;
        }
        event = k;
        eventUntil = now + k.seconds * 1000L;
        Component sub = Component.text(k.what, NamedTextColor.WHITE);
        if (k == Kind.LUCKY_MINE) {
            luckyMine = pickLuckyMine();
            Mines.Mine m = plugin.mines.list.get(luckyMine - 1);
            sub = Component.text("Mine #" + m.n + " (" + m.ore + ") pays 4x and drops keys!", NamedTextColor.WHITE);
        }
        for (Player p : Bukkit.getOnlinePlayers()) {
            p.showTitle(Title.title(Component.text(k.label.toUpperCase(), k.color, TextDecoration.BOLD), sub));
            p.playSound(p.getLocation(), Sound.EVENT_RAID_HORN, 0.6f, 1.4f);
        }
        Bukkit.broadcast(Component.text("★ EVENT: " + k.label + "! ", k.color, TextDecoration.BOLD).append(sub)
                .append(Component.text(" (" + k.seconds / 60 + " min)", NamedTextColor.GRAY)));
    }

    /** A mine most of the players online can mine in, so newcomers get the fun too. */
    private int pickLuckyMine() {
        List<Integer> ranks = new ArrayList<>();
        for (Player p : Bukkit.getOnlinePlayers()) ranks.add(plugin.profiles.get(p).rank);
        ranks.sort(null);
        int rank = ranks.isEmpty() ? 1 : ranks.get(ranks.size() / 3);
        int best = 1;
        for (Mines.Mine m : plugin.mines.list) if (m.n <= 10 && Mines.rankFor(m.n) <= rank) best = m.n;
        return 1 + ThreadLocalRandom.current().nextInt(best);
    }

    /** Every second: start events, end them, keep the bars up to date. */
    void second() {
        long now = System.currentTimeMillis();
        if (event != null && now >= eventUntil) {
            Bukkit.broadcast(Component.text(event.label + " is over.", NamedTextColor.GRAY));
            event = null;
        }
        if (globalBy != null && now >= globalUntil) {
            Bukkit.broadcast(Component.text(globalName + "'s global booster ran out. Thanks, " + globalName + "!", NamedTextColor.GRAY));
            globalBy = null;
        }
        if (event == null && now >= nextEventAt && !Bukkit.getOnlinePlayers().isEmpty()) {
            if (plugin.golem.alive() || plugin.storm.alive()) nextEventAt = now + 60_000; // one big thing at a time
            else {
                Kind[] all = Kind.values();
                start(all[ThreadLocalRandom.current().nextInt(all.length)]);
            }
        }
        if (event != null) {
            eventBar.name(Component.text("★ " + event.label.toUpperCase() + ": ", event.color, TextDecoration.BOLD)
                    .append(Component.text(event == Kind.LUCKY_MINE ? "Mine #" + luckyMine + " pays 4x" : event.what, NamedTextColor.WHITE))
                    .append(Component.text("  " + mins(eventUntil), NamedTextColor.GRAY)));
            eventBar.progress((float) Math.max(0, Math.min(1, (eventUntil - now) / (event.seconds * 1000.0))));
        }
        if (globalOn()) {
            globalBar.name(Component.text("⚡ 1.5x money for everyone ", NamedTextColor.GREEN, TextDecoration.BOLD)
                    .append(Component.text("thanks to " + globalName + "! /thanks  " + mins(globalUntil), NamedTextColor.WHITE)));
            globalBar.progress((float) Math.max(0, Math.min(1, (globalUntil - now) / (double) GLOBAL_MS)));
        }
        for (Player p : Bukkit.getOnlinePlayers()) {
            if (event != null) p.showBossBar(eventBar);
            else p.hideBossBar(eventBar);
            if (globalOn()) p.showBossBar(globalBar);
            else p.hideBossBar(globalBar);
        }
    }

    /** For the sidebar: what's on, or when the next event is. */
    String sidebar() {
        if (event != null) return event.label + " " + mins(eventUntil);
        return "in " + mins(nextEventAt);
    }

    long nextEventAt() {
        return nextEventAt;
    }

    static Material icon(String kind) {
        return switch (kind) {
            case "money" -> Material.GOLD_BLOCK;
            case "tokens" -> Material.PRISMARINE_CRYSTALS;
            default -> Material.BEACON;
        };
    }
}
