package net.moddedrealms.roles;

import com.google.common.io.ByteArrayDataOutput;
import com.google.common.io.ByteStreams;
import io.papermc.paper.event.player.AsyncChatEvent;
import io.papermc.paper.scoreboard.numbers.NumberFormat;
import java.io.File;
import java.io.IOException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.title.Title;
import org.bukkit.Bukkit;
import org.bukkit.Difficulty;
import org.bukkit.GameMode;
import org.bukkit.GameRule;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.WorldCreator;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.AbstractArrow;
import org.bukkit.entity.Display;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.entity.TextDisplay;
import org.bukkit.entity.Wolf;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.CreatureSpawnEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.entity.EntityTargetEvent;
import org.bukkit.event.entity.FoodLevelChangeEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.entity.ProjectileLaunchEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerRespawnEvent;
import org.bukkit.event.player.PlayerSwapHandItemsEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.potion.PotionEffect;
import org.bukkit.scoreboard.Objective;
import org.bukkit.scoreboard.Scoreboard;
import org.bukkit.scoreboard.Team;
import org.jetbrains.annotations.NotNull;

/**
 * R0les: kit PvP. Everyone starts as Mafia; kills move you up the roles (Thug, Smuggler, Hitman, Enforcer,
 * Underboss, Godfather) and dying drops you back to Mafia. Kill someone with a higher role and you take it.
 */
public final class RolesPlugin extends JavaPlugin implements Listener {

    static final class PState {
        Role role = Role.MAFIA;
        /** The limited kit worn in the arena, and the one copied in the Kit Room for the next drop. */
        LimitedKit limited, chosen;
        int streak;
        boolean fighting;
        long protectedUntil, spawnConfirmUntil;
        Scoreboard board;
    }

    NamespacedKey tagKey;
    Arena arena;
    Bots bots;
    Combat combat;
    Abilities abilities;
    Stats stats;
    Kits kits;
    Unstable unstable;
    private Perms perms;
    private final Map<UUID, PState> states = new HashMap<>();
    private final List<TextDisplay> displays = new ArrayList<>();
    private TextDisplay leaderboard;
    private long ticks;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        tagKey = new NamespacedKey(this, "tag");
        combat = new Combat(this);
        abilities = new Abilities(this);
        kits = new Kits(this);
        unstable = new Unstable(this);
        stats = new Stats(this);
        stats.load();
        bots = new Bots(this);
        arena = new Arena(this);
        perms = new Perms(this);
        if (getServer().getPluginManager().getPlugin("LuckPerms") != null) perms.hook();

        World w = Bukkit.getWorld("roles");
        if (w == null) w = new WorldCreator("roles").generator(new Arena.Void()).createWorld();
        arena.world = w;
        w.setGameRule(GameRule.DO_DAYLIGHT_CYCLE, false);
        w.setGameRule(GameRule.DO_WEATHER_CYCLE, false);
        w.setGameRule(GameRule.DO_MOB_SPAWNING, false);
        w.setGameRule(GameRule.KEEP_INVENTORY, true);
        w.setGameRule(GameRule.FALL_DAMAGE, false);
        w.setGameRule(GameRule.DO_IMMEDIATE_RESPAWN, true);
        w.setGameRule(GameRule.ANNOUNCE_ADVANCEMENTS, false);
        w.setGameRule(GameRule.DO_FIRE_TICK, false);
        w.setGameRule(GameRule.SHOW_DEATH_MESSAGES, false);
        w.setGameRule(GameRule.NATURAL_REGENERATION, true);
        w.setDifficulty(Difficulty.NORMAL); // bots' hits are mob attacks: Peaceful would drop them
        w.setStorm(false);
        w.setTime(getConfig().getLong("time", 12800));
        w.setSpawnLocation(arena.lobby());
        for (int cx = -4; cx <= 3; cx++) for (int cz = -4; cz <= 3; cz++) w.getChunkAt(cx, cz).addPluginChunkTicket(this);
        File data = new File(getDataFolder(), "world.yml");
        YamlConfiguration wy = YamlConfiguration.loadConfiguration(data);
        if (wy.getInt("built", 0) < Arena.VERSION) {
            arena.build();
            wy.set("built", Arena.VERSION);
            try {
                wy.save(data);
            } catch (IOException e) {
                getLogger().warning("Couldn't save world.yml: " + e.getMessage());
            }
        }
        spawnDisplays();

        getServer().getMessenger().registerOutgoingPluginChannel(this, "BungeeCord");
        getServer().getPluginManager().registerEvents(this, this);
        getServer().getPluginManager().registerEvents(unstable, this);
        getServer().getScheduler().runTaskTimer(this, this::tick, 1, 1);
        for (Player p : getServer().getOnlinePlayers()) join(p);
        getLogger().info("R0les ready: " + Role.values().length + " roles, bots " + (bots.enabled() ? "on" : "off"));
    }

    @Override
    public void onDisable() {
        bots.clear();
        abilities.clear();
        for (TextDisplay d : displays) if (d.isValid()) d.remove();
        stats.save(true);
    }

    // ---------------------------------------------------------------- state

    PState state(Player p) {
        return states.computeIfAbsent(p.getUniqueId(), k -> new PState());
    }

    Role role(Player p) {
        return state(p).role;
    }

    /** What the player shows as: their limited kit's name, or their role. */
    String label(PState s) {
        return s.limited != null ? s.limited.label : s.role.label;
    }

    net.kyori.adventure.text.format.TextColor color(PState s) {
        return s.limited != null ? s.limited.color : s.role.color;
    }

    /** The role this player counts as when killed (a limited kit counts as its tier). */
    Role worth(PState s) {
        return s.limited != null ? s.limited.tier : s.role;
    }

    Kits.Kit currentKit(PState s) {
        return s.limited != null ? kits.build(s.limited) : kits.build(s.role);
    }

    /** Why `p` can't copy `k` now, or null if they can. */
    String cantUse(Player p, LimitedKit k) {
        if (p.hasPermission("roles.admin") && p.getGameMode() == GameMode.CREATIVE) return null;
        Stats.Entry e = stats.all.get(p.getUniqueId());
        if (e == null || !e.has(k)) return "Locked: " + k.unlockText;
        long left = e.cooldownLeft(k);
        if (left > 0) return "You died with it: ready again in " + time(left);
        return null;
    }

    static String time(long ms) {
        long m = (ms + 59_999) / 60_000;
        return m >= 60 ? (m / 60) + " h " + (m % 60) + " min" : m + " min";
    }

    boolean fighting(Player p) {
        PState s = states.get(p.getUniqueId());
        return s != null && s.fighting && p.getWorld() == arena.world && !p.isDead();
    }

    boolean isProtected(Player p) {
        PState s = states.get(p.getUniqueId());
        return s != null && System.currentTimeMillis() < s.protectedUntil;
    }

    void unprotect(Player p) {
        PState s = states.get(p.getUniqueId());
        if (s != null) s.protectedUntil = 0;
    }

    Role roleForStreak(int streak) {
        Role best = Role.MAFIA;
        for (Role r : Role.values()) {
            if (r == Role.MAFIA) continue;
            if (streak >= getConfig().getInt("streak." + r.name().toLowerCase(), 99)) best = r;
        }
        return best;
    }

    /** The next role by streak and how many kills away it is (null at the top). */
    private String nextLine(PState s) {
        if (s.role == Role.GODFATHER) return null;
        Role next = s.role.next();
        int need = getConfig().getInt("streak." + next.name().toLowerCase(), 99) - s.streak;
        return next.label + " in " + Math.max(1, need);
    }

    String nameOf(Entity e) {
        if (e instanceof Player p) return p.getName();
        Bots.Bot b = bots.of(e);
        return b != null ? "[BOT] " + b.name : e.getName();
    }

    /** Can `p` hurt `t` right now? (players in the arena who aren't protected, and bots) */
    boolean isFoe(Player p, LivingEntity t) {
        if (t == p || !t.isValid() || t.isDead()) return false;
        if (t instanceof Player o) return fighting(o) && !isProtected(o) && o.getGameMode() != GameMode.CREATIVE && o.getGameMode() != GameMode.SPECTATOR;
        Bots.Bot b = bots.of(t);
        return b != null && b.alive();
    }

    List<LivingEntity> foesNear(Player p, double r) {
        List<LivingEntity> out = new ArrayList<>();
        for (Entity e : p.getNearbyEntities(r, r, r))
            if (e instanceof LivingEntity le && isFoe(p, le) && le.getLocation().distanceSquared(p.getLocation()) <= r * r) out.add(le);
        return out;
    }

    /** Ability damage from `by` (no direct entity, so anticheat reach checks never see it as a punch). */
    void abilityHit(LivingEntity t, double dmg, Player by) {
        Bots.Bot b = bots.of(t);
        if (b != null) {
            bots.hurt(b, dmg, by, null, null, 0);
            return;
        }
        if (t instanceof Player o) {
            combat.tag(o.getUniqueId(), by.getUniqueId(), null);
            o.damage(dmg, Abilities.source());
        }
    }

    // ---------------------------------------------------------------- lobby and arena

    private void join(Player p) {
        PState s = state(p);
        s.board = getServer().getScoreboardManager().getNewScoreboard();
        p.setScoreboard(s.board);
        perms.refresh(p);
        toLobby(p);
    }

    void toLobby(Player p) {
        PState s = state(p);
        s.fighting = false;
        s.role = Role.MAFIA;
        s.limited = null;
        s.chosen = null;
        s.streak = 0;
        s.protectedUntil = 0;
        abilities.dismiss(p.getUniqueId());
        p.getInventory().clear();
        for (PotionEffect e : p.getActivePotionEffects()) p.removePotionEffect(e.getType());
        p.setGlowing(false);
        p.setFallDistance(0);
        p.setVelocity(new org.bukkit.util.Vector());
        if (!(p.getGameMode() == GameMode.CREATIVE && p.hasPermission("roles.admin"))) p.setGameMode(GameMode.ADVENTURE);
        Kits.heal(p);
        p.teleport(arena.lobby());
        lobbyItems(p);
    }

    private void lobbyItems(Player p) {
        p.getInventory().setItem(0, kits.item(Material.IRON_SWORD, 1, Kits.plain("⚔ Fight! (right-click)", NamedTextColor.RED).decoration(TextDecoration.BOLD, true),
                List.of(Kits.plain("Drops you into the arena as Mafia", NamedTextColor.GRAY), Kits.plain("(or just jump off the platform)", NamedTextColor.DARK_GRAY)), "lobby:fight"));
        p.getInventory().setItem(4, kits.item(Material.BOOK, 1, Kits.plain("The Roles (right-click)", NamedTextColor.GOLD).decoration(TextDecoration.BOLD, true),
                List.of(Kits.plain("Every kit and ability, and how to get it", NamedTextColor.GRAY)), "lobby:menu"));
        if (hubServer() != null) p.getInventory().setItem(8, kits.item(Material.RED_BED, 1, Kits.plain("Back to the hub (right-click)", NamedTextColor.AQUA),
                List.of(), "lobby:hub"));
        p.getInventory().setHeldItemSlot(0);
    }

    /** Into the arena as Mafia (a fresh life). */
    void startFight(Player p, boolean teleport) {
        PState s = state(p);
        s.fighting = true;
        s.role = Role.MAFIA;
        s.streak = 0;
        s.limited = s.chosen != null && cantUse(p, s.chosen) == null ? s.chosen : null;
        s.chosen = null;
        s.protectedUntil = System.currentTimeMillis() + getConfig().getLong("spawn-protection-seconds", 3) * 1000L;
        if (teleport) p.teleport(arena.randomSpot());
        if (!(p.getGameMode() == GameMode.CREATIVE && p.hasPermission("roles.admin"))) p.setGameMode(GameMode.ADVENTURE);
        kits.apply(p, currentKit(s));
        if (s.limited != null)
            p.showTitle(Title.title(Component.text(s.limited.label.toUpperCase(), s.limited.color, TextDecoration.BOLD),
                    Component.text("Limited kit: die with it and it rests for " + time(getConfig().getLong("limited-kits.cooldown-minutes", 120) * 60_000L), NamedTextColor.GRAY),
                    Title.Times.times(Duration.ofMillis(150), Duration.ofMillis(2000), Duration.ofMillis(400))));
        else p.showTitle(Title.title(Component.text("MAFIA", Role.MAFIA.color, TextDecoration.BOLD),
                Component.text("Get kills to climb the roles", NamedTextColor.GRAY), Title.Times.times(Duration.ofMillis(150), Duration.ofMillis(1500), Duration.ofMillis(400))));
        p.playSound(p.getLocation(), Sound.ITEM_ARMOR_EQUIP_LEATHER, 1, 1);
    }

    // ---------------------------------------------------------------- kills

    void announceUpgrade(Component who, Role before, Role after) {
        if (after == Role.GODFATHER) {
            Component msg = Component.text("👑 ", NamedTextColor.GOLD).append(who).append(Component.text(" is the GODFATHER! Take them out to take the role.", NamedTextColor.GOLD, TextDecoration.BOLD));
            for (Player p : getServer().getOnlinePlayers()) {
                p.sendMessage(msg);
                p.playSound(p.getLocation(), Sound.EVENT_RAID_HORN, 0.6f, 1.2f);
            }
        } else if (after.ordinal() >= Role.ENFORCER.ordinal()) {
            Component msg = Component.text("★ ", after.color).append(who).append(Component.text(" is now " + an(after) + " " + after.label + "!", after.color));
            for (Player p : getServer().getOnlinePlayers()) p.sendMessage(msg);
        }
    }

    private static String an(Role r) {
        return "AEIOU".indexOf(r.label.charAt(0)) >= 0 ? "an" : "a";
    }

    void killMessage(Component victim, Role was, Component killer) {
        killMessage(victim, was.label, was.color, was.ordinal() >= Role.SMUGGLER.ordinal(), killer);
    }

    void killMessage(Component victim, String label, net.kyori.adventure.text.format.TextColor color, boolean lost, Component killer) {
        Component msg = Component.text("☠ ", NamedTextColor.DARK_GRAY).append(victim)
                .append(Component.text(" (" + label + ")", color));
        msg = killer == null ? msg.append(Component.text(" died", NamedTextColor.GRAY))
                : msg.append(Component.text(" was taken out by ", NamedTextColor.GRAY)).append(killer);
        if (lost) msg = msg.append(Component.text(" and lost their role", NamedTextColor.DARK_GRAY));
        for (Player p : getServer().getOnlinePlayers()) p.sendMessage(msg);
    }

    /** `killer` took out someone (a player or a bot) who had role `victimRole`. */
    void creditKill(Player killer, Component victim, Role victimRole, boolean bot) {
        creditKill(killer, victim, victimRole, victimRole.label, victimRole.color, victimRole.ordinal() >= Role.SMUGGLER.ordinal(), bot);
    }

    void creditKill(Player killer, Component victim, Role victimRole, String victimLabel, net.kyori.adventure.text.format.TextColor victimColor, boolean lost, boolean bot) {
        PState s = state(killer);
        Stats.Entry st = stats.get(killer.getUniqueId(), killer.getName());
        Component killerName = Component.text(killer.getName(), color(s));
        if (bot) st.botKills++;
        else st.kills++;
        if (!fighting(killer)) {
            killMessage(victim, victimLabel, victimColor, lost, killerName);
            return;
        }
        if (bot && !getConfig().getBoolean("bots.count-kills", true)) {
            Kits.heal(killer);
            killMessage(victim, victimLabel, victimColor, lost, killerName);
            return;
        }
        s.streak++;
        st.best = Math.max(st.best, s.streak);
        st.seasonKill();
        Role before = s.role;
        Role after = s.limited != null ? before : Role.max(Role.max(before, roleForStreak(s.streak)), victimRole);
        killMessage(victim, victimLabel, victimColor, lost, killerName);
        checkUnlocks(killer, st);
        if (after != before) {
            s.role = after;
            if (after == Role.GODFATHER) st.godfathers++;
            kits.give(killer, after);
            boolean took = victimRole == after && roleForStreak(s.streak).ordinal() < after.ordinal();
            killer.showTitle(Title.title(Component.text("⬆ " + after.label.toUpperCase(), after.color, TextDecoration.BOLD),
                    Component.text(took ? "You took their role! " : "", NamedTextColor.YELLOW).append(Component.text("New ability: " + after.ability, NamedTextColor.GRAY)),
                    Title.Times.times(Duration.ofMillis(100), Duration.ofMillis(2000), Duration.ofMillis(500))));
            killer.playSound(killer.getLocation(), Sound.UI_TOAST_CHALLENGE_COMPLETE, 0.8f, 1.2f);
            killer.sendMessage(Component.text("You are now " + an(after) + " ", NamedTextColor.GRAY).append(Component.text(after.label, after.color, TextDecoration.BOLD))
                    .append(Component.text(". " + after.ability + ": " + after.abilityText + " (right-click the item in your last slot)", NamedTextColor.GRAY)));
            announceUpgrade(Component.text(killer.getName(), after.color), before, after);
        } else {
            kits.refill(killer, currentKit(s));
            killer.playSound(killer.getLocation(), Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 1, 1);
        }
        String next = s.limited != null ? "Limited kit: " + s.limited.label : nextLine(s);
        killer.sendActionBar(Component.text("Kill! Streak " + s.streak, NamedTextColor.GREEN)
                .append(Component.text(next == null ? "  •  You're at the top" : "  •  " + next, NamedTextColor.GRAY)));
    }

    /** Hands out any limited kit `st` has just earned. */
    void checkUnlocks(Player p, Stats.Entry st) {
        for (LimitedKit k : LimitedKit.values()) {
            if (st.has(k) || !k.earned(st)) continue;
            st.unlocked.add(k.name());
            stats.dirty();
            p.showTitle(Title.title(Component.text("UNLOCKED: " + k.label.toUpperCase(), k.color, TextDecoration.BOLD),
                    Component.text("A limited kit! Copy it from its barrel in the Kit Room", NamedTextColor.GRAY),
                    Title.Times.times(Duration.ofMillis(150), Duration.ofMillis(2500), Duration.ofMillis(500))));
            p.playSound(p.getLocation(), Sound.UI_TOAST_CHALLENGE_COMPLETE, 1, 1);
            Component msg = Component.text("🎁 ", k.color).append(Component.text(p.getName(), NamedTextColor.WHITE))
                    .append(Component.text(" unlocked the limited ", NamedTextColor.GRAY)).append(Component.text(k.label, k.color, TextDecoration.BOLD))
                    .append(Component.text(" kit!", NamedTextColor.GRAY));
            for (Player o : getServer().getOnlinePlayers()) o.sendMessage(msg);
        }
    }

    /** A player died (or logged out in a fight). */
    private void died(Player p, boolean quit) {
        PState s = state(p);
        if (!s.fighting) return;
        Role was = worth(s);
        String label = label(s);
        net.kyori.adventure.text.format.TextColor col = color(s);
        boolean lost = s.limited != null || was.ordinal() >= Role.SMUGGLER.ordinal();
        Stats.Entry me = stats.get(p.getUniqueId(), p.getName());
        me.deaths++;
        if (s.limited != null) {
            long cd = getConfig().getLong("limited-kits.cooldown-minutes", 120) * 60_000L;
            me.cooldowns.put(s.limited.name(), System.currentTimeMillis() + cd);
            p.sendMessage(Component.text("You died with the ", NamedTextColor.GRAY).append(Component.text(s.limited.label, s.limited.color))
                    .append(Component.text(" kit: you can copy it again in " + time(cd) + ".", NamedTextColor.GRAY)));
        }
        unstable.death(p.getLocation());
        Combat.Hit hit = combat.last(p.getUniqueId());
        Component victim = Component.text(p.getName(), col);
        Player killer = hit != null && hit.player() != null ? getServer().getPlayer(hit.player()) : null;
        s.fighting = false;
        s.role = Role.MAFIA;
        s.limited = null;
        s.streak = 0;
        abilities.dismiss(p.getUniqueId());
        combat.forget(p.getUniqueId());
        if (killer != null && killer != p) creditKill(killer, victim, was, label, col, lost, false);
        else if (hit != null && hit.bot() != null && hit.bot().alive()) {
            killMessage(victim, label, col, lost, Component.text("[BOT] " + hit.bot().name, hit.bot().role.color));
            bots.reward(hit.bot(), was);
        } else killMessage(victim, label, col, lost, null);
        if (quit) getLogger().info(p.getName() + " left during a fight (counted as a death)");
    }

    // ---------------------------------------------------------------- every tick

    private void tick() {
        ticks++;
        bots.tick();
        unstable.tick();
        if (ticks % 5 == 0) heartsUnderNames();
        if (ticks % 10 == 0) abilities.tick();
        if (ticks % 20 == 0) {
            bots.second();
            for (Player p : getServer().getOnlinePlayers()) {
                PState s = state(p);
                if (p.getWorld() != arena.world && !p.isDead()) toLobby(p);
                if (s.fighting && s.limited == null && s.role == Role.GODFATHER && !p.isGlowing()) p.setGlowing(true);
                board(p);
            }
            consoleIn();
        }
        if (ticks % 600 == 0) {
            updateLeaderboard();
            stats.save(false);
        }
        if (ticks % 6000 == 0) arena.world.setTime(getConfig().getLong("time", 12800));
    }

    /** Glitchy hearts under every fighter's name (on every viewer's own scoreboard). */
    private void heartsUnderNames() {
        Map<String, Component> hearts = new HashMap<>();
        List<String> lobby = new ArrayList<>();
        for (Player o : getServer().getOnlinePlayers()) {
            var max = o.getAttribute(org.bukkit.attribute.Attribute.MAX_HEALTH);
            if (fighting(o)) hearts.put(o.getName(), Unstable.hearts(o.getHealth() + o.getAbsorptionAmount(), max == null ? 20 : max.getValue()));
            else lobby.add(o.getName());
        }
        for (Player viewer : getServer().getOnlinePlayers()) {
            PState s = states.get(viewer.getUniqueId());
            if (s == null || s.board == null) continue;
            Objective o = s.board.getObjective("hp");
            if (o == null) {
                o = s.board.registerNewObjective("hp", org.bukkit.scoreboard.Criteria.DUMMY, Component.empty());
                o.setDisplaySlot(org.bukkit.scoreboard.DisplaySlot.BELOW_NAME);
            }
            for (Map.Entry<String, Component> en : hearts.entrySet()) {
                var score = o.getScore(en.getKey());
                if (!score.isScoreSet()) score.setScore(0);
                score.numberFormat(NumberFormat.fixed(en.getValue()));
            }
            for (String name : lobby) if (o.getScore(name).isScoreSet()) o.getScore(name).resetScore();
        }
    }

    private String godfather() {
        for (Player p : getServer().getOnlinePlayers()) if (fighting(p) && state(p).limited == null && state(p).role == Role.GODFATHER) return p.getName();
        for (Bots.Bot b : bots.alive()) if (b.role == Role.GODFATHER) return "[BOT] " + b.name;
        return null;
    }

    private void board(Player p) {
        PState s = state(p);
        if (s.board == null) {
            s.board = getServer().getScoreboardManager().getNewScoreboard();
            p.setScoreboard(s.board);
        }
        Scoreboard sb = s.board;
        Objective o = sb.getObjective("roles");
        if (o == null) {
            o = sb.registerNewObjective("roles", org.bukkit.scoreboard.Criteria.DUMMY,
                    Component.text("R", NamedTextColor.RED, TextDecoration.BOLD).append(Component.text("0", NamedTextColor.GOLD, TextDecoration.BOLD))
                            .append(Component.text("LES", NamedTextColor.RED, TextDecoration.BOLD)));
            o.setDisplaySlot(org.bukkit.scoreboard.DisplaySlot.SIDEBAR);
            o.numberFormat(NumberFormat.blank());
        }
        Stats.Entry st = stats.all.get(p.getUniqueId());
        int kills = st == null ? 0 : st.kills + st.botKills, deaths = st == null ? 0 : st.deaths, best = st == null ? 0 : st.best;
        String next = nextLine(s);
        String gf = godfather();
        List<Component> lines = new ArrayList<>();
        lines.add(Component.empty());
        lines.add(Component.text(s.limited != null ? "Kit: " : "Role: ", NamedTextColor.GRAY).append(Component.text(s.fighting ? label(s) : s.chosen != null ? s.chosen.label + " (ready)" : "-",
                s.fighting ? color(s) : s.chosen != null ? s.chosen.color : NamedTextColor.GRAY, TextDecoration.BOLD)));
        lines.add(Component.text("Streak: ", NamedTextColor.GRAY).append(Component.text(s.streak, NamedTextColor.WHITE)));
        lines.add(Component.text("Next: ", NamedTextColor.GRAY).append(Component.text(s.limited != null ? "limited kit" : next == null ? "top role!" : next, NamedTextColor.YELLOW)));
        lines.add(Component.text(" "));
        lines.add(Component.text("Kills: ", NamedTextColor.GRAY).append(Component.text(kills, NamedTextColor.GREEN)));
        lines.add(Component.text("Deaths: ", NamedTextColor.GRAY).append(Component.text(deaths, NamedTextColor.RED)));
        lines.add(Component.text("Best streak: ", NamedTextColor.GRAY).append(Component.text(best, NamedTextColor.WHITE)));
        lines.add(Component.text("  "));
        lines.add(Component.text("Godfather: ", NamedTextColor.GOLD).append(Component.text(gf == null ? "nobody yet" : gf, NamedTextColor.WHITE)));
        lines.add(Component.text("moddedrealms.net", NamedTextColor.DARK_GRAY));
        for (int i = 0; i < lines.size(); i++) {
            var score = o.getScore("l" + i);
            score.setScore(lines.size() - i);
            score.customName(lines.get(i));
        }
        // name tags: [Role] over everyone's head
        for (Role r : Role.values()) {
            Team t = sb.getTeam("r" + r.ordinal());
            if (t == null) {
                t = sb.registerNewTeam("r" + r.ordinal());
                t.prefix(Component.text("[" + r.label + "] ", r.color));
                t.color(r.color);
            }
        }
        for (LimitedKit k : LimitedKit.values()) {
            Team t = sb.getTeam("k" + k.ordinal());
            if (t == null) {
                t = sb.registerNewTeam("k" + k.ordinal());
                t.prefix(Component.text("[" + k.label + "] ", k.color));
                t.color(k.named());
            }
        }
        Team lobby = sb.getTeam("lobby");
        if (lobby == null) {
            lobby = sb.registerNewTeam("lobby");
            lobby.color(NamedTextColor.WHITE);
        }
        for (Player other : getServer().getOnlinePlayers()) {
            PState os = state(other);
            Team want = !fighting(other) ? lobby : os.limited != null ? sb.getTeam("k" + os.limited.ordinal()) : sb.getTeam("r" + os.role.ordinal());
            if (want != null && !want.hasEntry(other.getName())) want.addEntry(other.getName());
        }
        if (s.fighting || ticks % 100 == 0)
            p.playerListName(perms.prefix(p).append(Component.text(s.fighting ? "[" + label(s) + "] " : "", color(s))).append(Component.text(p.getName(), NamedTextColor.WHITE)));
        if (ticks % 100 == 0)
            p.sendPlayerListHeaderAndFooter(Component.text("R0LES", NamedTextColor.RED, TextDecoration.BOLD).appendNewline().append(Component.text("Kill to climb the roles", NamedTextColor.GRAY)),
                    Component.text("/roles  •  /stats  •  /spawn", NamedTextColor.DARK_GRAY));
    }

    // ---------------------------------------------------------------- displays

    private void spawnDisplays() {
        for (Entity e : arena.world.getEntities())
            if (e instanceof TextDisplay && "display".equals(e.getPersistentDataContainer().get(tagKey, PersistentDataType.STRING))) e.remove();
        displays.clear();
        int y = Arena.LOBBY_Y;
        display(new Location(arena.world, 0.5, y + 4.2, -4.5), Component.text("R", NamedTextColor.RED, TextDecoration.BOLD).append(Component.text("0", NamedTextColor.GOLD, TextDecoration.BOLD))
                .append(Component.text("LES", NamedTextColor.RED, TextDecoration.BOLD)).appendNewline()
                .append(Component.text("Start as Mafia. Every kill moves you up.", NamedTextColor.GRAY)).appendNewline()
                .append(Component.text("Die and you're back to Mafia.", NamedTextColor.GRAY)).appendNewline()
                .append(Component.text("Kill a higher role to take it!", NamedTextColor.YELLOW)), 2.2f);
        Component ladder = Component.text("THE ROLES", NamedTextColor.GOLD, TextDecoration.BOLD);
        for (int i = Role.values().length - 1; i >= 0; i--) {
            Role r = Role.values()[i];
            int need = r == Role.MAFIA ? 0 : getConfig().getInt("streak." + r.name().toLowerCase(), 99);
            ladder = ladder.appendNewline().append(Component.text(r.label, r.color, TextDecoration.BOLD))
                    .append(Component.text(r == Role.MAFIA ? "  start" : "  " + need + (need == 1 ? " kill" : " kills"), NamedTextColor.GRAY));
        }
        display(new Location(arena.world, -5.5, y + 2.6, 0.5), ladder, 1.2f);
        leaderboard = display(new Location(arena.world, 6.5, y + 2.6, 0.5), Component.text("TOP KILLERS", NamedTextColor.RED, TextDecoration.BOLD), 1.2f);
        Component jump = Component.text("⬇ JUMP TO FIGHT ⬇", NamedTextColor.RED, TextDecoration.BOLD);
        display(new Location(arena.world, 0.5, y + 4.6, Arena.ROOM_Z0 - 0.2), Component.text("KIT ROOM", NamedTextColor.GOLD, TextDecoration.BOLD).appendNewline()
                .append(Component.text("Open a barrel to see a kit, copy the limited ones", NamedTextColor.GRAY)), 1f);
        for (Arena.Barrel b : Arena.BARRELS) {
            Component label;
            if (b.kit().startsWith("limited:")) {
                LimitedKit k = LimitedKit.valueOf(b.kit().substring(8));
                label = Component.text("★ " + k.label + " ★", k.color, TextDecoration.BOLD).appendNewline().append(Component.text("Limited kit", NamedTextColor.YELLOW))
                        .appendNewline().append(Component.text(k.unlockText, NamedTextColor.GRAY));
            } else {
                Role r = Role.valueOf(b.kit().substring(5));
                label = Component.text(r.label, r.color, TextDecoration.BOLD).appendNewline().append(Component.text(r == Role.MAFIA ? "Everyone starts here"
                        : "Kill streak " + getConfig().getInt("streak." + r.name().toLowerCase(), 99), NamedTextColor.GRAY));
            }
            display(new Location(arena.world, b.x() + 0.5 + b.facing().getModX() * 0.2, y + 2.35, b.z() + 0.5 + b.facing().getModZ() * 0.2), label, 0.6f);
        }
        display(new Location(arena.world, 0.5, y + 2.2, -Arena.LOBBY_R + 0.5), jump, 1f);
        display(new Location(arena.world, Arena.LOBBY_R + 0.5, y + 2.2, 0.5), jump, 1f);
        display(new Location(arena.world, -Arena.LOBBY_R + 0.5, y + 2.2, 0.5), jump, 1f);
        updateLeaderboard();
    }

    private TextDisplay display(Location at, Component text, float scale) {
        TextDisplay d = arena.world.spawn(at, TextDisplay.class, t -> {
            t.setPersistent(false);
            t.getPersistentDataContainer().set(tagKey, PersistentDataType.STRING, "display");
            t.text(text);
            t.setBillboard(Display.Billboard.CENTER);
            t.setAlignment(TextDisplay.TextAlignment.CENTER);
            t.setBackgroundColor(org.bukkit.Color.fromARGB(110, 0, 0, 0));
            t.setTransformation(new org.bukkit.util.Transformation(new org.joml.Vector3f(), new org.joml.AxisAngle4f(),
                    new org.joml.Vector3f(scale, scale, scale), new org.joml.AxisAngle4f()));
        });
        displays.add(d);
        return d;
    }

    private void updateLeaderboard() {
        if (leaderboard == null || !leaderboard.isValid()) return;
        Component c = Component.text("TOP KILLERS", NamedTextColor.RED, TextDecoration.BOLD);
        List<Stats.Entry> all = new ArrayList<>(stats.all.values());
        all.removeIf(e -> e.kills + e.botKills <= 0);
        all.sort((a, b) -> Integer.compare(b.kills + b.botKills, a.kills + a.botKills));
        if (all.isEmpty()) c = c.appendNewline().append(Component.text("Nobody yet: be the first!", NamedTextColor.GRAY));
        for (int i = 0; i < Math.min(10, all.size()); i++) {
            Stats.Entry e = all.get(i);
            c = c.appendNewline().append(Component.text((i + 1) + ". ", NamedTextColor.GOLD)).append(Component.text(e.name, NamedTextColor.WHITE))
                    .append(Component.text("  " + (e.kills + e.botKills) + " kills", NamedTextColor.GRAY));
        }
        leaderboard.text(c);
    }

    // ---------------------------------------------------------------- menu

    static final class Menu implements InventoryHolder {
        Inventory inv;

        @Override
        public @NotNull Inventory getInventory() {
            return inv;
        }
    }

    static final class KitMenu implements InventoryHolder {
        Inventory inv;
        String kit;

        @Override
        public @NotNull Inventory getInventory() {
            return inv;
        }
    }

    static final int COPY_SLOT = 49;

    /** A barrel in the Kit Room: shows the kit; limited kits can be copied into your inventory. */
    void openBarrel(Player p, String kit) {
        KitMenu m = new KitMenu();
        m.kit = kit;
        boolean limited = kit.startsWith("limited:");
        LimitedKit lk = limited ? LimitedKit.valueOf(kit.substring(8)) : null;
        Role r = limited ? null : Role.valueOf(kit.substring(5));
        Kits.Kit k = limited ? kits.build(lk) : kits.build(r);
        String title = limited ? lk.label + " (limited kit)" : r.label + " kit";
        m.inv = Bukkit.createInventory(m, 54, Component.text(title, NamedTextColor.DARK_GRAY));
        for (int i = 0; i < 4; i++) if (k.armour[i] != null) m.inv.setItem(i, k.armour[i].clone());
        if (k.offhand != null) m.inv.setItem(5, k.offhand.clone());
        for (Map.Entry<Integer, ItemStack> en : k.slots.entrySet()) {
            int slot = en.getKey();
            m.inv.setItem(slot < 9 ? 36 + slot : slot, en.getValue().clone()); // hotbar on the bottom row of the kit, like your inventory
        }
        Stats.Entry st = stats.all.get(p.getUniqueId());
        List<Component> info = new ArrayList<>();
        if (limited) {
            for (String line : Kits.describe(lk)) info.add(Kits.plain("• " + line, NamedTextColor.GRAY));
            info.add(Component.empty());
            info.add(Kits.plain("Ability: " + lk.ability, lk.color));
            info.add(Kits.plain(lk.abilityText, NamedTextColor.GRAY));
            info.add(Component.empty());
            info.add(Kits.plain("Unlock: " + lk.unlockText, NamedTextColor.YELLOW));
            if (st != null && !st.has(lk)) info.add(Kits.plain("You: " + lk.progress(st), NamedTextColor.GRAY));
            info.add(Kits.plain("Die with it and it rests for " + time(getConfig().getLong("limited-kits.cooldown-minutes", 120) * 60_000L), NamedTextColor.DARK_GRAY));
        } else {
            for (String line : Kits.describe(r)) info.add(Kits.plain("• " + line, NamedTextColor.GRAY));
            info.add(Component.empty());
            info.add(Kits.plain("Ability: " + r.ability, r.color));
            info.add(Kits.plain(r.abilityText, NamedTextColor.GRAY));
        }
        ItemStack book = new ItemStack(Material.BOOK);
        book.editMeta(meta -> {
            meta.displayName(Kits.plain(title, limited ? lk.color : r.color).decoration(TextDecoration.BOLD, true));
            meta.lore(info);
        });
        m.inv.setItem(45, book);
        ItemStack button;
        if (limited) {
            String why = cantUse(p, lk);
            if (why == null) {
                button = new ItemStack(Material.LIME_CONCRETE);
                button.editMeta(meta -> {
                    meta.displayName(Kits.plain("COPY TO MY INVENTORY", NamedTextColor.GREEN).decoration(TextDecoration.BOLD, true));
                    meta.lore(List.of(Kits.plain("Then jump off the platform to fight as " + lk.label, NamedTextColor.GRAY)));
                });
            } else {
                button = new ItemStack(why.startsWith("Locked") ? Material.BARRIER : Material.CLOCK);
                button.editMeta(meta -> {
                    meta.displayName(Kits.plain(why.startsWith("Locked") ? "LOCKED" : "RESTING", NamedTextColor.RED).decoration(TextDecoration.BOLD, true));
                    meta.lore(List.of(Kits.plain(why, NamedTextColor.GRAY)));
                });
            }
        } else {
            button = new ItemStack(Material.IRON_BARS);
            int need = r == Role.MAFIA ? 0 : getConfig().getInt("streak." + r.name().toLowerCase(), 99);
            button.editMeta(meta -> {
                meta.displayName(Kits.plain(r == Role.MAFIA ? "Everyone starts with this" : "Earn it in the arena", NamedTextColor.YELLOW).decoration(TextDecoration.BOLD, true));
                meta.lore(List.of(Kits.plain(r == Role.MAFIA ? "Just jump off the platform" : "Kill streak " + need + ", or take out " + an(r) + " " + r.label, NamedTextColor.GRAY)));
            });
        }
        m.inv.setItem(COPY_SLOT, button);
        p.openInventory(m.inv);
        p.playSound(p.getLocation(), Sound.BLOCK_BARREL_OPEN, 0.7f, 1);
    }

    /** Copies a limited kit into the player's inventory in the lobby; the next drop uses it. */
    private void copyKit(Player p, LimitedKit k) {
        String why = cantUse(p, k);
        if (why != null) {
            p.sendMessage(Component.text(why, NamedTextColor.RED));
            return;
        }
        PState s = state(p);
        if (s.fighting) return;
        s.chosen = k;
        kits.apply(p, kits.build(k));
        p.getInventory().setItem(6, kits.item(Material.IRON_SWORD, 1, Kits.plain("⚔ Fight as " + k.label + " (right-click)", NamedTextColor.RED).decoration(TextDecoration.BOLD, true),
                List.of(Kits.plain("Or jump off the platform", NamedTextColor.GRAY)), "lobby:fight"));
        p.getInventory().setItem(7, kits.item(Material.BARRIER, 1, Kits.plain("Put the kit back (right-click)", NamedTextColor.GRAY), List.of(), "lobby:putback"));
        p.closeInventory();
        p.sendMessage(Component.text("Copied the ", NamedTextColor.GRAY).append(Component.text(k.label, k.color, TextDecoration.BOLD))
                .append(Component.text(" kit. Jump off the platform to fight with it!", NamedTextColor.GRAY)));
        p.playSound(p.getLocation(), Sound.ITEM_ARMOR_EQUIP_GENERIC, 1, 1);
    }

    private void openMenu(Player p) {
        Menu m = new Menu();
        m.inv = Bukkit.createInventory(m, 36, Component.text("The Roles: kill to climb", NamedTextColor.DARK_RED));
        int slot = 10;
        for (Role r : Role.values()) {
            int need = r == Role.MAFIA ? 0 : getConfig().getInt("streak." + r.name().toLowerCase(), 99);
            List<Component> lore = new ArrayList<>();
            lore.add(Kits.plain(r == Role.MAFIA ? "Everyone starts here" : "Kill streak " + need + " (or kill " + an(r) + " " + r.label + ")", NamedTextColor.YELLOW));
            lore.add(Component.empty());
            for (String k : Kits.describe(r)) lore.add(Kits.plain("• " + k, NamedTextColor.GRAY));
            lore.add(Component.empty());
            lore.add(Kits.plain("Ability: " + r.ability, r.color));
            lore.add(Kits.plain(r.abilityText, NamedTextColor.GRAY));
            lore.add(Kits.plain("Cooldown " + r.cooldown + " s", NamedTextColor.DARK_GRAY));
            ItemStack it = new ItemStack(r.weapon);
            it.editMeta(meta -> {
                meta.displayName(Kits.plain(r.label, r.color).decoration(TextDecoration.BOLD, true));
                meta.lore(lore);
                meta.addItemFlags(org.bukkit.inventory.ItemFlag.HIDE_ATTRIBUTES);
            });
            m.inv.setItem(slot++, it);
        }
        Stats.Entry st = stats.all.get(p.getUniqueId());
        int[] lslots = {20, 21, 23, 24};
        for (LimitedKit k : LimitedKit.values()) {
            String why = cantUse(p, k);
            List<Component> lore = new ArrayList<>();
            lore.add(Kits.plain("Limited kit (Kit Room, behind spawn)", NamedTextColor.YELLOW));
            lore.add(Component.empty());
            for (String line : Kits.describe(k)) lore.add(Kits.plain("• " + line, NamedTextColor.GRAY));
            lore.add(Kits.plain("Ability: " + k.ability, k.color));
            lore.add(Component.empty());
            lore.add(Kits.plain(why == null ? "Ready: copy it in the Kit Room" : why, why == null ? NamedTextColor.GREEN : NamedTextColor.RED));
            if (st != null && !st.has(k)) lore.add(Kits.plain("You: " + k.progress(st), NamedTextColor.GRAY));
            ItemStack it = new ItemStack(k.abilityItem);
            it.editMeta(meta -> {
                meta.displayName(Kits.plain("★ " + k.label, k.color).decoration(TextDecoration.BOLD, true));
                meta.lore(lore);
            });
            m.inv.setItem(lslots[k.ordinal()], it);
        }
        p.openInventory(m.inv);
    }

    // ---------------------------------------------------------------- events

    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        e.joinMessage(Component.text("+ ", NamedTextColor.GREEN).append(Component.text(e.getPlayer().getName(), NamedTextColor.GRAY)));
        states.remove(e.getPlayer().getUniqueId());
        join(e.getPlayer());
        e.getPlayer().sendMessage(Component.text("Welcome to ", NamedTextColor.GRAY).append(Component.text("R0LES", NamedTextColor.RED, TextDecoration.BOLD))
                .append(Component.text("! Jump off the platform to fight. You start as Mafia; every kill moves you up a role. /roles for the list.", NamedTextColor.GRAY)));
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        Player p = e.getPlayer();
        e.quitMessage(Component.text("- ", NamedTextColor.RED).append(Component.text(p.getName(), NamedTextColor.GRAY)));
        if (fighting(p) && combat.inCombat(p.getUniqueId())) died(p, true);
        abilities.dismiss(p.getUniqueId());
        perms.forget(p);
        states.remove(p.getUniqueId());
        combat.forget(p.getUniqueId());
    }

    @EventHandler(ignoreCancelled = true)
    public void onMove(PlayerMoveEvent e) {
        if (!e.hasChangedBlock()) return;
        Player p = e.getPlayer();
        if (p.getWorld() != arena.world) return;
        PState s = state(p);
        Location to = e.getTo();
        if (!s.fighting && Arena.inArena(to) && !p.isDead()) startFight(p, false);
        else if (to.getY() < Arena.FLOOR - 12 && !p.isDead()) {
            if (s.fighting) p.setHealth(0);
            else toLobby(p);
        }
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onDamage(EntityDamageEvent e) {
        if (!(e.getEntity() instanceof Player p) || p.getWorld() != arena.world) return;
        if (!fighting(p) || isProtected(p)) {
            e.setCancelled(true);
            if (e.getCause() == EntityDamageEvent.DamageCause.VOID) toLobby(p);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onHurt(EntityDamageEvent e) {
        if (e.getEntity() instanceof Player p && fighting(p) && e.getFinalDamage() > 0) unstable.hurt(p);
    }

    private Player attacker(Entity damager) {
        if (damager instanceof Player p) return p;
        if (damager instanceof Projectile pr && pr.getShooter() instanceof Player p) return p;
        return null;
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onHit(EntityDamageByEntityEvent e) {
        Entity v = e.getEntity(), d = e.getDamager();
        if (v.getWorld() != arena.world) return;
        Player by = attacker(d);
        if (d instanceof org.bukkit.entity.Snowball && by != null && fighting(by)) {
            e.setDamage(2);
            if (v instanceof Player vp && fighting(vp) && !isProtected(vp))
                vp.addPotionEffect(new PotionEffect(org.bukkit.potion.PotionEffectType.SLOWNESS, 20, 0, false, true, true));
        }
        UUID goonOwner = abilities.goonOwner(d);
        Player goonBoss = goonOwner == null ? null : getServer().getPlayer(goonOwner);
        Bots.Bot victimBot = bots.of(v);
        if (victimBot != null) {
            e.setCancelled(true);
            if (by != null) {
                if (!fighting(by)) return;
                unprotect(by);
                boolean melee = d == by;
                double bonus = melee ? abilities.knuckleBonus(by) : 0;
                double dmg = e.getDamage() * abilities.markBonus(by, v) + bonus;
                double knock = melee ? (bonus > 0 ? 2.6 : by.isSprinting() ? 1.5 : 1) : 0.5;
                bots.hurt(victimBot, dmg, by, null, by.getLocation(), knock);
                if (d instanceof AbstractArrow a) a.remove();
            } else if (goonBoss != null) bots.hurt(victimBot, e.getDamage(), goonBoss, null, d.getLocation(), 0.6);
            return;
        }
        if (v instanceof Player victim) {
            if (by != null) {
                if (!fighting(by) || !fighting(victim) || isProtected(victim) || by == victim) {
                    e.setCancelled(true);
                    return;
                }
                unprotect(by);
                double mult = abilities.markBonus(by, victim);
                double bonus = d == by ? abilities.knuckleBonus(by) : 0;
                if (mult != 1 || bonus > 0) e.setDamage(e.getDamage() * mult + bonus);
                if (bonus > 0) {
                    org.bukkit.util.Vector kb = victim.getLocation().toVector().subtract(by.getLocation().toVector()).setY(0);
                    if (kb.lengthSquared() > 0.01) {
                        org.bukkit.util.Vector push = kb.normalize().multiply(1.6).setY(0.55);
                        getServer().getScheduler().runTask(this, () -> victim.setVelocity(push));
                    }
                    victim.getWorld().playSound(victim.getLocation(), Sound.ENTITY_PLAYER_ATTACK_KNOCKBACK, 1, 0.7f);
                }
                combat.tag(victim.getUniqueId(), by.getUniqueId(), null);
            } else if (goonBoss != null) {
                if (goonBoss == victim || !fighting(victim) || isProtected(victim)) {
                    e.setCancelled(true);
                    return;
                }
                combat.tag(victim.getUniqueId(), goonBoss.getUniqueId(), null);
            } else if (d instanceof Wolf) e.setCancelled(true); // leftover wolves
            return;
        }
        if (goonOwner != null || abilities.goonOwner(v) != null) {
            UUID owner = abilities.goonOwner(v);
            if (by != null && (owner != null && owner.equals(by.getUniqueId()) || !fighting(by))) e.setCancelled(true);
        }
    }

    @EventHandler
    public void onDeath(PlayerDeathEvent e) {
        Player p = e.getPlayer();
        if (p.getWorld() != arena.world) return;
        e.getDrops().clear();
        e.setDroppedExp(0);
        e.setKeepInventory(true);
        e.setKeepLevel(true);
        e.deathMessage(null);
        died(p, false);
        p.getInventory().clear();
    }

    @EventHandler
    public void onRespawn(PlayerRespawnEvent e) {
        e.setRespawnLocation(arena.lobby());
        Player p = e.getPlayer();
        getServer().getScheduler().runTask(this, () -> {
            if (p.isOnline()) toLobby(p);
        });
    }

    @EventHandler
    public void onEntityDeath(EntityDeathEvent e) {
        if (e.getEntity().getWorld() == arena.world && !(e.getEntity() instanceof Player)) {
            e.getDrops().clear();
            e.setDroppedExp(0);
        }
    }

    @EventHandler
    public void onFood(FoodLevelChangeEvent e) {
        if (e.getEntity().getWorld() == arena.world && e.getFoodLevel() < e.getEntity().getFoodLevel()) e.setCancelled(true);
    }

    @EventHandler
    public void onDrop(PlayerDropItemEvent e) {
        if (e.getPlayer().getWorld() == arena.world && !(e.getPlayer().getGameMode() == GameMode.CREATIVE)) e.setCancelled(true);
    }

    @EventHandler
    public void onSwap(PlayerSwapHandItemsEvent e) {
        if (!fighting(e.getPlayer()) && e.getPlayer().getGameMode() != GameMode.CREATIVE) e.setCancelled(true);
    }

    @EventHandler
    public void onBreak(BlockBreakEvent e) {
        if (e.getBlock().getWorld() == arena.world && !(e.getPlayer().getGameMode() == GameMode.CREATIVE && e.getPlayer().hasPermission("roles.admin"))) e.setCancelled(true);
    }

    @EventHandler
    public void onPlace(BlockPlaceEvent e) {
        if (e.getBlock().getWorld() == arena.world && !(e.getPlayer().getGameMode() == GameMode.CREATIVE && e.getPlayer().hasPermission("roles.admin"))) e.setCancelled(true);
    }

    @EventHandler
    public void onSpawn(CreatureSpawnEvent e) {
        if (e.getLocation().getWorld() == arena.world && e.getSpawnReason() == CreatureSpawnEvent.SpawnReason.NATURAL) e.setCancelled(true);
    }

    @EventHandler
    public void onTarget(EntityTargetEvent e) {
        if (e.getTarget() instanceof Player p && e.getEntity().getWorld() == arena.world && (!fighting(p) || isProtected(p))) e.setCancelled(true);
    }

    @EventHandler
    public void onLaunch(ProjectileLaunchEvent e) {
        if (!(e.getEntity().getShooter() instanceof Player p) || p.getWorld() != arena.world) return;
        if (!fighting(p)) {
            e.setCancelled(true);
            return;
        }
        unprotect(p);
        if (e.getEntity() instanceof AbstractArrow a) a.setPickupStatus(AbstractArrow.PickupStatus.DISALLOWED);
    }

    private String tagOf(ItemStack it) {
        if (it == null || !it.hasItemMeta()) return null;
        return it.getItemMeta().getPersistentDataContainer().get(tagKey, PersistentDataType.STRING);
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onInteract(PlayerInteractEvent e) {
        if (e.getAction() == Action.RIGHT_CLICK_BLOCK && e.getClickedBlock() != null && e.getClickedBlock().getWorld() == arena.world) {
            Arena.Barrel b = Arena.barrelAt(e.getClickedBlock());
            if (b != null) {
                e.setCancelled(true);
                if (e.getHand() == EquipmentSlot.HAND) openBarrel(e.getPlayer(), b.kit());
                return;
            }
            // no opening crates, doors or anything else in the map (admins in creative may)
            if (e.getClickedBlock().getState() instanceof InventoryHolder || e.getClickedBlock().getType().isInteractable())
                if (!(e.getPlayer().getGameMode() == GameMode.CREATIVE && e.getPlayer().hasPermission("roles.admin"))) e.setUseInteractedBlock(org.bukkit.event.Event.Result.DENY);
        }
        if (e.getHand() != EquipmentSlot.HAND) return;
        if (e.getAction() != Action.RIGHT_CLICK_AIR && e.getAction() != Action.RIGHT_CLICK_BLOCK) return;
        Player p = e.getPlayer();
        String tag = tagOf(e.getItem());
        if (tag == null) return;
        switch (tag) {
            case "ability" -> {
                e.setCancelled(true);
                abilities.use(p);
            }
            case "lobby:fight" -> {
                e.setCancelled(true);
                if (!fighting(p)) startFight(p, true);
            }
            case "lobby:menu" -> {
                e.setCancelled(true);
                openMenu(p);
            }
            case "lobby:putback" -> {
                e.setCancelled(true);
                if (!fighting(p)) {
                    toLobby(p);
                    p.sendMessage(Component.text("Kit put back: you'll drop in as Mafia.", NamedTextColor.GRAY));
                }
            }
            case "lobby:hub" -> {
                e.setCancelled(true);
                sendHub(p);
            }
            default -> {
            }
        }
    }

    @EventHandler
    public void onInteractEntity(PlayerInteractEntityEvent e) {
        String tag = tagOf(e.getPlayer().getInventory().getItemInMainHand());
        if ("ability".equals(tag) && e.getHand() == EquipmentSlot.HAND) {
            e.setCancelled(true);
            abilities.use(e.getPlayer());
        }
    }

    @EventHandler
    public void onClick(InventoryClickEvent e) {
        if (e.getView().getTopInventory().getHolder() instanceof Menu) {
            e.setCancelled(true);
            return;
        }
        if (e.getView().getTopInventory().getHolder() instanceof KitMenu km) {
            e.setCancelled(true);
            if (e.getClickedInventory() == e.getView().getTopInventory() && e.getSlot() == COPY_SLOT && km.kit.startsWith("limited:")
                    && e.getWhoClicked() instanceof Player p) {
                LimitedKit k = LimitedKit.valueOf(km.kit.substring(8));
                getServer().getScheduler().runTask(this, () -> copyKit(p, k));
            }
            return;
        }
        if (e.getWhoClicked() instanceof Player p && p.getWorld() == arena.world && !fighting(p) && p.getGameMode() != GameMode.CREATIVE) e.setCancelled(true);
    }

    @EventHandler
    public void onDrag(InventoryDragEvent e) {
        if (e.getView().getTopInventory().getHolder() instanceof Menu || e.getView().getTopInventory().getHolder() instanceof KitMenu) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onChat(AsyncChatEvent e) {
        Player p = e.getPlayer();
        PState s = states.get(p.getUniqueId());
        Component tag = s != null && s.fighting ? Component.text("[" + label(s) + "] ", color(s)) : Component.empty();
        Component prefix = perms.prefix(p);
        e.renderer((source, displayName, message, viewer) -> prefix
                .append(tag)
                .append(Component.text(source.getName(), NamedTextColor.WHITE))
                .append(Component.text(": ", NamedTextColor.DARK_GRAY))
                .append(message.colorIfAbsent(NamedTextColor.GRAY)));
    }

    // ---------------------------------------------------------------- commands

    /** The proxy's hub server, or null while R0les runs on its own (not behind the proxy). */
    String hubServer() {
        String s = getConfig().getString("network.hub-server", "");
        return s == null || s.isBlank() ? null : s;
    }

    private void sendHub(Player p) {
        if (hubServer() == null) {
            p.sendMessage(Component.text("R0les is its own server for now: there's no hub to go back to.", NamedTextColor.GRAY));
            return;
        }
        ByteArrayDataOutput out = ByteStreams.newDataOutput();
        out.writeUTF("Connect");
        out.writeUTF(hubServer());
        p.sendPluginMessage(this, "BungeeCord", out.toByteArray());
        p.sendActionBar(Component.text("Sending you to the hub...", NamedTextColor.AQUA));
    }

    @Override
    public boolean onCommand(@NotNull CommandSender sender, @NotNull Command cmd, @NotNull String label, @NotNull String[] args) {
        String name = cmd.getName().toLowerCase();
        if (name.equals("rolesadmin")) return admin(sender, args);
        if (name.equals("stats")) {
            Stats.Entry st;
            String who;
            if (args.length > 0) {
                Player t = getServer().getPlayerExact(args[0]);
                st = t != null ? stats.all.get(t.getUniqueId()) : stats.find(args[0]);
                who = t != null ? t.getName() : args[0];
            } else if (sender instanceof Player p) {
                st = stats.all.get(p.getUniqueId());
                who = p.getName();
            } else {
                sender.sendMessage("/stats <player>");
                return true;
            }
            if (st == null) {
                sender.sendMessage(Component.text("No R0les stats for " + who + " yet.", NamedTextColor.GRAY));
                return true;
            }
            double kd = st.deaths == 0 ? st.kills + st.botKills : (double) (st.kills + st.botKills) / st.deaths;
            sender.sendMessage(Component.text(who + "'s R0les stats", NamedTextColor.GOLD, TextDecoration.BOLD).appendNewline()
                    .append(Component.text("Kills: " + st.kills + " players, " + st.botKills + " bots  •  Deaths: " + st.deaths + "  •  K/D " + String.format("%.2f", kd), NamedTextColor.GRAY)).appendNewline()
                    .append(Component.text("Best streak: " + st.best + "  •  Times Godfather: " + st.godfathers, NamedTextColor.GRAY)));
            return true;
        }
        if (!(sender instanceof Player p)) {
            sender.sendMessage("Players only.");
            return true;
        }
        switch (name) {
            case "roles" -> openMenu(p);
            case "hub" -> sendHub(p);
            case "spawn" -> {
                PState s = state(p);
                if (!s.fighting) {
                    toLobby(p);
                    return true;
                }
                if (combat.inCombat(p.getUniqueId())) {
                    p.sendMessage(Component.text("You're in a fight! Wait a few seconds.", NamedTextColor.RED));
                    return true;
                }
                if (s.role != Role.MAFIA && System.currentTimeMillis() > s.spawnConfirmUntil) {
                    s.spawnConfirmUntil = System.currentTimeMillis() + 6000;
                    p.sendMessage(Component.text("Going to spawn gives up your role (" + s.role.label + "). Type /spawn again to confirm.", NamedTextColor.YELLOW));
                    return true;
                }
                toLobby(p);
            }
            default -> {
                return false;
            }
        }
        return true;
    }

    private boolean admin(CommandSender sender, String[] args) {
        if (args.length == 0) {
            sender.sendMessage(Component.text("/rolesadmin setrole <player> <role> | kit <player> <kit> | unlock|lock <player> <kit|all> | cooldown <player> clear"
                    + " | bots on|off|fill <n>|list | rebuild confirm | reload | fight <player>", NamedTextColor.GRAY));
            return true;
        }
        switch (args[0].toLowerCase()) {
            case "setrole" -> {
                if (args.length < 3) return msg(sender, "/rolesadmin setrole <player> <role>");
                Player t = getServer().getPlayerExact(args[1]);
                Role r = Role.byName(args[2]);
                if (t == null || r == null) return msg(sender, "Unknown player or role");
                if (!fighting(t)) startFight(t, true);
                PState s = state(t);
                s.role = r;
                s.limited = null;
                kits.give(t, r);
                msg(sender, t.getName() + " is now " + r.label);
            }
            case "unlock", "lock" -> {
                if (args.length < 3) return msg(sender, "/rolesadmin " + args[0] + " <player> <kit|all>");
                Player t = getServer().getPlayerExact(args[1]);
                if (t == null) return msg(sender, "That player isn't online");
                Stats.Entry st = stats.get(t.getUniqueId(), t.getName());
                List<LimitedKit> which = args[2].equalsIgnoreCase("all") ? List.of(LimitedKit.values()) : LimitedKit.byName(args[2]) == null ? List.of() : List.of(LimitedKit.byName(args[2]));
                if (which.isEmpty()) return msg(sender, "Kits: santa, bootlegger, phantom, kingpin, all");
                for (LimitedKit k : which) if (args[0].equalsIgnoreCase("unlock")) st.unlocked.add(k.name()); else st.unlocked.remove(k.name());
                stats.dirty();
                msg(sender, (args[0].equalsIgnoreCase("unlock") ? "Unlocked " : "Locked ") + which.size() + " kit(s) for " + t.getName());
            }
            case "cooldown" -> {
                if (args.length < 2) return msg(sender, "/rolesadmin cooldown <player> clear");
                Player t = getServer().getPlayerExact(args[1]);
                if (t == null) return msg(sender, "That player isn't online");
                Stats.Entry st = stats.get(t.getUniqueId(), t.getName());
                if (args.length > 2 && args[2].equalsIgnoreCase("clear")) {
                    st.cooldowns.clear();
                    return msg(sender, "Cleared " + t.getName() + "'s kit cooldowns");
                }
                for (LimitedKit k : LimitedKit.values()) msg(sender, k.label + ": " + (st.has(k) ? "unlocked" : "locked") + (st.cooldownLeft(k) > 0 ? ", resting " + time(st.cooldownLeft(k)) : ""));
            }
            case "kit" -> {
                if (args.length < 3) return msg(sender, "/rolesadmin kit <player> <kit>");
                Player t = getServer().getPlayerExact(args[1]);
                LimitedKit k = LimitedKit.byName(args[2]);
                if (t == null || k == null) return msg(sender, "Unknown player or kit");
                if (!fighting(t)) startFight(t, true);
                PState s = state(t);
                s.limited = k;
                kits.apply(t, kits.build(k));
                msg(sender, t.getName() + " has the " + k.label + " kit");
            }
            case "fight" -> {
                Player t = args.length > 1 ? getServer().getPlayerExact(args[1]) : sender instanceof Player p ? p : null;
                if (t == null) return msg(sender, "Unknown player");
                if (!fighting(t)) startFight(t, true);
                msg(sender, t.getName() + " is in the arena");
            }
            case "bots" -> {
                String sub = args.length > 1 ? args[1].toLowerCase() : "list";
                switch (sub) {
                    case "on", "off" -> {
                        getConfig().set("bots.enabled", sub.equals("on"));
                        saveConfig();
                        if (sub.equals("off")) bots.clear();
                        msg(sender, "Bots " + sub);
                    }
                    case "fill" -> {
                        if (args.length < 3) return msg(sender, "/rolesadmin bots fill <n>");
                        try {
                            getConfig().set("bots.fill-to", Math.max(0, Math.min(16, Integer.parseInt(args[2]))));
                            saveConfig();
                            msg(sender, "Bots fill the arena to " + getConfig().getInt("bots.fill-to"));
                        } catch (NumberFormatException ex) {
                            msg(sender, "Not a number");
                        }
                    }
                    default -> {
                        msg(sender, "Bots " + (bots.enabled() ? "on" : "off") + ", fill to " + getConfig().getInt("bots.fill-to") + ", " + bots.alive().size() + " up:");
                        for (Bots.Bot b : bots.bots)
                            msg(sender, " " + b.name + " " + b.role.label + " streak " + b.streak + (b.alive() ? " " + (int) b.hp + "hp at " + b.body.getLocation().getBlockX() + " "
                                    + b.body.getLocation().getBlockY() + " " + b.body.getLocation().getBlockZ() + (b.target != null ? " -> " + nameOf(b.target) : "") : " (respawning)"));
                    }
                }
            }
            case "rebuild" -> {
                if (args.length < 2 || !args[1].equalsIgnoreCase("confirm")) return msg(sender, "This rebuilds the whole arena. /rolesadmin rebuild confirm");
                bots.clear();
                for (Player p : getServer().getOnlinePlayers()) toLobby(p);
                arena.build();
                spawnDisplays();
                for (Player p : getServer().getOnlinePlayers()) toLobby(p);
                msg(sender, "Arena rebuilt");
            }
            case "reload" -> {
                reloadConfig();
                spawnDisplays();
                msg(sender, "Config reloaded");
            }
            default -> msg(sender, "Unknown subcommand");
        }
        return true;
    }

    private static boolean msg(CommandSender s, String text) {
        s.sendMessage(Component.text(text, NamedTextColor.GRAY));
        return true;
    }

    /** Console commands from plugins/ModdedrealmsRoles/console.in (for staff tools on the VPS). */
    private void consoleIn() {
        File f = new File(getDataFolder(), "console.in");
        if (!f.exists() || f.length() == 0) return;
        try {
            List<String> lines = java.nio.file.Files.readAllLines(f.toPath());
            java.nio.file.Files.writeString(f.toPath(), "");
            for (String line : lines) if (!line.isBlank()) Bukkit.dispatchCommand(Bukkit.getConsoleSender(), line.trim());
        } catch (IOException e) {
            getLogger().warning("console.in: " + e.getMessage());
        }
    }
}
