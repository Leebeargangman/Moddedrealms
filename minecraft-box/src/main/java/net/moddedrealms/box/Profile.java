package net.moddedrealms.box;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.bukkit.configuration.ConfigurationSection;

/** One player's Box progress. */
final class Profile {

    static final class Gen {
        int x, y, z, tier;
        double stored;

        Gen(int x, int y, int z, int tier, double stored) {
            this.x = x;
            this.y = y;
            this.z = z;
            this.tier = tier;
            this.stored = stored;
        }
    }

    static final class Worker {
        final String type; // miner | collector
        int level;
        double timer;

        Worker(String type, int level) {
            this.type = type;
            this.level = level;
        }
    }

    final UUID id;
    String name = "";
    double balance;
    double earned; // all time, for the leaderboard
    int rank = 1;
    int eff = 1;
    int fortune;
    int plot = -1;
    long lastSeen;
    long blocks;
    int kills;
    boolean welcomed;
    final List<Gen> gens = new ArrayList<>();
    final List<Worker> workers = new ArrayList<>();

    Profile(UUID id) {
        this.id = id;
    }

    void add(double v) {
        balance += v;
        if (v > 0) earned += v;
    }

    boolean take(double v) {
        if (balance + 1e-6 < v) return false;
        balance -= v;
        return true;
    }

    int count(String type) {
        int n = 0;
        for (Worker w : workers) if (w.type.equals(type)) n++;
        return n;
    }

    Gen genAt(int x, int y, int z) {
        for (Gen g : gens) if (g.x == x && g.y == y && g.z == z) return g;
        return null;
    }

    void save(ConfigurationSection s) {
        s.set("name", name);
        s.set("balance", balance);
        s.set("earned", earned);
        s.set("rank", rank);
        s.set("eff", eff);
        s.set("fortune", fortune);
        s.set("plot", plot);
        s.set("last-seen", lastSeen);
        s.set("blocks", blocks);
        s.set("kills", kills);
        s.set("welcomed", welcomed);
        List<String> g = new ArrayList<>();
        for (Gen x : gens) g.add(x.x + "," + x.y + "," + x.z + "," + x.tier + "," + x.stored);
        s.set("gens", g);
        List<String> w = new ArrayList<>();
        for (Worker x : workers) w.add(x.type + "," + x.level);
        s.set("workers", w);
    }

    static Profile load(UUID id, ConfigurationSection s) {
        Profile p = new Profile(id);
        p.name = s.getString("name", "");
        p.balance = s.getDouble("balance");
        p.earned = s.getDouble("earned");
        p.rank = Math.max(1, s.getInt("rank", 1));
        p.eff = Math.max(1, s.getInt("eff", 1));
        p.fortune = s.getInt("fortune");
        p.plot = s.getInt("plot", -1);
        p.lastSeen = s.getLong("last-seen");
        p.blocks = s.getLong("blocks");
        p.kills = s.getInt("kills");
        p.welcomed = s.getBoolean("welcomed");
        for (String line : s.getStringList("gens")) {
            String[] c = line.split(",");
            try {
                p.gens.add(new Gen(Integer.parseInt(c[0]), Integer.parseInt(c[1]), Integer.parseInt(c[2]), Integer.parseInt(c[3]),
                        Double.parseDouble(c[4])));
            } catch (RuntimeException ignored) {
            }
        }
        for (String line : s.getStringList("workers")) {
            String[] c = line.split(",");
            try {
                p.workers.add(new Worker(c[0], Integer.parseInt(c[1])));
            } catch (RuntimeException ignored) {
            }
        }
        return p;
    }
}
