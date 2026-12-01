package net.moddedrealms.box;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.GameMode;
import org.bukkit.GameRule;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.attribute.Attribute;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

/**
 * Hunger in the Box world. Box is Peaceful (no hostile mobs), and Peaceful keeps the food bar full and heals you
 * for free, so the plugin runs hunger there itself: natural regeneration is off in the Box world, food drains while
 * you play (faster when you sprint, jump and fight), you heal only while well fed, and starving takes you down to
 * one heart but never kills. The Dungeon is on Normal difficulty, so vanilla hunger runs there as it is.
 * Food: Bread / Steak / Golden Carrots in /shop, now and then from mining, from dungeon mobs, and a starter stack.
 */
final class Hunger {

    private static final class State {
        float exhaustion;
        Location last;
        long activeUntil;
        int ticks;
    }

    private final BoxPlugin plugin;
    private final Map<UUID, State> states = new HashMap<>();

    Hunger(BoxPlugin plugin) {
        this.plugin = plugin;
    }

    boolean enabled() {
        return plugin.getConfig().getBoolean("hunger.enabled", true);
    }

    /** Game rule for the Box world (called on start). */
    void setup() {
        plugin.world.setGameRule(GameRule.NATURAL_REGENERATION, !enabled());
    }

    /** Every second. */
    void second() {
        if (!enabled()) return;
        double perMinute = plugin.getConfig().getDouble("hunger.food-per-minute", 0.6); // food points (half drumsticks) while active
        long now = System.currentTimeMillis();
        for (Player p : plugin.world.getPlayers()) {
            if (p.getGameMode() != GameMode.SURVIVAL && p.getGameMode() != GameMode.ADVENTURE) continue;
            State s = states.computeIfAbsent(p.getUniqueId(), k -> new State());
            Location at = p.getLocation();
            if (s.last == null || s.last.getWorld() != at.getWorld() || s.last.distanceSquared(at) > 0.25) s.activeUntil = now + 30_000;
            s.last = at;
            // what vanilla would have counted (sprinting, jumping, attacking, mining); taken each second so Peaceful never uses it
            s.exhaustion += Math.min(4f, p.getExhaustion());
            p.setExhaustion(0);
            if (now < s.activeUntil) s.exhaustion += (float) (perMinute * 4 / 60.0); // 4 exhaustion = 1 food point
            while (s.exhaustion >= 4f) {
                s.exhaustion -= 4f;
                if (p.getSaturation() > 0) p.setSaturation(Math.max(0, p.getSaturation() - 1));
                else p.setFoodLevel(Math.max(0, p.getFoodLevel() - 1));
            }
            s.ticks++;
            double max = p.getAttribute(Attribute.MAX_HEALTH).getValue();
            int food = p.getFoodLevel();
            if (food >= 18 && p.getHealth() < max && p.getHealth() > 0 && s.ticks % (p.getSaturation() > 0 && food == 20 ? 1 : 3) == 0) {
                p.setHealth(Math.min(max, p.getHealth() + 1));
                s.exhaustion += 1.5f;
            } else if (food == 0 && s.ticks % 4 == 0 && p.getHealth() > 2) {
                p.setHealth(Math.max(2, p.getHealth() - 1)); // starving: down to one heart, never dead
                p.sendActionBar(Component.text("You're starving! Eat something (food in /shop)", NamedTextColor.RED));
            } else if (food == 6 && s.ticks % 30 == 0) {
                p.sendActionBar(Component.text("You're getting hungry: eat to heal (food in /shop)", NamedTextColor.GOLD));
            }
        }
    }

    void quit(Player p) {
        states.remove(p.getUniqueId());
    }

    /** Now and then a snack turns up while mining. */
    void mined(Player p) {
        if (!enabled() || ThreadLocalRandom.current().nextDouble() >= plugin.getConfig().getDouble("hunger.mining-food-chance", 0.004)) return;
        Material m = ThreadLocalRandom.current().nextBoolean() ? Material.APPLE : Material.BAKED_POTATO;
        p.getInventory().addItem(new ItemStack(m, 1)).values().forEach(l -> p.getWorld().dropItemNaturally(p.getLocation(), l));
        p.sendActionBar(Component.text("Found a snack: " + (m == Material.APPLE ? "an apple" : "a baked potato"), NamedTextColor.YELLOW));
    }

    /** First join (and everyone once after hunger came in): a stack of bread. */
    void starter(Player p, Profile pr) {
        if (pr.fed) return;
        pr.fed = true;
        p.getInventory().addItem(new ItemStack(Material.BREAD, 16)).values().forEach(l -> p.getWorld().dropItemNaturally(p.getLocation(), l));
        p.sendMessage(Component.text("🍞 Box has hunger now: food drains while you play and you heal only when you're fed. "
                + "Here's 16 bread; more food is in /shop.", NamedTextColor.GOLD));
    }
}
