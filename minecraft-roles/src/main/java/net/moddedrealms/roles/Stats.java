package net.moddedrealms.roles;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;

/** Lifetime stats per player, in plugins/ModdedrealmsRoles/stats.yml. */
final class Stats {

    static final class Entry {
        String name = "";
        int kills, botKills, deaths, best, godfathers, seasonKills;
        String season = "";
        final java.util.Set<String> unlocked = new java.util.TreeSet<>();
        /** Limited kit -> when it can be used again (epoch ms). */
        final Map<String, Long> cooldowns = new HashMap<>();

        boolean has(LimitedKit k) {
            return unlocked.contains(k.name());
        }

        long cooldownLeft(LimitedKit k) {
            return Math.max(0, cooldowns.getOrDefault(k.name(), 0L) - System.currentTimeMillis());
        }

        /** One more kill this month (for seasonal kits). */
        void seasonKill() {
            String now = season();
            if (!now.equals(season)) {
                season = now;
                seasonKills = 0;
            }
            seasonKills++;
        }
    }

    /** "2026-12": the month seasonal kits count kills in. */
    static String season() {
        java.time.LocalDate d = java.time.LocalDate.now();
        return d.getYear() + "-" + (d.getMonthValue() < 10 ? "0" : "") + d.getMonthValue();
    }

    private final RolesPlugin plugin;
    private final File file;
    final Map<UUID, Entry> all = new HashMap<>();
    private boolean dirty;

    Stats(RolesPlugin plugin) {
        this.plugin = plugin;
        file = new File(plugin.getDataFolder(), "stats.yml");
    }

    void load() {
        YamlConfiguration y = YamlConfiguration.loadConfiguration(file);
        for (String k : y.getKeys(false)) {
            ConfigurationSection s = y.getConfigurationSection(k);
            if (s == null) continue;
            try {
                Entry e = new Entry();
                e.name = s.getString("name", "");
                e.kills = s.getInt("kills");
                e.botKills = s.getInt("bot-kills");
                e.deaths = s.getInt("deaths");
                e.best = s.getInt("best-streak");
                e.godfathers = s.getInt("godfathers");
                e.season = s.getString("season", "");
                e.seasonKills = s.getInt("season-kills");
                e.unlocked.addAll(s.getStringList("unlocked"));
                ConfigurationSection cd = s.getConfigurationSection("cooldowns");
                if (cd != null) for (String kit : cd.getKeys(false)) e.cooldowns.put(kit, cd.getLong(kit));
                all.put(UUID.fromString(k), e);
            } catch (IllegalArgumentException ignored) {
            }
        }
    }

    void save(boolean force) {
        if (!dirty && !force) return;
        YamlConfiguration y = new YamlConfiguration();
        for (Map.Entry<UUID, Entry> en : all.entrySet()) {
            Entry e = en.getValue();
            String k = en.getKey().toString();
            y.set(k + ".name", e.name);
            y.set(k + ".kills", e.kills);
            y.set(k + ".bot-kills", e.botKills);
            y.set(k + ".deaths", e.deaths);
            y.set(k + ".best-streak", e.best);
            y.set(k + ".godfathers", e.godfathers);
            y.set(k + ".season", e.season);
            y.set(k + ".season-kills", e.seasonKills);
            y.set(k + ".unlocked", new ArrayList<>(e.unlocked));
            long now = System.currentTimeMillis();
            for (Map.Entry<String, Long> c : e.cooldowns.entrySet()) if (c.getValue() > now) y.set(k + ".cooldowns." + c.getKey(), c.getValue());
        }
        try {
            y.save(file);
            dirty = false;
        } catch (IOException ex) {
            plugin.getLogger().warning("Couldn't save stats.yml: " + ex.getMessage());
        }
    }

    void dirty() {
        dirty = true;
    }

    Entry get(UUID id, String name) {
        Entry e = all.computeIfAbsent(id, k -> new Entry());
        if (name != null) e.name = name;
        dirty = true;
        return e;
    }

    Entry find(String name) {
        for (Entry e : all.values()) if (e.name.equalsIgnoreCase(name)) return e;
        return null;
    }

    List<Entry> top(int n) {
        List<Entry> l = new ArrayList<>(all.values());
        l.removeIf(e -> e.kills <= 0);
        l.sort((a, b) -> Integer.compare(b.kills, a.kills));
        return l.subList(0, Math.min(n, l.size()));
    }
}
