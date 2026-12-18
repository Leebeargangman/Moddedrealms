package net.moddedrealms.roles;

import java.lang.reflect.Method;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.plugin.RegisteredServiceProvider;

/**
 * The LuckPerms prefix (e.g. "&c[Owner] ") of a player, so network ranks show in R0les chat and the tab list.
 * Read through LuckPerms' registered service by reflection, so R0les doesn't need the LuckPerms API to build.
 */
final class Perms {

    private final org.bukkit.plugin.java.JavaPlugin plugin;
    private Object luckPerms;
    private Method adapter, metaData, prefix;
    private final Map<UUID, Component> cache = new ConcurrentHashMap<>();

    Perms(org.bukkit.plugin.java.JavaPlugin plugin) {
        this.plugin = plugin;
    }

    void hook() {
        try {
            Class<?> api = Class.forName("net.luckperms.api.LuckPerms", true, Bukkit.getPluginManager().getPlugin("LuckPerms").getClass().getClassLoader());
            @SuppressWarnings({"unchecked", "rawtypes"})
            RegisteredServiceProvider<?> rsp = Bukkit.getServicesManager().getRegistration((Class) api);
            if (rsp == null) return;
            luckPerms = rsp.getProvider();
            adapter = api.getMethod("getPlayerAdapter", Class.class);
            ClassLoader cl = api.getClassLoader();
            metaData = Class.forName("net.luckperms.api.platform.PlayerAdapter", true, cl).getMethod("getMetaData", Object.class);
            prefix = Class.forName("net.luckperms.api.cacheddata.CachedMetaData", true, cl).getMethod("getPrefix");
            plugin.getLogger().info("LuckPerms ranks show in chat and tab");
        } catch (Throwable e) {
            luckPerms = null;
            plugin.getLogger().info("LuckPerms prefixes not available: " + e);
        }
    }

    /** The player's LuckPerms prefix as a component (empty if none). Cached; refresh() re-reads it. */
    Component prefix(Player p) {
        return cache.computeIfAbsent(p.getUniqueId(), k -> read(p));
    }

    void refresh(Player p) {
        cache.put(p.getUniqueId(), read(p));
    }

    void forget(Player p) {
        cache.remove(p.getUniqueId());
    }

    private Component read(Player p) {
        if (luckPerms == null) return Component.empty();
        try {
            Object pa = adapter.invoke(luckPerms, Player.class);
            Object meta = metaData.invoke(pa, p);
            String s = (String) prefix.invoke(meta);
            if (s == null || s.isBlank()) return Component.empty();
            s = s.replace('§', '&');
            return LegacyComponentSerializer.legacyAmpersand().deserialize(s.endsWith(" ") ? s : s + " ");
        } catch (Throwable e) {
            return Component.empty();
        }
    }
}
