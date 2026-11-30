package net.moddedrealms.box;

import io.papermc.paper.entity.TeleportFlag;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Input;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.block.Block;
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.util.Vector;

/**
 * Vehicles: the Mine Kart, the Quad Bike and the Hover Drill. Buy one once, then spawn it from the Garage
 * (/garage). You steer by looking where you want to go; W/S throttle, sprint boosts, jump hops (Quad) or climbs
 * (Hover Drill), sneak gets out. The Hover Drill hovers and drills through any mine you're allowed in, paying like
 * mining by hand. Box world only, not in the Battle Pit. Drawn as resource-pack models with fallbacks.
 */
final class Vehicles {

    static final double SEAT = 0.55; // the seat sits this far above the vehicle's base, so the rider is on top of it

    enum Type {
        MINE_KART("Mine Kart", "mine_kart", Material.MINECART, 5, 0.45, false),
        QUAD_BIKE("Quad Bike", "quad_bike", Material.SADDLE, 12, 0.62, false),
        HOVER_DRILL("Hover Drill", "hover_drill", Material.ELYTRA, 22, 0.55, true);

        final String label, model;
        final Material icon;
        final int rank;
        final double speed;
        final boolean hover;

        Type(String label, String model, Material icon, int rank, double speed, boolean hover) {
            this.label = label;
            this.model = model;
            this.icon = icon;
            this.rank = rank;
            this.speed = speed;
            this.hover = hover;
        }
    }

    static final class Ride {
        final Type type;
        final ArmorStand seat;
        final Models.Instance model;
        double speed, vy, height;
        int mineCooldown;

        Ride(Type type, ArmorStand seat, Models.Instance model) {
            this.type = type;
            this.seat = seat;
            this.model = model;
        }
    }

    private final BoxPlugin plugin;
    private final Map<UUID, Ride> rides = new HashMap<>();

    Vehicles(BoxPlugin plugin) {
        this.plugin = plugin;
    }

    double cost(Type t) {
        return plugin.econ.rankCost(t.rank) * 2;
    }

    boolean riding(Player p) {
        return rides.containsKey(p.getUniqueId());
    }

    boolean isSeat(Entity e) {
        return "seat".equals(e.getPersistentDataContainer().get(plugin.tag, PersistentDataType.STRING));
    }

    void spawn(Player p, Type t) {
        if (p.getWorld() != plugin.world || plugin.inPit(p.getLocation())) {
            plugin.deny(p, "Vehicles are for Box (not the Battle Pit or the Dungeon)");
            return;
        }
        despawn(p);
        Location at = p.getLocation().clone();
        at.setPitch(0);
        at.setY(plugin.groundAt(at) + (t.hover ? 1.2 : 0));
        ArmorStand seat = at.getWorld().spawn(at, ArmorStand.class, a -> {
            a.setPersistent(false);
            a.setInvisible(true);
            a.setMarker(true);
            a.setGravity(false);
            a.setInvulnerable(true);
            a.setSilent(true);
            a.getPersistentDataContainer().set(plugin.tag, PersistentDataType.STRING, "seat");
        });
        seat.teleport(at.clone().add(0, SEAT, 0));
        Models.Instance model = plugin.models.spawn(t.model, at, true);
        Ride r = new Ride(t, seat, model);
        r.height = at.getY();
        rides.put(p.getUniqueId(), r);
        seat.addPassenger(p);
        p.playSound(at, Sound.ENTITY_MINECART_RIDING, 0.6f, 1.4f);
        p.sendActionBar(Component.text(t.label + ": look to steer, W/S to drive, sprint to boost, " + (t.hover ? "jump to climb, " : t == Type.QUAD_BIKE ? "jump to hop, " : "")
                + "sneak to get out", NamedTextColor.GOLD));
    }

    void despawn(Player p) {
        Ride r = rides.remove(p.getUniqueId());
        if (r == null) return;
        r.seat.eject();
        r.seat.remove();
        plugin.models.remove(r.model);
        plugin.antiCheat.exempt(p, 2000);
    }

    /** Getting off (sneak), teleporting, quitting: the vehicle goes back in the garage. */
    void dismounted(Player p, Entity from) {
        Ride r = rides.get(p.getUniqueId());
        if (r != null && r.seat.equals(from)) plugin.getServer().getScheduler().runTask(plugin, () -> despawn(p));
    }

    /** Every tick: drive. */
    void tick() {
        for (var it = rides.entrySet().iterator(); it.hasNext(); ) {
            var e = it.next();
            Player p = plugin.getServer().getPlayer(e.getKey());
            Ride r = e.getValue();
            if (p == null || !r.seat.isValid() || !r.seat.getPassengers().contains(p)) {
                it.remove();
                r.seat.remove();
                plugin.models.remove(r.model);
                continue;
            }
            plugin.antiCheat.exempt(p, 800);
            Input in = p.getCurrentInput();
            if (in.isSneak()) { // sneak always gets you out
                it.remove();
                r.seat.eject();
                r.seat.remove();
                plugin.models.remove(r.model);
                continue;
            }
            double max = r.type.speed * (in.isSprint() ? 1.3 : 1);
            if (in.isForward()) r.speed = Math.min(max, r.speed + 0.04);
            else if (in.isBackward()) r.speed = Math.max(-max * 0.4, r.speed - 0.05);
            else r.speed *= 0.9;
            if (Math.abs(r.speed) < 0.005) r.speed = 0;
            float yaw = p.getLocation().getYaw();
            Location cur = r.seat.getLocation().subtract(0, SEAT, 0);
            Vector dir = new Vector(-Math.sin(Math.toRadians(yaw)), 0, Math.cos(Math.toRadians(yaw)));
            Location next = cur.clone().add(dir.clone().multiply(r.speed));
            next.setYaw(yaw);
            // what's in front
            Block ahead = next.clone().add(dir.clone().multiply(1.2 * Math.signum(r.speed))).add(0, 0.5, 0).getBlock();
            if (r.type.hover && r.speed > 0.05 && --r.mineCooldown <= 0) drill(p, r, ahead, dir);
            if (!plugin.allowedArea(next) || plugin.inPit(next) || next.getWorld() != plugin.world) {
                r.speed = 0;
                next = cur.clone();
                next.setYaw(yaw);
            }
            double ground = plugin.groundAt(next);
            if (r.type.hover) {
                double target = ground + 1.2 + (in.isJump() ? 3.5 : 0);
                r.height += Math.max(-0.12, Math.min(0.15, target - r.height));
                if (next.getBlock().isPassable() && next.clone().add(0, 1, 0).getBlock().isPassable()) next.setY(r.height);
                else {
                    r.speed = 0;
                    next = cur.clone();
                    next.setYaw(yaw);
                }
            } else {
                if (ground > cur.getY() + 1.1) { // a wall
                    r.speed = 0;
                    next = cur.clone();
                    next.setYaw(yaw);
                    ground = cur.getY();
                }
                if (in.isJump() && r.type == Type.QUAD_BIKE && Math.abs(cur.getY() - plugin.groundAt(cur)) < 0.05) r.vy = 0.45;
                r.vy -= 0.06;
                double y = cur.getY() + r.vy;
                if (y <= ground) {
                    y = ground;
                    r.vy = 0;
                }
                next.setY(y);
            }
            r.seat.teleport(next.clone().add(0, SEAT, 0), TeleportFlag.EntityState.RETAIN_PASSENGERS);
            plugin.models.move(r.model, next);
            if (r.speed != 0) {
                plugin.models.animate(r.model, 1);
                if (plugin.ticks() % 4 == 0) p.getWorld().spawnParticle(r.type.hover ? Particle.END_ROD : Particle.CLOUD, next.clone().add(0, 0.2, 0), 2, 0.3, 0.05, 0.3, 0.01);
            }
        }
    }

    /** The Hover Drill breaks mine blocks it flies into (if your rank allows that mine). */
    private void drill(Player p, Ride r, Block ahead, Vector dir) {
        Profile pr = plugin.profiles.get(p);
        int hits = 0;
        for (int dy = 0; dy <= 1; dy++) {
            Block b = ahead.getRelative(0, dy, 0);
            Mines.Mine m = plugin.mines.at(b.getX(), b.getY(), b.getZ());
            if (m == null || !m.isMineBlock(b.getType()) || Mines.rankFor(m.n) > pr.rank) continue;
            Material type = b.getType();
            double v = plugin.mines.value(m, type) * plugin.econ.sellMult(pr) * plugin.econ.fortuneMult(pr);
            pr.add(v);
            pr.blocks++;
            m.left--;
            b.getWorld().spawnParticle(Particle.BLOCK, b.getLocation().add(0.5, 0.5, 0.5), 12, 0.3, 0.3, 0.3, type.createBlockData());
            b.setType(Material.AIR, false);
            hits++;
            p.sendActionBar(Component.text("+" + Econ.money(v), NamedTextColor.GREEN));
        }
        if (hits > 0) {
            p.getWorld().playSound(ahead.getLocation(), Sound.BLOCK_STONE_BREAK, 0.8f, 0.8f);
            r.mineCooldown = 3;
        }
    }

    void quit(Player p) {
        despawn(p);
    }

    void shutdown() {
        for (UUID id : rides.keySet().toArray(new UUID[0])) {
            Player p = plugin.getServer().getPlayer(id);
            if (p != null) despawn(p);
        }
    }
}
