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
 * Vehicles: the Mine Kart, the Quad Bike, the Hover Drill, and the big diggers that only work in the bigger boxes
 * (Drill Tank, Mining Mech, Laser Rover, Tunnel Borer, Planet Cracker). Buy one once, then spawn it from the Garage
 * (/garage). You steer by looking where you want to go; W/S throttle, sprint boosts, jump hops (Quad) or climbs
 * (Hover Drill), sneak gets out. The Hover Drill hovers and drills through any mine you're allowed in, paying like
 * mining by hand. Box world only, not in the Battle Pit. Drawn as resource-pack models with fallbacks.
 */
final class Vehicles {

    static final double SEAT = 0.55; // the seat sits this far above the vehicle's base, so the rider is on top of it

    enum Type {
        MINE_KART("Mine Kart", "mine_kart", Material.MINECART, 5, 0.45, false, 1, 0, "Quick little kart"),
        QUAD_BIKE("Quad Bike", "quad_bike", Material.SADDLE, 12, 0.62, false, 1, 0, "Fast, and jumps (space)"),
        HOVER_DRILL("Hover Drill", "hover_drill", Material.ELYTRA, 22, 0.55, true, 1, 1, "Hovers (space to climb) and drills through mines"),
        DRILL_TANK("Drill Tank", "drill_tank", Material.IRON_BLOCK, 60, 0.42, false, 4, 1, "Tracks and a big drill: digs a 3x3 tunnel through mines"),
        MINING_MECH("Mining Mech", "mining_mech", Material.NETHERITE_PICKAXE, 140, 0.5, false, 7, 1, "Walks over anything, leaps (space) and smashes 3x3"),
        LASER_ROVER("Laser Rover", "laser_rover", Material.END_ROD, 235, 0.6, true, 10, 1, "Hovers and lasers a 3x3 line 6 blocks ahead"),
        TUNNEL_BORER("Tunnel Borer", "tunnel_borer", Material.HEAVY_CORE, 350, 0.5, true, 13, 2, "Flies and bores a 5x5 tunnel through mines"),
        PLANET_CRACKER("Planet Cracker", "planet_cracker", Material.NETHER_STAR, 465, 0.65, true, 16, 3, "Cracks a 7x7 hole through anything in a mine");

        final String label, model, blurb;
        final Material icon;
        final int rank, tier, bore;
        final double speed;
        final boolean hover;

        Type(String label, String model, Material icon, int rank, double speed, boolean hover, int tier, int bore, String blurb) {
            this.label = label;
            this.model = model;
            this.icon = icon;
            this.rank = rank;
            this.speed = speed;
            this.hover = hover;
            this.tier = tier;
            this.bore = bore;
            this.blurb = blurb;
        }

        static Type byId(String id) {
            for (Type t : values()) if (t.name().equalsIgnoreCase(id)) return t;
            return null;
        }

        /** The vehicle a box's shop sells (the newest one that works there), or null. */
        static Type forTier(int tier) {
            Type best = null;
            for (Type t : values()) if (t.tier > 1 && t.tier <= tier) best = t;
            return best;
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
        if (t.tier > plugin.realms.tierOf(p)) {
            plugin.deny(p, "The " + t.label + " is too big for this box - it works in " + Realms.tierName(t.tier) + " (Box " + t.tier + ") and up");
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
        p.sendActionBar(Component.text(t.label + ": look to steer, W/S to drive, sprint to boost, " + (t.hover ? "jump to climb, " : t == Type.QUAD_BIKE || t == Type.MINING_MECH ? "jump to hop, " : "")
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
            if (r.type.bore > 0 && r.speed > 0.05 && --r.mineCooldown <= 0) drill(p, r, next, dir);
            if (!plugin.allowedArea(next) || plugin.inPit(next) || next.getWorld() != plugin.world || plugin.realms.tierAt(next) < r.type.tier) {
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
                if (ground > cur.getY() + (r.type == Type.MINING_MECH ? 2.1 : 1.1)) { // a wall
                    r.speed = 0;
                    next = cur.clone();
                    next.setYaw(yaw);
                    ground = cur.getY();
                }
                if (in.isJump() && (r.type == Type.QUAD_BIKE || r.type == Type.MINING_MECH) && Math.abs(cur.getY() - plugin.groundAt(cur)) < 0.05)
                    r.vy = r.type == Type.MINING_MECH ? 0.75 : 0.45;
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

    /**
     * The drilling vehicles break the mine blocks in front of them (only in mines your rank allows): the Hover Drill
     * a 1x2 hole, the bigger ones a 3x3, 5x5 or 7x7 tunnel, the Laser Rover a 3x3 line six blocks long. Each block
     * pays like mining by hand (the big bores a bit less a block, they break so many).
     */
    private void drill(Player p, Ride r, Location at, Vector dir) {
        Profile pr = plugin.profiles.get(p);
        Type t = r.type;
        Vector side = new Vector(-dir.getZ(), 0, dir.getX());
        int w = t == Type.HOVER_DRILL ? 0 : t.bore;
        int depthFrom = 1, depthTo = t == Type.LASER_ROVER ? 6 : t.bore >= 2 ? 2 : 1;
        int yFrom = t == Type.HOVER_DRILL ? 0 : -w + (t.hover ? 0 : w), yTo = t == Type.HOVER_DRILL ? 1 : w + (t.hover ? 0 : w);
        double share = t.bore >= 3 ? 0.45 : t.bore == 2 ? 0.6 : t == Type.LASER_ROVER ? 0.7 : 1;
        int hits = 0, cap = 12 + t.bore * 14;
        double total = 0;
        Location base = at.clone().add(0, 0.5, 0);
        Material shown = null;
        for (int d = depthFrom; d <= depthTo && hits < cap; d++)
            for (int s = -w; s <= w && hits < cap; s++)
                for (int dy = yFrom; dy <= yTo && hits < cap; dy++) {
                    Block b = base.clone().add(dir.clone().multiply(d + 0.2)).add(side.clone().multiply(s)).add(0, dy, 0).getBlock();
                    Mines.Mine m = plugin.mines.at(b.getX(), b.getY(), b.getZ());
                    if (m == null || !m.isMineBlock(b.getType()) || Mines.rankFor(m.n) > pr.rank) continue;
                    Material type = b.getType();
                    double v = plugin.mines.value(m, type) * plugin.econ.sellMult(pr) * plugin.econ.fortuneMult(pr) * share;
                    pr.add(v);
                    pr.blocks++;
                    m.left--;
                    total += v;
                    if (hits % 3 == 0) b.getWorld().spawnParticle(Particle.BLOCK, b.getLocation().add(0.5, 0.5, 0.5), 8, 0.3, 0.3, 0.3, type.createBlockData());
                    b.setType(Material.AIR, false);
                    shown = type;
                    hits++;
                }
        if (hits > 0) {
            p.sendActionBar(Component.text("+" + Econ.money(total) + (hits > 1 ? " (" + hits + " blocks)" : ""), NamedTextColor.GREEN));
            p.getWorld().playSound(at, t == Type.LASER_ROVER ? Sound.BLOCK_BEACON_POWER_SELECT : Sound.BLOCK_STONE_BREAK, 0.8f, t.bore >= 2 ? 0.6f : 0.8f);
            if (t == Type.LASER_ROVER) for (double d = 1; d < 6; d += 0.5)
                p.getWorld().spawnParticle(Particle.DUST, base.clone().add(dir.clone().multiply(d)), 1, 0, 0, 0, 0, new Particle.DustOptions(org.bukkit.Color.RED, 1.2f));
            r.mineCooldown = t.bore >= 3 ? 5 : t.bore == 2 ? 4 : 3;
        }
    }

    /** A player moved into a smaller box: a vehicle too big for it goes back in the garage. */
    void boxChanged(Player p, int tier) {
        Ride r = rides.get(p.getUniqueId());
        if (r != null && r.type.tier > tier) {
            despawn(p);
            p.sendActionBar(Component.text("Your " + r.type.label + " is too big for this box - it's back in the garage", NamedTextColor.YELLOW));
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
