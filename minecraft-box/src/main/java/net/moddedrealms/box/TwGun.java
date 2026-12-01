package net.moddedrealms.box;

import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.SoundCategory;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;

/**
 * A gun as TrenchWar defines it (tw-guns.yml is TrenchWar's own guns.yml): action, fire rate, magazine, reload,
 * damage, muzzle velocity, drag, spread, aim zoom, recoil, penetration, wear and jams. Box loads the infantry guns
 * (no launchers, vehicle guns or arcade guns).
 */
final class TwGun {

    enum Action { BOLT, PUMP, SEMI, AUTO }

    enum Reload { MAGAZINE, CLIP, SINGLE }

    String id, name, category;
    Material material;
    Action action;
    Reload reload;
    int capacity, clipSize, reloadTicks, cycleTicks, pellets, penetration, durability, adsZoom, carrySlowness, tracerEvery;
    double fireDelay, damage, headMult, minDamage, velocity, drag, range, spread, adsSpread, recoilPitch, recoilYaw, jamChance, jamWorn;
    boolean twoHanded, bipod, lightRound;
    List<String> fire = List.of(), cycle = List.of(), reloadStart = List.of(), reloadEnd = List.of();
    List<String> description = List.of();

    boolean manual() {
        return action == Action.BOLT || action == Action.PUMP;
    }

    /** Which Box crate a gun of this kind comes from. */
    Power.Rarity rarity() {
        String c = category.toLowerCase(Locale.ROOT);
        if (c.contains("sidearm") || c.contains("submachine")) return Power.Rarity.RARE;
        if (c.equals("rifle") || c.contains("shotgun") || c.contains("marksman")) return Power.Rarity.EPIC;
        return Power.Rarity.LEGENDARY; // machine guns, snipers, anti-tank rifle
    }

    /** The Box bullet tier a crate gun takes. */
    int bulletTier() {
        return switch (rarity()) {
            case RARE -> 2;
            case EPIC -> 4;
            default -> 5;
        };
    }

    static Map<String, TwGun> loadAll(BoxPlugin plugin, Map<String, List<String>> presets) {
        Map<String, TwGun> out = new LinkedHashMap<>();
        YamlConfiguration y = read(plugin, "tw-guns.yml");
        ConfigurationSection guns = y.getConfigurationSection("guns");
        if (guns == null) return out;
        for (String id : guns.getKeys(false)) {
            ConfigurationSection c = guns.getConfigurationSection(id);
            if (c == null) continue;
            String cat = c.getString("category", "Rifle");
            String low = cat.toLowerCase(Locale.ROOT);
            if (low.contains("launcher") || low.contains("vehicle") || low.contains("arcade") || c.contains("guidance")) continue;
            TwGun g = new TwGun();
            g.id = id;
            g.name = c.getString("name", id);
            g.category = cat;
            Material m = Material.matchMaterial(c.getString("material", "IRON_HOE"));
            g.material = m == null ? Material.IRON_HOE : m;
            g.action = enumOf(Action.class, c.getString("action", "SEMI"), Action.SEMI);
            g.reload = enumOf(Reload.class, c.getString("reload", "MAGAZINE"), Reload.MAGAZINE);
            g.capacity = Math.max(1, c.getInt("capacity", 10));
            g.clipSize = Math.max(1, c.getInt("clip-size", 5));
            g.reloadTicks = Math.max(4, c.getInt("reload-ticks", 40));
            g.cycleTicks = Math.max(1, c.getInt("cycle-ticks", 10));
            double rpm = c.getDouble("rpm", 300);
            g.fireDelay = g.manual() ? g.cycleTicks : Math.max(1.0, 1200.0 / Math.max(1, rpm));
            g.pellets = Math.max(1, c.getInt("pellets", 1));
            g.penetration = c.getInt("penetration", 0);
            g.durability = c.getInt("durability", 0);
            g.adsZoom = c.getInt("ads-zoom", 0);
            g.carrySlowness = c.getInt("carry-slowness", -1);
            g.tracerEvery = c.getInt("tracer-every", 0);
            g.damage = c.getDouble("damage", 8);
            g.headMult = c.getDouble("headshot-multiplier", 2);
            g.minDamage = c.getDouble("min-damage", 0.5);
            g.velocity = c.getDouble("velocity", 700) / 20.0;
            g.drag = c.getDouble("drag", 0.99);
            g.range = c.getDouble("range", 200);
            g.spread = c.getDouble("spread", 2);
            g.adsSpread = c.getDouble("ads-spread", 0.5);
            g.recoilPitch = c.getDouble("recoil-pitch", 2);
            g.recoilYaw = c.getDouble("recoil-yaw", 0.6);
            g.jamChance = c.getDouble("jam-chance", 0);
            g.jamWorn = c.getDouble("jam-chance-worn", g.jamChance);
            g.twoHanded = c.getBoolean("two-handed", !low.contains("sidearm"));
            g.bipod = c.getBoolean("bipod", false);
            g.lightRound = c.getBoolean("light-round", false);
            g.description = c.getStringList("description");
            g.fire = sounds(c, "sounds.fire", presets);
            g.cycle = sounds(c, "sounds.cycle", presets);
            g.reloadStart = sounds(c, "sounds.reload-start", presets);
            g.reloadEnd = sounds(c, "sounds.reload-end", presets);
            out.put(id, g);
        }
        return out;
    }

    static Map<String, List<String>> presets(BoxPlugin plugin) {
        Map<String, List<String>> out = new LinkedHashMap<>();
        ConfigurationSection s = read(plugin, "tw-sounds.yml").getConfigurationSection("sound-presets");
        if (s != null) for (String k : s.getKeys(false)) out.put(k, s.getStringList(k));
        return out;
    }

    private static List<String> sounds(ConfigurationSection c, String path, Map<String, List<String>> presets) {
        List<String> out = new ArrayList<>();
        for (String line : c.getStringList(path)) {
            if (line.startsWith("@")) out.addAll(presets.getOrDefault(line.substring(1), List.of()));
            else out.add(line);
        }
        return out;
    }

    /** "sound.key volume pitch [delay]" lines (the delay is ignored). */
    static void play(Location at, List<String> lines, float volumeScale) {
        for (String line : lines) {
            String[] p = line.trim().split("\\s+");
            if (p.length == 0 || p[0].isEmpty()) continue;
            float vol = p.length > 1 ? parse(p[1], 1) : 1, pitch = p.length > 2 ? parse(p[2], 1) : 1;
            at.getWorld().playSound(at, p[0], SoundCategory.PLAYERS, vol * volumeScale, pitch);
        }
    }

    private static float parse(String s, float d) {
        try {
            return Float.parseFloat(s);
        } catch (NumberFormatException e) {
            return d;
        }
    }

    private static <E extends Enum<E>> E enumOf(Class<E> c, String v, E d) {
        try {
            return Enum.valueOf(c, v.toUpperCase(Locale.ROOT));
        } catch (RuntimeException e) {
            return d;
        }
    }

    private static YamlConfiguration read(BoxPlugin plugin, String name) {
        try (InputStream in = plugin.getResource(name)) {
            if (in == null) return new YamlConfiguration();
            return YamlConfiguration.loadConfiguration(new InputStreamReader(in, StandardCharsets.UTF_8));
        } catch (java.io.IOException e) {
            return new YamlConfiguration();
        }
    }
}
