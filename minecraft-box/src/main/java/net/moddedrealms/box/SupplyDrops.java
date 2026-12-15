package net.moddedrealms.box;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.Display;
import org.bukkit.entity.Interaction;
import org.bukkit.entity.Player;
import org.bukkit.entity.TextDisplay;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.util.Transformation;
import org.joml.AxisAngle4f;
import org.joml.Vector3f;

/**
 * Supply drops: every so often (drops.every-minutes) a crate parachutes into a box where players are, with a light
 * beam over it. The first to tap it gets the loot: money for their rank, and one of rockets, grenades, a crate key,
 * a Pet Egg or tokens. Unclaimed drops vanish after three minutes.
 */
final class SupplyDrops {

    private static final double FALL = 32;

    private final BoxPlugin plugin;
    private long nextAt;
    private Location target;
    private Realms.Realm where;
    private double height; // above the ground while falling; 0 = landed
    private long landedAt;
    private BlockDisplay crate, chute;
    private Interaction hitbox;
    private TextDisplay sign;

    SupplyDrops(BoxPlugin plugin) {
        this.plugin = plugin;
        nextAt = System.currentTimeMillis() + everyMs() / 2;
    }

    private long everyMs() {
        return Math.max(3, plugin.getConfig().getInt("drops.every-minutes", 15)) * 60_000L;
    }

    boolean active() {
        return target != null;
    }

    /** Every second. */
    void second() {
        long now = System.currentTimeMillis();
        if (target == null) {
            if (plugin.getConfig().getBoolean("drops.enabled", true) && now >= nextAt) start(null);
            return;
        }
        World w = target.getWorld();
        for (int y = 0; y < 30; y += 2) w.spawnParticle(Particle.END_ROD, target.clone().add(0, height + 2 + y, 0), 1, 0.05, 0.3, 0.05, 0);
        if (height <= 0 && now - landedAt > 180_000) {
            for (Player p : plugin.realms.players(where))
                p.sendMessage(Component.text("📦 Nobody claimed the supply drop - it's gone.", NamedTextColor.GRAY));
            clear();
        }
    }

    /** Every tick: the crate floats down. */
    void tick() {
        if (target == null || height <= 0) return;
        height = Math.max(0, height - 0.22);
        Location at = target.clone().add(0, height, 0);
        if (crate != null && crate.isValid()) crate.teleport(at.clone().add(-0.6, 0, -0.6));
        if (chute != null && chute.isValid()) chute.teleport(at.clone().add(-1.5, 2.6, -1.5));
        if (height <= 0) land();
    }

    /** Drops a crate in the box of a random player (or near `near`). */
    void start(Location near) {
        clear();
        nextAt = System.currentTimeMillis() + everyMs();
        List<Player> in = new ArrayList<>();
        for (Player p : plugin.world.getPlayers()) if (plugin.allowedArea(p.getLocation()) && Plots.plotAt(p.getLocation().getBlockX(), p.getLocation().getBlockZ()) < 0) in.add(p);
        if (near == null && in.isEmpty()) return;
        ThreadLocalRandom rnd = ThreadLocalRandom.current();
        Location base = near != null ? near : in.get(rnd.nextInt(in.size())).getLocation();
        where = plugin.realms.at(base);
        Location spot = near != null ? near.clone() : plugin.realms.randomSpot(where, new java.util.Random(rnd.nextLong()));
        // on the open floor: not in a mine, not on the Box 1 plaza
        for (int i = 0; near == null && i < 12 && (plugin.mines.at(spot.getBlockX(), BoxPlugin.GROUND + 1, spot.getBlockZ()) != null
                || (where.tier == 1 && Math.hypot(spot.getX(), spot.getZ() - Spawn.SPAWN_Z) < 14)); i++)
            spot = plugin.realms.randomSpot(where, new java.util.Random(rnd.nextLong()));
        if (near == null) spot.setY(BoxPlugin.GROUND + 1);
        spot.setY(plugin.groundAt(spot));
        spot.setX(spot.getBlockX() + 0.5);
        spot.setZ(spot.getBlockZ() + 0.5);
        target = spot;
        height = where.tier >= 3 ? Math.min(FALL, Realms.roofHeight(where.tier) - 4) : FALL;
        double h0 = height;
        World w = spot.getWorld();
        crate = w.spawn(spot.clone().add(-0.6, h0, -0.6), BlockDisplay.class, d -> {
            d.setPersistent(false);
            d.setBlock(Material.BARREL.createBlockData());
            d.setTeleportDuration(2);
            d.setTransformation(new Transformation(new Vector3f(), new AxisAngle4f(), new Vector3f(1.2f, 1.2f, 1.2f), new AxisAngle4f()));
            d.getPersistentDataContainer().set(plugin.tag, PersistentDataType.STRING, "drop");
        });
        chute = w.spawn(spot.clone().add(-1.5, h0 + 2.6, -1.5), BlockDisplay.class, d -> {
            d.setPersistent(false);
            d.setBlock(Material.RED_WOOL.createBlockData());
            d.setTeleportDuration(2);
            d.setTransformation(new Transformation(new Vector3f(), new AxisAngle4f(), new Vector3f(3f, 0.3f, 3f), new AxisAngle4f()));
            d.getPersistentDataContainer().set(plugin.tag, PersistentDataType.STRING, "drop");
        });
        String place = where.tier == 1 ? "Box 1" : where.name;
        for (Player p : plugin.realms.players(where)) {
            p.sendMessage(Component.text("📦 A SUPPLY DROP is falling in " + place + " at " + spot.getBlockX() + ", " + spot.getBlockZ()
                    + " - follow the light beam! First to tap it wins.", NamedTextColor.GOLD, TextDecoration.BOLD));
            p.playSound(p.getLocation(), Sound.ITEM_GOAT_HORN_SOUND_0, 0.6f, 1.2f);
        }
    }

    private void land() {
        World w = target.getWorld();
        w.spawnParticle(Particle.CLOUD, target, 30, 1, 0.2, 1, 0.05);
        w.playSound(target, Sound.BLOCK_WOOD_PLACE, 1f, 0.6f);
        w.playSound(target, Sound.ENTITY_GENERIC_EXPLODE, 0.4f, 1.6f);
        if (chute != null) chute.remove();
        chute = null;
        landedAt = System.currentTimeMillis();
        hitbox = w.spawn(target.clone(), Interaction.class, i -> {
            i.setPersistent(false);
            i.setInteractionWidth(1.4f);
            i.setInteractionHeight(1.4f);
            i.setResponsive(true);
            i.getPersistentDataContainer().set(plugin.tag, PersistentDataType.STRING, "npc:drop");
        });
        sign = plugin.spawn.label(target.clone().add(0, 2.1, 0), Component.text("SUPPLY DROP", NamedTextColor.GOLD, TextDecoration.BOLD).appendNewline()
                .append(Component.text("tap to claim!", NamedTextColor.YELLOW)), 1.1f);
        sign.setBillboard(Display.Billboard.CENTER);
    }

    /** Someone tapped the crate. */
    void claim(Player pl) {
        if (target == null || height > 0 || pl.getWorld() != target.getWorld() || pl.getLocation().distance(target) > 6) return;
        Profile p = plugin.profiles.get(pl);
        ThreadLocalRandom rnd = ThreadLocalRandom.current();
        double money = plugin.econ.rankCost(Math.min(plugin.econ.maxRank, p.rank + 1)) * (0.25 + rnd.nextDouble() * 0.25);
        p.add(money);
        String extra;
        int roll = rnd.nextInt(100);
        if (roll < 25 && p.rank >= Launchers.GRENADE_RANK) {
            plugin.storage.give(pl, plugin.launchers.grenade(4));
            extra = "4 Hand Grenades";
        } else if (roll < 45) {
            plugin.storage.give(pl, plugin.launchers.ammo(Launchers.Ammo.ROCKET, 6));
            extra = "6 Rockets";
        } else if (roll < 70) {
            Power.Rarity k = where.tier >= 10 ? Power.Rarity.EPIC : Power.Rarity.RARE;
            plugin.storage.give(pl, plugin.crates.key(k, 1));
            extra = "a " + k.label + " Crate Key";
        } else if (roll < 82) {
            p.petEggs++;
            extra = "a Pet Egg";
        } else {
            int t = 150 + 50 * where.tier;
            plugin.events.addTokens(p, t);
            extra = t + " tokens";
        }
        target.getWorld().spawnParticle(Particle.TOTEM_OF_UNDYING, target.clone().add(0, 1, 0), 40, 0.5, 0.5, 0.5, 0.3);
        pl.playSound(pl.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, 0.8f, 1.2f);
        pl.sendMessage(Component.text("📦 You claimed the supply drop: " + Econ.money(money) + " and " + extra + "!", NamedTextColor.GOLD));
        for (Player o : plugin.realms.players(where))
            if (o != pl) o.sendMessage(Component.text("📦 " + pl.getName() + " got to the supply drop first.", NamedTextColor.GRAY));
        clear();
    }

    void clear() {
        for (var e : new org.bukkit.entity.Entity[]{crate, chute, hitbox, sign}) if (e != null) e.remove();
        crate = chute = null;
        hitbox = null;
        sign = null;
        target = null;
        where = null;
    }
}
