package net.moddedrealms.roles;

import io.papermc.paper.datacomponent.item.ResolvableProfile;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Color;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.damage.DamageSource;
import org.bukkit.damage.DamageType;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Mannequin;
import org.bukkit.entity.Player;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.LeatherArmorMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.profile.PlayerTextures;
import org.bukkit.util.Vector;

/**
 * [BOT] fighters: Mannequins (never in the player list, always labelled [BOT]) that fill the arena while real players
 * are online. They climb the same role ladder, hunt the nearest fighter (players first) and strafe in close.
 */
final class Bots {

    static final String[] NAMES = {"Vinnie_V", "TonyKnuckles", "BigSal", "LuckyLou", "Frankie_Fingers", "PaulieWalnuts", "Nico_Blade", "Carmela99",
            "JoeyBones", "SilentSam", "MickeyMitts", "RocketRita", "Dino_D", "GinoGrip", "Lenny_Lasso", "BettyBullet", "Marco_Polo7", "Sonny_C",
            "Johnny2Times", "RosaRed", "FatTonyJr", "Vito_Volt", "SlickRick", "Mamba_Mia", "TommyGunz", "Bruno_B", "ZiggyZed", "Lulu_Lynx"};
    static final String[] SKINS = {"steve", "alex", "ari", "efe", "kai", "makena", "noor", "sunny", "zuri"};

    static final class Bot {
        final String name, skin;
        Mannequin body;
        Role role = Role.MAFIA;
        int streak;
        double hp = 20;
        final Nav.Body nav = new Nav.Body();
        LivingEntity target;
        Location wander;
        double kx, kz;
        long deadUntil, nextThink, blindUntil, lastHurt, weakUntil;
        int swing, stuck, strafe = 1;

        Bot(String name, String skin) {
            this.name = name;
            this.skin = skin;
        }

        boolean alive() {
            return body != null && body.isValid();
        }
    }

    private final RolesPlugin plugin;
    final List<Bot> bots = new ArrayList<>();
    private final Map<UUID, Bot> byBody = new HashMap<>();
    private long tick;

    Bots(RolesPlugin plugin) {
        this.plugin = plugin;
    }

    boolean enabled() {
        return plugin.getConfig().getBoolean("bots.enabled", true);
    }

    Bot of(Entity e) {
        return e == null ? null : byBody.get(e.getUniqueId());
    }

    boolean is(Entity e) {
        return e instanceof Mannequin && "bot".equals(e.getPersistentDataContainer().get(plugin.tagKey, PersistentDataType.STRING));
    }

    List<Bot> alive() {
        List<Bot> out = new ArrayList<>();
        for (Bot b : bots) if (b.alive()) out.add(b);
        return out;
    }

    // ---------------------------------------------------------------- how many

    /** Every second: keep players + bots at fill-to while anyone real is online. */
    void second() {
        int online = 0;
        for (Player p : plugin.getServer().getOnlinePlayers()) if (p.getGameMode() != GameMode.SPECTATOR) online++;
        int want = !enabled() || online == 0 ? 0 : Math.max(0, plugin.getConfig().getInt("bots.fill-to", 6) - online);
        while (bots.size() > want) {
            // the weakest leaves first
            Bot out = bots.get(0);
            for (Bot b : bots) if (b.role.ordinal() < out.role.ordinal()) out = b;
            remove(out);
            bots.remove(out);
        }
        while (bots.size() < want) bots.add(create());
        long now = System.currentTimeMillis();
        for (Bot b : bots) {
            if (b.body != null && !b.body.isValid()) {
                byBody.remove(b.body.getUniqueId());
                b.body = null;
                if (b.deadUntil == 0) b.deadUntil = now + 3000;
            }
            if (b.body == null && now >= b.deadUntil) spawn(b);
        }
    }

    private Bot create() {
        ThreadLocalRandom rnd = ThreadLocalRandom.current();
        Set<String> used = new HashSet<>();
        for (Bot b : bots) used.add(b.name);
        for (Player p : plugin.getServer().getOnlinePlayers()) used.add(p.getName());
        String name;
        int guard = 0;
        do name = NAMES[rnd.nextInt(NAMES.length)] + (guard++ > 20 ? rnd.nextInt(10, 99) : "");
        while (used.contains(name));
        return new Bot(name, SKINS[rnd.nextInt(SKINS.length)]);
    }

    private void spawn(Bot b) {
        Location at = plugin.arena.randomSpot();
        b.role = Role.MAFIA;
        b.streak = 0;
        b.hp = 20;
        b.target = null;
        b.wander = null;
        b.kx = b.kz = 0;
        b.nav.vy = 0;
        b.deadUntil = 0;
        b.stuck = 0;
        b.body = at.getWorld().spawn(at, Mannequin.class, m -> {
            m.setPersistent(false);
            m.getPersistentDataContainer().set(plugin.tagKey, PersistentDataType.STRING, "bot");
            m.setProfile(profile(b.name, b.skin));
            m.setCustomNameVisible(true);
            m.setInvulnerable(false);
            m.setImmovable(true);
            m.setGravity(false);
            m.setSilent(true);
        });
        byBody.put(b.body.getUniqueId(), b);
        dress(b);
        label(b);
        at.getWorld().spawnParticle(Particle.CLOUD, at.clone().add(0, 1, 0), 10, 0.3, 0.6, 0.3, 0.02);
    }

    static ResolvableProfile profile(String name, String skin) {
        boolean slim = List.of("alex", "ari", "makena", "noor", "sunny", "zuri").contains(skin);
        return ResolvableProfile.resolvableProfile().name(name.length() > 16 ? name.substring(0, 16) : name)
                .uuid(UUID.nameUUIDFromBytes(("roles-bot:" + name).getBytes()))
                .skinPatch(p -> p.body(Key.key("minecraft", "entity/player/" + (slim ? "slim/" : "wide/") + skin))
                        .model(slim ? PlayerTextures.SkinModel.SLIM : PlayerTextures.SkinModel.CLASSIC)).build();
    }

    private void dress(Bot b) {
        Material[] set = switch (b.role) {
            case MAFIA -> new Material[]{Material.LEATHER_HELMET, Material.LEATHER_CHESTPLATE, Material.LEATHER_LEGGINGS, Material.LEATHER_BOOTS};
            case THUG -> new Material[]{Material.CHAINMAIL_HELMET, Material.CHAINMAIL_CHESTPLATE, Material.LEATHER_LEGGINGS, Material.CHAINMAIL_BOOTS};
            case SMUGGLER -> new Material[]{Material.CHAINMAIL_HELMET, Material.CHAINMAIL_CHESTPLATE, Material.CHAINMAIL_LEGGINGS, Material.IRON_BOOTS};
            case HITMAN -> new Material[]{Material.IRON_HELMET, Material.IRON_CHESTPLATE, Material.IRON_LEGGINGS, Material.IRON_BOOTS};
            case ENFORCER -> new Material[]{Material.IRON_HELMET, Material.DIAMOND_CHESTPLATE, Material.IRON_LEGGINGS, Material.DIAMOND_BOOTS};
            case UNDERBOSS -> new Material[]{Material.DIAMOND_HELMET, Material.DIAMOND_CHESTPLATE, Material.DIAMOND_LEGGINGS, Material.DIAMOND_BOOTS};
            case GODFATHER -> new Material[]{Material.DIAMOND_HELMET, Material.NETHERITE_CHESTPLATE, Material.DIAMOND_LEGGINGS, Material.DIAMOND_BOOTS};
        };
        EquipmentSlot[] slots = {EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET};
        for (int i = 0; i < 4; i++) {
            ItemStack it = new ItemStack(set[i]);
            if (it.getItemMeta() instanceof LeatherArmorMeta lm) {
                lm.setColor(Color.fromRGB(i == 1 ? 0x3a3a44 : 0x1d1d21));
                it.setItemMeta(lm);
            }
            b.body.getEquipment().setItem(slots[i], it);
        }
        b.body.getEquipment().setItem(EquipmentSlot.HAND, new ItemStack(b.role.weapon));
        b.body.getEquipment().setItem(EquipmentSlot.OFF_HAND, b.role == Role.ENFORCER ? new ItemStack(Material.SHIELD) : null);
        b.body.setGlowing(b.role == Role.GODFATHER);
    }

    void label(Bot b) {
        if (b.body == null) return;
        b.body.customName(Component.text("[BOT] ", NamedTextColor.DARK_GRAY).append(Component.text(b.name, b.role.color)));
        b.body.setDescription(Component.text(b.role.label + "  ", b.role.color).append(Component.text((int) Math.ceil(b.hp) + "❤", NamedTextColor.RED)));
    }

    private void remove(Bot b) {
        if (b.body != null) {
            byBody.remove(b.body.getUniqueId());
            b.body.remove();
            b.body = null;
        }
    }

    void clear() {
        for (Bot b : bots) remove(b);
        bots.clear();
        byBody.clear();
    }

    /** Takes the bot's role up (a kill). */
    void reward(Bot b, Role victimRole) {
        b.streak++;
        Role before = b.role;
        b.role = Role.max(Role.max(b.role, plugin.roleForStreak(b.streak)), victimRole);
        b.hp = 20;
        if (b.role != before) {
            dress(b);
            plugin.announceUpgrade(Component.text("[BOT] " + b.name, b.role.color), before, b.role);
        }
        label(b);
        if (ThreadLocalRandom.current().nextInt(3) == 0) say(b, new String[]{"gg", "ez", "too slow", "next", "who's next?"}[ThreadLocalRandom.current().nextInt(5)]);
    }

    void say(Bot b, String line) {
        Component c = Component.text("[BOT] ", NamedTextColor.DARK_GRAY).append(Component.text("[" + b.role.label + "] ", b.role.color))
                .append(Component.text(b.name, NamedTextColor.WHITE)).append(Component.text(": " + line, NamedTextColor.GRAY));
        for (Player p : plugin.getServer().getOnlinePlayers()) p.sendMessage(c);
    }

    // ---------------------------------------------------------------- getting hurt

    /** Something hit a bot. `by` = the player to credit (null for none), `from` = where the hit came from (knockback). */
    void hurt(Bot b, double raw, Player by, Bot byBot, Location from, double knock) {
        if (!b.alive()) return;
        long now = System.currentTimeMillis();
        if (now - b.lastHurt < 450) return; // like a player's hurt time
        b.lastHurt = now;
        double dmg = raw * b.role.botArmour;
        b.hp -= dmg;
        b.body.playHurtAnimation(0);
        b.body.getWorld().playSound(b.body.getLocation(), Sound.ENTITY_PLAYER_HURT, 0.8f, 1);
        if (from != null) {
            Vector kb = b.body.getLocation().toVector().subtract(from.toVector()).setY(0);
            if (kb.lengthSquared() > 1e-4) {
                kb.normalize().multiply(0.42 * knock);
                b.kx = kb.getX();
                b.kz = kb.getZ();
                if (b.nav.onGround) b.nav.vy = -0.36;
            }
        }
        if (by != null) {
            b.target = by;
            plugin.combat.tag(b.body.getUniqueId(), by.getUniqueId(), null);
        } else if (byBot != null && byBot.alive()) {
            b.target = byBot.body;
            plugin.combat.tag(b.body.getUniqueId(), null, byBot);
        }
        if (b.hp > 0) {
            label(b);
            return;
        }
        die(b);
    }

    private void die(Bot b) {
        Location at = b.body.getLocation();
        at.getWorld().spawnParticle(Particle.POOF, at.clone().add(0, 1, 0), 20, 0.3, 0.6, 0.3, 0.05);
        at.getWorld().playSound(at, Sound.ENTITY_PLAYER_DEATH, 0.8f, 1);
        Combat.Hit last = plugin.combat.last(b.body.getUniqueId());
        Role was = b.role;
        Component victim = Component.text("[BOT] " + b.name, was.color);
        remove(b);
        b.deadUntil = System.currentTimeMillis() + plugin.getConfig().getLong("bots.respawn-seconds", 4) * 1000L;
        b.target = null;
        Player killer = last != null && last.player() != null ? plugin.getServer().getPlayer(last.player()) : null;
        if (killer != null) plugin.creditKill(killer, victim, was, true);
        else if (last != null && last.bot() != null && last.bot().alive()) {
            plugin.killMessage(victim, was, Component.text("[BOT] " + last.bot().name, last.bot().role.color));
            reward(last.bot(), was);
        } else plugin.killMessage(victim, was, null);
        b.role = Role.MAFIA;
        b.streak = 0;
    }

    void blind(Bot b, int seconds) {
        b.blindUntil = System.currentTimeMillis() + seconds * 1000L;
        b.target = null;
    }

    void weaken(Bot b, int seconds) {
        b.weakUntil = System.currentTimeMillis() + seconds * 1000L;
    }

    void push(Bot b, Vector v) {
        b.kx = v.getX();
        b.kz = v.getZ();
        if (v.getY() > 0.1 && b.nav.onGround) b.nav.vy = -Math.min(0.6, v.getY());
    }

    // ---------------------------------------------------------------- thinking and moving

    void tick() {
        tick++;
        long now = System.currentTimeMillis();
        for (Bot b : bots) {
            if (!b.alive()) continue;
            b.swing++;
            if (b.body.getLocation().getY() < Arena.FLOOR - 8 || !Arena.inArena(b.body.getLocation())) { // fell out somehow
                b.hp = 0;
                die(b);
                continue;
            }
            if (now >= b.nextThink) think(b, now);
            move(b);
            attack(b);
        }
    }

    private boolean foe(Bot b, LivingEntity t) {
        if (t == null || !t.isValid() || t.isDead() || t == b.body) return false;
        if (t instanceof Player p) {
            if (!plugin.fighting(p) || plugin.isProtected(p) || p.getGameMode() == GameMode.SPECTATOR || p.getGameMode() == GameMode.CREATIVE) return false;
            return !p.hasPotionEffect(org.bukkit.potion.PotionEffectType.INVISIBILITY) || p.getLocation().distanceSquared(b.body.getLocation()) < 4;
        }
        Bot o = of(t);
        return o != null && o.alive();
    }

    private void think(Bot b, long now) {
        ThreadLocalRandom rnd = ThreadLocalRandom.current();
        b.nextThink = now + 500 + rnd.nextInt(500);
        if (now < b.blindUntil) {
            b.target = null;
            return;
        }
        if (!foe(b, b.target) || b.target.getLocation().distanceSquared(b.body.getLocation()) > 45 * 45) b.target = null;
        // the nearest foe, players count as 8 blocks nearer; switch only if clearly closer
        LivingEntity best = null;
        double bestD = Double.MAX_VALUE;
        Location at = b.body.getLocation();
        for (Player p : plugin.getServer().getOnlinePlayers()) {
            if (p.getWorld() != at.getWorld() || !foe(b, p)) continue;
            double d = p.getLocation().distance(at) - 8;
            if (d < bestD) {
                bestD = d;
                best = p;
            }
        }
        for (Bot o : bots) {
            if (o == b || !o.alive()) continue;
            double d = o.body.getLocation().distance(at);
            if (d < bestD) {
                bestD = d;
                best = o.body;
            }
        }
        if (best != null && bestD < 40) {
            double cur = b.target == null ? Double.MAX_VALUE : b.target.getLocation().distance(at) - (b.target instanceof Player ? 8 : 0);
            if (b.target == null || bestD < cur - 4) b.target = best;
        }
        if (rnd.nextInt(6) == 0) b.strafe = -b.strafe;
        if (b.target == null && (b.wander == null || b.wander.distanceSquared(at) < 4 || b.stuck > 30)) {
            b.wander = plugin.arena.randomSpot();
            b.stuck = 0;
        }
        if (b.hp < 20) b.hp = Math.min(20, b.hp + 0.5);
        label(b);
    }

    private static final double SPEED = 0.215;

    private void move(Bot b) {
        Location at = b.body.getLocation();
        double dx = 0, dz = 0;
        Location look = null;
        if (b.target != null && b.target.isValid()) {
            Location t = b.target.getLocation();
            double tx = t.getX() - at.getX(), tz = t.getZ() - at.getZ(), dist = Math.sqrt(tx * tx + tz * tz);
            look = b.target.getEyeLocation();
            if (dist > 0.01) {
                double speed = SPEED * (b.role == Role.SMUGGLER ? 1.2 : 1.0) * (b.role.ordinal() >= Role.ENFORCER.ordinal() ? 1.05 : 1.0);
                double want = dist > 2.4 ? Math.min(speed, dist - 2.2) : dist < 1.6 ? -0.08 : 0;
                dx = tx / dist * want;
                dz = tz / dist * want;
                if (dist < 6) { // circle round them a bit
                    dx += -tz / dist * 0.07 * b.strafe;
                    dz += tx / dist * 0.07 * b.strafe;
                }
            }
        } else if (b.wander != null) {
            double tx = b.wander.getX() - at.getX(), tz = b.wander.getZ() - at.getZ(), dist = Math.sqrt(tx * tx + tz * tz);
            if (dist > 0.6) {
                dx = tx / dist * SPEED * 0.6;
                dz = tz / dist * SPEED * 0.6;
            }
        }
        dx += b.kx;
        dz += b.kz;
        b.kx *= 0.55;
        b.kz *= 0.55;
        if (Math.abs(b.kx) < 0.005) b.kx = 0;
        if (Math.abs(b.kz) < 0.005) b.kz = 0;
        Location next = Nav.step(at, dx, dz, b.nav, 1.05);
        double moved = Math.abs(next.getX() - at.getX()) + Math.abs(next.getZ() - at.getZ());
        if ((dx != 0 || dz != 0) && moved < 0.02) {
            if (++b.stuck > 15 && b.nav.onGround) { // blocked: hop and turn
                b.strafe = -b.strafe;
                b.kx = -dz * 1.2 * b.strafe;
                b.kz = dx * 1.2 * b.strafe;
            }
        } else b.stuck = Math.max(0, b.stuck - 1);
        if (look == null) look = next.clone().add(dx * 10, 1.6, dz * 10);
        Vector face = look.toVector().subtract(next.toVector().add(new Vector(0, 1.6, 0)));
        if (face.lengthSquared() > 0.01) next.setDirection(face);
        else next.setDirection(at.getDirection());
        b.body.teleport(next);
    }

    private void attack(Bot b) {
        if (b.target == null || !b.target.isValid()) return;
        int rate = b.role == Role.ENFORCER ? 18 : 13;
        if (b.swing < rate) return;
        if (gap(b, b.target) > 2.9) return;
        b.swing = ThreadLocalRandom.current().nextInt(3);
        b.body.swingMainHand();
        if (ThreadLocalRandom.current().nextInt(100) < 15) return; // a miss
        double dmg = b.role.botDamage * plugin.getConfig().getDouble("bots.damage-multiplier", 1.0);
        if (System.currentTimeMillis() < b.weakUntil) dmg *= 0.5;
        if (b.target instanceof Player p) {
            if (!foe(b, p)) {
                b.target = null;
                return;
            }
            plugin.combat.tag(p.getUniqueId(), null, b);
            p.damage(dmg, DamageSource.builder(DamageType.MOB_ATTACK).withDirectEntity(b.body).build());
            Vector kb = p.getLocation().toVector().subtract(b.body.getLocation().toVector()).setY(0);
            if (kb.lengthSquared() > 0.01) p.setVelocity(p.getVelocity().add(kb.normalize().multiply(0.38).setY(0.3)));
        } else {
            Bot o = of(b.target);
            if (o != null) hurt(o, b.role.botDamage, null, b, b.body.getLocation(), 1);
        }
    }

    private static double gap(Bot b, LivingEntity t) {
        var bb = t.getBoundingBox();
        Location a = b.body.getLocation();
        double dx = a.getX() - Math.max(bb.getMinX(), Math.min(bb.getMaxX(), a.getX()));
        double dz = a.getZ() - Math.max(bb.getMinZ(), Math.min(bb.getMaxZ(), a.getZ()));
        double dy = a.getY() - Math.max(bb.getMinY(), Math.min(bb.getMaxY(), a.getY()));
        return Math.sqrt(dx * dx + dz * dz + Math.max(0, Math.abs(dy) - 1) * Math.max(0, Math.abs(dy) - 1));
    }
}
