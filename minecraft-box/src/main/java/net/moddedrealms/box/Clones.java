package net.moddedrealms.box;

import io.papermc.paper.datacomponent.item.ResolvableProfile;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Predicate;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.Tag;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Mannequin;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Monster;
import org.bukkit.entity.Player;
import org.bukkit.entity.Pose;
import org.bukkit.entity.Projectile;
import org.bukkit.event.entity.EntityDamageEvent.DamageCause;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.util.BoundingBox;
import org.bukkit.util.Vector;

/**
 * Clones: copies of you, with your skin and name. They follow you in the formation you pick, mine the cube you're
 * standing by (paying you half of what you'd get), and fight with you: the Ore Golem, the Wither Storm (once you've
 * joined that fight), bank guards when you're the robber, anything that goes for you or them, dungeon and Rift mobs
 * and bosses, and other players and their clones in the Battle Pit.
 *
 * <p>They walk round walls (they bump into blocks like a player and find a way round), and they can be hurt: mobs
 * and bosses go for them too. A clone that's knocked out comes back after 20 seconds, and you feel it (you lose two
 * hearts, though it never takes you below half a heart). In the dungeon they follow TrenchWar's medical rules: hits
 * land on a body part and bleed, arm and leg wounds slow them or stop them fighting, and at no health they go down
 * instead, to be patched up with a Field Dressing or Surgical Kit before they bleed out.
 *
 * <p>From /clones (or right-clicking your clone) you pick a formation for all of them, and for each one its job (fight
 * and mine, fight only, mine only, bodyguard, or stay here) and whether it pulls back to you when it's low on health.
 * You can give each clone a weapon (a sword, axe, mace, trident, spear or gun) there or by sneaking and right-clicking
 * it. It keeps it until you take it back. Weapons and orders are saved with your profile.
 */
final class Clones {

    private static final boolean DEBUG = Boolean.getBoolean("box.debugclones");
    static final double SPEED = 0.24; // blocks a tick, a bit faster than walking so they keep up
    private static final int[] MENU_SLOTS = {10, 11, 12, 14, 15, 16, 19, 20, 21, 22, 23, 24, 25, 28, 29, 30, 31, 32, 33, 34,
            37, 38, 39, 40, 41, 42, 43, 9, 17, 18};
    private static final int KNOCKOUT_COST = 4; // health the owner loses when a clone is knocked out (2 hearts)

    enum Kind {
        NONE, SWORD, SPEAR, AXE, MACE, TRIDENT, GUN
    }

    /** What a clone does. */
    enum Job {
        ALL("Fight and mine", Material.IRON_PICKAXE, "Follows you, fights with you and mines the cube you're by"),
        FIGHT("Fight only", Material.IRON_SWORD, "Follows you and fights, never mines"),
        MINE("Mine only", Material.GOLDEN_PICKAXE, "Mines and follows, only hits back at what hits it"),
        GUARD("Bodyguard", Material.SHIELD, "Sticks close and only fights what comes for you or it"),
        STAY("Stay here", Material.RED_BANNER, "Holds the spot it's on and fights anything that comes near");

        final String label;
        final Material icon;
        final String description;

        Job(String label, Material icon, String description) {
            this.label = label;
            this.icon = icon;
            this.description = description;
        }
    }

    /** Where following clones walk, round their owner. */
    enum Formation {
        BEHIND("Behind you", Material.LEATHER_BOOTS, "In rows of three behind you"),
        LINE("Side by side", Material.OAK_FENCE, "In a line either side of you"),
        RING("Ring", Material.HEART_OF_THE_SEA, "All round you, so nothing gets close"),
        SPEARHEAD("Spearhead", Material.ARROW, "A V out in front of you"),
        FILE("Single file", Material.RAIL, "One after another along the way you walked");

        final String label;
        final Material icon;
        final String description;

        Formation(String label, Material icon, String description) {
            this.label = label;
            this.icon = icon;
            this.description = description;
        }
    }

    static final class Clone {
        final UUID owner;
        final int index;
        Mannequin body;
        double health = 20, maxHealth = 20;
        long backAt;
        String mode = "follow";
        Location goal;
        Block mining;
        LivingEntity target;
        int swing;
        ItemStack weapon; // given by the owner, null = a plain sword when fighting
        Kind kind = Kind.NONE;
        // orders
        Job job = Job.ALL;
        int retreatAt; // % of health it pulls back at, 0 = never
        Location anchor; // where a "stay here" clone holds
        boolean retreating;
        // moving
        final CloneNav.Body nav = new CloneNav.Body();
        ArrayDeque<int[]> path = new ArrayDeque<>();
        int pathTick = -1000, stuck;
        // fighting
        int lastHurt = -10000;
        LivingEntity lastAttacker;
        final Map<UUID, Integer> ignore = new HashMap<>(); // targets it couldn't reach, until a tick
        // TrenchWar medical, in the dungeon
        Medical.Wounds wounds;
        String shownName = "";

        Clone(UUID owner, int index) {
            this.owner = owner;
            this.index = index;
        }

        boolean downed() {
            return wounds != null && wounds.downed;
        }
    }

    private final BoxPlugin plugin;
    private final Map<UUID, List<Clone>> clones = new HashMap<>();
    private final Map<UUID, Float> heading = new HashMap<>();
    private final Map<UUID, ArrayDeque<Location>> trail = new HashMap<>();
    private int tick, searches;

    Clones(BoxPlugin plugin) {
        this.plugin = plugin;
    }

    /** How many clones you can own: up to 6 by rank, then more with each bigger box you unlock (30 in the last). */
    int max(Profile p) {
        if (p.rank < 3) return 0;
        int t = Realms.highestTier(p.rank);
        return Math.max(Math.min(6, 1 + p.rank / 6), t >= 2 ? Realms.cloneCap(t) : 0);
    }

    double cost(int owned) {
        if (owned < 6) return 5000 * Math.pow(5, owned);
        int t = 2;
        while (t < Realms.tiers() && Realms.cloneCap(t) <= owned) t++;
        return Math.max(5000 * Math.pow(5, 6), plugin.econ.rankCost(Realms.tierRank(t)));
    }

    /** How many of a player's clones come out where they are: each box has a cap (6 in Box 1, 30 in the last). */
    int active(Player p, Profile pr) {
        return Math.min(Math.min(pr.clones, max(pr)), plugin.realms == null ? 6 : Realms.cloneCap(plugin.realms.tierOf(p)));
    }

    /** Moved between boxes: bring out more clones, or leave some behind. */
    void boxChanged(Player p) {
        List<Clone> l = clones.get(p.getUniqueId());
        int have = l == null ? 0 : l.size();
        if (have != active(p, plugin.profiles.get(p))) online(p);
    }

    boolean isClone(Entity e) {
        return e instanceof Mannequin && "clone".equals(e.getPersistentDataContainer().get(plugin.tag, PersistentDataType.STRING));
    }

    Clone of(Entity e) {
        if (e == null) return null;
        for (List<Clone> l : clones.values()) for (Clone c : l) if (c.body != null && c.body.equals(e)) return c;
        return null;
    }

    Player ownerOf(Entity e) {
        Clone c = of(e);
        return c == null ? null : Bukkit.getPlayer(c.owner);
    }

    void online(Player p) {
        offline(p);
        Profile pr = plugin.profiles.get(p);
        List<Clone> l = new ArrayList<>();
        for (int i = 0; i < active(p, pr); i++) {
            Clone c = new Clone(p.getUniqueId(), i);
            arm(c, stored(pr, i));
            loadOrders(pr, c);
            spawn(p, c);
            l.add(c);
        }
        clones.put(p.getUniqueId(), l);
    }

    void offline(Player p) {
        List<Clone> l = clones.remove(p.getUniqueId());
        if (l != null) for (Clone c : l) if (c.body != null) c.body.remove();
        heading.remove(p.getUniqueId());
        trail.remove(p.getUniqueId());
    }

    void shutdown() {
        for (List<Clone> l : clones.values()) for (Clone c : l) if (c.body != null) c.body.remove();
        clones.clear();
    }

    private void spawn(Player p, Clone c) {
        Location at = p.getLocation().add(ThreadLocalRandom.current().nextDouble(-2, 2), 0, ThreadLocalRandom.current().nextDouble(-2, 2));
        Location stand = CloneNav.standNear(at, 3);
        if (stand == null) stand = CloneNav.standNear(p.getLocation(), 2);
        if (stand == null) stand = p.getLocation();
        Location spot = stand;
        c.maxHealth = 20 + plugin.profiles.get(p).rank * 0.5;
        c.health = c.maxHealth;
        c.target = null;
        c.mining = null;
        c.wounds = null;
        c.retreating = false;
        c.path.clear();
        c.nav.vy = 0;
        c.shownName = "";
        c.body = p.getWorld().spawn(spot, Mannequin.class, m -> {
            m.setPersistent(false);
            m.getPersistentDataContainer().set(plugin.tag, PersistentDataType.STRING, "clone");
            m.setProfile(ResolvableProfile.resolvableProfile(p.getPlayerProfile()));
            m.customName(Component.text(p.getName() + "'s Clone", NamedTextColor.AQUA));
            m.setCustomNameVisible(true);
            m.setDescription(null);
            m.setInvulnerable(false);
            m.setImmovable(true);
            m.setGravity(false);
            m.setSilent(true);
            m.getEquipment().setItem(EquipmentSlot.HAND, c.weapon != null ? c.weapon.clone() : new ItemStack(Material.IRON_PICKAXE));
        });
        p.getWorld().spawnParticle(Particle.CLOUD, spot.clone().add(0, 1, 0), 15, 0.3, 0.6, 0.3, 0.02);
    }

    /** Puts a clone somewhere near `l` it can stand. */
    private void warp(Clone c, Location l) {
        Location to = CloneNav.standNear(l, 3);
        if (to == null) to = l;
        to.setYaw(c.body.getLocation().getYaw());
        c.body.teleport(to);
        c.path.clear();
        c.nav.vy = 0;
        c.stuck = 0;
    }

    // ---------------------------------------------------------------- getting hurt

    /** A player (or their power, gun, summon) hurt a clone. */
    void damage(Entity body, double amount, Player by) {
        Clone c = of(body);
        if (c == null || c.body == null) return;
        hurt(c, amount, by, by, null, false);
    }

    /** A mob, boss, arrow, explosion or fire hurt a clone (players go through damage()). */
    void mobHit(Entity body, double amount, Entity damager, DamageCause cause) {
        Clone c = of(body);
        if (c == null || c.body == null) return;
        switch (cause) {
            case ENTITY_ATTACK, ENTITY_SWEEP_ATTACK, PROJECTILE, ENTITY_EXPLOSION, BLOCK_EXPLOSION, MAGIC, FIRE, FIRE_TICK, LAVA, THORNS, SONIC_BOOM, FALLING_BLOCK, CONTACT, HOT_FLOOR -> {
            }
            default -> {
                return;
            }
        }
        if (plugin.dungeon.isDungeon(body.getWorld()) && plugin.dungeon.inSafe(body.getLocation())) return;
        boolean shot = damager instanceof Projectile;
        LivingEntity attacker = damager instanceof Projectile pr && pr.getShooter() instanceof LivingEntity le ? le : damager instanceof LivingEntity le ? le : null;
        if (attacker instanceof Player || isClone(attacker) || (attacker != null && plugin.powers.summonOwner(attacker) != null)) return;
        hurt(c, amount, null, attacker, cause, shot);
    }

    /** A boss's or the golem's area attack at `at`: clones within r take dmg (owners: whose clones count, null = all). */
    boolean splash(Location at, double r, double dmg, LivingEntity by, Predicate<Player> owners) {
        boolean any = false;
        for (Clone c : bodiesNear(at, r)) {
            Player o = Bukkit.getPlayer(c.owner);
            if (o == null || (owners != null && !owners.test(o))) continue;
            hurt(c, dmg, null, by, DamageCause.ENTITY_ATTACK, false);
            any = true;
        }
        return any;
    }

    /** Clones standing (not down) within r of `at`, nearest first. */
    List<Clone> bodiesNear(Location at, double r) {
        List<Clone> out = new ArrayList<>();
        for (List<Clone> l : clones.values())
            for (Clone c : l)
                if (c.body != null && c.body.isValid() && !c.downed() && c.body.getWorld() == at.getWorld() && c.body.getLocation().distanceSquared(at) < r * r) out.add(c);
        out.sort(java.util.Comparator.comparingDouble(c -> c.body.getLocation().distanceSquared(at)));
        return out;
    }

    /** Mobs shouldn't go for this clone (down, or in the dungeon's safe area). */
    boolean untargetable(Entity body) {
        Clone c = of(body);
        if (c == null) return false;
        return c.downed() || (plugin.dungeon.isDungeon(body.getWorld()) && plugin.dungeon.inSafe(body.getLocation()));
    }

    private void hurt(Clone c, double amount, Player by, LivingEntity attacker, DamageCause cause, boolean shot) {
        if (amount <= 0 || c.body == null) return;
        Entity body = c.body;
        if (c.downed()) return; // nothing finishes off a clone that's down: it bleeds out or gets patched up
        c.lastHurt = tick;
        if (attacker != null && attacker != c.body) c.lastAttacker = attacker;
        body.getWorld().spawnParticle(Particle.DAMAGE_INDICATOR, body.getLocation().add(0, 1.5, 0), 3, 0.2, 0.2, 0.2);
        body.getWorld().playSound(body.getLocation(), Sound.ENTITY_PLAYER_HURT, 0.8f, 1);
        c.body.playHurtAnimation(0);
        if (medicalOn(c)) {
            boolean wounding = cause == null || switch (cause) {
                case FIRE, FIRE_TICK, LAVA, MAGIC, HOT_FLOOR -> false;
                default -> true;
            };
            if (wounding && amount >= 1.5) wound(c, limb(shot), amount);
            if (amount >= c.health) {
                goDown(c);
                return;
            }
            c.health -= amount;
            return;
        }
        c.health -= amount;
        if (c.health > 0) return;
        knockOut(c, by);
    }

    /** Out of the fight for 20 seconds, and the owner feels it. */
    private void knockOut(Clone c, Player by) {
        Entity body = c.body;
        body.getWorld().spawnParticle(Particle.POOF, body.getLocation().add(0, 1, 0), 30, 0.3, 0.6, 0.3, 0.05);
        body.getWorld().playSound(body.getLocation(), Sound.ENTITY_PLAYER_DEATH, 0.8f, 1.1f);
        c.body.remove();
        c.body = null;
        c.wounds = null;
        c.retreating = false;
        c.target = null;
        c.path.clear();
        c.backAt = System.currentTimeMillis() + 20_000;
        Player owner = Bukkit.getPlayer(c.owner);
        if (owner != null) {
            boolean felt = false;
            if ((owner.getGameMode() == GameMode.SURVIVAL || owner.getGameMode() == GameMode.ADVENTURE) && !plugin.medical.isDowned(owner) && owner.getHealth() > 1) {
                owner.setHealth(Math.max(1, owner.getHealth() - KNOCKOUT_COST));
                owner.playHurtAnimation(0);
                owner.playSound(owner.getLocation(), Sound.ENTITY_PLAYER_HURT, 1, 0.7f);
                felt = true;
            }
            owner.sendActionBar(Component.text("Clone " + (c.index + 1) + " was knocked out!" + (felt ? " You felt that (-2 ❤)." : "") + " It's back in 20s", NamedTextColor.RED));
        }
        if (by != null) by.sendActionBar(Component.text("Clone knocked out!", NamedTextColor.GOLD));
    }

    // ---------------------------------------------------------------- TrenchWar medical (in the dungeon)

    boolean medicalOn(Clone c) {
        return c.body != null && plugin.dungeon != null && plugin.dungeon.medical && plugin.dungeon.isDungeon(c.body.getWorld());
    }

    /** Where a hit lands, the way TrenchWar spreads hits that aren't aimed bullets. */
    private static Ballistics.Limb limb(boolean shot) {
        int r = ThreadLocalRandom.current().nextInt(100);
        if (shot && r < 12) return Ballistics.Limb.HEAD;
        return r < 50 ? Ballistics.Limb.TORSO : r < 65 ? Ballistics.Limb.LEFT_ARM : r < 80 ? Ballistics.Limb.RIGHT_ARM
                : r < 90 ? Ballistics.Limb.LEFT_LEG : Ballistics.Limb.RIGHT_LEG;
    }

    private void wound(Clone c, Ballistics.Limb limb, double damage) {
        if (c.wounds == null) c.wounds = new Medical.Wounds();
        Medical.Wounds x = c.wounds;
        boolean fresh = x.injured.add(limb);
        double rate = Medical.bleedOf(limb) * Math.max(0.5, Math.min(2.0, damage / 8.0));
        x.bleeding.merge(limb, rate, (a, b) -> Math.min(a + b * 0.5, 6.0));
        Player o = Bukkit.getPlayer(c.owner);
        if (o == null || !fresh) return;
        if (limb.arm()) o.sendActionBar(Component.text("Clone " + (c.index + 1) + (x.armsOut() ? ": both arms hit - it can't fight!" : ": arm hit - no two-handed guns"), NamedTextColor.RED));
        else if (limb.leg()) o.sendActionBar(Component.text("Clone " + (c.index + 1) + (x.legsOut() ? ": both legs hit - it's crawling!" : ": leg hit - it's limping"), NamedTextColor.RED));
    }

    private void goDown(Clone c) {
        if (c.wounds == null) c.wounds = new Medical.Wounds();
        Medical.Wounds x = c.wounds;
        x.downed = true;
        x.bleedOutAt = tick + 45 * 20;
        x.bleeding.merge(Ballistics.Limb.TORSO, 1.2, Double::sum);
        c.health = Math.min(c.maxHealth, 4);
        c.target = null;
        c.mining = null;
        c.mode = "down";
        c.path.clear();
        c.body.setPose(Pose.SWIMMING, true);
        c.body.getWorld().playSound(c.body.getLocation(), Sound.ENTITY_PLAYER_HURT, 1, 0.6f);
        for (Entity m : c.body.getNearbyEntities(32, 16, 32)) // mobs lose interest
            if (m instanceof Mob mob && c.body.equals(mob.getTarget())) mob.setTarget(null);
        Player o = Bukkit.getPlayer(c.owner);
        String who = o == null ? "A clone" : o.getName() + "'s clone " + (c.index + 1);
        Component call = Component.text("✚ " + who + " is down! ", NamedTextColor.RED)
                .append(Component.text("Right-click it with a Field Dressing or Surgical Kit within 45s.", NamedTextColor.GRAY));
        for (Player p : c.body.getWorld().getPlayers()) if (p.getLocation().distanceSquared(c.body.getLocation()) < 60 * 60) p.sendMessage(call);
    }

    private void revive(Clone c, double health) {
        Medical.Wounds x = c.wounds;
        if (x != null) {
            x.downed = false;
            x.blood = Math.max(x.blood, 25);
        }
        c.health = Math.min(c.maxHealth, health);
        c.mode = "follow";
        if (c.body != null) {
            c.body.setPose(Pose.STANDING, false);
            c.body.getWorld().spawnParticle(Particle.HEART, c.body.getLocation().add(0, 2, 0), 4, 0.3, 0.2, 0.3);
        }
    }

    /** Every half second: bleeding, bleeding out, and back to normal outside the dungeon. */
    private void bleed(Clone c) {
        Medical.Wounds x = c.wounds;
        if (x == null) return;
        if (!medicalOn(c)) { // out of the dungeon (or medical switched off): all better
            if (x.downed) revive(c, 6);
            c.wounds = null;
            return;
        }
        double rate = x.bleedRate();
        x.blood = rate > 0 ? x.blood - rate * 0.5 : Math.min(100, x.blood + 0.15 * 0.5);
        if (x.downed) {
            if (tick >= x.bleedOutAt || x.blood <= 0) {
                Player o = Bukkit.getPlayer(c.owner);
                if (o != null) o.sendMessage(Component.text("Clone " + (c.index + 1) + " bled out.", NamedTextColor.DARK_RED));
                knockOut(c, null);
            }
            return;
        }
        if (x.blood <= 0) {
            x.blood = 5;
            goDown(c);
            return;
        }
        if (rate > 0 && tick % 20 == 0) c.body.getWorld().spawnParticle(Particle.BLOCK, c.body.getLocation().add(0, 0.6, 0), 6, 0.2, 0.3, 0.2,
                Material.REDSTONE_BLOCK.createBlockData());
        if (x.healthy()) c.wounds = null;
    }

    /** How fast its legs let it go. */
    private double legs(Clone c) {
        Medical.Wounds x = c.wounds;
        if (x == null) return 1;
        boolean morphine = tick < x.morphineUntil;
        double m = 1;
        if (x.legsOut()) m = morphine ? 0.5 : 0.3;
        else if (x.oneLeg()) m = morphine ? 1 : 0.65;
        if (x.lung && !morphine) m = Math.min(m, 0.8);
        return m;
    }

    /** Would this medical item do anything for this clone? */
    boolean useful(Clone c, Medical.Kind k) {
        Medical.Wounds x = c.wounds;
        return switch (k) {
            case BANDAGE -> x != null && (!x.bleeding.isEmpty() || x.downed);
            case TOURNIQUET -> x != null && x.bleeding.keySet().stream().anyMatch(l -> l.arm() || l.leg());
            case MEDKIT -> (x != null && !x.healthy()) || c.health < c.maxHealth;
            case MORPHINE -> x != null && (!x.injured.isEmpty() || x.downed);
            case TRANSFUSION -> x != null && x.blood < 95;
        };
    }

    /** A medical item was used on this clone (the same as on a player). */
    void treated(Clone c, Medical.Kind k) {
        if (c.wounds == null) c.wounds = new Medical.Wounds();
        Medical.Wounds x = c.wounds;
        switch (k) {
            case BANDAGE -> {
                Ballistics.Limb worst = null;
                for (Map.Entry<Ballistics.Limb, Double> e : x.bleeding.entrySet()) if (worst == null || e.getValue() > x.bleeding.get(worst)) worst = e.getKey();
                if (worst != null) x.bleeding.remove(worst);
                if (x.downed) revive(c, 4);
            }
            case TOURNIQUET -> x.bleeding.keySet().removeIf(l -> l.arm() || l.leg());
            case MEDKIT -> {
                x.injured.clear();
                x.bleeding.clear();
                x.heart = x.lung = x.spine = false;
                c.health = Math.min(c.maxHealth, c.health + 6);
                if (x.downed) revive(c, 10);
            }
            case MORPHINE -> x.morphineUntil = tick + 60 * 20;
            case TRANSFUSION -> x.blood = Math.min(100, x.blood + 40);
        }
        if (c.body != null) {
            c.body.getWorld().spawnParticle(Particle.HEART, c.body.getLocation().add(0, 2, 0), 4, 0.3, 0.2, 0.3);
            c.body.getWorld().playSound(c.body.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, 0.5f, 1.8f);
        }
        if (x.healthy() && !x.downed) c.wounds = null;
        c.shownName = "";
    }

    /** Arms: 0 = fine, 1 = sidearm only (no two-handed guns), 2 = can't fight. */
    private int arms(Clone c) {
        Medical.Wounds x = c.wounds;
        if (x == null) return 0;
        if (x.armsOut()) return 2;
        return x.oneArm() ? 1 : 0;
    }

    // ---------------------------------------------------------------- every tick

    void tick() {
        tick++;
        searches = 0;
        long now = System.currentTimeMillis();
        for (Map.Entry<UUID, List<Clone>> e : clones.entrySet()) {
            Player p = Bukkit.getPlayer(e.getKey());
            if (p == null || (p.getWorld() != plugin.world && !plugin.dungeon.isDungeon(p.getWorld()))) continue;
            Profile pr = plugin.profiles.get(p);
            track(p);
            for (Clone c : e.getValue()) {
                if (c.body == null || !c.body.isValid()) {
                    if (now >= c.backAt) spawn(p, c);
                    continue;
                }
                if (c.body.getWorld() != p.getWorld()) {
                    if (c.downed()) revive(c, 6);
                    c.wounds = null;
                    if (c.job == Job.STAY) setJob(p, c, Job.ALL, "came back to you");
                    warp(c, p.getLocation());
                    c.mining = null;
                    c.target = null;
                } else if (!c.downed() && c.job != Job.STAY && c.body.getLocation().distanceSquared(p.getLocation()) > 40 * 40) {
                    warp(c, p.getLocation());
                    c.mining = null;
                    c.target = null;
                }
                if ((tick + c.index) % 10 == 0) {
                    bleed(c);
                    if (c.body == null) continue;
                    regen(c);
                }
                if ((tick + c.index) % 10 == 0) think(p, pr, c, e.getValue());
                move(p, c);
                act(p, pr, c);
                if ((tick + c.index) % 5 == 0) showName(p, c);
            }
        }
    }

    /** Which way the owner is facing (only changes on a real turn) and where they've walked. */
    private void track(Player p) {
        float yaw = p.getLocation().getYaw();
        Float h = heading.get(p.getUniqueId());
        if (h == null || Math.abs(((yaw - h) % 360 + 540) % 360 - 180) > 50) heading.put(p.getUniqueId(), yaw);
        ArrayDeque<Location> t = trail.computeIfAbsent(p.getUniqueId(), k -> new ArrayDeque<>());
        Location l = p.getLocation();
        if (!t.isEmpty() && t.peekFirst().getWorld() != l.getWorld()) t.clear();
        if ((t.isEmpty() || t.peekFirst().distanceSquared(l) > 0.8 * 0.8) && ((Entity) p).isOnGround()) {
            t.addFirst(l);
            while (t.size() > 40) t.removeLast();
        }
    }

    private void regen(Clone c) {
        if (c.downed() || c.health >= c.maxHealth || tick - c.lastHurt < 100) return;
        if (c.wounds != null && !c.wounds.bleeding.isEmpty()) return;
        if ((tick / 10) % (c.retreating ? 1 : 4) != 0) return; // 1 every 2s, or every half second while it's pulled back
        c.health = Math.min(c.maxHealth, c.health + 1);
    }

    private void showName(Player p, Clone c) {
        Component n = Component.text(p.getName() + "'s Clone ", NamedTextColor.AQUA);
        String key;
        if (c.downed()) {
            long s = Math.max(0, (c.wounds.bleedOutAt - tick) / 20);
            n = n.append(Component.text("DOWNED " + s + "s", NamedTextColor.DARK_RED, TextDecoration.BOLD));
            key = "d" + s;
        } else {
            int hearts = (int) Math.ceil(c.health / 2);
            double f = c.health / c.maxHealth;
            n = n.append(Component.text("❤" + hearts, f > 0.6 ? NamedTextColor.GREEN : f > 0.3 ? NamedTextColor.YELLOW : NamedTextColor.RED));
            key = "h" + hearts;
            if (c.wounds != null && !c.wounds.bleeding.isEmpty()) {
                n = n.append(Component.text(" ✚", NamedTextColor.RED));
                key += "b";
            }
            if (c.retreating) {
                n = n.append(Component.text(" ↩", NamedTextColor.GOLD));
                key += "r";
            } else if (c.job == Job.STAY) {
                n = n.append(Component.text(" ⚑", NamedTextColor.GOLD));
                key += "s";
            }
        }
        if (key.equals(c.shownName)) return;
        c.shownName = key;
        c.body.customName(n);
    }

    // ---------------------------------------------------------------- deciding what to do

    private void think(Player p, Profile pr, Clone c, List<Clone> all) {
        if (DEBUG && tick % 100 < 10) plugin.getLogger().info("clone " + c.index + " mode=" + c.mode + " at=" + fmt(c.body.getLocation()) + " goal=" + fmt(c.goal)
                + " mining=" + (c.mining == null ? "-" : c.mining.getX() + "," + c.mining.getY() + "," + c.mining.getZ() + " " + c.mining.getType()) + " stuck=" + c.stuck + " path=" + c.path.size()
                + " hp=" + c.health + " swing=" + c.swing);
        if (c.downed()) {
            c.mode = "down";
            return;
        }
        Location pl = p.getLocation();
        // stuck for 3 seconds: give up on that, or catch up with the owner
        if (c.stuck > 60) {
            c.stuck = 0;
            if (c.mode.equals("fight") && c.target != null) {
                if (!(c.kind == Kind.GUN && c.body.hasLineOfSight(c.target))) {
                    c.ignore.put(c.target.getUniqueId(), tick + 100);
                    c.target = null;
                }
            } else if (c.mode.equals("mine")) c.mining = null;
            else if (c.mode.equals("hold") && c.anchor != null) warp(c, c.anchor);
            else if (c.body.getLocation().distanceSquared(pl) > 5 * 5) warp(c, pl);
        }
        c.ignore.values().removeIf(until -> until < tick);
        // pulling back when hurt (and bleeding, in the dungeon: the owner can patch it up)
        boolean bleeding = c.wounds != null && !c.wounds.bleeding.isEmpty();
        if (c.retreatAt > 0) {
            double line = c.maxHealth * c.retreatAt / 100.0;
            if (!c.retreating && (c.health < line || (bleeding && c.health < c.maxHealth * 0.75))) {
                c.retreating = true;
                p.sendActionBar(Component.text("Clone " + (c.index + 1) + " is pulling back to you" + (bleeding ? " - it's bleeding, patch it up!" : " to heal"), NamedTextColor.GOLD));
            } else if (c.retreating && !bleeding && c.health >= Math.min(c.maxHealth, line + c.maxHealth * 0.3)) {
                c.retreating = false;
                p.sendActionBar(Component.text("Clone " + (c.index + 1) + " is back in the fight", NamedTextColor.GREEN));
            }
        } else c.retreating = false;
        if (c.retreating) {
            c.mode = "retreat";
            c.target = null;
            c.mining = null;
            c.goal = retreatSpot(p, c);
            hold(c, c.weapon != null ? c.weapon : new ItemStack(Material.IRON_PICKAXE));
            return;
        }
        if (c.job == Job.STAY && (c.anchor == null || c.anchor.getWorld() != pl.getWorld() || c.anchor.distanceSquared(pl) > 96 * 96))
            setJob(p, c, Job.ALL, "came back to you (you went too far)");
        LivingEntity t = pickTarget(p, c);
        if (t != null) {
            if (t != c.target) {
                c.swing = Math.max(c.swing, cooldown(c, c.kind) - 6); // a new fight: first hit comes quickly
                c.path.clear();
                c.pathTick = -1000;
            }
            c.mode = "fight";
            c.target = t;
            c.mining = null;
            hold(c, c.weapon != null ? c.weapon : new ItemStack(sword(pr)));
            return;
        }
        c.target = null;
        if (c.job == Job.STAY) {
            c.mode = "hold";
            c.mining = null;
            c.goal = c.anchor;
            hold(c, c.weapon != null ? c.weapon : new ItemStack(sword(pr)));
            return;
        }
        Mines.Mine m = c.job == Job.ALL || c.job == Job.MINE ? nearMine(pl, pr) : null;
        if (m != null) {
            c.mode = "mine";
            hold(c, new ItemStack(pr.rank >= 16 ? Material.NETHERITE_PICKAXE : pr.rank >= 6 ? Material.DIAMOND_PICKAXE : Material.IRON_PICKAXE));
            if (c.mining == null || c.mining.getType().isAir() || plugin.mines.at(c.mining.getX(), c.mining.getY(), c.mining.getZ()) != m)
                c.mining = pickBlock(m);
            if (c.mining != null) c.goal = c.mining.getLocation().add(0.5, 1, 0.5);
            return;
        }
        c.mode = "follow";
        c.mining = null;
        int k = 0, n = 0;
        for (Clone o : all) {
            if (o.job == Job.STAY || o.body == null) continue;
            if (o == c) k = n;
            n++;
        }
        c.goal = formationSpot(p, pr, k, Math.max(1, n));
        hold(c, c.weapon != null ? c.weapon : new ItemStack(Material.IRON_PICKAXE));
    }

    /** Where a following clone walks: its place in the owner's formation. */
    private Location formationSpot(Player p, Profile pr, int k, int n) {
        Location pl = p.getLocation();
        Formation f = formation(pr);
        if (f == Formation.FILE) { // along the trail the owner left
            ArrayDeque<Location> t = trail.get(p.getUniqueId());
            if (t != null && !t.isEmpty()) {
                int want = 2 + k * 2, i = 0;
                Location last = null;
                for (Location l : t) {
                    last = l;
                    if (i++ >= want) break;
                }
                if (last != null && last.getWorld() == pl.getWorld()) return last.clone();
            }
        }
        double rad = Math.toRadians(heading.getOrDefault(p.getUniqueId(), pl.getYaw()));
        double fx = -Math.sin(rad), fz = Math.cos(rad); // forward
        double rx = -Math.cos(rad), rz = -Math.sin(rad); // to the right
        double fwd, right;
        switch (f) {
            case LINE -> {
                int s = k / 2 + 1;
                right = (k % 2 == 0 ? 1 : -1) * 1.5 * s;
                fwd = 0;
            }
            case RING -> {
                double a = 2 * Math.PI * k / n, r = 2.2 + 0.25 * n;
                fwd = Math.cos(a) * r;
                right = Math.sin(a) * r;
            }
            case SPEARHEAD -> {
                int s = (k + 1) / 2;
                fwd = 3.4 - s * 1.2;
                right = k == 0 ? 0 : (k % 2 == 1 ? 1 : -1) * s * 1.5;
            }
            case FILE -> {
                fwd = -2.0 - k * 1.4;
                right = 0;
            }
            default -> { // BEHIND: rows of three
                int row = k / 3, col = k % 3, inRow = Math.min(3, n - row * 3);
                fwd = -2.3 - row * 1.6;
                right = (col - (inRow - 1) / 2.0) * 1.6;
            }
        }
        return pl.clone().add(fx * fwd + rx * right, 0, fz * fwd + rz * right);
    }

    /** Behind the owner, away from what hurt it. */
    private Location retreatSpot(Player p, Clone c) {
        Location pl = p.getLocation();
        LivingEntity threat = c.lastAttacker != null && c.lastAttacker.isValid() && c.lastAttacker.getWorld() == pl.getWorld() ? c.lastAttacker : null;
        Vector away;
        if (threat != null && flat(threat.getLocation(), pl) > 0.25) away = pl.toVector().subtract(threat.getLocation().toVector()).setY(0).normalize();
        else {
            double rad = Math.toRadians(heading.getOrDefault(p.getUniqueId(), pl.getYaw()));
            away = new Vector(Math.sin(rad), 0, -Math.cos(rad));
        }
        Vector side = new Vector(-away.getZ(), 0, away.getX()).multiply((c.index % 3 - 1) * 1.0);
        return pl.clone().add(away.multiply(3)).add(side);
    }

    /**
     * What to fight. Anything going for the owner comes first, then whatever just hit the clone, then what it's
     * already fighting, then the nearest boss (the Ore Golem, the Wither Storm, a dungeon or Rift boss), then the
     * nearest mob or Pit enemy. Its job narrows that down: "mine only" just hits back, a bodyguard only fights close
     * to the owner, and a clone told to stay fights round its spot.
     */
    private LivingEntity pickTarget(Player p, Clone c) {
        Location pl = p.getLocation();
        Location center = c.job == Job.STAY && c.anchor != null ? c.anchor : pl;
        if (plugin.dungeon.isDungeon(center.getWorld()) && plugin.dungeon.inSafe(center)) return null; // hits from the safe area don't count
        if (arms(c) == 2) return null;
        Location cl = c.body.getLocation();
        LivingEntity back = c.lastAttacker != null && tick - c.lastHurt < 120 && valid(p, c.lastAttacker) && !ignored(c, c.lastAttacker)
                && c.lastAttacker.getWorld() == cl.getWorld() && c.lastAttacker.getLocation().distanceSquared(cl) < 12 * 12 ? c.lastAttacker : null;
        if (c.job == Job.MINE) return back;
        double range = switch (c.job) {
            case GUARD -> 7;
            case STAY -> c.kind == Kind.GUN ? 20 : 12;
            default -> 30;
        };
        double attackerRange = c.job == Job.GUARD ? 10 : c.job == Job.STAY ? range : 16;
        LivingEntity attacker = null, big = null, near = null;
        double da = attackerRange * attackerRange, db = c.job == Job.GUARD ? 6 * 6 : range * range;
        double dn = c.job == Job.ALL || c.job == Job.FIGHT ? 14 * 14 : range * range;
        double look = Math.max(range, attackerRange);
        for (Entity e : center.getWorld().getNearbyEntities(center, look, look, look)) {
            if (!(e instanceof LivingEntity t) || !valid(p, t) || ignored(c, t)) continue;
            double fromCenter = flat(t.getLocation(), center);
            if (t instanceof Mob mob && p.equals(mob.getTarget())) {
                if (fromCenter < da) {
                    da = fromCenter;
                    attacker = t;
                }
            } else if (big(t)) {
                if (fromCenter < db) {
                    db = fromCenter;
                    big = t;
                }
            } else if (c.job != Job.GUARD) {
                double d = c.job == Job.STAY ? fromCenter : t.getLocation().distanceSquared(cl);
                if (d < dn && (c.job == Job.STAY || fromCenter < 20 * 20)) {
                    dn = d;
                    near = t;
                }
            }
        }
        if (attacker != null) return attacker;
        if (back != null) return back;
        if (c.target != null && valid(p, c.target) && !ignored(c, c.target) && c.target.getWorld() == center.getWorld()) {
            double leash = c.job == Job.GUARD ? 8 : c.job == Job.STAY ? range + 4 : 12;
            if (flat(c.target.getLocation(), center) < leash * leash) return c.target; // still close: keep at it
        }
        return big != null ? big : near;
    }

    private boolean ignored(Clone c, LivingEntity t) {
        Integer until = c.ignore.get(t.getUniqueId());
        return until != null && until >= tick;
    }

    /** Can this owner's clones go for `t`? */
    private boolean valid(Player p, LivingEntity t) {
        if (t == null || t == p || !t.isValid() || t.isDead() || t.getWorld() != p.getWorld()) return false;
        if (plugin.golem.is(t)) return true;
        if (plugin.boxBosses.is(t)) return true;
        if (plugin.bots.is(t)) return plugin.bots.fightingOwner(t, p);
        if (plugin.storm.is(t)) return plugin.storm.fighting(p); // only once you've joined that fight: hitting it puts you in
        if (plugin.bank.isGuard(t)) return p.getUniqueId().equals(plugin.bank.robber);
        if (plugin.powers.summonOwner(t) != null) return false;
        if (plugin.dungeon.isDungeon(t.getWorld())) return plugin.canTarget(p, t); // dungeon and Rift mobs and bosses
        if (t instanceof Player || isClone(t)) return plugin.inPit(p.getLocation()) && plugin.inPit(t.getLocation()) && plugin.canTarget(p, t);
        return t instanceof Monster && t.getWorld() == plugin.world && !t.getPersistentDataContainer().has(plugin.tag);
    }

    private boolean big(LivingEntity t) {
        return plugin.golem.is(t) || plugin.storm.is(t) || plugin.bosses.isBoss(t) || plugin.boxBosses.is(t);
    }

    private static double flat(Location a, Location b) {
        double dx = a.getX() - b.getX(), dz = a.getZ() - b.getZ();
        return dx * dx + dz * dz;
    }

    private Mines.Mine nearMine(Location l, Profile pr) {
        if (l.getWorld() != plugin.world) return null;
        for (Mines.Mine m : plugin.mines.list) {
            if (Mines.rankFor(m.n) > pr.rank) continue;
            double dx = l.getX() - m.cx, dz = l.getZ() - m.cz;
            double reach = m.size / 2.0 + 7.5;
            if (dx * dx + dz * dz < reach * reach && Math.abs(l.getY() - (m.y + m.height / 2.0)) < 12) return m;
        }
        return null;
    }

    private Block pickBlock(Mines.Mine m) {
        int h = m.size / 2;
        for (int tries = 0; tries < 12; tries++) {
            int x = m.cx + ThreadLocalRandom.current().nextInt(-h, h + 1), z = m.cz + ThreadLocalRandom.current().nextInt(-h, h + 1);
            for (int y = m.y + m.height - 1; y >= m.y; y--) {
                Block b = plugin.world.getBlockAt(x, y, z);
                if (!b.getType().isAir()) {
                    if (m.isMineBlock(b.getType())) return b;
                    break;
                }
            }
        }
        return null;
    }

    private Material sword(Profile pr) {
        return pr.rank >= 16 ? Material.NETHERITE_SWORD : pr.rank >= 8 ? Material.DIAMOND_SWORD : Material.IRON_SWORD;
    }

    private void hold(Clone c, ItemStack it) {
        if (c.body == null) return;
        if (!it.isSimilar(c.body.getEquipment().getItem(EquipmentSlot.HAND))) c.body.getEquipment().setItem(EquipmentSlot.HAND, it.clone());
    }

    // ---------------------------------------------------------------- moving

    private void move(Player p, Clone c) {
        Location at = c.body.getLocation();
        if (c.downed()) { // lies where it fell
            Location next = CloneNav.step(at, 0, 0, c.nav, 0);
            if (next.distanceSquared(at) > 1e-4) c.body.teleport(next);
            return;
        }
        Location goal = c.goal;
        double stop = switch (c.mode) {
            case "mine" -> 0.15; // on top of the block it's digging, so it follows it down
            case "hold", "retreat" -> 0.4;
            default -> 0.7;
        };
        LivingEntity t = c.mode.equals("fight") ? c.target : null;
        if (t != null && (!t.isValid() || t.getWorld() != at.getWorld())) {
            c.target = t = null;
            c.mode = "follow";
        }
        if (t != null) {
            double half = t.getBoundingBox().getWidthX() / 2;
            if (c.kind == Kind.GUN && arms(c) == 0 || big(t)) { // circle it: bosses are big, and shooters keep their distance
                double r = c.kind == Kind.GUN ? Math.max(6, half + 4) : half + 1.6;
                double a = c.index * 1.05 + tick / 200.0;
                goal = c.job == Job.STAY && c.kind == Kind.GUN && c.anchor != null ? c.anchor // a sniper on its spot
                        : t.getLocation().add(Math.cos(a) * r, 0, Math.sin(a) * r);
                stop = 0.4;
            } else {
                goal = t.getLocation();
                stop = half + (c.kind == Kind.TRIDENT || c.kind == Kind.SPEAR ? 1.8 : 1.1);
            }
        }
        if (goal == null || goal.getWorld() != at.getWorld()) {
            if (goal != null) { // left over from before the owner changed world
                c.goal = null;
                c.target = null;
            }
            Location next = CloneNav.step(at, 0, 0, c.nav, 0);
            if (next.distanceSquared(at) > 1e-4) c.body.teleport(next);
            return;
        }
        Mines.Mine cube = c.mode.equals("mine") && c.mining != null ? plugin.mines.at(c.mining.getX(), c.mining.getY(), c.mining.getZ()) : null;
        if (cube != null && nextTo(cube, at, 1.5)) { // on or against the mine: climb it, like a player jumping up the blocks
            climb(c, at, goal, stop, cube);
            return;
        }
        double speed = SPEED * legs(c) * (c.mode.equals("retreat") ? 1.15 : 1);
        int maxUp = c.mode.equals("mine") ? 3 : 1;
        double dist = Math.sqrt(flat(goal, at));
        boolean far = dist > stop + 0.05 || (c.mode.equals("mine") && Math.abs(goal.getY() - at.getY()) > 3.5);
        double dx = 0, dz = 0;
        if (far) {
            if ((tick + c.index) % 10 == 0 || (c.path.isEmpty() && c.pathTick < tick - 30)) route(c, at, goal, stop, maxUp);
            while (!c.path.isEmpty()) {
                int[] wp = c.path.peekFirst();
                double wx = wp[0] + 0.5 - at.getX(), wz = wp[2] + 0.5 - at.getZ();
                if (wx * wx + wz * wz < 0.35 * 0.35 && Math.abs(wp[1] - at.getY()) < 1.3) c.path.pollFirst();
                else break;
            }
            double tx, tz, limit;
            if (!c.path.isEmpty()) {
                int[] wp = c.path.peekFirst();
                tx = wp[0] + 0.5 - at.getX();
                tz = wp[2] + 0.5 - at.getZ();
                limit = Math.sqrt(tx * tx + tz * tz);
            } else {
                tx = goal.getX() - at.getX();
                tz = goal.getZ() - at.getZ();
                limit = dist - stop;
            }
            double len = Math.sqrt(tx * tx + tz * tz);
            if (len > 1e-3 && limit > 0) {
                double s = Math.min(speed, limit) / len;
                dx = tx * s;
                dz = tz * s;
            }
        }
        Location next = CloneNav.step(at, dx, dz, c.nav, maxUp);
        if (far) {
            double moved = flat(next, at) + Math.abs(next.getY() - at.getY());
            c.stuck = moved < 0.0025 ? c.stuck + 1 : Math.max(0, c.stuck - 2);
            if (c.stuck == 20) c.pathTick = -1000; // try a new way round
        } else c.stuck = 0;
        Location look = t != null ? (plugin.storm.is(t) ? t.getLocation().add(0, t.getHeight() / 2, 0) : t.getEyeLocation())
                : c.mining != null ? c.mining.getLocation().add(0.5, 0.5, 0.5) : (dx != 0 || dz != 0) ? next.clone().add(dx * 10, 1.6, dz * 10) : goal.clone().add(0, 1.6, 0);
        Vector face = look.toVector().subtract(next.toVector().add(new Vector(0, 1.6, 0)));
        if (face.lengthSquared() > 0.01) next.setDirection(face);
        else next.setDirection(at.getDirection());
        c.body.teleport(next);
    }

    private static String fmt(Location l) {
        return l == null ? "-" : String.format("%.1f,%.1f,%.1f", l.getX(), l.getY(), l.getZ());
    }

    /** Within `margin` of the mine cube's sides (or on it). */
    private static boolean nextTo(Mines.Mine m, Location l, double margin) {
        double h = m.size / 2.0 + margin;
        return Math.abs(l.getX() - (m.cx + 0.5)) <= h && Math.abs(l.getZ() - (m.cz + 0.5)) <= h
                && l.getY() >= m.y - 2 && l.getY() <= m.y + m.height + 2;
    }

    /**
     * Walking on a mine: straight for the block it's mining, always standing on top of whatever's under it, so it
     * climbs up the cube (a block a tick at most) and steps down into the holes it digs, but never goes through blocks.
     */
    private void climb(Clone c, Location at, Location goal, double stop, Mines.Mine m) {
        double tx = goal.getX() - at.getX(), tz = goal.getZ() - at.getZ(), len = Math.sqrt(tx * tx + tz * tz);
        double x = at.getX(), z = at.getZ();
        if (len > stop && len > 1e-3) {
            double s = Math.min(SPEED * legs(c), len - stop) / len;
            x += tx * s;
            z += tz * s;
        }
        World w = at.getWorld();
        double top = CloneNav.floor(w, x, m.y + m.height + 1.5, z, m.height + 4);
        if (Double.isNaN(top)) top = at.getY();
        if (!CloneNav.free(w, x, top, z)) { // no headroom there: stay put
            x = at.getX();
            z = at.getZ();
            top = at.getY();
        }
        boolean moved = x != at.getX() || z != at.getZ();
        double y;
        if (top - at.getY() > 1.05) { // a face too high to step onto: climb it where it stands
            x = at.getX();
            z = at.getZ();
            y = at.getY() + 0.5;
        } else y = Math.max(top, at.getY() + Math.max(-0.5, top - at.getY())); // never inside a block
        c.nav.vy = 0;
        c.nav.onGround = true;
        c.path.clear();
        boolean reach = c.mining != null && c.mining.getLocation().add(0.5, 0.5, 0.5).distanceSquared(at.clone().add(0, 1.6, 0)) <= 4.5 * 4.5;
        c.stuck = moved || reach || y != at.getY() ? 0 : c.stuck + 1; // stuck: think() picks another block
        Location next = at.clone();
        next.set(x, y, z);
        Vector face = (c.mining != null ? c.mining.getLocation().add(0.5, 0.5, 0.5) : goal).toVector().subtract(next.toVector().add(new Vector(0, 1.6, 0)));
        if (face.lengthSquared() > 0.01) next.setDirection(face);
        c.body.teleport(next);
    }

    /** Works out the way to the goal: straight there if nothing's in the way, otherwise round the walls. */
    private void route(Clone c, Location at, Location goal, double stop, int maxUp) {
        c.pathTick = tick;
        World w = at.getWorld();
        int gx = goal.getBlockX(), gz = goal.getBlockZ();
        int gy = CloneNav.groundCell(w, gx, CloneNav.cellY(goal.getY()), gz, c.target != null && plugin.storm.is(c.target) ? 40 : 6);
        if (Math.abs(CloneNav.cellY(at.getY()) - gy) <= 1 && flat(at, goal) < 24 * 24 && CloneNav.straight(w, at, goal.clone().add(0, gy - goal.getY(), 0))) {
            c.path.clear();
            return;
        }
        if (searches >= 6) return; // enough path-finding for one tick: try again soon
        searches++;
        ArrayDeque<int[]> p = CloneNav.path(w, at.getBlockX(), CloneNav.cellY(at.getY()), at.getBlockZ(), gx, gy, gz, Math.max(1.0, stop), maxUp, 1500);
        if (p == null) c.path.clear();
        else c.path = p;
    }

    // ---------------------------------------------------------------- fighting and mining

    private void act(Player p, Profile pr, Clone c) {
        c.swing++;
        if (c.body == null || c.downed()) return;
        Location at = c.body.getLocation();
        switch (c.mode) {
            case "fight" -> {
                LivingEntity t = c.target;
                if (t == null || !t.isValid() || t.isDead() || t.getWorld() != at.getWorld()) {
                    c.target = null;
                    return;
                }
                int arms = arms(c);
                if (arms == 2) return;
                Kind k = c.kind;
                if (k == Kind.GUN && arms == 1) {
                    TwGun g = plugin.guns.def(c.weapon);
                    if (g == null || g.twoHanded) k = Kind.NONE; // one good arm: fists, not a rifle
                }
                if (c.swing < cooldown(c, k) || gap(c, t) > reach(k)) return;
                boolean storm = plugin.storm.is(t);
                if (k == Kind.GUN && !storm && !c.body.hasLineOfSight(t)) return;
                c.swing = 0;
                double dmg = damage(p, pr, c, k, t);
                if (k == Kind.GUN) shoot(c, t);
                else c.body.swingMainHand();
                plugin.hurt(p, t, dmg);
                if (k == Kind.MACE) { // a slam: everything close to what it hit takes half
                    t.getWorld().spawnParticle(Particle.EXPLOSION, t.getLocation(), 1);
                    t.getWorld().playSound(t.getLocation(), Sound.ITEM_MACE_SMASH_GROUND, 0.8f, 1);
                    for (LivingEntity o : plugin.targets(p, t.getLocation(), 3)) if (o != t && valid(p, o)) plugin.hurt(p, o, dmg * 0.5);
                }
                int fire = c.weapon == null || k == Kind.GUN || k == Kind.NONE ? 0 : c.weapon.getEnchantmentLevel(Enchantment.FIRE_ASPECT);
                if (fire > 0 && t.isValid() && !big(t) && !(t instanceof Player)) t.setFireTicks(Math.max(t.getFireTicks(), 80 * fire));
                // whatever it hits may well turn on it
                if (t.isValid() && t instanceof Mob m && !big(t) && !(m.getTarget() != null && isClone(m.getTarget())) && ThreadLocalRandom.current().nextDouble() < 0.4)
                    m.setTarget(c.body);
            }
            case "mine" -> {
                if (c.swing < 24) return;
                if (c.mining != null && c.mining.getWorld() != at.getWorld()) c.mining = null;
                if (c.mining == null || c.mining.getLocation().add(0.5, 0.5, 0.5).distanceSquared(c.body.getEyeLocation()) > 4.5 * 4.5) return;
                c.swing = 0;
                Mines.Mine m = plugin.mines.at(c.mining.getX(), c.mining.getY(), c.mining.getZ());
                Material type = c.mining.getType();
                if (m == null || !m.isMineBlock(type)) {
                    c.mining = null;
                    return;
                }
                c.body.swingMainHand();
                if (!plugin.toughness.hit(c.mining, m, Toughness.power(pr.rank) * 1.5)) { // high-rank blocks take a few swings
                    plugin.world.playSound(c.mining.getLocation(), Sound.BLOCK_STONE_HIT, 0.5f, 0.9f);
                    return;
                }
                plugin.world.spawnParticle(Particle.BLOCK, c.mining.getLocation().add(0.5, 0.9, 0.5), 15, 0.3, 0.1, 0.3, type.createBlockData());
                plugin.world.playSound(c.mining.getLocation(), Sound.BLOCK_STONE_BREAK, 0.5f, 1.1f);
                c.mining.setType(Material.AIR, false);
                m.left--;
                double v = plugin.mines.value(m, type) * plugin.econ.sellMult(pr) * plugin.econ.fortuneMult(pr) * 0.5;
                pr.add(v);
                pr.blocks++;
                Block below = c.mining.getRelative(0, -1, 0);
                c.mining = plugin.mines.at(below.getX(), below.getY(), below.getZ()) == m && m.isMineBlock(below.getType()) ? below : pickBlock(m);
                if (c.mining != null) c.goal = c.mining.getLocation().add(0.5, 1, 0.5);
            }
            default -> {
            }
        }
    }

    /** How far the clone is from the edge of `t`'s hitbox (sideways only for the Wither Storm, which floats over the fight). */
    private double gap(Clone c, LivingEntity t) {
        BoundingBox bb = t.getBoundingBox();
        Location a = c.body.getLocation();
        double dx = a.getX() - Math.max(bb.getMinX(), Math.min(bb.getMaxX(), a.getX()));
        double dz = a.getZ() - Math.max(bb.getMinZ(), Math.min(bb.getMaxZ(), a.getZ()));
        double h = dx * dx + dz * dz;
        if (plugin.storm.is(t)) return Math.sqrt(h);
        double chest = a.getY() + 1;
        double dy = chest - Math.max(bb.getMinY(), Math.min(bb.getMaxY(), chest));
        return Math.sqrt(h + dy * dy);
    }

    private static double reach(Kind k) {
        return switch (k) {
            case GUN -> 20;
            case TRIDENT, SPEAR -> 3.4;
            default -> 2.4;
        };
    }

    /** Ticks between hits. */
    private int cooldown(Clone c, Kind k) {
        return switch (k) {
            case SWORD -> 18;
            case SPEAR, TRIDENT -> 22;
            case AXE -> 26;
            case MACE -> 30;
            case GUN -> {
                TwGun g = plugin.guns.def(c.weapon);
                yield g == null ? 24 : (int) Math.max(10, Math.min(40, Math.round(g.fireDelay * 3)));
            }
            default -> 24;
        };
    }

    /** One hit or shot (before the target's own armour and Box's damage rules), fighting as `k`. t may be null (menu). */
    private double damage(Player p, Profile pr, Clone c, Kind k, LivingEntity t) {
        double basic = 2 + pr.rank * 0.15;
        if (k == Kind.NONE || c.weapon == null) return basic;
        if (k == Kind.GUN) {
            TwGun g = plugin.guns.def(c.weapon);
            if (g == null) return basic;
            double d = g.damage * Math.max(1, g.pellets) * 0.4 + pr.rank * 0.1;
            if (t instanceof Player) d *= plugin.guns.damageScale(p, t);
            return Math.max(basic, d);
        }
        double d = meleeBase(k, c.weapon.getType());
        int sharp = c.weapon.getEnchantmentLevel(Enchantment.SHARPNESS);
        if (sharp > 0) d += 0.5 * sharp + 0.5;
        if (t != null) {
            int smite = c.weapon.getEnchantmentLevel(Enchantment.SMITE), bane = c.weapon.getEnchantmentLevel(Enchantment.BANE_OF_ARTHROPODS);
            if (smite > 0 && Tag.ENTITY_TYPES_SENSITIVE_TO_SMITE.isTagged(t.getType())) d += 2.5 * smite;
            if (bane > 0 && Tag.ENTITY_TYPES_SENSITIVE_TO_BANE_OF_ARTHROPODS.isTagged(t.getType())) d += 2.5 * bane;
        }
        d = d * 0.6 + pr.rank * 0.15;
        if (t != null && plugin.dungeon.isDungeon(t.getWorld())) d *= plugin.dgear.bladeMult(c.weapon); // Abyssal Blade
        return Math.max(basic, d);
    }

    /** Vanilla attack damage (in half hearts) by material. */
    private static double meleeBase(Kind k, Material m) {
        String n = m.name();
        int tier = n.startsWith("WOODEN") || n.startsWith("GOLDEN") ? 0 : n.startsWith("STONE") || n.startsWith("COPPER") ? 1
                : n.startsWith("IRON") ? 2 : n.startsWith("DIAMOND") ? 3 : n.startsWith("NETHERITE") ? 4 : 2;
        return switch (k) {
            case SWORD -> 4 + tier;
            case SPEAR -> 3 + tier;
            case AXE -> tier == 0 ? 7 : tier == 4 ? 10 : 9;
            case MACE -> 6;
            case TRIDENT -> 9;
            default -> 1;
        };
    }

    private void shoot(Clone c, LivingEntity t) {
        Location from = c.body.getEyeLocation();
        Location to = plugin.storm.is(t) ? t.getLocation().add(0, t.getHeight() / 2, 0) : t.getEyeLocation().subtract(0, 0.3, 0);
        Vector d = to.toVector().subtract(from.toVector());
        double len = d.length();
        if (len < 0.1) return;
        d.multiply(1 / len);
        World w = from.getWorld();
        for (double s = 0.8; s < len; s += 0.6) w.spawnParticle(Particle.CRIT, from.clone().add(d.clone().multiply(s)), 1, 0, 0, 0, 0);
        w.spawnParticle(Particle.SMOKE, from.clone().add(d.clone().multiply(0.8)), 3, 0.05, 0.05, 0.05, 0.01);
        w.playSound(from, Sound.ENTITY_FIREWORK_ROCKET_BLAST, 0.7f, 1.6f);
    }

    // ---------------------------------------------------------------- weapons

    /** What kind of weapon this is for a clone (NONE = not one). */
    Kind kind(ItemStack it) {
        if (it == null || it.getType().isAir() || plugin.isTagged(it, "power")) return Kind.NONE;
        if (plugin.guns.gunTier(it) != null) return plugin.guns.def(it) != null ? Kind.GUN : Kind.NONE;
        String n = it.getType().name();
        if (n.endsWith("_SWORD")) return Kind.SWORD;
        if (n.endsWith("_SPEAR")) return Kind.SPEAR;
        if (n.endsWith("_AXE")) return Kind.AXE;
        if (it.getType() == Material.MACE) return Kind.MACE;
        if (it.getType() == Material.TRIDENT) return Kind.TRIDENT;
        return Kind.NONE;
    }

    private void arm(Clone c, ItemStack weapon) {
        c.kind = kind(weapon);
        c.weapon = c.kind == Kind.NONE ? null : weapon;
    }

    /** The weapon saved for clone i, or null. */
    ItemStack stored(Profile pr, int i) {
        if (i >= pr.cloneWeapons.size()) return null;
        String s = pr.cloneWeapons.get(i);
        if (s == null || s.isEmpty()) return null;
        try {
            return ItemStack.deserializeBytes(Base64.getDecoder().decode(s));
        } catch (RuntimeException e) {
            plugin.getLogger().warning("Couldn't read clone weapon " + i + " of " + pr.name + ": " + e.getMessage());
            return null;
        }
    }

    private void store(Profile pr, int i, ItemStack it) {
        while (pr.cloneWeapons.size() <= i) pr.cloneWeapons.add("");
        pr.cloneWeapons.set(i, it == null ? "" : Base64.getEncoder().encodeToString(it.serializeAsBytes()));
    }

    /**
     * Clone i of this player: hand it the weapon in your main hand (it gives you back the one it had), or with no
     * weapon in your hand, take its weapon back.
     */
    void swap(Player pl, int i) {
        Profile pr = plugin.profiles.get(pl);
        if (i < 0 || i >= pr.clones) return;
        PlayerInventory inv = pl.getInventory();
        ItemStack hand = inv.getItemInMainHand();
        ItemStack old = stored(pr, i);
        if (kind(hand) != Kind.NONE) {
            ItemStack give = hand.clone();
            give.setAmount(1);
            store(pr, i, give);
            if (hand.getAmount() > 1) {
                hand.setAmount(hand.getAmount() - 1);
                inv.setItemInMainHand(hand);
                if (old != null) giveBack(pl, old);
            } else inv.setItemInMainHand(old);
            pl.sendMessage(Component.text("Clone " + (i + 1) + " fights with ", NamedTextColor.AQUA).append(name(give))
                    .append(Component.text(old != null ? " now (you got its old weapon back)." : " now.", NamedTextColor.AQUA)));
            pl.playSound(pl.getLocation(), Sound.ITEM_ARMOR_EQUIP_NETHERITE, 0.8f, 1.2f);
        } else if (old != null) {
            store(pr, i, null);
            if (hand.getType().isAir()) inv.setItemInMainHand(old);
            else giveBack(pl, old);
            pl.sendMessage(Component.text("You took ", NamedTextColor.GRAY).append(name(old)).append(Component.text(" back from clone " + (i + 1) + ".", NamedTextColor.GRAY)));
            pl.playSound(pl.getLocation(), Sound.ITEM_ARMOR_EQUIP_GENERIC, 0.8f, 1);
        } else {
            plugin.deny(pl, "Hold a sword, axe, mace, trident, spear or gun to give it to a clone");
            return;
        }
        Clone c = live(pl, i);
        if (c != null) {
            arm(c, stored(pr, i));
            if (c.body != null) hold(c, c.weapon != null ? c.weapon : new ItemStack(Material.IRON_PICKAXE));
        }
    }

    /** Sneak + right-click on your own clone with a weapon (or an empty hand). True if that's what happened. */
    boolean handOver(Player pl, Entity body) {
        Clone c = of(body);
        if (c == null || !c.owner.equals(pl.getUniqueId())) return false;
        ItemStack hand = pl.getInventory().getItemInMainHand();
        if (kind(hand) == Kind.NONE && !hand.getType().isAir()) return false; // a power, gun use etc. carries on as usual
        swap(pl, c.index);
        return true;
    }

    /** Right-click on your own clone (not with a power or gun): its orders. True if that's what happened. */
    boolean openOrders(Player pl, Entity body) {
        Clone c = of(body);
        if (c == null || !c.owner.equals(pl.getUniqueId())) return false;
        ItemStack hand = pl.getInventory().getItemInMainHand();
        if (plugin.isTagged(hand, "power") || plugin.guns.gunTier(hand) != null) return false;
        cloneMenu(pl, c.index);
        return true;
    }

    private void giveBack(Player pl, ItemStack it) {
        plugin.storage.give(pl, it);
    }

    private static Component name(ItemStack it) {
        Component n = it.hasItemMeta() && it.getItemMeta().hasDisplayName() ? it.getItemMeta().displayName() : Component.translatable(it.translationKey());
        return n.colorIfAbsent(NamedTextColor.WHITE);
    }

    // ---------------------------------------------------------------- orders

    private Clone live(Player pl, int i) {
        List<Clone> l = clones.get(pl.getUniqueId());
        if (l != null) for (Clone c : l) if (c.index == i) return c;
        return null;
    }

    Formation formation(Profile pr) {
        try {
            return Formation.valueOf(pr.cloneFormation);
        } catch (IllegalArgumentException | NullPointerException e) {
            return Formation.BEHIND;
        }
    }

    /** The saved orders for clone i: {job, retreat %}. "Stay here" isn't kept between visits (the spot isn't). */
    private Object[] orders(Profile pr, int i) {
        Job job = Job.ALL;
        int retreat = 0;
        if (i < pr.cloneOrders.size()) {
            String[] s = pr.cloneOrders.get(i).split(":");
            try {
                job = Job.valueOf(s[0]);
            } catch (IllegalArgumentException e) {
                job = Job.ALL;
            }
            if (s.length > 1) try {
                retreat = Integer.parseInt(s[1]);
            } catch (NumberFormatException ignored) {
            }
        }
        if (job == Job.STAY) job = Job.ALL;
        return new Object[]{job, retreat};
    }

    private void loadOrders(Profile pr, Clone c) {
        Object[] o = orders(pr, c.index);
        c.job = (Job) o[0];
        c.retreatAt = (Integer) o[1];
    }

    private void saveOrders(Profile pr, int i, Job job, int retreat) {
        while (pr.cloneOrders.size() <= i) pr.cloneOrders.add("ALL:0");
        pr.cloneOrders.set(i, job.name() + ":" + retreat);
    }

    private void setJob(Player pl, Clone c, Job job, String why) {
        Profile pr = plugin.profiles.get(pl);
        c.job = job;
        c.anchor = job == Job.STAY && c.body != null ? c.body.getLocation() : null;
        c.target = null;
        c.mining = null;
        c.path.clear();
        c.shownName = "";
        saveOrders(pr, c.index, job, c.retreatAt);
        if (why != null) pl.sendMessage(Component.text("Clone " + (c.index + 1) + " " + why + ".", NamedTextColor.AQUA));
    }

    private void order(Player pl, int i, Job job) {
        Profile pr = plugin.profiles.get(pl);
        Clone c = live(pl, i);
        if (c != null) {
            setJob(pl, c, job, null);
            if (job == Job.STAY && c.anchor == null) c.anchor = pl.getLocation(); // knocked out: it holds where you are
        } else saveOrders(pr, i, job, (Integer) orders(pr, i)[1]);
        pl.playSound(pl.getLocation(), Sound.UI_BUTTON_CLICK, 0.6f, 1.2f);
    }

    private void retreat(Player pl, int i, int at) {
        Profile pr = plugin.profiles.get(pl);
        Clone c = live(pl, i);
        Job job = c != null ? c.job : (Job) orders(pr, i)[0];
        if (c != null) {
            c.retreatAt = at;
            if (at == 0) c.retreating = false;
        }
        saveOrders(pr, i, job, at);
        pl.playSound(pl.getLocation(), Sound.UI_BUTTON_CLICK, 0.6f, 1.2f);
    }

    // ---------------------------------------------------------------- menus

    private static ItemStack glow(ItemStack it, boolean on) {
        if (on) it.editMeta(m -> m.setEnchantmentGlintOverride(true));
        return it;
    }

    private List<Component> status(Player pl, Profile pr, int i) {
        List<Component> lore = new ArrayList<>();
        Clone c = live(pl, i);
        if (i >= max(pr)) lore.add(Component.text("Resting: rank up to bring it back", NamedTextColor.RED));
        else if (i >= active(pl, pr)) lore.add(Component.text("Waiting outside: this box only lets " + active(pl, pr) + " clones in", NamedTextColor.YELLOW));
        else if (c == null || c.body == null) lore.add(Component.text("Knocked out - back soon", NamedTextColor.RED));
        else if (c.downed()) lore.add(Component.text("DOWN - patch it up with a Field Dressing!", NamedTextColor.DARK_RED));
        else {
            lore.add(Component.text(String.format("Health: %.0f / %.0f", c.health, c.maxHealth), NamedTextColor.GREEN));
            if (c.wounds != null) {
                StringBuilder s = new StringBuilder("Blood " + Math.round(c.wounds.blood) + "%");
                if (!c.wounds.bleeding.isEmpty()) s.append(" • bleeding");
                if (c.wounds.legsOut()) s.append(" • crawling");
                else if (c.wounds.oneLeg()) s.append(" • limping");
                if (c.wounds.armsOut()) s.append(" • can't fight");
                lore.add(Component.text("✚ " + s, NamedTextColor.RED));
            }
            if (c.retreating) lore.add(Component.text("Pulling back to heal", NamedTextColor.GOLD));
        }
        Object[] o = c != null ? new Object[]{c.job, c.retreatAt} : orders(pr, i);
        lore.add(Component.text("Job: " + ((Job) o[0]).label, NamedTextColor.AQUA));
        int r = (Integer) o[1];
        lore.add(Component.text(r == 0 ? "Never pulls back" : "Pulls back under " + r + "% health", NamedTextColor.GRAY));
        return lore;
    }

    /** /clones: your clones (tap one for its orders and weapon) and the formation they follow you in. */
    void menu(Player pl) {
        Profile pr = plugin.profiles.get(pl);
        Menus.Menu m = plugin.menus.open(pl, 6, "Clones");
        plugin.menus.set(m, 4, Menus.item(Material.BOOK, Component.text("Your clones", NamedTextColor.AQUA).decorate(TextDecoration.BOLD),
                List.of(Component.text("Tap a clone: its job, weapon and", NamedTextColor.GRAY),
                        Component.text("when it pulls back to you.", NamedTextColor.GRAY),
                        Component.text("Right-click one of your clones too.", NamedTextColor.GRAY),
                        Component.text("Sneak + right-click with a weapon:", NamedTextColor.GRAY),
                        Component.text("hand it over.", NamedTextColor.GRAY),
                        Component.text("Knocked-out clones cost you 2 hearts.", NamedTextColor.DARK_GRAY),
                        Component.text("In the dungeon they bleed: patch them", NamedTextColor.DARK_GRAY),
                        Component.text("up like a teammate.", NamedTextColor.DARK_GRAY))), null);
        if (pr.clones == 0)
            plugin.menus.set(m, 13, Menus.item(Material.BARRIER, Component.text("No clones yet", NamedTextColor.RED),
                    List.of(Component.text("Make one in Workers & Clones", NamedTextColor.GRAY))), c -> plugin.menus.workers(pl));
        for (int i = 0; i < Math.min(pr.clones, MENU_SLOTS.length); i++) {
            int idx = i;
            ItemStack w = stored(pr, i);
            List<Component> lore = status(pl, pr, i);
            lore.add(Component.text(w == null ? "No weapon" : "Weapon: ", NamedTextColor.GRAY).append(w == null ? Component.empty() : name(w)));
            lore.add(Component.text("Tap: orders and weapon", NamedTextColor.GREEN));
            plugin.menus.set(m, MENU_SLOTS[i], tile(pl, idx, w, lore), c -> cloneMenu(pl, idx));
        }
        Formation now = formation(pr);
        Formation[] fs = Formation.values();
        for (int i = 0; i < fs.length; i++) {
            Formation f = fs[i];
            boolean on = f == now;
            plugin.menus.set(m, 47 + i, glow(Menus.item(f.icon, Component.text("Formation: " + f.label, on ? NamedTextColor.GOLD : NamedTextColor.YELLOW).decorate(TextDecoration.BOLD),
                    List.of(Component.text(f.description, NamedTextColor.GRAY), Component.text(on ? "In use" : "Tap: use this", on ? NamedTextColor.GOLD : NamedTextColor.GREEN))), on), c -> {
                pr.cloneFormation = f.name();
                pl.playSound(pl.getLocation(), Sound.UI_BUTTON_CLICK, 0.6f, 1.2f);
                menu(pl);
            });
        }
        plugin.menus.set(m, 45, Menus.item(Material.LEAD, Component.text("Everyone follow me", NamedTextColor.GREEN).decorate(TextDecoration.BOLD),
                List.of(Component.text("Clones told to stay come back", NamedTextColor.GRAY))), c -> {
            for (int i = 0; i < pr.clones; i++) {
                Clone cl = live(pl, i);
                if (cl != null ? cl.job == Job.STAY : false) order(pl, i, Job.ALL);
            }
            menu(pl);
        });
        plugin.menus.set(m, 53, Menus.item(Material.RED_BANNER, Component.text("Everyone stay here", NamedTextColor.RED).decorate(TextDecoration.BOLD),
                List.of(Component.text("Every clone holds the spot it's on", NamedTextColor.GRAY))), c -> {
            for (int i = 0; i < pr.clones; i++) order(pl, i, Job.STAY);
            menu(pl);
        });
        plugin.menus.set(m, 0, Menus.item(Material.ARROW, Component.text("Back", NamedTextColor.GRAY), List.of()), c -> plugin.menus.workers(pl));
        pl.openInventory(m.inv);
    }

    private ItemStack tile(Player pl, int idx, ItemStack w, List<Component> lore) {
        ItemStack icon;
        if (w != null) {
            icon = w.clone();
            icon.editMeta(meta -> {
                meta.displayName(Component.text("Clone " + (idx + 1), NamedTextColor.AQUA).decorate(TextDecoration.BOLD).decoration(TextDecoration.ITALIC, false));
                List<Component> l = new ArrayList<>();
                for (Component line : lore) l.add(line.decoration(TextDecoration.ITALIC, false));
                meta.lore(l);
            });
        } else {
            icon = Menus.item(Material.PLAYER_HEAD, Component.text("Clone " + (idx + 1), NamedTextColor.AQUA).decorate(TextDecoration.BOLD), lore);
            icon.editMeta(org.bukkit.inventory.meta.SkullMeta.class, sm -> sm.setOwningPlayer(pl));
        }
        return icon;
    }

    /** One clone: its job, when it pulls back, and its weapon. */
    void cloneMenu(Player pl, int i) {
        Profile pr = plugin.profiles.get(pl);
        if (i < 0 || i >= pr.clones) return;
        Menus.Menu m = plugin.menus.open(pl, 4, "Clone " + (i + 1));
        Clone c = live(pl, i);
        Object[] o = c != null ? new Object[]{c.job, c.retreatAt} : orders(pr, i);
        Job job = (Job) o[0];
        int retreat = (Integer) o[1];
        ItemStack w = stored(pr, i);
        plugin.menus.set(m, 4, tile(pl, i, w, status(pl, pr, i)), null);
        Job[] jobs = Job.values();
        for (int j = 0; j < jobs.length; j++) {
            Job jb = jobs[j];
            boolean on = jb == job;
            List<Component> lore = new ArrayList<>(List.of(Component.text(jb.description, NamedTextColor.GRAY)));
            if (jb == Job.STAY) lore.add(Component.text("Comes back if you go far or change world", NamedTextColor.DARK_GRAY));
            lore.add(Component.text(on ? "Doing this now" : "Tap: do this", on ? NamedTextColor.GOLD : NamedTextColor.GREEN));
            plugin.menus.set(m, 11 + j, glow(Menus.item(jb.icon, Component.text(jb.label, on ? NamedTextColor.GOLD : NamedTextColor.YELLOW).decorate(TextDecoration.BOLD), lore), on), cl -> {
                order(pl, i, jb);
                cloneMenu(pl, i);
            });
        }
        int[] levels = {0, 25, 50};
        Material[] icons = {Material.IRON_CHESTPLATE, Material.GOLDEN_APPLE, Material.POTION};
        for (int j = 0; j < levels.length; j++) {
            int lv = levels[j];
            boolean on = lv == retreat;
            plugin.menus.set(m, 20 + j, glow(Menus.item(icons[j], Component.text(lv == 0 ? "Never pull back" : "Pull back under " + lv + "% health", on ? NamedTextColor.GOLD : NamedTextColor.YELLOW).decorate(TextDecoration.BOLD),
                    List.of(Component.text(lv == 0 ? "Fights until it's knocked out" : "Runs back behind you to heal (faster),", NamedTextColor.GRAY),
                            Component.text(lv == 0 ? "" : "and comes back when it's healed", NamedTextColor.GRAY),
                            Component.text(on ? "In use" : "Tap: use this", on ? NamedTextColor.GOLD : NamedTextColor.GREEN))), on), cl -> {
                retreat(pl, i, lv);
                cloneMenu(pl, i);
            });
        }
        List<Component> wl = new ArrayList<>();
        Clone probe = new Clone(pl.getUniqueId(), i);
        arm(probe, w);
        wl.add(Component.text(w == null ? "No weapon: uses a plain sword" : "Fights with this", NamedTextColor.GRAY));
        wl.add(Component.text(String.format("%.1f ❤ a %s every %.1f s", damage(pl, pr, probe, probe.kind, null) / 2,
                probe.kind == Kind.GUN ? "shot" : "hit", cooldown(probe, probe.kind) / 20.0), NamedTextColor.YELLOW));
        if (probe.kind == Kind.GUN) wl.add(Component.text("Shoots from up to 20 blocks, no bullets needed", NamedTextColor.GRAY));
        wl.add(Component.text(w == null ? "Tap: give it the weapon in your hand" : "Tap: swap with the weapon in your hand", NamedTextColor.GREEN));
        if (w != null) wl.add(Component.text("Tap with an empty hand: take it back", NamedTextColor.GREEN));
        ItemStack wi = w != null ? w.clone() : new ItemStack(Material.WOODEN_SWORD);
        wi.editMeta(meta -> {
            meta.displayName(Component.text("Weapon", NamedTextColor.AQUA).decorate(TextDecoration.BOLD).decoration(TextDecoration.ITALIC, false));
            List<Component> l = new ArrayList<>();
            for (Component line : wl) l.add(line.decoration(TextDecoration.ITALIC, false));
            meta.lore(l);
        });
        plugin.menus.set(m, 24, wi, cl -> {
            swap(pl, i);
            cloneMenu(pl, i);
        });
        plugin.menus.set(m, 31, Menus.item(Material.ARROW, Component.text("Back", NamedTextColor.GRAY), List.of()), cl -> menu(pl));
        pl.openInventory(m.inv);
    }

    int count(Player p) {
        List<Clone> l = clones.get(p.getUniqueId());
        return l == null ? 0 : l.size();
    }
}
