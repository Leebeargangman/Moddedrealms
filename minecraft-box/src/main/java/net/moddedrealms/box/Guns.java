package net.moddedrealms.box;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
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
import org.bukkit.entity.Snowball;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.util.Vector;

/**
 * Guns: Wooden, Stone, Iron, Golden, Diamond and Netherite. Each fires its own bullets (or weaker ones if you're
 * out), right-click to shoot. Better guns hit harder and shoot faster. They hurt the Ore Golem anywhere and
 * players and clones only in the Battle Pit.
 */
final class Guns {

    record Tier(String name, TextColor color, Material gun, Material bullet, int rank, double damage, int cooldownTicks, float speed) {
    }

    static final Tier[] TIERS = {
            new Tier("Wooden", NamedTextColor.GOLD, Material.WOODEN_HOE, Material.OAK_BUTTON, 1, 2.5, 14, 2.4f),
            new Tier("Stone", NamedTextColor.GRAY, Material.STONE_HOE, Material.STONE_BUTTON, 4, 3.5, 12, 2.6f),
            new Tier("Iron", NamedTextColor.WHITE, Material.IRON_HOE, Material.IRON_NUGGET, 8, 4.5, 10, 2.9f),
            new Tier("Golden", NamedTextColor.YELLOW, Material.GOLDEN_HOE, Material.GOLD_NUGGET, 12, 5.5, 9, 3.1f),
            new Tier("Diamond", NamedTextColor.AQUA, Material.DIAMOND_HOE, Material.DIAMOND, 16, 7, 7, 3.4f),
            new Tier("Netherite", NamedTextColor.DARK_GRAY, Material.NETHERITE_HOE, Material.NETHERITE_SCRAP, 22, 9, 5, 3.8f),
    };

    private final BoxPlugin plugin;
    final NamespacedKey gunKey, bulletKey, shotKey;
    private final Map<UUID, Long> nextShot = new HashMap<>();

    Guns(BoxPlugin plugin) {
        this.plugin = plugin;
        gunKey = new NamespacedKey(plugin, "gun");
        bulletKey = new NamespacedKey(plugin, "bullet");
        shotKey = new NamespacedKey(plugin, "shot");
    }

    double gunCost(int t) {
        return Math.max(800, plugin.econ.rankCost(Math.max(2, TIERS[t].rank())) * 0.6);
    }

    double bulletCost(int t) {
        return Math.max(40, plugin.econ.rankCost(Math.max(2, TIERS[t].rank())) * 0.03);
    }

    ItemStack gun(int t) {
        Tier tier = TIERS[t];
        ItemStack it = new ItemStack(tier.gun());
        it.editMeta(m -> {
            m.displayName(Component.text(tier.name() + " Gun", tier.color(), TextDecoration.BOLD).decoration(TextDecoration.ITALIC, false));
            m.lore(List.of(Component.text("Right-click to shoot " + tier.name().toLowerCase() + " bullets", NamedTextColor.GRAY).decoration(TextDecoration.ITALIC, false),
                    Component.text("Damage " + tier.damage() / 2 + " ❤ • " + String.format("%.1f", 20.0 / tier.cooldownTicks()) + " shots/s", NamedTextColor.DARK_GRAY)
                            .decoration(TextDecoration.ITALIC, false),
                    Component.text("Works on the Ore Golem, and on players in the Battle Pit", NamedTextColor.DARK_GRAY).decoration(TextDecoration.ITALIC, false)));
            m.setUnbreakable(true);
            m.getPersistentDataContainer().set(gunKey, PersistentDataType.INTEGER, t);
        });
        return it;
    }

    ItemStack bullets(int t, int amount) {
        Tier tier = TIERS[t];
        ItemStack it = new ItemStack(tier.bullet(), amount);
        it.editMeta(m -> {
            m.displayName(Component.text(tier.name() + " Bullet", tier.color()).decoration(TextDecoration.ITALIC, false));
            m.lore(List.of(Component.text("Ammo for a " + tier.name() + " Gun (or better)", NamedTextColor.GRAY).decoration(TextDecoration.ITALIC, false)));
            m.getPersistentDataContainer().set(bulletKey, PersistentDataType.INTEGER, t);
        });
        return it;
    }

    Integer gunTier(ItemStack it) {
        return it == null || !it.hasItemMeta() ? null : it.getItemMeta().getPersistentDataContainer().get(gunKey, PersistentDataType.INTEGER);
    }

    /** Fire the gun in hand. Uses the gun's own bullets first, then weaker ones. */
    void shoot(Player p, int gunTier) {
        long now = System.currentTimeMillis();
        if (now < nextShot.getOrDefault(p.getUniqueId(), 0L)) return;
        int used = -1;
        ItemStack[] inv = p.getInventory().getContents();
        for (int t = gunTier; t >= 0 && used < 0; t--) {
            for (int i = 0; i < inv.length; i++) {
                ItemStack it = inv[i];
                if (it == null || !it.hasItemMeta()) continue;
                Integer bt = it.getItemMeta().getPersistentDataContainer().get(bulletKey, PersistentDataType.INTEGER);
                if (bt == null || bt != t) continue;
                it.setAmount(it.getAmount() - 1);
                used = t;
                break;
            }
        }
        if (used < 0) {
            plugin.deny(p, "Out of bullets! Buy " + TIERS[gunTier].name().toLowerCase() + " bullets in the shop");
            p.playSound(p.getLocation(), Sound.BLOCK_DISPENSER_FAIL, 0.6f, 1.6f);
            nextShot.put(p.getUniqueId(), now + 400);
            return;
        }
        Tier g = TIERS[gunTier], b = TIERS[used];
        nextShot.put(p.getUniqueId(), now + g.cooldownTicks() * 50L);
        double damage = (g.damage() + b.damage()) / 2;
        Vector dir = p.getEyeLocation().getDirection();
        Snowball s = p.launchProjectile(Snowball.class, dir.clone().multiply(g.speed()));
        s.setItem(new ItemStack(b.bullet()));
        s.setGravity(false);
        s.getPersistentDataContainer().set(shotKey, PersistentDataType.DOUBLE, damage);
        plugin.getServer().getScheduler().runTaskLater(plugin, () -> {
            if (s.isValid()) s.remove();
        }, 30);
        p.getWorld().playSound(p.getLocation(), Sound.ENTITY_GENERIC_EXPLODE, 0.25f, 2f);
        p.getWorld().playSound(p.getLocation(), Sound.BLOCK_DISPENSER_LAUNCH, 0.8f, 1.6f);
        p.getWorld().spawnParticle(Particle.SMOKE, p.getEyeLocation().add(dir.clone().multiply(0.8)), 4, 0.05, 0.05, 0.05, 0.01);
        Location from = p.getEyeLocation();
        new org.bukkit.scheduler.BukkitRunnable() {
            int t = 0;

            @Override
            public void run() {
                if (!s.isValid() || ++t > 30) {
                    cancel();
                    return;
                }
                s.getWorld().spawnParticle(Particle.CRIT, s.getLocation(), 1, 0, 0, 0, 0);
            }
        }.runTaskTimer(plugin, 1, 1);
    }

    /** A bullet hit something; true if it was a bullet. */
    boolean hit(Projectile pr, Entity hitEntity) {
        Double d = pr.getPersistentDataContainer().get(shotKey, PersistentDataType.DOUBLE);
        if (d == null) return false;
        pr.remove();
        if (!(pr.getShooter() instanceof Player p)) return true;
        if (hitEntity instanceof LivingEntity t && t != p && plugin.canTarget(p, t)) {
            plugin.hurt(p, t, plugin.golem.is(t) ? d * 1.5 : d);
            t.getWorld().spawnParticle(Particle.DAMAGE_INDICATOR, t.getLocation().add(0, t.getHeight() * 0.7, 0), 3, 0.2, 0.2, 0.2);
            p.playSound(p.getLocation(), Sound.ENTITY_ARROW_HIT_PLAYER, 0.5f, 1.4f);
        }
        return true;
    }
}
