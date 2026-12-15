package net.moddedrealms.box;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Color;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.damage.DamageSource;
import org.bukkit.damage.DamageType;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Mannequin;
import org.bukkit.entity.Player;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.LeatherArmorMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.util.Vector;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Bots: fake players (clearly labelled [BOT], never in the player list) that live in every box while someone is there.
 * They mine, wander, chat, rank up, join boss fights, fight back when hit (and the ⚔ ones go for PvP players), and
 * sell things to players who right-click them. Admins turn them off with /boxadmin bots off.
 */
final class Bots {

    static final String[] NAMES = {"Pixel_Rogue", "MineMaster99", "xXDiggerXx", "CobbleKing", "LuckyLava", "NotchFanBoy", "SkyHopper",
            "BlockBuster7", "Creeperz", "DiamondDan", "EmeraldEmma", "GoldRush22", "IronFist", "RedstoneRay", "TNT_Toby", "QuartzQueen",
            "ObbyOllie", "NetherNate", "EnderEllie", "SnowySam", "FrostyFin", "CrystalCat", "ShroomSteve", "CopperCody", "BlossomBea",
            "EchoEli", "VoidWalker", "DragonDrew", "AstroAva", "OmegaOwen", "PickaxePete", "GenGrinder", "BoxLegend", "RankRacer",
            "OreOracle", "CloneArmy", "BossSlayer", "HeartHunter", "MiningMia", "TurboTom", "CubeCrusher", "PrismPaige", "ZapZoe",
            "BlazeBen", "ToastyTim", "NovaNoah", "LavaLuna", "ChunkChad", "StoneStella", "LootLeo"};
    static final String[] SKINS = {"steve", "alex", "ari", "efe", "kai", "makena", "noor", "sunny", "zuri"};

    enum Kind {MINER, FIGHTER, TRADER}

    enum Offer {
        ORB("Power Orb", Material.ENDER_EYE), KEY("Crate Key", Material.TRIAL_KEY), BOOSTER("2x Money Booster", Material.EXPERIENCE_BOTTLE),
        EGG("Pet Egg", Material.SNIFFER_EGG), OP_ORB("OP Orb", Material.HEART_OF_THE_SEA);
        final String label;
        final Material icon;

        Offer(String label, Material icon) {
            this.label = label;
            this.icon = icon;
        }
    }

    static final class Deal {
        final Offer offer;
        final double factor; // price against the shop price: 0.7 is a bargain, 1.3 a rip-off
        int stock;

        Deal(Offer offer, double factor, int stock) {
            this.offer = offer;
            this.factor = factor;
            this.stock = stock;
        }
    }

    static final class Bot {
        final int realm;
        final String name, skin;
        final Kind kind;
        int rank;
        Mannequin body;
        double hp, max;
        final CloneNav.Body nav = new CloneNav.Body();
        String mode = "wander";
        Location goal;
        Block mining;
        LivingEntity target;
        UUID lastHitBy;
        long angryUntil, deadUntil, nextThink, nextRankUp;
        int swing, stuck, frozen, idle;
        final List<Deal> deals = new ArrayList<>();

        Bot(int realm, String name, String skin, Kind kind, int rank) {
            this.realm = realm;
            this.name = name;
            this.skin = skin;
            this.kind = kind;
            this.rank = rank;
        }
    }

    private final BoxPlugin plugin;
    private final Map<Integer, List<Bot>> byRealm = new HashMap<>();
    private final Map<UUID, Bot> byBody = new HashMap<>();
    private final Map<Integer, Long> nextChat = new HashMap<>();
    private boolean enabled;
    private int perBox;
    private final File file;
    private long tick;

    Bots(BoxPlugin plugin) {
        this.plugin = plugin;
        file = new File(plugin.getDataFolder(), "bots.yml");
        YamlConfiguration y = YamlConfiguration.loadConfiguration(file);
        enabled = y.getBoolean("enabled", plugin.getConfig().getBoolean("bots.enabled", true));
        perBox = y.getInt("per-box", plugin.getConfig().getInt("bots.per-box", 3));
    }

    private void save() {
        YamlConfiguration y = new YamlConfiguration();
        y.set("enabled", enabled);
        y.set("per-box", perBox);
        try {
            y.save(file);
        } catch (IOException e) {
            plugin.getLogger().warning("Couldn't save bots.yml: " + e.getMessage());
        }
    }

    boolean enabled() {
        return enabled;
    }

    int perBox() {
        return perBox;
    }

    void setEnabled(boolean on) {
        enabled = on;
        save();
        if (!on) clear();
    }

    void setPerBox(int n) {
        perBox = Math.max(0, Math.min(8, n));
        save();
        clear(); // they come back at the new count
    }

    boolean is(Entity e) {
        return e instanceof Mannequin && "bot".equals(e.getPersistentDataContainer().get(plugin.tag, PersistentDataType.STRING));
    }

    Bot of(Entity e) {
        return e == null ? null : byBody.get(e.getUniqueId());
    }

    /** Is this bot in a fight with `p` (so their clones may join in)? */
    boolean fightingOwner(Entity e, Player p) {
        Bot b = of(e);
        return b != null && (b.target == p || (p.getUniqueId().equals(b.lastHitBy) && System.currentTimeMillis() < b.angryUntil));
    }

    int count() {
        int n = 0;
        for (List<Bot> l : byRealm.values()) for (Bot b : l) if (b.body != null && b.body.isValid()) n++;
        return n;
    }

    List<String> describe() {
        List<String> out = new ArrayList<>();
        for (Map.Entry<Integer, List<Bot>> en : byRealm.entrySet())
            for (Bot b : en.getValue())
                out.add(Realms.tierName(en.getKey()) + ": " + b.name + " (rank " + b.rank + ", " + b.kind.name().toLowerCase() + ", "
                        + (b.body != null && b.body.isValid() ? b.mode + ", " + (int) b.hp + "/" + (int) b.max + " hp at " + b.body.getLocation().getBlockX() + " "
                                + b.body.getLocation().getBlockY() + " " + b.body.getLocation().getBlockZ() : "respawning") + ")");
        return out;
    }

    // ---------------------------------------------------------------- spawning

    /** Every second: fill the awake boxes with bots (and put the dead back after a while). */
    void second() {
        if (!enabled || plugin.world == null) return;
        long now = System.currentTimeMillis();
        for (Realms.Realm r : plugin.realms.all) {
            if (!r.active || !plugin.realms.ready(r) || r.spawn == null) continue;
            List<Bot> list = byRealm.computeIfAbsent(r.tier, k -> new ArrayList<>());
            int want = r.tier == 1 ? perBox + 1 : perBox;
            while (list.size() < want) list.add(create(r, list));
            for (Bot b : list) {
                if (b.body != null && !b.body.isValid()) { // unloaded or killed by something else
                    byBody.remove(b.body.getUniqueId());
                    b.body = null;
                    if (b.deadUntil == 0) b.deadUntil = now + 30_000;
                }
                if (b.body == null && now >= b.deadUntil) spawn(r, b);
                if (b.body != null && now >= b.nextRankUp) {
                    b.nextRankUp = now + ThreadLocalRandom.current().nextLong(6, 14) * 60_000L;
                    if (b.rank < cap(r.tier) && ThreadLocalRandom.current().nextInt(3) == 0) {
                        b.rank++;
                        describe(b);
                        say(r, b, ThreadLocalRandom.current().nextBoolean() ? "just ranked up to " + b.rank + "!" : "rank " + b.rank + " lets go");
                    }
                }
            }
            chatter(r, now);
        }
    }

    private static int floorRank(int tier) {
        return Realms.tierRank(tier);
    }

    private static int cap(int tier) {
        return tier < Realms.tiers() ? Math.max(floorRank(tier), Realms.tierRank(tier + 1) - 1) : Realms.MAX_RANK;
    }

    private Bot create(Realms.Realm r, List<Bot> list) {
        ThreadLocalRandom rnd = ThreadLocalRandom.current();
        Set<String> used = new HashSet<>();
        for (List<Bot> l : byRealm.values()) for (Bot b : l) used.add(b.name);
        String name;
        do name = NAMES[rnd.nextInt(NAMES.length)] + (rnd.nextInt(4) == 0 ? rnd.nextInt(10, 99) : "");
        while (used.contains(name));
        Kind kind = list.isEmpty() ? Kind.MINER : list.size() == 1 ? Kind.TRADER : list.size() == 2 ? Kind.FIGHTER : Kind.values()[rnd.nextInt(3)];
        int lo = floorRank(r.tier), hi = cap(r.tier);
        Bot b = new Bot(r.tier, name, SKINS[rnd.nextInt(SKINS.length)], kind, lo + rnd.nextInt(Math.max(1, (hi - lo) / 2 + 1)));
        b.nextRankUp = System.currentTimeMillis() + rnd.nextLong(3, 10) * 60_000L;
        return b;
    }

    private void spawn(Realms.Realm r, Bot b) {
        ThreadLocalRandom rnd = ThreadLocalRandom.current();
        Location at = null;
        for (int i = 0; i < 6 && at == null; i++) {
            Location l = plugin.realms.randomSpot(r, rnd);
            if (l.getWorld().isChunkLoaded(l.getBlockX() >> 4, l.getBlockZ() >> 4)) at = CloneNav.standNear(l, 4);
        }
        if (at == null) at = CloneNav.standNear(r.spawn, 4);
        if (at == null) return;
        b.max = 20 + r.tier * 14 + b.rank * 0.1;
        b.hp = b.max;
        b.mode = "wander";
        b.goal = null;
        b.mining = null;
        b.target = null;
        b.lastHitBy = null;
        b.angryUntil = 0;
        b.deadUntil = 0;
        b.frozen = 0;
        b.stuck = 0;
        b.nav.vy = 0;
        b.deals.clear();
        deals(r, b);
        Location spot = at;
        b.body = plugin.world.spawn(spot, Mannequin.class, m -> {
            m.setPersistent(false);
            m.getPersistentDataContainer().set(plugin.tag, PersistentDataType.STRING, "bot");
            m.setProfile(Spawn.profile(b.name, b.skin));
            m.setCustomNameVisible(true);
            m.setInvulnerable(false);
            m.setImmovable(true);
            m.setGravity(false);
            m.setSilent(true);
            dress(m, r.tier);
        });
        describe(b);
        byBody.put(b.body.getUniqueId(), b);
        plugin.world.spawnParticle(Particle.CLOUD, spot.clone().add(0, 1, 0), 10, 0.3, 0.6, 0.3, 0.02);
    }

    private void dress(Mannequin m, int tier) {
        Material[] set = tier >= 12 ? new Material[]{Material.NETHERITE_CHESTPLATE, Material.NETHERITE_LEGGINGS, Material.NETHERITE_BOOTS}
                : tier >= 7 ? new Material[]{Material.DIAMOND_CHESTPLATE, Material.DIAMOND_LEGGINGS, Material.DIAMOND_BOOTS}
                : tier >= 3 ? new Material[]{Material.IRON_CHESTPLATE, null, Material.IRON_BOOTS}
                : new Material[]{Material.LEATHER_CHESTPLATE, null, null};
        EquipmentSlot[] slots = {EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET};
        for (int i = 0; i < 3; i++) {
            if (set[i] == null) continue;
            ItemStack it = new ItemStack(set[i]);
            if (it.getItemMeta() instanceof LeatherArmorMeta lm) {
                lm.setColor(Color.fromRGB(ThreadLocalRandom.current().nextInt(0xFFFFFF)));
                it.setItemMeta(lm);
            }
            m.getEquipment().setItem(slots[i], it);
        }
        m.getEquipment().setItem(EquipmentSlot.HAND, new ItemStack(pick(tier)));
    }

    private static Material pick(int tier) {
        return tier >= 10 ? Material.NETHERITE_PICKAXE : tier >= 5 ? Material.DIAMOND_PICKAXE : tier >= 2 ? Material.IRON_PICKAXE : Material.STONE_PICKAXE;
    }

    private static Material sword(int tier) {
        return tier >= 10 ? Material.NETHERITE_SWORD : tier >= 5 ? Material.DIAMOND_SWORD : Material.IRON_SWORD;
    }

    private void describe(Bot b) {
        if (b.body == null) return;
        Realms.Realm r = plugin.realms.get(b.realm);
        b.body.customName(Component.text("[BOT] ", NamedTextColor.DARK_GRAY).append(Component.text(b.name, r.color))
                .append(Component.text(b.kind == Kind.FIGHTER ? " ⚔" : b.kind == Kind.TRADER ? " $" : "", b.kind == Kind.FIGHTER ? NamedTextColor.RED : NamedTextColor.GREEN)));
        b.body.setDescription(Component.text("Rank " + b.rank + "  ", NamedTextColor.YELLOW)
                .append(Component.text((int) Math.ceil(b.hp) + "❤", NamedTextColor.RED))
                .append(Component.text(b.kind == Kind.TRADER ? "  right-click to trade" : "", NamedTextColor.GRAY)));
    }

    /** Removes every bot (admin off, plugin stop). They come back on their own while bots are on. */
    void clear() {
        for (List<Bot> l : byRealm.values()) for (Bot b : l) if (b.body != null) b.body.remove();
        byRealm.clear();
        byBody.clear();
    }

    /** A box fell asleep: its bots go too. */
    void sleep(Realms.Realm r) {
        List<Bot> l = byRealm.remove(r.tier);
        if (l == null) return;
        for (Bot b : l) if (b.body != null) {
            byBody.remove(b.body.getUniqueId());
            b.body.remove();
        }
    }

    // ---------------------------------------------------------------- thinking

    void tick() {
        tick++;
        if (byBody.isEmpty()) return;
        long now = System.currentTimeMillis();
        for (List<Bot> l : byRealm.values())
            for (Bot b : l) {
                if (b.body == null || !b.body.isValid()) continue;
                if (b.frozen > 0) {
                    b.frozen--;
                    continue;
                }
                b.swing++;
                Realms.Realm r = plugin.realms.get(b.realm);
                if (now >= b.nextThink) think(r, b, now);
                move(r, b);
                act(r, b);
            }
    }

    private void think(Realms.Realm r, Bot b, long now) {
        ThreadLocalRandom rnd = ThreadLocalRandom.current();
        b.nextThink = now + 1000 + rnd.nextInt(1000);
        // a fight first: whoever hit it, a PvP player near a fighter, or the box boss
        if (b.target != null && (!b.target.isValid() || b.target.getWorld() != plugin.world || !foe(r, b, b.target)
                || b.target.getLocation().distanceSquared(b.body.getLocation()) > 40 * 40)) b.target = null;
        if (b.target == null && b.lastHitBy != null && now < b.angryUntil) {
            Player p = plugin.getServer().getPlayer(b.lastHitBy);
            if (p != null && foe(r, b, p)) b.target = p;
        }
        if (b.target == null && b.kind == Kind.FIGHTER && rnd.nextInt(3) == 0)
            for (Player p : plugin.realms.players(r))
                if (plugin.profiles.get(p).pvp && foe(r, b, p) && p.getLocation().distanceSquared(b.body.getLocation()) < 18 * 18) {
                    b.target = p;
                    say(r, b, rnd.nextBoolean() ? p.getName() + " 1v1 me" : "you're in pvp " + p.getName() + ", here I come");
                    break;
                }
        LivingEntity boss = plugin.boxBosses.alive(r);
        if (b.target == null && boss != null && b.kind != Kind.TRADER && b.hp > b.max * 0.3) {
            b.target = boss;
            if (rnd.nextInt(4) == 0) say(r, b, rnd.nextBoolean() ? "BOSS! everyone help" : "let's take down the " + plugin.boxBosses.bossName(r));
        }
        if (b.target != null) {
            b.mode = "fight";
            b.mining = null;
            hold(b, sword(r.tier));
            return;
        }
        if (b.hp < b.max) b.hp = Math.min(b.max, b.hp + b.max * 0.05);
        if (b.mode.equals("fight")) {
            b.mode = "wander";
            b.goal = null;
            describe(b);
        }
        if (b.mode.equals("mine") && b.mining != null && b.stuck < 40 && rnd.nextInt(40) != 0) return;
        if (b.mode.equals("wander") && b.goal != null && b.stuck < 30 && rnd.nextInt(12) != 0) return;
        // what next: miners mostly mine, traders hang about near the plaza, everyone wanders sometimes
        int roll = rnd.nextInt(100);
        if (b.kind == Kind.TRADER ? roll < 25 : b.kind == Kind.FIGHTER ? roll < 55 : roll < 85) {
            Mines.Mine m = mine(r, b);
            if (m != null) {
                b.mining = top(m, b.body.getLocation());
                if (b.mining != null) {
                    b.mode = "mine";
                    b.goal = b.mining.getLocation().add(0.5, 1, 0.5);
                    b.stuck = 0;
                    hold(b, pick(r.tier));
                    return;
                }
            }
        }
        b.mode = "wander";
        b.mining = null;
        b.stuck = 0;
        if (b.kind == Kind.TRADER && r.plaza != null && rnd.nextBoolean()) {
            double a = rnd.nextDouble() * Math.PI * 2, d = r.plazaR + 2 + rnd.nextDouble() * 4;
            b.goal = r.plaza.clone().add(Math.sin(a) * d, 0, Math.cos(a) * d);
        } else if (rnd.nextInt(3) == 0) {
            b.goal = null; // stand about for a bit
            b.idle = 0;
        } else b.goal = plugin.realms.randomSpot(r, rnd);
    }

    /** Can this bot go for `t`? Players only in survival, out of the plaza, and only if they hit it or are in PvP. */
    private boolean foe(Realms.Realm r, Bot b, LivingEntity t) {
        if (plugin.boxBosses.is(t)) return plugin.realms.tierAt(t.getLocation()) == r.tier;
        if (!(t instanceof Player p)) return false;
        if (p.getGameMode() != GameMode.SURVIVAL || p.isDead() || r.inPlaza(p.getLocation()) || plugin.realms.tierOf(p) != r.tier) return false;
        if (plugin.medical.isDowned(p)) return false;
        boolean angry = p.getUniqueId().equals(b.lastHitBy) && System.currentTimeMillis() < b.angryUntil;
        return angry || (b.kind == Kind.FIGHTER && plugin.profiles.get(p).pvp);
    }

    private Mines.Mine mine(Realms.Realm r, Bot b) {
        List<Mines.Mine> ok = new ArrayList<>();
        for (Mines.Mine m : plugin.mines.list) {
            if (Mines.rankFor(m.n) > b.rank) continue;
            if (r.tier >= 3 ? m.realm != r.tier : (m.realm != 0 || plugin.realms.tierAt(new Location(plugin.world, m.cx, m.y, m.cz)) != r.tier)) continue;
            if (m.left < m.total() * 0.45) continue;
            ok.add(m);
        }
        if (ok.isEmpty()) return null;
        // the best mine it may use, now and then a lower one
        ok.sort((x, y) -> Integer.compare(y.n, x.n));
        return ok.get(ThreadLocalRandom.current().nextInt(4) == 0 ? ThreadLocalRandom.current().nextInt(ok.size()) : 0);
    }

    /** A block on top of the mine, near the side the bot is coming from. */
    private Block top(Mines.Mine m, Location from) {
        int h = m.size / 2;
        ThreadLocalRandom rnd = ThreadLocalRandom.current();
        for (int tries = 0; tries < 12; tries++) {
            int x = m.cx + rnd.nextInt(-h, h + 1), z = m.cz + rnd.nextInt(-h, h + 1);
            for (int y = m.y + m.height - 1; y >= m.y; y--) {
                Block bl = plugin.world.getBlockAt(x, y, z);
                if (!bl.getType().isAir()) {
                    if (m.isMineBlock(bl.getType())) return bl;
                    break;
                }
            }
        }
        return null;
    }

    private void hold(Bot b, Material m) {
        ItemStack in = b.body.getEquipment().getItem(EquipmentSlot.HAND);
        if (in.getType() != m) b.body.getEquipment().setItem(EquipmentSlot.HAND, new ItemStack(m));
    }

    // ---------------------------------------------------------------- moving

    private static final double SPEED = 0.2;

    private void move(Realms.Realm r, Bot b) {
        Location at = b.body.getLocation();
        Location goal = b.goal;
        double stop = 0.5;
        if (b.target != null && b.target.isValid()) {
            double half = b.target.getBoundingBox().getWidthX() / 2;
            if (plugin.boxBosses.is(b.target)) { // spread round the boss
                double a = (b.name.hashCode() & 7) * 0.8 + tick / 160.0, d = half + 2.2;
                goal = b.target.getLocation().add(Math.cos(a) * d, 0, Math.sin(a) * d);
                stop = 0.4;
            } else {
                goal = b.target.getLocation();
                stop = half + 1.4;
            }
        }
        if (goal == null || goal.getWorld() != at.getWorld()) {
            Location next = CloneNav.step(at, 0, 0, b.nav, 0);
            if (next.distanceSquared(at) > 1e-4) b.body.teleport(next);
            return;
        }
        Mines.Mine cube = b.mode.equals("mine") && b.mining != null ? plugin.mines.at(b.mining.getX(), b.mining.getY(), b.mining.getZ()) : null;
        if (cube != null && nextTo(cube, at, 1.5)) {
            climb(b, at, goal, cube);
            return;
        }
        double tx = goal.getX() - at.getX(), tz = goal.getZ() - at.getZ(), dist = Math.sqrt(tx * tx + tz * tz);
        double dx = 0, dz = 0;
        boolean far = dist > stop + 0.05;
        if (far) {
            double s = Math.min(SPEED * (b.mode.equals("fight") ? 1.25 : 1), dist - stop) / dist;
            dx = tx * s;
            dz = tz * s;
        }
        Location next = CloneNav.step(at, dx, dz, b.nav, 1.05);
        if (!r.inside(next) && r.tier >= 3) next = at.clone(); // never through a wall
        if (far) {
            double moved = Math.abs(next.getX() - at.getX()) + Math.abs(next.getZ() - at.getZ()) + Math.abs(next.getY() - at.getY());
            b.stuck = moved < 0.01 ? b.stuck + 1 : Math.max(0, b.stuck - 2);
            if (b.stuck > 60) { // wedged: give up on that goal
                b.goal = null;
                b.mining = null;
                b.mode = "wander";
                b.nextThink = 0;
                b.stuck = 0;
            }
        } else if (b.mode.equals("wander")) b.goal = null;
        Location look = b.target != null && b.target.isValid() ? b.target.getEyeLocation()
                : (dx != 0 || dz != 0) ? next.clone().add(dx * 10, 1.6, dz * 10) : goal.clone().add(0, 1.6, 0);
        Vector face = look.toVector().subtract(next.toVector().add(new Vector(0, 1.6, 0)));
        if (face.lengthSquared() > 0.01) next.setDirection(face);
        else next.setDirection(at.getDirection());
        b.body.teleport(next);
    }

    private static boolean nextTo(Mines.Mine m, Location l, double margin) {
        double h = m.size / 2.0 + margin;
        return Math.abs(l.getX() - (m.cx + 0.5)) <= h && Math.abs(l.getZ() - (m.cz + 0.5)) <= h && l.getY() >= m.y - 2 && l.getY() <= m.y + m.height + 2;
    }

    /** On or against a mine: climbs up its face and walks on top, stepping down into the holes it digs (like the clones). */
    private void climb(Bot b, Location at, Location goal, Mines.Mine m) {
        double tx = goal.getX() - at.getX(), tz = goal.getZ() - at.getZ(), len = Math.sqrt(tx * tx + tz * tz);
        double x = at.getX(), z = at.getZ();
        if (len > 0.15 && len > 1e-3) {
            double s = Math.min(SPEED, len - 0.15) / len;
            x += tx * s;
            z += tz * s;
        }
        World w = at.getWorld();
        double top = CloneNav.floor(w, x, m.y + m.height + 1.5, z, m.height + 4);
        if (Double.isNaN(top)) top = at.getY();
        if (!CloneNav.free(w, x, top, z)) {
            x = at.getX();
            z = at.getZ();
            top = at.getY();
        }
        double y;
        if (top - at.getY() > 1.05) {
            x = at.getX();
            z = at.getZ();
            y = at.getY() + 0.5;
        } else y = Math.max(top, at.getY() + Math.max(-0.5, top - at.getY()));
        boolean moved = x != at.getX() || z != at.getZ() || y != at.getY();
        boolean reach = b.mining != null && b.mining.getLocation().add(0.5, 0.5, 0.5).distanceSquared(at.clone().add(0, 1.6, 0)) <= 4.5 * 4.5;
        b.stuck = moved || reach ? 0 : b.stuck + 1;
        b.nav.vy = 0;
        b.nav.onGround = true;
        Location next = at.clone();
        next.set(x, y, z);
        Vector face = (b.mining != null ? b.mining.getLocation().add(0.5, 0.5, 0.5) : goal).toVector().subtract(next.toVector().add(new Vector(0, 1.6, 0)));
        if (face.lengthSquared() > 0.01) next.setDirection(face);
        b.body.teleport(next);
    }

    // ---------------------------------------------------------------- mining and fighting

    private void act(Realms.Realm r, Bot b) {
        if (b.mode.equals("fight") && b.target != null && b.target.isValid()) {
            LivingEntity t = b.target;
            if (b.swing < 16) return;
            if (gap(b, t) > (plugin.boxBosses.is(t) ? 3.2 : 2.9)) return;
            b.swing = 0;
            b.body.swingMainHand();
            double dmg = 1.5 + r.tier * 0.25 + b.rank * 0.001;
            if (plugin.boxBosses.is(t)) plugin.boxBosses.botHit(t, dmg * (3 + r.tier * 0.6));
            else if (t instanceof Player p) {
                if (!foe(r, b, p)) {
                    b.target = null;
                    return;
                }
                p.damage(dmg, DamageSource.builder(DamageType.MOB_ATTACK).withDirectEntity(b.body).build());
                Vector kb = p.getLocation().toVector().subtract(b.body.getLocation().toVector()).setY(0);
                if (kb.lengthSquared() > 0.01) p.setVelocity(p.getVelocity().add(kb.normalize().multiply(0.35).setY(0.25)));
                if (p.isDead() || p.getHealth() <= 0) {
                    b.target = null;
                    b.angryUntil = 0;
                    say(r, b, ThreadLocalRandom.current().nextBoolean() ? "gg " + p.getName() : "ez");
                }
            }
            return;
        }
        if (!b.mode.equals("mine") || b.mining == null || b.swing < 22) return;
        if (b.mining.getLocation().add(0.5, 0.5, 0.5).distanceSquared(b.body.getEyeLocation()) > 4.5 * 4.5) return;
        b.swing = ThreadLocalRandom.current().nextInt(6);
        Mines.Mine m = plugin.mines.at(b.mining.getX(), b.mining.getY(), b.mining.getZ());
        Material type = b.mining.getType();
        if (m == null || !m.isMineBlock(type)) {
            b.mining = null;
            b.nextThink = 0;
            return;
        }
        b.body.swingMainHand();
        plugin.world.spawnParticle(Particle.BLOCK, b.mining.getLocation().add(0.5, 0.9, 0.5), 12, 0.3, 0.1, 0.3, type.createBlockData());
        plugin.world.playSound(b.mining.getLocation(), Sound.BLOCK_STONE_BREAK, 0.4f, 1.1f);
        b.mining.setType(Material.AIR, false);
        m.left--;
        Block below = b.mining.getRelative(0, -1, 0);
        b.mining = plugin.mines.at(below.getX(), below.getY(), below.getZ()) == m && m.isMineBlock(below.getType()) && ThreadLocalRandom.current().nextInt(3) > 0
                ? below : top(m, b.body.getLocation());
        if (b.mining != null) b.goal = b.mining.getLocation().add(0.5, 1, 0.5);
        else b.nextThink = 0;
    }

    private static double gap(Bot b, LivingEntity t) {
        var bb = t.getBoundingBox();
        Location a = b.body.getLocation();
        double dx = a.getX() - Math.max(bb.getMinX(), Math.min(bb.getMaxX(), a.getX()));
        double dz = a.getZ() - Math.max(bb.getMinZ(), Math.min(bb.getMaxZ(), a.getZ()));
        double dy = a.getY() - Math.max(bb.getMinY(), Math.min(bb.getMaxY(), a.getY()));
        return Math.sqrt(dx * dx + dz * dz + Math.max(0, Math.abs(dy) - 1) * Math.max(0, Math.abs(dy) - 1));
    }

    // ---------------------------------------------------------------- getting hurt

    /** A player (punch, power, gun) hit a bot. */
    void hit(Entity e, Player by, double amount) {
        Bot b = of(e);
        if (b == null || b.body == null) return;
        Realms.Realm r = plugin.realms.get(b.realm);
        if (r.inPlaza(b.body.getLocation()) || r.inPlaza(by.getLocation())) {
            by.sendActionBar(Component.text("No fighting in the plaza", NamedTextColor.YELLOW));
            return;
        }
        if (by.getGameMode() != GameMode.SURVIVAL && by.getGameMode() != GameMode.ADVENTURE) return;
        b.lastHitBy = by.getUniqueId();
        b.angryUntil = System.currentTimeMillis() + 20_000;
        if (b.target == null || !plugin.boxBosses.is(b.target) || b.hp < b.max * 0.5) {
            b.target = by;
            b.mode = "fight";
            b.mining = null;
            hold(b, sword(r.tier));
        }
        if (ThreadLocalRandom.current().nextInt(10) == 0)
            say(r, b, ThreadLocalRandom.current().nextBoolean() ? "hey! stop it " + by.getName() : "oh it's on now");
        hurt(e, amount, by);
    }

    /** Anything hurts a bot (bosses send null). */
    void hurt(Entity e, double amount, Player by) {
        Bot b = of(e);
        if (b == null || b.body == null || amount <= 0) return;
        b.hp -= amount;
        b.body.playHurtAnimation(0);
        plugin.world.playSound(b.body.getLocation(), Sound.ENTITY_PLAYER_HURT, 0.7f, 1);
        if (b.hp > 0) {
            describe(b);
            return;
        }
        die(b, by != null ? by : b.lastHitBy != null && System.currentTimeMillis() < b.angryUntil ? plugin.getServer().getPlayer(b.lastHitBy) : null);
    }

    void freeze(Entity e, int ticks) {
        Bot b = of(e);
        if (b != null) b.frozen = Math.max(b.frozen, ticks);
    }

    private void die(Bot b, Player killer) {
        Realms.Realm r = plugin.realms.get(b.realm);
        Location at = b.body.getLocation();
        plugin.world.spawnParticle(Particle.POOF, at.clone().add(0, 1, 0), 20, 0.3, 0.6, 0.3, 0.05);
        plugin.world.playSound(at, Sound.ENTITY_PLAYER_DEATH, 0.8f, 1);
        byBody.remove(b.body.getUniqueId());
        b.body.remove();
        b.body = null;
        b.target = null;
        b.deadUntil = System.currentTimeMillis() + plugin.getConfig().getLong("bots.respawn-seconds", 30) * 1000L;
        Component msg = Component.text("☠ ", NamedTextColor.DARK_GRAY).append(Component.text("[BOT] " + b.name, r.color));
        if (killer != null && killer.isOnline()) {
            Profile pr = plugin.profiles.get(killer);
            Econ e = plugin.econ;
            double reward = e.rankCost(Math.min(e.maxRank, Math.max(pr.rank, b.rank) + 1)) * plugin.getConfig().getDouble("bots.kill-reward", 0.004) * (1 + r.tier * 0.1);
            pr.add(reward);
            pr.botKills++;
            killer.sendMessage(Component.text("You beat ", NamedTextColor.GRAY).append(Component.text("[BOT] " + b.name, r.color))
                    .append(Component.text(" +" + Econ.money(reward), NamedTextColor.GREEN)));
            killer.playSound(killer.getLocation(), Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 1, 1);
            msg = msg.append(Component.text(" was beaten by " + killer.getName(), NamedTextColor.GRAY));
        } else msg = msg.append(Component.text(" was knocked out", NamedTextColor.GRAY));
        for (Player p : plugin.realms.players(r)) p.sendMessage(msg);
    }

    // ---------------------------------------------------------------- chat

    private static final String[] IDLE = {"this box is so good", "anyone know when the boss spawns?", "need a few more ranks for the next box",
            "gg", "lol", "my clones are carrying me", "anyone selling power orbs?", "this mine pays so well", "brb", "who's got the best gen here?",
            "just got a legendary key", "/pvp on if you want a fight", "these vehicles are op", "how do you get omega orbs?", "mining time"};
    private static final String[] TRADER = {"selling orbs and keys, right-click me!", "cheap crate keys here", "trading, come see",
            "boosters for sale!", "got pet eggs if anyone wants one"};
    private static final String[] FIGHTER = {"anyone want to 1v1? /pvp on", "come fight me", "who's the strongest here?", "pvp anyone?"};

    private void chatter(Realms.Realm r, long now) {
        List<Bot> l = byRealm.get(r.tier);
        if (l == null || l.isEmpty() || plugin.realms.players(r).isEmpty()) return;
        long next = nextChat.getOrDefault(r.tier, 0L);
        if (now < next) return;
        ThreadLocalRandom rnd = ThreadLocalRandom.current();
        nextChat.put(r.tier, now + plugin.getConfig().getLong("bots.chat-seconds", 120) * 1000L / 2 + rnd.nextLong(plugin.getConfig().getLong("bots.chat-seconds", 120) * 1000L));
        if (next == 0) return; // not straight away
        Bot b = l.get(rnd.nextInt(l.size()));
        if (b.body == null) return;
        String[] pool = b.kind == Kind.TRADER ? TRADER : b.kind == Kind.FIGHTER && rnd.nextBoolean() ? FIGHTER : IDLE;
        String line = rnd.nextInt(6) == 0 && r.tier >= 3 ? r.name + " is my favourite box" : pool[rnd.nextInt(pool.length)];
        say(r, b, line);
    }

    private void say(Realms.Realm r, Bot b, String line) {
        Component c = Component.text("[BOT] ", NamedTextColor.DARK_GRAY).append(Component.text(b.name, r.color))
                .append(Component.text(": " + line, NamedTextColor.GRAY));
        for (Player p : plugin.realms.players(r)) p.sendMessage(c);
    }

    // ---------------------------------------------------------------- trading

    private void deals(Realms.Realm r, Bot b) {
        ThreadLocalRandom rnd = ThreadLocalRandom.current();
        List<Offer> pool = new ArrayList<>(List.of(Offer.ORB, Offer.KEY, Offer.BOOSTER, Offer.EGG));
        if (r.tier >= 5) pool.add(Offer.OP_ORB);
        java.util.Collections.shuffle(pool, new Random(rnd.nextLong()));
        int n = b.kind == Kind.TRADER ? pool.size() : 2;
        for (int i = 0; i < n && i < pool.size(); i++)
            b.deals.add(new Deal(pool.get(i), 0.7 + rnd.nextDouble() * (b.kind == Kind.TRADER ? 0.45 : 0.6), 1 + rnd.nextInt(b.kind == Kind.TRADER ? 4 : 2)));
    }

    private Power.Rarity keyRarity(int tier) {
        return tier >= 13 ? Power.Rarity.LEGENDARY : tier >= 8 ? Power.Rarity.EPIC : Power.Rarity.RARE;
    }

    private Power.Rarity opRarity(int tier) {
        return tier >= 15 ? Power.Rarity.OMEGA : tier >= 10 ? Power.Rarity.GODLY : Power.Rarity.COSMIC;
    }

    private double price(Profile p, Realms.Realm r, Deal d) {
        Econ e = plugin.econ;
        double rc = Math.max(1, e.rankCost(Math.min(e.maxRank, p.rank + 1)));
        double base = switch (d.offer) {
            case ORB -> Math.max(2500, rc * 0.35);
            case KEY -> rc * (keyRarity(r.tier) == Power.Rarity.LEGENDARY ? 3 : keyRarity(r.tier) == Power.Rarity.EPIC ? 1.2 : 0.5);
            case BOOSTER -> Math.max(2000, rc * 0.5);
            case EGG -> Math.max(3000, rc * 0.3);
            case OP_ORB -> rc * (opRarity(r.tier) == Power.Rarity.OMEGA ? 12 : opRarity(r.tier) == Power.Rarity.GODLY ? 5 : 2);
        };
        return Math.max(100, base * d.factor);
    }

    private String label(Realms.Realm r, Deal d) {
        return switch (d.offer) {
            case KEY -> keyRarity(r.tier).label + " Crate Key";
            case OP_ORB -> opRarity(r.tier).label + " Orb";
            default -> d.offer.label;
        };
    }

    /** Right-click on a bot: what it has for sale. */
    void open(Player pl, Entity e) {
        Bot b = of(e);
        if (b == null || b.body == null) return;
        Realms.Realm r = plugin.realms.get(b.realm);
        if (b.mode.equals("fight") && b.target == pl) {
            plugin.deny(pl, b.name + " is fighting you - no trades now");
            return;
        }
        Profile p = plugin.profiles.get(pl);
        Menus mm = plugin.menus;
        Menus.Menu m = mm.open(pl, 3, "[BOT] " + b.name + " - Trades");
        mm.set(m, 4, Menus.item(Material.PLAYER_HEAD, Menus.t("[BOT] " + b.name, r.color).decorate(TextDecoration.BOLD),
                List.of(Menus.t("A bot (not a real player) - Rank " + b.rank, NamedTextColor.GRAY),
                        Menus.t("Prices change every time it respawns", NamedTextColor.DARK_GRAY))), null);
        int[] slots = {11, 12, 13, 14, 15};
        int i = 0;
        for (Deal d : b.deals) {
            if (i >= slots.length) break;
            double cost = price(p, r, d);
            String tag = d.factor < 0.85 ? "Bargain!" : d.factor > 1.1 ? "Pricey" : "Fair price";
            NamedTextColor tc = d.factor < 0.85 ? NamedTextColor.GREEN : d.factor > 1.1 ? NamedTextColor.RED : NamedTextColor.YELLOW;
            ItemStack it = Menus.item(d.stock > 0 ? d.offer.icon : Material.BARRIER, Menus.t(label(r, d), d.offer == Offer.OP_ORB ? opRarity(r.tier).color : NamedTextColor.AQUA).decorate(TextDecoration.BOLD),
                    List.of(Menus.t(tag + " (" + Math.round(d.factor * 100) + "% of shop price)", tc), Menus.t(d.stock > 0 ? d.stock + " left" : "Sold out", NamedTextColor.GRAY), mm.price(p, cost)));
            mm.set(m, slots[i++], d.offer == Offer.OP_ORB ? Menus.glow(it, true) : it, c -> {
                if (d.stock <= 0 || b.body == null) {
                    plugin.deny(pl, "Sold out");
                    return;
                }
                if (!mm.buy(pl, p, cost)) return;
                d.stock--;
                give(pl, p, r, d);
                say(r, b, "thanks " + pl.getName() + "!");
                open(pl, e);
            });
        }
        mm.set(m, 22, Menus.item(Material.ARROW, Menus.t("Close", NamedTextColor.GRAY), List.of()), c -> pl.closeInventory());
        pl.openInventory(m.inv);
    }

    private void give(Player pl, Profile p, Realms.Realm r, Deal d) {
        switch (d.offer) {
            case ORB -> p.orbs++;
            case KEY -> pl.getInventory().addItem(plugin.crates.key(keyRarity(r.tier), 1));
            case BOOSTER -> plugin.events.giveBooster(p, "money", 1);
            case EGG -> p.petEggs++;
            case OP_ORB -> p.addOpOrb(opRarity(r.tier), 1);
        }
        pl.sendMessage(Component.text("Bought a " + label(r, d) + " from a bot.", NamedTextColor.GREEN));
    }
}
