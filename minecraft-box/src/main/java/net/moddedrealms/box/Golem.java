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
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.attribute.Attribute;
import org.bukkit.entity.Entity;
import org.bukkit.entity.IronGolem;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.util.Vector;

/**
 * The Ore Golem: every few minutes a giant golem made of ore wakes up in the middle of spawn and everyone fights it
 * together, with swords, guns, powers and clones. It slams anyone close and drops ore from the sky (watch for the
 * marks on the ground). When it breaks, everyone who helped is paid by how much damage they did; the best fighters
 * get Power Orbs and cosmetics. No PvP here - that's the Battle Pit.
 */
final class Golem {

    private final BoxPlugin plugin;
    private IronGolem golem;
    private final Map<UUID, Double> damage = new HashMap<>();
    private BossBar bar;
    long nextAt;
    private long spawnedAt;
    private int tick;
    private boolean warned;

    Golem(BoxPlugin plugin) {
        this.plugin = plugin;
        nextAt = System.currentTimeMillis() + minutes() * 30_000L; // first one after half the wait
    }

    private int minutes() {
        return Math.max(2, plugin.getConfig().getInt("golem.every-minutes", 15));
    }

    boolean alive() {
        return golem != null && golem.isValid() && !golem.isDead();
    }

    boolean is(Entity e) {
        return e != null && golem != null && e.getUniqueId().equals(golem.getUniqueId());
    }

    LivingEntity entity() {
        return alive() ? golem : null;
    }

    Location home() {
        return new Location(plugin.world, 0.5, BoxPlugin.GROUND + 3, 0.5);
    }

    /** Seconds until it wakes (0 while it's up). */
    long secondsLeft() {
        return alive() ? 0 : Math.max(0, (nextAt - System.currentTimeMillis()) / 1000);
    }

    void spawnNow() {
        if (alive()) return;
        int players = Math.max(1, plugin.world.getPlayers().size());
        double hp = plugin.getConfig().getDouble("golem.base-health", 300) + plugin.getConfig().getDouble("golem.health-per-player", 200) * players;
        damage.clear();
        golem = plugin.world.spawn(home(), IronGolem.class, g -> {
            g.setPersistent(false);
            g.setAI(false);
            g.setPlayerCreated(false);
            g.setRemoveWhenFarAway(false);
            g.getPersistentDataContainer().set(plugin.tag, PersistentDataType.STRING, "golem");
            g.getAttribute(Attribute.SCALE).setBaseValue(3);
            g.getAttribute(Attribute.MAX_HEALTH).setBaseValue(Math.min(1024, hp));
            g.setHealth(Math.min(1024, hp));
            g.getAttribute(Attribute.KNOCKBACK_RESISTANCE).setBaseValue(1);
            g.customName(Component.text("Ore Golem", NamedTextColor.GOLD, TextDecoration.BOLD));
            g.setCustomNameVisible(true);
        });
        // health above 1024 isn't allowed: the extra goes into a damage reduction instead
        golem.getPersistentDataContainer().set(new org.bukkit.NamespacedKey(plugin, "armor"), PersistentDataType.DOUBLE, Math.max(1, hp / 1024));
        spawnedAt = System.currentTimeMillis();
        bar = BossBar.bossBar(Component.text("Ore Golem", NamedTextColor.GOLD, TextDecoration.BOLD), 1, BossBar.Color.YELLOW, BossBar.Overlay.NOTCHED_10);
        for (Player p : plugin.world.getPlayers()) p.showBossBar(bar);
        Bukkit.broadcast(Component.text("⚒ The ORE GOLEM has awoken in the middle of spawn! Everyone fight it for big rewards!", NamedTextColor.GOLD, TextDecoration.BOLD));
        plugin.world.playSound(home(), Sound.ENTITY_WARDEN_EMERGE, 3, 0.7f);
        plugin.world.spawnParticle(Particle.EXPLOSION_EMITTER, home(), 3, 1, 1, 1);
        plugin.spawn.updateGolemSign(this);
    }

    double armor() {
        Double a = golem == null ? null : golem.getPersistentDataContainer().get(new org.bukkit.NamespacedKey(plugin, "armor"), PersistentDataType.DOUBLE);
        return a == null ? 1 : a;
    }

    /** A player (or their clone, wolf, bullet...) hit the golem for this much. */
    void hit(Player by, double amount) {
        if (by == null) return;
        damage.merge(by.getUniqueId(), amount, Double::sum);
    }

    void join(Player p) {
        if (bar != null && alive()) p.showBossBar(bar);
    }

    /** Every second. */
    void second() {
        long now = System.currentTimeMillis();
        if (!alive()) {
            if (golem != null) finish(golem.isDead());
            if (plugin.world.getPlayers().isEmpty()) {
                nextAt = Math.max(nextAt, now + 60_000);
                return;
            }
            if (!warned && nextAt - now <= 60_000) {
                warned = true;
                Bukkit.broadcast(Component.text("The Ore Golem wakes up in 1 minute! Get to the middle of spawn.", NamedTextColor.YELLOW));
            }
            if (now >= nextAt) spawnNow();
            if (now / 1000 % 5 == 0) plugin.spawn.updateGolemSign(this);
            return;
        }
        tick++;
        bar.progress((float) Math.max(0, Math.min(1, golem.getHealth() / golem.getAttribute(Attribute.MAX_HEALTH).getValue())));
        bar.name(Component.text("Ore Golem  ", NamedTextColor.GOLD, TextDecoration.BOLD)
                .append(Component.text((int) golem.getHealth() + " ❤", NamedTextColor.RED)));
        Location c = golem.getLocation();
        // look at the nearest player
        Player near = null;
        double nd = 900;
        for (Player p : plugin.world.getPlayers()) {
            double d = p.getLocation().distanceSquared(c);
            if (d < nd) {
                nd = d;
                near = p;
            }
        }
        if (near != null) {
            Vector to = near.getLocation().toVector().subtract(c.toVector());
            golem.setRotation((float) Math.toDegrees(Math.atan2(-to.getX(), to.getZ())), 0);
        }
        if (tick % 4 == 0) slam(c);
        if (tick % 7 == 0) oreRain(c);
        if (now - spawnedAt > 5 * 60_000L) {
            Bukkit.broadcast(Component.text("The Ore Golem got bored and went back to sleep. Hit harder next time!", NamedTextColor.GRAY));
            golem.remove();
            finish(false);
        }
    }

    private void slam(Location c) {
        boolean any = false;
        for (Player p : plugin.world.getPlayers()) {
            if (p.getLocation().distanceSquared(c) > 6.5 * 6.5 || p.getGameMode() != org.bukkit.GameMode.SURVIVAL) continue;
            any = true;
            p.damage(3, golem);
            plugin.antiCheat.exempt(p, 3000);
            p.setVelocity(p.getLocation().toVector().subtract(c.toVector()).setY(0).normalize().multiply(1.1).setY(0.6));
        }
        if (plugin.clones.splash(c, 6.5, 3, golem, null)) any = true;
        if (any) {
            golem.swingMainHand();
            plugin.world.spawnParticle(Particle.BLOCK, c, 100, 3, 0.2, 3, Material.IRON_ORE.createBlockData());
            plugin.world.playSound(c, Sound.ENTITY_IRON_GOLEM_ATTACK, 2, 0.5f);
        }
    }

    private void oreRain(Location c) {
        List<Location> spots = new ArrayList<>();
        for (int i = 0; i < 6; i++) {
            Location l = c.clone().add(ThreadLocalRandom.current().nextDouble(-11, 11), 0, ThreadLocalRandom.current().nextDouble(-11, 11));
            l.setY(plugin.groundAt(l));
            spots.add(l);
            plugin.world.spawnParticle(Particle.DUST, l.clone().add(0, 0.1, 0), 30, 0.7, 0, 0.7, new Particle.DustOptions(org.bukkit.Color.RED, 1.5f));
        }
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (!alive()) return;
            for (Location l : spots) {
                plugin.world.spawnParticle(Particle.BLOCK, l.clone().add(0, 1, 0), 40, 0.6, 0.6, 0.6, Material.GOLD_ORE.createBlockData());
                plugin.world.playSound(l, Sound.BLOCK_STONE_BREAK, 1.5f, 0.6f);
                for (Player p : plugin.world.getPlayers())
                    if (p.getLocation().distanceSquared(l) < 2.25 && p.getGameMode() == org.bukkit.GameMode.SURVIVAL) p.damage(4, golem);
                plugin.clones.splash(l, 1.5, 4, golem, null);
            }
        }, 24);
    }

    private void finish(boolean killed) {
        if (bar != null) for (Player p : Bukkit.getOnlinePlayers()) p.hideBossBar(bar);
        bar = null;
        golem = null;
        warned = false;
        nextAt = System.currentTimeMillis() + minutes() * 60_000L;
        plugin.spawn.updateGolemSign(this);
        if (!killed || damage.isEmpty()) {
            damage.clear();
            return;
        }
        double total = 0;
        for (double d : damage.values()) total += d;
        List<Map.Entry<UUID, Double>> order = new ArrayList<>(damage.entrySet());
        order.sort((a, b) -> Double.compare(b.getValue(), a.getValue()));
        Bukkit.broadcast(Component.text("⚒ The Ore Golem is broken! Top fighters:", NamedTextColor.GOLD, TextDecoration.BOLD));
        int i = 0;
        for (Map.Entry<UUID, Double> e : order) {
            Player p = Bukkit.getPlayer(e.getKey());
            double share = e.getValue() / total;
            if (i < 3)
                Bukkit.broadcast(Component.text(" #" + (i + 1) + " " + (p == null ? "?" : p.getName()) + " - " + Math.round(share * 100) + "%", NamedTextColor.YELLOW));
            if (p != null) {
                Profile pr = plugin.profiles.get(p);
                double pay = plugin.econ.rankCost(Math.min(plugin.econ.maxRank, pr.rank + 1)) * (0.15 + 0.6 * share);
                pr.add(pay);
                pr.golemFights++;
                double tok = Math.round((30 + 120 * share) * plugin.events.tokens(pr));
                plugin.events.addTokens(pr, tok);
                StringBuilder extra = new StringBuilder(" + " + (long) tok + " tokens");
                if (i == 0 || (share >= 0.05 && ThreadLocalRandom.current().nextDouble() < 0.3)) {
                    pr.orbs++;
                    extra.append(" + a Power Orb");
                }
                if (i == 0 && ThreadLocalRandom.current().nextDouble() < 0.5) {
                    Cosmetics.Cos got = plugin.cosmetics.grantRandom(p);
                    if (got != null) extra.append(" + the ").append(got.name()).append(" cosmetic");
                }
                p.sendMessage(Component.text("You did " + Math.round(share * 100) + "% of the damage: +" + Econ.money(pay) + extra, NamedTextColor.GREEN));
                p.playSound(p.getLocation(), Sound.UI_TOAST_CHALLENGE_COMPLETE, 0.8f, 1);
                if (i == 0) plugin.cosmetics.killEffect(p, home());
            }
            i++;
        }
        damage.clear();
    }

    void shutdown() {
        if (golem != null) golem.remove();
        if (bar != null) for (Player p : Bukkit.getOnlinePlayers()) p.hideBossBar(bar);
    }
}
