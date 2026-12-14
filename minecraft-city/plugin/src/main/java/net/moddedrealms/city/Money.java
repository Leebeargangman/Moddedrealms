package net.moddedrealms.city;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.reflect.TypeToken;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.bukkit.OfflinePlayer;

/**
 * City money: every player's cash, earned slowly from jobs (it is not Box money and never mixes with it). Saved in
 * money.json. New players start with money.start from config.yml.
 */
final class Money {

    static final class Account {
        long cash, earned, jobs;
        String name;
        // driving licences ("A", "B", "C", "TAXI") and driving-school progress ("paid:B": the course is paid for,
        // "theory:B": the theory test is passed)
        List<String> licences;
    }

    boolean has(OfflinePlayer p, String what) {
        Account a = of(p);
        return a.licences != null && a.licences.contains(what);
    }

    void grant(OfflinePlayer p, String what) {
        Account a = of(p);
        if (a.licences == null) a.licences = new ArrayList<>();
        if (!a.licences.contains(what)) a.licences.add(what);
        dirty = true;
    }

    void revoke(OfflinePlayer p, String what) {
        Account a = of(p);
        if (a.licences != null && a.licences.remove(what)) dirty = true;
    }

    private final CityPlugin plugin;
    private final File file;
    private final Gson gson = new GsonBuilder().setPrettyPrinting().create();
    final Map<String, Account> accounts = new HashMap<>();
    private boolean dirty;

    Money(CityPlugin plugin) {
        this.plugin = plugin;
        file = new File(plugin.getDataFolder(), "money.json");
        if (file.exists()) try {
            Map<String, Account> m = gson.fromJson(Files.readString(file.toPath()), new TypeToken<Map<String, Account>>() {}.getType());
            if (m != null) accounts.putAll(m);
        } catch (Exception e) {
            plugin.getLogger().warning("Can't read money.json: " + e.getMessage());
        }
    }

    static String fmt(long v) {
        return (v < 0 ? "-$" : "$") + String.format("%,d", Math.abs(v));
    }

    Account of(OfflinePlayer p) {
        Account a = accounts.computeIfAbsent(p.getUniqueId().toString(), k -> {
            Account n = new Account();
            n.cash = plugin.getConfig().getLong("money.start", 100);
            dirty = true;
            return n;
        });
        if (p.getName() != null && !p.getName().equals(a.name)) {
            a.name = p.getName();
            dirty = true;
        }
        return a;
    }

    long cash(OfflinePlayer p) {
        return of(p).cash;
    }

    /** Pay a player for work (counts towards what they have earned). */
    void earn(OfflinePlayer p, long amount) {
        Account a = of(p);
        a.cash += amount;
        a.earned += amount;
        a.jobs++;
        dirty = true;
    }

    void add(OfflinePlayer p, long amount) {
        of(p).cash += amount;
        dirty = true;
    }

    void set(OfflinePlayer p, long amount) {
        of(p).cash = amount;
        dirty = true;
    }

    /** Takes money if they have it. */
    boolean take(OfflinePlayer p, long amount) {
        Account a = of(p);
        if (amount < 0 || a.cash < amount) return false;
        a.cash -= amount;
        dirty = true;
        return true;
    }

    OfflinePlayer byName(String name) {
        var online = plugin.getServer().getPlayerExact(name);
        if (online != null) return online;
        for (var e : accounts.entrySet())
            if (name.equalsIgnoreCase(e.getValue().name)) return plugin.getServer().getOfflinePlayer(UUID.fromString(e.getKey()));
        return null;
    }

    void save() {
        if (!dirty) return;
        try {
            plugin.getDataFolder().mkdirs();
            Files.writeString(file.toPath(), gson.toJson(accounts), StandardCharsets.UTF_8);
            dirty = false;
        } catch (Exception e) {
            plugin.getLogger().warning("Can't save money.json: " + e.getMessage());
        }
    }
}
