package net.moddedrealms.box;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.Cancellable;
import org.bukkit.event.Event;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.plugin.Plugin;

/**
 * Powers move players in ways no normal player can (dashes, teleports, launches, growing). For the moment that
 * happens, the player is exempt: ModdedrealmsGuard's own exemption is set, and Vulcan's flag and setback events
 * are cancelled for them. Everything else stays fully checked. Both are optional: without them this does nothing.
 */
final class AntiCheat implements Listener {

    private final BoxPlugin plugin;
    private final Map<UUID, Long> until = new ConcurrentHashMap<>();
    private Method guardState;
    private Field guardExempt;
    private Plugin guard;

    AntiCheat(BoxPlugin plugin) {
        this.plugin = plugin;
    }

    void hook() {
        guard = Bukkit.getPluginManager().getPlugin("ModdedrealmsGuard");
        if (guard != null) {
            try {
                guardState = guard.getClass().getMethod("state", Player.class);
                guardExempt = guardState.getReturnType().getField("exemptUntilMillis");
                plugin.getLogger().info("Powers exempt players from ModdedrealmsGuard while they move them");
            } catch (ReflectiveOperationException e) {
                guardState = null;
                plugin.getLogger().warning("ModdedrealmsGuard found but its exemption isn't reachable: " + e);
            }
        }
        if (Bukkit.getPluginManager().getPlugin("Vulcan") != null) {
            int n = 0;
            for (String name : new String[]{"me.frep.vulcan.api.event.VulcanFlagEvent", "me.frep.vulcan.api.event.VulcanSetbackEvent",
                    "me.frep.vulcan.api.event.VulcanPunishEvent"}) {
                try {
                    @SuppressWarnings("unchecked")
                    Class<? extends Event> c = (Class<? extends Event>) Class.forName(name, true, Bukkit.getPluginManager().getPlugin("Vulcan").getClass().getClassLoader());
                    Method getPlayer = c.getMethod("getPlayer");
                    Bukkit.getPluginManager().registerEvent(c, this, EventPriority.LOWEST, (l, ev) -> {
                        if (!c.isInstance(ev)) return;
                        try {
                            Player p = (Player) getPlayer.invoke(ev);
                            if (p != null && exempt(p)) ((Cancellable) ev).setCancelled(true);
                        } catch (ReflectiveOperationException ignored) {
                        }
                    }, plugin);
                    n++;
                } catch (ReflectiveOperationException | ClassCastException e) {
                    plugin.getLogger().warning("Vulcan event " + name + " not hooked: " + e);
                }
            }
            plugin.getLogger().info("Powers exempt players from Vulcan while they move them (" + n + " events)");
        }
    }

    /** Exempt for this long from now (keeps the longer of two). */
    void exempt(Player p, long millis) {
        long t = System.currentTimeMillis() + millis;
        until.merge(p.getUniqueId(), t, Math::max);
        if (guardState != null) {
            try {
                Object state = guardState.invoke(guard, p);
                long cur = guardExempt.getLong(state);
                if (cur < t) guardExempt.setLong(state, t);
            } catch (ReflectiveOperationException ignored) {
            }
        }
    }

    boolean exempt(Player p) {
        Long t = until.get(p.getUniqueId());
        return t != null && t > System.currentTimeMillis();
    }
}
