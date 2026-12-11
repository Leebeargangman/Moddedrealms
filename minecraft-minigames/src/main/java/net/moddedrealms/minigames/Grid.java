package net.moddedrealms.minigames;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.PriorityQueue;
import java.util.concurrent.ThreadLocalRandom;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.block.Block;

/**
 * Where bots can walk in a flat arena, read from the blocks themselves (so staff edits count): a cell is walkable
 * when the block at the floor height is solid and the two above it are free. A* paths over it, 8 directions.
 */
final class Grid {

    final World world;
    final int x0, y, z0, w, h;
    private final boolean[] walk;

    Grid(World world, int x0, int y, int z0, int w, int h) {
        this.world = world;
        this.x0 = x0;
        this.y = y;
        this.z0 = z0;
        this.w = w;
        this.h = h;
        walk = new boolean[w * h];
        for (int x = 0; x < w; x++) for (int z = 0; z < h; z++) walk[x * h + z] = readCell(x, z);
    }

    private boolean readCell(int x, int z) {
        Block f = world.getBlockAt(x0 + x, y, z0 + z);
        return f.getType().isSolid() && f.getRelative(0, 1, 0).isPassable() && f.getRelative(0, 2, 0).isPassable();
    }

    /** Read one cell again (a block appeared or went away there). */
    void refresh(int x, int z) {
        if (x >= 0 && z >= 0 && x < w && z < h) walk[x * h + z] = readCell(x, z);
    }

    boolean walkable(int x, int z) {
        return x >= 0 && z >= 0 && x < w && z < h && walk[x * h + z];
    }

    int cells() {
        int n = 0;
        for (boolean b : walk) if (b) n++;
        return n;
    }

    int[] cellOf(Location l) {
        return new int[] {l.getBlockX() - x0, l.getBlockZ() - z0};
    }

    Location center(int x, int z) {
        return new Location(world, x0 + x + 0.5, y + 1, z0 + z + 0.5);
    }

    /** Floor with floor all round it. */
    boolean open(int x, int z) {
        for (int dx = -1; dx <= 1; dx++) for (int dz = -1; dz <= 1; dz++) if (!walkable(x + dx, z + dz)) return false;
        return true;
    }

    int[] randomWalkable() {
        ThreadLocalRandom r = ThreadLocalRandom.current();
        for (int i = 0; i < 3000; i++) {
            int x = r.nextInt(w), z = r.nextInt(h);
            if (walkable(x, z)) return new int[] {x, z};
        }
        return new int[] {w / 2, h / 2};
    }

    int[] nearestWalkable(int x, int z) {
        if (walkable(x, z)) return new int[] {x, z};
        for (int r = 1; r < 10; r++) {
            for (int dx = -r; dx <= r; dx++) {
                for (int dz = -r; dz <= r; dz++) {
                    if (Math.abs(dx) != r && Math.abs(dz) != r) continue;
                    if (walkable(x + dx, z + dz)) return new int[] {x + dx, z + dz};
                }
            }
        }
        return null;
    }

    /** A* from one cell to another: the cells after the start up to the goal, or null. */
    List<int[]> path(int sx, int sz, int gx, int gz) {
        int[] s = nearestWalkable(sx, sz), g = nearestWalkable(gx, gz);
        if (s == null || g == null) return null;
        int n = w * h;
        double[] cost = new double[n];
        Arrays.fill(cost, Double.MAX_VALUE);
        int[] from = new int[n];
        Arrays.fill(from, -1);
        boolean[] done = new boolean[n];
        PriorityQueue<double[]> open = new PriorityQueue<>((a, b) -> Double.compare(a[0], b[0]));
        int start = s[0] * h + s[1], goal = g[0] * h + g[1];
        cost[start] = 0;
        open.add(new double[] {heur(s[0], s[1], g[0], g[1]), start});
        int[][] dirs = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}, {1, 1}, {1, -1}, {-1, 1}, {-1, -1}};
        int expanded = 0;
        while (!open.isEmpty() && expanded++ < 6000) {
            int cur = (int) open.poll()[1];
            if (done[cur]) continue;
            done[cur] = true;
            if (cur == goal) break;
            int cx = cur / h, cz = cur % h;
            for (int[] d : dirs) {
                int nx = cx + d[0], nz = cz + d[1];
                if (!walkable(nx, nz)) continue;
                if (d[0] != 0 && d[1] != 0 && (!walkable(cx + d[0], cz) || !walkable(cx, cz + d[1]))) continue;
                int ni = nx * h + nz;
                double c = cost[cur] + (d[0] != 0 && d[1] != 0 ? 1.414 : 1.0) + (open(nx, nz) ? 0 : 0.3);
                if (c < cost[ni]) {
                    cost[ni] = c;
                    from[ni] = cur;
                    open.add(new double[] {c + heur(nx, nz, g[0], g[1]), ni});
                }
            }
        }
        if (from[goal] < 0 && goal != start) return null;
        List<int[]> out = new ArrayList<>();
        for (int c = goal; c != start && c >= 0; c = from[c]) out.add(0, new int[] {c / h, c % h});
        return out;
    }

    private static double heur(int x, int z, int gx, int gz) {
        int dx = Math.abs(x - gx), dz = Math.abs(z - gz);
        return Math.max(dx, dz) + 0.414 * Math.min(dx, dz);
    }

    /** Can a body walk straight from a to b (cell coordinates, fractions allowed)? */
    boolean straight(double ax, double az, double bx, double bz) {
        double dx = bx - ax, dz = bz - az;
        double d = Math.hypot(dx, dz);
        int steps = (int) Math.ceil(d / 0.25);
        for (int i = 0; i <= steps; i++) {
            double x = ax + dx * i / Math.max(1, steps), z = az + dz * i / Math.max(1, steps);
            for (double off : new double[] {-0.32, 0.32}) {
                double px = x + (d > 0 ? -dz / d * off : 0), pz = z + (d > 0 ? dx / d * off : 0);
                if (!walkable((int) Math.floor(px), (int) Math.floor(pz))) return false;
            }
        }
        return true;
    }

    /** Follows a path for a bot: call every tick. Returns false when there's nowhere (left) to go. */
    static final class Walker {
        private final Grid grid;
        List<int[]> path;
        int idx;
        int[] goal;
        private Location last;
        private int stuck;

        Walker(Grid grid) {
            this.grid = grid;
        }

        void clear() {
            path = null;
            goal = null;
        }

        boolean going() {
            return path != null && idx < path.size();
        }

        void goTo(Location from, int gx, int gz) {
            if (goal != null && goal[0] == gx && goal[1] == gz && going()) return;
            int[] c = grid.cellOf(from);
            path = grid.path(c[0], c[1], gx, gz);
            idx = 0;
            goal = new int[] {gx, gz};
        }

        boolean step(Bot bot, Location l, double speed) {
            if (!going()) {
                bot.stop();
                return false;
            }
            double lx = l.getX() - grid.x0, lz = l.getZ() - grid.z0;
            int[] c = path.get(idx);
            if (Math.hypot(c[0] + 0.5 - lx, c[1] + 0.5 - lz) < 0.6) {
                idx++;
                if (!going()) {
                    bot.stop();
                    return false;
                }
            }
            int aim = idx;
            for (int k = Math.min(path.size() - 1, idx + 6); k > idx; k--) {
                int[] s = path.get(k);
                if (grid.straight(lx, lz, s[0] + 0.5, s[1] + 0.5)) {
                    aim = k;
                    break;
                }
            }
            int[] a = path.get(aim);
            bot.moveToward(grid.x0 + a[0] + 0.5, grid.z0 + a[1] + 0.5, speed);
            if (last != null && l.distanceSquared(last) < 0.0004) {
                if (++stuck > 20) {
                    bot.jump();
                    stuck = 0;
                    int[] g = goal;
                    path = null;
                    if (g != null) goTo(l, g[0], g[1]);
                }
            } else stuck = 0;
            last = l;
            return true;
        }
    }
}
