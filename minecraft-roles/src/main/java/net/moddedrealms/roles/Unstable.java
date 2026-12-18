package net.moddedrealms.roles;

import java.util.concurrent.ThreadLocalRandom;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextComponent;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.SoundCategory;
import org.bukkit.entity.Player;

/**
 * The "unstable" look: hearts under everyone's name that flicker and glitch (more the lower they are), sparks round
 * players on low health, and a distorted crackle that everyone hears when someone dies. Vanilla only, no pack.
 */
final class Unstable {

    private static final String[] GLITCH = {"♡", "❥", "▓", "▒", "¤", "✕"};
    private static final TextColor[] FLICKER = {NamedTextColor.RED, NamedTextColor.DARK_RED, TextColor.color(0xFF2E63), NamedTextColor.LIGHT_PURPLE, TextColor.color(0x8A0F2E)};
    private static final Particle.DustTransition RED_TO_BLACK = new Particle.DustTransition(Color.fromRGB(0xFF1744), Color.fromRGB(0x120008), 1.1f);
    private static final Particle.DustOptions VOID = new Particle.DustOptions(Color.fromRGB(0x6A00FF), 0.9f);

    private final RolesPlugin plugin;
    private long ticks;

    Unstable(RolesPlugin plugin) {
        this.plugin = plugin;
    }

    /** Ten hearts for this much health, glitching: the lower the health, the more they break up. */
    static Component hearts(double hp, double max) {
        ThreadLocalRandom rnd = ThreadLocalRandom.current();
        double frac = Math.max(0, Math.min(1, hp / Math.max(1, max)));
        int full = (int) Math.ceil(frac * 10);
        double glitch = 0.04 + (1 - frac) * 0.35; // chance per heart to break
        TextComponent.Builder b = Component.text();
        for (int i = 0; i < 10; i++) {
            if (i < full) {
                if (rnd.nextDouble() < glitch) {
                    Component c = Component.text(GLITCH[rnd.nextInt(GLITCH.length)], FLICKER[rnd.nextInt(FLICKER.length)]);
                    if (rnd.nextInt(3) == 0) c = c.decorate(TextDecoration.OBFUSCATED);
                    b.append(c);
                } else b.append(Component.text("❤", frac <= 0.3 && rnd.nextBoolean() ? NamedTextColor.DARK_RED : NamedTextColor.RED));
            } else b.append(Component.text(rnd.nextDouble() < glitch * 0.5 ? "▒" : "♡", NamedTextColor.DARK_GRAY));
        }
        return b.build();
    }

    /** Every tick: low-health players spark and their heart thumps. */
    void tick() {
        ticks++;
        if (ticks % 4 != 0) return;
        ThreadLocalRandom rnd = ThreadLocalRandom.current();
        for (Player p : plugin.getServer().getOnlinePlayers()) {
            if (!plugin.fighting(p) || p.getHealth() > 8) continue;
            Location at = p.getLocation().add(0, 1.1, 0);
            int n = p.getHealth() <= 4 ? 5 : 2;
            p.getWorld().spawnParticle(Particle.DUST_COLOR_TRANSITION, at, n, 0.35, 0.5, 0.35, 0, RED_TO_BLACK);
            if (rnd.nextInt(3) == 0) p.getWorld().spawnParticle(Particle.ELECTRIC_SPARK, at, 2, 0.3, 0.4, 0.3, 0.05);
            if (ticks % 20 == 0) {
                float pitch = p.getHealth() <= 4 ? 0.7f : 0.55f;
                p.playSound(p.getLocation(), Sound.BLOCK_NOTE_BLOCK_BASEDRUM, SoundCategory.PLAYERS, 0.8f, pitch);
                plugin.getServer().getScheduler().runTaskLater(plugin, () -> p.playSound(p.getLocation(), Sound.BLOCK_NOTE_BLOCK_BASEDRUM, SoundCategory.PLAYERS, 0.5f, pitch), 5);
            }
        }
    }

    /** A hit on a fighting player: a little red-to-black burst. */
    void hurt(Player p) {
        p.getWorld().spawnParticle(Particle.DUST_COLOR_TRANSITION, p.getLocation().add(0, 1, 0), 8, 0.3, 0.45, 0.3, 0, RED_TO_BLACK);
    }

    /** Someone (player or bot) died at `at`: the unstable burst there and the crackle for everyone. */
    void death(Location at) {
        Location mid = at.clone().add(0, 1, 0);
        at.getWorld().spawnParticle(Particle.REVERSE_PORTAL, mid, 50, 0.3, 0.6, 0.3, 0.25);
        at.getWorld().spawnParticle(Particle.DUST_COLOR_TRANSITION, mid, 40, 0.5, 0.8, 0.5, 0, RED_TO_BLACK);
        at.getWorld().spawnParticle(Particle.DUST, mid, 25, 0.6, 0.9, 0.6, 0, VOID);
        at.getWorld().spawnParticle(Particle.ELECTRIC_SPARK, mid, 20, 0.5, 0.8, 0.5, 0.2);
        for (Player p : plugin.getServer().getOnlinePlayers()) {
            if (p.getWorld() != at.getWorld()) continue;
            // louder near the death, still heard across the map
            float vol = (float) Math.max(0.25, 1.0 - p.getLocation().distance(at) / 80.0);
            crackle(p, vol);
        }
    }

    /** The unstable sound: a deep glitchy drop, a stutter, then a burst of static. */
    private void crackle(Player p, float vol) {
        p.playSound(p, Sound.BLOCK_RESPAWN_ANCHOR_DEPLETE, SoundCategory.PLAYERS, vol, 0.6f);
        p.playSound(p, Sound.BLOCK_BEACON_DEACTIVATE, SoundCategory.PLAYERS, vol * 0.9f, 0.5f);
        p.playSound(p, Sound.ENTITY_ENDERMAN_TELEPORT, SoundCategory.PLAYERS, vol * 0.6f, 0.5f);
        float[] stutter = {0.53f, 0.5f, 0.6f, 0.5f};
        for (int i = 0; i < stutter.length; i++) {
            float pitch = stutter[i];
            plugin.getServer().getScheduler().runTaskLater(plugin, () -> {
                if (!p.isOnline()) return;
                p.playSound(p, Sound.BLOCK_NOTE_BLOCK_BASS, SoundCategory.PLAYERS, vol, pitch);
                p.playSound(p, Sound.BLOCK_NOTE_BLOCK_DIDGERIDOO, SoundCategory.PLAYERS, vol * 0.5f, pitch * 1.5f);
            }, 3L + i * 2L);
        }
        plugin.getServer().getScheduler().runTaskLater(plugin, () -> {
            if (!p.isOnline()) return;
            p.playSound(p, Sound.ENTITY_GENERIC_EXTINGUISH_FIRE, SoundCategory.PLAYERS, vol, 0.6f);
            p.playSound(p, Sound.BLOCK_FIRE_EXTINGUISH, SoundCategory.PLAYERS, vol * 0.7f, 1.8f);
            p.playSound(p, Sound.ENTITY_WARDEN_SONIC_BOOM, SoundCategory.PLAYERS, vol * 0.25f, 1.9f);
        }, 12L);
    }
}
