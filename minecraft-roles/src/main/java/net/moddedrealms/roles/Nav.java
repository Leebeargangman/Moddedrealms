package net.moddedrealms.roles;

import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.util.BoundingBox;

/**
 * Walking for bots (Mannequins have no movement of their own): a 0.6 x 1.8 body that bumps into blocks, slides along
 * walls, steps up a block, hops when knocked back and falls. Adapted from Box's CloneNav.
 */
final class Nav {

    static final double HALF = 0.3, HEIGHT = 1.8;

    /** How a bot is moving between ticks. vy > 0 = falling speed, vy < 0 = going up. */
    static final class Body {
        double vy;
        boolean onGround = true;
    }

    private Nav() {
    }

    private static boolean loaded(World w, double x, double z) {
        return w.isChunkLoaded((int) Math.floor(x) >> 4, (int) Math.floor(z) >> 4);
    }

    private static BoundingBox box(double x, double y, double z) {
        return new BoundingBox(x - HALF, y + 0.01, z - HALF, x + HALF, y + HEIGHT - 0.01, z + HALF);
    }

    static boolean free(World w, double x, double y, double z) {
        return loaded(w, x, z) && !w.hasCollisionsIn(box(x, y, z));
    }

    /** The highest thing under the body to stand on, at most `drop` down (NaN = nothing). */
    static double floor(World w, double x, double y, double z, double drop) {
        double best = Double.NaN;
        int x0 = (int) Math.floor(x - HALF + 1e-3), x1 = (int) Math.floor(x + HALF - 1e-3);
        int z0 = (int) Math.floor(z - HALF + 1e-3), z1 = (int) Math.floor(z + HALF - 1e-3);
        int yTop = (int) Math.floor(y + 0.05), yBot = (int) Math.floor(y - drop);
        for (int bx = x0; bx <= x1; bx++)
            for (int bz = z0; bz <= z1; bz++) {
                if (!w.isChunkLoaded(bx >> 4, bz >> 4)) return y;
                for (int by = yTop; by >= yBot && by > w.getMinHeight(); by--) {
                    Block b = w.getBlockAt(bx, by, bz);
                    boolean found = false;
                    for (BoundingBox bb : b.getCollisionShape().getBoundingBoxes()) {
                        if (bx + bb.getMaxX() <= x - HALF || bx + bb.getMinX() >= x + HALF || bz + bb.getMaxZ() <= z - HALF || bz + bb.getMinZ() >= z + HALF) continue;
                        double top = by + bb.getMaxY();
                        if (top > y + 0.05) continue;
                        found = true;
                        if (Double.isNaN(best) || top > best) best = top;
                    }
                    if (found) break;
                }
            }
        return best;
    }

    /** One tick of moving by (dx, dz). Returns where the body ends up. */
    static Location step(Location at, double dx, double dz, Body b, double stepUp) {
        World w = at.getWorld();
        double x = at.getX(), y = at.getY(), z = at.getZ();
        if (!free(w, x, y, z)) { // inside a block: out the top
            for (int up = 1; up <= 12; up++)
                if (free(w, x, Math.floor(y) + up, z)) {
                    y = Math.floor(y) + up;
                    break;
                }
            b.vy = 0;
            Location out = at.clone();
            out.set(x, y, z);
            return out;
        }
        if (dx != 0 || dz != 0) {
            if (free(w, x + dx, y, z + dz)) {
                x += dx;
                z += dz;
            } else {
                boolean stepped = false;
                if (b.onGround) for (double s : new double[]{0.6, 1.05}) {
                    if (s > stepUp + 0.06) break;
                    if (free(w, x, y + s, z) && free(w, x + dx, y + s, z + dz)) {
                        x += dx;
                        z += dz;
                        y += s;
                        stepped = true;
                        break;
                    }
                }
                if (!stepped) {
                    if (dx != 0 && free(w, x + dx, y, z)) x += dx;
                    else if (dz != 0 && free(w, x, y, z + dz)) z += dz;
                }
            }
        }
        if (b.vy < 0) { // going up (a hop from a hit)
            double ny = y - b.vy;
            if (free(w, x, ny, z)) y = ny;
            b.vy = b.vy + 0.08;
            b.onGround = false;
        } else {
            double fl = floor(w, x, y, z, 3.5);
            if (!Double.isNaN(fl) && fl >= y - 0.02) {
                y = fl;
                b.vy = 0;
                b.onGround = true;
            } else {
                b.vy = Math.min(1.2, b.vy + 0.08);
                double ny = y - b.vy;
                if (!Double.isNaN(fl) && ny <= fl) {
                    ny = fl;
                    b.vy = 0;
                    b.onGround = true;
                } else b.onGround = false;
                y = ny;
            }
        }
        Location out = at.clone();
        out.set(x, y, z);
        return out;
    }
}
