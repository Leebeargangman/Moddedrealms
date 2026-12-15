package net.moddedrealms.box;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;

import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;

/**
 * Blocks in higher-rank mines are tougher for everything that mines more than one block at a time: vehicles,
 * launchers and grenades, pickaxe enchant procs, OP powers and clones. Each hit adds strength / toughness to the
 * block's damage, shown as the normal cracks; the block breaks at 100%. Damage wears off after 30 seconds.
 * <p>
 * Toughness grows with the mine's rank (Box 1's mines, rank 20 and under: one hit whatever hits them; the rank 500 mines: 13) and strength
 * with the rank of the tool (a vehicle's or launcher's unlock rank, the player's rank for powers), so the right tool
 * for a box still digs fast and a small one grinds.
 */
final class Toughness {
    private static final int FORGET_TICKS = 600; // 30 s: long enough to reload and fire again

    private final BoxPlugin plugin;
    private final Map<Long, Hit> hits = new HashMap<>();

    private static final class Hit {
        double done;
        long last;
        Material type;
        final Location at;
        final int id;

        Hit(Block b) {
            at = b.getLocation();
            type = b.getType();
            id = -1 - (int) ((b.getX() * 73856093L ^ b.getY() * 19349663L ^ b.getZ() * 83492791L) & 0x3fffffff);
        }
    }

    Toughness(BoxPlugin plugin) {
        this.plugin = plugin;
    }

    /** How many full-strength (1.0) hits a block of mine `m` takes. */
    static double toughness(Mines.Mine m) {
        return 1 + Math.max(0, Mines.rankFor(m.n) - 20) / 40.0;
    }

    /** The strength of one hit from a tool unlocked at `rank`. */
    static double power(int rank) {
        return 1 + Math.max(0, rank) / 100.0;
    }

    /** How many hits from a tool of rank `toolRank` a block of mine `m` takes (for menus). */
    static int hitsFor(Mines.Mine m, int toolRank, double mult) {
        return (int) Math.ceil(toughness(m) / (power(toolRank) * mult) - 1e-6);
    }

    /**
     * Hit a mine block with `strength`. True if it should break now (the caller breaks and pays for it); otherwise
     * it cracks a little more.
     */
    boolean hit(Block b, Mines.Mine m, double strength) {
        double tough = toughness(m);
        if (tough <= 1) return true; // Box 1's mines (rank 20 and under) always break first time
        double add = strength / tough;
        long key = key(b);
        Hit h = hits.get(key);
        if (h != null && h.type != b.getType()) { // refilled since
            clear(h);
            hits.remove(key);
            h = null;
        }
        double before = h == null ? 0 : h.done;
        if (before + add >= 0.999) {
            if (h != null) {
                hits.remove(key);
                clear(h);
            }
            return true;
        }
        if (h == null) {
            h = new Hit(b);
            hits.put(key, h);
        }
        h.done = before + add;
        h.last = plugin.ticks();
        show(h);
        return false;
    }

    /** 0..1: how cracked a block is. */
    double damage(Block b) {
        Hit h = hits.get(key(b));
        return h == null || h.type != b.getType() ? 0 : h.done;
    }

    /** Every second: damage wears off; refilled or broken blocks are forgotten. */
    void second() {
        long now = plugin.ticks();
        for (Iterator<Hit> it = hits.values().iterator(); it.hasNext(); ) {
            Hit h = it.next();
            boolean gone = h.at.getBlock().getType() != h.type;
            if (gone || now - h.last > FORGET_TICKS) {
                clear(h);
                it.remove();
            }
        }
    }

    void clearAll() {
        hits.values().forEach(this::clear);
        hits.clear();
    }

    /** Puffs of dust on blocks that took a hit but held. */
    void dust(Block b) {
        b.getWorld().spawnParticle(Particle.BLOCK, b.getLocation().add(0.5, 0.5, 0.5), 3, 0.3, 0.3, 0.3, b.getBlockData());
    }

    private void show(Hit h) {
        float p = (float) Math.min(0.95, Math.max(0.1, h.done));
        for (Player pl : h.at.getWorld().getPlayers())
            if (pl.getLocation().distanceSquared(h.at) < 48 * 48) pl.sendBlockDamage(h.at, p, h.id);
    }

    private void clear(Hit h) {
        for (Player pl : h.at.getWorld().getPlayers())
            if (pl.getLocation().distanceSquared(h.at) < 48 * 48) pl.sendBlockDamage(h.at, 0, h.id);
    }

    private static long key(Block b) {
        return ((long) b.getX() & 0x3FFFFFF) << 38 | ((long) b.getZ() & 0x3FFFFFF) << 12 | (b.getY() & 0xFFF);
    }
}
