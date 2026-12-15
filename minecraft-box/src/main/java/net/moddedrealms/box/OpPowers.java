package net.moddedrealms.box;

import io.papermc.paper.datacomponent.item.ResolvableProfile;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
import org.bukkit.block.Block;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Mannequin;
import org.bukkit.entity.Player;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.scheduler.BukkitRunnable;
import org.bukkit.util.RayTraceResult;
import org.bukkit.util.Transformation;
import org.bukkit.util.Vector;
import org.joml.AxisAngle4f;
import org.joml.Vector3f;

/**
 * The Cosmic, Godly and Omega powers. They hit far harder than the old ones and some of them mine (paying like your
 * own mining, but less), which is why they only work in the bigger boxes: Cosmic from Box 5, Godly from Box 10,
 * Omega from Box 15. Anything they start stops if you leave for a smaller box.
 */
final class OpPowers {

    private final BoxPlugin plugin;
    private final Map<UUID, Long> flightUntil = new HashMap<>();

    OpPowers(BoxPlugin plugin) {
        this.plugin = plugin;
    }

    boolean cast(Player p, Power pw, int s) {
        World w = p.getWorld();
        switch (pw) {
            case BLACK_HOLE -> {
                switch (s) {
                    case 0 -> vortex(p, plugin.powers.targetBlock(p, 30), 6, 60, 10, 4, 0.35);
                    case 1 -> dash(p, 2.2, Particle.REVERSE_PORTAL, 14);
                    case 2 -> vortex(p, p.getLocation(), 7, 160, 20, 3, 0.25);
                    case 3 -> {
                        Location at = plugin.powers.targetBlock(p, 25);
                        vortex(p, at, 10, 30, 30, 0, 0.6);
                        later(p, pw, 30, () -> {
                            boom(at, Particle.REVERSE_PORTAL, 8);
                            for (LivingEntity t : plugin.targets(p, at, 8)) {
                                hurt(p, t, 30);
                                push(t, t.getLocation().toVector().subtract(at.toVector()).normalize().multiply(1.6).setY(0.6));
                            }
                            w.playSound(at, Sound.ENTITY_WARDEN_SONIC_BOOM, 1, 0.6f);
                        });
                    }
                    default -> {
                        return false;
                    }
                }
            }
            case METEOR_LORD -> {
                switch (s) {
                    case 0 -> meteor(p, pw, plugin.powers.targetBlock(p, 40), 1, 16, 3, 2);
                    case 1 -> dash(p, 2.0, Particle.FLAME, 10);
                    case 2 -> {
                        Location c = plugin.powers.targetBlock(p, 35);
                        for (int i = 0; i < 12; i++) {
                            Location at = c.clone().add(rnd(10), 0, rnd(10));
                            at.setY(plugin.groundAt(at));
                            plugin.getServer().getScheduler().runTaskLater(plugin, () -> {
                                if (p.isOnline() && allowed(p, pw)) meteor(p, pw, at, 0.6, 9, 2.5, 1);
                            }, i * 5L);
                        }
                    }
                    case 3 -> meteor(p, pw, plugin.powers.targetBlock(p, 45), 4, 45, 9, 4);
                    default -> {
                        return false;
                    }
                }
            }
            case STAR_FORGER -> {
                switch (s) {
                    case 0 -> {
                        RayTraceResult r = ray(p, 40);
                        Location end = r != null ? r.getHitPosition().toLocation(w) : p.getEyeLocation().add(p.getEyeLocation().getDirection().multiply(40));
                        line(p.getEyeLocation(), end, Particle.END_ROD);
                        if (r != null && r.getHitEntity() instanceof LivingEntity t) hurt(p, t, 18);
                        for (LivingEntity t : plugin.targets(p, end, 2)) hurt(p, t, 6);
                        w.playSound(p.getLocation(), Sound.ENTITY_ILLUSIONER_CAST_SPELL, 1, 1.6f);
                    }
                    case 1 -> {
                        Set<UUID> hit = new HashSet<>();
                        Location c = p.getLocation();
                        repeat(p, pw, 20, 1, t -> {
                            double rad = 1 + t * 0.5;
                            ring(c, rad, Particle.END_ROD);
                            for (LivingEntity e : plugin.targets(p, c, rad + 0.6)) {
                                if (!hit.add(e.getUniqueId()) || e.getLocation().distance(c) < rad - 1.2) continue;
                                hurt(p, e, 16);
                                push(e, e.getLocation().toVector().subtract(c.toVector()).normalize().multiply(1.2).setY(0.5));
                            }
                        });
                        w.playSound(c, Sound.BLOCK_BEACON_POWER_SELECT, 1, 1.5f);
                    }
                    case 2 -> repeat(p, pw, 60, 4, t -> {
                        Location eye = p.getEyeLocation();
                        RayTraceResult r = w.rayTraceBlocks(eye, eye.getDirection(), 30);
                        Location end = r != null ? r.getHitPosition().toLocation(w) : eye.clone().add(eye.getDirection().multiply(30));
                        line(eye, end, Particle.FLAME);
                        for (LivingEntity e : onLine(p, eye, end, 1.2)) hurt(p, e, 6);
                        if (t % 12 == 0) w.playSound(eye, Sound.BLOCK_FIRE_AMBIENT, 1, 1.4f);
                    });
                    case 3 -> {
                        Location c = plugin.powers.targetBlock(p, 35);
                        repeat(p, pw, 50, 5, t -> {
                            List<LivingEntity> near = plugin.targets(p, c, 12);
                            Location at = near.isEmpty() ? c.clone().add(rnd(8), 0, rnd(8)) : near.get(ThreadLocalRandom.current().nextInt(near.size())).getLocation();
                            w.strikeLightningEffect(at);
                            for (LivingEntity e : plugin.targets(p, at, 2.5)) hurt(p, e, 20);
                        });
                    }
                    default -> {
                        return false;
                    }
                }
            }
            case REALITY_WARPER -> {
                switch (s) {
                    case 0 -> {
                        Location from = p.getLocation();
                        RayTraceResult r = w.rayTraceBlocks(p.getEyeLocation(), p.getEyeLocation().getDirection(), 30);
                        Location to = r != null ? r.getHitPosition().toLocation(w).subtract(p.getEyeLocation().getDirection().multiply(1.2))
                                : p.getEyeLocation().add(p.getEyeLocation().getDirection().multiply(30));
                        to = CloneNav.standNear(to, 3);
                        if (to == null || !plugin.allowedArea(to)) {
                            plugin.deny(p, "Nowhere to blink to there");
                            return false;
                        }
                        to.setYaw(from.getYaw());
                        to.setPitch(from.getPitch());
                        plugin.antiCheat.exempt(p, 3000);
                        p.teleport(to);
                        for (Location l : new Location[]{from, to}) {
                            boom(l, Particle.WITCH, 2);
                            for (LivingEntity e : plugin.targets(p, l, 2.5)) hurt(p, e, 8);
                        }
                        w.playSound(to, Sound.ENTITY_ENDERMAN_TELEPORT, 1, 0.7f);
                    }
                    case 1 -> {
                        Location at = plugin.powers.targetBlock(p, 25);
                        boom(at, Particle.WITCH, 5);
                        for (LivingEntity e : plugin.targets(p, at, 5)) hurt(p, e, 20);
                        mine(p, at.clone().add(0, -1, 0), 3, 0.5, 200);
                        w.playSound(at, Sound.BLOCK_GLASS_BREAK, 1, 0.5f);
                    }
                    case 2 -> mirrors(p, pw);
                    case 3 -> {
                        p.setHealth(p.getAttribute(Attribute.MAX_HEALTH).getValue());
                        for (PotionEffectType bad : new PotionEffectType[]{PotionEffectType.POISON, PotionEffectType.WITHER, PotionEffectType.SLOWNESS,
                                PotionEffectType.WEAKNESS, PotionEffectType.BLINDNESS, PotionEffectType.DARKNESS, PotionEffectType.NAUSEA}) p.removePotionEffect(bad);
                        p.setFireTicks(0);
                        plugin.medical.clear(p);
                        p.addPotionEffect(new PotionEffect(PotionEffectType.RESISTANCE, 120, 1));
                        boom(p.getLocation(), Particle.TOTEM_OF_UNDYING, 6);
                        for (LivingEntity e : plugin.targets(p, p.getLocation(), 6)) hurt(p, e, 10);
                        w.playSound(p.getLocation(), Sound.ITEM_TOTEM_USE, 0.8f, 1.3f);
                    }
                    default -> {
                        return false;
                    }
                }
            }
            case WORLD_EATER -> {
                switch (s) {
                    case 0 -> {
                        Location at = plugin.powers.targetBlock(p, 20).add(0, -1, 0);
                        int n = mine(p, at, 3, 0.6, 150);
                        if (n == 0) for (LivingEntity e : plugin.targets(p, at, 3)) hurt(p, e, 20);
                        boom(at, Particle.SQUID_INK, 3);
                        w.playSound(at, Sound.ENTITY_GENERIC_EAT, 1.5f, 0.5f);
                    }
                    case 1 -> {
                        Vector look = p.getLocation().getDirection().setY(0).normalize();
                        for (LivingEntity e : plugin.targets(p, p.getLocation(), 10)) {
                            Vector to = e.getLocation().toVector().subtract(p.getLocation().toVector()).setY(0);
                            if (to.lengthSquared() < 0.01 || to.normalize().dot(look) < 0.5) continue;
                            hurt(p, e, 25);
                            push(e, look.clone().multiply(-0.9).setY(0.3));
                        }
                        for (double d = 1; d < 10; d += 0.7) {
                            Location l = p.getLocation().add(look.clone().multiply(d)).add(0, 1, 0);
                            w.spawnParticle(Particle.SQUID_INK, l, 3, d * 0.15, 0.3, d * 0.15, 0.02);
                        }
                        w.playSound(p.getLocation(), Sound.ENTITY_RAVAGER_ROAR, 1, 0.6f);
                    }
                    case 2 -> {
                        Location c = p.getLocation();
                        repeat(p, pw, 60, 20, t -> {
                            ring(c, 12, Particle.EXPLOSION);
                            for (LivingEntity e : plugin.targets(p, c, 12)) {
                                hurt(p, e, 12);
                                push(e, new Vector(0, 0.8, 0));
                            }
                            mineTop(p, c, 12, 0.4, 120);
                            w.playSound(c, Sound.ENTITY_GENERIC_EXPLODE, 1, 0.5f);
                        });
                    }
                    case 3 -> {
                        Mines.Mine m = nearestMine(p, 30);
                        for (LivingEntity e : plugin.targets(p, p.getLocation(), 8)) hurt(p, e, 30);
                        if (m == null) {
                            boom(p.getLocation(), Particle.SQUID_INK, 6);
                            return true;
                        }
                        int topY = topLayer(m);
                        if (topY < 0) return true;
                        int h = m.size / 2, n = 0;
                        Profile pr = plugin.profiles.get(p);
                        double total = 0;
                        for (int x = m.cx - h; x <= m.cx + h; x++)
                            for (int z = m.cz - h; z <= m.cz + h; z++) {
                                Block b = w.getBlockAt(x, topY, z);
                                if (!m.isMineBlock(b.getType())) continue;
                                if (!plugin.toughness.hit(b, m, Toughness.power(pr.rank) * 2)) continue;
                                double v = plugin.blockPay(p, pr, m, b.getType()) * 0.35;
                                pr.add(v);
                                pr.blocks++;
                                m.left--;
                                total += v;
                                n++;
                                b.setType(Material.AIR, false);
                            }
                        w.spawnParticle(Particle.SQUID_INK, new Location(w, m.cx + 0.5, topY + 0.5, m.cz + 0.5), 200, h, 0.5, h, 0.05);
                        w.playSound(p.getLocation(), Sound.ENTITY_ENDER_DRAGON_GROWL, 1, 0.7f);
                        p.sendActionBar(Component.text("Consumed " + n + " blocks: +" + Econ.money(total), NamedTextColor.GREEN));
                    }
                    default -> {
                        return false;
                    }
                }
            }
            case INFINITY -> {
                switch (s) {
                    case 0 -> {
                        Location eye = p.getEyeLocation();
                        Location end = eye.clone().add(eye.getDirection().multiply(50));
                        line(eye, end, Particle.END_ROD);
                        line(eye.clone().add(0, -0.15, 0), end, Particle.ELECTRIC_SPARK);
                        for (LivingEntity e : onLine(p, eye, end, 1.4)) hurt(p, e, 35);
                        w.playSound(eye, Sound.ENTITY_WARDEN_SONIC_BOOM, 0.8f, 1.6f);
                    }
                    case 1 -> {
                        flightUntil.put(p.getUniqueId(), System.currentTimeMillis() + 15_000);
                        plugin.antiCheat.exempt(p, 16_000);
                        p.setAllowFlight(true);
                        p.setFlying(true);
                        p.setFlySpeed(0.18f);
                        p.setVelocity(new Vector(0, 0.6, 0));
                        repeat(p, pw, 300, 2, t -> p.getWorld().spawnParticle(Particle.END_ROD, p.getLocation(), 3, 0.3, 0.1, 0.3, 0.01));
                        later(p, pw, 300, () -> endFlight(p));
                    }
                    case 2 -> {
                        for (LivingEntity e : plugin.targets(p, p.getLocation(), 15)) {
                            if (plugin.boxBosses.is(e)) plugin.boxBosses.freeze(e, 120);
                            else if (plugin.bots.is(e)) plugin.bots.freeze(e, 120);
                            else {
                                e.addPotionEffect(new PotionEffect(PotionEffectType.SLOWNESS, 120, 7));
                                e.addPotionEffect(new PotionEffect(PotionEffectType.JUMP_BOOST, 120, 128, false, false));
                                e.addPotionEffect(new PotionEffect(PotionEffectType.WEAKNESS, 120, 3));
                            }
                            e.getWorld().spawnParticle(Particle.SNOWFLAKE, e.getLocation().add(0, 1, 0), 30, 0.4, 0.8, 0.4, 0.01);
                        }
                        ring(p.getLocation(), 15, Particle.END_ROD);
                        w.playSound(p.getLocation(), Sound.BLOCK_BELL_RESONATE, 1, 0.5f);
                    }
                    case 3 -> {
                        Location c = p.getLocation();
                        repeat(p, pw, 30, 2, t -> ring(c, 14 - t * 0.45, Particle.END_ROD));
                        later(p, pw, 30, () -> {
                            w.spawnParticle(Particle.EXPLOSION_EMITTER, c, 6, 4, 1, 4);
                            boom(c, Particle.FIREWORK, 14);
                            for (LivingEntity e : plugin.targets(p, c, 14)) {
                                hurt(p, e, 60);
                                push(e, e.getLocation().toVector().subtract(c.toVector()).normalize().multiply(2).setY(0.9));
                            }
                            w.playSound(c, Sound.ENTITY_GENERIC_EXPLODE, 2, 0.4f);
                        });
                    }
                    default -> {
                        return false;
                    }
                }
            }
            default -> {
                return false;
            }
        }
        return true;
    }

    // ---------------------------------------------------------------- state

    /** Flying from the Infinity power right now. */
    boolean flying(Player p) {
        Long u = flightUntil.get(p.getUniqueId());
        return u != null && u > System.currentTimeMillis();
    }

    private void endFlight(Player p) {
        if (flightUntil.remove(p.getUniqueId()) == null || !p.isOnline()) return;
        p.setFlySpeed(0.1f);
        if (plugin.realms.tierOf(p) < 13 && p.getGameMode() == org.bukkit.GameMode.SURVIVAL) {
            p.setFlying(false);
            p.setAllowFlight(false);
        }
        plugin.antiCheat.exempt(p, 4000);
    }

    /** Left for a smaller box (or quit): stop what's running. */
    void stop(Player p) {
        endFlight(p);
    }

    private boolean allowed(Player p, Power pw) {
        return plugin.realms.tierOf(p) >= Realms.powerTier(pw.rarity) && pw == plugin.powers.effective(p);
    }

    // ---------------------------------------------------------------- building blocks

    private double level(Player p) {
        return 1 + 0.1 * (Math.max(1, plugin.profiles.get(p).powerLevel()) - 1);
    }

    private void hurt(Player p, LivingEntity t, double amount) {
        plugin.hurt(p, t, amount * level(p));
    }

    private void push(LivingEntity t, Vector v) {
        if (plugin.golem.is(t) || plugin.storm.is(t) || plugin.boxBosses.is(t) || plugin.clones.isClone(t) || plugin.bots.is(t)) return;
        if (t instanceof Player tp) plugin.antiCheat.exempt(tp, 3000);
        if (Double.isFinite(v.getX()) && Double.isFinite(v.getY()) && Double.isFinite(v.getZ())) t.setVelocity(v);
    }

    private static double rnd(double r) {
        return (ThreadLocalRandom.current().nextDouble() * 2 - 1) * r;
    }

    private interface Tick {
        void run(int t);
    }

    /** Runs fx every `every` ticks for `ticks`, as long as the power still works where the player is. */
    private void repeat(Player p, Power pw, int ticks, int every, Tick fx) {
        new BukkitRunnable() {
            int t = 0;

            @Override
            public void run() {
                if (t >= ticks || !p.isOnline() || !allowed(p, pw)) {
                    cancel();
                    return;
                }
                if (t % every == 0) fx.run(t);
                t++;
            }
        }.runTaskTimer(plugin, 0, 1);
    }

    private void later(Player p, Power pw, int ticks, Runnable r) {
        plugin.getServer().getScheduler().runTaskLater(plugin, () -> {
            if (p.isOnline() && (allowed(p, pw) || pw == Power.INFINITY)) r.run();
        }, ticks);
    }

    private void dash(Player p, double power, Particle trail, double damage) {
        plugin.antiCheat.exempt(p, 3000);
        p.setVelocity(p.getLocation().getDirection().setY(0).normalize().multiply(power).setY(0.25));
        p.getWorld().playSound(p.getLocation(), Sound.ENTITY_BREEZE_JUMP, 1, 0.8f);
        Set<UUID> hit = new HashSet<>();
        new BukkitRunnable() {
            int t = 0;

            @Override
            public void run() {
                if (++t > 12 || !p.isOnline()) {
                    cancel();
                    return;
                }
                p.getWorld().spawnParticle(trail, p.getLocation().add(0, 0.8, 0), 12, 0.3, 0.4, 0.3, 0.02);
                for (LivingEntity x : plugin.targets(p, p.getLocation(), 2.4)) if (hit.add(x.getUniqueId())) hurt(p, x, damage);
            }
        }.runTaskTimer(plugin, 1, 1);
    }

    /** A pull towards `at` for `ticks`, hurting what's in it every `every` ticks. */
    private void vortex(Player p, Location at, double r, int ticks, int every, double dmg, double pull) {
        Power pw = plugin.powers.effective(p);
        repeat(p, pw, ticks, 1, t -> {
            double a = t * 0.4;
            for (int i = 0; i < 3; i++) {
                double rr = r * ((t + i * 7) % 20) / 20.0;
                at.getWorld().spawnParticle(Particle.REVERSE_PORTAL, at.clone().add(Math.cos(a + i * 2.1) * rr, 0.6, Math.sin(a + i * 2.1) * rr), 3, 0.1, 0.2, 0.1, 0);
            }
            for (LivingEntity e : plugin.targets(p, at, r)) {
                Vector d = at.toVector().subtract(e.getLocation().toVector());
                if (d.lengthSquared() > 0.6) push(e, d.normalize().multiply(pull).setY(Math.max(0.05, e.getVelocity().getY())));
                if (dmg > 0 && t % every == 0) hurt(p, e, dmg);
            }
            if (t % 20 == 0) at.getWorld().playSound(at, Sound.BLOCK_PORTAL_AMBIENT, 0.8f, 1.6f);
        });
    }

    /** A meteor (a block falling from the sky) that lands at `at`: damage round it, and if it lands on a mine it mines it. */
    private void meteor(Player p, Power pw, Location at, double scale, double dmg, double r, int mineR) {
        World w = at.getWorld();
        Location from = at.clone().add(rnd(6), 18 + scale * 3, rnd(6));
        float s = (float) scale;
        BlockDisplay rock = w.spawn(from, BlockDisplay.class, d -> {
            d.setPersistent(false);
            d.setBlock(Material.MAGMA_BLOCK.createBlockData());
            d.setTeleportDuration(1);
            d.setTransformation(new Transformation(new Vector3f(-s / 2, -s / 2, -s / 2), new AxisAngle4f(), new Vector3f(s, s, s), new AxisAngle4f()));
            d.getPersistentDataContainer().set(plugin.tag, PersistentDataType.STRING, "fx");
        });
        int steps = 14 + (int) (scale * 2);
        Vector step = at.toVector().subtract(from.toVector()).multiply(1.0 / steps);
        w.spawnParticle(Particle.DUST, at, 20, r * 0.5, 0.05, r * 0.5, new Particle.DustOptions(org.bukkit.Color.RED, 1.5f));
        new BukkitRunnable() {
            int t = 0;

            @Override
            public void run() {
                if (!rock.isValid()) {
                    cancel();
                    return;
                }
                if (++t >= steps) {
                    cancel();
                    rock.remove();
                    boom(at, Particle.FLAME, r);
                    w.spawnParticle(Particle.EXPLOSION, at, (int) (2 + scale), r * 0.3, 0.3, r * 0.3);
                    w.playSound(at, Sound.ENTITY_GENERIC_EXPLODE, 1, (float) (1.3 - scale * 0.15));
                    if (!p.isOnline() || !allowed(p, pw)) return;
                    for (LivingEntity e : plugin.targets(p, at, r)) {
                        hurt(p, e, dmg);
                        e.setFireTicks(60);
                    }
                    mine(p, at.clone().add(0, -1, 0), mineR, 0.5, 120);
                    return;
                }
                Location l = rock.getLocation().add(step);
                rock.teleport(l);
                w.spawnParticle(Particle.FLAME, l, 4, 0.2 * scale, 0.2 * scale, 0.2 * scale, 0.02);
                w.spawnParticle(Particle.LARGE_SMOKE, l, 1, 0.1, 0.1, 0.1, 0.01);
            }
        }.runTaskTimer(plugin, 1, 1);
    }

    /** Four mirror images of you that pulse damage round them for 8 seconds. */
    private void mirrors(Player p, Power pw) {
        List<Mannequin> copies = new ArrayList<>();
        for (int i = 0; i < 4; i++) {
            double a = i * Math.PI / 2;
            Location at = CloneNav.standNear(p.getLocation().add(Math.cos(a) * 3, 0, Math.sin(a) * 3), 2);
            if (at == null) continue;
            copies.add(p.getWorld().spawn(at, Mannequin.class, m -> {
                m.setPersistent(false);
                m.getPersistentDataContainer().set(plugin.tag, PersistentDataType.STRING, "decoy");
                m.setProfile(ResolvableProfile.resolvableProfile(p.getPlayerProfile()));
                m.customName(Component.text(p.getName() + "?", NamedTextColor.LIGHT_PURPLE));
                m.setCustomNameVisible(true);
                m.setDescription(null);
                m.setInvulnerable(true);
                m.setImmovable(true);
                m.setGravity(false);
                m.setSilent(true);
            }));
        }
        p.getWorld().playSound(p.getLocation(), Sound.ENTITY_ILLUSIONER_MIRROR_MOVE, 1, 1);
        repeat(p, pw, 160, 20, t -> {
            for (Mannequin m : copies) {
                if (!m.isValid()) continue;
                ring(m.getLocation(), 3, Particle.WITCH);
                for (LivingEntity e : plugin.targets(p, m.getLocation(), 3)) hurt(p, e, 6);
            }
        });
        plugin.getServer().getScheduler().runTaskLater(plugin, () -> copies.forEach(Entity::remove), 162);
    }

    /** Mine blocks of mines within `r` of `c` that the player's rank allows; pays `share` of mining by hand. */
    int mine(Player p, Location c, double r, double share, int cap) {
        Profile pr = plugin.profiles.get(p);
        World w = c.getWorld();
        if (w != plugin.world) return 0;
        int R = (int) Math.ceil(r), n = 0;
        double total = 0;
        double strength = Toughness.power(pr.rank) * 2;
        outer:
        for (int dx = -R; dx <= R; dx++)
            for (int dy = -R; dy <= R; dy++)
                for (int dz = -R; dz <= R; dz++) {
                    if (dx * dx + dy * dy + dz * dz > r * r) continue;
                    Block b = w.getBlockAt(c.getBlockX() + dx, c.getBlockY() + dy, c.getBlockZ() + dz);
                    Mines.Mine m = plugin.mines.at(b.getX(), b.getY(), b.getZ());
                    if (m == null || !m.isMineBlock(b.getType()) || Mines.rankFor(m.n) > pr.rank) continue;
                    if (!plugin.toughness.hit(b, m, strength)) continue; // high-rank blocks take a couple of goes
                    double v = plugin.blockPay(p, pr, m, b.getType()) * share;
                    pr.add(v);
                    pr.blocks++;
                    m.left--;
                    total += v;
                    if (++n % 4 == 0) w.spawnParticle(Particle.BLOCK, b.getLocation().add(0.5, 0.5, 0.5), 6, 0.3, 0.3, 0.3, b.getBlockData());
                    b.setType(Material.AIR, false);
                    if (n >= cap) break outer;
                }
        if (n > 0) {
            w.playSound(c, Sound.BLOCK_STONE_BREAK, 1, 0.7f);
            p.sendActionBar(Component.text("+" + Econ.money(total) + " (" + n + " blocks)", NamedTextColor.GREEN));
        }
        return n;
    }

    /** The top block of each column of the mines round `c`. */
    private void mineTop(Player p, Location c, double r, double share, int cap) {
        int n = 0;
        for (Mines.Mine m : plugin.mines.list) {
            if (Math.hypot(m.cx - c.getX(), m.cz - c.getZ()) > r + m.size / 2.0) continue;
            int topY = topLayer(m);
            if (topY < 0) continue;
            int h = m.size / 2;
            for (int x = m.cx - h; x <= m.cx + h && n < cap; x += 2)
                for (int z = m.cz - h; z <= m.cz + h && n < cap; z += 2) n += mine(p, new Location(c.getWorld(), x, topY, z), 0.5, share, 1);
        }
    }

    private int topLayer(Mines.Mine m) {
        int h = m.size / 2;
        for (int y = m.y + m.height - 1; y >= m.y; y--)
            for (int x = m.cx - h; x <= m.cx + h; x += 3)
                for (int z = m.cz - h; z <= m.cz + h; z += 3)
                    if (m.isMineBlock(plugin.world.getBlockAt(x, y, z).getType())) return y;
        return -1;
    }

    private Mines.Mine nearestMine(Player p, double range) {
        Profile pr = plugin.profiles.get(p);
        Mines.Mine best = null;
        double bd = range * range;
        for (Mines.Mine m : plugin.mines.list) {
            if (Mines.rankFor(m.n) > pr.rank) continue;
            double d = Math.pow(m.cx + 0.5 - p.getLocation().getX(), 2) + Math.pow(m.cz + 0.5 - p.getLocation().getZ(), 2);
            if (d < bd) {
                bd = d;
                best = m;
            }
        }
        return best;
    }

    private RayTraceResult ray(Player p, double range) {
        return p.getWorld().rayTrace(p.getEyeLocation(), p.getEyeLocation().getDirection(), range, org.bukkit.FluidCollisionMode.NEVER, true, 0.8,
                e -> e instanceof LivingEntity le && e != p && plugin.canTarget(p, le));
    }

    private List<LivingEntity> onLine(Player p, Location a, Location b, double width) {
        List<LivingEntity> out = new ArrayList<>();
        Vector ab = b.toVector().subtract(a.toVector());
        double len = ab.length();
        if (len < 0.01) return out;
        Vector dir = ab.clone().multiply(1 / len);
        Location mid = a.clone().add(ab.clone().multiply(0.5));
        for (LivingEntity e : plugin.targets(p, mid, len / 2 + 3)) {
            Vector ap = e.getLocation().add(0, 1, 0).toVector().subtract(a.toVector());
            double t = ap.dot(dir);
            if (t < 0 || t > len) continue;
            double big = plugin.boxBosses.is(e) ? 3 : 0;
            if (ap.subtract(dir.clone().multiply(t)).length() <= width + big) out.add(e);
        }
        return out;
    }

    private static void line(Location a, Location b, Particle particle) {
        Vector d = b.toVector().subtract(a.toVector());
        double len = d.length();
        if (len < 0.01) return;
        d.multiply(1 / len);
        for (double i = 0; i < len; i += 0.5) a.getWorld().spawnParticle(particle, a.clone().add(d.clone().multiply(i)), 1, 0, 0, 0, 0);
    }

    private static void ring(Location c, double r, Particle particle) {
        int n = Math.max(12, (int) (r * 6));
        for (int i = 0; i < n; i++) {
            double a = i * Math.PI * 2 / n;
            c.getWorld().spawnParticle(particle, c.clone().add(Math.cos(a) * r, 0.3, Math.sin(a) * r), 1, 0, 0.05, 0, 0.01);
        }
    }

    private static void boom(Location c, Particle particle, double r) {
        c.getWorld().spawnParticle(particle, c.clone().add(0, 0.5, 0), (int) (20 + r * 15), r * 0.5, 0.6, r * 0.5, 0.05);
    }
}
