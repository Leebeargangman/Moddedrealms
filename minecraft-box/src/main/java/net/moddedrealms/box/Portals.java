package net.moddedrealms.box;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.Display;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.util.Transformation;
import org.joml.AxisAngle4f;
import org.joml.Vector3f;

/**
 * Box Portals: a glowing gate you walk into to get the All Boxes menu (pick a box, go). One stands by the Box 1
 * spawn plaza, in plain sight to the right of where you spawn; every bigger box has one at the back of its plaza.
 * New players are walked to it by the guide. The gate is 3 wide and 5 tall, facing along z.
 */
final class Portals {

    static final int BOX1_X = 11, BOX1_Z = 40;

    /** A gate's middle (block x, ground y, block z). */
    record Gate(World world, int x, int y, int z) {
        boolean inside(Location l) {
            return l.getWorld() == world && Math.abs(l.getX() - (x + 0.5)) <= 1.6 && Math.abs(l.getZ() - (z + 0.5)) <= 0.9
                    && l.getY() >= y + 0.5 && l.getY() < y + 6;
        }
    }

    private final BoxPlugin plugin;
    private final List<Gate> gates = new ArrayList<>();
    private final Set<UUID> in = new HashSet<>();

    Portals(BoxPlugin plugin) {
        this.plugin = plugin;
    }

    /** The Box 1 gate, built with the spawn (every start). */
    void buildBox1(World w) {
        Gate g = build(w, BOX1_X, BoxPlugin.GROUND, BOX1_Z, Material.POLISHED_BLACKSTONE_BRICKS, Material.GILDED_BLACKSTONE, NamedTextColor.GOLD, null);
        gates.add(g);
        // a pointer from the plaza, where everyone spawns
        plugin.spawn.label(new Location(w, 7.5, BoxPlugin.GROUND + 2.9, Spawn.SPAWN_Z - 7.5),
                Component.text("➜ BOX PORTAL", NamedTextColor.GOLD, TextDecoration.BOLD).appendNewline()
                        .append(Component.text("all 17 boxes", NamedTextColor.YELLOW)), 1.1f);
    }

    /**
     * Builds a gate: frame blocks, an open middle with a portal sheet in it, and its sign. Returns the gate; the
     * entities go in `ents` if given (a box's things, removed when it sleeps), else they're spawn things.
     */
    Gate build(World w, int x, int y, int z, Material frame, Material trim, TextColor color, List<Entity> ents) {
        for (int dx = -2; dx <= 2; dx++)
            for (int dy = 0; dy <= 6; dy++) {
                boolean edge = Math.abs(dx) == 2 || dy == 6;
                Material m = dy == 0 ? (Math.abs(dx) <= 1 ? Material.CRYING_OBSIDIAN : frame) : edge ? (dy == 6 && Math.abs(dx) == 2 ? trim : frame) : Material.AIR;
                if (dy == 0 && Math.abs(dx) <= 2) w.getBlockAt(x + dx, y, z).setType(m, false);
                else if (dy > 0) w.getBlockAt(x + dx, y + dy, z).setType(m, false);
            }
        List<Entity> made = new ArrayList<>();
        made.add(w.spawn(new Location(w, x - 1, y + 1, z), BlockDisplay.class, d -> {
            d.setPersistent(false);
            d.setBlock(Material.NETHER_PORTAL.createBlockData());
            d.setBrightness(new Display.Brightness(15, 15));
            d.setTransformation(new Transformation(new Vector3f(), new AxisAngle4f(), new Vector3f(3, 5, 1), new AxisAngle4f()));
            d.getPersistentDataContainer().set(plugin.tag, PersistentDataType.STRING, "portal");
        }));
        made.add(plugin.spawn.label(new Location(w, x + 0.5, y + 8.4, z + 0.5), Component.text("ALL BOXES", color, TextDecoration.BOLD), 2.6f));
        made.add(plugin.spawn.label(new Location(w, x + 0.5, y + 7.3, z + 0.5), Component.text("Walk in to travel to any box", NamedTextColor.WHITE), 1.1f));
        if (ents != null) ents.addAll(made);
        return new Gate(w, x, y, z);
    }

    void addGate(Gate g) {
        gates.add(g);
    }

    void removeGate(Gate g) {
        gates.remove(g);
    }

    /** Every 4 ticks: who walked into a gate. */
    void tick(int ticks) {
        for (Player p : plugin.getServer().getOnlinePlayers()) {
            Gate at = null;
            for (Gate g : gates) if (g.inside(p.getLocation())) at = g;
            if (at == null) {
                in.remove(p.getUniqueId());
                continue;
            }
            if (!in.add(p.getUniqueId())) continue; // still standing in it: the menu opens once per walk-in
            if (plugin.vehicles.riding(p)) plugin.vehicles.despawn(p);
            Profile pr = plugin.profiles.get(p);
            pr.portalUses++;
            p.playSound(p.getLocation(), Sound.BLOCK_PORTAL_TRIGGER, 0.25f, 1.6f);
            plugin.realms.menu(p);
        }
        if (ticks % 5 == 0)
            for (Gate g : gates) {
                Location c = new Location(g.world(), g.x() + 0.5, g.y() + 3, g.z() + 0.5);
                if (!g.world().isChunkLoaded(g.x() >> 4, g.z() >> 4)) continue;
                g.world().spawnParticle(Particle.PORTAL, c, 12, 1.0, 1.8, 0.2, 0.3);
                g.world().spawnParticle(Particle.END_ROD, c.clone().add(0, 3.2, 0), 1, 1.2, 0.1, 0.1, 0.01);
            }
    }

    void quit(Player p) {
        in.remove(p.getUniqueId());
    }
}
