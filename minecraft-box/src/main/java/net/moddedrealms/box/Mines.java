package net.moddedrealms.box;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ThreadLocalRandom;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;

/**
 * The numbered mines: big solid cubes of ore in a ring around King of the Hill. Each is unlocked by a rank and
 * refills when it's mostly mined out (anyone inside is lifted onto the top first).
 */
final class Mines {

    static final int SIZE = 11, HEIGHT = 9, RING = 36;
    static final Set<Material> FILLER = EnumSet.of(Material.STONE, Material.ANDESITE, Material.DEEPSLATE, Material.CALCITE,
            Material.BLACKSTONE, Material.PURPUR_BLOCK, Material.TUFF);

    static final class Mine {
        final int n;
        final String ore;
        final TextColor color;
        final Material[] blocks;
        final int[] weights;
        int cx, cz, y;
        int left;
        long lastRefill;

        Mine(int n, String ore, TextColor color, Object... palette) {
            this.n = n;
            this.ore = ore;
            this.color = color;
            blocks = new Material[palette.length / 2];
            weights = new int[palette.length / 2];
            for (int i = 0; i < palette.length; i += 2) {
                blocks[i / 2] = (Material) palette[i];
                weights[i / 2] = (Integer) palette[i + 1];
            }
        }

        int total() {
            return SIZE * SIZE * HEIGHT;
        }

        boolean contains(int x, int yy, int z) {
            int h = SIZE / 2;
            return x >= cx - h && x <= cx + h && z >= cz - h && z <= cz + h && yy >= y && yy < y + HEIGHT;
        }

        boolean isMineBlock(Material m) {
            for (Material b : blocks) if (b == m) return true;
            return false;
        }

        Material random() {
            int sum = 0;
            for (int w : weights) sum += w;
            int r = ThreadLocalRandom.current().nextInt(sum);
            for (int i = 0; i < weights.length; i++) {
                r -= weights[i];
                if (r < 0) return blocks[i];
            }
            return blocks[0];
        }
    }

    final List<Mine> list = new ArrayList<>();
    private final BoxPlugin plugin;

    Mines(BoxPlugin plugin) {
        this.plugin = plugin;
        list.add(new Mine(1, "Stone & Coal", NamedTextColor.GRAY, Material.STONE, 70, Material.COAL_ORE, 30));
        list.add(new Mine(2, "Coal & Copper", NamedTextColor.DARK_GRAY, Material.COAL_ORE, 50, Material.COPPER_ORE, 30, Material.STONE, 20));
        list.add(new Mine(3, "Copper & Iron", NamedTextColor.GOLD, Material.COPPER_ORE, 50, Material.IRON_ORE, 25, Material.ANDESITE, 25));
        list.add(new Mine(4, "Iron", NamedTextColor.WHITE, Material.IRON_ORE, 60, Material.RAW_IRON_BLOCK, 20, Material.DEEPSLATE, 20));
        list.add(new Mine(5, "Lapis & Redstone", NamedTextColor.BLUE, Material.LAPIS_ORE, 45, Material.REDSTONE_ORE, 35, Material.DEEPSLATE, 20));
        list.add(new Mine(6, "Gold", NamedTextColor.YELLOW, Material.GOLD_ORE, 45, Material.DEEPSLATE_GOLD_ORE, 35, Material.RAW_GOLD_BLOCK, 20));
        list.add(new Mine(7, "Diamond", NamedTextColor.AQUA, Material.DIAMOND_ORE, 55, Material.DEEPSLATE_DIAMOND_ORE, 30, Material.DIAMOND_BLOCK, 15));
        list.add(new Mine(8, "Emerald", NamedTextColor.GREEN, Material.EMERALD_ORE, 50, Material.DEEPSLATE_EMERALD_ORE, 30, Material.EMERALD_BLOCK, 20));
        list.add(new Mine(9, "Amethyst", NamedTextColor.LIGHT_PURPLE, Material.AMETHYST_BLOCK, 60, Material.CALCITE, 20, Material.PURPUR_BLOCK, 20));
        list.add(new Mine(10, "Netherite", NamedTextColor.DARK_RED, Material.ANCIENT_DEBRIS, 40, Material.GILDED_BLACKSTONE, 25,
                Material.BLACKSTONE, 25, Material.NETHERITE_BLOCK, 10));
        // around the hill, leaving the south side open for the path from spawn
        for (int i = 0; i < list.size(); i++) {
            double a = Math.toRadians(32 + i * (296.0 / (list.size() - 1)));
            Mine m = list.get(i);
            m.cx = (int) Math.round(Math.sin(a) * RING);
            m.cz = (int) Math.round(Math.cos(a) * RING);
            m.y = BoxPlugin.GROUND + 1;
        }
    }

    static int rankFor(int mine) {
        return 1 + (mine - 1) * 2;
    }

    Mine at(int x, int y, int z) {
        for (Mine m : list) if (m.contains(x, y, z)) return m;
        return null;
    }

    Mine best(int rank) {
        Mine b = list.get(0);
        for (Mine m : list) if (rankFor(m.n) <= rank) b = m;
        return b;
    }

    double value(Mine m, Material block) {
        return plugin.econ.blockValue(m.n) * (FILLER.contains(block) ? 1 : 2);
    }

    void buildAll(World w) {
        for (Mine m : list) {
            int h = SIZE / 2;
            // a stone rim around the foot of the cube
            for (int x = m.cx - h - 1; x <= m.cx + h + 1; x++)
                for (int z = m.cz - h - 1; z <= m.cz + h + 1; z++) w.getBlockAt(x, BoxPlugin.GROUND, z).setType(Material.POLISHED_ANDESITE, false);
            refill(w, m, false);
            Location top = new Location(w, m.cx + 0.5, m.y + HEIGHT, m.cz + 0.5);
            plugin.spawn.label(top.clone().add(0, 4.2, 0), Component.text("MINE #" + m.n, m.color, TextDecoration.BOLD), 3.5f);
            plugin.spawn.label(top.clone().add(0, 2.4, 0), Component.text(m.ore, NamedTextColor.WHITE).appendNewline()
                    .append(Component.text(m.n == 1 ? "Free" : "Rank " + rankFor(m.n) + "+", NamedTextColor.YELLOW)), 1.3f);
        }
    }

    void refill(World w, Mine m, boolean announce) {
        int h = SIZE / 2;
        for (Player p : w.getPlayers()) {
            Location l = p.getLocation();
            if (m.contains(l.getBlockX(), l.getBlockY(), l.getBlockZ()) || m.contains(l.getBlockX(), l.getBlockY() - 1, l.getBlockZ())) {
                p.teleport(new Location(w, m.cx + 0.5, m.y + HEIGHT + 0.1, m.cz + 0.5, l.getYaw(), l.getPitch()));
                if (announce) p.playSound(p.getLocation(), Sound.BLOCK_AMETHYST_BLOCK_CHIME, 1, 1);
            }
        }
        for (int x = m.cx - h; x <= m.cx + h; x++)
            for (int z = m.cz - h; z <= m.cz + h; z++)
                for (int y = m.y; y < m.y + HEIGHT; y++) {
                    Block b = w.getBlockAt(x, y, z);
                    b.setType(m.random(), false);
                }
        m.left = m.total();
        m.lastRefill = System.currentTimeMillis();
    }

    /** Called every few seconds: refill mines that are under 40% full, or that were touched and are 10 minutes old. */
    void tick(World w) {
        long now = System.currentTimeMillis();
        for (Mine m : list) {
            if (m.left < m.total() * 0.4 || (m.left < m.total() && now - m.lastRefill > 10 * 60_000L)) {
                refill(w, m, true);
                for (Player p : w.getPlayers())
                    if (p.getLocation().distanceSquared(new Location(w, m.cx, m.y, m.cz)) < 40 * 40)
                        p.sendActionBar(Component.text("Mine #" + m.n + " refilled!", m.color));
            }
        }
    }
}
