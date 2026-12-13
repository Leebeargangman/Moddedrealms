package net.moddedrealms.box;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import net.kyori.adventure.bossbar.BossBar;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.attribute.Attribute;
import org.bukkit.block.Block;
import org.bukkit.entity.AbstractArrow;
import org.bukkit.entity.Arrow;
import org.bukkit.entity.Entity;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.EvokerFangs;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Player;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.util.Vector;

/**
 * Dungeon bosses. Each wakes when a player comes near its spot, has a boss bar and its own attacks, and drops crate
 * keys for everyone who helped (5%+ of the damage): the Brood Mother a Rare key (Epic sometimes), the Bone King an
 * Epic key (Legendary sometimes), the Lich a Legendary and an Epic key. The best fighter gets a second roll.
 */
final class Bosses {

    enum Type {
        BROOD_MOTHER("The Brood Mother", EntityType.SPIDER, 3.0, 220, 120, NamedTextColor.DARK_GREEN),
        BONE_KING("The Bone King", EntityType.WITHER_SKELETON, 2.0, 360, 160, NamedTextColor.WHITE),
        LICH("The Lich", EntityType.EVOKER, 1.8, 520, 220, NamedTextColor.DARK_PURPLE);

        final String label;
        final EntityType entity;
        final double scale, health, perPlayer;
        final NamedTextColor color;

        Type(String label, EntityType entity, double scale, double health, double perPlayer, NamedTextColor color) {
            this.label = label;
            this.entity = entity;
            this.scale = scale;
            this.health = health;
            this.perPlayer = perPlayer;
            this.color = color;
        }
    }

    static final class Spot {
        final String id;
        final Location at;
        final Type type;
        final int respawnMinutes;
        LivingEntity boss;
        BossBar bar;
        long nextAt;
        long lonelySince;
        int tick;
        double armor = 1;
        double hpMult = 1; // Rift bosses get tougher every floor
        final Map<UUID, Double> damage = new HashMap<>();

        Spot(String id, Location at, Type type, int respawnMinutes) {
            this.id = id;
            this.at = at;
            this.type = type;
            this.respawnMinutes = respawnMinutes;
        }

        boolean alive() {
            return boss != null && boss.isValid() && !boss.isDead();
        }
    }

    private final BoxPlugin plugin;
    final List<Spot> spots = new ArrayList<>();
    final NamespacedKey bossKey;

    Bosses(BoxPlugin plugin) {
        this.plugin = plugin;
        bossKey = new NamespacedKey(plugin, "boss");
    }

    Spot of(Entity e) {
        for (Spot s : spots) if (s.boss != null && s.boss.equals(e)) return s;
        return null;
    }

    boolean isBoss(Entity e) {
        return e.getPersistentDataContainer().has(bossKey);
    }

    private List<Player> near(Location l, double r) {
        List<Player> out = new ArrayList<>();
        for (Player p : l.getWorld().getPlayers())
            if ((p.getGameMode() == GameMode.SURVIVAL || p.getGameMode() == GameMode.ADVENTURE) && p.getLocation().distanceSquared(l) < r * r && !plugin.medical.isDowned(p)) out.add(p);
        return out;
    }

    /** Every second. */
    void second() {
        long now = System.currentTimeMillis();
        for (Spot s : spots) {
            if (s.at.getWorld() == null) continue;
            if (!s.alive()) {
                if (s.boss != null) s.boss = null;
                if (s.bar != null) {
                    for (Player p : Bukkit.getOnlinePlayers()) p.hideBossBar(s.bar);
                    s.bar = null;
                }
                if (now >= s.nextAt && !near(s.at, 22).isEmpty()) spawn(s);
                continue;
            }
            List<Player> close = near(s.at, 40);
            for (Player p : s.at.getWorld().getPlayers()) {
                if (p.getLocation().distanceSquared(s.boss.getLocation()) < 45 * 45) p.showBossBar(s.bar);
                else p.hideBossBar(s.bar);
            }
            if (close.isEmpty()) {
                if (s.lonelySince == 0) s.lonelySince = now;
                else if (now - s.lonelySince > 30_000) { // everyone left: it resets and waits
                    despawn(s);
                    continue;
                }
            } else s.lonelySince = 0;
            if (s.boss.getLocation().distanceSquared(s.at) > 26 * 26) s.boss.teleport(s.at);
            s.bar.progress((float) Math.max(0, Math.min(1, s.boss.getHealth() / s.boss.getAttribute(Attribute.MAX_HEALTH).getValue())));
            s.bar.name(Component.text(s.type.label + "  ", s.type.color, TextDecoration.BOLD).append(Component.text((int) Math.ceil(s.boss.getHealth() * s.armor) + " ❤", NamedTextColor.RED)));
            s.tick++;
            if (!close.isEmpty()) attack(s, close);
        }
    }

    private void spawn(Spot s) {
        int players = Math.max(1, near(s.at, 40).size());
        double hp = (s.type.health + s.type.perPlayer * (players - 1)) * s.hpMult;
        s.damage.clear();
        s.tick = 0;
        s.armor = Math.max(1, hp / 1024);
        s.boss = (LivingEntity) s.at.getWorld().spawnEntity(s.at, s.type.entity);
        s.boss.setPersistent(false);
        s.boss.setRemoveWhenFarAway(false);
        s.boss.getPersistentDataContainer().set(bossKey, PersistentDataType.STRING, s.id);
        s.boss.getAttribute(Attribute.SCALE).setBaseValue(s.type.scale);
        s.boss.getAttribute(Attribute.MAX_HEALTH).setBaseValue(Math.min(1024, hp));
        s.boss.setHealth(Math.min(1024, hp));
        if (s.boss.getAttribute(Attribute.KNOCKBACK_RESISTANCE) != null) s.boss.getAttribute(Attribute.KNOCKBACK_RESISTANCE).setBaseValue(0.8);
        if (s.boss.getAttribute(Attribute.ATTACK_DAMAGE) != null) s.boss.getAttribute(Attribute.ATTACK_DAMAGE).setBaseValue(s.boss.getAttribute(Attribute.ATTACK_DAMAGE).getBaseValue() * 2);
        s.boss.customName(Component.text(s.type.label, s.type.color, TextDecoration.BOLD));
        s.boss.setCustomNameVisible(true);
        if (s.type == Type.BONE_KING && s.boss.getEquipment() != null) {
            s.boss.getEquipment().setItem(EquipmentSlot.HAND, new ItemStack(Material.NETHERITE_SWORD));
            s.boss.getEquipment().setItem(EquipmentSlot.HEAD, new ItemStack(Material.GOLDEN_HELMET));
            s.boss.getEquipment().setItemInMainHandDropChance(0);
            s.boss.getEquipment().setHelmetDropChance(0);
        }
        s.bar = BossBar.bossBar(Component.text(s.type.label, s.type.color, TextDecoration.BOLD), 1, BossBar.Color.RED, BossBar.Overlay.NOTCHED_10);
        for (Player p : near(s.at, 45)) {
            p.showBossBar(s.bar);
            p.showTitle(net.kyori.adventure.title.Title.title(Component.text(s.type.label.toUpperCase(), s.type.color, TextDecoration.BOLD),
                    Component.text("has awoken!", NamedTextColor.RED)));
        }
        s.at.getWorld().playSound(s.at, Sound.ENTITY_WITHER_SPAWN, 1.5f, 0.8f);
        s.at.getWorld().spawnParticle(Particle.EXPLOSION_EMITTER, s.at, 2);
    }

    void despawn(Spot s) {
        if (s.boss != null) s.boss.remove();
        s.boss = null;
        if (s.bar != null) for (Player p : Bukkit.getOnlinePlayers()) p.hideBossBar(s.bar);
        s.bar = null;
        s.lonelySince = 0;
        s.damage.clear();
    }

    private Player closest(Spot s, List<Player> ps) {
        Player best = null;
        double bd = Double.MAX_VALUE;
        for (Player p : ps) {
            double d = p.getLocation().distanceSquared(s.boss.getLocation());
            if (d < bd) {
                bd = d;
                best = p;
            }
        }
        return best;
    }

    private void attack(Spot s, List<Player> close) {
        LivingEntity b = s.boss;
        Location bl = b.getLocation();
        Player target = closest(s, close);
        if (b instanceof Mob m && (m.getTarget() == null || !m.getTarget().isValid())) m.setTarget(target);
        boolean enraged = b.getHealth() < b.getAttribute(Attribute.MAX_HEALTH).getValue() / 2;
        int fast = enraged ? 1 : 0;
        switch (s.type) {
            case BROOD_MOTHER -> {
                if (s.tick % (5 - fast) == 0) { // her brood
                    for (int i = 0; i < 3; i++) plugin.dungeon.spawnMob(EntityType.CAVE_SPIDER, bl.clone().add(rnd(2), 0, rnd(2)), 2, "brood");
                    b.getWorld().playSound(bl, Sound.ENTITY_SPIDER_AMBIENT, 1.5f, 0.5f);
                }
                if (s.tick % 7 == 3) for (Player p : close) { // webs round your feet
                    if (p.getLocation().distanceSquared(bl) > 18 * 18) continue;
                    Block at = p.getLocation().getBlock();
                    if (at.getType().isAir()) {
                        at.setType(Material.COBWEB, false);
                        Bukkit.getScheduler().runTaskLater(plugin, () -> {
                            if (at.getType() == Material.COBWEB) at.setType(Material.AIR, false);
                        }, 60);
                    }
                }
                if (s.tick % 4 == 1 && target != null) { // pounce
                    Vector v = target.getLocation().toVector().subtract(bl.toVector()).normalize().multiply(1.3).setY(0.5);
                    b.setVelocity(v);
                }
            }
            case BONE_KING -> {
                List<LivingEntity> shots = new ArrayList<>(close);
                for (Clones.Clone c : plugin.clones.bodiesNear(bl, 24)) if (shots.size() < close.size() + 2) shots.add(c.body); // and clones
                if (s.tick % (4 - fast) == 0) for (LivingEntity p : shots) { // a volley of arrows
                    Location from = b.getEyeLocation();
                    Vector dir = p.getEyeLocation().toVector().subtract(from.toVector()).normalize();
                    for (int i = 0; i < 3; i++) {
                        Arrow a = b.getWorld().spawnArrow(from.clone().add(dir), dir.clone().add(new Vector(rnd(0.08), rnd(0.05), rnd(0.08))), 2.2f, 2f);
                        a.setShooter(b);
                        a.setDamage(4);
                        a.setPickupStatus(AbstractArrow.PickupStatus.DISALLOWED);
                        Bukkit.getScheduler().runTaskLater(plugin, () -> {
                            if (a.isValid()) a.remove();
                        }, 60);
                    }
                    b.getWorld().playSound(bl, Sound.ENTITY_SKELETON_SHOOT, 1.5f, 0.6f);
                }
                if (s.tick % 9 == 4) {
                    for (int i = 0; i < 3; i++) plugin.dungeon.spawnMob(EntityType.SKELETON, bl.clone().add(rnd(3), 0, rnd(3)), 3, "bones");
                    b.getWorld().playSound(bl, Sound.ENTITY_SKELETON_AMBIENT, 1.5f, 0.5f);
                }
                if (s.tick % 6 == 2) slam(s, close, 5.5, 6);
            }
            case LICH -> {
                if (s.tick % (3 - fast) == 0 && target != null) fangs(b, target);
                if (s.tick % 9 == 5) {
                    for (int i = 0; i < 2 + fast; i++) plugin.dungeon.spawnMob(EntityType.VEX, bl.clone().add(rnd(2), 2, rnd(2)), 4, "vex");
                    b.getWorld().playSound(bl, Sound.ENTITY_EVOKER_PREPARE_SUMMON, 1.5f, 0.8f);
                }
                if (s.tick % 10 == 7 && target != null) { // blink next to someone, then a frost nova
                    Location to = target.getLocation().add(rnd(4), 0, rnd(4));
                    to.setY(target.getLocation().getY());
                    if (to.getBlock().isPassable() && to.clone().add(0, 1, 0).getBlock().isPassable()) {
                        b.getWorld().spawnParticle(Particle.REVERSE_PORTAL, bl.clone().add(0, 1, 0), 60, 0.5, 1, 0.5, 0.1);
                        b.teleport(to);
                    }
                    Bukkit.getScheduler().runTaskLater(plugin, () -> {
                        if (!s.alive()) return;
                        Location c = s.boss.getLocation();
                        c.getWorld().spawnParticle(Particle.SNOWFLAKE, c.clone().add(0, 1, 0), 200, 4, 0.5, 4, 0.05);
                        c.getWorld().playSound(c, Sound.BLOCK_GLASS_BREAK, 1.5f, 0.6f);
                        for (Player p : near(c, 6.5)) {
                            p.damage(5, s.boss);
                            p.addPotionEffect(new PotionEffect(PotionEffectType.SLOWNESS, 80, 2));
                            p.setFreezeTicks(140);
                        }
                        plugin.clones.splash(c, 6.5, 5, s.boss, null);
                    }, 15);
                }
            }
        }
    }

    private void slam(Spot s, List<Player> close, double r, double dmg) {
        Location c = s.boss.getLocation();
        boolean any = false;
        for (Player p : close) {
            if (p.getLocation().distanceSquared(c) > r * r) continue;
            any = true;
            p.damage(dmg, s.boss);
            plugin.antiCheat.exempt(p, 3000);
            p.setVelocity(p.getLocation().toVector().subtract(c.toVector()).setY(0).normalize().multiply(1.0).setY(0.55));
        }
        if (plugin.clones.splash(c, r, dmg, s.boss, null)) any = true;
        if (any) {
            c.getWorld().spawnParticle(Particle.BLOCK, c, 80, 2.5, 0.2, 2.5, Material.BONE_BLOCK.createBlockData());
            c.getWorld().playSound(c, Sound.ENTITY_GENERIC_EXPLODE, 1, 0.6f);
        }
    }

    private void fangs(LivingEntity b, Player target) {
        Location from = b.getLocation();
        Vector dir = target.getLocation().toVector().subtract(from.toVector()).setY(0);
        double len = Math.min(16, dir.length());
        if (len < 0.5) return;
        dir.normalize();
        for (int i = 1; i <= (int) len + 2; i++) {
            Location at = from.clone().add(dir.clone().multiply(i * 1.1));
            at.setY(Math.floor(target.getLocation().getY()));
            int delay = i;
            Bukkit.getScheduler().runTaskLater(plugin, () -> at.getWorld().spawn(at, EvokerFangs.class, f -> f.setOwner(b)), delay);
        }
        b.getWorld().playSound(from, Sound.ENTITY_EVOKER_CAST_SPELL, 1.5f, 0.8f);
    }

    private static double rnd(double r) {
        return (ThreadLocalRandom.current().nextDouble() * 2 - 1) * r;
    }

    /** A player (or their bullet, power, clone...) hurt a boss. */
    void hit(Entity e, Player by, double amount) {
        Spot s = of(e);
        if (s == null || by == null) return;
        s.damage.merge(by.getUniqueId(), amount, Double::sum);
    }

    double armor(Entity e) {
        Spot s = of(e);
        return s == null ? 1 : s.armor;
    }

    void died(EntityDeathEvent e) {
        Spot s = of(e.getEntity());
        if (s == null) return;
        e.getDrops().clear();
        e.setDroppedExp(0);
        if (s.bar != null) for (Player p : Bukkit.getOnlinePlayers()) p.hideBossBar(s.bar);
        s.bar = null;
        s.boss = null;
        s.nextAt = System.currentTimeMillis() + s.respawnMinutes * 60_000L;
        double total = 0;
        for (double d : s.damage.values()) total += d;
        if (total <= 0) return;
        List<Map.Entry<UUID, Double>> order = new ArrayList<>(s.damage.entrySet());
        order.sort((a, b) -> Double.compare(b.getValue(), a.getValue()));
        Location at = e.getEntity().getLocation();
        Bukkit.broadcast(Component.text("☠ " + s.type.label + " has fallen! ", s.type.color, TextDecoration.BOLD)
                .append(Component.text("Back in " + s.respawnMinutes + " minutes.", NamedTextColor.GRAY)));
        ThreadLocalRandom r = ThreadLocalRandom.current();
        boolean first = true;
        for (Map.Entry<UUID, Double> en : order) {
            Player p = Bukkit.getPlayer(en.getKey());
            double share = en.getValue() / total;
            if (p == null || (share < 0.05 && !first)) {
                first = false;
                continue;
            }
            Profile pr = plugin.profiles.get(p);
            double pay = plugin.econ.rankCost(Math.min(plugin.econ.maxRank, pr.rank + 1)) * switch (s.type) {
                case BROOD_MOTHER -> 0.3;
                case BONE_KING -> 0.6;
                case LICH -> 1.0;
            } * (0.5 + share);
            pr.add(pay);
            int rolls = first ? 2 : 1;
            List<String> got = new ArrayList<>();
            for (int i = 0; i < rolls; i++) {
                switch (s.type) {
                    case BROOD_MOTHER -> {
                        give(p, at, Power.Rarity.RARE, got);
                        if (r.nextDouble() < 0.3) give(p, at, Power.Rarity.EPIC, got);
                    }
                    case BONE_KING -> {
                        give(p, at, Power.Rarity.EPIC, got);
                        if (r.nextDouble() < 0.15) give(p, at, Power.Rarity.LEGENDARY, got);
                    }
                    case LICH -> {
                        give(p, at, Power.Rarity.LEGENDARY, got);
                        if (i == 0) give(p, at, Power.Rarity.EPIC, got);
                    }
                }
            }
            plugin.dungeon.drop(p, at, plugin.medical.item(Medical.Kind.MEDKIT, 1), null);
            p.sendMessage(Component.text("You did " + Math.round(share * 100) + "% of the damage: +" + Econ.money(pay) + ", " + String.join(", ", got)
                    + " and a Surgical Kit", NamedTextColor.GREEN));
            p.playSound(p.getLocation(), Sound.UI_TOAST_CHALLENGE_COMPLETE, 0.8f, 1);
            if (first) plugin.cosmetics.killEffect(p, at);
            first = false;
        }
        s.damage.clear();
    }

    private void give(Player p, Location at, Power.Rarity rarity, List<String> got) {
        plugin.dungeon.drop(p, at, plugin.crates.key(rarity, 1), null);
        got.add((rarity == Power.Rarity.EPIC ? "an " : "a ") + rarity.label + " Key");
    }

    void shutdown() {
        for (Spot s : spots) despawn(s);
    }
}
