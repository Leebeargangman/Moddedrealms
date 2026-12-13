package net.moddedrealms.box;

import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.Map;
import java.util.PriorityQueue;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.data.Openable;
import org.bukkit.util.BoundingBox;

/**
 * How clones get about without walking through walls. Clones are moved by hand each tick (they have no gravity of
 * their own), so this does the physics a player would get: a body 0.6 wide and 1.8 tall that bumps into blocks,
 * slides along walls, steps up a block, and falls. Paths round walls come from a small A* search over the blocks a
 * clone could stand in.
 */
final class CloneNav {

    static final double HALF = 0.3, HEIGHT = 1.8;
    private static final int[][] DIRS = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}, {1, 1}, {1, -1}, {-1, 1}, {-1, -1}};

    private CloneNav() {
    }

    /** How a clone is moving between ticks. */
    static final class Body {
        double vy;
        boolean onGround = true;
    }

    // ---------------------------------------------------------------- blocks

    private static boolean loaded(World w, int x, int z) {
        return w.isChunkLoaded(x >> 4, z >> 4);
    }

    /** Never walk into these. */
    static boolean bad(Material m) {
        return switch (m) {
            case LAVA, FIRE, SOUL_FIRE, CACTUS, SWEET_BERRY_BUSH, POWDER_SNOW, COBWEB, WITHER_ROSE, MAGMA_BLOCK, CAMPFIRE, SOUL_CAMPFIRE -> true;
            default -> false;
        };
    }

    /** Room for a body: nothing solid, or an open door or gate. */
    static boolean open(Block b) {
        if (bad(b.getType())) return false;
        if (b.isPassable()) return true;
        return b.getBlockData() instanceof Openable o && o.isOpen();
    }

    /** The top of a low block (a slab, carpet, snow), 0..0.6, or -1 if it isn't one. */
    private static double low(Block b) {
        double top = -1;
        for (BoundingBox bb : b.getCollisionShape().getBoundingBoxes()) top = Math.max(top, bb.getMaxY());
        return top >= 0 && top <= 0.6 ? top : -1;
    }

    /** Can a clone stand with its feet in this block? */
    static boolean standable(World w, int x, int y, int z) {
        if (y <= w.getMinHeight() || y >= w.getMaxHeight() - 2 || !loaded(w, x, z)) return false;
        Block feet = w.getBlockAt(x, y, z);
        if (!open(feet.getRelative(0, 1, 0))) return false;
        if (open(feet)) {
            Block below = feet.getRelative(0, -1, 0);
            return !below.isPassable() && !bad(below.getType());
        }
        if (bad(feet.getType())) return false;
        double top = low(feet);
        if (top < 0) return false;
        return top <= 0.2 || open(feet.getRelative(0, 2, 0));
    }

    // ---------------------------------------------------------------- the body

    private static BoundingBox box(double x, double y, double z) {
        return new BoundingBox(x - HALF, y + 0.01, z - HALF, x + HALF, y + HEIGHT - 0.01, z + HALF);
    }

    /** Would a clone fit here? */
    static boolean free(World w, double x, double y, double z) {
        if (!loaded(w, (int) Math.floor(x), (int) Math.floor(z))) return false;
        if (w.hasCollisionsIn(box(x, y, z))) return false;
        Block feet = w.getBlockAt((int) Math.floor(x), (int) Math.floor(y + 0.01), (int) Math.floor(z));
        return !bad(feet.getType()) && !bad(feet.getRelative(0, 1, 0).getType());
    }

    /** The highest thing under the body to stand on, at most `drop` down (NaN = nothing). */
    static double floor(World w, double x, double y, double z, double drop) {
        double best = Double.NaN;
        int x0 = (int) Math.floor(x - HALF + 1e-3), x1 = (int) Math.floor(x + HALF - 1e-3);
        int z0 = (int) Math.floor(z - HALF + 1e-3), z1 = (int) Math.floor(z + HALF - 1e-3);
        int yTop = (int) Math.floor(y + 0.05), yBot = (int) Math.floor(y - drop);
        for (int bx = x0; bx <= x1; bx++)
            for (int bz = z0; bz <= z1; bz++) {
                if (!loaded(w, bx, bz)) return y; // don't fall into unloaded ground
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

    /**
     * One tick of walking by (dx, dz): bump into walls (sliding along them), step up as much as `stepUp`, then fall
     * or land. Returns where the clone ends up.
     */
    static Location step(Location at, double dx, double dz, Body b, double stepUp) {
        World w = at.getWorld();
        double x = at.getX(), y = at.getY(), z = at.getZ();
        if (!free(w, x, y, z)) { // stuck in a block (a mine refilled round it): out the top
            for (int up = 1; up <= 24; up++)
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
                if (b.onGround) for (double s : new double[]{0.6, 1.05, 2.05, 3.05}) {
                    if (s > stepUp + 0.06) break;
                    if (free(w, x, y + s, z) && free(w, x + dx, y + s, z + dz)) {
                        x += dx;
                        z += dz;
                        y += s;
                        stepped = true;
                        break;
                    }
                }
                if (!stepped) { // slide along the wall
                    if (dx != 0 && free(w, x + dx, y, z)) x += dx;
                    else if (dz != 0 && free(w, x, y, z + dz)) z += dz;
                }
            }
        }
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
        Location out = at.clone();
        out.set(x, y, z);
        return out;
    }

    /** A spot a clone can stand, as close as possible to `l` (within a few blocks), or null. */
    static Location standNear(Location l, int radius) {
        World w = l.getWorld();
        int bx = l.getBlockX(), by = (int) Math.floor(l.getY() + 0.01), bz = l.getBlockZ();
        for (int r = 0; r <= radius; r++)
            for (int dx = -r; dx <= r; dx++)
                for (int dz = -r; dz <= r; dz++) {
                    if (Math.max(Math.abs(dx), Math.abs(dz)) != r) continue;
                    for (int dy : new int[]{0, 1, -1, 2, -2, 3, -3})
                        if (standable(w, bx + dx, by + dy, bz + dz)) {
                            Block feet = w.getBlockAt(bx + dx, by + dy, bz + dz);
                            double top = open(feet) ? 0 : Math.max(0, low(feet));
                            return new Location(w, bx + dx + 0.5, by + dy + top, bz + dz + 0.5, l.getYaw(), l.getPitch());
                        }
                }
        return null;
    }

    /** The block a clone at y stands in. */
    static int cellY(double y) {
        return (int) Math.floor(y + 0.01);
    }

    /** The standable block at or under (x, y, z), up to `down` blocks below; y itself if there's none. */
    static int groundCell(World w, int x, int y, int z, int down) {
        for (int i = 0; i <= down; i++) if (standable(w, x, y - i, z)) return y - i;
        for (int i = 1; i <= 2; i++) if (standable(w, x, y + i, z)) return y + i;
        return y;
    }

    // ---------------------------------------------------------------- paths

    private static final class Node implements Comparable<Node> {
        final int x, y, z;
        double g, f;
        Node parent;

        Node(int x, int y, int z) {
            this.x = x;
            this.y = y;
            this.z = z;
        }

        @Override
        public int compareTo(Node o) {
            return Double.compare(f, o.f);
        }
    }

    private static long key(int x, int y, int z) {
        return ((long) (x & 0x3FFFFFF) << 38) | ((long) (z & 0x3FFFFFF) << 12) | (y & 0xFFF);
    }

    private static double h(int x, int y, int z, int gx, int gy, int gz) {
        int dx = Math.abs(x - gx), dz = Math.abs(z - gz);
        return Math.max(dx, dz) + 0.414 * Math.min(dx, dz) + 0.5 * Math.abs(y - gy);
    }

    /**
     * Blocks to walk through to get within `reach` (sideways) of the goal, or as close as it can get. Each entry is
     * {x, y, z} of a block to stand in. Null if there's nowhere better to go than where it is.
     */
    static ArrayDeque<int[]> path(World w, int sx, int sy, int sz, int gx, int gy, int gz, double reach, int maxUp, int budget) {
        Map<Long, Node> seen = new HashMap<>();
        PriorityQueue<Node> open = new PriorityQueue<>();
        Node start = new Node(sx, sy, sz);
        start.f = h(sx, sy, sz, gx, gy, gz);
        seen.put(key(sx, sy, sz), start);
        open.add(start);
        Node best = start;
        double bestH = start.f;
        java.util.Set<Long> closed = new java.util.HashSet<>();
        int expanded = 0;
        while (!open.isEmpty() && expanded < budget) {
            Node n = open.poll();
            long nk = key(n.x, n.y, n.z);
            if (!closed.add(nk)) continue;
            expanded++;
            double fx = n.x - gx, fz = n.z - gz;
            if (fx * fx + fz * fz <= reach * reach && Math.abs(n.y - gy) <= 2) {
                best = n;
                bestH = 0;
                break;
            }
            double hn = h(n.x, n.y, n.z, gx, gy, gz);
            if (hn < bestH) {
                bestH = hn;
                best = n;
            }
            for (int[] d : DIRS) {
                int nx = n.x + d[0], nz = n.z + d[1];
                if (d[0] != 0 && d[1] != 0) { // no cutting corners
                    if (!open(w.getBlockAt(n.x + d[0], n.y, n.z)) || !open(w.getBlockAt(n.x + d[0], n.y + 1, n.z))
                            || !open(w.getBlockAt(n.x, n.y, n.z + d[1])) || !open(w.getBlockAt(n.x, n.y + 1, n.z + d[1]))) continue;
                }
                int ny = Integer.MIN_VALUE;
                if (standable(w, nx, n.y, nz)) ny = n.y;
                else {
                    for (int up = 1; up <= maxUp && ny == Integer.MIN_VALUE; up++) {
                        if (!open(w.getBlockAt(n.x, n.y + 1 + up, n.z))) break; // no room to climb
                        if (standable(w, nx, n.y + up, nz)) ny = n.y + up;
                    }
                    if (ny == Integer.MIN_VALUE && open(w.getBlockAt(nx, n.y, nz)) && open(w.getBlockAt(nx, n.y + 1, nz)))
                        for (int down = 1; down <= 3; down++) {
                            if (standable(w, nx, n.y - down, nz)) {
                                ny = n.y - down;
                                break;
                            }
                            if (!open(w.getBlockAt(nx, n.y - down, nz))) break;
                        }
                }
                if (ny == Integer.MIN_VALUE) continue;
                long k = key(nx, ny, nz);
                if (closed.contains(k)) continue;
                double cost = (d[0] != 0 && d[1] != 0 ? 1.414 : 1) + (ny > n.y ? 0.5 * (ny - n.y) : 0.2 * (n.y - ny));
                double g = n.g + cost;
                Node m = seen.get(k);
                if (m != null && m.g <= g) continue;
                if (m == null) {
                    m = new Node(nx, ny, nz);
                    seen.put(k, m);
                }
                m.g = g;
                m.f = g + h(nx, ny, nz, gx, gy, gz);
                m.parent = n;
                open.add(m);
            }
        }
        if (best == start) return null;
        ArrayDeque<int[]> out = new ArrayDeque<>();
        for (Node n = best; n != start && n != null; n = n.parent) out.addFirst(new int[]{n.x, n.y, n.z});
        return out;
    }

    /** Can the clone walk straight from a to b (same level, nothing in the way)? Checked every half block. */
    static boolean straight(World w, Location a, Location b) {
        if (Math.abs(a.getY() - b.getY()) > 0.6) return false;
        double dx = b.getX() - a.getX(), dz = b.getZ() - a.getZ(), len = Math.sqrt(dx * dx + dz * dz);
        int n = (int) Math.ceil(len / 0.5);
        for (int i = 1; i <= n; i++) {
            double x = a.getX() + dx * i / n, z = a.getZ() + dz * i / n;
            if (!free(w, x, a.getY(), z) && !free(w, x, a.getY() + 1.05, z)) return false; // a step up is fine, a wall isn't
            double fl = floor(w, x, a.getY() + 0.6, z, 2.2);
            if (Double.isNaN(fl) || fl < a.getY() - 1.6) return false; // a drop or a hole
        }
        return true;
    }
}
