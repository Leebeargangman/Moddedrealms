package net.moddedrealms.city;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Color;
import org.bukkit.FluidCollisionMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.SoundCategory;
import org.bukkit.World;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Interaction;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerItemHeldEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerSwapHandItemsEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.util.RayTraceResult;
import org.bukkit.util.Vector;

/**
 * Police guns, with the TrenchWar mechanics Box uses, in modern form: a magazine (Q reloads), a fire rate (hold
 * right-click on the carbine for automatic fire), aiming (sneak: zoom and a tighter cone), spread that grows when you
 * move or keep firing, recoil that kicks your view, and real bullets: each round flies with speed, drag and a little
 * drop and is traced every tick. Rounds can burst a car's tyres (a flat tyre slows the car and pulls it to that side)
 * or stop against its body, so officers can shoot out a fleeing car's tyres, also from the window of their own car.
 * The taser fires a dart (10 blocks) that stuns. Who a round may hurt is up to {@link Police}: wanted players and
 * suspects, never bystanders.
 */
final class Guns implements Listener {

    record Def(String id, String name, String model, Material material, boolean auto, int capacity, int reloadTicks,
               double fireDelay, double damage, double velocity, double spread, double adsSpread, double recoil, double range,
               int zoom, String sound, boolean taser) {}

    static final Map<String, Def> DEFS = new LinkedHashMap<>();
    static {
        add(new Def("pistol", "Service pistol", "gun_pistol", Material.IRON_HORSE_ARMOR, false, 15, 30, 4, 5, 6.0, 2.2, 0.6, 2.6, 120, 1, "gun.pistol", false));
        add(new Def("carbine", "Patrol carbine", "gun_carbine", Material.IRON_HOE, true, 30, 45, 2, 6, 9.0, 2.8, 0.45, 1.5, 200, 2, "gun.carbine", false));
        add(new Def("taser", "Taser", "gun_taser", Material.GOLDEN_HORSE_ARMOR, false, 1, 36, 10, 0, 2.4, 1.0, 0.5, 0.0, 11, 0, "gun.taser", true));
    }

    private static void add(Def d) {
        DEFS.put(d.id(), d);
    }

    private static final Particle.DustOptions TRAIL = new Particle.DustOptions(Color.fromRGB(215, 205, 180), 0.45f);
    private static final Particle.DustOptions DART = new Particle.DustOptions(Color.fromRGB(250, 220, 40), 0.6f);

    private static final class State {
        double nextFire;
        long heldUntil;
        double bloom;
        boolean reloading;
        long reloadEnd;
        int reloadSlot = -1;
        boolean slowed;
        Location last;
        double moved;
    }

    static final class Bullet {
        final World world;
        Vector pos, vel;
        final Player shooter;
        final Def gun;
        final double muzzle;
        double travelled;
        int age;
        boolean dead;
        final Set<UUID> passed = new HashSet<>();

        Bullet(Location from, Vector vel, Player shooter, Def gun) {
            this.world = from.getWorld();
            this.pos = from.toVector();
            this.vel = vel;
            this.shooter = shooter;
            this.gun = gun;
            this.muzzle = vel.length();
            passed.add(shooter.getUniqueId());
        }
    }

    private final CityPlugin plugin;
    final NamespacedKey kGun, kRounds, kMag;
    private final Map<UUID, State> states = new HashMap<>();
    private final List<Bullet> bullets = new ArrayList<>();
    private long now;

    Guns(CityPlugin plugin) {
        this.plugin = plugin;
        kGun = new NamespacedKey(plugin, "gun");
        kRounds = new NamespacedKey(plugin, "rounds");
        kMag = new NamespacedKey(plugin, "magazine");
    }

    private State st(Player p) {
        return states.computeIfAbsent(p.getUniqueId(), k -> new State());
    }

    // ---------------------------------------------------------------------------------------------- items

    ItemStack item(String id) {
        Def d = DEFS.get(id);
        ItemStack it = new ItemStack(d.material());
        it.editMeta(m -> {
            m.itemName(Component.text(d.name(), d.taser() ? NamedTextColor.YELLOW : NamedTextColor.WHITE));
            m.setItemModel(new NamespacedKey("realmcity", d.model()));
            List<Component> lore = new ArrayList<>();
            lore.add(line(d.taser() ? "Stuns whoever the dart hits (" + (int) d.range() + " blocks)" : d.capacity() + " rounds" + (d.auto() ? ", automatic" : ""), NamedTextColor.GRAY));
            lore.add(line(d.auto() ? "Hold right-click to fire" : "Right-click to fire", NamedTextColor.DARK_GRAY));
            if (!d.taser()) lore.add(line("Sneak to aim · Q reloads · aim low at a car's tyres", NamedTextColor.DARK_GRAY));
            else lore.add(line("Q reloads a cartridge", NamedTextColor.DARK_GRAY));
            lore.add(line("Police issue", NamedTextColor.BLUE));
            m.lore(lore);
            m.setUnbreakable(true);
            m.getPersistentDataContainer().set(kGun, PersistentDataType.STRING, d.id());
            m.getPersistentDataContainer().set(kRounds, PersistentDataType.INTEGER, d.capacity());
        });
        return it;
    }

    private static Component line(String s, NamedTextColor c) {
        return Component.text(s, c).decoration(TextDecoration.ITALIC, false);
    }

    Def def(ItemStack it) {
        if (it == null || !it.hasItemMeta()) return null;
        String id = it.getItemMeta().getPersistentDataContainer().get(kGun, PersistentDataType.STRING);
        return id == null ? null : DEFS.get(id);
    }

    boolean holding(Player p) {
        return def(p.getInventory().getItemInMainHand()) != null;
    }

    private int rounds(ItemStack it) {
        Integer v = it.getItemMeta().getPersistentDataContainer().get(kRounds, PersistentDataType.INTEGER);
        return v == null ? 0 : v;
    }

    private void setRounds(Player p, ItemStack it, int n) {
        it.editMeta(m -> m.getPersistentDataContainer().set(kRounds, PersistentDataType.INTEGER, n));
        p.getInventory().setItemInMainHand(it);
    }

    /** Takes every police gun out of a player's inventory. */
    void takeAll(Player p) {
        ItemStack[] c = p.getInventory().getContents();
        for (int i = 0; i < c.length; i++) if (def(c[i]) != null) p.getInventory().setItem(i, null);
        states.remove(p.getUniqueId());
    }

    // ---------------------------------------------------------------------------------------------- input

    @EventHandler(priority = EventPriority.LOW)
    public void onUse(PlayerInteractEvent e) {
        if (e.getHand() != EquipmentSlot.HAND) return;
        Def d = def(e.getItem());
        if (d == null) return;
        e.setCancelled(true);
        if (e.getAction() != Action.RIGHT_CLICK_AIR && e.getAction() != Action.RIGHT_CLICK_BLOCK) return;
        trigger(e.getPlayer(), e.getItem(), d);
    }

    /** Right-clicking anything with a gun fires it, except a car door from outside (to get in) and the people
     *  Police deals with (suspects, wanted players: you cuff them with the cuffs, not the gun). */
    @EventHandler(priority = EventPriority.LOW)
    public void onUseOn(PlayerInteractEntityEvent e) {
        if (e.getHand() != EquipmentSlot.HAND) return;
        Player p = e.getPlayer();
        ItemStack it = p.getInventory().getItemInMainHand();
        Def d = def(it);
        if (d == null) return;
        if (e.getRightClicked() instanceof Interaction box && !p.isInsideVehicle()
                && "cardoor".equals(box.getPersistentDataContainer().get(plugin.kKind, PersistentDataType.STRING))) return;
        e.setCancelled(true);
        trigger(p, it, d);
    }

    @EventHandler
    public void onDrop(PlayerDropItemEvent e) {
        Def d = def(e.getItemDrop().getItemStack());
        if (d == null) return;
        e.setCancelled(true);
        Player p = e.getPlayer();
        plugin.getServer().getScheduler().runTask(plugin, () -> {
            ItemStack it = p.getInventory().getItemInMainHand();
            Def h = def(it);
            if (h == null) return;
            State s = st(p);
            if (s.reloading) return;
            if (rounds(it) >= h.capacity()) {
                p.sendActionBar(Component.text("Already full", NamedTextColor.GRAY));
                return;
            }
            startReload(p, h, s);
        });
    }

    @EventHandler
    public void onSwap(PlayerSwapHandItemsEvent e) {
        if (def(e.getMainHandItem()) != null || def(e.getOffHandItem()) != null) e.setCancelled(true);
    }

    @EventHandler
    public void onSlot(PlayerItemHeldEvent e) {
        State s = states.get(e.getPlayer().getUniqueId());
        if (s != null) {
            s.reloading = false;
            s.heldUntil = 0;
        }
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        states.remove(e.getPlayer().getUniqueId());
    }

    private void trigger(Player p, ItemStack item, Def d) {
        State s = st(p);
        if (d.auto()) s.heldUntil = now + 5; // the client repeats right-click every 4 ticks while it is held
        fire(p, item, d, s);
    }

    /** A full magazine for one kind of gun: reloading uses one up (the taser keeps its cartridges). */
    ItemStack magazine(String id) {
        Def d = DEFS.get(id);
        ItemStack it = new ItemStack(Material.IRON_NUGGET);
        it.editMeta(m -> {
            m.itemName(Component.text(d.name() + " magazine", NamedTextColor.GRAY));
            m.lore(List.of(line(d.capacity() + " rounds. Reloading (Q) uses one.", NamedTextColor.DARK_GRAY)));
            m.getPersistentDataContainer().set(kMag, PersistentDataType.STRING, id);
        });
        return it;
    }

    private int mags(Player p, Def d) {
        int n = 0;
        for (ItemStack it : p.getInventory().getContents())
            if (it != null && it.hasItemMeta() && d.id().equals(it.getItemMeta().getPersistentDataContainer().get(kMag, PersistentDataType.STRING))) n += it.getAmount();
        return n;
    }

    private boolean useMag(Player p, Def d) {
        ItemStack[] c = p.getInventory().getContents();
        for (int i = 0; i < c.length; i++) {
            ItemStack it = c[i];
            if (it != null && it.hasItemMeta() && d.id().equals(it.getItemMeta().getPersistentDataContainer().get(kMag, PersistentDataType.STRING))) {
                it.setAmount(it.getAmount() - 1);
                p.getInventory().setItem(i, it.getAmount() <= 0 ? null : it);
                return true;
            }
        }
        return false;
    }

    private void startReload(Player p, Def d, State s) {
        if (!d.taser() && mags(p, d) == 0) {
            p.sendActionBar(Component.text("No " + d.name() + " magazines left: buy more at the gun dealer", NamedTextColor.RED));
            return;
        }
        s.reloading = true;
        s.reloadSlot = p.getInventory().getHeldItemSlot();
        s.reloadEnd = now + d.reloadTicks();
        p.getWorld().playSound(p.getLocation(), "realmcity:gun.reload", SoundCategory.PLAYERS, 0.8f, d.taser() ? 1.3f : 1f);
    }

    private void fire(Player p, ItemStack item, Def d, State s) {
        if (s.reloading || now < s.nextFire) return;
        String why = plugin.police.cantFire(p);
        // (1.21 medical) both arms hit: no guns; one arm: no carbine, the pistol and taser still work
        if (why == null && !plugin.medical.canFight(p)) why = plugin.medical.isDowned(p) ? "You're down" : "Both arms hit: you can't shoot";
        else if (why == null && d.auto() && !plugin.medical.canUseTwoHanded(p)) why = "Arm hit: the carbine needs both hands";
        if (why != null) {
            p.sendActionBar(Component.text(why, NamedTextColor.RED));
            s.nextFire = now + 10;
            return;
        }
        int rounds = rounds(item);
        if (rounds <= 0) {
            p.getWorld().playSound(p.getLocation(), "realmcity:gun.empty", SoundCategory.PLAYERS, 0.7f, 1f);
            s.nextFire = now + 6;
            startReload(p, d, s);
            return;
        }
        rounds--;
        Location eye = p.getEyeLocation();
        Vector look = eye.getDirection();
        boolean aiming = p.isSneaking() && !p.isInsideVehicle();
        double spread = (aiming ? d.adsSpread() : d.spread()) * (p.isInsideVehicle() ? 1.4 : 1);
        if (p.isSprinting()) spread = Math.max(spread, d.spread()) * 1.6;
        else if (s.moved > 0.08) spread *= aiming ? 2 : 1.3;
        spread += s.bloom * (aiming ? 0.35 : 1.0);
        Vector dir = cone(look, spread);
        Location muzzle = eye.clone().add(look.clone().multiply(0.4));
        bullets.add(new Bullet(muzzle, dir.multiply(d.velocity()), p, d));
        step(bullets.getLast()); // the first stretch at once, so point-blank shots land this tick
        p.getWorld().playSound(eye, "realmcity:" + d.sound(), SoundCategory.PLAYERS, d.taser() ? 0.9f : 2.5f,
                0.95f + (float) ThreadLocalRandom.current().nextDouble() * 0.1f);
        if (!d.taser()) {
            p.getWorld().spawnParticle(Particle.SMOKE, muzzle.clone().add(look.clone().multiply(0.5)), 3, 0.03, 0.03, 0.03, 0.01);
            p.getWorld().spawnParticle(Particle.FLAME, muzzle.clone().add(look.clone().multiply(0.5)), 1, 0, 0, 0, 0);
            plugin.police.shotsFired(p);
        }
        if (d.recoil() > 0) {
            ThreadLocalRandom r = ThreadLocalRandom.current();
            double kick = d.recoil() * (0.8 + r.nextDouble() * 0.4) * (aiming ? 0.7 : 1);
            double side = (r.nextDouble() * 2 - 1) * d.recoil() * 0.3;
            Location l = p.getLocation();
            p.setRotation((float) (l.getYaw() + side), (float) Math.max(-90, l.getPitch() - kick));
        }
        s.bloom = Math.min(4.0, s.bloom + (d.auto() ? 0.3 : 0.8));
        s.nextFire = (s.nextFire < now - 1 ? now : s.nextFire) + d.fireDelay();
        setRounds(p, item, rounds);
    }

    private static Vector cone(Vector look, double degrees) {
        Vector d = look.clone().normalize();
        if (degrees <= 0) return d;
        ThreadLocalRandom r = ThreadLocalRandom.current();
        Vector up = Math.abs(d.getY()) > 0.99 ? new Vector(1, 0, 0) : new Vector(0, 1, 0);
        Vector right = d.getCrossProduct(up).normalize();
        Vector up2 = right.getCrossProduct(d).normalize();
        double radius = Math.tan(Math.toRadians(degrees)) * Math.min(1.0, Math.abs(r.nextGaussian()) / 2.0);
        double ang = r.nextDouble() * Math.PI * 2;
        return d.add(right.multiply(Math.cos(ang) * radius)).add(up2.multiply(Math.sin(ang) * radius)).normalize();
    }

    // ---------------------------------------------------------------------------------------------- every tick

    void tick() {
        now++;
        for (int i = 0; i < bullets.size(); i++) {
            Bullet b = bullets.get(i);
            if (b.dead) continue;
            try {
                step(b);
            } catch (RuntimeException ex) {
                b.dead = true;
                plugin.getLogger().warning("Bullet: " + ex);
            }
        }
        bullets.removeIf(b -> b.dead);
        for (Player p : plugin.getServer().getOnlinePlayers()) {
            State s = states.get(p.getUniqueId());
            ItemStack item = p.getInventory().getItemInMainHand();
            Def d = def(item);
            if (s == null) {
                if (d == null) continue;
                s = st(p);
            }
            Location loc = p.getLocation();
            s.moved = s.last != null && s.last.getWorld() == loc.getWorld() ? s.last.distance(loc) : 0;
            s.last = loc;
            s.bloom = Math.max(0, s.bloom - 0.15);
            if (d == null) {
                if (s.slowed) unslow(p, s);
                s.reloading = false;
                continue;
            }
            if (d.auto() && s.heldUntil >= now) fire(p, item, d, s);
            if (s.reloading && (p.getInventory().getHeldItemSlot() != s.reloadSlot)) s.reloading = false;
            if (s.reloading && now >= s.reloadEnd) {
                s.reloading = false;
                if (!d.taser() && !useMag(p, d)) continue;
                setRounds(p, item, d.capacity());
                p.playSound(p.getLocation(), Sound.BLOCK_IRON_TRAPDOOR_CLOSE, SoundCategory.PLAYERS, 0.5f, 1.7f);
            }
            if (p.isSneaking() && !p.isInsideVehicle() && d.zoom() > 0) {
                p.addPotionEffect(new PotionEffect(PotionEffectType.SLOWNESS, 6, d.zoom() - 1, true, false, false));
                s.slowed = true;
            } else if (s.slowed) unslow(p, s);
            if (now % 2 == 0) hud(p, item, d, s);
        }
    }

    private void unslow(Player p, State s) {
        PotionEffect cur = p.getPotionEffect(PotionEffectType.SLOWNESS);
        if (cur != null && cur.isAmbient() && cur.getDuration() <= 8) p.removePotionEffect(PotionEffectType.SLOWNESS);
        s.slowed = false;
    }

    private void hud(Player p, ItemStack item, Def d, State s) {
        int rounds = rounds(item);
        NamedTextColor c = rounds == 0 ? NamedTextColor.RED : rounds <= Math.max(1, d.capacity() / 4) ? NamedTextColor.YELLOW : NamedTextColor.WHITE;
        Component bar = Component.text(d.name() + "  ", NamedTextColor.GOLD);
        if (d.capacity() <= 15) {
            StringBuilder pips = new StringBuilder();
            for (int i = 0; i < d.capacity(); i++) pips.append(i < rounds ? '▮' : '▯');
            bar = bar.append(Component.text(pips + " ", c));
        }
        bar = bar.append(Component.text(rounds, c)).append(Component.text("/" + d.capacity(), NamedTextColor.DARK_GRAY));
        if (!d.taser()) bar = bar.append(Component.text("  " + mags(p, d) + " mags", NamedTextColor.GRAY));
        if (s.reloading) bar = bar.append(Component.text("  RELOADING", NamedTextColor.YELLOW));
        else if (rounds == 0) bar = bar.append(Component.text("  EMPTY (Q)", NamedTextColor.RED));
        else if (p.isInsideVehicle()) bar = bar.append(Component.text("  firing from the car", NamedTextColor.GRAY));
        p.sendActionBar(bar);
    }

    // ---------------------------------------------------------------------------------------------- bullets

    private void step(Bullet b) {
        double speed = b.vel.length();
        if (speed < 0.3 || b.travelled > b.gun.range() || ++b.age > 120 || !b.shooter.isOnline()) {
            b.dead = true;
            return;
        }
        Vector dir = b.vel.clone().multiply(1.0 / speed);
        double len = Math.min(speed, b.gun.range() - b.travelled + 0.3);
        Vector start = b.pos.clone(), end = start.clone().add(dir.clone().multiply(len));
        if (!b.world.isChunkLoaded(end.getBlockX() >> 4, end.getBlockZ() >> 4) || end.getY() < b.world.getMinHeight()) {
            b.dead = true;
            return;
        }
        RayTraceResult r = b.world.rayTrace(start.toLocation(b.world), dir, len, FluidCollisionMode.NEVER, true, b.gun.taser() ? 0.35 : 0.1, e -> hittable(b, e)); // a taser fires two barbs: wider
        double hitAt = r == null ? len : r.getHitPosition().distance(start);
        // cars are display entities, not blocks or mobs: check their tyres and bodies along the same stretch
        CarHit ch = carHit(b, start, dir, hitAt);
        if (ch != null) {
            Vector at = start.clone().add(dir.clone().multiply(ch.dist));
            trail(b, start, at);
            hitCar(b, ch, at);
            b.dead = true;
            return;
        }
        if (r == null) {
            trail(b, start, end);
            b.travelled += len;
            b.pos = end;
            b.vel.multiply(0.99);
            b.vel.setY(b.vel.getY() - (b.gun.taser() ? 0.02 : 0.03));
            return;
        }
        Vector hit = r.getHitPosition();
        trail(b, start, hit);
        b.dead = true;
        if (r.getHitEntity() instanceof LivingEntity le) {
            double falloff = Math.max(0.4, Math.min(1, b.vel.length() / b.muzzle));
            plugin.police.hit(b.shooter, le, b.gun, b.gun.damage() * falloff, hit.toLocation(b.world));
            return;
        }
        if (r.getHitBlock() != null) {
            Location at = hit.toLocation(b.world);
            b.world.spawnParticle(Particle.BLOCK, at, b.gun.taser() ? 2 : 6, 0.05, 0.05, 0.05, r.getHitBlock().getBlockData());
            if (!b.gun.taser()) b.world.playSound(at, r.getHitBlock().getBlockSoundGroup().getHitSound(), 0.6f, 1.2f);
        }
    }

    private boolean hittable(Bullet b, Entity e) {
        if (!(e instanceof LivingEntity) || b.passed.contains(e.getUniqueId())) return false;
        if (e instanceof Player p && (p.getGameMode() == org.bukkit.GameMode.SPECTATOR)) return false;
        if (e.getVehicle() != null && plugin.cars.carOf(e.getVehicle()) != null) return false; // inside a car: the car is in the way
        return !(e instanceof org.bukkit.entity.ArmorStand);
    }

    record CarHit(Car car, int wheel, double dist) {}

    /** The first tyre or car body a round meets within `max` of `start` along `dir`. */
    private CarHit carHit(Bullet b, Vector start, Vector dir, double max) {
        Catalog cat = plugin.catalog;
        CarHit best = null;
        for (Car c : plugin.cars.cars.values()) {
            if (!c.spawned() || !c.world.equals(b.world.getName())) continue;
            Catalog.Layout lay = c.lay(cat);
            double wr = lay.wheelRadius / 16 * lay.scale * 1.15;
            double top = lay.y(lay.height);
            if (b.shooter.getVehicle() != null && c.equals(plugin.cars.carOf(b.shooter.getVehicle()))) continue; // your own car
            double cx = c.x - start.getX(), cz = c.z - start.getZ();
            double along = cx * dir.getX() + cz * dir.getZ();
            if (along < -4 || along > max + 4 || Math.abs(c.y - start.getY()) > max + 4) continue;
            // tyres: a sphere round each wheel
            for (int i = 0; i < lay.wheels.size(); i++) {
                double[] wc = lay.wheels.get(i), p = c.at(cat, wc[0], wc[1], wc[2]);
                Vector o = new Vector(p[0], p[1], p[2]).subtract(start);
                double t = o.dot(dir);
                if (t < 0 || t > max) continue;
                double d2 = o.lengthSquared() - t * t;
                if (d2 <= wr * wr && (best == null || t < best.dist)) best = new CarHit(c, i, t);
            }
            // the body: walk the stretch in quarter blocks and test the car's box
            double hl = c.halfLength(cat), hw = c.halfWidth(cat);
            double[] f = c.forward(), l = c.left();
            for (double t = 0; t <= max; t += 0.25) {
                if (best != null && t >= best.dist) break;
                double px = start.getX() + dir.getX() * t - c.x, py = start.getY() + dir.getY() * t - c.y, pz = start.getZ() + dir.getZ() * t - c.z;
                if (py < 0.15 || py > top) continue;
                double a = px * f[0] + pz * f[1], s = px * l[0] + pz * l[1];
                if (Math.abs(a) <= hl - 0.05 && Math.abs(s) <= hw - 0.05) {
                    if (best == null || t < best.dist) best = new CarHit(c, -1, t);
                    break;
                }
            }
        }
        return best;
    }

    private void hitCar(Bullet b, CarHit h, Vector at) {
        Location l = at.toLocation(b.world);
        if (b.gun.taser()) {
            b.world.spawnParticle(Particle.ELECTRIC_SPARK, l, 4, 0.05, 0.05, 0.05, 0.05);
            return;
        }
        if (h.wheel() >= 0 && plugin.police.tyreShot(b.shooter, h.car())) {
            h.car().burst(plugin, h.wheel());
            b.shooter.sendActionBar(Component.text("Tyre hit", NamedTextColor.GOLD));
        } else if (h.wheel() < 0) {
            b.world.spawnParticle(Particle.CRIT, l, 6, 0.05, 0.05, 0.05, 0.2);
            b.world.playSound(l, Sound.BLOCK_ANVIL_LAND, SoundCategory.NEUTRAL, 0.25f, 2f);
            plugin.police.carShot(b.shooter, h.car());
        }
    }

    private void trail(Bullet b, Vector a, Vector c) {
        double len = a.distance(c);
        if (len < 0.01) return;
        Vector d = c.clone().subtract(a).multiply(1 / len);
        double step = b.gun.taser() ? 0.4 : 1.6;
        for (double s = 0.5; s < len; s += step)
            b.world.spawnParticle(Particle.DUST, a.clone().add(d.clone().multiply(s)).toLocation(b.world), 1, 0, 0, 0, 0, b.gun.taser() ? DART : TRAIL);
    }

    void clear() {
        bullets.clear();
    }
}
