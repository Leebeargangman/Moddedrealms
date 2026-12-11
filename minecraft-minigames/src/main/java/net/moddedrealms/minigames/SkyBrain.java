package net.moddedrealms.minigames;

import java.util.concurrent.ThreadLocalRandom;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.block.Block;
import org.bukkit.block.Chest;
import org.bukkit.damage.DamageSource;
import org.bukkit.damage.DamageType;
import org.bukkit.entity.Arrow;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Mannequin;
import org.bukkit.inventory.EntityEquipment;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.util.Vector;

/**
 * A bot playing Sky Islands: it loots its own chest (sometimes the middle's too), then walks straight at the nearest
 * enemy, putting blocks down over the gaps like a player bridging. Close up it fights with its sword (or bow from
 * further away), eats golden apples when hurt, and gets angrier in sudden death.
 */
final class SkyBrain {

    private enum Goal { LOOT, MIDDLE, HUNT }

    private final SkyIslands game;
    private final Participant me;
    private final Bot bot;
    private final double skill;
    private final ThreadLocalRandom r = ThreadLocalRandom.current();

    private Goal goal = Goal.LOOT;
    private Block chest;
    private Participant target;
    private long nextTarget, nextSwing, nextShot, nextRegen, waitUntil, nextPlace, calmUntil, hurtAt = -1000;
    private double damage = 1;
    private int blocks, apples, arrows;
    private boolean bow;
    private Material blockType = Material.OAK_PLANKS;
    private Location last;
    private int stuck;

    SkyBrain(SkyIslands game, Participant me) {
        this.game = game;
        this.me = me;
        this.bot = me.bot;
        this.skill = me.bot.skill;
    }

    void start(int island) {
        blocks = 16;
        blockType = SkyIslands.WOOL[island % SkyIslands.WOOL.length];
        int[] c = SkyIslands.islandAt(island);
        Block best = null;
        double bd = 1e9;
        for (Block b : game.chests) {
            double d = Math.hypot(b.getX() - game.origin.getBlockX() - c[0], b.getZ() - game.origin.getBlockZ() - c[1]);
            if (d < bd) {
                bd = d;
                best = b;
            }
        }
        chest = bd < SkyIslands.ISLAND_R + 2 ? best : null;
        goal = chest != null ? Goal.LOOT : Goal.HUNT;
        waitUntil = game.t + 10 + r.nextInt(30); // look around for a moment first
        // gear up before going after anyone, so a round isn't over before a real player has opened their chest
        calmUntil = game.t + 20L * (15 + r.nextInt(20));
    }

    void hitBy(Participant attacker) {
        hurtAt = game.t;
        if (attacker != null && attacker.alive && r.nextDouble() < 0.7) {
            target = attacker;
            if (goal != Goal.LOOT) goal = Goal.HUNT;
        }
    }

    void tick(long t) {
        Mannequin m = bot.body();
        if (m == null || !me.alive) return;
        Location l = m.getLocation();
        if (t >= nextRegen) {
            nextRegen = t + 80;
            if (m.getHealth() < 20) m.setHealth(Math.min(20, m.getHealth() + 1));
            if (m.getHealth() < 8 && apples > 0) {
                apples--;
                m.setHealth(Math.min(20, m.getHealth() + 4));
                m.setAbsorptionAmount(4);
                l.getWorld().playSound(l, Sound.ENTITY_GENERIC_EAT, 1f, 1f);
            }
        }
        if (t < waitUntil) {
            bot.stop();
            return;
        }
        switch (goal) {
            case LOOT -> {
                if (chest == null || chest.getType() != Material.CHEST) {
                    afterLoot();
                    return;
                }
                Location c = chest.getLocation().add(0.5, 0, 0.5);
                if (flat(l, c) < 1.8) {
                    bot.lookAt(c);
                    bot.stop();
                    loot(chest);
                    waitUntil = t + 40 + r.nextInt(40); // a player takes a few seconds in a chest
                    afterLoot();
                } else walk(l, c, Bot.WALK);
            }
            case MIDDLE -> {
                Block near = nearestChest(l, true);
                if (near == null) {
                    goal = Goal.HUNT;
                    return;
                }
                Location c = near.getLocation().add(0.5, 0, 0.5);
                if (flat(l, c) < 1.8) {
                    bot.lookAt(c);
                    loot(near);
                    waitUntil = t + 15 + r.nextInt(15);
                    if (nearestChest(l, true) == null || r.nextBoolean()) goal = Goal.HUNT;
                } else walk(l, c, Bot.SPRINT);
                fightIfClose(t, l);
            }
            case HUNT -> hunt(t, l);
        }
    }

    private void afterLoot() {
        goal = r.nextDouble() < 0.35 + skill * 0.3 ? Goal.MIDDLE : Goal.HUNT;
        nextTarget = 0;
    }

    private void hunt(long t, Location l) {
        if (target == null || !target.alive || target.gone || t >= nextTarget) {
            target = nearestEnemy(l);
            nextTarget = t + 60 + r.nextInt(40);
        }
        if (target == null) {
            bot.stop();
            return;
        }
        Location tl = target.loc();
        if (tl == null) {
            target = null;
            return;
        }
        double d = l.distance(tl);
        if (t < calmUntil && t - hurtAt > 100 && d > 9) {
            // still gearing up: stay home, look around, fight only whoever comes close
            if (r.nextInt(40) == 0) bot.lookAt(tl.clone().add(0, 1.4, 0));
            bot.stop();
            return;
        }
        // a bow from a distance
        if (bow && arrows > 0 && d > 7 && d < 24 && t >= nextShot && game.graceOver()) {
            Mannequin m = bot.body();
            if (m != null && m.hasLineOfSight(tl.clone().add(0, 1, 0))) {
                shoot(m, tl, d);
                nextShot = t + 30 + r.nextInt(30);
                bot.stop();
                return;
            }
        }
        if (d > 2.6) walk(l, tl, d > 6 ? Bot.SPRINT : Bot.WALK);
        else {
            // circle a little instead of standing still
            bot.lookAt(tl.clone().add(0, 1.4, 0));
            float yaw = bot.yaw + (r.nextBoolean() ? 90 : -90);
            if (safeAhead(l, yaw) && r.nextDouble() < 0.5) bot.moveYaw(yaw, Bot.WALK * 0.6);
            else bot.stop();
        }
        fightIfClose(t, l);
    }

    private void fightIfClose(long t, Location l) {
        if (target == null || !target.alive || !game.graceOver()) {
            if (target == null) target = nearestEnemy(l);
            return;
        }
        Location tl = target.loc();
        if (tl == null || tl.distance(l) > 3.1) return;
        Location aim = tl.clone().add(0, 1.3, 0);
        bot.lookAt(aim);
        if (t < nextSwing || !bot.facing(aim, 40)) return;
        nextSwing = t + 10 + r.nextInt((int) (4 + (1 - skill) * 10));
        bot.swing();
        if (r.nextDouble() > 0.5 + 0.4 * skill) return;
        LivingEntity v = target.entity();
        Mannequin m = bot.body();
        if (v == null || m == null) return;
        v.damage(damage, DamageSource.builder(DamageType.MOB_ATTACK).withCausingEntity(m).withDirectEntity(m).build());
        // a sprint hit pushes a bit further, like a player's
        if (bot.movedLastTick > 0.2) {
            Vector push = tl.toVector().subtract(l.toVector()).setY(0);
            if (push.lengthSquared() > 1e-4) v.setVelocity(v.getVelocity().add(push.normalize().multiply(0.25)));
        }
    }

    private void shoot(Mannequin m, Location tl, double d) {
        bot.hold(Material.BOW);
        Location eye = m.getEyeLocation();
        Vector to = tl.clone().add(0, 1.2 + d * 0.012, 0).toVector().subtract(eye.toVector());
        double miss = (1 - skill) * 0.08;
        to.normalize().add(new Vector(r.nextGaussian() * miss, r.nextGaussian() * miss, r.nextGaussian() * miss));
        bot.lookAt(tl.clone().add(0, 1.2, 0));
        Arrow a = m.launchProjectile(Arrow.class, to.normalize().multiply(2.6));
        a.setPickupStatus(Arrow.PickupStatus.DISALLOWED);
        arrows--;
        m.getWorld().playSound(eye, Sound.ENTITY_ARROW_SHOOT, 1f, 1f);
        game.plugin.getServer().getScheduler().runTaskLater(game.plugin, () -> bot.hold(sword()), 15L);
    }

    private Material swordFor(double dmg) {
        return dmg >= 7 ? Material.DIAMOND_SWORD : dmg >= 6 ? Material.IRON_SWORD : dmg >= 5 ? Material.STONE_SWORD : dmg >= 4 ? Material.WOODEN_SWORD : Material.AIR;
    }

    private Material sword() {
        return swordFor(damage);
    }

    /** Walk toward a spot, bridging over gaps and stepping up blocks on the way. */
    private void walk(Location l, Location to, double speed) {
        double dx = to.getX() - l.getX(), dz = to.getZ() - l.getZ();
        double d = Math.hypot(dx, dz);
        if (d < 0.3) {
            bot.stop();
            return;
        }
        dx /= d;
        dz /= d;
        Mannequin m = bot.body();
        boolean ground = m != null && m.isOnGround();
        int standY = (int) Math.floor(l.getY() - 0.01); // the block under the feet
        Block ahead = l.getWorld().getBlockAt((int) Math.floor(l.getX() + dx * 0.75), standY, (int) Math.floor(l.getZ() + dz * 0.75));
        Block under = l.getWorld().getBlockAt(l.getBlockX(), standY, l.getBlockZ());
        if (ground && under.getType().isAir() && blocks > 0 && game.inArena(under.getLocation())) place(under);
        if (ahead.getType().isAir()) {
            if (!ground) {
                bot.moveToward(to.getX(), to.getZ(), speed);
                return;
            }
            if (blocks <= 0 || !game.inArena(ahead.getLocation())) {
                bot.stop(); // no blocks: don't walk off
                return;
            }
            if (game.t < nextPlace) {
                bot.stop(); // a block at a time, at a player's pace
                return;
            }
            place(ahead);
            nextPlace = game.t + 5 + (int) ((1 - skill) * 6);
            speed = Math.min(speed, Bot.WALK * 0.7); // bridging is slower
        }
        Block feet = ahead.getRelative(0, 1, 0);
        if (feet.getType().isSolid() && feet.getRelative(0, 1, 0).isPassable() && feet.getRelative(0, 2, 0).isPassable()) bot.jump();
        bot.moveToward(to.getX(), to.getZ(), speed);
        if (last != null && l.distanceSquared(last) < 0.0004) {
            if (++stuck > 25) {
                bot.jump();
                stuck = 0;
            }
        } else stuck = 0;
        last = l;
    }

    private void place(Block b) {
        if (!b.getType().isAir()) return;
        b.setType(blockType, false);
        blocks--;
        bot.swing();
        b.getWorld().playSound(b.getLocation(), Sound.BLOCK_WOOL_PLACE, 0.8f, 1f);
    }

    private boolean safeAhead(Location l, float yaw) {
        double rad = Math.toRadians(yaw);
        int standY = (int) Math.floor(l.getY() - 0.01); // the block under the feet
        Block b = l.getWorld().getBlockAt((int) Math.floor(l.getX() - Math.sin(rad) * 0.9), standY, (int) Math.floor(l.getZ() + Math.cos(rad) * 0.9));
        return !b.getType().isAir();
    }

    private Participant nearestEnemy(Location l) {
        Participant best = null;
        double bd = 1e9;
        for (Participant p : game.alive()) {
            if (p == me) continue;
            Location pl = p.loc();
            if (pl == null || pl.getWorld() != l.getWorld()) continue;
            double d = pl.distanceSquared(l) * (p.isBot() ? 1.15 : 1.0);
            if (d < bd) {
                bd = d;
                best = p;
            }
        }
        return best;
    }

    private Block nearestChest(Location l, boolean middleOnly) {
        Block best = null;
        double bd = 1e9;
        for (Block b : game.chests) {
            if (b.getType() != Material.CHEST) continue;
            double fromMiddle = Math.hypot(b.getX() - game.origin.getBlockX(), b.getZ() - game.origin.getBlockZ());
            if (middleOnly && fromMiddle > SkyIslands.CENTER_R + 2) continue;
            if (b.getState() instanceof Chest c && c.getBlockInventory().isEmpty()) continue;
            double d = b.getLocation().distanceSquared(l);
            if (d < bd) {
                bd = d;
                best = b;
            }
        }
        return best;
    }

    private static double flat(Location a, Location b) {
        return Math.hypot(a.getX() - b.getX(), a.getZ() - b.getZ());
    }

    /** Take what's useful from a chest, like a player would, and wear it. */
    private void loot(Block b) {
        if (!(b.getState() instanceof Chest c)) return;
        Inventory inv = c.getBlockInventory();
        Mannequin m = bot.body();
        if (m == null) return;
        EntityEquipment eq = m.getEquipment();
        b.getWorld().playSound(b.getLocation(), Sound.BLOCK_CHEST_OPEN, 0.6f, 1f);
        for (int i = 0; i < inv.getSize(); i++) {
            ItemStack it = inv.getItem(i);
            if (it == null) continue;
            Material t = it.getType();
            String n = t.name();
            boolean take = true;
            if (n.endsWith("_SWORD")) {
                double dmg = switch (t) {
                    case WOODEN_SWORD -> 4;
                    case STONE_SWORD -> 5;
                    case IRON_SWORD -> 6;
                    case DIAMOND_SWORD -> 7;
                    default -> 4;
                };
                if (dmg > damage) damage = dmg;
            } else if (n.endsWith("_AXE")) {
                if (damage < 4) damage = 4;
            } else if (n.endsWith("_HELMET")) take = wear(eq.getHelmet(), it, x -> eq.setHelmet(x));
            else if (n.endsWith("_CHESTPLATE")) take = wear(eq.getChestplate(), it, x -> eq.setChestplate(x));
            else if (n.endsWith("_LEGGINGS")) take = wear(eq.getLeggings(), it, x -> eq.setLeggings(x));
            else if (n.endsWith("_BOOTS")) take = wear(eq.getBoots(), it, x -> eq.setBoots(x));
            else if (t == Material.OAK_PLANKS || t == Material.COBBLESTONE || n.endsWith("_WOOL")) blocks += it.getAmount();
            else if (t == Material.GOLDEN_APPLE) apples += it.getAmount();
            else if (t == Material.BOW) bow = true;
            else if (t == Material.ARROW) arrows += it.getAmount();
            else take = r.nextBoolean();
            if (take) inv.setItem(i, null);
        }
        bot.hold(sword());
    }

    private static boolean wear(ItemStack now, ItemStack it, java.util.function.Consumer<ItemStack> set) {
        if (now != null && !now.getType().isAir() && tier(now.getType()) >= tier(it.getType())) return false;
        set.accept(it.clone());
        return true;
    }

    private static int tier(Material m) {
        String n = m.name();
        if (n.startsWith("DIAMOND")) return 4;
        if (n.startsWith("IRON")) return 3;
        if (n.startsWith("CHAINMAIL")) return 2;
        if (n.startsWith("LEATHER")) return 1;
        return 0;
    }
}
