package net.moddedrealms.box;

import io.papermc.paper.scoreboard.numbers.NumberFormat;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.UUID;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.title.Title;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.GameRule;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.WorldCreator;
import org.bukkit.block.Biome;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.Player;
import org.bukkit.generator.BiomeProvider;
import org.bukkit.generator.ChunkGenerator;
import org.bukkit.generator.WorldInfo;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scoreboard.DisplaySlot;
import org.bukkit.scoreboard.Objective;
import org.bukkit.scoreboard.Scoreboard;

/**
 * Box: a compact shared spawn with numbered ore-cube mines and King of the Hill, plus a plot per player with gens
 * and workers that mine and collect for them. Money goes straight into your balance as you mine, so there's
 * nothing to sell and nothing to read before the fun starts.
 */
public final class BoxPlugin extends JavaPlugin {

    static final int GROUND = 64;
    static final String CHANNEL = "moddedrealms:hub";

    final Econ econ = new Econ();
    Profiles profiles;
    Mines mines;
    Spawn spawn;
    Plots plots;
    Menus menus;
    NamespacedKey tag, genKey, pickKey;
    World world;

    // King of the Hill
    UUID kothHolder;
    UUID kothCapturer;
    int kothCapture;
    int kothAway;
    int kothPayTimer;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        econ.load(getConfig());
        tag = new NamespacedKey(this, "box");
        genKey = new NamespacedKey(this, "gen");
        pickKey = new NamespacedKey(this, "item");
        profiles = new Profiles(this);
        profiles.load();
        mines = new Mines(this);
        spawn = new Spawn(this);
        plots = new Plots(this);
        menus = new Menus(this);
        world = Bukkit.getWorld("box");
        if (world == null) world = new WorldCreator("box").generator(new Flat()).createWorld();
        world.setGameRule(GameRule.DO_DAYLIGHT_CYCLE, false);
        world.setGameRule(GameRule.DO_WEATHER_CYCLE, false);
        world.setGameRule(GameRule.DO_MOB_SPAWNING, false);
        world.setGameRule(GameRule.KEEP_INVENTORY, true);
        world.setGameRule(GameRule.FALL_DAMAGE, false);
        world.setGameRule(GameRule.DO_IMMEDIATE_RESPAWN, true);
        world.setGameRule(GameRule.ANNOUNCE_ADVANCEMENTS, false);
        world.setGameRule(GameRule.DO_FIRE_TICK, false);
        world.setTime(6000);
        world.setSpawnLocation(spawn.spawn(world));
        // keep the whole shared area loaded, so the signs and NPCs (which aren't saved) never get unloaded
        for (int cx = -7; cx <= 6; cx++) for (int cz = -7; cz <= 6; cz++) world.getChunkAt(cx, cz).addPluginChunkTicket(this);
        getServer().getMessenger().registerOutgoingPluginChannel(this, CHANNEL);
        getServer().getPluginManager().registerEvents(new Listeners(this), this);

        File state = new File(getDataFolder(), "world.yml");
        YamlConfiguration st = YamlConfiguration.loadConfiguration(state);
        boolean first = !st.getBoolean("built");
        spawn.clear(world);
        spawn.build(world, first);
        mines.buildAll(world);
        if (first) {
            st.set("built", true);
            try {
                st.save(state);
            } catch (IOException e) {
                getLogger().warning("Couldn't save world.yml: " + e.getMessage());
            }
        }
        for (Player p : Bukkit.getOnlinePlayers()) joined(p);

        Bukkit.getScheduler().runTaskTimer(this, () -> plots.workerTick(world), 20, 1);
        Bukkit.getScheduler().runTaskTimer(this, () -> plots.genTick(world), 100, 100);
        Bukkit.getScheduler().runTaskTimer(this, () -> mines.tick(world), 60, 60);
        Bukkit.getScheduler().runTaskTimer(this, this::kothTick, 20, 20);
        Bukkit.getScheduler().runTaskTimer(this, this::boards, 20, 20);
        Bukkit.getScheduler().runTaskTimer(this, () -> spawn.updateLeaderboard(profiles.top(10)), 40, 200);
        Bukkit.getScheduler().runTaskTimer(this, profiles::save, 1200, 1200);
        getLogger().info("Box ready: " + mines.list.size() + " mines, " + profiles.all().size() + " players known");
    }

    @Override
    public void onDisable() {
        long now = System.currentTimeMillis();
        for (Player p : Bukkit.getOnlinePlayers()) {
            Profile pr = profiles.get(p);
            pr.lastSeen = now;
            plots.ownerOffline(world, pr);
        }
        if (world != null) spawn.clear(world);
        profiles.save();
    }

    // ---------------------------------------------------------------- players

    void joined(Player pl) {
        Profile p = profiles.get(pl);
        if (pl.getGameMode() != GameMode.CREATIVE) pl.setGameMode(GameMode.SURVIVAL);
        boolean fresh = !p.welcomed;
        plots.ownerOnline(world, p);
        if (fresh) {
            p.welcomed = true;
            p.workers.add(new Profile.Worker("miner", 1));
            plots.respawnWorkers(world, p);
            pl.getInventory().clear();
            pl.getInventory().addItem(plots.genItem(1));
        } else if (p.lastSeen > 0) {
            double made = plots.offline(p, System.currentTimeMillis() - p.lastSeen);
            if (made > 0) Bukkit.getScheduler().runTaskLater(this, () -> pl.sendMessage(Component.text("While you were away your workers and gens made ",
                    NamedTextColor.GRAY).append(Component.text(Econ.money(made), NamedTextColor.GREEN, TextDecoration.BOLD))), 40);
        }
        givePickaxe(pl);
        giveMenuItem(pl);
        pl.teleport(spawn.spawn(world));
        pl.setFoodLevel(20);
        pl.playerListName(Component.text("[" + p.rank + "] ", NamedTextColor.LIGHT_PURPLE).append(Component.text(pl.getName(), NamedTextColor.WHITE)));
        if (fresh) {
            pl.showTitle(Title.title(Component.text("BOX", NamedTextColor.GOLD, TextDecoration.BOLD),
                    Component.text("Mine the cubes to get rich!", NamedTextColor.YELLOW)));
            Bukkit.getScheduler().runTaskLater(this, () -> {
                pl.sendMessage(Component.text("Welcome to BOX!", NamedTextColor.GOLD, TextDecoration.BOLD));
                pl.sendMessage(Component.text("⛏ Mine #1 is free: every block you break is money.", NamedTextColor.YELLOW));
                pl.sendMessage(Component.text("★ Rank up to unlock bigger mines (Rank Up NPC or /rankup).", NamedTextColor.LIGHT_PURPLE));
                pl.sendMessage(Component.text("⚒ You got a free Miner and a Coal Gen: /plot to see them.", NamedTextColor.GREEN));
                pl.sendMessage(Component.text("♛ Hold King of the Hill in the middle for big money (PvP!).", NamedTextColor.RED));
            }, 30);
        } else {
            pl.showTitle(Title.title(Component.text("BOX", NamedTextColor.GOLD, TextDecoration.BOLD),
                    Component.text("Rank " + p.rank + " • " + Econ.money(p.balance), NamedTextColor.YELLOW)));
        }
    }

    void left(Player pl) {
        Profile p = profiles.get(pl);
        p.lastSeen = System.currentTimeMillis();
        plots.ownerOffline(world, p);
        if (pl.getUniqueId().equals(kothHolder)) {
            kothHolder = null;
            spawn.updateKothSign(null, 0);
        }
    }

    void givePickaxe(Player pl) {
        Profile p = profiles.get(pl);
        Material type = p.rank >= 16 ? Material.NETHERITE_PICKAXE : p.rank >= 6 ? Material.DIAMOND_PICKAXE : Material.IRON_PICKAXE;
        ItemStack pick = new ItemStack(type);
        pick.editMeta(m -> {
            m.displayName(Component.text("Box Pickaxe", NamedTextColor.AQUA, TextDecoration.BOLD).decoration(TextDecoration.ITALIC, false));
            m.lore(List.of(Component.text("Efficiency " + p.eff + " • Fortune +" + p.fortune * 20 + "%", NamedTextColor.GRAY)
                    .decoration(TextDecoration.ITALIC, false)));
            m.addEnchant(Enchantment.EFFICIENCY, p.eff, true);
            m.setUnbreakable(true);
            m.getPersistentDataContainer().set(pickKey, PersistentDataType.STRING, "pickaxe");
        });
        int slot = -1;
        ItemStack[] inv = pl.getInventory().getContents();
        for (int i = 0; i < inv.length; i++) if (isTagged(inv[i], "pickaxe")) slot = i;
        if (slot < 0) {
            ItemStack old = pl.getInventory().getItem(0);
            pl.getInventory().setItem(0, pick);
            if (old != null && old.getType() != Material.AIR) pl.getInventory().addItem(old);
        } else pl.getInventory().setItem(slot, pick);
    }

    void giveMenuItem(Player pl) {
        for (ItemStack it : pl.getInventory().getContents()) if (isTagged(it, "menu")) return;
        ItemStack star = new ItemStack(Material.NETHER_STAR);
        star.editMeta(m -> {
            m.displayName(Component.text("Box Menu", NamedTextColor.GOLD, TextDecoration.BOLD).decoration(TextDecoration.ITALIC, false));
            m.lore(List.of(Component.text("Right-click: shop, rank up, workers, plot", NamedTextColor.GRAY).decoration(TextDecoration.ITALIC, false)));
            m.getPersistentDataContainer().set(pickKey, PersistentDataType.STRING, "menu");
        });
        ItemStack old = pl.getInventory().getItem(8);
        pl.getInventory().setItem(8, star);
        if (old != null && old.getType() != Material.AIR) pl.getInventory().addItem(old);
    }

    void giveKit(Player pl, Profile p) {
        String mat = p.rank >= 16 ? "NETHERITE" : p.rank >= 8 ? "DIAMOND" : "IRON";
        Material sword = Material.valueOf(mat + "_SWORD");
        pl.getInventory().addItem(kitItem(sword));
        EquipmentSlot[] slots = {EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET};
        String[] parts = {"HELMET", "CHESTPLATE", "LEGGINGS", "BOOTS"};
        for (int i = 0; i < 4; i++) pl.getInventory().setItem(slots[i], kitItem(Material.valueOf(mat + "_" + parts[i])));
        pl.sendMessage(Component.text("Kitted out! Go take the hill.", NamedTextColor.RED));
    }

    private ItemStack kitItem(Material m) {
        ItemStack it = new ItemStack(m);
        it.editMeta(meta -> {
            meta.setUnbreakable(true);
            meta.getPersistentDataContainer().set(pickKey, PersistentDataType.STRING, "kit");
        });
        return it;
    }

    boolean isTagged(ItemStack it, String what) {
        return it != null && it.hasItemMeta() && what.equals(it.getItemMeta().getPersistentDataContainer().get(pickKey, PersistentDataType.STRING));
    }

    void doRankup(Player pl, Profile p) {
        if (!p.take(econ.rankCost(p.rank + 1))) return;
        p.rank++;
        plots.refreshPatch(world, p);
        givePickaxe(pl);
        pl.playerListName(Component.text("[" + p.rank + "] ", NamedTextColor.LIGHT_PURPLE).append(Component.text(pl.getName(), NamedTextColor.WHITE)));
        pl.showTitle(Title.title(Component.text("RANK UP!", NamedTextColor.LIGHT_PURPLE, TextDecoration.BOLD),
                Component.text("You're now Rank " + p.rank, NamedTextColor.YELLOW)));
        pl.playSound(pl.getLocation(), Sound.UI_TOAST_CHALLENGE_COMPLETE, 0.7f, 1.2f);
        for (Mines.Mine m : mines.list)
            if (Mines.rankFor(m.n) == p.rank)
                Bukkit.broadcast(Component.text(pl.getName() + " unlocked Mine #" + m.n + " (" + m.ore + ")!", m.color));
    }

    void deny(Player pl, String why) {
        pl.sendActionBar(Component.text(why, NamedTextColor.RED));
        pl.playSound(pl.getLocation(), Sound.ENTITY_VILLAGER_NO, 0.7f, 1);
    }

    void toSpawn(Player pl) {
        pl.closeInventory();
        pl.teleport(spawn.spawn(world));
    }

    void toPlot(Player pl) {
        pl.closeInventory();
        Profile p = profiles.get(pl);
        if (p.plot < 0) plots.assign(world, p);
        pl.teleport(plots.home(world, p));
        pl.sendActionBar(Component.text("Your plot: place gens anywhere on the grass", NamedTextColor.GOLD));
    }

    void toHub(Player pl) {
        pl.sendPluginMessage(this, CHANNEL, "go hub".getBytes(StandardCharsets.UTF_8));
    }

    // ---------------------------------------------------------------- King of the Hill

    boolean onHill(Player p) {
        Location l = p.getLocation();
        return l.getWorld() == world && Math.hypot(l.getX() - 0.5, l.getZ() - 0.5) <= Spawn.KOTH_R + 0.5
                && l.getY() >= GROUND + 2.5 && l.getY() < GROUND + 8 && !p.isDead() && p.getGameMode() == GameMode.SURVIVAL;
    }

    static boolean inPvp(Location l) {
        return Math.hypot(l.getX() - 0.5, l.getZ() - 0.5) <= Spawn.PVP_R;
    }

    private void kothTick() {
        List<Player> on = new ArrayList<>();
        for (Player p : world.getPlayers()) if (onHill(p)) on.add(p);
        Player holder = kothHolder == null ? null : Bukkit.getPlayer(kothHolder);
        if (holder != null) {
            if (on.contains(holder)) {
                kothAway = 0;
                if (on.size() == 1 && ++kothPayTimer >= 5) {
                    kothPayTimer = 0;
                    Profile hp = profiles.get(holder);
                    double pay = Math.max(25, econ.rankCost(Math.min(econ.maxRank, hp.rank + 1)) * econ.kothShare);
                    hp.add(pay);
                    holder.sendActionBar(Component.text("♛ King of the Hill +" + Econ.money(pay), NamedTextColor.GOLD));
                } else if (on.size() > 1) holder.sendActionBar(Component.text("Contested! Knock them off!", NamedTextColor.RED));
            } else if (++kothAway >= 5) {
                Bukkit.broadcast(Component.text(holder.getName() + " lost King of the Hill!", NamedTextColor.GRAY));
                kothHolder = null;
                holder = null;
            }
            spawn.updateKothSign(holder == null ? null : holder.getName(), 0);
            return;
        }
        if (on.size() == 1) {
            Player c = on.get(0);
            if (!c.getUniqueId().equals(kothCapturer)) {
                kothCapturer = c.getUniqueId();
                kothCapture = 0;
            }
            kothCapture += 10;
            c.sendActionBar(Component.text("Capturing the hill... " + kothCapture + "%", NamedTextColor.YELLOW));
            if (kothCapture >= 100) {
                kothHolder = c.getUniqueId();
                kothCapturer = null;
                kothCapture = 0;
                kothAway = 0;
                Bukkit.broadcast(Component.text("♛ " + c.getName() + " is King of the Hill!", NamedTextColor.GOLD, TextDecoration.BOLD));
                c.playSound(c.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, 1, 1);
            }
        } else if (on.isEmpty()) {
            kothCapture = Math.max(0, kothCapture - 10);
            if (kothCapture == 0) kothCapturer = null;
        }
        spawn.updateKothSign(null, kothCapture);
    }

    // ---------------------------------------------------------------- sidebar

    private void boards() {
        String king = kothHolder == null ? "nobody" : Bukkit.getOfflinePlayer(kothHolder).getName();
        for (Player pl : Bukkit.getOnlinePlayers()) {
            Profile p = profiles.get(pl);
            Scoreboard sb = pl.getScoreboard();
            if (sb == Bukkit.getScoreboardManager().getMainScoreboard()) {
                sb = Bukkit.getScoreboardManager().getNewScoreboard();
                pl.setScoreboard(sb);
            }
            Objective o = sb.getObjective("box");
            if (o == null) {
                o = sb.registerNewObjective("box", org.bukkit.scoreboard.Criteria.DUMMY, Component.text("BOX", NamedTextColor.GOLD, TextDecoration.BOLD));
                o.setDisplaySlot(DisplaySlot.SIDEBAR);
                o.numberFormat(NumberFormat.blank());
            }
            String next = p.rank >= econ.maxRank ? "MAX" : Econ.money(econ.rankCost(p.rank + 1));
            Component[] lines = {
                    Component.text(" "),
                    Component.text("Money ", NamedTextColor.GRAY).append(Component.text(Econ.money(p.balance), NamedTextColor.GREEN)),
                    Component.text("Rank ", NamedTextColor.GRAY).append(Component.text(p.rank, NamedTextColor.LIGHT_PURPLE)),
                    Component.text("Next ", NamedTextColor.GRAY).append(Component.text(next, NamedTextColor.YELLOW)),
                    Component.text("  "),
                    Component.text("Gens ", NamedTextColor.GRAY).append(Component.text(p.gens.size() + "/" + econ.maxGens(p), NamedTextColor.WHITE)),
                    Component.text("Miners ", NamedTextColor.GRAY).append(Component.text(p.count("miner") + "/" + econ.maxMiners(p), NamedTextColor.WHITE)),
                    Component.text("   "),
                    Component.text("King ", NamedTextColor.GRAY).append(Component.text(king == null ? "?" : king, NamedTextColor.GOLD)),
                    Component.text("Online ", NamedTextColor.GRAY).append(Component.text(Bukkit.getOnlinePlayers().size(), NamedTextColor.WHITE)),
                    Component.text("/hub for more games", NamedTextColor.DARK_GRAY),
            };
            for (int i = 0; i < lines.length; i++) {
                var s = o.getScore("l" + i);
                s.setScore(lines.length - i);
                s.customName(lines[i]);
            }
        }
    }

    // ---------------------------------------------------------------- commands

    @Override
    public boolean onCommand(CommandSender sender, Command cmd, String label, String[] args) {
        String name = cmd.getName();
        if (name.equals("boxadmin")) return admin(sender, args);
        if (!(sender instanceof Player pl)) {
            sender.sendMessage("Players only.");
            return true;
        }
        Profile p = profiles.get(pl);
        switch (name) {
            case "box" -> menus.main(pl);
            case "shop" -> menus.shop(pl);
            case "rankup" -> menus.rankup(pl);
            case "workers" -> menus.workers(pl);
            case "plot" -> toPlot(pl);
            case "spawn" -> toSpawn(pl);
            case "bal" -> {
                Profile o = args.length > 0 ? profiles.byName(args[0]) : p;
                if (o == null) pl.sendMessage(Component.text("No one called " + args[0] + " has played Box.", NamedTextColor.RED));
                else pl.sendMessage(Component.text(o.name + ": ", NamedTextColor.GRAY).append(Component.text(Econ.money(o.balance), NamedTextColor.GREEN)));
            }
            case "pay" -> {
                if (args.length < 2) {
                    pl.sendMessage(Component.text("/pay <player> <amount>", NamedTextColor.GRAY));
                    return true;
                }
                Player to = Bukkit.getPlayerExact(args[0]);
                double amt = parse(args[1]);
                if (to == null || to == pl) pl.sendMessage(Component.text("They need to be online here.", NamedTextColor.RED));
                else if (amt <= 0 || !p.take(amt)) pl.sendMessage(Component.text("You don't have that much.", NamedTextColor.RED));
                else {
                    profiles.get(to).add(amt);
                    pl.sendMessage(Component.text("Paid " + to.getName() + " " + Econ.money(amt), NamedTextColor.GREEN));
                    to.sendMessage(Component.text(pl.getName() + " paid you " + Econ.money(amt), NamedTextColor.GREEN));
                }
            }
            case "baltop" -> {
                pl.sendMessage(Component.text("Richest players", NamedTextColor.GOLD, TextDecoration.BOLD));
                int i = 1;
                for (Profile o : profiles.top(10))
                    pl.sendMessage(Component.text("#" + i++ + " " + o.name + " ", NamedTextColor.YELLOW).append(Component.text(Econ.money(o.balance), NamedTextColor.GREEN)));
            }
            default -> {
                return false;
            }
        }
        return true;
    }

    /** "1.5k", "2m", "300" */
    static double parse(String s) {
        s = s.trim().toLowerCase();
        double mult = 1;
        if (s.endsWith("k")) mult = 1e3;
        else if (s.endsWith("m")) mult = 1e6;
        else if (s.endsWith("b")) mult = 1e9;
        else if (s.endsWith("t")) mult = 1e12;
        if (mult > 1) s = s.substring(0, s.length() - 1);
        try {
            double v = Double.parseDouble(s) * mult;
            return Double.isFinite(v) ? v : -1;
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    private boolean admin(CommandSender s, String[] a) {
        if (a.length == 0) {
            s.sendMessage("/boxadmin give <player> <amount> | setrank <player> <rank> | resetmines | rebuild | reload | save");
            return true;
        }
        switch (a[0].toLowerCase()) {
            case "give", "setrank" -> {
                Profile p = a.length > 2 ? profiles.byName(a[1]) : null;
                if (p == null) {
                    s.sendMessage("Unknown player.");
                    return true;
                }
                if (a[0].equalsIgnoreCase("give")) p.add(parse(a[2]));
                else p.rank = Math.max(1, Math.min(econ.maxRank, (int) parse(a[2])));
                Player pl = Bukkit.getPlayer(p.id);
                if (pl != null) givePickaxe(pl);
                if (pl != null) plots.refreshPatch(world, p);
                s.sendMessage(p.name + ": " + Econ.money(p.balance) + ", rank " + p.rank);
            }
            case "resetmines" -> {
                for (Mines.Mine m : mines.list) mines.refill(world, m, true);
                s.sendMessage("Mines refilled.");
            }
            case "rebuild" -> {
                spawn.clear(world);
                spawn.build(world, false);
                mines.buildAll(world);
                for (Player pl : Bukkit.getOnlinePlayers()) plots.ownerOnline(world, profiles.get(pl));
                s.sendMessage("Spawn, mines and plot entities rebuilt.");
            }
            case "reload" -> {
                reloadConfig();
                econ.load(getConfig());
                s.sendMessage("Config reloaded.");
            }
            case "save" -> {
                profiles.save();
                s.sendMessage("Saved.");
            }
            default -> s.sendMessage("Unknown subcommand.");
        }
        return true;
    }

    /** Flat grass, so the spawn and every plot sit on the same ground level. */
    static final class Flat extends ChunkGenerator {
        @Override
        public void generateNoise(WorldInfo info, Random random, int cx, int cz, ChunkData data) {
            data.setRegion(0, GROUND - 25, 0, 16, GROUND - 24, 16, Material.BEDROCK);
            data.setRegion(0, GROUND - 24, 0, 16, GROUND - 3, 16, Material.STONE);
            data.setRegion(0, GROUND - 3, 0, 16, GROUND, 16, Material.DIRT);
            data.setRegion(0, GROUND, 0, 16, GROUND + 1, 16, Material.GRASS_BLOCK);
        }

        @Override
        public boolean shouldGenerateSurface() {
            return false;
        }

        @Override
        public boolean shouldGenerateCaves() {
            return false;
        }

        @Override
        public boolean shouldGenerateDecorations() {
            return false;
        }

        @Override
        public boolean shouldGenerateMobs() {
            return false;
        }

        @Override
        public boolean shouldGenerateStructures() {
            return false;
        }

        @Override
        public BiomeProvider getDefaultBiomeProvider(WorldInfo info) {
            return new BiomeProvider() {
                @Override
                public Biome getBiome(WorldInfo i, int x, int y, int z) {
                    return Biome.PLAINS;
                }

                @Override
                public List<Biome> getBiomes(WorldInfo i) {
                    return List.of(Biome.PLAINS);
                }
            };
        }

        @Override
        public Location getFixedSpawnLocation(World w, Random r) {
            return new Location(w, 0.5, GROUND + 1, Spawn.SPAWN_Z + 0.5);
        }
    }
}
