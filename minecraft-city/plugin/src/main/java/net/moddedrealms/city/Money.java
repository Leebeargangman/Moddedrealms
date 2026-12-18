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
import org.bukkit.entity.Player;

/**
 * City money: every player's cash, earned slowly from jobs (it is not Box money and never mixes with it). Saved in
 * money.json. New players start with money.start from config.yml.
 */
final class Money {

    static final class Account {
        long cash, earned, jobs;
        // Absent only in pre-1.15 records. Never infer an account from new wages or licence purchases.
        Boolean bank;
        String name;
        // driving licences ("A", "B", "C", "TAXI") and driving-school progress ("paid:B": the course is paid for,
        // "theory:B": the theory test is passed)
        List<String> licences;
        int points; // licence points from traffic tickets (1.19); too many and the car licence is suspended
        List<String> claims; // (1.20.1) cars whose theft claim has been paid (Insurance.payout), so it is never paid twice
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

    /** Adds licence points (or takes them off); the new total. */
    int addPoints(OfflinePlayer p, int n) {
        Account a = of(p);
        a.points = Math.max(0, a.points + n);
        dirty = true;
        return a.points;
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
            for (Account a : accounts.values()) {
                if (a.bank != null) continue;
                a.bank = a.cash > 0 || a.earned > 0 || (a.licences != null && !a.licences.isEmpty());
                dirty = true;
            }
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
            n.bank = false;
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

    // Before opening, starting money and staff credits are spendable alongside physical notes.
    // Afterwards only the bank balance is spent automatically. Carrying notes stays separate.
    long cash(OfflinePlayer p) {
        Account a = of(p);
        Player online = p.getPlayer();
        return a.cash + (!a.bank && online != null ? plugin.crime.carried(online) : 0);
    }

    void openBank(Player p) {
        of(p).bank = true;
        dirty = true;
    }

    /** Pay a player for work (counts towards what they have earned). */
    void earn(Player p, long amount) {
        Account a = of(p);
        if (a.bank) a.cash += amount;
        else plugin.crime.giveNotes(p, amount);
        a.earned += amount;
        a.jobs++;
        dirty = true;
    }

    void add(OfflinePlayer p, long amount) {
        of(p).cash += amount;
        dirty = true;
    }

    /** (1.20.1) Has the theft claim on this car already been paid to its owner? */
    boolean claimPaid(String owner, String car) {
        Account a = accounts.get(owner);
        return a != null && a.claims != null && a.claims.contains(car);
    }

    /** (1.20.1) Pays a theft claim and saves at once, with a note of the car. False (and nothing paid) if it can't be saved. */
    boolean payClaim(OfflinePlayer p, String car, long amount) {
        Account a = of(p);
        if (a.claims == null) a.claims = new ArrayList<>();
        if (a.claims.contains(car)) return true;
        a.cash += amount;
        a.claims.add(car);
        dirty = true;
        if (save()) return true;
        a.cash -= amount;
        a.claims.remove(car);
        return false;
    }

    void set(OfflinePlayer p, long amount) {
        long current = cash(p);
        if (amount < current) take(p, current - amount);
        else add(p, amount - current);
    }

    /** Takes money if they have it. */
    boolean take(OfflinePlayer p, long amount) {
        Account a = of(p);
        if (amount < 0) return false;
        if (amount > a.cash) {
            Player online = p.getPlayer();
            if (a.bank || online == null || !plugin.crime.spendNotes(online, amount - a.cash)) return false;
            a.cash = 0;
        } else a.cash -= amount;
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

    /** False if it couldn't be written. Written to a temp file and moved over, so a crash never leaves half a file. */
    boolean save() {
        if (!dirty) return true;
        try {
            plugin.getDataFolder().mkdirs();
            File tmp = new File(file.getParentFile(), "money.json.tmp");
            Files.writeString(tmp.toPath(), gson.toJson(accounts), StandardCharsets.UTF_8);
            Files.move(tmp.toPath(), file.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING, java.nio.file.StandardCopyOption.ATOMIC_MOVE);
            dirty = false;
            return true;
        } catch (Exception e) {
            plugin.getLogger().warning("Can't save money.json: " + e.getMessage());
            return false;
        }
    }
}
