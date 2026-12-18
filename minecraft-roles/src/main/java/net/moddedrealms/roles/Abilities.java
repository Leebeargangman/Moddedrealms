package net.moddedrealms.roles;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.damage.DamageSource;
import org.bukkit.damage.DamageType;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Wolf;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.util.RayTraceResult;
import org.bukkit.util.Vector;

/** The one ability each role has (right-click the item in the last hotbar slot). */
final class Abilities {

    record Mark(UUID by, long until) {
    }

    private final RolesPlugin plugin;
    final Map<UUID, Long> knuckles = new HashMap<>();
    final Map<UUID, Mark> marks = new HashMap<>();
    private final Map<UUID, List<Wolf>> goons = new HashMap<>();
    private final Map<UUID, Long> goonsUntil = new HashMap<>();

    Abilities(RolesPlugin plugin) {
        this.plugin = plugin;
    }

    void use(Player p) {
        if (!plugin.fighting(p)) {
            p.sendActionBar(Component.text("Jump into the arena first", NamedTextColor.YELLOW));
            return;
        }
        LimitedKit lk = plugin.state(p).limited;
        Role r = plugin.role(p);
        org.bukkit.Material icon = lk != null ? lk.abilityItem : r.abilityItem;
        String name = lk != null ? lk.ability : r.ability;
        if (p.hasCooldown(icon)) {
            p.sendActionBar(Component.text(name + " is ready in " + (p.getCooldown(icon) + 19) / 20 + " s", NamedTextColor.RED));
            return;
        }
        plugin.unprotect(p);
        boolean used = lk != null ? switch (lk) {
            case SANTA -> sleigh(p);
            case BOOTLEGGER -> moonshine(p);
            case PHANTOM -> vanish(p);
            case KINGPIN -> bribe(p);
        } : switch (r) {
            case MAFIA -> getaway(p);
            case THUG -> knuckles(p);
            case SMUGGLER -> smoke(p);
            case HITMAN -> mark(p);
            case ENFORCER -> shakedown(p);
            case UNDERBOSS -> goons(p);
            case GODFATHER -> offer(p);
        };
        if (used) p.setCooldown(icon, (lk != null ? lk.cooldown : r.cooldown) * 20);
    }

    // ---------------------------------------------------------------- limited kits

    private boolean sleigh(Player p) {
        p.addPotionEffect(new PotionEffect(PotionEffectType.SPEED, 120, 1, false, true, true));
        p.addPotionEffect(new PotionEffect(PotionEffectType.JUMP_BOOST, 120, 1, false, true, true));
        heal(p, 4);
        p.getWorld().playSound(p.getLocation(), Sound.BLOCK_NOTE_BLOCK_CHIME, 1, 1.2f);
        p.getWorld().playSound(p.getLocation(), Sound.BLOCK_NOTE_BLOCK_BELL, 1, 1.6f);
        p.getWorld().spawnParticle(Particle.SNOWFLAKE, p.getLocation().add(0, 1, 0), 40, 0.6, 0.8, 0.6, 0.02);
        p.sendActionBar(Component.text("Ho ho ho! Sleigh ride for 6 s", LimitedKit.SANTA.color));
        return true;
    }

    private boolean moonshine(Player p) {
        p.addPotionEffect(new PotionEffect(PotionEffectType.STRENGTH, 100, 0, false, true, true));
        p.addPotionEffect(new PotionEffect(PotionEffectType.REGENERATION, 100, 0, false, true, true));
        p.getWorld().playSound(p.getLocation(), Sound.ENTITY_GENERIC_DRINK, 1, 0.8f);
        p.sendActionBar(Component.text("Moonshine! Strength and regeneration for 5 s", LimitedKit.BOOTLEGGER.color));
        return true;
    }

    private boolean vanish(Player p) {
        Location from = p.getLocation();
        Vector dir = from.getDirection().setY(0);
        if (dir.lengthSquared() < 0.01) {
            p.sendActionBar(Component.text("Look ahead, not straight down", NamedTextColor.YELLOW));
            return false;
        }
        dir.normalize();
        Location best = null;
        for (double d = 1; d <= 8; d += 0.5) {
            Location l = from.clone().add(dir.clone().multiply(d));
            org.bukkit.block.Block feet = l.getBlock();
            if (!feet.isPassable() || !feet.getRelative(0, 1, 0).isPassable()) break;
            if (!Arena.inArena(l) || feet.getRelative(0, -1, 0).isPassable() && feet.getRelative(0, -2, 0).isPassable()) continue;
            best = l;
        }
        if (best == null) {
            p.sendActionBar(Component.text("No room to blink there", NamedTextColor.YELLOW));
            return false;
        }
        from.getWorld().spawnParticle(Particle.REVERSE_PORTAL, from.clone().add(0, 1, 0), 30, 0.3, 0.6, 0.3, 0.05);
        p.teleport(best);
        p.addPotionEffect(new PotionEffect(PotionEffectType.INVISIBILITY, 60, 0, false, false, true));
        p.getWorld().playSound(best, Sound.ENTITY_ENDERMAN_TELEPORT, 0.8f, 1.4f);
        p.sendActionBar(Component.text("Vanished!", LimitedKit.PHANTOM.color));
        return true;
    }

    private boolean bribe(Player p) {
        int n = 0;
        for (LivingEntity e : plugin.foesNear(p, 8)) {
            n++;
            if (e instanceof Player o) {
                o.addPotionEffect(new PotionEffect(PotionEffectType.WEAKNESS, 80, 1, false, true, true));
                o.sendActionBar(Component.text("The Kingpin bribed you: Weakness II", NamedTextColor.GOLD));
            } else {
                Bots.Bot b = plugin.bots.of(e);
                if (b != null) plugin.bots.weaken(b, 4);
            }
        }
        heal(p, 6);
        p.getWorld().spawnParticle(Particle.HAPPY_VILLAGER, p.getLocation().add(0, 1, 0), 30, 4, 1, 4, 0);
        p.getWorld().playSound(p.getLocation(), Sound.ENTITY_VILLAGER_TRADE, 1, 1);
        p.sendActionBar(Component.text("Bribed " + n + (n == 1 ? " foe" : " foes") + ", 6 health back", LimitedKit.KINGPIN.color));
        return true;
    }

    private static void heal(Player p, double hp) {
        var max = p.getAttribute(org.bukkit.attribute.Attribute.MAX_HEALTH);
        p.setHealth(Math.min(max == null ? 20 : max.getValue(), p.getHealth() + hp));
    }

    // ---------------------------------------------------------------- roles

    private boolean getaway(Player p) {
        p.addPotionEffect(new PotionEffect(PotionEffectType.SPEED, 100, 1, false, true, true));
        p.getWorld().playSound(p.getLocation(), Sound.ENTITY_HORSE_GALLOP, 1, 1.4f);
        p.getWorld().spawnParticle(Particle.CLOUD, p.getLocation().add(0, 0.2, 0), 12, 0.3, 0.05, 0.3, 0.05);
        p.sendActionBar(Component.text("Getaway! Speed II for 5 s", Role.MAFIA.color));
        return true;
    }

    private boolean knuckles(Player p) {
        knuckles.put(p.getUniqueId(), System.currentTimeMillis() + 6000);
        p.getWorld().playSound(p.getLocation(), Sound.BLOCK_ANVIL_LAND, 0.5f, 1.8f);
        p.sendActionBar(Component.text("Brass knuckles on: your next hit (6 s) packs a punch", Role.THUG.color));
        return true;
    }

    /** Called by the damage listener on a melee hit: extra damage and knockback once. */
    double knuckleBonus(Player p) {
        Long until = knuckles.remove(p.getUniqueId());
        return until != null && System.currentTimeMillis() < until ? 4 : 0;
    }

    private boolean smoke(Player p) {
        Location at = p.getLocation();
        at.getWorld().spawnParticle(Particle.CAMPFIRE_COSY_SMOKE, at.clone().add(0, 1, 0), 80, 2.2, 1.2, 2.2, 0.01);
        at.getWorld().spawnParticle(Particle.LARGE_SMOKE, at.clone().add(0, 1, 0), 60, 2, 1, 2, 0.02);
        at.getWorld().playSound(at, Sound.ENTITY_GENERIC_EXTINGUISH_FIRE, 1, 0.7f);
        for (LivingEntity e : plugin.foesNear(p, 5)) {
            if (e instanceof Player o) o.addPotionEffect(new PotionEffect(PotionEffectType.BLINDNESS, 60, 0, false, false, true));
            else {
                Bots.Bot b = plugin.bots.of(e);
                if (b != null) plugin.bots.blind(b, 3);
            }
        }
        p.addPotionEffect(new PotionEffect(PotionEffectType.INVISIBILITY, 60, 0, false, false, true));
        p.sendActionBar(Component.text("Smoke bomb! You're invisible for 3 s", Role.SMUGGLER.color));
        return true;
    }

    private boolean mark(Player p) {
        RayTraceResult hit = p.getWorld().rayTraceEntities(p.getEyeLocation(), p.getEyeLocation().getDirection(), 40, 0.6,
                e -> e != p && e instanceof LivingEntity le && plugin.isFoe(p, le));
        if (hit == null || !(hit.getHitEntity() instanceof LivingEntity t)) {
            p.sendActionBar(Component.text("Look straight at someone to mark them", NamedTextColor.YELLOW));
            return false;
        }
        RayTraceResult wall = p.getWorld().rayTraceBlocks(p.getEyeLocation(), p.getEyeLocation().getDirection(), p.getEyeLocation().distance(t.getEyeLocation()));
        if (wall != null && wall.getHitBlock() != null) {
            p.sendActionBar(Component.text("Something is in the way", NamedTextColor.YELLOW));
            return false;
        }
        marks.put(t.getUniqueId(), new Mark(p.getUniqueId(), System.currentTimeMillis() + 8000));
        if (t instanceof Player o) {
            o.addPotionEffect(new PotionEffect(PotionEffectType.GLOWING, 160, 0, false, false, true));
            o.sendActionBar(Component.text("A Hitman marked you!", NamedTextColor.RED));
            o.playSound(o.getLocation(), Sound.BLOCK_NOTE_BLOCK_BASS, 1, 0.5f);
        } else {
            t.setGlowing(true);
            plugin.getServer().getScheduler().runTaskLater(plugin, () -> {
                Bots.Bot b = plugin.bots.of(t);
                if (t.isValid()) t.setGlowing(b != null && b.role == Role.GODFATHER);
            }, 160);
        }
        p.playSound(p.getLocation(), Sound.ITEM_CROSSBOW_LOADING_END, 1, 0.6f);
        p.sendActionBar(Component.text("Marked " + plugin.nameOf(t) + ": +35% damage from you for 8 s", Role.HITMAN.color));
        return true;
    }

    /** Extra damage multiplier for `by` hitting `t` (the Hitman's mark). */
    double markBonus(Player by, Entity t) {
        Mark m = marks.get(t.getUniqueId());
        if (m == null) return 1;
        if (System.currentTimeMillis() > m.until()) {
            marks.remove(t.getUniqueId());
            return 1;
        }
        return m.by().equals(by.getUniqueId()) ? 1.35 : 1;
    }

    private boolean shakedown(Player p) {
        Location at = p.getLocation();
        at.getWorld().spawnParticle(Particle.EXPLOSION, at.clone().add(0, 0.3, 0), 6, 1.5, 0.2, 1.5, 0);
        at.getWorld().spawnParticle(Particle.BLOCK, at.clone().add(0, 0.2, 0), 60, 2.5, 0.1, 2.5, at.clone().add(0, -1, 0).getBlock().getBlockData());
        at.getWorld().playSound(at, Sound.ENTITY_GENERIC_EXPLODE, 0.8f, 1.3f);
        for (LivingEntity e : plugin.foesNear(p, 5)) {
            Vector v = e.getLocation().toVector().subtract(at.toVector()).setY(0);
            v = (v.lengthSquared() < 0.01 ? new Vector(1, 0, 0) : v.normalize()).multiply(1.1).setY(0.55);
            plugin.abilityHit(e, 4, p);
            if (e instanceof Player o) {
                o.setVelocity(v);
                o.addPotionEffect(new PotionEffect(PotionEffectType.SLOWNESS, 40, 1, false, true, true));
            } else {
                Bots.Bot b = plugin.bots.of(e);
                if (b != null) plugin.bots.push(b, v);
            }
        }
        return true;
    }

    private boolean goons(Player p) {
        dismiss(p.getUniqueId());
        List<Wolf> list = new ArrayList<>();
        for (int i = 0; i < 2; i++) {
            Location at = p.getLocation().add(i == 0 ? 1 : -1, 0, 0);
            Wolf w = p.getWorld().spawn(at, Wolf.class, wolf -> {
                wolf.setPersistent(false);
                wolf.setTamed(true);
                wolf.setOwner(p);
                wolf.customName(Component.text(p.getName() + "'s Goon", Role.UNDERBOSS.color));
                wolf.setCustomNameVisible(true);
                wolf.getPersistentDataContainer().set(plugin.tagKey, PersistentDataType.STRING, "goon:" + p.getUniqueId());
                var hp = wolf.getAttribute(org.bukkit.attribute.Attribute.MAX_HEALTH);
                if (hp != null) hp.setBaseValue(16);
                wolf.setHealth(16);
            });
            list.add(w);
        }
        goons.put(p.getUniqueId(), list);
        goonsUntil.put(p.getUniqueId(), System.currentTimeMillis() + 15000);
        p.getWorld().playSound(p.getLocation(), Sound.ENTITY_WOLF_GROWL, 1, 1);
        p.sendActionBar(Component.text("Your goons are here for 15 s", Role.UNDERBOSS.color));
        return true;
    }

    /** The player a goon wolf works for, or null. */
    UUID goonOwner(Entity e) {
        if (!(e instanceof Wolf)) return null;
        String tag = e.getPersistentDataContainer().get(plugin.tagKey, PersistentDataType.STRING);
        if (tag == null || !tag.startsWith("goon:")) return null;
        try {
            return UUID.fromString(tag.substring(5));
        } catch (IllegalArgumentException ex) {
            return null;
        }
    }

    void dismiss(UUID owner) {
        List<Wolf> l = goons.remove(owner);
        goonsUntil.remove(owner);
        if (l != null) for (Wolf w : l) if (w.isValid()) {
            w.getWorld().spawnParticle(Particle.POOF, w.getLocation().add(0, 0.5, 0), 8, 0.2, 0.2, 0.2, 0.02);
            w.remove();
        }
    }

    private boolean offer(Player p) {
        Location at = p.getLocation();
        at.getWorld().spawnParticle(Particle.ENCHANT, at.clone().add(0, 1, 0), 120, 5, 1, 5, 1);
        at.getWorld().playSound(at, Sound.ENTITY_EVOKER_PREPARE_SUMMON, 1, 0.8f);
        int n = 0;
        for (LivingEntity e : plugin.foesNear(p, 10)) {
            Vector v = at.toVector().subtract(e.getLocation().toVector());
            double d = v.length();
            if (d < 1.5) continue;
            v = v.normalize().multiply(Math.min(1.6, 0.35 + d * 0.13)).setY(0.35);
            n++;
            if (e instanceof Player o) {
                o.setVelocity(v);
                o.addPotionEffect(new PotionEffect(PotionEffectType.WEAKNESS, 80, 0, false, true, true));
                o.addPotionEffect(new PotionEffect(PotionEffectType.SLOWNESS, 40, 0, false, true, true));
                o.sendActionBar(Component.text("The Godfather made you an offer you can't refuse", NamedTextColor.GOLD));
                plugin.combat.tag(o.getUniqueId(), p.getUniqueId(), null);
            } else {
                Bots.Bot b = plugin.bots.of(e);
                if (b != null) plugin.bots.push(b, v);
            }
        }
        if (n == 0) {
            p.sendActionBar(Component.text("Nobody within 10 blocks", NamedTextColor.YELLOW));
            return false;
        }
        return true;
    }

    /** Every 10 ticks: goons pick targets and leave when their time is up. */
    void tick() {
        long now = System.currentTimeMillis();
        for (Iterator<Map.Entry<UUID, List<Wolf>>> it = goons.entrySet().iterator(); it.hasNext(); ) {
            Map.Entry<UUID, List<Wolf>> en = it.next();
            Player owner = plugin.getServer().getPlayer(en.getKey());
            if (owner == null || !plugin.fighting(owner) || now > goonsUntil.getOrDefault(en.getKey(), 0L)) {
                for (Wolf w : en.getValue()) if (w.isValid()) w.remove();
                goonsUntil.remove(en.getKey());
                it.remove();
                continue;
            }
            for (Wolf w : en.getValue()) {
                if (!w.isValid()) continue;
                LivingEntity t = w.getTarget();
                if (t != null && t.isValid() && plugin.isFoe(owner, t)) continue;
                LivingEntity best = null;
                double bd = 20 * 20;
                for (LivingEntity e : plugin.foesNear(owner, 20)) {
                    double d = e.getLocation().distanceSquared(w.getLocation());
                    if (d < bd) {
                        bd = d;
                        best = e;
                    }
                }
                w.setTarget(best);
                w.setAngry(best != null);
            }
        }
        marks.values().removeIf(m -> now > m.until());
        knuckles.values().removeIf(t -> now > t);
    }

    void clear() {
        for (UUID id : new ArrayList<>(goons.keySet())) dismiss(id);
        marks.clear();
        knuckles.clear();
    }

    static DamageSource source() {
        return DamageSource.builder(DamageType.THROWN).build();
    }
}
