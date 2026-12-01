package net.moddedrealms.box;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.util.Vector;

/**
 * Guns, with TrenchWar's mechanics: real magazines (Q reloads; bolt guns load clip by clip), fire rates and
 * full-auto (hold right-click), aim down sights (sneak: zoom and a tighter cone), spread that grows when you move,
 * jump or keep firing, recoil that kicks your view, wear and jams (F clears a jam), carry weight, and the bullet
 * physics in {@link Ballistics}. The six Box guns fire like real TrenchWar guns; crates give TrenchWar's own guns.
 * Each Box gun tier takes its own bullets.
 */
final class Guns {

    record Tier(String name, TextColor color, Material gun, Material bullet, int rank, String twGun) {
    }

    static final Tier[] TIERS = {
            new Tier("Wooden", NamedTextColor.GOLD, Material.WOODEN_HOE, Material.OAK_BUTTON, 1, "m1911"),
            new Tier("Stone", NamedTextColor.GRAY, Material.STONE_HOE, Material.STONE_BUTTON, 4, "mp40"),
            new Tier("Iron", NamedTextColor.WHITE, Material.IRON_HOE, Material.IRON_NUGGET, 8, "kar98k"),
            new Tier("Golden", NamedTextColor.YELLOW, Material.GOLDEN_HOE, Material.GOLD_NUGGET, 12, "m1_garand"),
            new Tier("Diamond", NamedTextColor.AQUA, Material.DIAMOND_HOE, Material.DIAMOND, 16, "stg44"),
            new Tier("Netherite", NamedTextColor.DARK_GRAY, Material.NETHERITE_HOE, Material.NETHERITE_SCRAP, 22, "mg42"),
    };

    private static final class State {
        double nextFire;
        long heldUntil;
        double bloom;
        boolean reloading;
        long reloadEnd;
        int reloadSlot = -1;
        long unjamEnd = -1;
        boolean slowed;
        Location last;
        double moved;
        int shots;
    }

    private final BoxPlugin plugin;
    final NamespacedKey gunKey, bulletKey, shotKey, idKey, roundsKey, wearKey, jamKey;
    final Map<String, TwGun> defs;
    private final Map<UUID, State> states = new HashMap<>();
    private long now;

    Guns(BoxPlugin plugin) {
        this.plugin = plugin;
        gunKey = new NamespacedKey(plugin, "gun");
        bulletKey = new NamespacedKey(plugin, "bullet");
        shotKey = new NamespacedKey(plugin, "shot");
        idKey = new NamespacedKey(plugin, "twgun");
        roundsKey = new NamespacedKey(plugin, "rounds");
        wearKey = new NamespacedKey(plugin, "wear");
        jamKey = new NamespacedKey(plugin, "jammed");
        defs = TwGun.loadAll(plugin, TwGun.presets(plugin));
        plugin.getLogger().info("Loaded " + defs.size() + " TrenchWar guns");
    }

    private State st(Player p) {
        return states.computeIfAbsent(p.getUniqueId(), k -> new State());
    }

    double gunCost(int t) {
        return Math.max(800, plugin.econ.rankCost(Math.max(2, TIERS[t].rank())) * 0.6);
    }

    double bulletCost(int t) {
        return Math.max(40, plugin.econ.rankCost(Math.max(2, TIERS[t].rank())) * 0.03);
    }

    /** PvP in the Battle Pit hits half as hard as TrenchWar (it's built for long fights with medics). */
    double damageScale(Player shooter, LivingEntity victim) {
        return victim instanceof Player ? plugin.getConfig().getDouble("guns.pvp-damage-scale", 0.5) : 1.0;
    }

    // ---------------------------------------------------------------- items

    ItemStack gun(int t) {
        Tier tier = TIERS[t];
        TwGun g = defs.get(tier.twGun());
        ItemStack it = new ItemStack(tier.gun());
        it.editMeta(m -> {
            m.displayName(Component.text(tier.name() + " Gun", tier.color(), TextDecoration.BOLD).decoration(TextDecoration.ITALIC, false));
            m.lore(lore(g, t));
            m.setUnbreakable(true);
            m.getPersistentDataContainer().set(gunKey, PersistentDataType.INTEGER, t);
            m.getPersistentDataContainer().set(roundsKey, PersistentDataType.INTEGER, 0);
        });
        return it;
    }

    /** One of TrenchWar's own guns (crate loot). Takes the bullets of the tier it says. */
    ItemStack lootGun(TwGun g) {
        int t = g.bulletTier();
        ItemStack it = new ItemStack(g.material);
        it.editMeta(m -> {
            m.displayName(Component.text(g.name, g.rarity().color, TextDecoration.BOLD).decoration(TextDecoration.ITALIC, false));
            m.lore(lore(g, t));
            m.setUnbreakable(true);
            m.getPersistentDataContainer().set(gunKey, PersistentDataType.INTEGER, t);
            m.getPersistentDataContainer().set(idKey, PersistentDataType.STRING, g.id);
            m.getPersistentDataContainer().set(roundsKey, PersistentDataType.INTEGER, 0);
            m.setEnchantmentGlintOverride(true);
        });
        return it;
    }

    private List<Component> lore(TwGun g, int tier) {
        List<Component> l = new ArrayList<>();
        if (g != null) {
            l.add(Component.text(g.name + " • " + g.category, NamedTextColor.GRAY).decoration(TextDecoration.ITALIC, false));
            for (String d : g.description) l.add(Component.text(d, NamedTextColor.DARK_GRAY).decoration(TextDecoration.ITALIC, false));
            l.add(Component.text(g.action + " • " + g.capacity + " rounds • " + String.format("%.1f", g.damage / 2) + " ❤", NamedTextColor.GRAY)
                    .decoration(TextDecoration.ITALIC, false));
        }
        l.add(Component.text("Takes " + TIERS[tier].name().toLowerCase() + " bullets", TIERS[tier].color()).decoration(TextDecoration.ITALIC, false));
        l.add(Component.text("Right-click fire (hold for auto) • Sneak aim", NamedTextColor.DARK_GRAY).decoration(TextDecoration.ITALIC, false));
        l.add(Component.text("Q reload • F clear a jam", NamedTextColor.DARK_GRAY).decoration(TextDecoration.ITALIC, false));
        return l;
    }

    ItemStack bullets(int t, int amount) {
        Tier tier = TIERS[t];
        ItemStack it = new ItemStack(tier.bullet(), amount);
        it.editMeta(m -> {
            m.displayName(Component.text(tier.name() + " Bullet", tier.color()).decoration(TextDecoration.ITALIC, false));
            m.lore(List.of(Component.text("Ammo for " + tier.name() + "-tier guns", NamedTextColor.GRAY).decoration(TextDecoration.ITALIC, false)));
            m.getPersistentDataContainer().set(bulletKey, PersistentDataType.INTEGER, t);
        });
        return it;
    }

    Integer gunTier(ItemStack it) {
        return it == null || !it.hasItemMeta() ? null : it.getItemMeta().getPersistentDataContainer().get(gunKey, PersistentDataType.INTEGER);
    }

    TwGun def(ItemStack it) {
        Integer t = gunTier(it);
        if (t == null) return null;
        String id = it.getItemMeta().getPersistentDataContainer().get(idKey, PersistentDataType.STRING);
        TwGun g = defs.get(id != null ? id : TIERS[Math.max(0, Math.min(TIERS.length - 1, t))].twGun());
        return g;
    }

    private int get(ItemStack it, NamespacedKey k) {
        Integer v = it.getItemMeta().getPersistentDataContainer().get(k, PersistentDataType.INTEGER);
        return v == null ? 0 : v;
    }

    private boolean jammed(ItemStack it) {
        return it.getItemMeta().getPersistentDataContainer().has(jamKey);
    }

    private void write(Player p, ItemStack it, int rounds, int wear, boolean jam) {
        it.editMeta(m -> {
            PersistentDataContainer c = m.getPersistentDataContainer();
            c.set(roundsKey, PersistentDataType.INTEGER, rounds);
            c.set(wearKey, PersistentDataType.INTEGER, wear);
            if (jam) c.set(jamKey, PersistentDataType.BYTE, (byte) 1);
            else c.remove(jamKey);
        });
        p.getInventory().setItemInMainHand(it);
    }

    private int countBullets(Player p, int tier) {
        int n = 0;
        for (ItemStack it : p.getInventory().getContents())
            if (it != null && it.hasItemMeta() && Integer.valueOf(tier).equals(it.getItemMeta().getPersistentDataContainer().get(bulletKey, PersistentDataType.INTEGER)))
                n += it.getAmount();
        return n;
    }

    private int takeBullets(Player p, int tier, int want) {
        int got = 0;
        for (ItemStack it : p.getInventory().getContents()) {
            if (got >= want) break;
            if (it == null || !it.hasItemMeta() || !Integer.valueOf(tier).equals(it.getItemMeta().getPersistentDataContainer().get(bulletKey, PersistentDataType.INTEGER)))
                continue;
            int take = Math.min(want - got, it.getAmount());
            it.setAmount(it.getAmount() - take);
            got += take;
        }
        return got;
    }

    // ---------------------------------------------------------------- input

    /** Right-click with a gun. */
    void trigger(Player p, ItemStack item) {
        TwGun g = def(item);
        if (g == null) return;
        State s = st(p);
        if (g.action == TwGun.Action.AUTO) s.heldUntil = now + 5; // the client repeats right-click every 4 ticks while held
        fire(p, item, g, s);
    }

    /** Q with a gun in hand. */
    void reloadKey(Player p) {
        ItemStack item = p.getInventory().getItemInMainHand();
        TwGun g = def(item);
        if (g == null) return;
        State s = st(p);
        if (s.reloading) return;
        int rounds = get(item, roundsKey);
        if (rounds >= g.capacity) {
            plugin.deny(p, "Already full");
            return;
        }
        startReload(p, item, g, s);
    }

    /** F with a gun in hand: clear a jam (3 s) or check the ammo. */
    void swapKey(Player p) {
        ItemStack item = p.getInventory().getItemInMainHand();
        TwGun g = def(item);
        if (g == null) return;
        State s = st(p);
        if (jammed(item)) {
            if (s.unjamEnd < 0) {
                s.unjamEnd = now + 60;
                p.playSound(p.getLocation(), Sound.BLOCK_IRON_TRAPDOOR_OPEN, 0.8f, 1.4f);
            }
            return;
        }
        int tier = gunTier(item);
        p.sendActionBar(Component.text(g.name + ": " + get(item, roundsKey) + "/" + g.capacity + " loaded, " + countBullets(p, tier) + " "
                + TIERS[tier].name().toLowerCase() + " bullets spare", NamedTextColor.WHITE));
    }

    void switched(Player p) {
        State s = st(p);
        s.reloading = false;
        s.unjamEnd = -1;
        s.heldUntil = 0;
    }

    private void startReload(Player p, ItemStack item, TwGun g, State s) {
        int tier = gunTier(item);
        if (countBullets(p, tier) <= 0) {
            plugin.deny(p, "No " + TIERS[tier].name().toLowerCase() + " bullets! Buy them in the shop");
            p.playSound(p.getLocation(), Sound.BLOCK_DISPENSER_FAIL, 0.6f, 1.6f);
            return;
        }
        s.reloading = true;
        s.reloadSlot = p.getInventory().getHeldItemSlot();
        s.reloadEnd = now + stepTicks(g);
        TwGun.play(p.getLocation(), g.reloadStart, 1);
    }

    private int stepTicks(TwGun g) {
        return g.reload == TwGun.Reload.MAGAZINE ? g.reloadTicks : g.reload == TwGun.Reload.CLIP ? g.reloadTicks : Math.max(6, g.reloadTicks);
    }

    private void fire(Player p, ItemStack item, TwGun g, State s) {
        int rounds = get(item, roundsKey);
        if (s.reloading) {
            if (g.reload != TwGun.Reload.MAGAZINE && rounds > 0) {
                s.reloading = false; // loading round by round can be stopped to shoot what's in
                s.nextFire = Math.max(s.nextFire, now + 3);
            }
            return;
        }
        if (s.unjamEnd >= 0 || now < s.nextFire) return;
        if (!plugin.medical.canUseWeapon(p, g.twoHanded)) {
            plugin.deny(p, plugin.medical.whyNot(p));
            s.nextFire = now + 10;
            return;
        }
        if (jammed(item)) {
            p.playSound(p.getLocation(), Sound.BLOCK_DISPENSER_FAIL, 0.6f, 1.8f);
            p.sendActionBar(Component.text("JAMMED - press F to clear", NamedTextColor.RED));
            s.nextFire = now + 8;
            return;
        }
        if (rounds <= 0) {
            p.playSound(p.getLocation(), Sound.BLOCK_DISPENSER_FAIL, 0.6f, 1.6f);
            s.nextFire = now + 6;
            startReload(p, item, g, s);
            return;
        }
        rounds--;
        s.shots++;
        Location eye = p.getEyeLocation();
        Vector look = eye.getDirection();
        boolean aiming = p.isSneaking(), braced = g.bipod && aiming;
        double spread = spread(p, g, s, aiming, braced);
        ThreadLocalRandom r = ThreadLocalRandom.current();
        boolean tracer = g.tracerEvery > 0 && s.shots % g.tracerEvery == 0;
        for (int i = 0; i < g.pellets; i++) {
            Vector dir = cone(look, spread);
            double v = g.velocity * Ballistics.VELOCITY_SCALE * (g.pellets > 1 ? 0.92 + r.nextDouble() * 0.16 : 1.0);
            plugin.ballistics.fire(new Ballistics.Bullet(eye, dir.multiply(v), p, g, tracer && i == 0));
        }
        TwGun.play(eye, g.fire, 1);
        p.getWorld().spawnParticle(Particle.SMOKE, eye.clone().add(look.clone().multiply(0.9)), 3, 0.03, 0.03, 0.03, 0.01);
        p.getWorld().spawnParticle(Particle.FLAME, eye.clone().add(look.clone().multiply(0.9)), 1, 0, 0, 0, 0);
        // recoil kicks the view up and sideways
        double kick = g.recoilPitch * (0.8 + r.nextDouble() * 0.4);
        double side = (r.nextDouble() * 2 - 1) * g.recoilYaw;
        if (aiming) kick *= 0.75;
        if (braced) {
            kick *= 0.3;
            side *= 0.3;
        }
        Location l = p.getLocation();
        p.setRotation((float) (l.getYaw() + side), (float) Math.max(-90, l.getPitch() - kick));
        s.bloom = Math.min(4.0, s.bloom + (g.action == TwGun.Action.AUTO ? (braced ? 0.12 : 0.35) : 0.9));
        if (g.manual()) {
            s.nextFire = now + g.cycleTicks;
            if (rounds > 0) TwGun.play(p.getLocation(), g.cycle, 1);
        } else s.nextFire = (s.nextFire < now - 1 ? now : s.nextFire) + g.fireDelay;
        int wear = get(item, wearKey) + 1;
        boolean jam = false;
        if (g.durability > 0) {
            double worn = Math.min(1, (double) wear / g.durability);
            double chance = g.jamChance + (g.jamWorn - g.jamChance) * worn * worn;
            jam = r.nextDouble() < chance;
            if (jam) {
                p.playSound(p.getLocation(), Sound.BLOCK_IRON_DOOR_CLOSE, 0.8f, 1.8f);
                p.sendActionBar(Component.text("JAMMED - press F to clear", NamedTextColor.RED));
            }
        }
        write(p, item, rounds, Math.min(wear, Math.max(g.durability, 0)), jam);
    }

    private double spread(Player p, TwGun g, State s, boolean aiming, boolean braced) {
        double base = aiming ? g.adsSpread : g.spread;
        if (g.bipod && !aiming) base *= 1.3;
        if (p.isSprinting()) base = Math.max(base, g.spread) * 1.6;
        else if (s.moved > 0.08) base *= aiming ? (braced ? 3.0 : 2.0) : 1.3;
        if (!p.isOnGround() && !p.isFlying()) base = Math.max(base, g.spread) * 1.8;
        return base + s.bloom * (aiming ? 0.35 : 1.0);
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

    // ---------------------------------------------------------------- every tick

    void tick() {
        now++;
        for (Player p : plugin.getServer().getOnlinePlayers()) {
            State s = st(p);
            Location loc = p.getLocation();
            s.moved = s.last != null && s.last.getWorld() == loc.getWorld() ? s.last.distance(loc) : 0;
            s.last = loc;
            s.bloom = Math.max(0, s.bloom - 0.15);
            ItemStack item = p.getInventory().getItemInMainHand();
            TwGun g = def(item);
            if (g == null) {
                if (s.slowed) unslow(p, s);
                s.reloading = false;
                continue;
            }
            if (g.action == TwGun.Action.AUTO && s.heldUntil >= now) fire(p, item, g, s);
            if (s.reloading) reloadStep(p, item, g, s);
            if (s.unjamEnd >= 0 && now >= s.unjamEnd) {
                s.unjamEnd = -1;
                write(p, item, get(item, roundsKey), get(item, wearKey), false);
                p.playSound(p.getLocation(), Sound.BLOCK_IRON_TRAPDOOR_CLOSE, 0.8f, 1.6f);
            }
            // aiming zooms (Slowness narrows the view); heavy guns slow you down
            int amp = -1;
            if (p.isSneaking() && g.adsZoom > 0) amp = g.adsZoom - 1;
            if (g.carrySlowness >= 0) amp = Math.max(amp, g.carrySlowness);
            if (amp >= 0) {
                p.addPotionEffect(new PotionEffect(PotionEffectType.SLOWNESS, 6, amp, true, false, false));
                s.slowed = true;
            } else if (s.slowed) unslow(p, s);
            if (now % 2 == 0) hud(p, item, g, s);
        }
    }

    private void unslow(Player p, State s) {
        PotionEffect cur = p.getPotionEffect(PotionEffectType.SLOWNESS);
        if (cur != null && cur.isAmbient() && cur.getDuration() <= 8) p.removePotionEffect(PotionEffectType.SLOWNESS);
        s.slowed = false;
    }

    private void reloadStep(Player p, ItemStack item, TwGun g, State s) {
        if (p.getInventory().getHeldItemSlot() != s.reloadSlot) {
            s.reloading = false;
            return;
        }
        if (now < s.reloadEnd) return;
        int tier = gunTier(item);
        int rounds = get(item, roundsKey);
        int need = g.capacity - rounds;
        int want = g.reload == TwGun.Reload.MAGAZINE ? need : g.reload == TwGun.Reload.CLIP ? Math.min(g.clipSize, need) : 1;
        int got = p.getGameMode() == org.bukkit.GameMode.CREATIVE ? want : takeBullets(p, tier, want);
        rounds += got;
        write(p, item, rounds, get(item, wearKey), jammed(item));
        if (rounds >= g.capacity || got == 0 || countBullets(p, tier) == 0 || g.reload == TwGun.Reload.MAGAZINE) {
            s.reloading = false;
            TwGun.play(p.getLocation(), g.reloadEnd, 1);
        } else {
            s.reloadEnd = now + stepTicks(g);
            p.playSound(p.getLocation(), Sound.BLOCK_IRON_DOOR_OPEN, 0.4f, 1.8f);
        }
    }

    private void hud(Player p, ItemStack item, TwGun g, State s) {
        int rounds = get(item, roundsKey);
        int tier = gunTier(item);
        NamedTextColor c = rounds == 0 ? NamedTextColor.RED : rounds <= Math.max(1, g.capacity / 4) ? NamedTextColor.YELLOW : NamedTextColor.WHITE;
        Component bar = Component.text(g.name + "  ", NamedTextColor.GOLD);
        if (g.capacity <= 12) {
            StringBuilder pips = new StringBuilder();
            for (int i = 0; i < g.capacity; i++) pips.append(i < rounds ? '▮' : '▯');
            bar = bar.append(Component.text(pips + " ", c));
        }
        bar = bar.append(Component.text(rounds, c)).append(Component.text("/" + g.capacity, NamedTextColor.DARK_GRAY))
                .append(Component.text("  +" + countBullets(p, tier), NamedTextColor.GRAY));
        if (g.durability > 0) {
            double cond = 1 - Math.min(1, (double) get(item, wearKey) / g.durability);
            bar = bar.append(Component.text("  ⚙" + Math.round(cond * 100) + "%", cond > 0.5 ? NamedTextColor.GREEN : cond > 0.25 ? NamedTextColor.YELLOW : NamedTextColor.RED));
        }
        if (s.reloading) bar = bar.append(Component.text("  RELOADING", NamedTextColor.YELLOW));
        else if (s.unjamEnd >= 0) bar = bar.append(Component.text("  CLEARING JAM", NamedTextColor.YELLOW));
        else if (jammed(item)) bar = bar.append(Component.text("  JAMMED (F)", NamedTextColor.RED));
        else if (rounds == 0) bar = bar.append(Component.text("  EMPTY (Q)", NamedTextColor.RED));
        p.sendActionBar(bar);
    }

    /** Old snowball bullets from Box 1.1.0 (none are fired any more). */
    boolean hit(Projectile pr, Entity hitEntity) {
        if (!pr.getPersistentDataContainer().has(shotKey)) return false;
        pr.remove();
        return true;
    }

    void quit(Player p) {
        states.remove(p.getUniqueId());
    }

    /** A random TrenchWar gun from a crate of this rarity. */
    TwGun randomLoot(Power.Rarity rarity) {
        List<TwGun> pool = new ArrayList<>();
        for (TwGun g : defs.values()) if (g.rarity() == rarity) pool.add(g);
        if (pool.isEmpty()) pool.addAll(defs.values());
        return pool.get(ThreadLocalRandom.current().nextInt(pool.size()));
    }
}
