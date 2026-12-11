package net.moddedrealms.minigames;

import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.entity.Mannequin;

/**
 * A bot playing Hide and Seek. As a hider it picks a block that blends in with what's around a spot (hay next to
 * hay, a bookshelf by the bookshelves), runs there and keeps still; when it gets hit it runs somewhere else. Bad
 * hiders sometimes panic when a seeker walks close. As a seeker it walks round the village, notices hiders that move,
 * sometimes notices a block that doesn't belong, and taps props now and then like players do.
 */
final class HideBrain {

    private final HideSeek game;
    private final Participant me;
    private final Bot bot;
    private final double skill;
    private final ThreadLocalRandom r = ThreadLocalRandom.current();
    private Grid.Walker walk;
    private boolean seeker;

    // hider
    private int[] spot;
    private long panicCheck;

    // seeker
    private Participant target;
    private long targetUntil, nextLook, nextSwing, nextWander;
    private final Map<Participant, Long> ignore = new HashMap<>();

    HideBrain(HideSeek game, Participant me) {
        this.game = game;
        this.me = me;
        this.bot = me.bot;
        this.skill = me.bot.skill;
    }

    void start(boolean asSeeker) {
        walk = new Grid.Walker(game.grid);
        seeker = asSeeker;
        if (seeker) bot.hold(Material.AIR);
        else pickSpot(null);
    }

    void becomeSeeker() {
        seeker = true;
        walk.clear();
        target = null;
        nextWander = 0;
        bot.setNameVisible(false);
    }

    /** Got hit: run off somewhere away from whoever hit it. */
    void hurt(Location from) {
        if (seeker) return;
        pickSpot(from);
    }

    void tick(long t) {
        Mannequin m = bot.body();
        if (m == null || walk == null) return;
        Location l = m.getLocation();
        if (seeker) seekerTick(t, l);
        else hiderTick(t, l);
    }

    // ------------------------------------------------------------ hiding

    private void pickSpot(Location awayFrom) {
        Grid g = game.grid;
        int[] best = null;
        double bestScore = -1e9;
        for (int i = 0; i < 16; i++) {
            int[] c = g.randomWalkable();
            Material blend = blendAt(c[0], c[1]);
            double score = r.nextDouble() * 2;
            if (blend != null) score += 3 + skill * 2;
            if (!g.open(c[0], c[1])) score += 1.5; // against something
            double dc = Math.hypot(c[0] - 20, c[1] - 20);
            score += Math.min(dc, 14) / 6; // away from the plaza
            if (awayFrom != null) {
                Location cl = g.center(c[0], c[1]);
                score += Math.min(20, cl.distance(awayFrom)) / 3;
            }
            if (score > bestScore) {
                bestScore = score;
                best = c;
            }
        }
        spot = best;
        Material blend = best == null ? null : blendAt(best[0], best[1]);
        Material look = blend != null && r.nextDouble() < 0.5 + skill * 0.5 ? blend : HideSeek.PROPS[r.nextInt(HideSeek.PROPS.length)];
        game.changeDisguise(me, look);
        Mannequin m = bot.body();
        if (m != null && best != null) walk.goTo(m.getLocation(), best[0], best[1]);
    }

    /** The prop most like its surroundings at this spot (a block next to it), or null. */
    private Material blendAt(int x, int z) {
        Grid g = game.grid;
        for (int[] d : new int[][] {{1, 0}, {-1, 0}, {0, 1}, {0, -1}}) {
            Block b = g.world.getBlockAt(g.x0 + x + d[0], g.y + 1, g.z0 + z + d[1]);
            for (Material p : HideSeek.PROPS) if (b.getType() == p) return p;
        }
        return null;
    }

    private void hiderTick(long t, Location l) {
        if (walk.going()) {
            walk.step(bot, l, Bot.SPRINT);
            return;
        }
        bot.stop();
        // a nervous hider sometimes bolts when a seeker comes right up to it
        if (game.seeking() && t >= panicCheck) {
            panicCheck = t + 10;
            for (Participant s : game.seekers) {
                Location sl = s.loc();
                if (sl == null || sl.getWorld() != l.getWorld() || sl.distanceSquared(l) > 6.25) continue;
                if (r.nextDouble() < (1 - skill) * 0.12) {
                    pickSpot(sl);
                    return;
                }
            }
        }
    }

    // ------------------------------------------------------------ seeking

    private void seekerTick(long t, Location l) {
        if (!game.seeking()) {
            bot.stop();
            return;
        }
        if (bot.holding() != Material.IRON_SWORD) bot.hold(Material.IRON_SWORD);
        if (target != null && (!game.hider(target) || t > targetUntil)) {
            if (target != null && t > targetUntil) ignore.put(target, t + 200);
            target = null;
            walk.clear();
        }
        if (target == null && t >= nextLook) {
            nextLook = t + 8 + r.nextInt(8);
            target = notice(t, l);
            if (target != null) targetUntil = t + 160 + (long) (skill * 120);
        }
        if (target != null) {
            chase(t, l);
            return;
        }
        // wander the village, poking props now and then
        if (!walk.going() || t >= nextWander) {
            int[] c = game.grid.randomWalkable();
            walk.goTo(l, c[0], c[1]);
            nextWander = t + 200 + r.nextInt(200);
        }
        walk.step(bot, l, r.nextDouble() < 0.3 ? Bot.SPRINT : Bot.WALK);
        if (t >= nextSwing && r.nextDouble() < 0.02) {
            Block prop = nearProp(l);
            if (prop != null) {
                bot.lookAt(prop.getLocation().add(0.5, 0.5, 0.5));
                bot.swing();
                nextSwing = t + 20 + r.nextInt(40);
            }
        }
    }

    private Participant notice(long t, Location l) {
        Mannequin m = bot.body();
        if (m == null) return null;
        Participant best = null;
        double bestD = 1e9;
        for (Participant h : game.hiders()) {
            if (ignore.getOrDefault(h, 0L) > t) continue;
            Location hl = h.loc();
            if (hl == null || hl.getWorld() != l.getWorld()) continue;
            double d = hl.distance(l);
            if (d > 14) continue;
            HideSeek.Disguise dg = game.disguises.get(h);
            if (dg == null) continue;
            if (!m.hasLineOfSight(hl.clone().add(0, 1.2, 0))) continue;
            double chance;
            if (dg.locked == null) chance = 0.25 + 0.45 * skill; // moving blocks give themselves away
            else {
                if (d > 7) continue;
                chance = (0.03 + 0.06 * skill) * (d < 3.5 ? 2 : 1);
                Material blend = blendAround(hl);
                if (blend != dg.block) chance *= 1.8; // doesn't belong here
            }
            if (r.nextDouble() < chance && d < bestD) {
                bestD = d;
                best = h;
            }
        }
        return best;
    }

    private Material blendAround(Location l) {
        Block b = l.getBlock();
        for (int[] d : new int[][] {{1, 0}, {-1, 0}, {0, 1}, {0, -1}}) {
            Material m = b.getRelative(d[0], 0, d[1]).getType();
            for (Material p : HideSeek.PROPS) if (m == p) return p;
        }
        return null;
    }

    private void chase(long t, Location l) {
        Location tl = target.loc();
        if (tl == null) {
            target = null;
            return;
        }
        double d = Math.hypot(tl.getX() - l.getX(), tl.getZ() - l.getZ());
        Location aim = tl.clone().add(0, 0.5, 0);
        bot.lookAt(aim);
        if (d > 2.4) {
            int[] c = game.grid.cellOf(tl);
            if (!walk.going() || walk.goal == null || Math.abs(walk.goal[0] - c[0]) + Math.abs(walk.goal[1] - c[1]) > 1) walk.goTo(l, c[0], c[1]);
            if (!walk.step(bot, l, Bot.SPRINT)) bot.moveToward(tl.getX(), tl.getZ(), Bot.SPRINT);
        } else {
            bot.stop();
        }
        if (d < 3.3 && t >= nextSwing && bot.facing(aim, 35)) {
            bot.swing();
            nextSwing = t + 8 + r.nextInt((int) (6 + (1 - skill) * 10));
            if (r.nextDouble() < 0.55 + 0.4 * skill) game.hit(me, target);
        }
    }

    private Block nearProp(Location l) {
        Block feet = l.getBlock();
        for (int dx = -2; dx <= 2; dx++)
            for (int dz = -2; dz <= 2; dz++) {
                Block b = feet.getRelative(dx, 0, dz);
                for (Material p : HideSeek.PROPS) if (b.getType() == p) return b;
            }
        return null;
    }
}
