package net.moddedrealms.box;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Color;
import org.bukkit.FluidCollisionMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.util.RayTraceResult;
import org.bukkit.util.Vector;

/**
 * TrenchWar's bullets, ported: every round is simulated with muzzle velocity, drag and gravity and ray-traced each
 * tick so it can't skip through anything. Rounds punch through thin cover (glass, leaves, fences, doors, wool...),
 * glance off walls at shallow angles, slow down in water, hit softer when they've slowed, and land on a body part:
 * head (headshot multiplier), torso (can find the heart, a lung or the spine), arms and legs (less damage).
 */
final class Ballistics {

    static final double VELOCITY_SCALE = 0.35, GRAVITY = 0.05, ARM = 0.55, LEG = 0.65;
    private static final Particle.DustOptions TRACER = new Particle.DustOptions(Color.fromRGB(255, 196, 92), 0.9f);
    private static final Particle.DustOptions TRAIL = new Particle.DustOptions(Color.fromRGB(200, 200, 200), 0.45f);

    enum Limb { HEAD, TORSO, LEFT_ARM, RIGHT_ARM, LEFT_LEG, RIGHT_LEG;

        boolean arm() {
            return this == LEFT_ARM || this == RIGHT_ARM;
        }

        boolean leg() {
            return this == LEFT_LEG || this == RIGHT_LEG;
        }

        String label() {
            return name().toLowerCase(Locale.ROOT).replace('_', ' ');
        }
    }

    static final class Bullet {
        final World world;
        Vector pos, vel;
        final Player shooter;
        final TwGun gun;
        final Location origin;
        final double muzzleSpeed;
        double traveled, dmgMult = 1;
        int penetration, age;
        boolean dead;
        final boolean tracer;
        final Set<UUID> passed = new HashSet<>();

        Bullet(Location from, Vector vel, Player shooter, TwGun gun, boolean tracer) {
            this.world = from.getWorld();
            this.pos = from.toVector();
            this.vel = vel;
            this.shooter = shooter;
            this.gun = gun;
            this.origin = from.clone();
            this.muzzleSpeed = vel.length();
            this.penetration = gun.penetration;
            this.tracer = tracer;
            passed.add(shooter.getUniqueId());
        }
    }

    private final BoxPlugin plugin;
    private final List<Bullet> bullets = new ArrayList<>();

    Ballistics(BoxPlugin plugin) {
        this.plugin = plugin;
    }

    void fire(Bullet b) {
        if (bullets.size() < 2000) bullets.add(b);
        step(b); // the first stretch straight away, so point-blank shots land this tick
    }

    void tick() {
        for (int i = 0; i < bullets.size(); i++) {
            Bullet b = bullets.get(i);
            if (b.dead) continue;
            try {
                step(b);
            } catch (RuntimeException ex) {
                b.dead = true;
                plugin.getLogger().warning("Bullet error: " + ex);
            }
        }
        bullets.removeIf(b -> b.dead);
    }

    static boolean penetrable(Material m) {
        String n = m.name();
        if (n.startsWith("IRON_")) return false;
        return n.contains("GLASS") || n.endsWith("LEAVES") || n.endsWith("_FENCE") || n.endsWith("_FENCE_GATE") || n.endsWith("_DOOR")
                || n.endsWith("_TRAPDOOR") || n.endsWith("_CARPET") || n.endsWith("_WOOL") || n.contains("BANNER") || m == Material.HAY_BLOCK
                || m == Material.SNOW_BLOCK || m == Material.LADDER || m == Material.SCAFFOLDING || m == Material.COBWEB;
    }

    private void step(Bullet b) {
        double speed = b.vel.length();
        if (speed < 0.4 || b.traveled > b.gun.range || ++b.age > 200 || b.shooter == null || !b.shooter.isOnline()) {
            b.dead = true;
            return;
        }
        Vector dir = b.vel.clone().multiply(1.0 / speed);
        Vector start = b.pos.clone();
        double remaining = Math.min(speed, b.gun.range - b.traveled + 0.5);
        Vector end = start.clone().add(dir.clone().multiply(remaining));
        if (!b.world.isChunkLoaded(end.getBlockX() >> 4, end.getBlockZ() >> 4) || end.getY() < b.world.getMinHeight()) {
            b.dead = true;
            return;
        }
        int guard = 0;
        while (remaining > 1e-3 && guard++ < 8 && !b.dead) {
            Vector segStart = start.clone();
            RayTraceResult r = b.world.rayTrace(segStart.toLocation(b.world), dir, remaining, FluidCollisionMode.NEVER, true, 0.1,
                    e -> e instanceof LivingEntity le && !b.passed.contains(e.getUniqueId()) && plugin.canTarget(b.shooter, le));
            if (r == null) {
                Vector segEnd = segStart.clone().add(dir.clone().multiply(remaining));
                trail(b, segStart, segEnd);
                b.traveled += remaining;
                start = segEnd;
                break;
            }
            Vector hit = r.getHitPosition();
            double len = hit.distance(segStart);
            trail(b, segStart, hit);
            b.traveled += len;
            remaining -= len;
            if (r.getHitEntity() instanceof LivingEntity le) {
                boolean through = hitEntity(b, le, hit);
                b.passed.add(le.getUniqueId());
                if (!through) {
                    b.dead = true;
                    break;
                }
                start = hit;
                continue;
            }
            Block block = r.getHitBlock();
            if (block == null) {
                b.dead = true;
                break;
            }
            if (b.penetration > 0 && penetrable(block.getType())) {
                b.penetration--;
                b.dmgMult *= 0.75;
                impact(block, hit, 4, 0.5f);
                Vector p = hit.clone();
                double walked = 0;
                while (walked < 1.8 && inside(block, p)) {
                    p.add(dir.clone().multiply(0.1));
                    walked += 0.1;
                }
                start = p;
                remaining -= walked;
                b.traveled += walked;
                continue;
            }
            BlockFace face = r.getHitBlockFace();
            if (face != null && b.gun.pellets == 1 && b.dmgMult > 0.3) {
                Vector n = face.getDirection();
                double dot = dir.dot(n);
                if (Math.abs(dot) < 0.26 && ThreadLocalRandom.current().nextDouble() < 0.55) {
                    dir = dir.clone().subtract(n.clone().multiply(2 * dot)).normalize();
                    speed *= 0.55;
                    b.vel = dir.clone().multiply(speed);
                    b.dmgMult *= 0.45;
                    remaining *= 0.55;
                    Location at = hit.toLocation(b.world);
                    b.world.spawnParticle(Particle.CRIT, at, 6, 0.05, 0.05, 0.05, 0.25);
                    b.world.playSound(at, Sound.ENTITY_ARROW_HIT, 0.6f, 1.8f);
                    start = hit.clone().add(dir.clone().multiply(0.05));
                    continue;
                }
            }
            impact(block, hit, 7, 0.7f);
            b.dead = true;
        }
        if (b.dead) return;
        b.pos = start;
        b.vel.multiply(b.gun.drag);
        b.vel.setY(b.vel.getY() - GRAVITY);
        Block in = b.world.getBlockAt(b.pos.getBlockX(), b.pos.getBlockY(), b.pos.getBlockZ());
        if (in.getType() == Material.WATER) {
            b.vel.multiply(0.2);
            b.world.spawnParticle(Particle.BUBBLE, b.pos.toLocation(b.world), 6, 0.1, 0.1, 0.1, 0.02);
        }
    }

    private static boolean inside(Block block, Vector p) {
        return p.getBlockX() == block.getX() && p.getBlockY() == block.getY() && p.getBlockZ() == block.getZ();
    }

    /** Where on the body a round landed (TrenchWar's rule). */
    static Limb locate(LivingEntity le, Vector hit) {
        double h = le.getHeight();
        double f = (hit.getY() - le.getLocation().getY()) / h;
        if (!(le instanceof Player)) return le.getHeight() >= 1.2 && hit.getY() >= le.getEyeLocation().getY() - 0.28 ? Limb.HEAD : Limb.TORSO;
        if (f >= 0.79) return Limb.HEAD;
        double yaw = Math.toRadians(le.getBodyYaw());
        Vector right = new Vector(-Math.cos(yaw), 0, -Math.sin(yaw));
        Location loc = le.getLocation();
        double lateral = (hit.getX() - loc.getX()) * right.getX() + (hit.getZ() - loc.getZ()) * right.getZ();
        if (f < 0.42) return lateral >= 0 ? Limb.RIGHT_LEG : Limb.LEFT_LEG;
        if (Math.abs(lateral) > 0.2) return lateral >= 0 ? Limb.RIGHT_ARM : Limb.LEFT_ARM;
        return Limb.TORSO;
    }

    /** True = the round carries on through. */
    private boolean hitEntity(Bullet b, LivingEntity le, Vector hit) {
        Limb limb = locate(le, hit);
        boolean head = limb == Limb.HEAD;
        double mult = head ? b.gun.headMult : limb.arm() ? ARM : limb.leg() ? LEG : 1;
        Medical.Organ organ = limb == Limb.TORSO && le instanceof Player ? Medical.rollOrgan() : null;
        if (organ != null) mult *= organ.mult;
        double ratio = b.vel.length() / Math.max(1e-6, b.muzzleSpeed);
        double falloff = Math.max(b.gun.minDamage, Math.min(1.0, ratio * ratio));
        double dmg = b.gun.damage * b.dmgMult * falloff * mult * plugin.guns.damageScale(b.shooter, le);
        boolean wasAlive = !le.isDead();
        Medical.Hit before = le instanceof Player v0 ? plugin.medical.before(v0) : null;
        plugin.hurt(b.shooter, le, dmg);
        if (le instanceof Player v && !v.isDead() && plugin.medical.tookIt(v, before)) plugin.medical.wound(v, limb, dmg, organ); // no wound if nothing got through
        Location at = hit.toLocation(b.world);
        b.world.spawnParticle(Particle.BLOCK, at, 10, 0.1, 0.1, 0.1, Material.REDSTONE_BLOCK.createBlockData());
        if (b.shooter.isOnline()) {
            b.shooter.playSound(b.shooter.getLocation(), head ? Sound.BLOCK_ANVIL_LAND : Sound.ENTITY_ARROW_HIT_PLAYER, head ? 0.35f : 0.6f, head ? 2f : 1.2f);
            if (head) b.shooter.sendActionBar(Component.text("HEADSHOT", NamedTextColor.RED));
            else if (organ != null) b.shooter.sendActionBar(Component.text("Hit: " + organ.label, NamedTextColor.GRAY));
            if (wasAlive && le.isDead() && !(le instanceof Player)) b.shooter.playSound(b.shooter.getLocation(), Sound.ENTITY_PLAYER_ATTACK_CRIT, 0.8f, 0.8f);
        }
        // full-power rifle rounds can pass through a body
        if (b.penetration >= 2 && !head) {
            b.penetration -= 2;
            b.dmgMult *= 0.45;
            return true;
        }
        return false;
    }

    private void impact(Block block, Vector hit, int count, float vol) {
        Location at = hit.toLocation(block.getWorld());
        block.getWorld().spawnParticle(Particle.BLOCK, at, count, 0.05, 0.05, 0.05, block.getBlockData());
        block.getWorld().playSound(at, block.getBlockSoundGroup().getHitSound(), vol, 1.2f);
    }

    private void trail(Bullet b, Vector a, Vector c) {
        double len = a.distance(c);
        if (len < 0.01) return;
        Vector d = c.clone().subtract(a).multiply(1 / len);
        double stepLen = b.tracer ? 0.6 : 1.6;
        for (double s = 0.5; s < len; s += stepLen)
            b.world.spawnParticle(Particle.DUST, a.clone().add(d.clone().multiply(s)).toLocation(b.world), 1, 0, 0, 0, 0, b.tracer ? TRACER : TRAIL);
    }

    void clear() {
        bullets.clear();
    }
}
