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
    WebStats webStats;
    Mines mines;
    Spawn spawn;
    Plots plots;
    Menus menus;
    Powers powers;
    Golem golem;
    Clones clones;
    Guns guns;
    Launchers launchers;
    Elytras elytras;
    Portals portals;
    SupplyDrops drops;
    Toughness toughness;
    Cosmetics cosmetics;
    Train train;
    Ballistics ballistics;
    Medical medical;
    Hunger hunger;
    Dungeon dungeon;
    Bosses bosses;
    Crates crates;
    Models models;
    Machines machines;
    Vehicles vehicles;
    GenBank bank;
    Rifts rifts;
    DGear dgear;
    WitherStorm storm;
    Quests quests;
    Enchants enchants;
    Pets pets;
    Events events;
    Realms realms;
    BoxBosses boxBosses;
    Bots bots;
    Storage storage;
    OpPowers opPowers;
    Bounties bounties;
    Gangs gangs;
    private int boardTurn;
    NamespacedKey dmobKey;
    AntiCheat antiCheat;
    Perms perms;
    NamespacedKey tag, genKey, pickKey;
    World world;
    private int ticks;
    private int hurtDepth;
    /** Who is dealing the damage being dealt right now by hurt() (the damage itself carries no entity). */
    Player pendingBy;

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
        realms = new Realms(this); // adds the 75 mines in the bigger boxes
        spawn = new Spawn(this);
        portals = new Portals(this);
        plots = new Plots(this);
        menus = new Menus(this);
        storage = new Storage(this);
        powers = new Powers(this);
        golem = new Golem(this);
        clones = new Clones(this);
        guns = new Guns(this);
        launchers = new Launchers(this);
        elytras = new Elytras(this);
        drops = new SupplyDrops(this);
        toughness = new Toughness(this);
        cosmetics = new Cosmetics(this);
        train = new Train(this);
        dmobKey = new NamespacedKey(this, "dmob");
        ballistics = new Ballistics(this);
        medical = new Medical(this);
        hunger = new Hunger(this);
        bosses = new Bosses(this);
        crates = new Crates(this);
        dungeon = new Dungeon(this);
        models = new Models(this);
        machines = new Machines(this);
        vehicles = new Vehicles(this);
        bank = new GenBank(this);
        rifts = new Rifts(this);
        dgear = new DGear(this);
        storm = new WitherStorm(this);
        quests = new Quests(this);
        enchants = new Enchants(this);
        pets = new Pets(this);
        events = new Events(this);
        boxBosses = new BoxBosses(this);
        bots = new Bots(this);
        opPowers = new OpPowers(this);
        antiCheat = new AntiCheat(this);
        perms = new Perms(this);
        gangs = new Gangs(this);
        gangs.load();
        bounties = new Bounties(this);
        bounties.load();
        getCommand("bounty").setExecutor(bounties);
        getCommand("gang").setExecutor(gangs);
        getCommand("g").setExecutor(gangs);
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
        hunger.setup();
        world.setTime(6000);
        world.setSpawnLocation(spawn.spawn(world));
        // keep the whole shared area loaded, so the signs and NPCs (which aren't saved) never get unloaded
        for (int cx = -7; cx <= 6; cx++) for (int cz = -7; cz <= 6; cz++) world.getChunkAt(cx, cz).addPluginChunkTicket(this);
        for (int cx = (Train.FROST_X - 75) >> 4; cx <= (Train.FROST_X + 75) >> 4; cx++)
            for (int cz = (Train.FROST_Z - 75) >> 4; cz <= (Train.FROST_Z + 75) >> 4; cz++) world.getChunkAt(cx, cz).addPluginChunkTicket(this);
        getServer().getMessenger().registerOutgoingPluginChannel(this, CHANNEL);
        getServer().getPluginManager().registerEvents(new Listeners(this), this);
        getServer().getPluginManager().registerEvents(new BoxPack(this), this);
        getServer().getPluginManager().registerEvents(storage, this);
        getServer().getPluginManager().registerEvents(elytras, this);
        elytras.ensureDatapack();

        File state = new File(getDataFolder(), "world.yml");
        YamlConfiguration st = YamlConfiguration.loadConfiguration(state);
        boolean first = !st.getBoolean("built");
        boolean frostFirst = !st.getBoolean("frost-built");
        spawn.clear(world);
        spawn.build(world, first);
        portals.buildBox1(world);
        train.build(world, frostFirst);
        mines.buildAll(world);
        crates.build(world);
        dungeon.buildBoxElevator(world);
        dungeon.load();
        bank.load();
        if (first || frostFirst) {
            st.set("built", true);
            st.set("frost-built", true);
            try {
                st.save(state);
            } catch (IOException e) {
                getLogger().warning("Couldn't save world.yml: " + e.getMessage());
            }
        }
        realms.place(world);
        realms.startBuilds(getDataFolder()); // the 15 bigger boxes are built once, a little each tick
        antiCheat.hook();
        perms.hook();
        for (Player p : Bukkit.getOnlinePlayers()) joined(p);

        Bukkit.getScheduler().runTaskTimer(this, () -> plots.workerTick(world), 20, 1);
        Bukkit.getScheduler().runTaskTimer(this, () -> plots.genTick(world), 100, 100);
        Bukkit.getScheduler().runTaskTimer(this, () -> mines.tick(world), 60, 60);
        Bukkit.getScheduler().runTaskTimer(this, golem::second, 20, 20);
        Bukkit.getScheduler().runTaskTimer(this, bank::guardStep, 40, 4);
        Bukkit.getScheduler().runTaskTimer(this, powers::secondTick, 20, 20);
        Bukkit.getScheduler().runTaskTimer(this, () -> {
            dungeon.second(ticks / 20);
            bosses.second();
            rifts.second();
            storm.second();
            bank.second(ticks / 20);
            hunger.second();
            for (Player p : dungeon.world.getPlayers()) dgear.second(p);
            events.second();
            enchants.second();
            quests.guideTick(ticks / 20);
            realms.second();
            drops.second();
            toughness.second();
            boxBosses.second();
            bots.second();
        }, 40, 20);
        Bukkit.getScheduler().runTaskTimer(this, quests::minute, 1200, 1200);
        Bukkit.getScheduler().runTaskTimer(this, () -> {
            ticks++;
            ballistics.tick();
            guns.tick();
            launchers.tick();
            elytras.tick();
            drops.tick();
            medical.tick();
            machines.tick();
            vehicles.tick();
            rifts.tick();
            storm.tick();
            if (ticks % 100 == 0) models.refreshBedrock();
            powers.tick(ticks);
            clones.tick();
            boxBosses.tick();
            bots.tick();
            pets.tick(ticks);
            if (ticks % 2 == 0) cosmetics.tick(ticks / 2);
        }, 1, 1);
        Bukkit.getScheduler().runTaskTimer(this, train::keepCarts, 40, 100);
        Bukkit.getScheduler().runTaskTimer(this, () -> portals.tick(ticks), 40, 4);
        Bukkit.getScheduler().runTaskTimer(this, this::consoleIn, 20, 20);
        Bukkit.getScheduler().runTaskTimer(this, () -> {
            for (Player p : Bukkit.getOnlinePlayers()) {
                perms.refresh(p);
                listName(p);
            }
        }, 600, 600);
        Bukkit.getScheduler().runTaskTimer(this, this::boards, 20, 20);
        Bukkit.getScheduler().runTaskTimer(this, () -> {
            // the big board takes turns: richest, most rebirths, most tokens
            switch (boardTurn++ % 3) {
                case 0 -> spawn.updateLeaderboard(profiles.top(10));
                case 1 -> spawn.updateBoard("MOST REBIRTHS", NamedTextColor.GOLD, profiles.topBy(x -> x.rebirths * 1000.0 + x.rank, 10),
                        x -> "✪" + x.rebirths + " • Rank " + x.rank);
                default -> spawn.updateBoard("MOST TOKENS", NamedTextColor.AQUA, profiles.topBy(x -> x.tokensEarned, 10), x -> Enchants.tokens(x.tokensEarned) + " tokens");
            }
            spawn.updateStormBoard(profiles.stormTop(10));
        }, 40, 200);
        Bukkit.getScheduler().runTaskTimer(this, this::saveAll, 1200, 1200);
        webStats = new WebStats(this);
        webStats.start();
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
        if (webStats != null) webStats.stop();
        if (storage != null) storage.shutdown();
        if (elytras != null) elytras.shutdown();
        if (pets != null) pets.shutdown();
        if (bots != null) bots.clear();
        if (boxBosses != null) boxBosses.shutdown();
        if (realms != null) realms.shutdown();
        if (storm != null) storm.shutdown();
        if (vehicles != null) vehicles.shutdown();
        if (rifts != null) rifts.shutdown();
        if (bank != null) bank.shutdown();
        if (machines != null) machines.shutdown();
        if (models != null) models.shutdown();
        if (powers != null) powers.shutdown();
        if (bosses != null) bosses.shutdown();
        if (dungeon != null) dungeon.shutdown();
        if (ballistics != null) ballistics.clear();
        if (launchers != null) launchers.clear();
        if (drops != null) drops.clear();
        if (toughness != null) toughness.clearAll();
        if (clones != null) clones.shutdown();
        if (golem != null) golem.shutdown();
        if (world != null) spawn.clear(world);
        saveAll();
    }

    /** Players, bounties and gangs together (the minute timer, /boxadmin save, shutdown). */
    void saveAll() {
        profiles.save();
        if (bounties != null) bounties.save();
        if (gangs != null) gangs.save();
    }

    // ---------------------------------------------------------------- players

    void joined(Player pl) {
        Profile p = profiles.get(pl);
        if (pl.getGameMode() != GameMode.CREATIVE) pl.setGameMode(GameMode.SURVIVAL);
        boolean fresh = !p.welcomed;
        plots.ownerOnline(world, p);
        if (fresh) {
            p.welcomed = true;
            p.controls = "simple";
            quests.startGuide(p, 0);
            p.workers.add(new Profile.Worker("miner", 1));
            plots.respawnWorkers(world, p);
            pl.getInventory().clear();
            pl.getInventory().addItem(plots.genItem(1));
            pl.setFoodLevel(20);
        } else if (p.lastSeen > 0) {
            double made = plots.offline(p, System.currentTimeMillis() - p.lastSeen);
            if (made > 0) Bukkit.getScheduler().runTaskLater(this, () -> pl.sendMessage(Component.text("While you were away your workers and gens made ",
                    NamedTextColor.GRAY).append(Component.text(Econ.money(made), NamedTextColor.GREEN, TextDecoration.BOLD))), 40);
        }
        givePickaxe(pl);
        giveMenuItem(pl);
        pl.teleport(spawn.spawn(world));
        hunger.starter(pl, p);
        perms.refresh(pl);
        listName(pl);
        powers.hideFrom(pl);
        golem.join(pl);
        storm.join(pl);
        storm.protect(pl);
        clones.online(pl);
        machines.online(pl, p);
        models.joined(pl);
        bank.joined(pl);
        quests.refresh(p);
        if (p.pet != null) Bukkit.getScheduler().runTaskLater(this, () -> {
            if (pl.isOnline()) pets.spawn(pl);
        }, 20);
        if (p.power == null) Bukkit.getScheduler().runTaskLater(this, () -> {
            if (!pl.isOnline()) return;
            pl.sendMessage(Component.text("Here's your first superpower - a free Power Orb!", NamedTextColor.LIGHT_PURPLE, TextDecoration.BOLD));
            powers.openOrb(pl, true);
        }, fresh ? 120 : 40);
        else powers.givePowerItem(pl);
        if (fresh) {
            pl.showTitle(Title.title(Component.text("BOX", NamedTextColor.GOLD, TextDecoration.BOLD),
                    Component.text("Mine the cubes to get rich!", NamedTextColor.YELLOW)));
            Bukkit.getScheduler().runTaskLater(this, () -> {
                pl.sendMessage(Component.text("Welcome to BOX!", NamedTextColor.GOLD, TextDecoration.BOLD));
                pl.sendMessage(Component.text("⛏ Every block you mine is money. Follow the guide at the top of your screen!", NamedTextColor.YELLOW));
                pl.sendMessage(Component.text("★ Everything is in the menu: the nether star in your last slot (or /box).", NamedTextColor.LIGHT_PURPLE));
            }, 30);
        } else {
            pl.showTitle(Title.title(Component.text("BOX", NamedTextColor.GOLD, TextDecoration.BOLD),
                    Component.text("Rank " + p.rank + " • " + Econ.money(p.balance), NamedTextColor.YELLOW)));
            Bukkit.getScheduler().runTaskLater(this, () -> {
                if (!pl.isOnline()) return;
                if (quests.dailyReady(p)) pl.sendMessage(Component.text("🎁 Your daily reward is ready (day " + quests.nextDay(p) + ")! Tap the Rewards NPC or type /daily",
                        NamedTextColor.GOLD));
                int c = quests.claimable(p);
                if (c > 0) pl.sendMessage(Component.text("✔ " + c + " quest reward" + (c == 1 ? "" : "s") + " to claim: /quests", NamedTextColor.GREEN));
            }, 60);
        }
    }

    void left(Player pl) {
        Profile p = profiles.get(pl);
        p.lastSeen = System.currentTimeMillis();
        plots.ownerOffline(world, p);
        storage.left(pl);
        powers.quit(pl);
        hunger.quit(pl);
        clones.offline(pl);
        realms.quit(pl);
        opPowers.stop(pl);
        medical.clear(pl);
        guns.quit(pl);
        launchers.quit(pl);
        portals.quit(pl);
        rifts.quit(pl);
        dungeon.quit(pl);
        vehicles.quit(pl);
        machines.offline(p);
        cosmetics.quit(pl);
        gangs.quit(pl);
        pets.despawn(pl);
        quests.quit(pl);
        perms.forget(pl);
    }

    void listName(Player pl) {
        Profile p = profiles.get(pl);
        pl.playerListName(perms.prefix(pl).append(p.pvp ? Component.text("⚔ ", NamedTextColor.RED) : Component.empty()).append(cosmetics.title(p))
                .append(rebirthBadge(p)).append(gangs.tag(pl.getUniqueId())).append(Component.text("[" + p.rank + "] ", NamedTextColor.LIGHT_PURPLE))
                .append(Component.text(pl.getName(), NamedTextColor.WHITE)));
    }

    static Component rebirthBadge(Profile p) {
        return p.rebirths > 0 ? Component.text("✪" + p.rebirths + " ", NamedTextColor.GOLD) : Component.empty();
    }

    /** What one mine block pays this player right now: rank, fortune, rebirths, powers, gear, pet, boosters, events. */
    double blockPay(Player pl, Profile p, Mines.Mine m, Material type) {
        return mines.value(m, type) * econ.sellMult(p) * econ.fortuneMult(p) * powers.mineMult(pl) * dgear.pickaxe(pl) * events.money(pl) * events.lucky(m);
    }

    // ---------------------------------------------------------------- who can hit whom

    /** In the Battle Pit, the only place players (and their clones) can hurt each other. */
    boolean inPit(Location l) {
        return l.getWorld() == world && Math.hypot(l.getX() - Spawn.PIT_X - 0.5, l.getZ() - Spawn.PIT_Z - 0.5) <= Spawn.PIT_R;
    }

    // ---------------------------------------------------------------- /pvp

    /** Both opted into PvP (or were put in it), both in the Box world. */
    boolean pvpOk(Player a, Player b) {
        return a != null && b != null && a != b && a.getWorld() == world && b.getWorld() == world && profiles.get(a).pvp && profiles.get(b).pvp;
    }

    /** Someone not in PvP went for another player (or their clone or pet): now they are. */
    void flagPvp(Player p, String why) {
        Profile pr = profiles.get(p);
        pr.pvpCombat = System.currentTimeMillis();
        if (pr.pvp) return;
        pr.pvp = true;
        listName(p);
        p.sendMessage(Component.text("⚔ You " + why + ", so you're in PvP now: other PvP players can attack you anywhere in Box. "
                + "/pvp off once you've been out of fights for 30 seconds.", NamedTextColor.RED));
        p.playSound(p.getLocation(), Sound.ITEM_SHIELD_BREAK, 0.8f, 0.8f);
    }

    void combat(Player... ps) {
        for (Player p : ps) if (p != null) profiles.get(p).pvpCombat = System.currentTimeMillis();
    }

    private void pvpCommand(Player pl, String[] args) {
        Profile p = profiles.get(pl);
        boolean want = args.length > 0 ? args[0].equalsIgnoreCase("on") : !p.pvp;
        if (want == p.pvp) {
            pl.sendMessage(Component.text("PvP is already " + (p.pvp ? "ON" : "OFF") + " for you.", NamedTextColor.GRAY));
            return;
        }
        long since = System.currentTimeMillis() - p.pvpCombat;
        if (!want && since < 30_000) {
            deny(pl, "You were in a fight " + since / 1000 + "s ago - wait " + (30 - since / 1000) + "s more");
            return;
        }
        p.pvp = want;
        listName(pl);
        pl.sendMessage(want ? Component.text("⚔ PvP ON: you can fight other PvP players anywhere in Box, and they can fight you. "
                + "Players without PvP are protected - and if you hit them, nothing happens.", NamedTextColor.RED)
                : Component.text("PvP OFF: nobody can hurt you outside the Battle Pit (and bank heists).", NamedTextColor.GREEN));
    }

    /** Somewhere players may be: the shared spawn, Frostpeak, or the plots. */
    boolean allowedArea(Location l) {
        int x = l.getBlockX(), z = l.getBlockZ();
        if (dungeon != null && dungeon.isDungeon(l.getWorld())) return true;
        return l.getWorld() == world && ((Math.abs(x) <= 90 && Math.abs(z) <= 90) || (x >= Plots.ORIGIN - 8 && z >= Plots.ORIGIN - 8) || Train.inFrost(l)
                || (realms != null && realms.allowed(l)));
    }

    /** Can `by` hurt `t` with a power, gun, clone...? */
    boolean canTarget(Player by, org.bukkit.entity.LivingEntity t) {
        if (t == null || t == by || t.isDead()) return false;
        if (dungeon != null && dungeon.isDungeon(t.getWorld())) // down there it's everyone against the dungeon
            return !(t instanceof Player) && !clones.isClone(t) && (dungeon.isMob(t) || bosses.isBoss(t) || t instanceof org.bukkit.entity.Monster);
        if (golem.is(t)) return true;
        if (storm.is(t)) return true;
        if (boxBosses.is(t)) return true;
        if (bots.is(t)) return !realms.at(t.getLocation()).inPlaza(t.getLocation());
        if (t instanceof Player tp) return tp.getGameMode() == GameMode.SURVIVAL && !gangs.sameGang(by, tp)
                && ((inPit(tp.getLocation()) && inPit(by.getLocation())) || bank.heistFight(tp.getLocation(), by.getLocation()) || pvpOk(by, tp));
        if (bank.isGuard(t)) return bank.robber != null;
        if (clones.isClone(t)) {
            Player owner = clones.ownerOf(t);
            return owner != by && !gangs.sameGang(by, owner) && ((inPit(t.getLocation()) && inPit(by.getLocation())) || (owner != null && pvpOk(by, owner)));
        }
        return false;
    }

    /** Everything `by` could hit within `r` of `c`, nearest first. */
    java.util.List<org.bukkit.entity.LivingEntity> targets(Player by, Location c, double r) {
        java.util.List<org.bukkit.entity.LivingEntity> out = new ArrayList<>();
        for (org.bukkit.entity.Entity e : c.getWorld().getNearbyEntities(c, r, r, r)) {
            if (!(e instanceof org.bukkit.entity.LivingEntity le)) continue;
            if (le.getLocation().distanceSquared(c) > r * r && !golem.is(le) && !storm.is(le)) continue;
            if (golem.is(le) && le.getLocation().distanceSquared(c) > (r + 3) * (r + 3)) continue; // it's big
            if (storm.is(le) && le.getLocation().distanceSquared(c) > (r + 8) * (r + 8)) continue; // it's huge
            if (canTarget(by, le)) out.add(le);
        }
        out.sort(java.util.Comparator.comparingDouble(e -> e.getLocation().distanceSquared(c)));
        return out;
    }

    /** `by` deals `amount` to `t` (a player, the golem, or a clone). */
    void hurt(Player by, org.bukkit.entity.LivingEntity t, double amount) {
        if (hurtDepth > 2 || amount <= 0) return;
        hurtDepth++;
        Player before = pendingBy;
        try {
            // Not a melee hit: the damage carries no entity (so anticheat reach checks, which look at melee hits, leave it
            // alone) and armour still counts. Box knows who did it from pendingBy, and the kill still goes to them.
            if (clones.isClone(t)) clones.damage(t, amount, by);
            else {
                pendingBy = by;
                t.setKiller(by);
                t.damage(amount, org.bukkit.damage.DamageSource.builder(org.bukkit.damage.DamageType.THROWN).build());
            }
        } finally {
            pendingBy = before;
            hurtDepth--;
        }
    }

    /** True while a power, gun or clone is dealing damage (so it isn't mistaken for a punch). */
    boolean hurting() {
        return hurtDepth > 0;
    }

    int ticks() {
        return ticks;
    }

    /** The y to stand at here: the first solid block under a point a little above it. */
    double groundAt(Location l) {
        int x = l.getBlockX(), z = l.getBlockZ();
        int from = Math.min(world.getMaxHeight() - 1, (int) Math.floor(l.getY()) + 3);
        for (int y = from; y > GROUND - 2; y--) {
            org.bukkit.block.Block b = world.getBlockAt(x, y, z);
            if (!b.isPassable()) return y + 1;
        }
        return GROUND + 1;
    }

    /** Console commands from plugins/ModdedrealmsBox/console.in (for staff tools on the VPS). */
    private void consoleIn() {
        File f = new File(getDataFolder(), "console.in");
        if (!f.exists() || f.length() == 0) return;
        try {
            java.util.List<String> lines = java.nio.file.Files.readAllLines(f.toPath());
            java.nio.file.Files.writeString(f.toPath(), "");
            for (String line : lines) if (!line.isBlank()) Bukkit.dispatchCommand(Bukkit.getConsoleSender(), line.trim());
        } catch (IOException e) {
            getLogger().warning("console.in: " + e.getMessage());
        }
    }

    void givePickaxe(Player pl) {
        Profile p = profiles.get(pl);
        Material type = p.rank >= 16 || p.rebirths >= 3 ? Material.NETHERITE_PICKAXE : p.rank >= 6 || p.rebirths >= 1 ? Material.DIAMOND_PICKAXE : Material.IRON_PICKAXE;
        ItemStack pick = new ItemStack(type);
        pick.editMeta(m -> {
            m.displayName(Component.text("Box Pickaxe", NamedTextColor.AQUA, TextDecoration.BOLD).decoration(TextDecoration.ITALIC, false));
            List<Component> lore = new ArrayList<>();
            lore.add(Component.text("Efficiency " + p.eff + " • Fortune +" + p.fortune * 20 + "%", NamedTextColor.GRAY).decoration(TextDecoration.ITALIC, false));
            lore.addAll(enchants.pickaxeLore(p));
            lore.add(Component.text("Enchant it with tokens: /enchants", NamedTextColor.DARK_GRAY).decoration(TextDecoration.ITALIC, false));
            m.lore(lore);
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
            m.lore(List.of(Component.text("Tap: everything - shop, rewards, pets, travel...", NamedTextColor.GRAY).decoration(TextDecoration.ITALIC, false)));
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
        p.rankups++;
        plots.refreshPatch(world, p);
        givePickaxe(pl);
        listName(pl);
        pl.showTitle(Title.title(Component.text("RANK UP!", NamedTextColor.LIGHT_PURPLE, TextDecoration.BOLD),
                Component.text("You're now Rank " + p.rank, NamedTextColor.YELLOW)));
        pl.playSound(pl.getLocation(), Sound.UI_TOAST_CHALLENGE_COMPLETE, 0.7f, 1.2f);
        for (Mines.Mine m : mines.list)
            if (Mines.rankFor(m.n) == p.rank)
                Bukkit.broadcast(Component.text(pl.getName() + " unlocked Mine #" + m.n + " (" + m.ore + ")!", m.color));
        if (p.rank == Train.RANK)
            Bukkit.broadcast(Component.text(pl.getName() + " can now ride the train to Frostpeak!", NamedTextColor.AQUA, TextDecoration.BOLD));
        for (int t = 2; t <= Realms.tiers(); t++)
            if (Realms.tierRank(t) == p.rank) {
                Realms.Realm r = realms.get(t);
                if (t >= 3) Bukkit.broadcast(Component.text("🔓 " + pl.getName() + " unlocked " + r.name + " (Box " + t + ")!", r.color, TextDecoration.BOLD));
                int tt = t;
                Bukkit.getScheduler().runTaskLater(this, () -> {
                    if (!pl.isOnline()) return;
                    pl.showTitle(Title.title(Component.text("NEW BOX UNLOCKED", NamedTextColor.GOLD, TextDecoration.BOLD),
                            Component.text(r.name + " (Box " + tt + ")", r.color)));
                    pl.playSound(pl.getLocation(), Sound.BLOCK_END_PORTAL_SPAWN, 0.5f, 1.4f);
                    String cmd = "/boxes " + tt;
                    pl.sendMessage(Component.text("🔓 " + r.name + " is open for you! ", r.color, TextDecoration.BOLD)
                            .append(Component.text("[CLICK TO GO]", NamedTextColor.GREEN, TextDecoration.BOLD)
                                    .clickEvent(net.kyori.adventure.text.event.ClickEvent.runCommand(cmd))
                                    .hoverEvent(net.kyori.adventure.text.event.HoverEvent.showText(Component.text("Travel to " + r.name, NamedTextColor.GREEN)))));
                    pl.sendMessage(Component.text("Or walk into any Box Portal, or type " + cmd + ". First visit pays tokens and a crate key."
                            + (Realms.cloneCap(tt) > Realms.cloneCap(tt - 1) ? " Up to " + Realms.cloneCap(tt) + " clones work there - make more in Workers!" : ""), NamedTextColor.GRAY));
                }, 40);
            }
        if (p.rank == 3) pl.sendMessage(Component.text("You can hire your first Clone now: Workers menu!", NamedTextColor.AQUA));
        if (p.rank == enchants.rebirthRank(p))
            pl.sendMessage(Component.text("✪ You can REBIRTH now: start over with a permanent money boost. Rank Up menu!", NamedTextColor.GOLD, TextDecoration.BOLD));
    }

    void deny(Player pl, String why) {
        pl.sendActionBar(Component.text(why, NamedTextColor.RED));
        pl.playSound(pl.getLocation(), Sound.ENTITY_VILLAGER_NO, 0.7f, 1);
    }

    void toSpawn(Player pl) {
        pl.closeInventory();
        vehicles.despawn(pl);
        pl.teleport(spawn.spawn(world));
    }

    void toPlot(Player pl) {
        pl.closeInventory();
        vehicles.despawn(pl);
        Profile p = profiles.get(pl);
        if (p.plot < 0) plots.assign(world, p);
        pl.teleport(plots.home(world, p));
        pl.sendActionBar(Component.text("Your plot: place gens anywhere on the grass", NamedTextColor.GOLD));
    }

    void toHub(Player pl) {
        toServer(pl, "hub");
    }

    /** Ask the proxy to send this player to another server (velocity-network's "go"). */
    void toServer(Player pl, String server) {
        pl.sendPluginMessage(this, CHANNEL, ("go " + server).getBytes(StandardCharsets.UTF_8));
    }

    // ---------------------------------------------------------------- sidebar

    private void boards() {
        String golemLine = golem.alive() ? "AWAKE!" : (golem.secondsLeft() / 60) + ":" + String.format("%02d", golem.secondsLeft() % 60);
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
            // short on purpose: phones have small screens; everything else is in the menu
            List<Component> l = new ArrayList<>();
            l.add(Component.text(" "));
            l.add(Component.text("Money ", NamedTextColor.GRAY).append(Component.text(Econ.money(p.balance), NamedTextColor.GREEN)));
            l.add(Component.text("Tokens ", NamedTextColor.GRAY).append(Component.text(Enchants.tokens(p.tokens), NamedTextColor.AQUA)));
            if (p.bank > 0) l.add(Component.text("Bank ", NamedTextColor.GRAY).append(Component.text(Econ.money(p.bank), NamedTextColor.GOLD)));
            l.add(Component.text("Rank ", NamedTextColor.GRAY).append(Component.text(p.rank, NamedTextColor.LIGHT_PURPLE))
                    .append(p.rebirths > 0 ? Component.text("  ✪" + p.rebirths, NamedTextColor.GOLD) : Component.empty()));
            l.add(Component.text("Next ", NamedTextColor.GRAY).append(Component.text(next, NamedTextColor.YELLOW)));
            int nb = Realms.nextTier(p.rank);
            if (nb > 0) l.add(Component.text("New box ", NamedTextColor.GRAY).append(Component.text("R" + Realms.tierRank(nb) + " ", NamedTextColor.YELLOW))
                    .append(Component.text(realms.get(nb).name, realms.get(nb).color)));
            l.add(Component.text("  "));
            int tier = realms.tierOf(pl);
            if (tier >= 2) {
                Realms.Realm here = realms.get(tier);
                l.add(Component.text("Box ", NamedTextColor.GRAY).append(Component.text(here.name, here.color)));
                l.add(Component.text("Boss ", NamedTextColor.GRAY).append(Component.text(boxBosses.sidebar(here), boxBosses.alive(here) != null ? NamedTextColor.RED : NamedTextColor.GOLD)));
            }
            l.add(Component.text("Event ", NamedTextColor.GRAY).append(Component.text(events.sidebar(), events.event != null ? events.event.color : NamedTextColor.WHITE)));
            l.add(Component.text("Golem ", NamedTextColor.GRAY).append(Component.text(golemLine, golem.alive() ? NamedTextColor.RED : NamedTextColor.GOLD)));
            l.add(Component.text("Storm ", NamedTextColor.GRAY).append(Component.text(storm.sidebar(), storm.alive() ? NamedTextColor.DARK_PURPLE : NamedTextColor.LIGHT_PURPLE)));
            long now = System.currentTimeMillis();
            if (now < p.moneyBoostUntil) l.add(Component.text("⚡ 2x money ", NamedTextColor.GREEN).append(Component.text(Events.mins(p.moneyBoostUntil), NamedTextColor.WHITE)));
            if (now < p.tokenBoostUntil) l.add(Component.text("⚡ 2x tokens ", NamedTextColor.AQUA).append(Component.text(Events.mins(p.tokenBoostUntil), NamedTextColor.WHITE)));
            if (p.pvp) l.add(Component.text("PvP ON ⚔", NamedTextColor.RED));
            l.add(Component.text("   "));
            if (quests.dailyReady(p)) l.add(Component.text("🎁 Daily reward: /daily", NamedTextColor.GOLD));
            l.add(Component.text("Online ", NamedTextColor.GRAY).append(Component.text(Bukkit.getOnlinePlayers().size(), NamedTextColor.WHITE)));
            Component[] lines = l.toArray(new Component[0]);
            for (int i = lines.length; i < 16; i++) {
                var gone = o.getScore("l" + i);
                if (gone.isScoreSet()) gone.resetScore();
            }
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
        if (name.equals("dungeon") && !(sender instanceof Player)) return dungeon.command(sender, args);
        if (name.equals("genbank") && !(sender instanceof Player)) return bank.command(sender, args);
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
            case "clones" -> clones.menu(pl);
            case "powers" -> menus.powers(pl);
            case "garage" -> menus.garage(pl);
            case "pvp" -> pvpCommand(pl, args);
            case "storm" -> {
                String sub = args.length > 0 ? args[0].toLowerCase() : "";
                if (sub.equals("fight") || sub.equals("join")) storm.enlist(pl, true);
                else if (sub.equals("leave") || sub.equals("peace")) storm.leave(pl);
                else pl.sendMessage(Component.text(storm.fighting(pl) ? "You're fighting the Wither Storm. /storm leave to step out."
                        : "You're not fighting the Wither Storm, so it leaves you alone. Hit it or /storm fight to join.", NamedTextColor.LIGHT_PURPLE));
            }
            case "stormtop" -> {
                pl.sendMessage(Component.text("Wither Storm Slayers", NamedTextColor.DARK_PURPLE, TextDecoration.BOLD));
                int i = 1;
                for (Profile o : profiles.stormTop(10))
                    pl.sendMessage(Component.text("#" + i++ + " " + o.name + " ", NamedTextColor.LIGHT_PURPLE).append(Component.text(o.stormKills + " slain", NamedTextColor.GOLD))
                            .append(Component.text(" • " + Econ.num(o.stormDamage) + " damage", NamedTextColor.GRAY)));
                if (i == 1) pl.sendMessage(Component.text("Nobody has beaten the Wither Storm yet.", NamedTextColor.GRAY));
                pl.sendMessage(Component.text("You: " + p.stormKills + " slain, " + Econ.num(p.stormDamage) + " damage", NamedTextColor.WHITE));
            }
            case "genbank" -> {
                return bank.command(sender, args);
            }
            case "dungeon" -> {
                return dungeon.command(sender, args);
            }
            case "cosmetics" -> menus.cosmetics(pl, null);
            case "daily" -> quests.dailyMenu(pl);
            case "quests" -> quests.questMenu(pl);
            case "enchants" -> enchants.menu(pl);
            case "rebirth" -> enchants.rebirthMenu(pl);
            case "pets" -> pets.menu(pl);
            case "boosters" -> menus.boosters(pl);
            case "thanks" -> events.thanks(pl);
            case "travel" -> menus.travel(pl);
            case "boxes" -> realms.command(pl, args);
            case "settings" -> menus.settings(pl);
            case "storage" -> storage.command(pl, args);
            case "elytra" -> elytras.command(pl, args);
            case "tokens" -> pl.sendMessage(Component.text("You have " + Enchants.tokens(p.tokens) + " tokens. Spend them in /enchants and the Token Shop.", NamedTextColor.AQUA));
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

    @Override
    public java.util.List<String> onTabComplete(CommandSender sender, Command cmd, String label, String[] args) {
        if (cmd.getName().equals("boxes") && args.length == 1) return realms.names(args[0]);
        return super.onTabComplete(sender, cmd, label, args);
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
            s.sendMessage("/boxadmin give <player> <amount> | setrank <player> <rank> | orbs <player> <n> | power <player> <power> | tokens <player> <n> | eggs <player> <n> "
                    + "| booster <player> <money|tokens|global> <n> | rebirths <player> <n> | event <money_rush|token_storm|key_all|lucky_mine> | drop [player] | guide <player> <step|-1> "
                    + "| golem | storm | resetmines | rebuild | reload | save | bots <on|off|count <n>|list|clear> | boxboss <box> | realm <box> <tp|rebuild> "
                    + "| oporbs <player> <cosmic|godly|omega> <n>");
            return true;
        }
        switch (a[0].toLowerCase()) {
            case "bots" -> {
                String sub = a.length > 1 ? a[1].toLowerCase() : "";
                switch (sub) {
                    case "on", "off" -> {
                        bots.setEnabled(sub.equals("on"));
                        s.sendMessage("Bots are " + (bots.enabled() ? "ON" : "OFF (all removed)") + ".");
                    }
                    case "count" -> {
                        if (a.length < 3) {
                            s.sendMessage("/boxadmin bots count <0-8>  (now " + bots.perBox() + " a box, +1 in Box 1)");
                            return true;
                        }
                        bots.setPerBox((int) parse(a[2]));
                        s.sendMessage("Bots per box: " + bots.perBox() + " (+1 in Box 1). They respawn at the new count.");
                    }
                    case "clear" -> {
                        bots.clear();
                        s.sendMessage("Removed every bot (they come back while bots are on).");
                    }
                    case "list" -> {
                        List<String> l = bots.describe();
                        s.sendMessage("Bots: " + (bots.enabled() ? "ON" : "OFF") + ", " + bots.perBox() + " a box, " + bots.count() + " out now");
                        for (String line : l) s.sendMessage(" - " + line);
                    }
                    default -> s.sendMessage("/boxadmin bots <on|off|count <n>|list|clear>  (now " + (bots.enabled() ? "ON" : "OFF") + ")");
                }
            }
            case "boxboss" -> {
                int t = a.length > 1 ? (int) parse(a[1]) : -1;
                if (t < 2 || t > Realms.tiers()) {
                    s.sendMessage("/boxadmin boxboss <2-" + Realms.tiers() + ">  (2 = Frostpeak; the box must be awake: someone in it)");
                    return true;
                }
                Realms.Realm r = realms.get(t);
                if (!r.active) {
                    s.sendMessage(r.name + " is asleep (nobody in it) - go there first.");
                    return true;
                }
                boxBosses.spawnNow(r);
                s.sendMessage("Spawned the " + boxBosses.bossName(r) + " in " + r.name + ".");
            }
            case "realm" -> {
                int t = a.length > 2 ? (int) parse(a[1]) : -1;
                if (t < 1 || t > Realms.tiers()) {
                    s.sendMessage("/boxadmin realm <1-" + Realms.tiers() + "> <tp|rebuild>");
                    return true;
                }
                Realms.Realm r = realms.get(t);
                if (a[2].equalsIgnoreCase("rebuild")) {
                    if (r.def == null) {
                        s.sendMessage("Only boxes 3-" + Realms.tiers() + " can be rebuilt here.");
                        return true;
                    }
                    realms.rebuild(r);
                    s.sendMessage("Rebuilding " + r.name + " in the background.");
                } else if (s instanceof Player pl) {
                    if (r.spawn == null || !realms.ready(r)) s.sendMessage(r.name + " isn't built yet.");
                    else pl.teleport(r.spawn);
                } else s.sendMessage("Players only.");
            }
            case "oporbs" -> {
                Profile p = a.length > 3 ? profiles.byName(a[1]) : null;
                Power.Rarity r = a.length > 3 ? switch (a[2].toLowerCase()) {
                    case "cosmic" -> Power.Rarity.COSMIC;
                    case "godly" -> Power.Rarity.GODLY;
                    case "omega" -> Power.Rarity.OMEGA;
                    default -> null;
                } : null;
                if (p == null || r == null) {
                    s.sendMessage("/boxadmin oporbs <player> <cosmic|godly|omega> <n>");
                    return true;
                }
                p.addOpOrb(r, (int) parse(a[3]));
                s.sendMessage(p.name + " has " + p.opOrbs(r) + " " + r.label + " Orbs");
            }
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
            case "orbs" -> {
                Profile p = a.length > 2 ? profiles.byName(a[1]) : null;
                if (p == null) {
                    s.sendMessage("Unknown player.");
                    return true;
                }
                p.orbs += (int) parse(a[2]);
                s.sendMessage(p.name + " has " + p.orbs + " Power Orbs");
            }
            case "power" -> {
                Profile p = a.length > 2 ? profiles.byName(a[1]) : null;
                Power pw = a.length > 2 ? Power.byId(a[2].toUpperCase()) : null;
                if (p == null || pw == null) {
                    s.sendMessage("/boxadmin power <player> <" + java.util.Arrays.toString(Power.values()) + ">");
                    return true;
                }
                p.powers.putIfAbsent(pw.name(), 1);
                Player pl = Bukkit.getPlayer(p.id);
                if (pl != null) {
                    powers.equip(pl, pw.name());
                    powers.resetCooldowns(pl);
                } else p.power = pw.name();
                s.sendMessage(p.name + " now has " + pw.label);
            }
            case "tokens", "eggs", "rebirths", "guide" -> {
                Profile p = a.length > 2 ? profiles.byName(a[1]) : null;
                if (p == null) {
                    s.sendMessage("Unknown player.");
                    return true;
                }
                int n = (int) parse(a[2]);
                switch (a[0].toLowerCase()) {
                    case "tokens" -> events.addTokens(p, n);
                    case "eggs" -> p.petEggs += n;
                    case "rebirths" -> p.rebirths = Math.max(0, n);
                    default -> quests.startGuide(p, n);
                }
                Player pl = Bukkit.getPlayer(p.id);
                if (pl != null) {
                    givePickaxe(pl);
                    listName(pl);
                }
                s.sendMessage(p.name + ": " + Enchants.tokens(p.tokens) + " tokens, " + p.petEggs + " pet eggs, " + p.rebirths + " rebirths, guide step " + p.guide);
            }
            case "booster" -> {
                Profile p = a.length > 3 ? profiles.byName(a[1]) : null;
                if (p == null || !List.of("money", "tokens", "global").contains(a[2])) {
                    s.sendMessage("/boxadmin booster <player> <money|tokens|global> <n>");
                    return true;
                }
                events.giveBooster(p, a[2], (int) parse(a[3]));
                s.sendMessage(p.name + " has " + p.boosters(a[2]) + " " + a[2] + " boosters");
            }
            case "drop" -> {
                Player at = a.length > 1 ? Bukkit.getPlayerExact(a[1]) : s instanceof Player sp ? sp : null;
                if (at == null) {
                    s.sendMessage("/boxadmin drop <player> - a supply drop next to them");
                    return true;
                }
                drops.start(at.getLocation().clone().add(3, 0, 0));
                s.sendMessage("Supply drop on its way to " + at.getName() + ".");
            }
            case "event" -> {
                try {
                    events.start(Events.Kind.valueOf(a.length > 1 ? a[1].toUpperCase() : "MONEY_RUSH"));
                    s.sendMessage("Event started.");
                } catch (IllegalArgumentException e) {
                    s.sendMessage("/boxadmin event <money_rush|token_storm|key_all|lucky_mine>");
                }
            }
            case "storm" -> {
                storm.spawnNow();
                s.sendMessage("The Wither Storm has risen.");
            }
            case "golem" -> {
                golem.spawnNow();
                s.sendMessage("The Ore Golem is awake.");
            }
            case "resetmines" -> {
                for (Mines.Mine m : mines.list) mines.refill(world, m, true);
                s.sendMessage("Mines refilled.");
            }
            case "rebuild" -> {
                spawn.clear(world);
                spawn.build(world, false);
                train.build(world, false);
                mines.buildAll(world);
                for (Player pl : Bukkit.getOnlinePlayers()) plots.ownerOnline(world, profiles.get(pl));
                s.sendMessage("Spawn, mines and plot entities rebuilt.");
            }
            case "webstats" -> {
                s.sendMessage(webStats.status());
                webStats.push(s);
            }
            case "reload" -> {
                reloadConfig();
                econ.load(getConfig());
                webStats.start();
                s.sendMessage("Config reloaded.");
            }
            case "save" -> {
                saveAll();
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
