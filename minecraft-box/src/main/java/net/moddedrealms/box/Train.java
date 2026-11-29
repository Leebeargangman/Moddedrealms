package net.moddedrealms.box;

import java.util.Random;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.title.Title;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.TreeType;
import org.bukkit.World;
import org.bukkit.block.data.Rail;
import org.bukkit.block.data.type.RedstoneRail;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Minecart;
import org.bukkit.entity.Player;
import org.bukkit.entity.minecart.RideableMinecart;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.util.Vector;

/**
 * The train to Frostpeak, a second, snowy box with Mines #11-15 and its own shop for the four best gens. It leaves
 * from the west side of the spawn plaza; you need Rank {@link #RANK} to get on. Frostpeak has a train back.
 */
final class Train {

    static final int RANK = 20;
    static final int FROST_X = 0, FROST_Z = -3000;
    static final int ST1_Z = Spawn.SPAWN_Z, ST1_FROM = -13, ST1_TO = -58; // Box 1: rails go west along z = 50
    static final int ST2_Z = FROST_Z + 40, ST2_FROM = 13, ST2_TO = 58;      // Frostpeak: rails go east

    private final BoxPlugin plugin;

    Train(BoxPlugin plugin) {
        this.plugin = plugin;
    }

    Location frostSpawn() {
        return new Location(plugin.world, FROST_X + 0.5, BoxPlugin.GROUND + 1, ST2_Z + 0.5, 180, 0);
    }

    static boolean inFrost(Location l) {
        return Math.abs(l.getX() - FROST_X) <= 75 && Math.abs(l.getZ() - FROST_Z) <= 75;
    }

    void build(World w, boolean firstTime) {
        int g = BoxPlugin.GROUND;
        // ---- Box 1 station
        rails(w, ST1_FROM, ST1_TO, ST1_Z, -1);
        for (int x = ST1_FROM - 5; x <= ST1_FROM + 1; x++)
            for (int dz : new int[]{-2, -1, 1, 2}) w.getBlockAt(x, g, ST1_Z + dz).setType(Material.POLISHED_ANDESITE, false);
        plugin.spawn.label(new Location(w, ST1_FROM - 2.5, g + 4, ST1_Z + 0.5), Component.text("TRAIN TO FROSTPEAK", NamedTextColor.AQUA, TextDecoration.BOLD)
                .appendNewline().append(Component.text("Box 2 • Mines #11-15 • Best gens", NamedTextColor.WHITE)).appendNewline()
                .append(Component.text("Needs Rank " + RANK + " - sit in the minecart", NamedTextColor.YELLOW)), 1.2f);

        // ---- Frostpeak
        for (int x = FROST_X - 48; x <= FROST_X + 48; x++)
            for (int z = FROST_Z - 48; z <= FROST_Z + 48; z++) {
                double d = Math.hypot(x - FROST_X, z - FROST_Z);
                if (d > 48.5) continue;
                if (w.getBlockAt(x, g, z).getType() == Material.GRASS_BLOCK) w.getBlockAt(x, g, z).setType(Material.SNOW_BLOCK, false);
            }
        // plaza and path to the middle
        for (int x = FROST_X - 8; x <= FROST_X + 8; x++)
            for (int z = ST2_Z - 6; z <= ST2_Z + 6; z++) {
                w.getBlockAt(x, g, z).setType(((x + z) & 1) == 0 ? Material.PACKED_ICE : Material.BLUE_ICE, false);
                for (int y = 1; y < 6; y++) w.getBlockAt(x, g + y, z).setType(Material.AIR, false);
            }
        for (int z = FROST_Z + 6; z < ST2_Z - 6; z++) for (int x = FROST_X - 1; x <= FROST_X + 1; x++) w.getBlockAt(x, g, z).setType(Material.PACKED_ICE, false);
        // an ice spire in the middle
        for (int y = 1; y <= 14; y++) {
            int r = Math.max(0, 3 - y / 4);
            for (int x = -r; x <= r; x++) for (int z = -r; z <= r; z++)
                if (x * x + z * z <= r * r + 1) w.getBlockAt(FROST_X + x, g + y, FROST_Z + z).setType(y % 3 == 0 ? Material.BLUE_ICE : Material.PACKED_ICE, false);
        }
        rails(w, ST2_FROM, ST2_TO, ST2_Z, 1);
        for (int x = ST2_FROM - 1; x <= ST2_FROM + 5; x++)
            for (int dz : new int[]{-2, -1, 1, 2}) w.getBlockAt(x, g, ST2_Z + dz).setType(Material.POLISHED_DIORITE, false);
        if (firstTime) {
            Random r = new Random(11);
            for (int i = 0; i < 45; i++) {
                double a = r.nextDouble() * Math.PI * 2, d = 38 + r.nextDouble() * 9;
                int x = FROST_X + (int) (Math.sin(a) * d), z = FROST_Z + (int) (Math.cos(a) * d);
                if (Math.abs(z - ST2_Z) < 5) continue; // keep the rails clear
                w.generateTree(new Location(w, x, g + 1, z), r, r.nextBoolean() ? TreeType.REDWOOD : TreeType.TALL_REDWOOD);
            }
        }
        plugin.spawn.label(new Location(w, FROST_X + 0.5, g + 4.5, ST2_Z - 5.5), Component.text("FROSTPEAK", NamedTextColor.AQUA, TextDecoration.BOLD), 3.5f);
        plugin.spawn.label(new Location(w, FROST_X + 0.5, g + 3.3, ST2_Z - 5.5), Component.text("Box 2 • Mines #11-15", NamedTextColor.WHITE), 1.2f);
        plugin.spawn.label(new Location(w, ST2_FROM + 2.5, g + 4, ST2_Z + 0.5), Component.text("TRAIN BACK TO BOX", NamedTextColor.GOLD, TextDecoration.BOLD)
                .appendNewline().append(Component.text("Sit in the minecart", NamedTextColor.YELLOW)), 1.2f);
        plugin.spawn.npc(w, new Location(w, FROST_X - 5.5, g + 1, ST2_Z - 3.5, 225, 0), "frostshop", "Frost Shop", NamedTextColor.AQUA, "makena", Material.SEA_LANTERN);
        plugin.spawn.npc(w, new Location(w, FROST_X + 6.5, g + 1, ST2_Z - 3.5, 135, 0), "plot", "My Plot", NamedTextColor.GOLD, "sunny", Material.GOLD_BLOCK);
        plugin.spawn.npc(w, new Location(w, FROST_X - 7.5, g + 1, ST2_Z + 2.5, 270, 0), "rankup", "Rank Up", NamedTextColor.LIGHT_PURPLE, "zuri", Material.NETHER_STAR);
    }

    /** A straight line of powered rails on redstone blocks along z, from `from` to `to` (step dir). */
    private void rails(World w, int from, int to, int z, int dir) {
        int g = BoxPlugin.GROUND;
        for (int x = from; dir < 0 ? x >= to : x <= to; x += dir) {
            for (int dz = -2; dz <= 2; dz++) for (int y = 1; y <= 5; y++) w.getBlockAt(x, g + y, z + dz).setType(Material.AIR, false);
            w.getBlockAt(x, g, z).setType(Material.REDSTONE_BLOCK, false);
            w.getBlockAt(x, g, z - 1).setType(Material.STONE_BRICKS, false);
            w.getBlockAt(x, g, z + 1).setType(Material.STONE_BRICKS, false);
            w.getBlockAt(x, g + 1, z).setType(Material.POWERED_RAIL, false);
            if (w.getBlockAt(x, g + 1, z).getBlockData() instanceof RedstoneRail rr) {
                rr.setShape(Rail.Shape.EAST_WEST);
                rr.setPowered(true);
                w.getBlockAt(x, g + 1, z).setBlockData(rr, false);
            }
        }
        // a bumper at the far end
        w.getBlockAt(to + dir, g + 1, z).setType(Material.STONE_BRICK_WALL, false);
    }

    /** Every few seconds: a minecart waiting at each station. */
    void keepCarts() {
        cart(new Location(plugin.world, ST1_FROM + 0.5, BoxPlugin.GROUND + 1.1, ST1_Z + 0.5), "train");
        cart(new Location(plugin.world, ST2_FROM + 0.5, BoxPlugin.GROUND + 1.1, ST2_Z + 0.5), "train_back");
    }

    private void cart(Location at, String id) {
        boolean have = false;
        for (Entity e : at.getWorld().getEntitiesByClass(Minecart.class)) {
            if (!id.equals(e.getPersistentDataContainer().get(plugin.tag, PersistentDataType.STRING)) || !e.getPassengers().isEmpty()) continue;
            if (have) {
                e.remove(); // only one waits at each station
                continue;
            }
            have = true;
            if (e.getLocation().distanceSquared(at) > 1) { // a waiting cart that rolled off: back to the platform
                e.teleport(at);
                e.setVelocity(new Vector());
            }
        }
        if (have) return;
        at.getWorld().spawn(at, RideableMinecart.class, m -> {
            m.setPersistent(false);
            m.getPersistentDataContainer().set(plugin.tag, PersistentDataType.STRING, id);
            m.customName(Component.text(id.equals("train") ? "Train to Frostpeak" : "Train to Box", NamedTextColor.AQUA));
            m.setCustomNameVisible(true);
            m.setMaxSpeed(0.6);
            m.setSlowWhenEmpty(true);
        });
    }

    /** Someone tries to sit in a train. False = not allowed. */
    boolean board(Player p, Minecart cart) {
        String id = cart.getPersistentDataContainer().get(plugin.tag, PersistentDataType.STRING);
        if (id == null || !id.startsWith("train")) return true;
        if (id.equals("train") && plugin.profiles.get(p).rank < RANK && !p.hasPermission("box.admin")) {
            plugin.deny(p, "The train to Frostpeak needs Rank " + RANK + " (you're Rank " + plugin.profiles.get(p).rank + ")");
            return false;
        }
        p.showTitle(Title.title(Component.text("All aboard!", NamedTextColor.AQUA, TextDecoration.BOLD),
                Component.text(id.equals("train") ? "Next stop: Frostpeak" : "Next stop: Box", NamedTextColor.WHITE)));
        p.playSound(p.getLocation(), Sound.BLOCK_BELL_USE, 1, 1.4f);
        plugin.antiCheat.exempt(p, 20_000);
        Vector v = new Vector(id.equals("train") ? -0.6 : 0.6, 0, 0);
        // drive it ourselves every tick, so it never stalls on the rails
        new org.bukkit.scheduler.BukkitRunnable() {
            int t = 0;

            @Override
            public void run() {
                if (!cart.isValid() || ++t > 400) {
                    cancel();
                    if (cart.isValid()) moved(cart, true);
                    return;
                }
                if (t > 2 && cart.getPassengers().isEmpty()) {
                    cancel();
                    return;
                }
                cart.setVelocity(v);
                moved(cart);
            }
        }.runTaskTimer(plugin, 1, 1);
        return true;
    }

    /** A train moved: at the end of the line, the rider arrives. */
    void moved(Minecart cart) {
        moved(cart, false);
    }

    private void moved(Minecart cart, boolean force) {
        String id = cart.getPersistentDataContainer().get(plugin.tag, PersistentDataType.STRING);
        if (id == null || !id.startsWith("train")) return;
        double x = cart.getLocation().getX();
        boolean end = force || (id.equals("train") ? x <= ST1_TO + 3 : x >= ST2_TO - 3);
        if (!end) return;
        for (Entity e : cart.getPassengers()) {
            if (!(e instanceof Player p)) continue;
            cart.removePassenger(p);
            plugin.antiCheat.exempt(p, 4000);
            Location to = id.equals("train") ? frostSpawn() : plugin.spawn.spawn(plugin.world);
            Bukkit.getScheduler().runTask(plugin, () -> {
                p.teleport(to);
                p.showTitle(Title.title(Component.text(id.equals("train") ? "FROSTPEAK" : "BOX", NamedTextColor.AQUA, TextDecoration.BOLD),
                        Component.text(id.equals("train") ? "Mines #11-15 • Frost Shop gens" : "Welcome back", NamedTextColor.WHITE)));
                p.playSound(p.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, 0.7f, 1.2f);
            });
        }
        cart.remove();
    }

    /** Getting out halfway: the cart goes away (a new one waits at the station). */
    void left(Minecart cart) {
        String id = cart.getPersistentDataContainer().get(plugin.tag, PersistentDataType.STRING);
        if (id != null && id.startsWith("train")) Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (cart.isValid() && cart.getPassengers().isEmpty()) cart.remove();
        }, 20);
    }
}
