package net.moddedrealms.box;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.title.Title;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.attribute.AttributeModifier;
import org.bukkit.block.Block;
import org.bukkit.block.data.BlockData;
import org.bukkit.entity.AbstractArrow;
import org.bukkit.entity.Arrow;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.Entity;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Mannequin;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.entity.SmallFireball;
import org.bukkit.entity.Snowball;
import org.bukkit.entity.Wolf;
import org.bukkit.inventory.EquipmentSlotGroup;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.scheduler.BukkitRunnable;
import org.bukkit.util.RayTraceResult;
import org.bukkit.util.Transformation;
import org.bukkit.util.Vector;
import org.joml.AxisAngle4f;
import org.joml.Vector3f;

/**
 * What the powers do. Controls, held on the power item (slot 8): right-click = ability 1, sneak + right-click = 2,
 * left-click = 3, sneak + left-click = 4 (the big one). Abilities only hurt other players inside the Battle Pit;
 * the Ore Golem and other players' clones in the Pit can always be hit.
 */
final class Powers {

    private final BoxPlugin plugin;
    final NamespacedKey projKey, ownerKey, scaleKey, healthKey, kbKey;

    private final Map<UUID, long[]> ready = new HashMap<>();
    private final Map<String, Long> effects = new HashMap<>();
    private final Map<UUID, Object[]> copies = new HashMap<>(); // mimic: {Power, until}
    private final Map<UUID, Disguise> disguises = new HashMap<>();
    private final Map<UUID, Long> phoenixReady = new HashMap<>();
    private final Map<UUID, ArrayDeque<Object[]>> history = new HashMap<>(); // time lord: {Location, health}
    private final List<Trap> traps = new ArrayList<>();
    private final Map<Block, BlockData> tempBlocks = new HashMap<>();

    record Trap(UUID owner, Location at, String kind, long expires, Entity marker) {
    }

    static final class Disguise {
        final LivingEntity mob;
        final String form;
        final long until;

        Disguise(LivingEntity mob, String form, long until) {
            this.mob = mob;
            this.form = form;
            this.until = until;
        }
    }

    Powers(BoxPlugin plugin) {
        this.plugin = plugin;
        projKey = new NamespacedKey(plugin, "proj");
        ownerKey = new NamespacedKey(plugin, "owner");
        scaleKey = new NamespacedKey(plugin, "titan_scale");
        healthKey = new NamespacedKey(plugin, "titan_health");
        kbKey = new NamespacedKey(plugin, "titan_kb");
    }

    // ---------------------------------------------------------------- items and info

    ItemStack item(Profile p) {
        Power pw = Power.byId(p.power);
        if (pw == null) return null;
        int lvl = p.powerLevel();
        ItemStack it = new ItemStack(pw.icon);
        it.editMeta(m -> {
            m.displayName(Component.text(pw.label + " Power", pw.color, TextDecoration.BOLD).decoration(TextDecoration.ITALIC, false));
            List<Component> lore = new ArrayList<>();
            lore.add(Component.text(pw.rarity.label + " • Level " + lvl, pw.rarity.color).decoration(TextDecoration.ITALIC, false));
            boolean simple = p.simple();
            if (simple) lore.add(Component.text("Tap or hold: uses your next ready ability", NamedTextColor.YELLOW).decoration(TextDecoration.ITALIC, false));
            String[] keys = simple ? new String[]{"1", "2", "3", "4"} : new String[]{"Right-click", "Sneak + right-click", "Left-click", "Sneak + left-click"};
            for (int i = 0; i < 4; i++)
                lore.add(Component.text(keys[i] + ": ", NamedTextColor.GRAY).append(Component.text(pw.abilities[i], NamedTextColor.WHITE))
                        .append(Component.text(" (" + pw.cooldowns[i] + "s)", NamedTextColor.DARK_GRAY)).decoration(TextDecoration.ITALIC, false));
            lore.add(Component.text("Passive: " + pw.passive, NamedTextColor.GREEN).decoration(TextDecoration.ITALIC, false));
            lore.add(Component.text(simple ? "Want to pick each ability? Settings ➜ Classic controls" : "Phone? Settings ➜ Simple controls", NamedTextColor.DARK_GRAY).decoration(TextDecoration.ITALIC, false));
            m.lore(lore);
            m.getPersistentDataContainer().set(plugin.pickKey, PersistentDataType.STRING, "power");
            m.setEnchantmentGlintOverride(true);
        });
        return it;
    }

    void givePowerItem(Player pl) {
        Profile p = plugin.profiles.get(pl);
        ItemStack[] inv = pl.getInventory().getContents();
        for (int i = 0; i < inv.length; i++) if (plugin.isTagged(inv[i], "power")) pl.getInventory().setItem(i, null);
        ItemStack it = item(p);
        if (it == null) return;
        ItemStack old = pl.getInventory().getItem(7);
        pl.getInventory().setItem(7, it);
        if (old != null && old.getType() != Material.AIR && !plugin.isTagged(old, "power")) pl.getInventory().addItem(old);
        applyPassive(pl, p);
    }

    /** Opens one Power Orb: a random power by rarity. A power you already have levels up instead (max 5). */
    void openOrb(Player pl, boolean free) {
        Profile p = plugin.profiles.get(pl);
        if (!free) {
            if (p.orbs <= 0) {
                plugin.deny(pl, "You have no Power Orbs. Buy them in the shop or beat the Ore Golem!");
                return;
            }
            p.orbs--;
        }
        reveal(pl, p, Power.roll());
    }

    /** Opens a Cosmic, Godly or Omega Orb: a random power of that rarity (or a level for one you have). */
    void openOpOrb(Player pl, Power.Rarity r) {
        Profile p = plugin.profiles.get(pl);
        if (p.opOrbs(r) <= 0) {
            plugin.deny(pl, "You have no " + r.label + " Orbs. Bigger boxes' shops and bosses have them!");
            return;
        }
        p.addOpOrb(r, -1);
        reveal(pl, p, Power.roll(r));
    }

    private void reveal(Player pl, Profile p, Power got) {
        new BukkitRunnable() {
            int t = 0;

            @Override
            public void run() {
                if (!pl.isOnline()) {
                    cancel();
                    return;
                }
                if (t < 14) {
                    Power show = Power.values()[ThreadLocalRandom.current().nextInt(Power.values().length)];
                    pl.showTitle(Title.title(Component.text(show.label, show.color), Component.text(show.rarity.label, show.rarity.color),
                            Title.Times.times(java.time.Duration.ZERO, java.time.Duration.ofMillis(400), java.time.Duration.ZERO)));
                    pl.playSound(pl.getLocation(), Sound.BLOCK_NOTE_BLOCK_HAT, 0.6f, 0.8f + t * 0.08f);
                    t++;
                    return;
                }
                cancel();
                int lvl = p.powers.getOrDefault(got.name(), 0);
                boolean dupe = lvl > 0;
                p.powers.put(got.name(), Math.min(5, lvl + 1));
                if (p.power == null || !dupe) p.power = got.name();
                pl.showTitle(Title.title(Component.text(got.label, got.color, TextDecoration.BOLD),
                        Component.text(got.rarity.label + (dupe ? " • Level " + p.powers.get(got.name()) : " • NEW!"), got.rarity.color)));
                pl.playSound(pl.getLocation(), got.rarity.ordinal() >= 3 ? Sound.UI_TOAST_CHALLENGE_COMPLETE : Sound.ENTITY_PLAYER_LEVELUP, 0.8f, 1);
                pl.sendMessage(Component.text(dupe ? "You rolled " : "New power: ", NamedTextColor.GRAY)
                        .append(Component.text(got.label, got.color, TextDecoration.BOLD))
                        .append(Component.text(" (" + got.rarity.label + ")", got.rarity.color))
                        .append(Component.text(dupe ? " again - it's now Level " + p.powers.get(got.name()) + "!" : ". Hold slot 8 and click to use it!", NamedTextColor.GRAY)));
                if (got.rarity.ordinal() >= 3)
                    Bukkit.broadcast(Component.text(pl.getName() + " rolled a ", NamedTextColor.GRAY).append(Component.text(got.rarity.label + " " + got.label, got.rarity.color, TextDecoration.BOLD))
                            .append(Component.text(" power!", NamedTextColor.GRAY)));
                givePowerItem(pl);
            }
        }.runTaskTimer(plugin, 0, 3);
    }

    void equip(Player pl, String id) {
        Profile p = plugin.profiles.get(pl);
        if (!p.powers.containsKey(id)) return;
        endAll(pl);
        p.power = id;
        givePowerItem(pl);
        pl.sendActionBar(Component.text("Power equipped: " + Power.byId(id).label, Power.byId(id).color));
    }

    void resetCooldowns(Player pl) {
        ready.remove(pl.getUniqueId());
    }

    /** What power the player's abilities use right now (a Mimic's copy while it lasts). */
    Power effective(Player pl) {
        Object[] c = copies.get(pl.getUniqueId());
        if (c != null && (long) c[1] > System.currentTimeMillis()) return (Power) c[0];
        return Power.byId(plugin.profiles.get(pl).power);
    }

    private boolean has(Player pl, Power pw) {
        return effective(pl) == pw;
    }

    private boolean on(Player pl, String effect) {
        Long t = effects.get(pl.getUniqueId() + ":" + effect);
        return t != null && t > System.currentTimeMillis();
    }

    private void set(Player pl, String effect, double seconds) {
        effects.put(pl.getUniqueId() + ":" + effect, System.currentTimeMillis() + (long) (seconds * 1000));
    }

    private double dmg(Player pl, double base) {
        return base * (1 + 0.1 * (Math.max(1, plugin.profiles.get(pl).powerLevel()) - 1));
    }

    // ---------------------------------------------------------------- using

    private final Map<UUID, Integer> nextSimple = new HashMap<>();

    /** Simple (phone) controls: any tap casts the next ability that's ready, going round all four. */
    void useSimple(Player pl) {
        Power pw = effective(pl);
        if (pw == null) return;
        long now = System.currentTimeMillis();
        long[] r = ready.computeIfAbsent(pl.getUniqueId(), k -> new long[4]);
        int start = nextSimple.getOrDefault(pl.getUniqueId(), 0);
        for (int k = 0; k < 4; k++) {
            int slot = (start + k) % 4;
            if (now < r[slot]) continue;
            nextSimple.put(pl.getUniqueId(), (slot + 1) % 4);
            use(pl, slot);
            return;
        }
        long soonest = Long.MAX_VALUE;
        int which = 0;
        for (int i = 0; i < 4; i++) if (r[i] < soonest) { soonest = r[i]; which = i; }
        plugin.deny(pl, pw.abilities[which] + " is ready in " + (int) Math.ceil((soonest - now) / 1000.0) + "s");
    }

    /** A click with the power item: simple controls go round the abilities, classic picks by click + sneak. */
    void click(Player pl, int classicSlot) {
        if (plugin.profiles.get(pl).simple()) useSimple(pl);
        else use(pl, classicSlot);
    }

    boolean use(Player pl, int slot) {
        Power pw = effective(pl);
        if (pw == null) return false;
        int need = Realms.powerTier(pw.rarity), here = plugin.realms.tierOf(pl);
        if (need > here) {
            plugin.deny(pl, pw.rarity.label + " powers are too strong for " + Realms.tierName(here) + " - they work in Box " + need + " and up");
            return false;
        }
        if (pl.getGameMode() == GameMode.SPECTATOR) return false;
        if (plugin.medical.isDowned(pl)) {
            plugin.deny(pl, "You're down - wait for a teammate");
            return false;
        }
        long now = System.currentTimeMillis();
        long[] r = ready.computeIfAbsent(pl.getUniqueId(), k -> new long[4]);
        if (now < r[slot]) {
            plugin.deny(pl, pw.abilities[slot] + " is ready in " + (int) Math.ceil((r[slot] - now) / 1000.0) + "s");
            return false;
        }
        boolean worked;
        try {
            worked = cast(pl, pw, slot);
        } catch (RuntimeException e) {
            plugin.getLogger().warning(pw + " ability " + slot + " failed: " + e);
            worked = false;
        }
        if (!worked) return false;
        plugin.profiles.get(pl).powerUses++;
        int lvl = Math.max(1, plugin.profiles.get(pl).powerLevel());
        double cd = pw.cooldowns[slot] * (1 - 0.04 * (lvl - 1)) * (Power.byId(plugin.profiles.get(pl).power) == Power.TIME_LORD ? 0.85 : 1)
                * (Power.byId(plugin.profiles.get(pl).power) == Power.INFINITY ? 0.75 : 1);
        r[slot] = now + (long) (cd * 1000);
        pl.sendActionBar(Component.text(pw.abilities[slot] + "!", pw.color, TextDecoration.BOLD));
        return true;
    }

    private boolean cast(Player p, Power pw, int s) {
        if (pw.rarity.op()) return plugin.opPowers.cast(p, pw, s);
        World w = p.getWorld();
        Location eye = p.getEyeLocation();
        Vector dir = eye.getDirection();
        switch (pw) {
            case PYROMANCER -> {
                switch (s) {
                    case 0 -> fireball(p, dir, 6, "fire");
                    case 1 -> dash(p, 1.6, Particle.FLAME, 4, "fire");
                    case 2 -> {
                        Location at = ahead(p, 6);
                        zone(p, at, 3, 80, 10, (t) -> {
                            hurtNoKb(p, t, dmg(p, 2));
                            t.setFireTicks(40);
                            pull(t, at, 0.25);
                        }, (loc, tick) -> {
                            for (int i = 0; i < 3; i++) {
                                double a = tick * 0.5 + i * 2.1, h = (tick % 20) / 6.0;
                                w.spawnParticle(Particle.FLAME, loc.clone().add(Math.cos(a) * (0.5 + h * 0.6), h, Math.sin(a) * (0.5 + h * 0.6)), 2, 0, 0, 0, 0.01);
                            }
                        });
                        w.playSound(at, Sound.ENTITY_BLAZE_SHOOT, 1, 0.6f);
                    }
                    case 3 -> repeat(p, 60, 4, (tick) -> {
                        Location c = p.getLocation().add(rnd(8), 14, rnd(8));
                        fireball(p, new Vector(rnd(0.2), -1, rnd(0.2)), c, 7, "fire aoe");
                    });
                    default -> {
                        return false;
                    }
                }
            }
            case CRYOMANCER -> {
                switch (s) {
                    case 0 -> {
                        LivingEntity t = aim(p, 22);
                        line(p, 22, Particle.SNOWFLAKE);
                        if (t == null) return true;
                        hurt(p, t, dmg(p, 4));
                        t.addPotionEffect(new PotionEffect(PotionEffectType.SLOWNESS, 60, 3));
                        t.setFreezeTicks(160);
                    }
                    case 1 -> {
                        Vector side = new Vector(-dir.getZ(), 0, dir.getX()).normalize();
                        Location base = p.getLocation().add(dir.clone().setY(0).normalize().multiply(3));
                        for (int i = -2; i <= 2; i++)
                            for (int h = 0; h < 3; h++) temp(base.clone().add(side.clone().multiply(i)).add(0, h, 0).getBlock(), Material.PACKED_ICE, 120);
                        w.playSound(base, Sound.BLOCK_GLASS_PLACE, 1, 0.6f);
                    }
                    case 2 -> {
                        Vector flat = dir.clone().setY(0).normalize();
                        for (int i = 1; i <= 9; i++) {
                            int step = i;
                            Bukkit.getScheduler().runTaskLater(plugin, () -> {
                                Location at = p.getLocation().add(flat.clone().multiply(step));
                                at.setY(BoxPlugin.GROUND + 1);
                                spike(at, Material.ICE);
                                for (LivingEntity t : plugin.targets(p, at, 1.4)) {
                                    hurt(p, t, dmg(p, 5));
                                    t.setVelocity(new Vector(0, 0.6, 0));
                                }
                            }, step * 2L);
                        }
                    }
                    case 3 -> {
                        set(p, "frost", 10);
                        p.addPotionEffect(new PotionEffect(PotionEffectType.RESISTANCE, 200, 1));
                        w.spawnParticle(Particle.SNOWFLAKE, p.getLocation().add(0, 1, 0), 60, 0.5, 1, 0.5, 0.02);
                        w.playSound(p.getLocation(), Sound.BLOCK_POWDER_SNOW_PLACE, 1, 0.8f);
                    }
                    default -> {
                        return false;
                    }
                }
            }
            case THUNDER_GOD -> {
                switch (s) {
                    case 0 -> {
                        Location at = targetBlock(p, 32);
                        w.strikeLightningEffect(at);
                        for (LivingEntity t : plugin.targets(p, at, 2.8)) hurt(p, t, dmg(p, 7));
                    }
                    case 1 -> dash(p, 1.7, Particle.ELECTRIC_SPARK, 4, "shock");
                    case 2 -> repeat(p, 120, 20, (tick) -> {
                        List<LivingEntity> ts = plugin.targets(p, p.getLocation(), 11);
                        Location at = ts.isEmpty() ? p.getLocation().add(rnd(9), 0, rnd(9)) : ts.get(ThreadLocalRandom.current().nextInt(ts.size())).getLocation();
                        w.strikeLightningEffect(at);
                        for (LivingEntity t : plugin.targets(p, at, 2)) hurt(p, t, dmg(p, 5));
                    });
                    case 3 -> {
                        set(p, "shield", 8);
                        p.addPotionEffect(new PotionEffect(PotionEffectType.ABSORPTION, 160, 2));
                        w.playSound(p.getLocation(), Sound.BLOCK_BEACON_POWER_SELECT, 1, 1.6f);
                    }
                    default -> {
                        return false;
                    }
                }
            }
            case VOID_WALKER -> {
                switch (s) {
                    case 0 -> {
                        Location to = teleportSpot(p, 22);
                        if (to == null) {
                            plugin.deny(p, "Nowhere to teleport to there");
                            return false;
                        }
                        w.spawnParticle(Particle.PORTAL, p.getLocation().add(0, 1, 0), 60, 0.4, 0.8, 0.4, 0.5);
                        plugin.antiCheat.exempt(p, 3000);
                        p.teleport(to);
                        w.spawnParticle(Particle.REVERSE_PORTAL, to.clone().add(0, 1, 0), 60, 0.4, 0.8, 0.4, 0.1);
                        w.playSound(to, Sound.ENTITY_ENDERMAN_TELEPORT, 1, 1);
                    }
                    case 1 -> vanish(p, 100);
                    case 2 -> {
                        for (int i = 0; i < 3; i++) decoy(p, 100);
                        w.playSound(p.getLocation(), Sound.ENTITY_ILLUSIONER_MIRROR_MOVE, 1, 1);
                    }
                    case 3 -> {
                        Location at = targetBlock(p, 16);
                        trap(p, at, "void", 20);
                    }
                    default -> {
                        return false;
                    }
                }
            }
            case NATURE_GUARDIAN -> {
                switch (s) {
                    case 0 -> {
                        LivingEntity t = aim(p, 20);
                        line(p, 20, Particle.HAPPY_VILLAGER);
                        if (t == null) return true;
                        root(t, 60);
                        hurt(p, t, dmg(p, 2));
                    }
                    case 1 -> {
                        p.addPotionEffect(new PotionEffect(PotionEffectType.REGENERATION, 120, 2));
                        w.spawnParticle(Particle.HEART, p.getLocation().add(0, 2, 0), 6, 0.4, 0.3, 0.4);
                    }
                    case 2 -> {
                        for (int i = 0; i < 3; i++) wolf(p);
                        w.playSound(p.getLocation(), Sound.ENTITY_WOLF_GROWL, 1, 1);
                    }
                    case 3 -> {
                        for (LivingEntity t : plugin.targets(p, p.getLocation(), 7)) {
                            root(t, 70);
                            hurt(p, t, dmg(p, 3));
                        }
                        w.spawnParticle(Particle.COMPOSTER, p.getLocation(), 120, 4, 0.3, 4);
                        w.playSound(p.getLocation(), Sound.BLOCK_ROOTS_PLACE, 1, 0.6f);
                    }
                    default -> {
                        return false;
                    }
                }
            }
            case GRAVITY_MASTER -> {
                switch (s) {
                    case 0 -> {
                        for (LivingEntity t : plugin.targets(p, p.getLocation(), 15)) {
                            Vector to = p.getLocation().toVector().subtract(t.getLocation().toVector());
                            if (to.clone().normalize().dot(dir.clone().multiply(-1)) < 0.2) continue; // only in front
                            push(t, to.normalize().multiply(1.4).setY(0.4));
                        }
                        w.spawnParticle(Particle.PORTAL, eye.clone().add(dir.clone().multiply(4)), 80, 2, 1, 2, 1);
                        w.playSound(p.getLocation(), Sound.ENTITY_EVOKER_CAST_SPELL, 1, 0.6f);
                    }
                    case 1 -> {
                        for (LivingEntity t : plugin.targets(p, p.getLocation(), 6)) {
                            push(t, new Vector(0, 1.5, 0));
                            hurt(p, t, dmg(p, 2));
                        }
                        w.spawnParticle(Particle.CLOUD, p.getLocation(), 40, 2, 0.1, 2, 0.05);
                        w.playSound(p.getLocation(), Sound.ENTITY_WIND_CHARGE_WIND_BURST, 1, 0.8f);
                    }
                    case 2 -> {
                        Location at = targetBlock(p, 20).add(0, 1, 0);
                        zone(p, at, 6, 120, 5, (t) -> {
                            pull(t, at, 0.35);
                            t.addPotionEffect(new PotionEffect(PotionEffectType.SLOWNESS, 20, 2));
                        }, (loc, tick) -> w.spawnParticle(Particle.REVERSE_PORTAL, loc, 12, 3, 0.5, 3, 0.05));
                    }
                    case 3 -> {
                        Location at = targetBlock(p, 30);
                        repeat(p, 80, 5, (tick) -> fireball(p, new Vector(rnd(0.15), -1, rnd(0.15)), at.clone().add(rnd(6), 22, rnd(6)), 8, "aoe meteor"));
                        w.playSound(at, Sound.ENTITY_WITHER_SPAWN, 0.6f, 1.6f);
                    }
                    default -> {
                        return false;
                    }
                }
            }
            case TIME_LORD -> {
                switch (s) {
                    case 0 -> {
                        for (LivingEntity t : plugin.targets(p, p.getLocation(), 11)) {
                            t.addPotionEffect(new PotionEffect(PotionEffectType.SLOWNESS, 100, 2));
                            t.addPotionEffect(new PotionEffect(PotionEffectType.MINING_FATIGUE, 100, 1));
                        }
                        w.spawnParticle(Particle.ENCHANT, p.getLocation().add(0, 1, 0), 200, 5, 1, 5, 1);
                        w.playSound(p.getLocation(), Sound.BLOCK_BELL_RESONATE, 1, 0.6f);
                    }
                    case 1 -> {
                        ArrayDeque<Object[]> h = history.get(p.getUniqueId());
                        if (h == null || h.isEmpty()) {
                            plugin.deny(p, "Nothing to rewind to yet");
                            return false;
                        }
                        Object[] then = h.peekFirst();
                        plugin.antiCheat.exempt(p, 3000);
                        w.spawnParticle(Particle.REVERSE_PORTAL, p.getLocation().add(0, 1, 0), 50, 0.4, 0.8, 0.4, 0.05);
                        p.teleport((Location) then[0]);
                        p.setHealth(Math.min(p.getAttribute(Attribute.MAX_HEALTH).getValue(), Math.max(p.getHealth(), (double) then[1])));
                        w.playSound(p.getLocation(), Sound.BLOCK_BEACON_DEACTIVATE, 1, 1.6f);
                    }
                    case 2 -> {
                        p.addPotionEffect(new PotionEffect(PotionEffectType.SPEED, 160, 1));
                        p.addPotionEffect(new PotionEffect(PotionEffectType.HASTE, 160, 2));
                        w.playSound(p.getLocation(), Sound.ITEM_TRIDENT_RIPTIDE_1, 1, 1.4f);
                    }
                    case 3 -> {
                        List<LivingEntity> ts = plugin.targets(p, p.getLocation(), 13);
                        for (LivingEntity t : ts) {
                            t.addPotionEffect(new PotionEffect(PotionEffectType.SLOWNESS, 60, 9));
                            t.addPotionEffect(new PotionEffect(PotionEffectType.WEAKNESS, 60, 4));
                            if (t instanceof Player tp) tp.showTitle(Title.title(Component.text("TIME STOP", NamedTextColor.DARK_AQUA, TextDecoration.BOLD), Component.empty()));
                        }
                        repeat(p, 60, 1, (tick) -> {
                            for (LivingEntity t : ts) if (t.isValid()) {
                                t.setVelocity(new Vector(0, Math.min(0, t.getVelocity().getY()), 0));
                                if (t instanceof Player tp) plugin.antiCheat.exempt(tp, 500);
                            }
                        });
                        w.playSound(p.getLocation(), Sound.BLOCK_END_PORTAL_SPAWN, 0.7f, 2f);
                    }
                    default -> {
                        return false;
                    }
                }
            }
            case VAMPIRE -> {
                switch (s) {
                    case 0 -> snowball(p, Material.REDSTONE_BLOCK, 5, "heal");
                    case 1 -> {
                        p.addPotionEffect(new PotionEffect(PotionEffectType.INVISIBILITY, 30, 0, false, false));
                        dash(p, 1.5, Particle.SMOKE, 0, "");
                        for (int i = 0; i < 6; i++) {
                            Entity bat = w.spawnEntity(p.getLocation().add(0, 1, 0), EntityType.BAT);
                            bat.setPersistent(false);
                            bat.setInvulnerable(true);
                            Bukkit.getScheduler().runTaskLater(plugin, bat::remove, 40);
                        }
                    }
                    case 2 -> {
                        List<LivingEntity> ts = plugin.targets(p, p.getLocation(), 7);
                        repeat(p, 60, 10, (tick) -> {
                            for (LivingEntity t : ts) if (t.isValid() && t.getLocation().distanceSquared(p.getLocation()) < 100) {
                                hurtNoKb(p, t, dmg(p, 1.5));
                                heal(p, 1);
                                w.spawnParticle(Particle.DUST, t.getLocation().add(0, 1, 0), 10, 0.3, 0.5, 0.3, new Particle.DustOptions(Color.RED, 1.2f));
                            }
                        });
                    }
                    case 3 -> {
                        set(p, "bloodmoon", 8);
                        p.addPotionEffect(new PotionEffect(PotionEffectType.STRENGTH, 160, 0));
                        w.playSound(p.getLocation(), Sound.ENTITY_WITHER_AMBIENT, 0.8f, 0.6f);
                    }
                    default -> {
                        return false;
                    }
                }
            }
            case SHAPESHIFTER -> {
                String[] forms = {"wolf", "golem", "spider", "creeper"};
                shapeshift(p, forms[s]);
            }
            case TITAN -> {
                switch (s) {
                    case 0 -> grow(p, 0.8, 240, 1);
                    case 1 -> {
                        for (LivingEntity t : plugin.targets(p, p.getLocation(), 5.5)) {
                            hurt(p, t, dmg(p, 6));
                            push(t, t.getLocation().toVector().subtract(p.getLocation().toVector()).normalize().multiply(0.8).setY(0.7));
                        }
                        w.spawnParticle(Particle.BLOCK, p.getLocation(), 120, 3, 0.2, 3, Material.STONE.createBlockData());
                        w.playSound(p.getLocation(), Sound.ENTITY_GENERIC_EXPLODE, 0.8f, 0.6f);
                    }
                    case 2 -> snowball(p, Material.COBBLESTONE, 7, "aoe");
                    case 3 -> grow(p, 1.5, 200, 2);
                    default -> {
                        return false;
                    }
                }
            }
            case PHOENIX -> {
                switch (s) {
                    case 0 -> {
                        plugin.antiCheat.exempt(p, 5000);
                        p.setVelocity(dir.clone().multiply(0.6).setY(1.3));
                        p.addPotionEffect(new PotionEffect(PotionEffectType.SLOW_FALLING, 100, 0));
                        trailFor(p, Particle.FLAME, 60);
                    }
                    case 1 -> {
                        heal(p, 8);
                        for (LivingEntity t : plugin.targets(p, p.getLocation(), 4.5)) {
                            hurt(p, t, dmg(p, 4));
                            t.setFireTicks(60);
                        }
                        ring(p.getLocation(), 4, Particle.FLAME);
                        w.playSound(p.getLocation(), Sound.ITEM_FIRECHARGE_USE, 1, 0.8f);
                    }
                    case 2 -> {
                        plugin.antiCheat.exempt(p, 4000);
                        p.setVelocity(dir.clone().multiply(1.6).setY(Math.min(dir.getY(), -0.2) + 0.5));
                        new BukkitRunnable() {
                            int t = 0;

                            @Override
                            public void run() {
                                w.spawnParticle(Particle.FLAME, p.getLocation(), 6, 0.2, 0.2, 0.2, 0.02);
                                if (++t > 3 && (((LivingEntity) p).isOnGround() || t > 60)) {
                                    cancel();
                                    w.spawnParticle(Particle.EXPLOSION, p.getLocation(), 3);
                                    w.playSound(p.getLocation(), Sound.ENTITY_GENERIC_EXPLODE, 0.8f, 1.2f);
                                    for (LivingEntity x : plugin.targets(p, p.getLocation(), 4.5)) {
                                        hurt(p, x, dmg(p, 6));
                                        x.setFireTicks(60);
                                    }
                                }
                            }
                        }.runTaskTimer(plugin, 1, 1);
                    }
                    case 3 -> {
                        for (LivingEntity t : plugin.targets(p, p.getLocation(), 7.5)) {
                            hurt(p, t, dmg(p, 9));
                            t.setFireTicks(100);
                        }
                        for (int r = 1; r <= 7; r += 2) ring(p.getLocation(), r, Particle.FLAME);
                        phoenixReady.remove(p.getUniqueId());
                        w.playSound(p.getLocation(), Sound.ENTITY_BLAZE_DEATH, 1, 0.6f);
                    }
                    default -> {
                        return false;
                    }
                }
            }
            case MIMIC -> {
                switch (s) {
                    case 0 -> {
                        Player t = aimPlayer(p, 25);
                        if (t == null) t = nearestPlayerWithPower(p, 20);
                        Power other = t == null ? null : Power.byId(plugin.profiles.get(t).power);
                        if (other == null || other == Power.MIMIC) {
                            plugin.deny(p, "Look at a player who has a power to copy it");
                            return false;
                        }
                        copies.put(p.getUniqueId(), new Object[]{other, System.currentTimeMillis() + 30_000});
                        ready.put(p.getUniqueId(), new long[4]);
                        p.sendMessage(Component.text("You copied " + t.getName() + "'s ", NamedTextColor.GRAY)
                                .append(Component.text(other.label, other.color, TextDecoration.BOLD)).append(Component.text(" for 30 seconds!", NamedTextColor.GRAY)));
                        w.playSound(p.getLocation(), Sound.ENTITY_ILLUSIONER_CAST_SPELL, 1, 1.2f);
                    }
                    case 1 -> {
                        set(p, "mirror", 6);
                        w.playSound(p.getLocation(), Sound.BLOCK_GLASS_BREAK, 1, 1.6f);
                    }
                    case 2 -> {
                        Player t = aimPlayer(p, 20);
                        if (t == null) {
                            plugin.deny(p, "Look at a player to steal their buffs");
                            return false;
                        }
                        int n = 0;
                        for (PotionEffect fx : t.getActivePotionEffects()) {
                            if (fx.getType().getCategory() != org.bukkit.potion.PotionEffectTypeCategory.BENEFICIAL) continue;
                            p.addPotionEffect(new PotionEffect(fx.getType(), Math.min(fx.getDuration(), 400), fx.getAmplifier()));
                            if (plugin.inPit(t.getLocation()) && plugin.inPit(p.getLocation())) t.removePotionEffect(fx.getType());
                            n++;
                        }
                        p.sendActionBar(Component.text(n == 0 ? "They had no buffs" : "Stole " + n + " buffs!", NamedTextColor.WHITE));
                    }
                    case 3 -> {
                        Power best = null;
                        for (Player o : p.getWorld().getPlayers()) {
                            if (o == p || o.getLocation().distanceSquared(p.getLocation()) > 900) continue;
                            Power op = Power.byId(plugin.profiles.get(o).power);
                            if (op != null && op != Power.MIMIC && (best == null || op.rarity.ordinal() > best.rarity.ordinal())) best = op;
                        }
                        if (best == null) {
                            List<Power> legend = new ArrayList<>();
                            for (Power x : Power.values()) if (x.rarity == Power.Rarity.LEGENDARY && x != Power.MIMIC) legend.add(x);
                            best = legend.get(ThreadLocalRandom.current().nextInt(legend.size()));
                        }
                        copies.put(p.getUniqueId(), new Object[]{best, System.currentTimeMillis() + 45_000});
                        ready.put(p.getUniqueId(), new long[4]);
                        p.sendMessage(Component.text("Mass Mimic: you are a ", NamedTextColor.GRAY).append(Component.text(best.label, best.color, TextDecoration.BOLD))
                                .append(Component.text(" for 45 seconds!", NamedTextColor.GRAY)));
                    }
                    default -> {
                        return false;
                    }
                }
            }
            case ENGINEER -> {
                switch (s) {
                    case 0 -> turret(p);
                    case 1 -> trap(p, p.getLocation().getBlock().getLocation().add(0.5, 0, 0.5), "mine", 30);
                    case 2 -> trap(p, p.getLocation().getBlock().getLocation().add(0.5, 0, 0.5), "pad", 15);
                    case 3 -> {
                        set(p, "mech", 12);
                        p.addPotionEffect(new PotionEffect(PotionEffectType.RESISTANCE, 240, 1));
                        p.addPotionEffect(new PotionEffect(PotionEffectType.STRENGTH, 240, 0));
                        p.addPotionEffect(new PotionEffect(PotionEffectType.ABSORPTION, 240, 3));
                        w.playSound(p.getLocation(), Sound.BLOCK_ANVIL_USE, 1, 0.6f);
                        trailFor(p, Particle.CRIT, 240);
                    }
                    default -> {
                        return false;
                    }
                }
            }
            case BERSERKER -> {
                switch (s) {
                    case 0 -> {
                        set(p, "rage", 6);
                        p.addPotionEffect(new PotionEffect(PotionEffectType.STRENGTH, 120, 1));
                        p.addPotionEffect(new PotionEffect(PotionEffectType.SPEED, 120, 0));
                        w.playSound(p.getLocation(), Sound.ENTITY_RAVAGER_ROAR, 1, 1);
                    }
                    case 1 -> {
                        plugin.antiCheat.exempt(p, 4000);
                        p.setVelocity(dir.clone().setY(0).normalize().multiply(1.3).setY(0.7));
                        landing(p, () -> {
                            for (LivingEntity t : plugin.targets(p, p.getLocation(), 3.5)) hurt(p, t, dmg(p, 5));
                            w.spawnParticle(Particle.BLOCK, p.getLocation(), 60, 1.5, 0.2, 1.5, Material.DIRT.createBlockData());
                            w.playSound(p.getLocation(), Sound.ENTITY_GENERIC_SMALL_FALL, 1, 0.6f);
                        });
                    }
                    case 2 -> {
                        for (LivingEntity t : plugin.targets(p, p.getLocation(), 9)) {
                            t.addPotionEffect(new PotionEffect(PotionEffectType.WEAKNESS, 100, 1));
                            t.addPotionEffect(new PotionEffect(PotionEffectType.SLOWNESS, 100, 0));
                        }
                        w.playSound(p.getLocation(), Sound.EVENT_RAID_HORN, 1, 1);
                    }
                    case 3 -> {
                        set(p, "bloodlust", 8);
                        p.addPotionEffect(new PotionEffect(PotionEffectType.STRENGTH, 160, 2));
                        w.playSound(p.getLocation(), Sound.ENTITY_WARDEN_ROAR, 0.6f, 1.4f);
                    }
                    default -> {
                        return false;
                    }
                }
            }
            case PHANTOM -> {
                switch (s) {
                    case 0 -> ghost(p, 120);
                    case 1 -> {
                        set(p, "untouchable", 0.8);
                        dash(p, 1.9, Particle.SOUL, 0, "");
                    }
                    case 2 -> {
                        LivingEntity t = aim(p, 20);
                        if (t == null) {
                            plugin.deny(p, "Look at someone to haunt them");
                            return false;
                        }
                        t.addPotionEffect(new PotionEffect(PotionEffectType.BLINDNESS, 80, 0));
                        t.addPotionEffect(new PotionEffect(PotionEffectType.NAUSEA, 100, 0));
                        t.addPotionEffect(new PotionEffect(PotionEffectType.DARKNESS, 80, 0));
                        w.spawnParticle(Particle.SOUL, t.getLocation().add(0, 1, 0), 40, 0.5, 1, 0.5, 0.02);
                        w.playSound(t.getLocation(), Sound.ENTITY_VEX_CHARGE, 1, 0.6f);
                    }
                    case 3 -> {
                        ghost(p, 200);
                        set(p, "wraith", 10);
                    }
                    default -> {
                        return false;
                    }
                }
            }
            case LUCK -> {
                switch (s) {
                    case 0 -> {
                        PotionEffectType[] good = {PotionEffectType.SPEED, PotionEffectType.HASTE, PotionEffectType.REGENERATION, PotionEffectType.STRENGTH,
                                PotionEffectType.ABSORPTION, PotionEffectType.JUMP_BOOST, PotionEffectType.RESISTANCE};
                        PotionEffectType got = good[ThreadLocalRandom.current().nextInt(good.length)];
                        p.addPotionEffect(new PotionEffect(got, 300, 1));
                        p.sendMessage(Component.text("Lucky Roll: " + got.getKey().getKey().replace('_', ' ') + "!", NamedTextColor.GREEN));
                        w.playSound(p.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, 0.6f, 1.6f);
                    }
                    case 1 -> {
                        Profile pr = plugin.profiles.get(p);
                        double v = plugin.econ.rankCost(Math.min(plugin.econ.maxRank, pr.rank + 1)) * (0.01 + ThreadLocalRandom.current().nextDouble() * 0.04)
                                * (1 + 0.1 * (pr.powerLevel() - 1));
                        pr.add(v);
                        w.spawnParticle(Particle.ITEM, p.getLocation().add(0, 2.5, 0), 40, 1, 0.5, 1, 0.1, new ItemStack(Material.GOLD_NUGGET));
                        p.sendMessage(Component.text("Coin Rain! +" + Econ.money(v), NamedTextColor.GOLD));
                        w.playSound(p.getLocation(), Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 1, 0.8f);
                    }
                    case 2 -> {
                        set(p, "fortune", 20);
                        p.sendMessage(Component.text("Fortune Burst: mining pays double for 20 seconds!", NamedTextColor.GREEN));
                    }
                    case 3 -> {
                        Profile pr = plugin.profiles.get(p);
                        double r = ThreadLocalRandom.current().nextDouble();
                        if (r < 0.02) {
                            pr.orbs++;
                            Bukkit.broadcast(Component.text("JACKPOT! " + p.getName() + " won a Power Orb!", NamedTextColor.GOLD, TextDecoration.BOLD));
                        } else if (r < 0.06 && plugin.cosmetics.grantRandom(p) != null) {
                            // message sent by grantRandom
                        } else if (r < 0.4) {
                            double v = plugin.econ.rankCost(Math.min(plugin.econ.maxRank, pr.rank + 1)) * (0.1 + ThreadLocalRandom.current().nextDouble() * 0.15);
                            pr.add(v);
                            p.sendMessage(Component.text("JACKPOT! +" + Econ.money(v), NamedTextColor.GOLD, TextDecoration.BOLD));
                        } else {
                            double v = plugin.econ.rankCost(Math.min(plugin.econ.maxRank, pr.rank + 1)) * 0.02;
                            pr.add(v);
                            p.sendMessage(Component.text("Small win: +" + Econ.money(v) + ". Try again in 10 minutes!", NamedTextColor.GRAY));
                        }
                        w.spawnParticle(Particle.TOTEM_OF_UNDYING, p.getLocation().add(0, 1, 0), 60, 0.5, 1, 0.5, 0.3);
                    }
                    default -> {
                        return false;
                    }
                }
            }
        }
        return true;
    }

    // ---------------------------------------------------------------- building blocks

    private static double rnd(double r) {
        return (ThreadLocalRandom.current().nextDouble() * 2 - 1) * r;
    }

    private Location ahead(Player p, double d) {
        Location l = p.getLocation().add(p.getLocation().getDirection().setY(0).normalize().multiply(d));
        l.setY(Math.max(BoxPlugin.GROUND + 1, l.getY()));
        return l;
    }

    Location targetBlock(Player p, double range) {
        RayTraceResult r = p.getWorld().rayTraceBlocks(p.getEyeLocation(), p.getEyeLocation().getDirection(), range);
        if (r != null && r.getHitBlock() != null) return r.getHitBlock().getLocation().add(0.5, 1, 0.5);
        Location l = p.getEyeLocation().add(p.getEyeLocation().getDirection().multiply(range));
        l.setY(Math.max(BoxPlugin.GROUND + 1, Math.min(l.getY(), p.getLocation().getY())));
        return l;
    }

    private Location teleportSpot(Player p, double range) {
        RayTraceResult r = p.getWorld().rayTraceBlocks(p.getEyeLocation(), p.getEyeLocation().getDirection(), range);
        Location to;
        if (r != null && r.getHitBlock() != null) {
            Block b = r.getHitBlock();
            Block above = b.getRelative(0, 1, 0), above2 = b.getRelative(0, 2, 0);
            if (above.isPassable() && above2.isPassable()) to = b.getLocation().add(0.5, 1, 0.5);
            else to = r.getHitPosition().toLocation(p.getWorld()).subtract(p.getEyeLocation().getDirection().multiply(0.8));
        } else to = p.getEyeLocation().add(p.getEyeLocation().getDirection().multiply(range));
        to.setYaw(p.getLocation().getYaw());
        to.setPitch(p.getLocation().getPitch());
        if (!to.getBlock().isPassable() || !to.clone().add(0, 1, 0).getBlock().isPassable()) return null;
        if (!plugin.allowedArea(to)) return null;
        return to;
    }

    LivingEntity aim(Player p, double range) {
        RayTraceResult r = p.getWorld().rayTraceEntities(p.getEyeLocation(), p.getEyeLocation().getDirection(), range, 0.8,
                e -> e instanceof LivingEntity le && e != p && plugin.canTarget(p, le));
        return r == null ? null : (LivingEntity) r.getHitEntity();
    }

    private Player aimPlayer(Player p, double range) {
        RayTraceResult r = p.getWorld().rayTraceEntities(p.getEyeLocation(), p.getEyeLocation().getDirection(), range, 0.8,
                e -> e instanceof Player && e != p);
        return r == null ? null : (Player) r.getHitEntity();
    }

    private Player nearestPlayerWithPower(Player p, double range) {
        Player best = null;
        double bd = range * range;
        for (Player o : p.getWorld().getPlayers()) {
            if (o == p || plugin.profiles.get(o).power == null) continue;
            double d = o.getLocation().distanceSquared(p.getLocation());
            if (d < bd) {
                bd = d;
                best = o;
            }
        }
        return best;
    }

    void hurt(Player p, LivingEntity t, double amount) {
        plugin.hurt(p, t, amount);
    }

    private void hurtNoKb(Player p, LivingEntity t, double amount) {
        Vector v = t.getVelocity();
        plugin.hurt(p, t, amount);
        t.setVelocity(v);
    }

    private void heal(Player p, double hp) {
        p.setHealth(Math.min(p.getAttribute(Attribute.MAX_HEALTH).getValue(), p.getHealth() + hp));
    }

    private void push(LivingEntity t, Vector v) {
        if (t instanceof Player tp) plugin.antiCheat.exempt(tp, 3000);
        if (plugin.golem.is(t) || plugin.clones.isClone(t)) return; // the golem and clones don't fly
        t.setVelocity(v);
    }

    private void pull(LivingEntity t, Location to, double strength) {
        Vector d = to.toVector().subtract(t.getLocation().toVector());
        if (d.lengthSquared() < 0.5) return;
        push(t, d.normalize().multiply(strength).setY(Math.max(0.05, t.getVelocity().getY())));
    }

    private void root(LivingEntity t, int ticks) {
        t.addPotionEffect(new PotionEffect(PotionEffectType.SLOWNESS, ticks, 6));
        t.addPotionEffect(new PotionEffect(PotionEffectType.JUMP_BOOST, ticks, 128, false, false)); // 128+ = can't jump
        t.getWorld().spawnParticle(Particle.BLOCK, t.getLocation(), 30, 0.4, 0.2, 0.4, Material.MOSS_BLOCK.createBlockData());
    }

    private void dash(Player p, double power, Particle trail, double damage, String kind) {
        plugin.antiCheat.exempt(p, 3000);
        Vector d = p.getLocation().getDirection().setY(0).normalize().multiply(power).setY(0.25);
        p.setVelocity(d);
        p.getWorld().playSound(p.getLocation(), Sound.ENTITY_BREEZE_JUMP, 1, 1.2f);
        List<LivingEntity> hit = new ArrayList<>();
        new BukkitRunnable() {
            int t = 0;

            @Override
            public void run() {
                if (++t > 10 || !p.isOnline()) {
                    cancel();
                    return;
                }
                p.getWorld().spawnParticle(trail, p.getLocation().add(0, 0.8, 0), 8, 0.3, 0.3, 0.3, 0.02);
                if (damage <= 0) return;
                for (LivingEntity x : plugin.targets(p, p.getLocation(), 2)) {
                    if (hit.contains(x)) continue;
                    hit.add(x);
                    hurt(p, x, dmg(p, damage));
                    if (kind.contains("fire")) x.setFireTicks(60);
                    if (kind.contains("shock")) p.getWorld().spawnParticle(Particle.ELECTRIC_SPARK, x.getLocation().add(0, 1, 0), 20, 0.3, 0.5, 0.3);
                }
            }
        }.runTaskTimer(plugin, 1, 1);
    }

    private void fireball(Player p, Vector dir, double damage, String kind) {
        fireball(p, dir, p.getEyeLocation().add(dir.clone().normalize()), damage, kind);
    }

    private void fireball(Player p, Vector dir, Location from, double damage, String kind) {
        SmallFireball f = p.getWorld().spawn(from, SmallFireball.class, b -> {
            b.setShooter(p);
            b.setIsIncendiary(false);
            b.setYield(0);
            b.setDirection(dir.clone().normalize());
            b.setVelocity(dir.clone().normalize().multiply(1.4));
            b.getPersistentDataContainer().set(projKey, PersistentDataType.STRING, kind + ";" + dmg(p, damage));
        });
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (f.isValid()) f.remove();
        }, 80);
        p.getWorld().playSound(from, Sound.ENTITY_BLAZE_SHOOT, 0.8f, 1);
    }

    private void snowball(Player p, Material look, double damage, String kind) {
        Snowball b = p.launchProjectile(Snowball.class, p.getEyeLocation().getDirection().multiply(2.2));
        b.setItem(new ItemStack(look));
        b.getPersistentDataContainer().set(projKey, PersistentDataType.STRING, kind + ";" + dmg(p, damage));
        p.getWorld().playSound(p.getLocation(), Sound.ENTITY_SNOWBALL_THROW, 1, 0.6f);
    }

    /** A power projectile hit something. Returns true if it was one of ours. */
    boolean projectileHit(Projectile pr, Entity hitEntity, Location at) {
        String tag = pr.getPersistentDataContainer().get(projKey, PersistentDataType.STRING);
        if (tag == null || !(pr.getShooter() instanceof Player p)) return false;
        String[] parts = tag.split(";");
        String kind = parts[0];
        if (kind.equals("arrow")) return false; // turret arrows hurt like normal arrows
        double d = Double.parseDouble(parts[1]);
        if (kind.contains("aoe")) {
            at.getWorld().spawnParticle(Particle.EXPLOSION, at, 2);
            at.getWorld().playSound(at, Sound.ENTITY_GENERIC_EXPLODE, 0.6f, 1.3f);
            for (LivingEntity t : plugin.targets(p, at, 2.8)) {
                hurt(p, t, d);
                if (kind.contains("fire")) t.setFireTicks(60);
            }
        } else if (hitEntity instanceof LivingEntity t && t != p && plugin.canTarget(p, t)) {
            hurt(p, t, d);
            if (kind.contains("fire")) t.setFireTicks(60);
            if (kind.contains("heal")) heal(p, d / 2);
        }
        pr.remove();
        return true;
    }

    private interface TargetFx {
        void on(LivingEntity t);
    }

    private interface ZoneFx {
        void at(Location l, int tick);
    }

    private interface TickFx {
        void tick(int tick);
    }

    /** An area that lasts: every `every` ticks the targets in it get `fx`; the look runs every tick. */
    private void zone(Player p, Location at, double r, int ticks, int every, TargetFx fx, ZoneFx look) {
        new BukkitRunnable() {
            int t = 0;

            @Override
            public void run() {
                if (t++ >= ticks || !p.isOnline()) {
                    cancel();
                    return;
                }
                look.at(at, t);
                if (t % every == 0) for (LivingEntity x : plugin.targets(p, at, r)) fx.on(x);
            }
        }.runTaskTimer(plugin, 0, 1);
    }

    private void repeat(Player p, int ticks, int every, TickFx fx) {
        new BukkitRunnable() {
            int t = 0;

            @Override
            public void run() {
                if (t >= ticks || !p.isOnline()) {
                    cancel();
                    return;
                }
                if (t % every == 0) fx.tick(t);
                t++;
            }
        }.runTaskTimer(plugin, 0, 1);
    }

    private void landing(Player p, Runnable then) {
        new BukkitRunnable() {
            int t = 0;

            @Override
            public void run() {
                if (++t > 3 && (((LivingEntity) p).isOnGround() || t > 60)) {
                    cancel();
                    then.run();
                }
            }
        }.runTaskTimer(plugin, 1, 1);
    }

    private void trailFor(Player p, Particle particle, int ticks) {
        repeat(p, ticks, 2, (t) -> p.getWorld().spawnParticle(particle, p.getLocation().add(0, 0.5, 0), 4, 0.3, 0.3, 0.3, 0.01));
    }

    private void line(Player p, double range, Particle particle) {
        Location e = p.getEyeLocation();
        Vector d = e.getDirection();
        for (double i = 1; i < range; i += 0.6) p.getWorld().spawnParticle(particle, e.clone().add(d.clone().multiply(i)), 1, 0, 0, 0, 0);
    }

    private void ring(Location c, double r, Particle particle) {
        for (int i = 0; i < 36; i++) {
            double a = i * Math.PI / 18;
            c.getWorld().spawnParticle(particle, c.clone().add(Math.cos(a) * r, 0.3, Math.sin(a) * r), 2, 0, 0.1, 0, 0.01);
        }
    }

    private void spike(Location at, Material m) {
        BlockDisplay d = at.getWorld().spawn(at.clone().add(-0.3, 0, -0.3), BlockDisplay.class, b -> {
            b.setPersistent(false);
            b.setBlock(m.createBlockData());
            b.setTransformation(new Transformation(new Vector3f(), new AxisAngle4f(), new Vector3f(0.6f, 2.2f, 0.6f), new AxisAngle4f()));
        });
        at.getWorld().playSound(at, Sound.BLOCK_GLASS_BREAK, 0.6f, 1.4f);
        Bukkit.getScheduler().runTaskLater(plugin, d::remove, 30);
    }

    /** A block that's put back after a while. Only into air, never in a mine, a plot or Box 2's mines. */
    private void temp(Block b, Material m, int ticks) {
        if (!b.getType().isAir() || plugin.mines.at(b.getX(), b.getY(), b.getZ()) != null || Plots.plotAt(b.getX(), b.getZ()) >= 0) return;
        if (tempBlocks.containsKey(b)) return;
        tempBlocks.put(b, b.getBlockData());
        b.setType(m, false);
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            BlockData was = tempBlocks.remove(b);
            if (was != null && b.getType() == m) b.setBlockData(was, false);
        }, ticks);
    }

    boolean isTempBlock(Block b) {
        return tempBlocks.containsKey(b);
    }

    void restoreTempBlocks() {
        for (Map.Entry<Block, BlockData> e : tempBlocks.entrySet()) e.getKey().setBlockData(e.getValue(), false);
        tempBlocks.clear();
    }

    private void vanish(Player p, int ticks) {
        p.addPotionEffect(new PotionEffect(PotionEffectType.INVISIBILITY, ticks, 0, false, false));
        for (Player o : Bukkit.getOnlinePlayers()) if (o != p) o.hideEntity(plugin, p);
        p.getWorld().spawnParticle(Particle.LARGE_SMOKE, p.getLocation().add(0, 1, 0), 30, 0.4, 0.8, 0.4, 0.02);
        set(p, "hidden", ticks / 20.0);
        Bukkit.getScheduler().runTaskLater(plugin, () -> unvanish(p), ticks);
    }

    private void unvanish(Player p) {
        if (disguises.containsKey(p.getUniqueId())) return;
        for (Player o : Bukkit.getOnlinePlayers()) if (o != p) o.showEntity(plugin, p);
    }

    /** Hide players who are vanished or disguised from someone who just joined. */
    void hideFrom(Player joined) {
        for (Player o : Bukkit.getOnlinePlayers())
            if (o != joined && (on(o, "hidden") || disguises.containsKey(o.getUniqueId()))) joined.hideEntity(plugin, o);
    }

    private void decoy(Player p, int ticks) {
        Location at = p.getLocation();
        Mannequin m = p.getWorld().spawn(at, Mannequin.class, n -> {
            n.setPersistent(false);
            n.getPersistentDataContainer().set(plugin.tag, PersistentDataType.STRING, "decoy");
            n.setProfile(io.papermc.paper.datacomponent.item.ResolvableProfile.resolvableProfile(p.getPlayerProfile()));
            n.customName(p.name());
            n.setCustomNameVisible(true);
            n.setDescription(null);
            n.setInvulnerable(true);
        });
        Vector v = new Vector(rnd(1), 0, rnd(1)).normalize().multiply(0.25);
        new BukkitRunnable() {
            int t = 0;

            @Override
            public void run() {
                if (t++ >= ticks || !m.isValid()) {
                    cancel();
                    if (m.isValid()) {
                        m.getWorld().spawnParticle(Particle.LARGE_SMOKE, m.getLocation().add(0, 1, 0), 30, 0.3, 0.6, 0.3, 0.02);
                        for (LivingEntity x : plugin.targets(p, m.getLocation(), 2.5)) hurt(p, x, dmg(p, 3));
                        m.remove();
                    }
                    return;
                }
                Location l = m.getLocation().add(v);
                l.setY(plugin.groundAt(l));
                l.setDirection(v);
                m.teleport(l);
                if (t % 5 == 0) m.swingMainHand();
            }
        }.runTaskTimer(plugin, 1, 1);
    }

    private void wolf(Player p) {
        Wolf wolf = p.getWorld().spawn(p.getLocation().add(rnd(1.5), 0, rnd(1.5)), Wolf.class, x -> {
            x.setPersistent(false);
            x.setOwner(p);
            x.setAdult();
            x.getPersistentDataContainer().set(ownerKey, PersistentDataType.STRING, p.getUniqueId().toString());
            x.customName(Component.text(p.getName() + "'s Wolf", NamedTextColor.GREEN));
            x.getAttribute(Attribute.ATTACK_DAMAGE).setBaseValue(dmg(p, 3));
        });
        new BukkitRunnable() {
            int t = 0;

            @Override
            public void run() {
                if (t++ >= 20 || !wolf.isValid() || !p.isOnline()) {
                    cancel();
                    if (wolf.isValid()) {
                        wolf.getWorld().spawnParticle(Particle.POOF, wolf.getLocation(), 10);
                        wolf.remove();
                    }
                    return;
                }
                List<LivingEntity> ts = plugin.targets(p, wolf.getLocation(), 14);
                ts.removeIf(e -> e instanceof Wolf);
                wolf.setTarget(ts.isEmpty() ? null : ts.get(0));
            }
        }.runTaskTimer(plugin, 0, 20);
    }

    private void turret(Player p) {
        Location at = p.getLocation().getBlock().getLocation().add(0.5, 0, 0.5);
        at.add(p.getLocation().getDirection().setY(0).normalize().multiply(1.5));
        BlockDisplay d = p.getWorld().spawn(at.clone().add(-0.4, 0, -0.4), BlockDisplay.class, b -> {
            b.setPersistent(false);
            b.setBlock(Material.DISPENSER.createBlockData());
            b.setTransformation(new Transformation(new Vector3f(), new AxisAngle4f(), new Vector3f(0.8f, 0.8f, 0.8f), new AxisAngle4f()));
        });
        p.getWorld().playSound(at, Sound.BLOCK_PISTON_EXTEND, 1, 0.8f);
        new BukkitRunnable() {
            int t = 0;

            @Override
            public void run() {
                if (t++ >= 20 || !p.isOnline()) {
                    cancel();
                    d.remove();
                    return;
                }
                Location muzzle = at.clone().add(0, 0.9, 0);
                List<LivingEntity> ts = plugin.targets(p, muzzle, 15);
                if (ts.isEmpty()) return;
                LivingEntity target = ts.get(0);
                Vector dir = target.getLocation().add(0, target.getHeight() / 2, 0).toVector().subtract(muzzle.toVector()).normalize();
                Arrow a = p.getWorld().spawnArrow(muzzle.add(dir.clone().multiply(0.6)), dir, 2.6f, 0.5f);
                a.setShooter(p);
                a.setDamage(dmg(p, 1.5));
                a.setPickupStatus(AbstractArrow.PickupStatus.DISALLOWED);
                a.getPersistentDataContainer().set(projKey, PersistentDataType.STRING, "arrow;0");
                Bukkit.getScheduler().runTaskLater(plugin, () -> {
                    if (a.isValid()) a.remove();
                }, 60);
                p.getWorld().playSound(muzzle, Sound.BLOCK_DISPENSER_LAUNCH, 0.7f, 1.2f);
            }
        }.runTaskTimer(plugin, 10, 15);
    }

    private void trap(Player p, Location at, String kind, int seconds) {
        Material look = switch (kind) {
            case "mine" -> Material.STONE_PRESSURE_PLATE;
            case "pad" -> Material.SLIME_BLOCK;
            default -> Material.BLACK_CARPET;
        };
        BlockDisplay marker = at.getWorld().spawn(at.clone().add(-0.4, 0, -0.4), BlockDisplay.class, b -> {
            b.setPersistent(false);
            b.setBlock(look.createBlockData());
            b.setTransformation(new Transformation(new Vector3f(), new AxisAngle4f(),
                    new Vector3f(0.8f, kind.equals("pad") ? 0.25f : 0.8f, 0.8f), new AxisAngle4f()));
        });
        traps.add(new Trap(p.getUniqueId(), at, kind, System.currentTimeMillis() + seconds * 1000L, marker));
        at.getWorld().playSound(at, Sound.BLOCK_TRIPWIRE_ATTACH, 1, 0.8f);
    }

    private void grow(Player p, double extra, int ticks, int strength) {
        AttributeInstance a = p.getAttribute(Attribute.SCALE);
        if (a == null) return;
        a.removeModifier(scaleKey);
        a.addModifier(new AttributeModifier(scaleKey, extra, AttributeModifier.Operation.ADD_NUMBER, EquipmentSlotGroup.ANY));
        plugin.antiCheat.exempt(p, ticks * 50L + 2000);
        p.addPotionEffect(new PotionEffect(PotionEffectType.STRENGTH, ticks, strength));
        if (extra > 1) p.addPotionEffect(new PotionEffect(PotionEffectType.RESISTANCE, ticks, 2));
        else p.addPotionEffect(new PotionEffect(PotionEffectType.SLOWNESS, ticks, 0));
        p.getWorld().playSound(p.getLocation(), Sound.ENTITY_IRON_GOLEM_REPAIR, 1, 0.5f);
        set(p, "grown", ticks / 20.0);
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (!on(p, "grown")) shrink(p);
        }, ticks + 1);
    }

    private void shrink(Player p) {
        AttributeInstance a = p.getAttribute(Attribute.SCALE);
        if (a != null) a.removeModifier(scaleKey);
        plugin.antiCheat.exempt(p, 2000);
    }

    private void ghost(Player p, int ticks) {
        p.addPotionEffect(new PotionEffect(PotionEffectType.INVISIBILITY, ticks, 0, false, false));
        p.addPotionEffect(new PotionEffect(PotionEffectType.SPEED, ticks, 1, false, false));
        set(p, "untouchable", ticks / 20.0);
        plugin.antiCheat.exempt(p, ticks * 50L + 3000);
        if (p.getGameMode() == GameMode.SURVIVAL) {
            p.setAllowFlight(true);
            p.setFlying(true);
        }
        p.getWorld().spawnParticle(Particle.SOUL, p.getLocation().add(0, 1, 0), 30, 0.4, 0.8, 0.4, 0.02);
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (!p.isOnline() || on(p, "untouchable")) return;
            if (p.getGameMode() == GameMode.SURVIVAL) {
                p.setFlying(false);
                p.setAllowFlight(false);
            }
            plugin.antiCheat.exempt(p, 4000);
            p.addPotionEffect(new PotionEffect(PotionEffectType.SLOW_FALLING, 80, 0, false, false));
        }, ticks + 1);
    }

    private void shapeshift(Player p, String form) {
        unshift(p);
        EntityType type = switch (form) {
            case "wolf" -> EntityType.WOLF;
            case "golem" -> EntityType.IRON_GOLEM;
            case "spider" -> EntityType.SPIDER;
            default -> EntityType.CREEPER;
        };
        LivingEntity mob = (LivingEntity) p.getWorld().spawnEntity(p.getLocation(), type);
        mob.setPersistent(false);
        mob.setSilent(true);
        if (mob instanceof Mob m) m.setAI(false);
        mob.getPersistentDataContainer().set(ownerKey, PersistentDataType.STRING, "disguise:" + p.getUniqueId());
        mob.customName(p.name());
        mob.setCustomNameVisible(true);
        int ticks = form.equals("creeper") ? 30 : 240;
        disguises.put(p.getUniqueId(), new Disguise(mob, form, System.currentTimeMillis() + ticks * 50L));
        for (Player o : Bukkit.getOnlinePlayers()) if (o != p) o.hideEntity(plugin, p);
        p.hideEntity(plugin, mob); // you don't see (or click) your own disguise
        plugin.antiCheat.exempt(p, ticks * 50L + 2000);
        switch (form) {
            case "wolf" -> {
                p.addPotionEffect(new PotionEffect(PotionEffectType.SPEED, ticks, 1));
                p.addPotionEffect(new PotionEffect(PotionEffectType.STRENGTH, ticks, 0));
            }
            case "golem" -> {
                p.addPotionEffect(new PotionEffect(PotionEffectType.RESISTANCE, ticks, 1));
                p.addPotionEffect(new PotionEffect(PotionEffectType.STRENGTH, ticks, 1));
                p.addPotionEffect(new PotionEffect(PotionEffectType.SLOWNESS, ticks, 0));
            }
            case "spider" -> {
                p.addPotionEffect(new PotionEffect(PotionEffectType.JUMP_BOOST, ticks, 2));
                p.addPotionEffect(new PotionEffect(PotionEffectType.SPEED, ticks, 0));
                p.addPotionEffect(new PotionEffect(PotionEffectType.NIGHT_VISION, ticks, 0));
            }
            default -> p.getWorld().playSound(p.getLocation(), Sound.ENTITY_CREEPER_PRIMED, 1, 1);
        }
        p.getWorld().spawnParticle(Particle.POOF, p.getLocation().add(0, 1, 0), 30, 0.4, 0.8, 0.4, 0.05);
        p.sendActionBar(Component.text("You are a " + form + "!", NamedTextColor.DARK_GREEN));
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            Disguise d = disguises.get(p.getUniqueId());
            if (d == null || d.mob != mob) return;
            if (form.equals("creeper") && p.isOnline()) {
                p.getWorld().spawnParticle(Particle.EXPLOSION_EMITTER, p.getLocation(), 1);
                p.getWorld().playSound(p.getLocation(), Sound.ENTITY_GENERIC_EXPLODE, 1, 1);
                for (LivingEntity t : plugin.targets(p, p.getLocation(), 4.5)) {
                    hurt(p, t, dmg(p, 9));
                    push(t, t.getLocation().toVector().subtract(p.getLocation().toVector()).normalize().multiply(1.2).setY(0.6));
                }
            }
            unshift(p);
        }, ticks);
    }

    void unshift(Player p) {
        Disguise d = disguises.remove(p.getUniqueId());
        if (d == null) return;
        d.mob.remove();
        if (!on(p, "hidden")) for (Player o : Bukkit.getOnlinePlayers()) if (o != p) o.showEntity(plugin, p);
    }

    /** The player a disguise mob stands for, or null. */
    Player disguiseOwner(Entity e) {
        String s = e.getPersistentDataContainer().get(ownerKey, PersistentDataType.STRING);
        if (s == null || !s.startsWith("disguise:")) return null;
        return Bukkit.getPlayer(UUID.fromString(s.substring(9)));
    }

    /** The player who owns a summoned entity (wolf), or null. */
    Player summonOwner(Entity e) {
        String s = e.getPersistentDataContainer().get(ownerKey, PersistentDataType.STRING);
        if (s == null || s.startsWith("disguise:")) return null;
        try {
            return Bukkit.getPlayer(UUID.fromString(s));
        } catch (IllegalArgumentException ex) {
            return null;
        }
    }

    // ---------------------------------------------------------------- passives

    void applyPassive(Player p, Profile pr) {
        Power pw = Power.byId(pr.power);
        AttributeInstance hp = p.getAttribute(Attribute.MAX_HEALTH), kb = p.getAttribute(Attribute.KNOCKBACK_RESISTANCE);
        if (hp != null) hp.removeModifier(healthKey);
        if (kb != null) kb.removeModifier(kbKey);
        if (pw == Power.INFINITY && plugin.realms.tierOf(p) >= Realms.powerTier(pw.rarity) && hp != null)
            hp.addModifier(new AttributeModifier(healthKey, 10, AttributeModifier.Operation.ADD_NUMBER, EquipmentSlotGroup.ANY));
        if (pw == Power.TITAN) {
            if (hp != null) hp.addModifier(new AttributeModifier(healthKey, 4, AttributeModifier.Operation.ADD_NUMBER, EquipmentSlotGroup.ANY));
            if (kb != null) kb.addModifier(new AttributeModifier(kbKey, 0.6, AttributeModifier.Operation.ADD_NUMBER, EquipmentSlotGroup.ANY));
        }
        p.setSilent(pw == Power.PHANTOM);
        if (pw != Power.PYROMANCER) {
            PotionEffect fr = p.getPotionEffect(PotionEffectType.FIRE_RESISTANCE);
            if (fr != null && fr.isInfinite()) p.removePotionEffect(PotionEffectType.FIRE_RESISTANCE);
        }
        if (pw != Power.GRAVITY_MASTER) {
            PotionEffect jb = p.getPotionEffect(PotionEffectType.JUMP_BOOST);
            if (jb != null && jb.isInfinite()) p.removePotionEffect(PotionEffectType.JUMP_BOOST);
        }
    }

    /** Every second. */
    void secondTick() {
        long now = System.currentTimeMillis();
        for (Player p : Bukkit.getOnlinePlayers()) {
            Power pw = effective(p);
            if (pw == null) continue;
            switch (pw) {
                case PYROMANCER -> p.addPotionEffect(new PotionEffect(PotionEffectType.FIRE_RESISTANCE, PotionEffect.INFINITE_DURATION, 0, true, false));
                case GRAVITY_MASTER -> p.addPotionEffect(new PotionEffect(PotionEffectType.JUMP_BOOST, PotionEffect.INFINITE_DURATION, 0, true, false));
                case NATURE_GUARDIAN -> {
                    if (now / 1000 % 4 == 0) heal(p, 1);
                }
                case VOID_WALKER -> {
                    p.removePotionEffect(PotionEffectType.BLINDNESS);
                    p.removePotionEffect(PotionEffectType.DARKNESS);
                }
                case TIME_LORD -> {
                    ArrayDeque<Object[]> h = history.computeIfAbsent(p.getUniqueId(), k -> new ArrayDeque<>());
                    h.addLast(new Object[]{p.getLocation(), p.getHealth()});
                    while (h.size() > 5) h.removeFirst();
                }
                default -> {
                }
            }
        }
        copies.entrySet().removeIf(e -> (long) e.getValue()[1] < now);
        effects.entrySet().removeIf(e -> e.getValue() < now);
    }

    /** Every tick: disguises follow their player, traps go off, the cooldown bar while the power is held. */
    void tick(int tick) {
        for (Iterator<Map.Entry<UUID, Disguise>> it = disguises.entrySet().iterator(); it.hasNext(); ) {
            Map.Entry<UUID, Disguise> e = it.next();
            Player p = Bukkit.getPlayer(e.getKey());
            if (p == null || !e.getValue().mob.isValid() || e.getValue().until < System.currentTimeMillis() - 1000) {
                e.getValue().mob.remove();
                it.remove();
                if (p != null) for (Player o : Bukkit.getOnlinePlayers()) if (o != p) o.showEntity(plugin, p);
                continue;
            }
            Location l = p.getLocation();
            e.getValue().mob.teleport(l);
            e.getValue().mob.setRotation(l.getYaw(), 0);
        }
        if (tick % 4 == 0 && !traps.isEmpty()) {
            long now = System.currentTimeMillis();
            for (Iterator<Trap> it = traps.iterator(); it.hasNext(); ) {
                Trap t = it.next();
                Player owner = Bukkit.getPlayer(t.owner());
                if (owner == null || now > t.expires()) {
                    t.marker().remove();
                    it.remove();
                    continue;
                }
                if (t.kind().equals("pad")) {
                    for (Player p : t.at().getWorld().getPlayers())
                        if (p.getLocation().distanceSquared(t.at()) < 1.2 && p.isOnGround()) {
                            plugin.antiCheat.exempt(p, 4000);
                            p.setVelocity(p.getLocation().getDirection().setY(0).multiply(0.6).setY(1.6));
                            p.getWorld().playSound(t.at(), Sound.BLOCK_SLIME_BLOCK_FALL, 1, 1.4f);
                        }
                    continue;
                }
                if (t.kind().equals("void")) t.at().getWorld().spawnParticle(Particle.PORTAL, t.at(), 6, 0.5, 0.1, 0.5, 0.2);
                List<LivingEntity> in = plugin.targets(owner, t.at(), 1.6);
                if (in.isEmpty()) continue;
                t.marker().remove();
                it.remove();
                if (t.kind().equals("mine")) {
                    t.at().getWorld().spawnParticle(Particle.EXPLOSION_EMITTER, t.at(), 1);
                    t.at().getWorld().playSound(t.at(), Sound.ENTITY_GENERIC_EXPLODE, 1, 1);
                    for (LivingEntity x : plugin.targets(owner, t.at(), 3.2)) hurt(owner, x, dmg(owner, 7));
                } else {
                    for (LivingEntity x : in) {
                        hurt(owner, x, dmg(owner, 4));
                        x.addPotionEffect(new PotionEffect(PotionEffectType.LEVITATION, 40, 1));
                        x.addPotionEffect(new PotionEffect(PotionEffectType.BLINDNESS, 60, 0));
                        if (x instanceof Player xp) plugin.antiCheat.exempt(xp, 5000);
                    }
                    t.at().getWorld().playSound(t.at(), Sound.ENTITY_ENDERMAN_SCREAM, 1, 0.6f);
                }
            }
        }
        if (tick % 10 == 0) for (Player p : Bukkit.getOnlinePlayers()) {
            if (!plugin.isTagged(p.getInventory().getItemInMainHand(), "power")) continue;
            Power pw = effective(p);
            if (pw == null) continue;
            long[] r = ready.getOrDefault(p.getUniqueId(), new long[4]);
            long now = System.currentTimeMillis();
            Component bar = Component.empty();
            for (int i = 0; i < 4; i++) {
                if (i > 0) bar = bar.append(Component.text("  ", NamedTextColor.DARK_GRAY));
                long left = r[i] - now;
                bar = bar.append(Component.text(pw.abilities[i] + " ", left > 0 ? NamedTextColor.GRAY : pw.color))
                        .append(Component.text(left > 0 ? (int) Math.ceil(left / 1000.0) + "s" : "✔", left > 0 ? NamedTextColor.RED : NamedTextColor.GREEN));
            }
            p.sendActionBar(bar);
        }
    }

    /** `attacker` (or their summon/projectile) is about to deal `damage` to `victim`: returns the changed damage. */
    double dealing(Player attacker, LivingEntity victim, double damage) {
        Power pw = effective(attacker);
        if (pw == Power.STAR_FORGER && plugin.realms.tierOf(attacker) >= Realms.powerTier(pw.rarity)
                && (plugin.boxBosses.is(victim) || plugin.golem.is(victim) || plugin.storm.is(victim) || plugin.bosses.isBoss(victim))) damage *= 1.4;
        if (pw == Power.BERSERKER) {
            double frac = attacker.getHealth() / attacker.getAttribute(Attribute.MAX_HEALTH).getValue();
            if (frac < 0.5) damage *= 1 + (0.5 - frac) * 2;
        }
        if (pw == Power.THUNDER_GOD && ThreadLocalRandom.current().nextDouble() < 0.15) {
            damage += 2;
            victim.getWorld().spawnParticle(Particle.ELECTRIC_SPARK, victim.getLocation().add(0, 1, 0), 15, 0.3, 0.5, 0.3);
        }
        if (on(attacker, "wraith")) victim.addPotionEffect(new PotionEffect(PotionEffectType.BLINDNESS, 30, 0));
        double steal = pw == Power.VAMPIRE ? 0.15 : 0;
        if (on(attacker, "bloodmoon")) steal = 0.4;
        if (on(attacker, "bloodlust")) steal += 0.25;
        if (steal > 0) heal(attacker, damage * steal);
        return damage;
    }

    /** `victim` is about to take `damage` from `attacker` (may be null): returns the changed damage, or -1 to cancel. */
    double taking(Player victim, Entity damager, Player attacker, double damage) {
        if (on(victim, "untouchable")) return -1;
        if (damager instanceof Projectile pr && on(victim, "mirror")) {
            Vector back = pr.getVelocity().multiply(-1);
            Bukkit.getScheduler().runTask(plugin, () -> {
                if (pr.isValid()) {
                    pr.setShooter(victim);
                    pr.setVelocity(back);
                }
            });
            return -1;
        }
        if (on(victim, "rage")) damage *= 1.2;
        if (attacker != null && attacker != victim) {
            if (effective(victim) == Power.CRYOMANCER || on(victim, "frost")) {
                attacker.addPotionEffect(new PotionEffect(PotionEffectType.SLOWNESS, on(victim, "frost") ? 60 : 30, on(victim, "frost") ? 2 : 0));
                if (on(victim, "frost")) attacker.setFreezeTicks(120);
            }
            if (on(victim, "shield")) {
                plugin.hurt(victim, attacker, dmg(victim, 3));
                attacker.getWorld().spawnParticle(Particle.ELECTRIC_SPARK, attacker.getLocation().add(0, 1, 0), 20, 0.3, 0.5, 0.3);
            }
        }
        return damage;
    }

    /** A fatal hit: a Phoenix rises once every 2 minutes. True = death cancelled. */
    boolean revive(Player p) {
        if (Power.byId(plugin.profiles.get(p).power) != Power.PHOENIX) return false;
        long now = System.currentTimeMillis();
        if (phoenixReady.getOrDefault(p.getUniqueId(), 0L) > now) return false;
        phoenixReady.put(p.getUniqueId(), now + 120_000);
        p.setHealth(p.getAttribute(Attribute.MAX_HEALTH).getValue() / 2);
        p.setFireTicks(0);
        p.addPotionEffect(new PotionEffect(PotionEffectType.REGENERATION, 100, 1));
        p.addPotionEffect(new PotionEffect(PotionEffectType.FIRE_RESISTANCE, 200, 0));
        p.getWorld().spawnParticle(Particle.FLAME, p.getLocation().add(0, 1, 0), 120, 0.6, 1, 0.6, 0.15);
        p.getWorld().spawnParticle(Particle.TOTEM_OF_UNDYING, p.getLocation().add(0, 1, 0), 60, 0.5, 1, 0.5, 0.3);
        p.getWorld().playSound(p.getLocation(), Sound.ITEM_TOTEM_USE, 1, 1);
        for (LivingEntity t : plugin.targets(p, p.getLocation(), 4)) {
            hurt(p, t, 5);
            t.setFireTicks(80);
        }
        Bukkit.broadcast(Component.text("✦ " + p.getName() + " rose from the ashes!", NamedTextColor.GOLD));
        return true;
    }

    /** Mining money multiplier from powers (Luck). */
    double mineMult(Player p) {
        double m = 1;
        Power op = effective(p);
        if (op != null && op.rarity.op() && Realms.powerTier(op.rarity) <= plugin.realms.tierOf(p)) {
            if (op == Power.BLACK_HOLE) m *= 1.25;
            else if (op == Power.REALITY_WARPER) m *= 1.4;
            else if (op == Power.WORLD_EATER) m *= 2;
        }
        if (effective(p) == Power.LUCK && ThreadLocalRandom.current().nextDouble() < 0.05) m *= 5;
        if (on(p, "fortune")) m *= 2;
        return m;
    }

    /** Moved to another box: strong powers that don't work here stop, and their passives come off. */
    void boxChanged(Player p, int tier) {
        Power pw = effective(p);
        if (pw != null && pw.rarity.op() && Realms.powerTier(pw.rarity) > tier) {
            endAll(p);
            plugin.opPowers.stop(p);
        }
        applyPassive(p, plugin.profiles.get(p));
    }

    /** Clean up a player's running power effects (quit, power change). */
    void endAll(Player p) {
        unshift(p);
        shrink(p);
        copies.remove(p.getUniqueId());
        if (on(p, "hidden")) for (Player o : Bukkit.getOnlinePlayers()) if (o != p) o.showEntity(plugin, p);
        effects.keySet().removeIf(k -> k.startsWith(p.getUniqueId() + ":"));
        if (p.getGameMode() == GameMode.SURVIVAL && p.getAllowFlight()) {
            p.setFlying(false);
            p.setAllowFlight(false);
        }
    }

    void quit(Player p) {
        endAll(p);
        ready.remove(p.getUniqueId());
        history.remove(p.getUniqueId());
        traps.removeIf(t -> {
            if (!t.owner().equals(p.getUniqueId())) return false;
            t.marker().remove();
            return true;
        });
    }

    void shutdown() {
        for (Disguise d : disguises.values()) d.mob.remove();
        disguises.clear();
        for (Trap t : traps) t.marker().remove();
        traps.clear();
        restoreTempBlocks();
        for (Player p : Bukkit.getOnlinePlayers()) {
            shrink(p);
            if (p.getGameMode() == GameMode.SURVIVAL && p.getAllowFlight()) {
                p.setFlying(false);
                p.setAllowFlight(false);
            }
        }
    }
}
