package net.moddedrealms.box;

import io.papermc.paper.datacomponent.item.ResolvableProfile;
import java.util.ArrayList;
import java.util.Base64;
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
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.util.BoundingBox;
import org.bukkit.util.Vector;

/**
 * Clones: copies of you, with your skin and name. They follow you, mine the cube you're standing by (paying you
 * half of what you'd get), and fight with you: the Ore Golem, the Wither Storm (once you've joined that fight), bank
 * guards when you're the robber, any mob that goes for you, dungeon and Rift mobs and bosses, and other players and
 * their clones in the Battle Pit. A clone that's knocked out comes back after 20 seconds.
 *
 * <p>You can give each clone a weapon (a sword, axe, mace, trident, spear or gun) from /clones, or by sneaking and
 * right-clicking it. It fights with it (guns shoot from a distance and never need bullets) and keeps it until you take
 * it back. Weapons are saved with your profile, so they're there next time.
 */
final class Clones {

    static final double SPEED = 0.24; // blocks a tick, a bit faster than walking so they keep up
    private static final int[] MENU_SLOTS = {10, 11, 12, 14, 15, 16};

    enum Kind {
        NONE, SWORD, SPEAR, AXE, MACE, TRIDENT, GUN
    }

    static final class Clone {
        final UUID owner;
        final int index;
        Mannequin body;
        double health = 20;
        long backAt;
        String mode = "follow";
        Location goal;
        Block mining;
        LivingEntity target;
        int swing;
        ItemStack weapon; // given by the owner, null = a plain sword when fighting
        Kind kind = Kind.NONE;

        Clone(UUID owner, int index) {
            this.owner = owner;
            this.index = index;
        }
    }

    private final BoxPlugin plugin;
    private final Map<UUID, List<Clone>> clones = new HashMap<>();
    private int tick;

    Clones(BoxPlugin plugin) {
        this.plugin = plugin;
    }

    int max(Profile p) {
        return p.rank < 3 ? 0 : Math.min(6, 1 + p.rank / 6);
    }

    double cost(int owned) {
        return 5000 * Math.pow(5, owned);
    }

    boolean isClone(Entity e) {
        return e instanceof Mannequin && "clone".equals(e.getPersistentDataContainer().get(plugin.tag, PersistentDataType.STRING));
    }

    Clone of(Entity e) {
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
        for (int i = 0; i < Math.min(pr.clones, max(pr)); i++) {
            Clone c = new Clone(p.getUniqueId(), i);
            arm(c, stored(pr, i));
            spawn(p, c);
            l.add(c);
        }
        clones.put(p.getUniqueId(), l);
    }

    void offline(Player p) {
        List<Clone> l = clones.remove(p.getUniqueId());
        if (l != null) for (Clone c : l) if (c.body != null) c.body.remove();
    }

    void shutdown() {
        for (List<Clone> l : clones.values()) for (Clone c : l) if (c.body != null) c.body.remove();
        clones.clear();
    }

    private void spawn(Player p, Clone c) {
        Location at = p.getLocation().add(ThreadLocalRandom.current().nextDouble(-2, 2), 0, ThreadLocalRandom.current().nextDouble(-2, 2));
        at.setY(ground(at));
        c.health = 20 + plugin.profiles.get(p).rank * 0.5;
        c.target = null;
        c.mining = null;
        c.body = p.getWorld().spawn(at, Mannequin.class, m -> {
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
        p.getWorld().spawnParticle(Particle.CLOUD, at.clone().add(0, 1, 0), 15, 0.3, 0.6, 0.3, 0.02);
    }

    /** Somebody hurt a clone. */
    void damage(Entity body, double amount, Player by) {
        Clone c = of(body);
        if (c == null || c.body == null) return;
        c.health -= amount;
        body.getWorld().spawnParticle(Particle.DAMAGE_INDICATOR, body.getLocation().add(0, 1.5, 0), 3, 0.2, 0.2, 0.2);
        body.getWorld().playSound(body.getLocation(), Sound.ENTITY_PLAYER_HURT, 0.8f, 1);
        c.body.setVelocity(new Vector());
        if (c.health > 0) return;
        body.getWorld().spawnParticle(Particle.POOF, body.getLocation().add(0, 1, 0), 30, 0.3, 0.6, 0.3, 0.05);
        c.body.remove();
        c.body = null;
        c.backAt = System.currentTimeMillis() + 20_000;
        Player owner = Bukkit.getPlayer(c.owner);
        if (owner != null) owner.sendActionBar(Component.text("One of your clones was knocked out! It's back in 20s", NamedTextColor.RED));
        if (by != null) by.sendActionBar(Component.text("Clone knocked out!", NamedTextColor.GOLD));
    }

    /** Every tick. */
    void tick() {
        tick++;
        long now = System.currentTimeMillis();
        for (Map.Entry<UUID, List<Clone>> e : clones.entrySet()) {
            Player p = Bukkit.getPlayer(e.getKey());
            if (p == null || (p.getWorld() != plugin.world && !plugin.dungeon.isDungeon(p.getWorld()))) continue;
            Profile pr = plugin.profiles.get(p);
            for (Clone c : e.getValue()) {
                if (c.body == null || !c.body.isValid()) {
                    if (now >= c.backAt) spawn(p, c);
                    continue;
                }
                if (c.body.getWorld() != p.getWorld() || c.body.getLocation().distanceSquared(p.getLocation()) > 40 * 40) {
                    Location to = p.getLocation().add(ThreadLocalRandom.current().nextDouble(-2, 2), 0, ThreadLocalRandom.current().nextDouble(-2, 2));
                    to.setY(ground(to));
                    c.body.teleport(to);
                    c.mining = null;
                    c.target = null;
                }
                if ((tick + c.index) % 20 == 0) think(p, pr, c);
                move(c);
                act(p, pr, c);
            }
        }
    }

    // ---------------------------------------------------------------- deciding what to do

    private void think(Player p, Profile pr, Clone c) {
        Location pl = p.getLocation();
        LivingEntity t = pickTarget(p, c);
        if (t != null) {
            if (t != c.target) c.swing = Math.max(c.swing, cooldown(c) - 6); // a new fight: first hit comes quickly
            c.mode = "fight";
            c.target = t;
            c.mining = null;
            hold(c, c.weapon != null ? c.weapon : new ItemStack(sword(pr)));
            return;
        }
        c.target = null;
        Mines.Mine m = nearMine(pl, pr);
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
        double a = Math.toRadians(pl.getYaw() + 140 + c.index * 25);
        c.goal = pl.clone().add(-Math.sin(a) * (2.2 + c.index * 0.6), 0, Math.cos(a) * (2.2 + c.index * 0.6));
        hold(c, c.weapon != null ? c.weapon : new ItemStack(Material.IRON_PICKAXE));
    }

    /**
     * What to fight: first anything going for the owner, then what it's already fighting if that's still near the
     * owner, then the boss nearest the owner (the Ore Golem, the Wither Storm, a dungeon or Rift boss), then the
     * nearest mob or Pit enemy.
     */
    private LivingEntity pickTarget(Player p, Clone c) {
        Location pl = p.getLocation();
        if (plugin.dungeon.isDungeon(pl.getWorld()) && plugin.dungeon.inSafe(pl)) return null; // hits from the safe area don't count
        LivingEntity attacker = null, big = null, near = null;
        double da = 16 * 16, db = 30 * 30, dn = 14 * 14;
        Location cl = c.body.getLocation();
        for (Entity e : pl.getWorld().getNearbyEntities(pl, 30, 30, 30)) {
            if (!(e instanceof LivingEntity t) || !valid(p, t)) continue;
            double fromOwner = flat(t.getLocation(), pl);
            if (t instanceof Mob mob && p.equals(mob.getTarget())) {
                if (fromOwner < da) {
                    da = fromOwner;
                    attacker = t;
                }
            } else if (big(t)) {
                if (fromOwner < db) {
                    db = fromOwner;
                    big = t;
                }
            } else if (fromOwner < 20 * 20) {
                double d = t.getLocation().distanceSquared(cl);
                if (d < dn) {
                    dn = d;
                    near = t;
                }
            }
        }
        if (attacker != null) return attacker;
        if (c.target != null && valid(p, c.target) && flat(c.target.getLocation(), pl) < 12 * 12) return c.target; // still by the owner: keep at it
        return big != null ? big : near;
    }

    /** Can this owner's clones go for `t`? */
    private boolean valid(Player p, LivingEntity t) {
        if (t == null || t == p || !t.isValid() || t.isDead() || t.getWorld() != p.getWorld()) return false;
        if (plugin.golem.is(t)) return true;
        if (plugin.storm.is(t)) return plugin.storm.fighting(p); // only once you've joined that fight: hitting it puts you in
        if (plugin.bank.isGuard(t)) return p.getUniqueId().equals(plugin.bank.robber);
        if (plugin.powers.summonOwner(t) != null) return false;
        if (plugin.dungeon.isDungeon(t.getWorld())) return plugin.canTarget(p, t); // dungeon and Rift mobs and bosses
        if (t instanceof Player || isClone(t)) return plugin.inPit(p.getLocation()) && plugin.inPit(t.getLocation()) && plugin.canTarget(p, t);
        return t instanceof Monster && t.getWorld() == plugin.world && !t.getPersistentDataContainer().has(plugin.tag);
    }

    private boolean big(LivingEntity t) {
        return plugin.golem.is(t) || plugin.storm.is(t) || plugin.bosses.isBoss(t);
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
            if (dx * dx + dz * dz < 13 * 13 && Math.abs(l.getY() - (m.y + Mines.HEIGHT / 2.0)) < 12) return m;
        }
        return null;
    }

    private Block pickBlock(Mines.Mine m) {
        int h = Mines.SIZE / 2;
        for (int tries = 0; tries < 12; tries++) {
            int x = m.cx + ThreadLocalRandom.current().nextInt(-h, h + 1), z = m.cz + ThreadLocalRandom.current().nextInt(-h, h + 1);
            for (int y = m.y + Mines.HEIGHT - 1; y >= m.y; y--) {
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

    /** Where to stand: in the clone's own world (the Box world's ground finder only looks at the Box world). */
    private double ground(Location l) {
        World w = l.getWorld();
        if (w == plugin.world) return plugin.groundAt(l);
        int x = l.getBlockX(), z = l.getBlockZ(), top = Math.min(w.getMaxHeight() - 1, (int) Math.floor(l.getY()) + 1);
        // from one block up (a step), not three, so dungeon ceilings aren't taken for the floor
        for (int y = top; y > Math.max(w.getMinHeight(), top - 24); y--)
            if (!w.getBlockAt(x, y, z).isPassable()) return y + 1;
        return l.getY();
    }

    private void move(Clone c) {
        Location at = c.body.getLocation();
        Location goal = c.goal;
        double stop = c.mode.equals("mine") ? 0.1 : 1.0;
        LivingEntity t = c.mode.equals("fight") ? c.target : null;
        if (t != null && (!t.isValid() || t.getWorld() != at.getWorld())) {
            c.target = t = null;
            c.mode = "follow";
        }
        if (t != null) {
            double half = t.getBoundingBox().getWidthX() / 2;
            if (c.kind == Kind.GUN || big(t)) { // circle it: bosses are big, and shooters keep their distance
                double r = c.kind == Kind.GUN ? Math.max(6, half + 4) : half + 1.6;
                double a = c.index * 1.05 + tick / 200.0;
                goal = t.getLocation().add(Math.cos(a) * r, 0, Math.sin(a) * r);
                stop = 0.3;
            } else {
                goal = t.getLocation();
                stop = half + (c.kind == Kind.TRIDENT || c.kind == Kind.SPEAR ? 1.8 : 1.1);
            }
        }
        if (goal == null) return;
        if (goal.getWorld() != at.getWorld()) { // left over from before the owner changed world
            c.goal = null;
            c.target = null;
            return;
        }
        Vector d = goal.toVector().subtract(at.toVector()).setY(0);
        double dist = d.length();
        Location next = at.clone();
        if (dist > stop) next.add(d.normalize().multiply(Math.min(SPEED, dist - stop)));
        double ground = ground(next);
        if (ground > at.getY() + 1.2 && !c.mode.equals("mine")) ground = at.getY(); // a wall: don't climb it, slide
        next.setY(at.getY() + Math.max(-0.5, Math.min(0.6, ground - at.getY())));
        Location look = t != null ? t.getEyeLocation() : c.mining != null ? c.mining.getLocation().add(0.5, 0.5, 0.5) : goal;
        Vector face = look.toVector().subtract(next.toVector().add(new Vector(0, 1.6, 0)));
        if (face.lengthSquared() > 0.01) next.setDirection(face);
        c.body.teleport(next);
    }

    // ---------------------------------------------------------------- fighting and mining

    private void act(Player p, Profile pr, Clone c) {
        c.swing++;
        Location at = c.body.getLocation();
        switch (c.mode) {
            case "fight" -> {
                LivingEntity t = c.target;
                if (t == null || !t.isValid() || t.isDead() || t.getWorld() != at.getWorld()) {
                    c.target = null;
                    return;
                }
                if (c.swing < cooldown(c) || gap(c, t) > reach(c)) return;
                boolean storm = plugin.storm.is(t);
                if (c.kind == Kind.GUN && !storm && !c.body.hasLineOfSight(t)) return;
                c.swing = 0;
                double dmg = damage(p, pr, c, t);
                if (c.kind == Kind.GUN) shoot(c, t);
                else c.body.swingMainHand();
                plugin.hurt(p, t, dmg);
                if (c.kind == Kind.MACE) { // a slam: everything close to what it hit takes half
                    t.getWorld().spawnParticle(Particle.EXPLOSION, t.getLocation(), 1);
                    t.getWorld().playSound(t.getLocation(), Sound.ITEM_MACE_SMASH_GROUND, 0.8f, 1);
                    for (LivingEntity o : plugin.targets(p, t.getLocation(), 3)) if (o != t && valid(p, o)) plugin.hurt(p, o, dmg * 0.5);
                }
                int fire = c.weapon == null || c.kind == Kind.GUN ? 0 : c.weapon.getEnchantmentLevel(Enchantment.FIRE_ASPECT);
                if (fire > 0 && t.isValid() && !big(t) && !(t instanceof Player)) t.setFireTicks(Math.max(t.getFireTicks(), 80 * fire));
            }
            case "mine" -> {
                if (c.swing < 24) return;
                if (c.mining != null && c.mining.getWorld() != at.getWorld()) c.mining = null;
                if (c.mining == null || c.mining.getLocation().add(0.5, 1, 0.5).distanceSquared(at) > 2.5) return;
                c.swing = 0;
                Mines.Mine m = plugin.mines.at(c.mining.getX(), c.mining.getY(), c.mining.getZ());
                Material type = c.mining.getType();
                if (m == null || !m.isMineBlock(type)) {
                    c.mining = null;
                    return;
                }
                c.body.swingMainHand();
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

    private double reach(Clone c) {
        return switch (c.kind) {
            case GUN -> 20;
            case TRIDENT, SPEAR -> 3.4;
            default -> 2.4;
        };
    }

    /** Ticks between hits. */
    private int cooldown(Clone c) {
        return switch (c.kind) {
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

    /** One hit or shot from this clone (before the target's own armour and Box's damage rules). t may be null (menu). */
    private double damage(Player p, Profile pr, Clone c, LivingEntity t) {
        double basic = 2 + pr.rank * 0.15;
        if (c.kind == Kind.NONE) return basic;
        if (c.kind == Kind.GUN) {
            TwGun g = plugin.guns.def(c.weapon);
            if (g == null) return basic;
            double d = g.damage * Math.max(1, g.pellets) * 0.4 + pr.rank * 0.1;
            if (t instanceof Player) d *= plugin.guns.damageScale(p, t);
            return Math.max(basic, d);
        }
        double d = meleeBase(c.kind, c.weapon.getType());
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
        List<Clone> l = clones.get(pl.getUniqueId());
        if (l != null) for (Clone c : l) if (c.index == i) {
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

    private static void giveBack(Player pl, ItemStack it) {
        for (ItemStack left : pl.getInventory().addItem(it).values()) pl.getWorld().dropItemNaturally(pl.getLocation(), left);
    }

    private static Component name(ItemStack it) {
        Component n = it.hasItemMeta() && it.getItemMeta().hasDisplayName() ? it.getItemMeta().displayName() : Component.translatable(it.translationKey());
        return n.colorIfAbsent(NamedTextColor.WHITE);
    }

    /** /clones: a tile per clone; tap it to give it the weapon in your hand or take its weapon back. */
    void menu(Player pl) {
        Profile pr = plugin.profiles.get(pl);
        Menus.Menu m = plugin.menus.open(pl, 3, "Clone Weapons");
        plugin.menus.set(m, 4, Menus.item(Material.BOOK, Component.text("Give your clones weapons", NamedTextColor.AQUA).decorate(TextDecoration.BOLD),
                List.of(Component.text("Hold a sword, axe, mace, trident, spear", NamedTextColor.GRAY),
                        Component.text("or gun, then tap a clone below.", NamedTextColor.GRAY),
                        Component.text("Tap with an empty hand to take it back.", NamedTextColor.GRAY),
                        Component.text("Or sneak + right-click one of your clones.", NamedTextColor.GRAY),
                        Component.text("Clones fight bosses, dungeon mobs, the", NamedTextColor.DARK_GRAY),
                        Component.text("Ore Golem and the Wither Storm with you.", NamedTextColor.DARK_GRAY))), null);
        if (pr.clones == 0)
            plugin.menus.set(m, 13, Menus.item(Material.BARRIER, Component.text("No clones yet", NamedTextColor.RED),
                    List.of(Component.text("Make one in Workers & Clones", NamedTextColor.GRAY))), c -> plugin.menus.workers(pl));
        int active = max(pr);
        for (int i = 0; i < Math.min(pr.clones, MENU_SLOTS.length); i++) {
            int idx = i;
            ItemStack w = stored(pr, i);
            Clone probe = new Clone(pl.getUniqueId(), i);
            arm(probe, w);
            List<Component> lore = new ArrayList<>();
            lore.add(Component.text(w == null ? "No weapon: uses a plain sword" : "Fights with this", NamedTextColor.GRAY));
            lore.add(Component.text(String.format("%.1f ❤ a %s every %.1f s", damage(pl, pr, probe, null) / 2,
                    probe.kind == Kind.GUN ? "shot" : "hit", cooldown(probe) / 20.0), NamedTextColor.YELLOW));
            if (probe.kind == Kind.GUN) lore.add(Component.text("Shoots from up to 20 blocks, no bullets needed", NamedTextColor.GRAY));
            if (i >= active) lore.add(Component.text("Resting: rank up to bring it back", NamedTextColor.RED));
            lore.add(Component.text(w == null ? "Tap: give it the weapon in your hand" : "Tap: swap with the weapon in your hand", NamedTextColor.GREEN));
            if (w != null) lore.add(Component.text("Tap with an empty hand: take it back", NamedTextColor.GREEN));
            ItemStack icon;
            if (w != null) {
                icon = w.clone();
                icon.editMeta(meta -> {
                    meta.displayName(Component.text("Clone " + (idx + 1) + " • ", NamedTextColor.AQUA).decorate(TextDecoration.BOLD).append(name(w).decoration(TextDecoration.BOLD, false))
                            .decoration(TextDecoration.ITALIC, false));
                    List<Component> l = new ArrayList<>();
                    for (Component line : lore) l.add(line.decoration(TextDecoration.ITALIC, false));
                    meta.lore(l);
                });
            } else {
                icon = Menus.item(Material.PLAYER_HEAD, Component.text("Clone " + (idx + 1), NamedTextColor.AQUA).decorate(TextDecoration.BOLD), lore);
                icon.editMeta(org.bukkit.inventory.meta.SkullMeta.class, sm -> sm.setOwningPlayer(pl));
            }
            plugin.menus.set(m, MENU_SLOTS[i], icon, c -> {
                swap(pl, idx);
                menu(pl);
            });
        }
        plugin.menus.set(m, 22, Menus.item(Material.ARROW, Component.text("Back", NamedTextColor.GRAY), List.of()), c -> plugin.menus.workers(pl));
        pl.openInventory(m.inv);
    }

    int count(Player p) {
        List<Clone> l = clones.get(p.getUniqueId());
        return l == null ? 0 : l.size();
    }
}
