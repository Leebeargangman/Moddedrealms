package net.moddedrealms.box;

import io.papermc.paper.datacomponent.DataComponentTypes;
import io.papermc.paper.datacomponent.item.ChargedProjectiles;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.FluidCollisionMode;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.entity.Display;
import org.bukkit.entity.Entity;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.util.BoundingBox;
import org.bukkit.util.RayTraceResult;
import org.bukkit.util.Vector;

/**
 * Explosives: the RPG (one big rocket), the Grenade Launcher (six bouncing 40mm grenades), the Swarm Launcher (a
 * volley of four homing mini-rockets, for bosses) and hand grenades you throw.
 *
 * <p>Blasts hurt only what guns may hurt ({@link BoxPlugin#canTarget}): mobs, bosses, the golem and storm, bank guards
 * in a heist, and players only where PvP is on. They never break the map, but in a mine you've unlocked a blast digs
 * out the blocks it reaches and pays for them (at a cut, since rockets mine fast). Fire one at your own feet in Box
 * for a rocket jump: no damage to yourself.
 *
 * <p>The launchers look like loaded crossbows (vanilla item model, so no pack is needed; Bedrock sees horse armour).
 * Right-click fires, Q reloads, like the guns.
 */
final class Launchers {

    enum Ammo {
        ROCKET("Rocket", Material.PRISMARINE_SHARD, "minecraft:firework_rocket", NamedTextColor.RED),
        GRENADE("40mm Grenade", Material.GUNPOWDER, null, NamedTextColor.GREEN);

        final String label;
        final Material base;
        final String model;
        final NamedTextColor color;

        Ammo(String label, Material base, String model, NamedTextColor color) {
            this.label = label;
            this.base = base;
            this.model = model;
            this.color = color;
        }
    }

    /** What a shot does when it goes off. */
    record Blast(double radius, double damage, double mineRadius, double speed, double gravity, boolean bounce, int fuse, boolean homing,
                 Material look, float size) {
    }

    enum Kind {
        RPG("RPG", "One rocket, one huge blast", NamedTextColor.RED, 30, Ammo.ROCKET, 1, 1, 10, 50,
                new Blast(4.5, 34, 3.2, 2.2, 0.006, false, 0, false, Material.FIREWORK_ROCKET, 0.9f)),
        GRENADE_LAUNCHER("Grenade Launcher", "Six 40mm grenades that bounce, then blow", NamedTextColor.GREEN, 45, Ammo.GRENADE, 6, 1, 12, 70,
                new Blast(3.6, 20, 2.4, 1.25, 0.05, true, 36, false, Material.FIREWORK_STAR, 0.55f)),
        SWARM("Swarm Launcher", "A volley of 4 homing mini-rockets", NamedTextColor.LIGHT_PURPLE, 200, Ammo.ROCKET, 3, 4, 26, 80,
                new Blast(2.8, 16, 2.0, 1.45, 0.0, false, 0, true, Material.FIREWORK_ROCKET, 0.6f));

        final String label, blurb;
        final NamedTextColor color;
        final int rank, capacity, volley, fireDelay, reloadTicks;
        final Ammo ammo;
        final Blast blast;

        Kind(String label, String blurb, NamedTextColor color, int rank, Ammo ammo, int capacity, int volley, int fireDelay, int reloadTicks, Blast blast) {
            this.label = label;
            this.blurb = blurb;
            this.color = color;
            this.rank = rank;
            this.ammo = ammo;
            this.capacity = capacity;
            this.volley = volley;
            this.fireDelay = fireDelay;
            this.reloadTicks = reloadTicks;
            this.blast = blast;
        }
    }

    static final int GRENADE_RANK = 10;
    static final Blast HAND_GRENADE = new Blast(4.0, 22, 2.4, 1.05, 0.06, true, 50, false, Material.FIREWORK_STAR, 0.5f);
    private static final boolean DEBUG = Boolean.getBoolean("box.debugboom");
    private static final double MINE_PAY = 0.35; // a blast pays this share of what the blocks would pay mined by hand

    private static final class State {
        long nextFire, reloadEnd = -1, quietUntil;
        int reloadSlot = -1;
    }

    private static final class Shot {
        final World world;
        final Player shooter;
        final Blast blast;
        final String what;
        Vector pos, vel;
        int age;
        boolean resting, dead;
        LivingEntity target;
        ItemDisplay look;

        Shot(Player shooter, Location from, Vector vel, Blast blast, String what) {
            this.world = from.getWorld();
            this.shooter = shooter;
            this.blast = blast;
            this.what = what;
            this.pos = from.toVector();
            this.vel = vel;
        }
    }

    private final BoxPlugin plugin;
    final NamespacedKey kindKey, roundsKey, ammoKey;
    private final Map<UUID, State> states = new HashMap<>();
    private final List<Shot> shots = new ArrayList<>();
    private long now;

    Launchers(BoxPlugin plugin) {
        this.plugin = plugin;
        kindKey = new NamespacedKey(plugin, "launcher");
        roundsKey = new NamespacedKey(plugin, "lrounds");
        ammoKey = new NamespacedKey(plugin, "lammo");
    }

    // ---------------------------------------------------------------- items

    ItemStack launcher(Kind k) {
        ItemStack it = new ItemStack(Material.IRON_HORSE_ARMOR);
        it.editMeta(m -> {
            m.displayName(Component.text(k.label, k.color, TextDecoration.BOLD).decoration(TextDecoration.ITALIC, false));
            m.lore(List.of(t(k.blurb, NamedTextColor.GRAY),
                    t(k.capacity + (k.volley > 1 ? " volleys of " + k.volley : " shot" + (k.capacity > 1 ? "s" : "")) + " • blast " + k.blast.radius() + " blocks • "
                            + String.format("%.0f", k.blast.damage() / 2) + " ❤", NamedTextColor.GRAY),
                    t("Takes " + k.ammo.label.toLowerCase() + "s", k.ammo.color),
                    t("Blasts dig out mine blocks you've unlocked", NamedTextColor.GOLD),
                    t("Right-click fire • Q reload", NamedTextColor.DARK_GRAY)));
            m.setItemModel(NamespacedKey.minecraft("crossbow"));
            m.getPersistentDataContainer().set(kindKey, PersistentDataType.STRING, k.name());
            m.getPersistentDataContainer().set(roundsKey, PersistentDataType.INTEGER, 0);
            if (k == Kind.SWARM) m.setEnchantmentGlintOverride(true);
        });
        return it;
    }

    ItemStack ammo(Ammo a, int amount) {
        ItemStack it = new ItemStack(a.base, amount);
        it.editMeta(m -> {
            m.displayName(Component.text(a.label, a.color, TextDecoration.BOLD).decoration(TextDecoration.ITALIC, false));
            m.lore(List.of(t(a == Ammo.ROCKET ? "For the RPG and the Swarm Launcher" : "For the Grenade Launcher", NamedTextColor.GRAY)));
            if (a.model != null) m.setItemModel(NamespacedKey.fromString(a.model));
            m.getPersistentDataContainer().set(ammoKey, PersistentDataType.STRING, a.name());
        });
        return it;
    }

    ItemStack grenade(int amount) {
        ItemStack it = new ItemStack(Material.FIREWORK_STAR, amount);
        it.editMeta(m -> {
            m.displayName(Component.text("Hand Grenade", NamedTextColor.DARK_GREEN, TextDecoration.BOLD).decoration(TextDecoration.ITALIC, false));
            m.lore(List.of(t("Right-click to throw: it bounces, then blows", NamedTextColor.GRAY),
                    t("Blast 4 blocks • 11 ❤ • digs out mine blocks", NamedTextColor.GRAY)));
            m.getPersistentDataContainer().set(plugin.pickKey, PersistentDataType.STRING, "grenade");
        });
        return it;
    }

    private static Component t(String s, TextColor c) {
        return Component.text(s, c).decoration(TextDecoration.ITALIC, false);
    }

    Kind kind(ItemStack it) {
        if (it == null || !it.hasItemMeta()) return null;
        String k = it.getItemMeta().getPersistentDataContainer().get(kindKey, PersistentDataType.STRING);
        if (k == null) return null;
        try {
            return Kind.valueOf(k);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    boolean isAmmo(ItemStack it) {
        return it != null && it.hasItemMeta() && it.getItemMeta().getPersistentDataContainer().has(ammoKey);
    }

    boolean isGrenade(ItemStack it) {
        return plugin.isTagged(it, "grenade");
    }

    private int rounds(ItemStack it) {
        Integer v = it.getItemMeta().getPersistentDataContainer().get(roundsKey, PersistentDataType.INTEGER);
        return v == null ? 0 : v;
    }

    private void setRounds(Player p, ItemStack it, int rounds) {
        it.editMeta(m -> m.getPersistentDataContainer().set(roundsKey, PersistentDataType.INTEGER, rounds));
        // loaded launchers show the rocket (or bolt) in the crossbow
        if (rounds > 0) {
            Kind k = kind(it);
            it.setData(DataComponentTypes.CHARGED_PROJECTILES, ChargedProjectiles.chargedProjectiles(
                    List.of(new ItemStack(k != null && k.ammo == Ammo.ROCKET ? Material.FIREWORK_ROCKET : Material.ARROW))));
        } else it.unsetData(DataComponentTypes.CHARGED_PROJECTILES);
        p.getInventory().setItemInMainHand(it);
    }

    private int count(Player p, Ammo a) {
        int n = 0;
        for (ItemStack it : p.getInventory().getContents())
            if (isAmmo(it) && a.name().equals(it.getItemMeta().getPersistentDataContainer().get(ammoKey, PersistentDataType.STRING))) n += it.getAmount();
        return n;
    }

    private int take(Player p, Ammo a, int want) {
        int got = 0;
        for (ItemStack it : p.getInventory().getContents()) {
            if (got >= want) break;
            if (!isAmmo(it) || !a.name().equals(it.getItemMeta().getPersistentDataContainer().get(ammoKey, PersistentDataType.STRING))) continue;
            int n = Math.min(want - got, it.getAmount());
            it.setAmount(it.getAmount() - n);
            got += n;
        }
        return got;
    }

    // ---------------------------------------------------------------- prices

    double launcherCost(Kind k) {
        return Math.max(5000, plugin.econ.rankCost(Math.max(2, k.rank)) * 0.6);
    }

    /** Ammo follows your rank, so blasting a mine roughly pays for its rocket and no more. */
    double ammoCost(Profile p, Ammo a) {
        double rc = plugin.econ.rankCost(Math.min(plugin.econ.maxRank, Math.max(2, p.rank + 1)));
        return Math.max(a == Ammo.ROCKET ? 150 : 60, rc * (a == Ammo.ROCKET ? 0.04 : 0.015));
    }

    double grenadeCost(Profile p) {
        double rc = plugin.econ.rankCost(Math.min(plugin.econ.maxRank, Math.max(2, p.rank + 1)));
        return Math.max(80, rc * 0.02);
    }

    // ---------------------------------------------------------------- input

    /** Right-click with a launcher. */
    void trigger(Player p, ItemStack item) {
        Kind k = kind(item);
        if (k == null) return;
        State s = states.computeIfAbsent(p.getUniqueId(), x -> new State());
        if (s.reloadEnd >= 0 || now < s.nextFire) return;
        if (!plugin.medical.canUseWeapon(p, true)) {
            plugin.deny(p, plugin.medical.whyNot(p));
            return;
        }
        int r = rounds(item);
        if (r <= 0) {
            reload(p, item, k, s);
            return;
        }
        setRounds(p, item, r - 1);
        s.nextFire = now + k.fireDelay;
        Location eye = p.getEyeLocation();
        Vector look = eye.getDirection();
        ThreadLocalRandom rnd = ThreadLocalRandom.current();
        for (int i = 0; i < k.volley; i++) {
            Vector dir = look.clone();
            if (k.volley > 1) dir.add(new Vector(rnd.nextGaussian(), rnd.nextGaussian(), rnd.nextGaussian()).multiply(0.09)).normalize();
            Location from = eye.clone().add(look.clone().multiply(0.8)).add(0, -0.15, 0);
            launch(new Shot(p, from, dir.multiply(k.blast.speed()), k.blast, k.label));
        }
        World w = p.getWorld();
        w.playSound(eye, k.ammo == Ammo.ROCKET ? Sound.ENTITY_FIREWORK_ROCKET_LAUNCH : Sound.ENTITY_GENERIC_EXPLODE, k.ammo == Ammo.ROCKET ? 1.4f : 0.4f,
                k == Kind.RPG ? 0.6f : 1.3f);
        if (k == Kind.RPG) w.playSound(eye, Sound.ITEM_CROSSBOW_SHOOT, 1f, 0.5f);
        w.spawnParticle(Particle.LARGE_SMOKE, eye.clone().subtract(look.clone().multiply(1.2)), 12, 0.15, 0.15, 0.15, 0.03); // back-blast
        w.spawnParticle(Particle.FLAME, eye.clone().add(look.clone().multiply(1)), 6, 0.05, 0.05, 0.05, 0.03);
        Location l = p.getLocation();
        p.setRotation(l.getYaw(), (float) Math.max(-90, l.getPitch() - (k == Kind.RPG ? 6 : 3)));
        if (r - 1 <= 0 && count(p, k.ammo) > 0) s.nextFire = now + 6; // ready to reload
    }

    /** Q with a launcher. */
    void reloadKey(Player p) {
        ItemStack item = p.getInventory().getItemInMainHand();
        Kind k = kind(item);
        if (k == null) return;
        State s = states.computeIfAbsent(p.getUniqueId(), x -> new State());
        if (s.reloadEnd >= 0) return;
        if (rounds(item) >= k.capacity) {
            plugin.deny(p, "Already loaded");
            return;
        }
        reload(p, item, k, s);
    }

    private void reload(Player p, ItemStack item, Kind k, State s) {
        if (p.getGameMode() != GameMode.CREATIVE && count(p, k.ammo) <= 0) {
            plugin.deny(p, "No " + k.ammo.label.toLowerCase() + "s! Shop > Guns & Launchers");
            p.playSound(p.getLocation(), Sound.BLOCK_DISPENSER_FAIL, 0.6f, 1.4f);
            s.nextFire = now + 10;
            return;
        }
        s.reloadEnd = now + k.reloadTicks;
        s.reloadSlot = p.getInventory().getHeldItemSlot();
        p.playSound(p.getLocation(), Sound.ITEM_CROSSBOW_LOADING_START, 0.9f, 0.7f);
    }

    /** Right-click with a hand grenade. */
    void throwGrenade(Player p, ItemStack item) {
        State s = states.computeIfAbsent(p.getUniqueId(), x -> new State());
        if (now < s.nextFire) return;
        if (!plugin.medical.canUseWeapon(p, false)) {
            plugin.deny(p, plugin.medical.whyNot(p));
            return;
        }
        s.nextFire = now + 15;
        if (p.getGameMode() != GameMode.CREATIVE) {
            ItemStack hand = p.getInventory().getItemInMainHand();
            hand.setAmount(hand.getAmount() - 1);
        }
        Location eye = p.getEyeLocation();
        Vector v = eye.getDirection().multiply(HAND_GRENADE.speed()).add(new Vector(0, 0.18, 0));
        launch(new Shot(p, eye.clone().add(eye.getDirection().multiply(0.5)), v, HAND_GRENADE, "Hand Grenade"));
        p.getWorld().playSound(eye, Sound.ENTITY_SNOWBALL_THROW, 0.8f, 0.6f);
        p.swingMainHand();
    }

    void switched(Player p) {
        State s = states.get(p.getUniqueId());
        if (s != null) s.reloadEnd = -1;
    }

    void quit(Player p) {
        states.remove(p.getUniqueId());
    }

    // ---------------------------------------------------------------- flying

    private void launch(Shot s) {
        Location at = s.pos.toLocation(s.world);
        s.look = s.world.spawn(at, ItemDisplay.class, d -> {
            d.setPersistent(false);
            d.setItemStack(new ItemStack(s.blast.look()));
            d.setBillboard(Display.Billboard.CENTER);
            d.setTeleportDuration(1);
            d.getPersistentDataContainer().set(plugin.tag, PersistentDataType.STRING, "shot");
            var tr = d.getTransformation();
            tr.getScale().set(s.blast.size());
            d.setTransformation(tr);
        });
        shots.add(s);
    }

    void tick() {
        now++;
        for (Iterator<Shot> it = shots.iterator(); it.hasNext(); ) {
            Shot s = it.next();
            try {
                step(s);
            } catch (RuntimeException ex) {
                s.dead = true;
                plugin.getLogger().warning("Launcher shot error: " + ex);
            }
            if (s.dead) {
                if (s.look != null) s.look.remove();
                it.remove();
            }
        }
        if (now % 2 == 0) for (Player p : plugin.getServer().getOnlinePlayers()) hold(p);
    }

    private void step(Shot s) {
        s.age++;
        if (s.shooter == null || !s.shooter.isOnline() || s.age > 160) {
            explode(s, s.pos.toLocation(s.world));
            return;
        }
        if (s.blast.fuse() > 0 && s.age >= s.blast.fuse()) {
            explode(s, s.pos.toLocation(s.world));
            return;
        }
        if (!s.world.isChunkLoaded(s.pos.getBlockX() >> 4, s.pos.getBlockZ() >> 4) || s.pos.getY() < s.world.getMinHeight()) {
            s.dead = true;
            return;
        }
        if (s.blast.homing()) home(s);
        if (!s.resting) {
            if (s.blast.bounce() && s.age > 3 && Math.abs(s.vel.getY()) < 0.08 && !s.world.getBlockAt(s.pos.getBlockX(), (int) Math.floor(s.pos.getY() - 0.15), s.pos.getBlockZ()).isPassable())
                s.vel.multiply(new Vector(0.8, 1, 0.8)); // rolling along the ground slows it down
            s.vel.setY(s.vel.getY() - s.blast.gravity());
            double len = s.vel.length();
            if (len > 1e-4) {
                Location from = s.pos.toLocation(s.world);
                Vector dir = s.vel.clone().multiply(1 / len);
                RayTraceResult hit = s.world.rayTrace(from, dir, len, FluidCollisionMode.NEVER, true, 0.25,
                        e -> e instanceof LivingEntity le && e != s.shooter && plugin.canTarget(s.shooter, le));
                if (hit != null && hit.getHitEntity() != null) {
                    explode(s, hit.getHitPosition().toLocation(s.world));
                    return;
                }
                if (hit != null && hit.getHitBlock() != null) {
                    Vector at = hit.getHitPosition();
                    if (!s.blast.bounce()) {
                        explode(s, at.toLocation(s.world));
                        return;
                    }
                    BlockFace face = hit.getHitBlockFace();
                    Vector n = face == null ? new Vector(0, 1, 0) : face.getDirection();
                    double dot = s.vel.dot(n);
                    // bounce back off the face, losing most of the speed into it; the floor adds friction
                    Vector into = n.clone().multiply(dot), along = s.vel.clone().subtract(into);
                    boolean floor = Math.abs(n.getY()) > 0.5;
                    s.vel = along.multiply(floor ? 0.55 : 0.35).subtract(into.multiply(floor ? 0.35 : 0.1)); // walls nearly stop it: it drops where it hits
                    s.pos = at.clone().add(n.clone().multiply(0.12));
                    s.world.playSound(s.pos.toLocation(s.world), Sound.BLOCK_CHAIN_HIT, 0.6f, 1.6f);
                    if (s.vel.length() < 0.12 && n.getY() > 0.5) {
                        s.resting = true;
                        s.vel.zero();
                    }
                } else s.pos.add(s.vel);
            }
        }
        Location l = s.pos.toLocation(s.world);
        if (s.look != null && s.look.isValid()) s.look.teleport(l);
        if (s.blast.bounce()) {
            s.world.spawnParticle(Particle.SMOKE, l, 1, 0, 0, 0, 0);
            if (s.blast.fuse() - s.age < 20 && s.age % 4 == 0) s.world.playSound(l, Sound.BLOCK_NOTE_BLOCK_HAT, 0.7f, 2f);
        } else {
            s.world.spawnParticle(Particle.FLAME, l, 2, 0.04, 0.04, 0.04, 0.01);
            s.world.spawnParticle(Particle.LARGE_SMOKE, l, 1, 0.05, 0.05, 0.05, 0.01);
            if (s.age % 6 == 0) s.world.playSound(l, Sound.ENTITY_FIREWORK_ROCKET_LAUNCH, 0.4f, 1.6f);
        }
    }

    /** Swarm rockets lock on to the nearest thing in front of them and turn toward it. */
    private void home(Shot s) {
        if (s.age < 4) return;
        Location at = s.pos.toLocation(s.world);
        if (s.target == null || !s.target.isValid() || s.target.isDead()) {
            s.target = null;
            double best = Double.MAX_VALUE;
            Vector fwd = s.vel.clone().normalize();
            for (Entity e : s.world.getNearbyEntities(at, 28, 16, 28)) {
                if (!(e instanceof LivingEntity le) || e == s.shooter || !plugin.canTarget(s.shooter, le)) continue;
                Vector to = le.getBoundingBox().getCenter().subtract(s.pos);
                double d = to.length();
                if (d < 0.5 || to.multiply(1 / d).dot(fwd) < 0.55) continue;
                if (d < best) {
                    best = d;
                    s.target = le;
                }
            }
        }
        if (s.target == null) return;
        Vector want = s.target.getBoundingBox().getCenter().subtract(s.pos).normalize();
        double speed = s.blast.speed();
        s.vel = s.vel.clone().normalize().multiply(0.75).add(want.multiply(0.25)).normalize().multiply(speed);
    }

    // ---------------------------------------------------------------- boom

    /** A blast from something that isn't a launcher (the Obsidian Elytra's meteor dive): same rules as a rocket. */
    void boom(Player by, Location at, Blast b, String what) {
        explode(new Shot(by, at, new Vector(), b, what), at);
    }

    private void explode(Shot s, Location at) {
        s.dead = true;
        if (DEBUG) plugin.getLogger().info(String.format("boom %s at %.2f %.2f %.2f age %d resting %s", s.what, at.getX(), at.getY(), at.getZ(), s.age, s.resting));
        World w = at.getWorld();
        Blast b = s.blast;
        boolean big = b.radius() >= 4;
        w.spawnParticle(big ? Particle.EXPLOSION_EMITTER : Particle.EXPLOSION, at, big ? 1 : 3, 0.3, 0.3, 0.3, 0);
        w.spawnParticle(Particle.FLAME, at, (int) (b.radius() * 10), b.radius() / 3, b.radius() / 4, b.radius() / 3, 0.08);
        w.spawnParticle(Particle.LARGE_SMOKE, at, (int) (b.radius() * 6), b.radius() / 3, b.radius() / 4, b.radius() / 3, 0.04);
        w.playSound(at, Sound.ENTITY_GENERIC_EXPLODE, big ? 1.6f : 1.1f, big ? 0.7f : 1.0f);
        if (big) w.playSound(at, Sound.ENTITY_DRAGON_FIREBALL_EXPLODE, 0.8f, 0.8f);
        Player by = s.shooter;
        if (by == null || !by.isOnline()) return;
        // everything that may be hit, by distance to the nearest point of its body (bosses are big)
        for (Entity e : w.getNearbyEntities(at, b.radius() + 6, b.radius() + 6, b.radius() + 6)) {
            if (!(e instanceof LivingEntity le) || le == by || !plugin.canTarget(by, le)) continue;
            double d = distance(le.getBoundingBox(), at.toVector());
            if (d > b.radius()) continue;
            double f = 1 - 0.6 * (d / b.radius());
            double dmg = b.damage() * f * plugin.guns.damageScale(by, le);
            Medical.Hit before = le instanceof Player v0 ? plugin.medical.before(v0) : null;
            plugin.hurt(by, le, dmg);
            if (le instanceof Player v && !v.isDead() && plugin.medical.tookIt(v, before)) plugin.medical.wound(v, Ballistics.Limb.TORSO, dmg, null);
            if (!plugin.boxBosses.is(le) && !plugin.golem.is(le) && !plugin.storm.is(le) && !le.isDead()) {
                Vector away = le.getLocation().toVector().subtract(at.toVector()).setY(0);
                if (away.lengthSquared() > 1e-4) away.normalize();
                le.setVelocity(le.getVelocity().add(away.multiply(0.7 * f)).setY(0.35 + 0.25 * f));
            }
        }
        // rocket jump: your own blast throws you, never hurts you (fall damage is off in Box)
        if (by.getWorld() == w && w == plugin.world && by.getLocation().distance(at) <= b.radius() * 0.8) {
            Vector away = by.getLocation().toVector().subtract(at.toVector());
            double d = away.length();
            away = d < 0.3 ? new Vector(0, 1, 0) : away.multiply(1 / d);
            double force = 0.9 * (1 - d / (b.radius() * 0.8)) + 0.3;
            plugin.antiCheat.exempt(by, 4000);
            Vector v = away.multiply(force);
            double hor = Math.min(1.3, Math.hypot(v.getX(), v.getZ()));
            Vector flat = new Vector(v.getX(), 0, v.getZ());
            if (flat.lengthSquared() > 1e-6) flat.normalize().multiply(hor);
            by.setVelocity(flat.setY(Math.min(1.3, Math.max(0.6, v.getY() + 0.5)))); // about 8 blocks up at most
        }
        if (w == plugin.world && b.mineRadius() > 0) blastMine(by, at, b.mineRadius(), s.what);
    }

    private static double distance(BoundingBox box, Vector p) {
        double x = Math.max(box.getMinX(), Math.min(p.getX(), box.getMaxX()));
        double y = Math.max(box.getMinY(), Math.min(p.getY(), box.getMaxY()));
        double z = Math.max(box.getMinZ(), Math.min(p.getZ(), box.getMaxZ()));
        return p.distance(new Vector(x, y, z));
    }

    /** Dig out the mine blocks the blast reaches (only in mines the shooter has unlocked) and pay for them. */
    void blastMine(Player by, Location at, double rad, String what) {
        Profile p = plugin.profiles.get(by);
        int r = (int) Math.ceil(rad);
        int cx = at.getBlockX(), cy = at.getBlockY(), cz = at.getBlockZ();
        Map<Mines.Mine, Integer> per = new HashMap<>();
        double money = 0;
        boolean locked = false;
        // tougher blocks (higher-rank mines) take more than one blast: strength by launcher, less at the edge
        double base = switch (what) {
            case "RPG" -> Toughness.power(Kind.RPG.rank) * 4;
            case "Grenade Launcher" -> Toughness.power(Kind.GRENADE_LAUNCHER.rank) * 1.5;
            case "Swarm Launcher" -> Toughness.power(Kind.SWARM.rank) * 1.2;
            case "Drill Wings" -> Toughness.power(Elytras.Tier.DIAMOND.rank) * 1.5;
            case "Meteor" -> Toughness.power(Elytras.Tier.OBSIDIAN.rank) * 3;
            default -> Toughness.power(GRENADE_RANK) * 1.5;
        };
        int cracked = 0, toughRank = 0;
        for (int x = -r; x <= r; x++)
            for (int y = -r; y <= r; y++)
                for (int z = -r; z <= r; z++) {
                    if (x * x + y * y + z * z > rad * rad) continue;
                    Mines.Mine m = plugin.mines.at(cx + x, cy + y, cz + z);
                    if (m == null) continue;
                    Block blk = plugin.world.getBlockAt(cx + x, cy + y, cz + z);
                    if (!m.isMineBlock(blk.getType())) continue;
                    if (p.rank < Mines.rankFor(m.n)) {
                        locked = true;
                        continue;
                    }
                    double strength = base * (1 - 0.5 * Math.sqrt(x * x + y * y + z * z) / rad);
                    if (!plugin.toughness.hit(blk, m, strength)) {
                        cracked++;
                        toughRank = Math.max(toughRank, Mines.rankFor(m.n));
                        continue;
                    }
                    money += plugin.blockPay(by, p, m, blk.getType()) * MINE_PAY;
                    blk.setType(Material.AIR, false);
                    per.merge(m, 1, Integer::sum);
                }
        int n = 0;
        for (Map.Entry<Mines.Mine, Integer> e : per.entrySet()) {
            e.getKey().left -= e.getValue();
            n += e.getValue();
        }
        if (n == 0) {
            if (cracked > 0) {
                by.sendActionBar(Component.text("💥 Cracked " + cracked + " tough Rank " + toughRank + " blocks - blast them again", NamedTextColor.YELLOW));
                states.computeIfAbsent(by.getUniqueId(), x -> new State()).quietUntil = now + 40;
            } else if (locked) plugin.deny(by, "That mine is locked for you - rank up to blast it");
            return;
        }
        p.add(money);
        p.blocks += n;
        p.mined += n;
        double tok = n * 0.02 * plugin.events.tokens(p);
        plugin.events.addTokens(p, tok);
        plugin.pets.mined(by, p, n);
        Component bar = Component.text("💥 " + n + " blocks: +" + Econ.money(money), NamedTextColor.GOLD);
        if (cracked > 0) bar = bar.append(Component.text("  (" + cracked + " cracked)", NamedTextColor.YELLOW));
        if (tok >= 1) bar = bar.append(Component.text("  +" + Enchants.tokens(tok) + " tokens", NamedTextColor.AQUA));
        by.sendActionBar(bar.append(Component.text("   " + Econ.money(p.balance), NamedTextColor.GRAY)));
        states.computeIfAbsent(by.getUniqueId(), x -> new State()).quietUntil = now + 40; // let them read it before the ammo bar comes back
        at.getWorld().spawnParticle(Particle.BLOCK, at, 40, rad / 2, rad / 2, rad / 2, Material.STONE.createBlockData());
    }

    // ---------------------------------------------------------------- holding one

    private void hold(Player p) {
        ItemStack item = p.getInventory().getItemInMainHand();
        Kind k = kind(item);
        State s = states.get(p.getUniqueId());
        if (k == null) {
            if (s != null) s.reloadEnd = -1;
            return;
        }
        if (s == null) s = states.computeIfAbsent(p.getUniqueId(), x -> new State());
        if (s.reloadEnd >= 0) {
            if (p.getInventory().getHeldItemSlot() != s.reloadSlot) s.reloadEnd = -1;
            else if (now >= s.reloadEnd) {
                s.reloadEnd = -1;
                int need = k.capacity - rounds(item);
                int got = p.getGameMode() == GameMode.CREATIVE ? need : take(p, k.ammo, need);
                if (got > 0) setRounds(p, item, rounds(item) + got);
                p.playSound(p.getLocation(), Sound.ITEM_CROSSBOW_LOADING_END, 0.9f, 0.7f);
            }
        }
        int r = rounds(item);
        if (now < s.quietUntil) return;
        NamedTextColor c = r == 0 ? NamedTextColor.RED : NamedTextColor.WHITE;
        StringBuilder pips = new StringBuilder();
        for (int i = 0; i < k.capacity; i++) pips.append(i < r ? '▮' : '▯');
        Component bar = Component.text(k.label + "  ", k.color).append(Component.text(pips + " ", c))
                .append(Component.text("+" + count(p, k.ammo) + " " + k.ammo.label.toLowerCase() + "s", NamedTextColor.GRAY));
        if (s.reloadEnd >= 0) bar = bar.append(Component.text("  RELOADING", NamedTextColor.YELLOW));
        else if (r == 0) bar = bar.append(Component.text("  EMPTY (Q)", NamedTextColor.RED));
        p.sendActionBar(bar);
    }

    void clear() {
        for (Shot s : shots) if (s.look != null) s.look.remove();
        shots.clear();
    }
}
