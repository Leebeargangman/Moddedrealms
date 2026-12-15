package net.moddedrealms.box;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;

/** Everyone's progress, in players.yml. */
final class Profiles {

    private final BoxPlugin plugin;
    private final File file;
    private final Map<UUID, Profile> map = new HashMap<>();

    Profiles(BoxPlugin plugin) {
        this.plugin = plugin;
        this.file = new File(plugin.getDataFolder(), "players.yml");
    }

    void load() {
        map.clear();
        if (!file.exists()) return;
        YamlConfiguration y = YamlConfiguration.loadConfiguration(file);
        for (String k : y.getKeys(false)) {
            ConfigurationSection s = y.getConfigurationSection(k);
            if (s == null) continue;
            try {
                UUID id = UUID.fromString(k);
                map.put(id, Profile.load(id, s));
            } catch (IllegalArgumentException ignored) {
            }
        }
    }

    void save() {
        YamlConfiguration y = new YamlConfiguration();
        for (Profile p : map.values()) p.save(y.createSection(p.id.toString()));
        File tmp = new File(file.getParentFile(), "players.yml.tmp");
        try {
            y.save(tmp);
            if (!tmp.renameTo(file)) {
                y.save(file);
                tmp.delete();
            }
        } catch (IOException e) {
            plugin.getLogger().warning("Couldn't save players.yml: " + e.getMessage());
        }
    }

    Profile get(Player p) {
        Profile pr = map.computeIfAbsent(p.getUniqueId(), Profile::new);
        pr.name = p.getName();
        return pr;
    }

    Profile get(java.util.UUID id) {
        Player p = org.bukkit.Bukkit.getPlayer(id);
        return p != null ? get(p) : map.get(id);
    }

    Profile byName(String name) {
        for (Profile p : map.values()) if (p.name.equalsIgnoreCase(name)) return p;
        return null;
    }

    Collection<Profile> all() {
        return map.values();
    }

    List<Profile> stormTop(int n) {
        List<Profile> l = new ArrayList<>(map.values());
        l.removeIf(p -> p.stormKills <= 0 && p.stormDamage <= 0);
        l.sort(Comparator.comparingInt((Profile p) -> p.stormKills).thenComparingDouble(p -> p.stormDamage).reversed());
        return l.subList(0, Math.min(n, l.size()));
    }

    List<Profile> topBy(java.util.function.ToDoubleFunction<Profile> score, int n) {
        List<Profile> l = new ArrayList<>(map.values());
        l.removeIf(p -> score.applyAsDouble(p) <= 0);
        l.sort(Comparator.comparingDouble(score).reversed());
        return l.subList(0, Math.min(n, l.size()));
    }

    List<Profile> top(int n) {
        List<Profile> l = new ArrayList<>(map.values());
        l.removeIf(p -> p.balance <= 0);
        l.sort(Comparator.comparingDouble((Profile p) -> p.balance).reversed());
        return l.subList(0, Math.min(n, l.size()));
    }
}
