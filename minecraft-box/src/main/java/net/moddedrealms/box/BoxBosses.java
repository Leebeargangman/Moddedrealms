package net.moddedrealms.box;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import net.kyori.adventure.bossbar.BossBar;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.title.Title;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
import org.bukkit.damage.DamageSource;
import org.bukkit.damage.DamageType;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Mannequin;
import org.bukkit.entity.Player;
import org.bukkit.event.entity.EntityDamageEvent.DamageCause;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.LeatherArmorMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.util.Vector;

/**
 * Every box from Frostpeak up has its own boss in its arena, waking every few minutes while players are in that box.
 * The bigger the box, the bigger the boss: more health, harder hits, more attacks and faster ones. Everyone in the
 * box can join in (clones and bots too); the rewards go by share of the damage, scaled to your rank, with crate keys
 * and, in the big boxes, Cosmic, Godly and Omega Orbs. A boss nobody beats leaves after a few minutes.
 *
 * <p>Bosses are giant mannequins (Box runs on Peaceful, which would remove real monsters) with their own health, so
 * any amount of it works. Each attack is telegraphed: red marks, a ring to jump over, a line before a beam.
 */
final class BoxBosses {

    static final class Boss {
        final Realms.Realm realm;
        final String name;
        final TextColor color;
        final String[] attacks;
        final Particle fx;
        Mannequin body;
        double hp, max;
        long nextAt, spawnedAt;
        final Map<UUID, Double> damage = new HashMap<>();
        BossBar bar;
        int tick, cooldown, frozenUntil, busy;
        Vector dash;
        int dashTicks;
        final Set<UUID> dashHit = new HashSet<>();

        Boss(Realms.Realm realm, String name, TextColor color, String[] attacks, Particle fx) {
            this.realm = realm;
            this.name = name;
            this.color = color;
            this.attacks = attacks;
            this.fx = fx;
        }

        boolean alive() {
            return body != null && body.isValid() && hp > 0;
        }
    }

    private final BoxPlugin plugin;
    private final Map<Integer, Boss> bosses = new HashMap<>();
    private int ticks;

    BoxBosses(BoxPlugin plugin) {
        this.plugin = plugin;
        for (Realms.Realm r : plugin.realms.all) {
            if (r.tier < 2) continue;
            Boss b = r.def == null ? new Boss(r, "Frost Giant", NamedTextColor.AQUA, new String[]{"SLAM", "SPIKES", "RING"}, Particle.SNOWFLAKE)
                    : new Boss(r, r.def.bossName(), r.def.color(), r.def.attacks(), r.def.fx());
            bosses.put(r.tier, b);
        }
    }

    private int every() {
        return Math.max(2, plugin.getConfig().getInt("boxes.boss-every-minutes", 8));
    }

    String bossName(Realms.Realm r) {
        Boss b = bosses.get(r.tier);
        return b == null ? "-" : b.name;
    }

    boolean is(Entity e) {
        if (!(e instanceof Mannequin)) return false;
        String id = e.getPersistentDataContainer().get(plugin.tag, PersistentDataType.STRING);
        return id != null && id.startsWith("bboss");
    }

    private Boss of(Entity e) {
        for (Boss b : bosses.values()) if (b.body != null && b.body.equals(e)) return b;
        return null;
    }

    /** The living boss of this box, or null. */
    LivingEntity alive(Realms.Realm r) {
        Boss b = bosses.get(r.tier);
        return b != null && b.alive() ? b.body : null;
    }

    Component label(Realms.Realm r) {
        Boss b = bosses.get(r.tier);
        if (b == null) return Component.empty();
        Component head = Component.text("BOSS ARENA", NamedTextColor.RED, TextDecoration.BOLD).appendNewline().append(Component.text(b.name, b.color, TextDecoration.BOLD));
        if (b.alive()) return head.appendNewline().append(Component.text("AWAKE! " + (int) Math.ceil(100 * b.hp / b.max) + "% health", NamedTextColor.RED));
        long s = Math.max(0, (b.nextAt - System.currentTimeMillis()) / 1000);
        return head.appendNewline().append(Component.text("Wakes in " + s / 60 + ":" + String.format("%02d", s % 60), NamedTextColor.YELLOW));
    }

    String sidebar(Realms.Realm r) {
        Boss b = bosses.get(r.tier);
        if (b == null) return "-";
        if (b.alive()) return "AWAKE!";
        long s = Math.max(0, (b.nextAt - System.currentTimeMillis()) / 1000);
        return s / 60 + ":" + String.format("%02d", s % 60);
    }

    // ---------------------------------------------------------------- waking up and leaving

    void second() {
        long now = System.currentTimeMillis();
        for (Boss b : bosses.values()) {
            Realms.Realm r = b.realm;
            if (!r.active || r.arena == null) continue;
            if (b.nextAt == 0) b.nextAt = now + every() * 30_000L; // the first one after half the wait
            if (!b.alive()) {
                if (b.body != null) gone(b);
                if (now >= b.nextAt && r.playersIn > 0) spawn(b);
                continue;
            }
            b.bar.progress((float) Math.max(0, Math.min(1, b.hp / b.max)));
            if (now - b.spawnedAt > plugin.getConfig().getInt("boxes.boss-stays-minutes", 6) * 60_000L) {
                for (Player p : plugin.realms.players(r))
                    p.sendMessage(Component.text("The " + b.name + " got away! Back in " + every() + " minutes.", b.color));
                gone(b);
                b.nextAt = now + every() * 60_000L;
            }
        }
    }

    void spawnNow(Realms.Realm r) {
        Boss b = bosses.get(r.tier);
        if (b == null || b.alive()) return;
        spawn(b);
    }

    private void spawn(Boss b) {
        Realms.Realm r = b.realm;
        int tier = r.tier, players = Math.max(1, r.playersIn);
        double base = plugin.getConfig().getDouble("boxes.boss-health-base", 5000), per = plugin.getConfig().getDouble("boxes.boss-health-per-box", 2700);
        b.max = (base + per * (tier - 2)) * (1 + plugin.getConfig().getDouble("boxes.boss-health-per-player", 0.6) * (players - 1));
        b.hp = b.max;
        b.damage.clear();
        b.spawnedAt = System.currentTimeMillis();
        b.cooldown = 60;
        b.busy = 0;
        b.dashTicks = 0;
        Location at = r.arena.clone();
        at.setY(plugin.groundAt(at));
        double scale = 2.6 + tier * 0.12;
        Realms.Def d = r.def;
        Color armor = d == null ? Color.fromRGB(0xA5E3FF) : d.armor();
        Material head = d == null ? Material.PACKED_ICE : d.bossHead();
        b.body = plugin.world.spawn(at, Mannequin.class, m -> {
            m.setPersistent(false);
            m.getPersistentDataContainer().set(plugin.tag, PersistentDataType.STRING, "bboss" + tier);
            m.setProfile(Spawn.profile(b.name.replace(" ", "").replace("'", ""), tier % 2 == 0 ? "steve" : "kai"));
            m.customName(Component.text(b.name, b.color, TextDecoration.BOLD));
            m.setCustomNameVisible(true);
            m.setDescription(null);
            m.setInvulnerable(false);
            m.setImmovable(true);
            m.setGravity(false);
            m.setSilent(true);
            m.getAttribute(Attribute.SCALE).setBaseValue(scale);
            m.getAttribute(Attribute.MAX_HEALTH).setBaseValue(1024);
            m.setHealth(1024);
            m.getEquipment().setItem(EquipmentSlot.HEAD, new ItemStack(head));
            m.getEquipment().setItem(EquipmentSlot.CHEST, leather(Material.LEATHER_CHESTPLATE, armor));
            m.getEquipment().setItem(EquipmentSlot.LEGS, leather(Material.LEATHER_LEGGINGS, armor));
            m.getEquipment().setItem(EquipmentSlot.FEET, leather(Material.LEATHER_BOOTS, armor));
            m.getEquipment().setItem(EquipmentSlot.HAND, new ItemStack(tier >= 12 ? Material.NETHERITE_AXE : tier >= 7 ? Material.DIAMOND_AXE : Material.IRON_AXE));
            m.getEquipment().setItem(EquipmentSlot.OFF_HAND, new ItemStack(tier >= 10 ? Material.MACE : Material.SHIELD));
        });
        b.bar = BossBar.bossBar(Component.text(b.name + " • Box " + tier, b.color, TextDecoration.BOLD), 1, BossBar.Color.RED, BossBar.Overlay.NOTCHED_10);
        World w = plugin.world;
        w.spawnParticle(Particle.EXPLOSION_EMITTER, at, 3, 1, 1, 1);
        w.spawnParticle(b.fx, at.clone().add(0, 2, 0), 200, 2, 3, 2, 0.1);
        for (Player p : plugin.realms.players(r)) {
            p.showBossBar(b.bar);
            p.showTitle(Title.title(Component.text(b.name.toUpperCase(), b.color, TextDecoration.BOLD), Component.text("has woken in the arena!", NamedTextColor.RED)));
            p.playSound(p.getLocation(), Sound.ENTITY_WITHER_SPAWN, 0.6f, 0.7f + tier * 0.02f);
            p.sendMessage(Component.text("⚔ The " + b.name + " is awake in the arena! Fight it together for money, keys" + (tier >= 5 ? " and orbs" : "") + ".", b.color));
        }
    }

    private static ItemStack leather(Material m, Color c) {
        ItemStack it = new ItemStack(m);
        it.editMeta(LeatherArmorMeta.class, x -> x.setColor(c));
        return it;
    }

    /** Remove the body (beaten, escaped, or the box went to sleep). */
    private void gone(Boss b) {
        if (b.body != null) b.body.remove();
        b.body = null;
        if (b.bar != null) for (Player p : Bukkit.getOnlinePlayers()) p.hideBossBar(b.bar);
    }

    void sleep(Realms.Realm r) {
        Boss b = bosses.get(r.tier);
        if (b == null || b.body == null) return;
        gone(b);
        b.nextAt = System.currentTimeMillis() + every() * 30_000L;
    }

    void shutdown() {
        for (Boss b : bosses.values()) gone(b);
    }

    /** A player came into a box: its boss bar if the boss is up, and no other. */
    void showBar(Player p, Realms.Realm r) {
        for (Boss b : bosses.values()) {
            if (b.bar == null) continue;
            if (b.realm == r && b.alive()) p.showBossBar(b.bar);
            else p.hideBossBar(b.bar);
        }
    }

    // ---------------------------------------------------------------- getting hit

    /** A player (or their power, gun, clone) hit a boss. */
    void hit(Entity e, Player by, double amount) {
        Boss b = of(e);
        if (b == null || !b.alive() || amount <= 0) return;
        b.damage.merge(by.getUniqueId(), amount, Double::sum);
        hurt(b, amount);
        if (b.hp <= 0) defeated(b);
    }

    /** A bot hit it. */
    void botHit(Entity e, double amount) {
        Boss b = of(e);
        if (b == null || !b.alive()) return;
        hurt(b, amount);
        if (b.hp <= 0) defeated(b);
    }

    private void hurt(Boss b, double amount) {
        b.hp -= amount;
        b.body.playHurtAnimation(0);
        if (ThreadLocalRandom.current().nextInt(3) == 0) b.body.getWorld().playSound(b.body.getLocation(), Sound.ENTITY_IRON_GOLEM_HURT, 0.8f, 0.6f);
        b.body.getWorld().spawnParticle(Particle.DAMAGE_INDICATOR, b.body.getLocation().add(0, 3, 0), 2, 0.5, 0.5, 0.5, 0.1);
    }

    void freeze(Entity e, int ticksFor) {
        Boss b = of(e);
        if (b != null) b.frozenUntil = ticks + ticksFor;
    }

    private void defeated(Boss b) {
        Realms.Realm r = b.realm;
        Location at = b.body.getLocation();
        World w = at.getWorld();
        w.spawnParticle(Particle.EXPLOSION_EMITTER, at, 4, 1.5, 1.5, 1.5);
        w.spawnParticle(Particle.TOTEM_OF_UNDYING, at.clone().add(0, 2, 0), 300, 2, 3, 2, 0.5);
        w.playSound(at, Sound.UI_TOAST_CHALLENGE_COMPLETE, 2, 1);
        double total = 0;
        for (double v : b.damage.values()) total += v;
        List<Map.Entry<UUID, Double>> order = new ArrayList<>(b.damage.entrySet());
        order.sort(Map.Entry.<UUID, Double>comparingByValue().reversed());
        int place = 0;
        for (Map.Entry<UUID, Double> en : order) {
            place++;
            Player p = Bukkit.getPlayer(en.getKey());
            Profile pr = plugin.profiles.get(en.getKey());
            if (pr == null) continue;
            double share = total <= 0 ? 0 : en.getValue() / total;
            if (share < 0.03 && place > 3) continue;
            pr.boxBossKills++;
            double pay = plugin.econ.rankCost(Math.min(plugin.econ.maxRank, pr.rank + 1)) * (0.15 + 0.6 * share) * (1 + 0.04 * r.tier);
            pr.add(pay);
            List<String> got = new ArrayList<>();
            got.add(Econ.money(pay));
            ThreadLocalRandom rnd = ThreadLocalRandom.current();
            Power.Rarity key = r.tier >= 13 ? Power.Rarity.LEGENDARY : r.tier >= 7 ? Power.Rarity.EPIC : Power.Rarity.RARE;
            if (p != null) {
                p.getInventory().addItem(plugin.crates.key(key, place == 1 ? 2 : 1));
                got.add((place == 1 ? "2 " : "a ") + key.label + " Key" + (place == 1 ? "s" : ""));
            }
            if (place <= 3 || rnd.nextDouble() < 0.3) {
                pr.orbs++;
                got.add("a Power Orb");
            }
            Power.Rarity op = r.tier >= 15 ? Power.Rarity.OMEGA : r.tier >= 10 ? Power.Rarity.GODLY : r.tier >= 5 ? Power.Rarity.COSMIC : null;
            if (op != null && (place == 1 || rnd.nextDouble() < 0.15 + share)) {
                pr.addOpOrb(op, 1);
                got.add("an " + op.label + " Orb");
            }
            if (p != null) {
                p.sendMessage(Component.text("✔ The " + b.name + " is beaten! You did " + Math.round(share * 100) + "% (#" + place + "): ", b.color)
                        .append(Component.text(String.join(", ", got), NamedTextColor.GREEN)));
                p.playSound(p.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, 1, 1);
            }
        }
        for (Player p : plugin.realms.players(r))
            p.showTitle(Title.title(Component.text("VICTORY!", NamedTextColor.GOLD, TextDecoration.BOLD), Component.text("The " + b.name + " is beaten", b.color)));
        if (!order.isEmpty()) {
            Player top = Bukkit.getPlayer(order.get(0).getKey());
            if (top != null) Bukkit.broadcast(Component.text(top.getName() + " led the fight that beat the " + b.name + " in " + r.name + "!", b.color));
        }
        b.hp = 0;
        gone(b);
        b.nextAt = System.currentTimeMillis() + every() * 60_000L;
    }

    // ---------------------------------------------------------------- fighting

    void tick() {
        ticks++;
        for (Boss b : bosses.values()) {
            if (!b.alive()) continue;
            try {
                step(b);
            } catch (RuntimeException e) {
                plugin.getLogger().warning("Box boss " + b.name + ": " + e);
            }
        }
    }

    /** Players, clones and bots in this box the boss can go for, nearest first. */
    private List<LivingEntity> foes(Boss b, double range) {
        List<LivingEntity> out = new ArrayList<>();
        Location c = b.body.getLocation();
        for (Entity e : c.getWorld().getNearbyEntities(c, range, 12, range)) {
            if (e instanceof Player p) {
                if (p.getGameMode() == GameMode.SURVIVAL && !b.realm.inPlaza(p.getLocation()) && plugin.realms.tierOf(p) == b.realm.tier) out.add(p);
            } else if (plugin.clones.isClone(e) || plugin.bots.is(e)) out.add((LivingEntity) e);
        }
        out.sort(Comparator.comparingDouble(e -> e.getLocation().distanceSquared(c)));
        return out;
    }

    private void step(Boss b) {
        b.tick++;
        Mannequin body = b.body;
        Location at = body.getLocation();
        if (ticks < b.frozenUntil) {
            if (b.tick % 10 == 0) at.getWorld().spawnParticle(Particle.SNOWFLAKE, at.clone().add(0, 2, 0), 20, 1, 2, 1, 0.01);
            return;
        }
        double leash = b.realm.arenaR + 10;
        List<LivingEntity> foes = foes(b, leash + 14);
        if (b.dashTicks > 0) { // charging
            b.dashTicks--;
            Location next = at.clone().add(b.dash);
            if (next.distance(b.realm.arena) > leash) b.dashTicks = 0;
            else {
                next.setY(plugin.groundAt(next));
                body.teleport(next);
                at.getWorld().spawnParticle(b.fx, next.clone().add(0, 1, 0), 10, 0.8, 0.8, 0.8, 0.05);
                for (LivingEntity e : foes)
                    if (e.getLocation().distanceSquared(next) < 3.2 * 3.2 && b.dashHit.add(e.getUniqueId())) {
                        strike(b, e, power(b) * 1.3);
                        if (e instanceof Player p) knock(p, b.dash.clone().normalize().multiply(1.4).setY(0.6));
                    }
            }
            return;
        }
        LivingEntity target = foes.isEmpty() ? null : foes.get(0);
        // walk towards the nearest foe, within the arena (plus a bit)
        if (target != null && b.busy <= 0) {
            Vector d = target.getLocation().toVector().subtract(at.toVector()).setY(0);
            double dist = d.length();
            Location next = at.clone();
            if (dist > 3.5) {
                double speed = 0.12 + b.realm.tier * 0.006;
                next.add(d.normalize().multiply(speed));
                if (next.distance(b.realm.arena) > leash) next = at.clone();
            }
            next.setDirection(target.getLocation().toVector().subtract(at.toVector()).setY(0));
            next.setY(plugin.groundAt(next));
            body.teleport(next);
            if (dist < 4.5 && b.tick % 20 == 0) { // a plain swing
                body.swingMainHand();
                strike(b, target, power(b) * 0.7);
            }
        } else if (target == null && at.distance(b.realm.arena) > 2) {
            Location next = at.clone().add(b.realm.arena.toVector().subtract(at.toVector()).setY(0).normalize().multiply(0.15));
            next.setY(plugin.groundAt(next));
            body.teleport(next);
        }
        if (b.busy > 0) b.busy--;
        if (--b.cooldown > 0 || target == null) return;
        boolean enraged = b.hp < b.max / 2;
        int base = Math.max(40, 110 - b.realm.tier * 4);
        b.cooldown = (int) (base * (enraged ? 0.7 : 1));
        String attack = b.attacks[ThreadLocalRandom.current().nextInt(b.attacks.length)];
        attack(b, attack, target, foes);
        if (enraged && b.realm.tier >= 8 && ThreadLocalRandom.current().nextInt(3) == 0) // the big ones double up when hurt
            attack(b, b.attacks[ThreadLocalRandom.current().nextInt(b.attacks.length)], target, foes);
    }

    /** How hard this boss hits (half-hearts) before armour. */
    private double power(Boss b) {
        return Math.min(6, 2 + b.realm.tier * 0.25);
    }

    private void attack(Boss b, String kind, LivingEntity target, List<LivingEntity> foes) {
        Mannequin body = b.body;
        World w = body.getWorld();
        Location at = body.getLocation();
        double pw = power(b);
        switch (kind) {
            case "SLAM" -> {
                b.busy = 25;
                double r = 5 + b.realm.tier * 0.15;
                warnRing(b, at, r, 20);
                later(b, 20, () -> {
                    Location c = b.body.getLocation();
                    w.spawnParticle(Particle.EXPLOSION, c, 6, r / 2, 0.2, r / 2);
                    w.playSound(c, Sound.ENTITY_GENERIC_EXPLODE, 1, 0.6f);
                    for (LivingEntity e : foes(b, r)) if (flat(e.getLocation(), c) < r) {
                        strike(b, e, pw * 1.4);
                        if (e instanceof Player p) knock(p, new Vector(0, 0.9, 0));
                    }
                });
            }
            case "METEORS", "SPIKES", "SHOCK" -> {
                List<Location> marks = new ArrayList<>();
                int n = Math.min(foes.size(), 3 + b.realm.tier / 3);
                for (int i = 0; i < n; i++) marks.add(foes.get(i).getLocation().clone());
                for (int i = 0; i < b.realm.tier / 4; i++) marks.add(at.clone().add(rnd(10), 0, rnd(10)));
                double r = kind.equals("SPIKES") ? 1.6 : 2.6;
                for (Location m : marks) m.setY(plugin.groundAt(m));
                repeat(b, 25, 3, t -> {
                    for (Location m : marks) w.spawnParticle(Particle.DUST, m.clone().add(0, 0.1, 0), 12, r * 0.5, 0, r * 0.5, new Particle.DustOptions(Color.RED, 1.6f));
                });
                later(b, 28, () -> {
                    for (Location m : marks) {
                        if (kind.equals("SHOCK")) w.strikeLightningEffect(m);
                        else if (kind.equals("SPIKES")) w.spawnParticle(Particle.BLOCK, m.clone().add(0, 0.8, 0), 40, 0.4, 0.8, 0.4, Material.PACKED_ICE.createBlockData());
                        else {
                            w.spawnParticle(Particle.EXPLOSION, m, 2, 0.5, 0.2, 0.5);
                            w.spawnParticle(b.fx, m.clone().add(0, 0.5, 0), 30, 1, 0.5, 1, 0.05);
                        }
                        w.playSound(m, kind.equals("SPIKES") ? Sound.BLOCK_POINTED_DRIPSTONE_LAND : Sound.ENTITY_GENERIC_EXPLODE, 0.8f, 1.1f);
                        for (LivingEntity e : foes(b, 40)) if (e.getLocation().distanceSquared(m) < r * r) strike(b, e, pw * 1.2);
                    }
                });
            }
            case "RING", "WAVE" -> {
                Location c = at.clone();
                Set<UUID> hit = new HashSet<>();
                double max = 14 + b.realm.tier * 0.3;
                w.playSound(c, Sound.ENTITY_WARDEN_ATTACK_IMPACT, 1, 0.6f);
                repeat(b, (int) (max * 2), 1, t -> {
                    double r = 1 + t * 0.5;
                    for (int i = 0; i < 40; i++) {
                        double a = i * Math.PI / 20;
                        w.spawnParticle(kind.equals("WAVE") ? Particle.SPLASH : b.fx, c.clone().add(Math.cos(a) * r, 0.3, Math.sin(a) * r), 1, 0, 0, 0, 0);
                    }
                    for (LivingEntity e : foes(b, max + 2)) {
                        double d = flat(e.getLocation(), c);
                        boolean low = e.getLocation().getY() - plugin.groundAt(e.getLocation()) < 0.6; // jump over it!
                        if (Math.abs(d - r) < 0.9 && low && hit.add(e.getUniqueId())) {
                            strike(b, e, pw);
                            if (e instanceof Player p) knock(p, e.getLocation().toVector().subtract(c.toVector()).setY(0).normalize().multiply(kind.equals("WAVE") ? 1.6 : 0.8).setY(0.4));
                        }
                    }
                });
            }
            case "CHARGE" -> {
                Location to = target.getLocation();
                b.busy = 20;
                w.playSound(at, Sound.ENTITY_RAVAGER_ROAR, 1, 0.8f);
                repeat(b, 15, 3, t -> w.spawnParticle(Particle.ANGRY_VILLAGER, b.body.getLocation().add(0, 3, 0), 3, 0.5, 0.5, 0.5));
                later(b, 15, () -> {
                    Vector d = to.toVector().subtract(b.body.getLocation().toVector()).setY(0);
                    if (d.lengthSquared() < 0.1) return;
                    b.dash = d.normalize().multiply(1.1 + b.realm.tier * 0.02);
                    b.dashTicks = 14;
                    b.dashHit.clear();
                });
            }
            case "BEAM" -> {
                b.busy = 40;
                Location from = at.clone().add(0, 2.5, 0);
                Vector dir = target.getLocation().add(0, 1, 0).toVector().subtract(from.toVector()).normalize();
                repeat(b, 20, 2, t -> line(from, dir, 24, Particle.DUST, new Particle.DustOptions(Color.RED, 0.8f)));
                later(b, 20, () -> {
                    w.playSound(from, Sound.ENTITY_WARDEN_SONIC_BOOM, 1, 0.9f);
                    Set<UUID> hit = new HashSet<>();
                    repeat(b, 10, 2, t -> {
                        line(from, dir, 24, Particle.SONIC_BOOM, null);
                        for (LivingEntity e : foes(b, 26)) {
                            Vector ap = e.getLocation().add(0, 1, 0).toVector().subtract(from.toVector());
                            double along = ap.dot(dir);
                            if (along < 0 || along > 24) continue;
                            if (ap.subtract(dir.clone().multiply(along)).length() < 1.6 && hit.add(e.getUniqueId())) strike(b, e, pw * 1.5);
                        }
                    });
                });
            }
            case "PULL" -> {
                b.busy = 30;
                w.playSound(at, Sound.BLOCK_PORTAL_TRIGGER, 0.7f, 1.5f);
                repeat(b, 20, 2, t -> {
                    for (LivingEntity e : foes(b, 14)) if (e instanceof Player p) {
                        Vector d = b.body.getLocation().toVector().subtract(p.getLocation().toVector()).setY(0);
                        if (d.lengthSquared() > 4) knock(p, d.normalize().multiply(0.5).setY(0.1));
                    }
                    w.spawnParticle(Particle.REVERSE_PORTAL, b.body.getLocation().add(0, 1, 0), 30, 6, 1, 6, 0.1);
                });
                later(b, 22, () -> {
                    for (LivingEntity e : foes(b, 4.5)) strike(b, e, pw * 1.2);
                    w.spawnParticle(Particle.EXPLOSION, b.body.getLocation(), 4, 2, 0.3, 2);
                });
            }
            case "SANDSTORM", "SPORES" -> {
                Particle p = kind.equals("SPORES") ? Particle.CRIMSON_SPORE : Particle.WHITE_ASH;
                Location c = at.clone();
                repeat(b, 100, 5, t -> {
                    w.spawnParticle(p, c.clone().add(0, 1.5, 0), 120, 9, 1.5, 9, 0.02);
                    if (t % 20 == 0) for (LivingEntity e : foes(b, 10)) {
                        strike(b, e, pw * 0.35);
                        if (e instanceof Player pl) pl.addPotionEffect(new PotionEffect(kind.equals("SPORES") ? PotionEffectType.POISON : PotionEffectType.BLINDNESS, 40, 0));
                    }
                });
            }
            case "ROOTS" -> {
                for (LivingEntity e : foes(b, 12)) {
                    e.addPotionEffect(new PotionEffect(PotionEffectType.SLOWNESS, 60, 4));
                    w.spawnParticle(Particle.BLOCK, e.getLocation(), 30, 0.4, 0.3, 0.4, Material.MOSS_BLOCK.createBlockData());
                    strike(b, e, pw * 0.6);
                }
                w.playSound(at, Sound.BLOCK_ROOTED_DIRT_BREAK, 1.5f, 0.6f);
            }
            case "BREATH" -> {
                b.busy = 50;
                w.playSound(at, Sound.ENTITY_ENDER_DRAGON_GROWL, 1, 0.8f);
                repeat(b, 50, 2, t -> {
                    LivingEntity tg = foes(b, 20).stream().findFirst().orElse(null);
                    Location from = b.body.getLocation().add(0, 3, 0);
                    Vector dir = tg == null ? from.getDirection() : tg.getLocation().toVector().subtract(from.toVector()).normalize();
                    for (double d = 1; d < 12; d += 1) w.spawnParticle(Particle.FLAME, from.clone().add(dir.clone().multiply(d)), 3, d * 0.08, d * 0.08, d * 0.08, 0.02);
                    if (t % 10 == 0) for (LivingEntity e : foes(b, 12)) {
                        Vector to = e.getLocation().toVector().subtract(from.toVector()).normalize();
                        if (to.dot(dir) > 0.8) {
                            strike(b, e, pw * 0.5);
                            e.setFireTicks(40);
                        }
                    }
                });
            }
            case "BLINK" -> {
                Location behind = target.getLocation().add(target.getLocation().getDirection().setY(0).normalize().multiply(-3));
                if (behind.distance(b.realm.arena) > b.realm.arenaR + 10) behind = b.realm.arena.clone();
                behind.setY(plugin.groundAt(behind));
                w.spawnParticle(Particle.PORTAL, at.clone().add(0, 2, 0), 80, 1, 2, 1, 0.5);
                body.teleport(behind);
                w.playSound(behind, Sound.ENTITY_ENDERMAN_TELEPORT, 1, 0.5f);
                Location c = behind;
                later(b, 10, () -> {
                    for (LivingEntity e : foes(b, 4.5)) if (e.getLocation().distanceSquared(c) < 4.5 * 4.5) strike(b, e, pw * 1.3);
                    w.spawnParticle(Particle.EXPLOSION, c, 3, 1.5, 0.3, 1.5);
                });
            }
            default -> attack(b, "SLAM", target, foes);
        }
    }

    /** One hit from the boss on a player, clone or bot. */
    private void strike(Boss b, LivingEntity e, double amount) {
        if (!b.alive() || e.isDead()) return;
        if (e instanceof Player p) {
            if (p.getGameMode() != GameMode.SURVIVAL || b.realm.inPlaza(p.getLocation())) return;
            p.damage(amount, DamageSource.builder(DamageType.MOB_ATTACK).withDirectEntity(b.body).build());
        } else if (plugin.clones.isClone(e)) plugin.clones.mobHit(e, amount, b.body, DamageCause.ENTITY_ATTACK);
        else if (plugin.bots.is(e)) plugin.bots.hurt(e, amount, null);
    }

    private void knock(Player p, Vector v) {
        plugin.antiCheat.exempt(p, 2500);
        if (Double.isFinite(v.getX()) && Double.isFinite(v.getY()) && Double.isFinite(v.getZ())) p.setVelocity(v);
    }

    private interface Tick {
        void run(int t);
    }

    private void repeat(Boss b, int ticksFor, int every, Tick fx) {
        new org.bukkit.scheduler.BukkitRunnable() {
            int t = 0;

            @Override
            public void run() {
                if (t >= ticksFor || !b.alive()) {
                    cancel();
                    return;
                }
                if (t % every == 0) fx.run(t);
                t++;
            }
        }.runTaskTimer(plugin, 0, 1);
    }

    private void later(Boss b, int delay, Runnable r) {
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (b.alive()) r.run();
        }, delay);
    }

    private void warnRing(Boss b, Location c, double r, int ticksFor) {
        repeat(b, ticksFor, 4, t -> {
            for (int i = 0; i < 36; i++) {
                double a = i * Math.PI / 18;
                c.getWorld().spawnParticle(Particle.DUST, c.clone().add(Math.cos(a) * r, 0.15, Math.sin(a) * r), 1, 0, 0, 0, new Particle.DustOptions(Color.RED, 1.3f));
            }
        });
    }

    private static <T> void line(Location from, Vector dir, double len, Particle p, T data) {
        for (double d = 0; d < len; d += 0.6) {
            Location l = from.clone().add(dir.clone().multiply(d));
            if (data == null) l.getWorld().spawnParticle(p, l, 1, 0, 0, 0, 0);
            else l.getWorld().spawnParticle(p, l, 1, 0, 0, 0, 0, data);
        }
    }

    private static double flat(Location a, Location b) {
        return Math.hypot(a.getX() - b.getX(), a.getZ() - b.getZ());
    }

    private static double rnd(double r) {
        return (ThreadLocalRandom.current().nextDouble() * 2 - 1) * r;
    }
}
