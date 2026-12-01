package net.moddedrealms.box;

import io.papermc.paper.datacomponent.item.ResolvableProfile;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.block.Block;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Mannequin;
import org.bukkit.entity.Player;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.util.Vector;

/**
 * Clones: copies of you, with your skin and name. They follow you, mine the cube you're standing by (paying you
 * half of what you'd get), gang up on the Ore Golem with you, and fight other players and their clones when you're
 * in the Battle Pit. A clone that's knocked out comes back after 20 seconds.
 */
final class Clones {

    static final double SPEED = 0.24; // blocks a tick, a bit faster than walking so they keep up

    static final class Clone {
        final UUID owner;
        final int index;
        Mannequin body;
        double health = 20;
        long backAt;
        String mode = "follow";
        Location goal;
        Block mining;
        LivingEntity target;
        int swing;

        Clone(UUID owner, int index) {
            this.owner = owner;
            this.index = index;
        }
    }

    private final BoxPlugin plugin;
    private final Map<UUID, List<Clone>> clones = new HashMap<>();
    private int tick;

    Clones(BoxPlugin plugin) {
        this.plugin = plugin;
    }

    int max(Profile p) {
        return p.rank < 3 ? 0 : Math.min(6, 1 + p.rank / 6);
    }

    double cost(int owned) {
        return 5000 * Math.pow(5, owned);
    }

    boolean isClone(Entity e) {
        return e instanceof Mannequin && "clone".equals(e.getPersistentDataContainer().get(plugin.tag, PersistentDataType.STRING));
    }

    Clone of(Entity e) {
        for (List<Clone> l : clones.values()) for (Clone c : l) if (c.body != null && c.body.equals(e)) return c;
        return null;
    }

    Player ownerOf(Entity e) {
        Clone c = of(e);
        return c == null ? null : Bukkit.getPlayer(c.owner);
    }

    void online(Player p) {
        offline(p);
        Profile pr = plugin.profiles.get(p);
        List<Clone> l = new ArrayList<>();
        for (int i = 0; i < Math.min(pr.clones, max(pr)); i++) {
            Clone c = new Clone(p.getUniqueId(), i);
            spawn(p, c);
            l.add(c);
        }
        clones.put(p.getUniqueId(), l);
    }

    void offline(Player p) {
        List<Clone> l = clones.remove(p.getUniqueId());
        if (l != null) for (Clone c : l) if (c.body != null) c.body.remove();
    }

    void shutdown() {
        for (List<Clone> l : clones.values()) for (Clone c : l) if (c.body != null) c.body.remove();
        clones.clear();
    }

    private void spawn(Player p, Clone c) {
        Location at = p.getLocation().add(ThreadLocalRandom.current().nextDouble(-2, 2), 0, ThreadLocalRandom.current().nextDouble(-2, 2));
        at.setY(plugin.groundAt(at));
        c.health = 20 + plugin.profiles.get(p).rank * 0.5;
        c.body = p.getWorld().spawn(at, Mannequin.class, m -> {
            m.setPersistent(false);
            m.getPersistentDataContainer().set(plugin.tag, PersistentDataType.STRING, "clone");
            m.setProfile(ResolvableProfile.resolvableProfile(p.getPlayerProfile()));
            m.customName(Component.text(p.getName() + "'s Clone", NamedTextColor.AQUA));
            m.setCustomNameVisible(true);
            m.setDescription(null);
            m.setInvulnerable(false);
            m.setImmovable(true);
            m.setGravity(false);
            m.setSilent(true);
            m.getEquipment().setItem(EquipmentSlot.HAND, new ItemStack(Material.IRON_PICKAXE));
        });
        p.getWorld().spawnParticle(Particle.CLOUD, at.clone().add(0, 1, 0), 15, 0.3, 0.6, 0.3, 0.02);
    }

    /** Somebody hurt a clone. */
    void damage(Entity body, double amount, Player by) {
        Clone c = of(body);
        if (c == null || c.body == null) return;
        c.health -= amount;
        body.getWorld().spawnParticle(Particle.DAMAGE_INDICATOR, body.getLocation().add(0, 1.5, 0), 3, 0.2, 0.2, 0.2);
        body.getWorld().playSound(body.getLocation(), Sound.ENTITY_PLAYER_HURT, 0.8f, 1);
        c.body.setVelocity(new Vector());
        if (c.health > 0) return;
        body.getWorld().spawnParticle(Particle.POOF, body.getLocation().add(0, 1, 0), 30, 0.3, 0.6, 0.3, 0.05);
        c.body.remove();
        c.body = null;
        c.backAt = System.currentTimeMillis() + 20_000;
        Player owner = Bukkit.getPlayer(c.owner);
        if (owner != null) owner.sendActionBar(Component.text("One of your clones was knocked out! It's back in 20s", NamedTextColor.RED));
        if (by != null) by.sendActionBar(Component.text("Clone knocked out!", NamedTextColor.GOLD));
    }

    /** Every tick. */
    void tick() {
        tick++;
        long now = System.currentTimeMillis();
        for (Map.Entry<UUID, List<Clone>> e : clones.entrySet()) {
            Player p = Bukkit.getPlayer(e.getKey());
            if (p == null || (p.getWorld() != plugin.world && !plugin.dungeon.isDungeon(p.getWorld()))) continue;
            Profile pr = plugin.profiles.get(p);
            for (Clone c : e.getValue()) {
                if (c.body == null || !c.body.isValid()) {
                    if (now >= c.backAt) spawn(p, c);
                    continue;
                }
                if (c.body.getWorld() != p.getWorld() || c.body.getLocation().distanceSquared(p.getLocation()) > 40 * 40) {
                    Location to = p.getLocation().add(ThreadLocalRandom.current().nextDouble(-2, 2), 0, ThreadLocalRandom.current().nextDouble(-2, 2));
                    to.setY(plugin.groundAt(to));
                    c.body.teleport(to);
                    c.mining = null;
                }
                if ((tick + c.index) % 20 == 0) think(p, pr, c);
                move(c);
                act(p, pr, c);
            }
        }
    }

    private void think(Player p, Profile pr, Clone c) {
        Location pl = p.getLocation();
        LivingEntity golem = plugin.golem.entity();
        if (golem != null && golem.getWorld() == pl.getWorld() && golem.getLocation().distanceSquared(pl) < 30 * 30) {
            c.mode = "golem";
            c.target = golem;
            double a = (c.index * 1.05) + (tick / 200.0);
            c.goal = golem.getLocation().add(Math.cos(a) * 3.2, 0, Math.sin(a) * 3.2);
            c.mining = null;
            hold(c, sword(pr));
            return;
        }
        if (plugin.inPit(pl) || plugin.dungeon.isDungeon(pl.getWorld())) {
            LivingEntity best = null;
            double bd = 14 * 14;
            for (LivingEntity t : plugin.targets(p, c.body.getLocation(), 14)) {
                if (!plugin.inPit(t.getLocation()) && !plugin.dungeon.isDungeon(t.getWorld())) continue;
                double d = t.getLocation().distanceSquared(c.body.getLocation());
                if (d < bd) {
                    bd = d;
                    best = t;
                }
            }
            if (best != null) {
                c.mode = "fight";
                c.target = best;
                c.mining = null;
                hold(c, sword(pr));
                return;
            }
        }
        Mines.Mine m = nearMine(pl, pr);
        if (m != null) {
            c.mode = "mine";
            c.target = null;
            hold(c, pr.rank >= 16 ? Material.NETHERITE_PICKAXE : pr.rank >= 6 ? Material.DIAMOND_PICKAXE : Material.IRON_PICKAXE);
            if (c.mining == null || c.mining.getType().isAir() || plugin.mines.at(c.mining.getX(), c.mining.getY(), c.mining.getZ()) != m)
                c.mining = pickBlock(m);
            if (c.mining != null) c.goal = c.mining.getLocation().add(0.5, 1, 0.5);
            return;
        }
        c.mode = "follow";
        c.target = null;
        c.mining = null;
        double a = Math.toRadians(pl.getYaw() + 140 + c.index * 25);
        c.goal = pl.clone().add(-Math.sin(a) * (2.2 + c.index * 0.6), 0, Math.cos(a) * (2.2 + c.index * 0.6));
        hold(c, Material.IRON_PICKAXE);
    }

    private Mines.Mine nearMine(Location l, Profile pr) {
        for (Mines.Mine m : plugin.mines.list) {
            if (Mines.rankFor(m.n) > pr.rank) continue;
            double dx = l.getX() - m.cx, dz = l.getZ() - m.cz;
            if (dx * dx + dz * dz < 13 * 13 && Math.abs(l.getY() - (m.y + Mines.HEIGHT / 2.0)) < 12) return m;
        }
        return null;
    }

    private Block pickBlock(Mines.Mine m) {
        int h = Mines.SIZE / 2;
        for (int tries = 0; tries < 12; tries++) {
            int x = m.cx + ThreadLocalRandom.current().nextInt(-h, h + 1), z = m.cz + ThreadLocalRandom.current().nextInt(-h, h + 1);
            for (int y = m.y + Mines.HEIGHT - 1; y >= m.y; y--) {
                Block b = plugin.world.getBlockAt(x, y, z);
                if (!b.getType().isAir()) {
                    if (m.isMineBlock(b.getType())) return b;
                    break;
                }
            }
        }
        return null;
    }

    private Material sword(Profile pr) {
        return pr.rank >= 16 ? Material.NETHERITE_SWORD : pr.rank >= 8 ? Material.DIAMOND_SWORD : Material.IRON_SWORD;
    }

    private void hold(Clone c, Material m) {
        if (c.body != null && c.body.getEquipment().getItem(EquipmentSlot.HAND).getType() != m)
            c.body.getEquipment().setItem(EquipmentSlot.HAND, new ItemStack(m));
    }

    private void move(Clone c) {
        Location goal = c.mode.equals("fight") && c.target != null && c.target.isValid() ? c.target.getLocation() : c.goal;
        if (goal == null) return;
        Location at = c.body.getLocation();
        if (goal.getWorld() != at.getWorld()) { // left over from before the owner changed world
            c.goal = null;
            c.target = null;
            return;
        }
        Vector d = goal.toVector().subtract(at.toVector()).setY(0);
        double dist = d.length();
        double stop = c.mode.equals("fight") ? 1.6 : c.mode.equals("mine") ? 0.1 : 1.0;
        Location next = at.clone();
        if (dist > stop) next.add(d.normalize().multiply(Math.min(SPEED, dist - stop)));
        double ground = plugin.groundAt(next);
        if (ground > at.getY() + 1.2 && !c.mode.equals("mine")) ground = at.getY(); // a wall: don't climb it, slide
        next.setY(at.getY() + Math.max(-0.5, Math.min(0.6, ground - at.getY())));
        Location look = c.target != null && c.target.isValid() ? c.target.getEyeLocation()
                : c.mining != null ? c.mining.getLocation().add(0.5, 0.5, 0.5) : goal;
        Vector face = look.toVector().subtract(next.toVector().add(new Vector(0, 1.6, 0)));
        if (face.lengthSquared() > 0.01) next.setDirection(face);
        c.body.teleport(next);
    }

    private void act(Player p, Profile pr, Clone c) {
        if (++c.swing < 24) return;
        Location at = c.body.getLocation();
        switch (c.mode) {
            case "golem", "fight" -> {
                if (c.target != null && c.target.getWorld() != at.getWorld()) c.target = null; // owner changed world
                if (c.target == null || !c.target.isValid() || c.target.getLocation().distanceSquared(at) > (c.mode.equals("golem") ? 30 : 9)) return;
                c.swing = 0;
                c.body.swingMainHand();
                plugin.hurt(p, c.target, 2 + pr.rank * 0.15);
            }
            case "mine" -> {
                if (c.mining != null && c.mining.getWorld() != at.getWorld()) c.mining = null;
                if (c.mining == null || c.mining.getLocation().add(0.5, 1, 0.5).distanceSquared(at) > 2.5) return;
                c.swing = 0;
                Mines.Mine m = plugin.mines.at(c.mining.getX(), c.mining.getY(), c.mining.getZ());
                Material type = c.mining.getType();
                if (m == null || !m.isMineBlock(type)) {
                    c.mining = null;
                    return;
                }
                c.body.swingMainHand();
                plugin.world.spawnParticle(Particle.BLOCK, c.mining.getLocation().add(0.5, 0.9, 0.5), 15, 0.3, 0.1, 0.3, type.createBlockData());
                plugin.world.playSound(c.mining.getLocation(), Sound.BLOCK_STONE_BREAK, 0.5f, 1.1f);
                c.mining.setType(Material.AIR, false);
                m.left--;
                double v = plugin.mines.value(m, type) * plugin.econ.sellMult(pr) * plugin.econ.fortuneMult(pr) * 0.5;
                pr.add(v);
                pr.blocks++;
                Block below = c.mining.getRelative(0, -1, 0);
                c.mining = plugin.mines.at(below.getX(), below.getY(), below.getZ()) == m && m.isMineBlock(below.getType()) ? below : pickBlock(m);
                if (c.mining != null) c.goal = c.mining.getLocation().add(0.5, 1, 0.5);
            }
            default -> {
            }
        }
    }

    int count(Player p) {
        List<Clone> l = clones.get(p.getUniqueId());
        return l == null ? 0 : l.size();
    }
}
