package net.moddedrealms.roles;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/** Who last hit whom (a player or a bot), for kill credit, combat logging and the /spawn lock. */
final class Combat {

    record Hit(UUID player, Bots.Bot bot, long at) {
    }

    private final RolesPlugin plugin;
    private final Map<UUID, Hit> last = new HashMap<>();

    Combat(RolesPlugin plugin) {
        this.plugin = plugin;
    }

    private long window() {
        return plugin.getConfig().getLong("combat-seconds", 12) * 1000L;
    }

    void tag(UUID victim, UUID player, Bots.Bot bot) {
        if (player != null && player.equals(victim)) return;
        last.put(victim, new Hit(player, bot, System.currentTimeMillis()));
    }

    /** The last hit on `victim` within the combat window, or null. */
    Hit last(UUID victim) {
        Hit h = last.get(victim);
        if (h == null || System.currentTimeMillis() - h.at() > window()) return null;
        return h;
    }

    boolean inCombat(UUID id) {
        return last(id) != null;
    }

    void forget(UUID id) {
        last.remove(id);
    }
}
