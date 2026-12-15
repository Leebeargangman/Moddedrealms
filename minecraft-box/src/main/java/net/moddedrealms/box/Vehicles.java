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
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.util.BoundingBox;
import org.bukkit.util.Vector;

/**
 * Vehicles: little rides for Box 1 (Mine Kart, Dirt Bike, Quad Bike, Hover Drill) and bigger ones that only work in
 * the bigger boxes (Drill Tank from Box 4 up to the Omega Titan in Box 17). Buy one once, spawn it from the Garage
 * (/garage) or a box's shop. You steer by looking where you want to go; W/S throttle, sprint boosts, jump hops
 * (bikes, walkers) or climbs (hover vehicles), sneak gets out.
 *
 * <p>Each vehicle has a body (a box about the size of its model) that never goes into blocks: it steps up small
 * ledges, stops at walls, and the digging ones dig out the mine blocks in its way first, a tunnel as wide and tall
 * as the body (only in mines your rank allows; each block pays like mining by hand, the big bores a bit less).
 * Look down to drill down. Engines, tracks and drills make their own sounds.
 */
final class Vehicles {

    static final double SEAT = 0.55; // the seat sits this far above the vehicle's base, so the rider is on top of it
    static final double HOVER = 1.2; // hover vehicles float this far over the ground
    private static final boolean DEBUG = Boolean.getBoolean("box.debugvehicles");

    enum Engine { BUZZ, MOTOR, HOVER, TRACKS, WALKER, TITAN }

    enum Type {
        MINE_KART("Mine Kart", "mine_kart", Material.MINECART, 5, 1, 0.45, false, 0, 0, 0, 0, Engine.BUZZ, "Quick little kart"),
        DIRT_BIKE("Dirt Bike", "dirt_bike", Material.LEATHER_HORSE_ARMOR, 8, 1, 0.72, false, 0, 0, 0.5, 0, Engine.MOTOR, "Fastest ride in Box 1, big jumps (space)"),
        QUAD_BIKE("Quad Bike", "quad_bike", Material.SADDLE, 12, 1, 0.62, false, 0, 0, 0.45, 0, Engine.MOTOR, "Fast, and jumps (space)"),
        HOVER_DRILL("Hover Drill", "hover_drill", Material.ELYTRA, 22, 1, 0.55, true, 2, 2, 0, 3.5, Engine.HOVER, "Hovers (space to climb), drills a 2x2 tunnel through mines"),
        DRILL_TANK("Drill Tank", "drill_tank", Material.IRON_BLOCK, 60, 4, 0.42, false, 3, 3, 0, 0, Engine.TRACKS, "Tracks and a big drill: digs a 3x3 tunnel through mines"),
        HOVER_BIKE("Hover Bike", "hover_bike", Material.PRISMARINE_CRYSTALS, 85, 5, 0.95, true, 0, 0, 0, 4, Engine.HOVER, "Very fast hover bike for crossing the big boxes"),
        MINING_MECH("Mining Mech", "mining_mech", Material.NETHERITE_PICKAXE, 140, 7, 0.5, false, 3, 3, 0.75, 0, Engine.WALKER, "Walks over anything, leaps (space) and smashes 3x3"),
        QUARRY_CRAWLER("Quarry Crawler", "quarry_crawler", Material.ORANGE_CONCRETE, 170, 8, 0.4, false, 5, 5, 0, 0, Engine.TRACKS, "Slow, but grinds a 5x5 tunnel through mines"),
        LASER_ROVER("Laser Rover", "laser_rover", Material.END_ROD, 235, 10, 0.6, true, 3, 3, 0, 3.5, Engine.HOVER, "Hovers and lasers a 3x3 line 6 blocks ahead"),
        SKY_SKIFF("Sky Skiff", "sky_skiff", Material.WHITE_WOOL, 270, 11, 0.9, true, 0, 0, 0, 12, Engine.HOVER, "A flying boat: climbs high (space) over the whole box"),
        TUNNEL_BORER("Tunnel Borer", "tunnel_borer", Material.HEAVY_CORE, 350, 13, 0.5, true, 5, 5, 0, 3.5, Engine.TRACKS, "Flies and bores a 5x5 tunnel through mines"),
        QUAKE_WALKER("Quake Walker", "quake_walker", Material.NETHERITE_BLOCK, 390, 14, 0.55, false, 5, 6, 0.9, 0, Engine.WALKER, "A giant walker: huge leaps, smashes 5x6"),
        PLANET_CRACKER("Planet Cracker", "planet_cracker", Material.NETHER_STAR, 465, 16, 0.65, true, 7, 7, 0, 3.5, Engine.TITAN, "Cracks a 7x7 hole through anything in a mine"),
        OMEGA_TITAN("Omega Titan", "omega_titan", Material.BEACON, 500, 17, 0.7, true, 9, 9, 0, 5, Engine.TITAN, "The Omega Core's flying fortress: a 9x9 bore");

        final String label, model, blurb;
        final Material icon;
        final int rank, tier, digW, digH;
        final double speed, jump, climb;
        final boolean hover;
        final Engine engine;

        Type(String label, String model, Material icon, int rank, int tier, double speed, boolean hover, int digW, int digH, double jump, double climb,
             Engine engine, String blurb) {
            this.label = label;
            this.model = model;
            this.icon = icon;
            this.rank = rank;
            this.tier = tier;
            this.speed = speed;
            this.hover = hover;
            this.digW = digW;
            this.digH = digH;
            this.jump = jump;
            this.climb = climb;
            this.engine = engine;
            this.blurb = blurb;
        }

        boolean digs() {
            return digW > 0;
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
        final double hw, hl, h; // the body: half width, half length (to the nose), height
        double speed, vy, height;
        int digCooldown, soundIn, hum;

        Ride(Type type, ArmorStand seat, Models.Instance model, double hw, double hl, double h) {
            this.type = type;
            this.seat = seat;
            this.model = model;
            this.hw = hw;
            this.hl = hl;
            this.h = h;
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
        int here = plugin.realms.tierOf(p);
        if (t.tier > here) {
            plugin.deny(p, "The " + t.label + " is too big for " + Realms.tierName(here) + " - it works in " + Realms.tierName(t.tier) + " (Box " + t.tier + ") and up");
            return;
        }
        despawn(p);
        // the body: as big as the model, but never bigger than the tunnel it digs
        float[] size = plugin.models.size(t.model);
        double hw = Math.max(0.4, size[0] / 2 * 0.9), hl = Math.max(hw, size[2] / 2 * 0.9), h = Math.max(0.8, size[1] * 0.9);
        if (t.digs()) { // a digger's body is the size of the tunnel it digs, so it never scrapes the sides
            hw = t.digW / 2.0 - 0.06;
            hl = Math.max(hw, Math.min(hl, hw + 0.8));
            h = Math.max(0.8, t.digH - (t.hover ? 1.0 : 0.1));
        } else hw = Math.min(hw, 1.2);
        Location at = p.getLocation().clone();
        at.setPitch(0);
        double ground = groundAt(at, hw, at.getY() + 1.1);
        at.setY(ground + (t.hover ? HOVER : 0));
        if (collides(at.getWorld(), at, at.getYaw(), hw, hl, h)) at.setY(p.getLocation().getY()); // tight spot: start where the player stands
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
        Ride r = new Ride(t, seat, model, hw, hl, h);
        r.height = at.getY();
        rides.put(p.getUniqueId(), r);
        seat.addPassenger(p);
        startSound(at, t);
        p.sendActionBar(Component.text(t.label + ": look to steer, W/S to drive, sprint to boost, " + (t.hover ? "jump to climb, " : t.jump > 0 ? "jump to hop, " : "")
                + (t.digs() ? "look down to drill down, " : "") + "sneak to get out", NamedTextColor.GOLD));
    }

    void despawn(Player p) {
        Ride r = rides.remove(p.getUniqueId());
        if (r == null) return;
        r.seat.eject();
        r.seat.remove();
        plugin.models.remove(r.model);
        plugin.antiCheat.exempt(p, 2000);
        stopSound(r);
    }

    /** Getting off (sneak), teleporting, quitting: the vehicle goes back in the garage. */
    void dismounted(Player p, Entity from) {
        Ride r = rides.get(p.getUniqueId());
        if (r != null && r.seat.equals(from)) plugin.getServer().getScheduler().runTask(plugin, () -> despawn(p));
    }

    // ---------------------------------------------------------------- the body

    private static Vector forward(float yaw) {
        return new Vector(-Math.sin(Math.toRadians(yaw)), 0, Math.cos(Math.toRadians(yaw)));
    }

    /** The body at `at` (feet), as two boxes: the middle and the nose. */
    private static BoundingBox[] body(Location at, float yaw, double hw, double hl, double h) {
        double x = at.getX(), y = at.getY(), z = at.getZ();
        BoundingBox mid = new BoundingBox(x - hw, y + 0.02, z - hw, x + hw, y + h, z + hw);
        if (hl <= hw + 0.05) return new BoundingBox[]{mid};
        Vector f = forward(yaw).multiply(hl - hw);
        return new BoundingBox[]{mid, mid.clone().shift(f)};
    }

    private static boolean collides(World w, Location at, float yaw, double hw, double hl, double h) {
        for (BoundingBox b : body(at, yaw, hw, hl, h)) if (w.hasCollisionsIn(b)) return true;
        return false;
    }

    /** The top of the highest solid block under the body, looking no higher than `fromY`. */
    private double groundAt(Location at, double hw, double fromY) {
        World w = at.getWorld();
        double best = BoxPlugin.GROUND + 1;
        double r = Math.max(0, hw - 0.1);
        double[][] pts = {{0, 0}, {r, r}, {-r, r}, {r, -r}, {-r, -r}};
        for (double[] o : pts) {
            int x = (int) Math.floor(at.getX() + o[0]), z = (int) Math.floor(at.getZ() + o[1]);
            for (int y = (int) Math.floor(fromY); y >= BoxPlugin.GROUND - 1; y--) {
                Block b = w.getBlockAt(x, y, z);
                if (b.isPassable()) continue;
                double top = b.getBoundingBox().getMaxY();
                if (top > fromY + 0.01) continue; // only part of it is above where we look from
                best = Math.max(best, top);
                break;
            }
        }
        return best;
    }

    // ---------------------------------------------------------------- driving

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
                stopSound(r);
                continue;
            }
            drive(p, r, in);
        }
    }

    private void drive(Player p, Ride r, Input in) {
        Type t = r.type;
        World w = plugin.world;
        double max = t.speed * (in.isSprint() ? 1.3 : 1);
        if (in.isForward()) r.speed = Math.min(max, r.speed + 0.04);
        else if (in.isBackward()) r.speed = Math.max(-max * 0.4, r.speed - 0.05);
        else r.speed *= 0.9;
        if (Math.abs(r.speed) < 0.005) r.speed = 0;
        float yaw = p.getLocation().getYaw();
        float pitch = p.getLocation().getPitch();
        Location cur = r.seat.getLocation().subtract(0, SEAT, 0);
        cur.setYaw(yaw);
        Vector dir = forward(yaw);
        if (r.digCooldown > 0) r.digCooldown--;

        // look down: drill straight down
        if (t.digs() && pitch > 45 && r.digCooldown <= 0 && digDown(p, r, cur)) r.digCooldown = digDelay(t);

        // turning on the spot must not push the nose into a wall (a digger digs its way round instead)
        if (collides(w, cur, yaw, r.hw, r.hl, r.h) && !collides(w, cur, yaw, r.hw, r.hw, r.h) && t.digs() && r.digCooldown <= 0 && dig(p, r, cur, dir))
            r.digCooldown = digDelay(t);
        if (collides(w, cur, yaw, r.hw, r.hl, r.h) && !collides(w, cur, yaw, r.hw, r.hw, r.h)) {
            yaw = r.seat.getLocation().getYaw();
            cur.setYaw(yaw);
            dir = forward(yaw);
        }

        Location next = cur.clone().add(dir.clone().multiply(r.speed));
        next.setYaw(yaw);
        if (!plugin.allowedArea(next) || plugin.inPit(next) || plugin.realms.tierAt(next) < t.tier) {
            r.speed = 0;
            next = cur.clone();
        }

        if (t.hover) {
            double ground = groundAt(next, r.hw, r.height + 0.2);
            double target = ground + HOVER + (in.isJump() ? t.climb : 0);
            double ny = r.height + Math.max(-0.12, Math.min(0.15, target - r.height));
            next.setY(ny);
            if (blocked(p, r, next, dir)) {
                Location flat = next.clone();
                flat.setY(r.height); // try straight on at the old height, then just up/down
                if (!blocked(p, r, flat, dir)) next = flat;
                else {
                    r.speed = Math.min(r.speed, 0.12);
                    Location up = cur.clone();
                    up.setY(ny);
                    next = collides(w, up, yaw, r.hw, r.hl, r.h) ? cur.clone() : up;
                }
            }
            r.height = next.getY();
        } else {
            double step = t.jump >= 0.7 ? 2.1 : 1.1;
            // a digger meeting a mine tunnels straight in instead of climbing it a block at a time
            if (t.digs() && r.speed > 0.005 && mineAhead(next, dir, r)) step = 0.3;
            double ground = groundAt(next, r.hw, cur.getY() + step);
            if (in.isJump() && t.jump > 0 && Math.abs(cur.getY() - groundAt(cur, r.hw, cur.getY() + 0.3)) < 0.05) r.vy = t.jump;
            r.vy -= 0.06;
            double y = cur.getY() + r.vy;
            if (y <= ground) { // on the ground (or stepping up a ledge)
                y = Math.min(ground, cur.getY() + step);
                r.vy = 0;
            }
            next.setY(y);
            if (blocked(p, r, next, dir)) {
                // can't go there: stay put, but still fall or land
                Location stay = cur.clone();
                double g = groundAt(stay, r.hw, cur.getY() + 0.3);
                double sy = Math.max(g, cur.getY() + Math.min(0, r.vy));
                stay.setY(sy);
                if (collides(w, stay, yaw, r.hw, r.hl, r.h)) stay.setY(cur.getY());
                if (sy <= g) r.vy = 0;
                next = stay;
                r.speed = Math.min(r.speed, 0.12);
            }
        }
        if (DEBUG && plugin.ticks() % 10 == 0)
            plugin.getLogger().info(String.format("vehicle %s %s at %.2f %.2f %.2f speed %.2f inBlocks=%s dig=%d pitch=%.0f", p.getName(), t, next.getX(), next.getY(), next.getZ(), r.speed,
                    collides(w, next, yaw, r.hw, r.hl, r.h), r.digCooldown, pitch));
        r.seat.teleport(next.clone().add(0, SEAT, 0), TeleportFlag.EntityState.RETAIN_PASSENGERS);
        plugin.models.move(r.model, next);
        boolean moving = next.distanceSquared(cur) > 1e-4;
        if (moving || r.digCooldown > 0) {
            plugin.models.animate(r.model, 1);
            if (moving && plugin.ticks() % 4 == 0)
                w.spawnParticle(t.hover ? Particle.END_ROD : Particle.CLOUD, next.clone().add(0, 0.2, 0), 2, r.hw * 0.4, 0.05, r.hw * 0.4, 0.01);
        }
        engine(r, next, moving);
    }

    /**
     * True if the body can't be at `to`. A digging vehicle first digs out the mine blocks in its way (if its drill
     * is ready) and only counts as blocked by what's left.
     */
    private boolean blocked(Player p, Ride r, Location to, Vector dir) {
        World w = to.getWorld();
        if (!collides(w, to, to.getYaw(), r.hw, r.hl, r.h)) return false;
        if (DEBUG && plugin.ticks() % 10 == 0) for (BoundingBox bb : body(to, to.getYaw(), r.hw, r.hl, r.h))
            for (int x = (int) Math.floor(bb.getMinX()); x <= (int) Math.floor(bb.getMaxX()); x++)
                for (int y = (int) Math.floor(bb.getMinY()); y <= (int) Math.floor(bb.getMaxY()); y++)
                    for (int z = (int) Math.floor(bb.getMinZ()); z <= (int) Math.floor(bb.getMaxZ()); z++) {
                        Block b = w.getBlockAt(x, y, z);
                        if (!b.isPassable()) plugin.getLogger().info("vehicle blocked by " + b.getType() + " at " + x + " " + y + " " + z + " box " + bb);
                    }
        if (!r.type.digs() || r.speed <= 0.005 || r.digCooldown > 0) return true; // speed > 0: pushing forward
        if (dig(p, r, to, dir)) r.digCooldown = digDelay(r.type);
        return collides(w, to, to.getYaw(), r.hw, r.hl, r.h);
    }

    private boolean mineAhead(Location at, Vector dir, Ride r) {
        Location nose = at.clone().add(dir.clone().multiply(r.hl + 0.3));
        for (double y = 0.5; y < Math.min(2, r.h); y += 1) {
            Block b = nose.clone().add(0, y, 0).getBlock();
            Mines.Mine m = plugin.mines.at(b.getX(), b.getY(), b.getZ());
            if (m != null && m.isMineBlock(b.getType())) return true;
        }
        return false;
    }

    private static int digDelay(Type t) {
        return t.digW >= 7 ? 5 : t.digW >= 5 ? 4 : 3;
    }

    // ---------------------------------------------------------------- digging

    /**
     * Dig the mine blocks in the way: everything the body would touch here and one or two blocks further on (the
     * Laser Rover six). The body is digW wide and digH tall, so that's the tunnel. True if anything was dug.
     */
    private boolean dig(Player p, Ride r, Location at, Vector dir) {
        Type t = r.type;
        int depth = t == Type.LASER_ROVER ? 6 : t.digW >= 5 ? 2 : 1;
        // every block the body touches here and a little further on (a hover vehicle's tunnel goes down to the
        // ground under it, so it doesn't climb as it digs)
        double floor = t.hover ? Math.floor(at.getY() - HOVER + 0.01) : at.getY();
        java.util.Set<Block> todo = new java.util.LinkedHashSet<>();
        World w = at.getWorld();
        for (BoundingBox b : body(at, at.getYaw(), r.hw, r.hl, r.h)) {
            BoundingBox reach = b.clone().union(b.clone().shift(dir.clone().multiply(depth)));
            reach.resize(reach.getMinX(), Math.min(reach.getMinY(), floor), reach.getMinZ(), reach.getMaxX(), reach.getMaxY(), reach.getMaxZ());
            for (int x = (int) Math.floor(reach.getMinX()); x <= (int) Math.floor(reach.getMaxX() - 1e-6); x++)
                for (int y = (int) Math.floor(reach.getMinY() + 1e-6); y <= (int) Math.floor(reach.getMaxY() - 1e-6); y++)
                    for (int z = (int) Math.floor(reach.getMinZ()); z <= (int) Math.floor(reach.getMaxZ() - 1e-6); z++) todo.add(w.getBlockAt(x, y, z));
        }
        return breakAll(p, t, todo, at);
    }

    /** Looking down: dig the layer under the body. */
    private boolean digDown(Player p, Ride r, Location at) {
        Type t = r.type;
        int under = (int) Math.floor((t.hover ? at.getY() - HOVER : at.getY()) - 0.5);
        java.util.Set<Block> todo = new java.util.LinkedHashSet<>();
        World w = at.getWorld();
        for (BoundingBox b : body(at, at.getYaw(), r.hw, r.hl, r.h))
            for (int x = (int) Math.floor(b.getMinX()); x <= (int) Math.floor(b.getMaxX() - 1e-6); x++)
                for (int z = (int) Math.floor(b.getMinZ()); z <= (int) Math.floor(b.getMaxZ() - 1e-6); z++) todo.add(w.getBlockAt(x, under, z));
        return breakAll(p, t, todo, at);
    }

    private boolean breakAll(Player p, Type t, Iterable<Block> blocks, Location at) {
        Profile pr = plugin.profiles.get(p);
        // bigger bores dig many more blocks a metre, so each pays less (about what the old fixed bores paid)
        double share = switch (t) {
            case HOVER_DRILL -> 0.3;
            case DRILL_TANK, MINING_MECH -> 0.85;
            case LASER_ROVER -> 0.6;
            case QUARRY_CRAWLER, TUNNEL_BORER -> 0.5;
            case QUAKE_WALKER -> 0.45;
            case PLANET_CRACKER -> 0.4;
            default -> 0.3;
        };
        int cap = 500;
        int hits = 0;
        double total = 0;
        boolean locked = false;
        int cracked = 0, toughRank = 0;
        double crackedMost = 0;
        double strength = Toughness.power(t.rank);
        for (Block b : blocks) {
            if (hits + cracked >= cap) break;
            Mines.Mine m = plugin.mines.at(b.getX(), b.getY(), b.getZ());
            if (m == null || !m.isMineBlock(b.getType())) continue;
            if (Mines.rankFor(m.n) > pr.rank) {
                locked = true;
                continue;
            }
            // blocks of higher-rank mines take a few passes of the drill
            if (!plugin.toughness.hit(b, m, strength)) {
                if (cracked++ % 6 == 0) plugin.toughness.dust(b);
                crackedMost = Math.max(crackedMost, plugin.toughness.damage(b));
                toughRank = Math.max(toughRank, Mines.rankFor(m.n));
                continue;
            }
            Material type = b.getType();
            double v = plugin.mines.value(m, type) * plugin.econ.sellMult(pr) * plugin.econ.fortuneMult(pr) * share;
            pr.add(v);
            pr.blocks++;
            m.left--;
            total += v;
            if (hits % 4 == 0) b.getWorld().spawnParticle(Particle.BLOCK, b.getLocation().add(0.5, 0.5, 0.5), 6, 0.3, 0.3, 0.3, type.createBlockData());
            b.setType(Material.AIR, false);
            hits++;
        }
        if (hits == 0 && cracked == 0) {
            if (locked) p.sendActionBar(Component.text("That mine is locked for you - rank up to dig it", NamedTextColor.RED));
            return false;
        }
        if (hits == 0)
            p.sendActionBar(Component.text("Grinding through Rank " + toughRank + " blocks... " + (int) Math.round(crackedMost * 100) + "%", NamedTextColor.YELLOW)
                    .append(Component.text("  (higher-rank vehicles dig them faster)", NamedTextColor.GRAY)));
        else p.sendActionBar(Component.text("+" + Econ.money(total) + (hits > 1 ? " (" + hits + " blocks)" : ""), NamedTextColor.GREEN));
        World w = at.getWorld();
        float pitch = t.digW >= 5 ? 0.6f : 0.8f;
        if (t == Type.LASER_ROVER) {
            w.playSound(at, Sound.BLOCK_BEACON_POWER_SELECT, 0.7f, 1.8f);
            Vector d = forward(at.getYaw());
            for (double s = 1; s < 6; s += 0.5)
                w.spawnParticle(Particle.DUST, at.clone().add(0, 1, 0).add(d.clone().multiply(s)), 1, 0, 0, 0, 0, new Particle.DustOptions(org.bukkit.Color.RED, 1.2f));
        } else {
            w.playSound(at, Sound.BLOCK_GRINDSTONE_USE, 0.7f, pitch);
            w.playSound(at, Sound.BLOCK_STONE_BREAK, 0.9f, pitch);
            if (t.digW >= 7) w.playSound(at, Sound.ENTITY_GENERIC_EXPLODE, 0.35f, 1.6f);
        }
        return true;
    }

    // ---------------------------------------------------------------- sound

    private void startSound(Location at, Type t) {
        World w = at.getWorld();
        switch (t.engine) {
            case BUZZ, MOTOR -> {
                w.playSound(at, Sound.BLOCK_PISTON_EXTEND, 0.6f, t.engine == Engine.BUZZ ? 1.6f : 1.1f);
                w.playSound(at, Sound.ENTITY_BEE_LOOP_AGGRESSIVE, 0.5f, t.engine == Engine.BUZZ ? 1.6f : 0.8f);
            }
            case HOVER -> w.playSound(at, Sound.BLOCK_BEACON_ACTIVATE, 0.6f, 1.6f);
            case TRACKS -> {
                w.playSound(at, Sound.BLOCK_PISTON_EXTEND, 0.8f, 0.6f);
                w.playSound(at, Sound.ENTITY_IRON_GOLEM_REPAIR, 0.7f, 0.6f);
            }
            case WALKER -> w.playSound(at, Sound.ENTITY_IRON_GOLEM_REPAIR, 0.9f, 0.5f);
            case TITAN -> {
                w.playSound(at, Sound.BLOCK_BEACON_ACTIVATE, 1f, 0.5f);
                w.playSound(at, Sound.BLOCK_RESPAWN_ANCHOR_CHARGE, 0.8f, 0.6f);
            }
        }
    }

    private void stopSound(Ride r) {
        Location at = r.seat.getLocation();
        if (at.getWorld() == null) return;
        at.getWorld().playSound(at, r.type.engine == Engine.HOVER || r.type.engine == Engine.TITAN ? Sound.BLOCK_BEACON_DEACTIVATE : Sound.BLOCK_PISTON_CONTRACT, 0.6f,
                r.type.engine == Engine.TITAN ? 0.5f : 1f);
    }

    /** The engine note: louder, faster and higher the faster you go; a quiet idle when stopped. */
    private void engine(Ride r, Location at, boolean moving) {
        if (--r.soundIn > 0) return;
        Type t = r.type;
        World w = at.getWorld();
        double f = Math.min(1, Math.abs(r.speed) / Math.max(0.01, t.speed));
        float vol = (float) (moving ? 0.35 + 0.35 * f : 0.18);
        switch (t.engine) {
            case BUZZ, MOTOR -> {
                boolean buzz = t.engine == Engine.BUZZ;
                // a putt-putt beat that speeds up with the throttle, and a motor hum under it now and then
                w.playSound(at, Sound.BLOCK_NOTE_BLOCK_BASEDRUM, vol * 0.7f, (float) ((buzz ? 1.1 : 0.55) + (buzz ? 0.8 : 0.9) * f));
                if (r.hum-- <= 0) {
                    w.playSound(at, buzz ? Sound.ENTITY_BEE_LOOP : Sound.ENTITY_BEE_LOOP_AGGRESSIVE, vol * 0.8f, (float) ((buzz ? 1.2 : 0.6) + 0.8 * f));
                    r.hum = moving ? 5 : 3;
                }
                r.soundIn = moving ? (int) Math.round(5 - 3 * f) : 7;
            }
            case HOVER -> {
                w.playSound(at, Sound.BLOCK_BEACON_AMBIENT, vol + 0.2f, (float) (1.3 + 0.6 * f));
                if (moving) w.playSound(at, Sound.ENTITY_PHANTOM_FLAP, vol * 0.5f, (float) (1.4 + 0.5 * f));
                r.soundIn = moving ? 30 : 40;
            }
            case TRACKS -> {
                if (moving) {
                    w.playSound(at, Sound.ENTITY_IRON_GOLEM_STEP, vol, (float) (0.5 + 0.3 * f));
                    w.playSound(at, Sound.BLOCK_CHAIN_STEP, vol, (float) (0.6 + 0.4 * f));
                    r.soundIn = (int) Math.round(8 - 4 * f);
                } else {
                    w.playSound(at, Sound.BLOCK_NOTE_BLOCK_BASEDRUM, 0.3f, 0.5f);
                    r.soundIn = 10;
                }
            }
            case WALKER -> {
                if (moving) {
                    w.playSound(at, Sound.ENTITY_IRON_GOLEM_STEP, vol + 0.2f, 0.5f);
                    w.playSound(at, Sound.ENTITY_WARDEN_STEP, vol, 0.6f);
                    r.soundIn = (int) Math.round(12 - 5 * f);
                } else {
                    w.playSound(at, Sound.BLOCK_PISTON_CONTRACT, 0.15f, 0.6f);
                    r.soundIn = 30;
                }
            }
            case TITAN -> {
                w.playSound(at, Sound.BLOCK_BEACON_AMBIENT, vol + 0.3f, (float) (0.5 + 0.3 * f));
                w.playSound(at, Sound.ENTITY_WARDEN_HEARTBEAT, vol, 0.5f);
                r.soundIn = moving ? 30 : 40;
            }
        }
    }

    // ---------------------------------------------------------------- others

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
